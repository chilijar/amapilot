package com.amapilot.map

import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import com.amap.api.location.AMapLocation
import com.amap.api.maps.LocationSource
import com.amapilot.auto.CarSensorRelay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 位置写入方诊断日志（进程级单例，按写入方标签独立节流）。
 *
 * 真车回归「停车回起点 / 导航冻起点」类问题时的判读器：全 app 每个向位置流
 * （或地图定位层）写坐标的调用点都经 [log] 打标签留痕——`tag` 即写入者、
 * 坐标即所写值，`adb logcat -s LocFix` 直接读出**停车后是谁在写起始点坐标**，
 * 无需推理缓存归属（高德融合 last-known / 引擎初始锚点 / 自家 seed 回放）。
 *
 * 节流：首条必记；此后位移 ≥[JUMP_M]（含任何回跳/换写入方导致的位置突变）
 * 或间隔 ≥[THROTTLE_MS] 必记——行驶中约每 4~10s 一条面包屑，停车回跳瞬间
 * 必然落日志。位移用平面近似（111320 m/°，诊断精度足够）。
 */
internal object FixLog {
    private const val THROTTLE_MS = 10_000L
    private const val JUMP_M = 100.0

    private class State(var at: Long = 0L, var lat: Double = 0.0, var lng: Double = 0.0)

    private val states = HashMap<String, State>()

    /** @param tag 写入方标签（navi/engine/sys/mapLayer…）；[extra] 携带速度/provider 等 */
    @Synchronized
    fun log(tag: String, lat: Double, lng: Double, extra: String = "") {
        val now = android.os.SystemClock.elapsedRealtime()
        val st = states.getOrPut(tag) { State() }
        val first = st.at == 0L
        val dtS = if (first) 0L else (now - st.at) / 1000L
        val d = if (first) 0.0 else planarMeters(st.lat, st.lng, lat, lng)
        if (!first && now - st.at < THROTTLE_MS && d < JUMP_M) return
        st.at = now
        st.lat = lat
        st.lng = lng
        android.util.Log.i(
            "LocFix", "$tag fix=$lat,$lng dt=${dtS}s d=${d.toInt()}m $extra"
        )
    }

    /** 两点平面近似距离（米）。 */
    private fun planarMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = (lat2 - lat1) * 111_320.0
        val dLng = (lng2 - lng1) * 111_320.0 * kotlin.math.cos(Math.toRadians(lat2))
        return kotlin.math.hypot(dLat, dLng)
    }
}

/**
 * 系统 LocationManager 聚合助手：注册全部可用 provider（GPS/网络/FUSED），
 * 室内网络兜底、室外 GPS 精准；激活时回放 lastKnownLocation 快速出首个位置。
 */
object SystemLocations {

    /** 定位权限自检（FINE 或 COARSE 任一即可），兜底权限被撤销的竞态。 */
    private fun hasLocationPermission(context: Context): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.ACCESS_FINE_LOCATION
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.ACCESS_COARSE_LOCATION
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /**
     * 向全部启用中的 provider 注册位置更新（排除 passive）。
     * 入口经 [hasLocationPermission] 自检，lint 不识别自定义守卫函数，故 SuppressLint。
     * @param seed 是否回放 lastKnownLocation（蓝点秒出）；回放值会清零 bearing/speed
     * （旧时刻快照，不能当实时 course/速度用）；做速度/里程统计应传 false——
     * 种子位置时间戳旧，与首个实时 fix 的位移差会被误算成瞬时速度
     * @return 是否至少注册成功一个 provider
     */
    @android.annotation.SuppressLint("MissingPermission")
    fun request(
        context: Context,
        listener: LocationListener,
        seed: Boolean = true,
        minDistanceMeters: Float = 1f,
    ): Boolean {
        if (!hasLocationPermission(context)) return false
        val lm =
            context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = runCatching { lm.getProviders(true) }.getOrDefault(emptyList())
            .filter { it != LocationManager.PASSIVE_PROVIDER }
            .ifEmpty { listOf(LocationManager.GPS_PROVIDER) }
        var registered = false
        providers.forEach { provider ->
            // 延迟回放缓存位置：activate() 同步期 AMap 图层未就绪会丢弃种子
            if (seed) {
                runCatching { lm.getLastKnownLocation(provider) }
                    .getOrNull()?.let { cached ->
                        // 诊断：种子回放 = 一次性写入旧缓存（嫌疑之一），带 provider 与 fix 年龄留痕
                        runCatching {
                            val ageS = (android.os.SystemClock.elapsedRealtimeNanos() -
                                cached.elapsedRealtimeNanos) / 1_000_000_000
                            android.util.Log.i(
                                "LocFix",
                                "seed provider=$provider fix=${cached.latitude},${cached.longitude} age=${ageS}s"
                            )
                        }
                        // 种子只提供位置（蓝点秒出）；bearing/speed 是旧时刻的快照，
                        // 清零防止冒充实时值（陈旧 bearing 冻结方向扇形、旧速度误判行驶态）
                        val sanitized = android.location.Location(cached).apply {
                            bearing = 0f
                            speed = 0f
                        }
                        android.os.Handler(context.mainLooper).postDelayed({
                            runCatching { listener.onLocationChanged(sanitized) }
                        }, 600L)
                    }
            }
            runCatching {
                lm.requestLocationUpdates(provider, 1000L, minDistanceMeters, listener, context.mainLooper)
                registered = true
            }
        }
        return registered
    }

    /** 取最新 lastKnownLocation 并转 GCJ-02（切屏相机预设用，避免先跳引擎默认
     *  北京再跳回的闪变）。权限守卫同 [request]。 */
    @android.annotation.SuppressLint("MissingPermission")
    fun lastKnownGcj(context: Context, maxAgeMs: Long? = null): com.amap.api.maps.model.LatLng? {
        if (!hasLocationPermission(context)) return null
        val lm =
            context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = runCatching { lm.getProviders(true) }.getOrDefault(emptyList())
            .filter { it != LocationManager.PASSIVE_PROVIDER }
        val nowNs = android.os.SystemClock.elapsedRealtimeNanos()
        val candidates = providers.mapNotNull { p ->
            runCatching { lm.getLastKnownLocation(p) }.getOrNull()
        }
        val best = if (maxAgeMs == null) {
            candidates.maxByOrNull { it.time }
        } else {
            candidates.filter { nowNs - it.elapsedRealtimeNanos in 0L..maxAgeMs * 1_000_000L }
                .filter { it.hasAccuracy() && it.accuracy <= 40f }
                .maxByOrNull { it.elapsedRealtimeNanos }
        } ?: return null
        val gcj = com.amapilot.share.CoordConverter.wgs84ToGcj02(
            best.latitude, best.longitude
        )
        return com.amap.api.maps.model.LatLng(gcj.lat, gcj.lng)
    }

    /** 注销位置更新（任意 context 拿到的 LocationManager 为同一实例）。 */
    fun cancel(context: Context, listener: LocationListener) {
        val lm =
            context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        runCatching { lm.removeUpdates(listener) }
    }

    /** 系统 [Location] 转高德 [AMapLocation]：WGS84 → GCJ-02 必须转换，
     *  否则国内有数百米系统性偏移。 */
    fun toAMapLocation(location: Location): AMapLocation {
        val gcj = com.amapilot.share.CoordConverter.wgs84ToGcj02(
            location.latitude, location.longitude
        )
        return AMapLocation("sys").apply {
            latitude = gcj.lat
            longitude = gcj.lng
            accuracy = location.accuracy
            speed = location.speed
            bearing = location.bearing
            time = location.time
            elapsedRealtimeNanos = location.elapsedRealtimeNanos
            locationType = AMapLocation.LOCATION_TYPE_GPS
        }
    }
}

/**
 * 地图定位源：系统多 provider 聚合经 [LocationSource] 驱动地图定位图层，
 * 绕开 AMap 定位 SDK 的网络定位与鉴权。
 */
fun systemGpsSource(context: Context): LocationSource {
    val appContext = context.applicationContext
    return object : LocationSource {
        private var listener: LocationSource.OnLocationChangedListener? = null
        private val sysListener = LocationListener { location ->
            // 诊断：地图 SDK 定位层写入方（蓝点），转换后留痕（与 engine/sys 同 GCJ 基准）
            runCatching {
                val gcj = com.amapilot.share.CoordConverter.wgs84ToGcj02(
                    location.latitude, location.longitude
                )
                FixLog.log("mapLayer", gcj.lat, gcj.lng, "provider=${location.provider}")
            }
            listener?.onLocationChanged(SystemLocations.toAMapLocation(location))
        }

        override fun activate(onLocationChangedListener: LocationSource.OnLocationChangedListener) {
            listener = onLocationChangedListener
            SystemLocations.request(appContext, sysListener)
        }

        override fun deactivate() {
            SystemLocations.cancel(appContext, sysListener)
            listener = null
        }
    }
}

/**
 * 车源优先的地图定位层：AA 车机 GPS（车顶天线，经 [CarSensorRelay]）新鲜时优先，
 * 其余情况与 [systemGpsSource] 行为完全一致——未连车机/宿主不支持/车型未回传/
 * 车流停更超时，流即 null 化，系统多 provider 聚合原样兜底（启动+运行双层退化）。
 *
 * 仲裁规则：车源活跃（[CarSensorRelay.location] 非 null）时系统 fix 静默让位
 * （车天线精度/多径优于舱内手机）；车源过期后下一拍系统 fix 自动接管。
 * 蓝点写入方经 FixLog 以 provider=carhw / provider=<系统名> 留痕。
 */
fun carAwareGpsSource(context: Context): LocationSource {
    val appContext = context.applicationContext
    return object : LocationSource {
        private var listener: LocationSource.OnLocationChangedListener? = null
        private var carActive = false
        private var scope: CoroutineScope? = null
        private val sysListener = LocationListener { location ->
            if (carActive) return@LocationListener // 车源活跃：系统 fix 让位
            // 诊断：地图 SDK 定位层写入方（蓝点），转换后留痕（与 engine/sys 同 GCJ 基准）
            runCatching {
                val gcj = com.amapilot.share.CoordConverter.wgs84ToGcj02(
                    location.latitude, location.longitude
                )
                FixLog.log("mapLayer", gcj.lat, gcj.lng, "provider=${location.provider}")
            }
            listener?.onLocationChanged(SystemLocations.toAMapLocation(location))
        }

        override fun activate(onLocationChangedListener: LocationSource.OnLocationChangedListener) {
            listener = onLocationChangedListener
            SystemLocations.request(appContext, sysListener)
            // 车流收集恒注册（连上车机随时升源）；null = 不可用/过期，仅清让位标记
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also {
                it.launch {
                    CarSensorRelay.location.collect { carFix ->
                        carActive = carFix != null
                        carFix ?: return@collect
                        runCatching {
                            val gcj = com.amapilot.share.CoordConverter.wgs84ToGcj02(
                                carFix.latitude, carFix.longitude
                            )
                            FixLog.log("mapLayer", gcj.lat, gcj.lng, "provider=carhw")
                        }
                        // 主线程转发（与系统源 mainLooper 回调同基准）
                        listener?.onLocationChanged(SystemLocations.toAMapLocation(carFix))
                    }
                }
            }
        }

        override fun deactivate() {
            scope?.cancel()
            scope = null
            carActive = false
            SystemLocations.cancel(appContext, sysListener)
            listener = null
        }
    }
}
