package com.amapilot.navigation

import android.content.Context
import android.location.Location
import android.os.SystemClock
import com.amapilot.auto.CarSensorRelay
import com.amapilot.map.FixLog
import com.amapilot.map.SystemLocations
import com.amapilot.share.CoordConverter
import com.amap.api.navi.AMapNavi
import com.amap.api.navi.AimlessModeListener
import com.amap.api.navi.SimpleNaviListener
import com.amap.api.navi.enums.PathPlanningStrategy
import com.amap.api.navi.model.AMapNaviLocation
import com.amap.api.navi.model.AMapNaviTrafficFacilityInfo
import com.amap.api.navi.model.AimLessModeCongestionInfo
import com.amap.api.navi.model.AimLessModeStat
import com.amap.api.navi.model.NaviInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** 前方电子眼提醒。 */
data class CameraAlert(
    val type: Int,
    val distanceMeters: Int,
    val limitKmh: Int
)

/** 前方拥堵信息。 */
data class CongestionAlert(
    val roadName: String,
    val lengthMeters: Int,
    val status: Int
)

/**
 * 巡航状态（手机巡航屏与 Android Auto 共用）。
 * @property limitKmh 最近电子眼限速（0 未知）；里程/时长均为本次巡航累计。
 */
data class CruiseState(
    val speedKmh: Int = 0,
    val limitKmh: Int = 0,
    val roadName: String = "",
    val cameras: List<CameraAlert> = emptyList(),
    val congestion: CongestionAlert? = null,
    val distanceMeters: Int = 0,
    val durationSeconds: Int = 0,
    /** 停车态（[StandstillGate] 判定）：速度已归零 + 显示位冻结死区。 */
    val standstill: Boolean = false
)

/** 巡航会话：无起终点导航（[AMapNavi.startAimlessMode]），聚合电子眼/拥堵/统计
 *  回调为 [StateFlow]，供巡航屏与 Android Auto 共用。 */
object CruiseSession {

    private val _state = MutableStateFlow(CruiseState())
    val state: StateFlow<CruiseState> = _state

    val isActive: Boolean
        get() = navi != null

    /** 会话激活态（可观察）：同 NaviSession.activeFlow，避免状态流同值合流。 */
    private val _active = MutableStateFlow(false)
    val activeFlow: StateFlow<Boolean> = _active

    /** 巡航引擎位置（驱动地图定位层）。 */
    private val _location = MutableStateFlow<AMapNaviLocation?>(null)
    val location: StateFlow<AMapNaviLocation?> = _location

    private var navi: AMapNavi? = null
    private var aimlessListener: AimlessModeListener? = null
    private var naviListener: SimpleNaviListener? = null
    private var locationManager: android.location.LocationManager? = null
    private var gpsInjector: android.location.LocationListener? = null
    private var statsScope: kotlinx.coroutines.CoroutineScope? = null
    private var pendingEmulator = false
    private var startedAt: Long = 0

    /** 真机路径：速度独家取系统 GPS（m/s→km/h 单位确定）；EMULATOR 取 NaviInfo。 */
    private var speedFromGps = false

    /** 停车态判定（系统 GPS 速度路径的速度归零 + 显示位冻结死区，见 [StandstillGate]）。 */
    private val standstillGate = StandstillGate()

    private var fixSource = CruiseFixSource()
    private var lastPublishedSource: String? = null
    private var lastPhoneGps: AMapNaviLocation? = null
    private var lastEngineFixMs = 0L

    /** 车机重连只使用仍新鲜的巡航位置；会话存活不等于定位仍在更新。 */
    internal fun currentLocation(): AMapNaviLocation? = _location.value?.takeIf {
        isActive && (!speedFromGps || isRecent(it.time)) &&
            (lastPublishedSource != "carhw" || CarSensorRelay.location.value != null)
    }

    private fun isRecent(timeMs: Long): Boolean =
        System.currentTimeMillis() - timeMs in 0L..POSITION_FRESH_MS

    /** 换源立即留痕；普通坐标继续交给 LocFix 节流。 */
    private fun publishFix(source: String, location: AMapNaviLocation) {
        if (source != lastPublishedSource) {
            android.util.Log.i("CruiseSession", "position source: $lastPublishedSource -> $source")
            lastPublishedSource = source
        }
        _location.value = location
    }

    /** 最近一次精定位（gps/fused）时间：活跃期内忽略 network 粗定位 fix。 */
    private var lastFineLocAt = 0L

    /** 限速棘轮锚点（拿到限速值时的坐标；null = 无限速在挂）。 */
    private var limitAnchor: Pair<Double, Double>? = null

    /**
     * 开始巡航（幂等：已进行中则沿用，浏览页 → 全屏移交不重启引擎）。
     * 真机 `startNavi(CRUISE)` 电子眼模式；模拟器被海外权益拦截 → 先算路再 `EMULATOR`。
     */
    fun start(context: Context, emulator: Boolean = false) {
        if (navi != null) return
        val appContext = context.applicationContext
        val navi = AMapNavi.getInstance(appContext)
        this.navi = navi
        _active.value = true
        speedFromGps = !emulator
        attach(navi)
        startedAt = System.currentTimeMillis()

        if (emulator) {
            pendingEmulator = true
            val from = com.amap.api.navi.model.NaviLatLng(39.90923, 116.397428)
            val to = com.amap.api.navi.model.NaviLatLng(39.9075, 116.47)
            navi.calculateDriveRoute(
                listOf(from),
                listOf(to),
                emptyList(),
                PathPlanningStrategy.DRIVING_DEFAULT
            )
        } else {
            // 真机：引擎 CRUISE 模式负责匹配道路与电子眼；系统 GPS 提供车速及位置兜底。
            // startNavi 异常不得阻断 GPS 注册（否则箭头/统计全无）
            runCatching { navi.startNavi(com.amap.api.navi.enums.NaviType.CRUISE) }
                .onFailure { android.util.Log.w("CruiseSession", "startNavi(CRUISE) failed", it) }
            // v11 引擎 GPS 不随 startNavi 隐式启动：不显式 startGPS 则 CRUISE 态
            // 引擎位置流/NaviInfo 全哑（真机车速恒 0、地图只剩 1Hz GPS 跳步）
            val gpsStarted = runCatching { navi.startGPS() }.getOrDefault(false)
            android.util.Log.i("CruiseSession", "startNavi(CRUISE) startGPS returned=$gpsStarted")
            registerGpsStats(appContext)
        }

        statsScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).also {
            it.launch {
                var lastAt = 0L
                var accDist = 0
                var prev: Pair<Double, Double>? = null
                location.collect { loc ->
                    val c = loc?.coord ?: return@collect
                    // 限速棘轮的过期保护（两路位置汇聚点，见 decayLimitIfStale）
                    decayLimitIfStale(c.latitude, c.longitude)
                    val now = System.currentTimeMillis()
                    val dt = if (lastAt > 0) (now - lastAt) / 1000.0 else 0.0
                    prev?.let { (pLat, pLng) ->
                        val step = haversineMeters(pLat, pLng, c.latitude, c.longitude)
                        // 常规间隔回调才累计里程（毫秒级连发的 lastKnown 种子跳变被过滤）
                        if (dt >= 0.1 && step < 5000.0) accDist += step.toInt()
                    }
                    prev = c.latitude to c.longitude
                    // 速度不在此估算（真机 = GPS 监听器，EMULATOR = NaviInfo）；仅统计里程/时长
                    lastAt = now
                    _state.value = _state.value.copy(
                        distanceMeters = accDist,
                        durationSeconds = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
                    )
                }
            }
            // 车表优先；停更后由系统 GPS 接手。
            if (speedFromGps) {
                it.launch {
                    CarSensorRelay.location.collect { carFix ->
                        if (carFix != null) {
                            offerGpsFix("carhw", toCruiseFix(carFix))
                        } else {
                            lastPhoneGps?.takeIf { fix -> isRecent(fix.time) }?.let { fix ->
                                offerGpsFix("sys", fix)
                            }
                        }
                    }
                }
                it.launch {
                    CarSensorRelay.speedMps.collectLatest { mps ->
                        if (mps == null) return@collectLatest
                        // StateFlow 会合并相同读数；停车确认不能依赖 GPS 或下一次变速。
                        updateCarSpeed(mps)
                        if (!_state.value.standstill && mps * 3.6f < StandstillGate.AUTH_MOTION_KMH) {
                            delay(StandstillGate.CONFIRM_MS)
                            if (CarSensorRelay.speedMps.value == mps) updateCarSpeed(mps)
                        }
                    }
                }
            }
        }
    }

    /**
     * 真机路径：系统多 provider（GPS/网络/FUSED）提供车速和备用位置。仲裁规则：
     * - network 粗定位仅在精定位停更 [COARSE_LOC_BACKOFF_MS] 后兜底（交错写入会大跳）；
     * - 优先用车机精定位校验引擎，其次用手机精定位；引擎停更或明显偏离才接管；
     *   引擎恢复需连续送出一致的位置才切回（见 [CruiseFixSource]）；
     * - 速度：AA 车机车速表（[com.amapilot.auto.CarSensorRelay]）优先（start 内独立
     *   collector 写入），车源活跃时本监听器的系统 GPS speed 让位；断供回落系统 GPS。
     */
    private fun registerGpsStats(appContext: Context) {
        locationManager =
            appContext.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
        val source = fixSource
        var lastSystemFixNs = Long.MIN_VALUE
        val listener = android.location.LocationListener { location ->
            if (fixSource !== source || gpsInjector == null) return@LocationListener
            val fixNs = location.elapsedRealtimeNanos
            if (fixNs <= lastSystemFixNs) return@LocationListener
            val now = SystemClock.elapsedRealtime()
            val ageNs = SystemClock.elapsedRealtimeNanos() - fixNs
            if (ageNs !in 0L..POSITION_FRESH_MS * 1_000_000L) return@LocationListener
            val fresh = ageNs < SPEED_FRESH_NS
            val fine = location.provider == android.location.LocationManager.GPS_PROVIDER ||
                location.provider == FUSED_PROVIDER
            if (fine) {
                if (fresh) lastFineLocAt = now
            } else if (lastFineLocAt != 0L && now - lastFineLocAt < COARSE_LOC_BACKOFF_MS) {
                // 精定位活跃：忽略粗定位 fix（大跳变来源）
                return@LocationListener
            }
            lastSystemFixNs = fixNs
            val fix = toCruiseFix(location, coarse = !fine)
            if (CarSensorRelay.speedMps.value == null && fine && fresh && location.hasSpeed()) {
                updateSpeed(location.speed, fix.coord.latitude, fix.coord.longitude, authoritative = false)
            }
            if (fine) lastPhoneGps = fix
            val car = CarSensorRelay.location.value?.takeIf { isRecent(it.time) }
            if (car == null || (!hasUsableAccuracy(car) && isPrecise(fix))) {
                offerGpsFix("sys", fix)
            }
        }
        // 只接实时回调；旧 lastKnown 回放可能把停车态锁在断开前的位置。
        gpsInjector = listener
        if (!SystemLocations.request(appContext, listener, seed = false, minDistanceMeters = 0f)) {
            gpsInjector = null
        }
    }

    /** 车表读数不依赖系统 GPS 回调；停车锚点用最近的巡航位置。 */
    private fun updateCarSpeed(mps: Float) {
        val coord = currentLocation()?.coord
        updateSpeed(mps, coord?.latitude ?: 0.0, coord?.longitude ?: 0.0, authoritative = true)
    }

    /** 车表与 GPS 经过同一停车判定，速度和停车态在同一拍发布。 */
    private fun updateSpeed(mps: Float, lat: Double, lng: Double, authoritative: Boolean) {
        val speed = (mps * 3.6f).coerceAtLeast(0f)
        val stopped = standstillGate.update(lat, lng, speed, SystemClock.elapsedRealtime(), authoritative)
        _state.value = _state.value.copy(speedKmh = if (stopped) 0 else speed.toInt(), standstill = stopped)
    }

    /** 系统与车机原始定位都只在入巡航流时转换一次；引擎坐标已经是 GCJ-02。 */
    private fun toCruiseFix(location: Location, coarse: Boolean = false): AMapNaviLocation {
        val gcj = CoordConverter.wgs84ToGcj02(location.latitude, location.longitude)
        return AMapNaviLocation().apply {
            coord = com.amap.api.navi.model.NaviLatLng(gcj.lat, gcj.lng)
            setTime(location.time)
            locationType = if (coarse) NETWORK_LOCATION else 0
            accuracy = if (location.hasAccuracy()) location.accuracy else Float.POSITIVE_INFINITY
            speed = location.speed
            if (location.hasBearing() && location.speed > 1.4f) {
                bearing = location.bearing
                roadBearing = location.bearing
            }
        }
    }

    /** 新鲜精定位能纠正引擎陈旧坐标、网络定位或明显错路；正常道路吸附继续由引擎提供。 */
    private fun offerGpsFix(source: String, fix: AMapNaviLocation) {
        if (!isRecent(fix.time)) return
        val phone = lastPhoneGps?.takeIf { isRecent(it.time) && isPrecise(it) }
        if (source == "carhw" && !isPrecise(fix) && phone != null) return
        val current = _location.value
        val replacesEngine = lastPublishedSource == "engine" && isPrecise(fix) &&
            current != null && !engineAgreesWithGps(current, fix)
        if (!fixSource.acceptSystem(SystemClock.elapsedRealtime(), replacesEngine)) return
        if (replacesEngine) android.util.Log.i("CruiseSession", "engine position disagrees with $source GPS")
        publishFix(source, fix)
        FixLog.log(source, fix.coord.latitude, fix.coord.longitude,
            "acc=${fix.accuracy} type=${fix.locationType}")
    }

    private fun hasUsableAccuracy(location: Location): Boolean =
        location.hasAccuracy() && location.accuracy in 0f..40f

    private fun isPrecise(fix: AMapNaviLocation): Boolean =
        fix.locationType != NETWORK_LOCATION && fix.accuracy in 0f..40f

    private fun engineAgreesWithGps(engine: AMapNaviLocation, gps: AMapNaviLocation): Boolean {
        val a = engine.coord
        val b = gps.coord
        return isRecent(engine.time) && engine.locationType != NETWORK_LOCATION &&
            haversineMeters(a.latitude, a.longitude, b.latitude, b.longitude) <= 80.0
    }

    /** 结束巡航并复位状态。 */
    fun stop() {
        aimlessListener?.let { navi?.removeAimlessModeListener(it) }
        naviListener?.let { navi?.removeAMapNaviListener(it) }
        gpsInjector?.let { listener ->
            try {
                locationManager?.removeUpdates(listener)
            } catch (_: Exception) {
            }
        }
        statsScope?.cancel()
        statsScope = null
        gpsInjector = null
        locationManager = null
        pendingEmulator = false
        speedFromGps = false
        fixSource = CruiseFixSource()
        lastPublishedSource = null
        lastPhoneGps = null
        lastEngineFixMs = 0L
        lastFineLocAt = 0L
        limitAnchor = null
        standstillGate.reset()
        aimlessListener = null
        naviListener = null
        navi?.let { n ->
            runCatching { n.stopNavi() }
            // v11 引擎 GPS 不随 stopNavi 自收，须对称 stopGPS 防空转
            runCatching { n.stopGPS() }
        }
        navi = null
        _active.value = false
        _state.value = CruiseState()
        // 同 NaviSession：清残留位置，防停止后消费方取到断开前旧坐标回跳
        _location.value = null
    }

    /** 两点球面距离（米）。 */
    private fun haversineMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
            Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
            Math.sin(dLng / 2) * Math.sin(dLng / 2)
        return 2 * r * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))
    }

    private fun attach(navi: AMapNavi) {
        val aimless = object : AimlessModeListener {
            override fun onUpdateTrafficFacility(facilities: Array<AMapNaviTrafficFacilityInfo>?) {
                updateCameras(facilities)
            }

            override fun onUpdateAimlessModeElecCameraInfo(cameras: Array<AMapNaviTrafficFacilityInfo>?) {
                updateCameras(cameras)
            }

            override fun updateAimlessModeStatistics(stat: AimLessModeStat?) {
                stat ?: return
                _state.value = _state.value.copy(
                    distanceMeters = stat.aimlessModeDistance,
                    durationSeconds = stat.aimlessModeTime
                )
            }

            override fun updateAimlessModeCongestionInfo(info: AimLessModeCongestionInfo?) {
                info ?: return
                _state.value = _state.value.copy(
                    congestion = CongestionAlert(
                        roadName = info.roadName.orEmpty(),
                        lengthMeters = info.length,
                        status = info.congestionStatus
                    )
                )
            }
        }
        val simple = object : SimpleNaviListener() {
            override fun onCalculateRouteSuccess(ids: IntArray) {
                if (pendingEmulator) {
                    pendingEmulator = false
                    navi.startNavi(com.amap.api.navi.enums.NaviType.EMULATOR)
                }
            }

            override fun onLocationChange(location: AMapNaviLocation?) {
                val fix = location ?: return
                if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                    handleEngineFix(this, fix)
                } else {
                    locationHandler.post { handleEngineFix(this, fix) }
                }
            }

            override fun onNaviInfoUpdate(info: NaviInfo) {
                // NaviInfo.currentSpeed 已是 km/h，勿再乘 3.6。真机 CRUISE 态该值不可靠
                // （恒 0）→ 速度取系统 GPS（见 [registerGpsStats]）；EMULATOR 用引擎值
                _state.value = if (speedFromGps) {
                    _state.value.copy(roadName = info.currentRoadName.orEmpty())
                } else {
                    _state.value.copy(
                        speedKmh = info.currentSpeed,
                        roadName = info.currentRoadName.orEmpty()
                    )
                }
            }
        }
        aimlessListener = aimless
        naviListener = simple
        navi.addAimlessModeListener(aimless)
        navi.addAMapNaviListener(simple)
    }

    private val locationHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /** 跟系统定位回调在同一线程仲裁，丢弃上个巡航会话的在途回调。 */
    private fun handleEngineFix(listener: SimpleNaviListener, fix: AMapNaviLocation) {
        if (naviListener !== listener) return
        val coord = fix.coord ?: return
        if (speedFromGps) {
            val fixTime = fix.time
            if (!isRecent(fixTime) || fixTime <= lastEngineFixMs) return
            lastEngineFixMs = fixTime
            val gps = CarSensorRelay.location.value?.takeIf { isRecent(it.time) }
                ?.let { toCruiseFix(it) }?.takeIf(::isPrecise)
                ?: lastPhoneGps?.takeIf { isRecent(it.time) && isPrecise(it) }
            if (!fixSource.acceptEngine(SystemClock.elapsedRealtime(),
                    agreesWithGps = gps == null || engineAgreesWithGps(fix, gps))) return
        }
        publishFix("engine", fix)
        FixLog.log("engine", coord.latitude, coord.longitude,
            "spd=${fix.speed} type=${fix.locationType} age=${System.currentTimeMillis() - fix.time}ms")
    }

    private fun updateCameras(cameras: Array<AMapNaviTrafficFacilityInfo>?) {
        val alerts = cameras.orEmpty().map {
            CameraAlert(type = it.type, distanceMeters = it.distance, limitKmh = it.limitSpeed)
        }
        // 限速棘轮（对齐 NaviSession.updateLimit 语义）：Aimless 回调只含"前方电子眼"，
        // 经过即从数组消失——若随回调清零，超速变色只在测速点前后短暂闪现（区间
        // 测速/连续限速路段断档）。无新限速时保留旧值；新值覆盖时更新衰减锚点，
        // 由 [decayLimitIfStale] 按距离过期。
        val nextLimit = alerts.firstOrNull { c -> c.limitKmh > 0 }?.limitKmh
        if (nextLimit != null) {
            limitAnchor = _location.value?.coord?.let { it.latitude to it.longitude }
        }
        _state.value = _state.value.copy(
            cameras = alerts,
            limitKmh = nextLimit ?: _state.value.limitKmh
        )
    }

    /** 限速棘轮的距离衰减：距锚点超过 [LIMIT_DECAY_METERS] 清零，防旧值误挂。
     *  挂在 [CruiseSession.location] 流汇聚点（引擎+系统 GPS 两路位置都经过）。 */
    private fun decayLimitIfStale(lat: Double, lng: Double) {
        if (_state.value.limitKmh <= 0) {
            limitAnchor = null
            return
        }
        val anchor = limitAnchor
        if (anchor == null) {
            // 限速先于首个位置到达（罕见窗口）：首位置补锚
            limitAnchor = lat to lng
            return
        }
        if (haversineMeters(anchor.first, anchor.second, lat, lng) > LIMIT_DECAY_METERS) {
            limitAnchor = null
            _state.value = _state.value.copy(limitKmh = 0)
        }
    }

    /** 粗定位（network）让位窗口（毫秒）：精定位停更超过此时长才采纳。 */
    private const val COARSE_LOC_BACKOFF_MS = 15000L

    /** fix 新鲜度判定（纳秒）：超过此龄的 fix（seed 回放的 lastKnown）不参与车速。 */
    private const val SPEED_FRESH_NS = 3_000_000_000L
    private const val POSITION_FRESH_MS = 5_000L
    private const val NETWORK_LOCATION = 1

    /**
     * 限速棘轮的过期保护（米）：距拿到限速值的锚点超过此距离即清零。Aimless 回调
     * 只含前方电子眼（无路段限速流），棘轮若永不失效会把限速路段的值误挂到无限速
     * 道路（超速红环误报）。5km ≈ 电子眼提示的典型作用范围。
     */
    private const val LIMIT_DECAY_METERS = 5000.0

    /** 系统 FUSED provider 名（`LocationManager.FUSED_PROVIDER` 为 API 31+ 常量，字面量全版本安全）。 */
    private const val FUSED_PROVIDER = "fused"
}
