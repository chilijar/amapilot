package com.amapilot.auto

import android.location.Location
import android.os.SystemClock
import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.annotations.ExperimentalCarApi
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.hardware.common.OnCarDataAvailableListener
import androidx.car.app.hardware.info.CarHardwareLocation
import androidx.car.app.hardware.info.CarInfo
import androidx.car.app.hardware.info.CarSensors
import androidx.car.app.hardware.info.Speed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 车机传感器中继（进程级单例，手机/车机屏同进程共享）：把 Android Auto 宿主回传的
 * 车辆 GPS（车顶天线）与车速表数据广播给消费端——地图定位层
 * （[com.amapilot.map.carAwareGpsSource]）、巡航速度（[com.amapilot.navigation.CruiseSession]）
 * 与算路起点兜底（[CarRouteStarter]）。
 *
 * 通道 = Car App Library [CarHardwareManager]（AA 6.7+ 投影即支持；DHU 控制台
 * `location`/`speed` 命令可模拟，真车可用性逐车型不同）。**三层保护**：
 * - 启动保护：宿主过老（getCarService 失败）/注册异常/车型未回传
 *   （[CarValue.STATUS_UNIMPLEMENTED] / [CarValue.STATUS_UNAVAILABLE]）→ 流恒 null，
 *   消费端原样回落手机系统 GPS，零行为差异；
 * - 运行保护：车流停更超 [STALE_MS]（车机断开/宿主回收 Surface）→ watchdog 置
 *   null，消费端即时回落；车流恢复后自动切回车源；
 * - 自愈：AA 闪断/宿主静默复位（双 bind/resetHosts，无 ON_STOP/ON_START 可挂，
 *   见 HostDispatchHealer 同族问题）会吞掉宿主侧监听注册——曾收到数据但停更超
 *   [REHEAL_AFTER_MS] → 按退避 remove+add 重挂，恢复后升回车源；正常闪断走
 *   ON_STOP/ON_START 的 stop/start 重建路径，两条通道殊途同归。
 *
 * 位置为 WGS84 原值（消费端按需转 GCJ-02）；车速取车表 raw 值（m/s，非 display 值，
 * 后者刻意调高显示不作超速判据）。
 */
@OptIn(ExperimentalCarApi::class)
object CarSensorRelay {

    private const val TAG = "CarSensorRelay"

    /** 车流新鲜度上限：停更超时即判断供（watchdog [WATCHDOG_MS] 步进检查）。 */
    private const val STALE_MS = 8_000L

    /** 新鲜度巡检周期。 */
    private const val WATCHDOG_MS = 2_000L

    /** 自愈阈值：曾收到数据但停更超此时长 → 疑似宿主静默复位吞了监听器。 */
    private const val REHEAL_AFTER_MS = 15_000L

    /** 自愈重注册的退避间隔。 */
    private const val REHEAL_EVERY_MS = 10_000L

    /** 自愈尝试上限（约 [REHEAL_EVERY_MS]×10 = 100s）：防「车源真死」态日志噪音；
     *  数据恢复即清零重计。 */
    private const val MAX_HEAL_ATTEMPTS = 10

    /** 车辆 GPS（WGS84；null = 车源未启动/不可用/已过期，回落手机）。 */
    private val _location = MutableStateFlow<Location?>(null)
    val location: StateFlow<Location?> = _location

    /** 车速表速度（m/s；null = 车源未启动/不可用/已过期，回落系统 GPS speed）。 */
    private val _speedMps = MutableStateFlow<Float?>(null)
    val speedMps: StateFlow<Float?> = _speedMps

    /** 探测结果（诊断用）：null = 未探测；false = 接口不可用；true = 已收到车数据。 */
    val available = MutableStateFlow<Boolean?>(null)

    private var executor: ExecutorService? = null
    private var scope: CoroutineScope? = null
    private var sensors: CarSensors? = null
    private var info: CarInfo? = null
    private var locListener: OnCarDataAvailableListener<CarHardwareLocation>? = null
    private var speedListener: OnCarDataAvailableListener<Speed>? = null

    /** 最近一拍车位置/车速的 elapsedRealtime（0 = 从未）。 */
    private var lastLocAt = 0L
    private var lastSpeedAt = 0L

    /** 不可用只记一次（防日志风暴）。 */
    private var unavailableLogged = false

    /** 已留痕的车速回调数（通道诊断，首 3 次）。 */
    private var speedSeen = 0

    /** 会话代（start/stop 递增）：旧代监听器在 stop 后的回调直接丢弃，防竞写已清空的流。 */
    @Volatile
    private var generation = 0

    /** 上次自愈重注册时间（0 = 从未）。 */
    private var lastHealAt = 0L

    /** 连续自愈次数（数据恢复清零；达上限暂停，等生命周期/数据事件重启）。 */
    private var healAttempts = 0

    /**
     * 启动车源（幂等；挂 [NavigationSession] 的 ON_START）。
     * 任何失败都只是 [available]=false + 一条日志，流保持 null = 消费端回落手机。
     */
    fun start(carContext: CarContext) {
        if (scope != null) return
        val gen = ++generation
        val exec = Executors.newSingleThreadExecutor { r ->
            Thread(r, "CarSensorRelay")
        }
        val hardware = runCatching {
            carContext.getCarService(CarHardwareManager::class.java)
        }.onFailure { Log.w(TAG, "getCarService(CarHardwareManager) failed: $it") }
            .getOrNull()
        if (hardware == null) {
            Log.w(TAG, "CarHardwareManager unavailable (host too old?) -> phone GPS fallback")
            available.value = false
            unavailableLogged = true
            exec.shutdown()
            return
        }
        executor = exec
        sensors = hardware.carSensors
        info = hardware.carInfo

        val locL = object : OnCarDataAvailableListener<CarHardwareLocation> {
            override fun onCarDataAvailable(data: CarHardwareLocation) {
                if (gen != generation) return // 旧代在途回调：已 stop，丢弃防竞写
                onCarLocation(data.location)
            }
        }
        val spdL = object : OnCarDataAvailableListener<Speed> {
            override fun onCarDataAvailable(data: Speed) {
                if (gen != generation) return
                onCarSpeed(data.rawSpeedMetersPerSecond)
            }
        }
        locListener = locL
        speedListener = spdL
        // RequiresCarApi(3)：老宿主直接抛 → 该路 null 化，另一路照常
        runCatching { sensors?.addCarHardwareLocationListener(CarSensors.UPDATE_RATE_NORMAL, exec, locL) }
            .onFailure { Log.w(TAG, "addCarHardwareLocationListener failed: $it") }
        runCatching { info?.addSpeedListener(exec, spdL) }
            .onFailure { Log.w(TAG, "addSpeedListener failed: $it") }

        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also {
            it.launch {
                while (isActive) {
                    delay(WATCHDOG_MS)
                    val now = SystemClock.elapsedRealtime()
                    if (_location.value != null && lastLocAt > 0 && now - lastLocAt > STALE_MS) {
                        Log.i(TAG, "car location stale ${now - lastLocAt}ms -> fallback")
                        _location.value = null
                    }
                    if (_speedMps.value != null && lastSpeedAt > 0 && now - lastSpeedAt > STALE_MS) {
                        _speedMps.value = null
                    }
                    // 自愈重注册：曾收到数据但停更超阈值 = 宿主静默复位吞了监听器
                    //（AA 双 bind/resetHosts 无生命周期事件可挂，对齐 HostDispatchHealer
                    // 场景）——remove+add 重建；从未收到过数据（车型不支持）不自愈。
                    // 期间宿主 binder 失败由 runCatching 吞掉，按退避间隔重试。
                    val lastData = maxOf(lastLocAt, lastSpeedAt)
                    if (lastData > 0 && now - lastData > REHEAL_AFTER_MS &&
                        now - lastHealAt > REHEAL_EVERY_MS && healAttempts < MAX_HEAL_ATTEMPTS
                    ) {
                        reRegister(silentMs = now - lastData)
                    }
                }
            }
        }
        Log.i(TAG, "started (car sensors + speed listeners registered)")
    }

    /** 自愈：重挂两路监听器（silent 毫秒 = 数据停更时长，仅诊断日志用）。 */
    private fun reRegister(silentMs: Long) {
        lastHealAt = SystemClock.elapsedRealtime()
        healAttempts++
        if (healAttempts == MAX_HEAL_ATTEMPTS) {
            Log.i(TAG, "heal attempts exhausted ($healAttempts) - pausing until data/lifecycle resumes")
        }
        val sensors = this.sensors ?: return
        val info = this.info ?: return
        val locL = locListener ?: return
        val spdL = speedListener ?: return
        val exec = executor ?: return
        runCatching { sensors.removeCarHardwareLocationListener(locL) }
        runCatching { info.removeSpeedListener(spdL) }
        runCatching { sensors.addCarHardwareLocationListener(CarSensors.UPDATE_RATE_NORMAL, exec, locL) }
            .onFailure { Log.w(TAG, "heal: addCarHardwareLocationListener failed: $it") }
        runCatching { info.addSpeedListener(exec, spdL) }
            .onFailure { Log.w(TAG, "heal: addSpeedListener failed: $it") }
        Log.i(TAG, "car listeners re-registered after ${silentMs / 1000}s silence (host reset heal)")
    }

    /** 停止并清流（挂 ON_STOP/ON_DESTROY：断开即全端回落手机 GPS）。 */
    fun stop() {
        generation++ // 旧代在途回调失效
        runCatching { locListener?.let { sensors?.removeCarHardwareLocationListener(it) } }
        runCatching { speedListener?.let { info?.removeSpeedListener(it) } }
        scope?.cancel()
        scope = null
        executor?.shutdown()
        executor = null
        sensors = null
        info = null
        locListener = null
        speedListener = null
        _location.value = null
        _speedMps.value = null
        available.value = null
        lastLocAt = 0L
        lastSpeedAt = 0L
        unavailableLogged = false
        speedSeen = 0
        lastHealAt = 0L
        healAttempts = 0
        Log.i(TAG, "stopped")
    }

    /** 车辆位置回调：SUCCESS 且带值 → 更新流；UNIMPLEMENTED/UNAVAILABLE → 判不可用。 */
    private fun onCarLocation(value: CarValue<Location>) {
        when (value.status) {
            CarValue.STATUS_SUCCESS -> value.value?.let { loc ->
                lastLocAt = SystemClock.elapsedRealtime()
                available.value = true
                healAttempts = 0 // 车流恢复：自愈计数重开
                _location.value = loc
                // 诊断（与 engine/sys/mapLayer 同 GCJ 基准）：车机 GPS 写入方
                runCatching {
                    val gcj = com.amapilot.share.CoordConverter.wgs84ToGcj02(
                        loc.latitude, loc.longitude
                    )
                    com.amapilot.map.FixLog.log(
                        "car", gcj.lat, gcj.lng,
                        "acc=${loc.accuracy} spd=${loc.speed} brg=${loc.bearing}"
                    )
                }
                unavailableLogged = false
            } ?: unavailable("car location SUCCESS but null value")

            CarValue.STATUS_UNIMPLEMENTED -> unavailable("car location UNIMPLEMENTED")
            CarValue.STATUS_UNAVAILABLE -> unavailable("car location UNAVAILABLE")
            // STATUS_UNKNOWN：宿主尚未取到值，静默等待
        }
    }

    /** 车速回调：raw 值（m/s） SUCCESS 且非 null 才更新。 */
    private fun onCarSpeed(value: CarValue<Float>) {
        // 通道诊断：首 3 次回调留痕（DHU/真车判读速度通道是否回传、值形态）
        if (speedSeen < 3) {
            speedSeen++
            Log.i(TAG, "car speed callback #$speedSeen status=${value.status} raw=${value.value}")
        }
        when (value.status) {
            CarValue.STATUS_SUCCESS -> value.value?.let { mps ->
                lastSpeedAt = SystemClock.elapsedRealtime()
                available.value = true
                healAttempts = 0
                _speedMps.value = mps
                unavailableLogged = false
            } ?: unavailable("car speed SUCCESS but null value")

            CarValue.STATUS_UNIMPLEMENTED -> unavailable("car speed UNIMPLEMENTED")
            CarValue.STATUS_UNAVAILABLE -> unavailable("car speed UNAVAILABLE")
        }
    }

    /** 不可用统一出口：只记一次日志，null 化流让消费端回落手机。 */
    private fun unavailable(reason: String) {
        _location.value = null
        _speedMps.value = null
        available.value = false
        if (!unavailableLogged) {
            Log.i(TAG, "$reason -> phone GPS fallback")
            unavailableLogged = true
        }
    }
}
