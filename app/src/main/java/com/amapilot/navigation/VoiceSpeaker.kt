package com.amapilot.navigation

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.amapilot.settings.Prefs
import java.util.Locale

/**
 * 导航语音播报：系统 TTS 播放引擎广播文本（[com.amap.api.navi.AMapNaviListener.onGetNavigationText]）。
 * 开关实时读设置（[Prefs.isVoiceEnabled]）；重复文本 1 秒内去重（int/String 双回调）。
 * 引擎文本无分类字段，电子眼/限速等按关键词识别（[classifyVoiceText]）分别屏蔽；
 * 区间测速文本优先归限速提醒开关（本质限速管控，单点测速仍归电子眼）——
 * 与 [GuidanceController] 自研区间合成文案同受 [Prefs.isVoiceSpeedLimitEnabled] 管控。
 *
 * 音频通道：播报声明 [navAudioAttributes]（导航 usage）并按官方契约持有瞬时压低
 * 音频焦点（见 [requestVoiceFocus]）——AA 车机把播报送进独立导航通道而非音乐通道。
 */
object VoiceSpeaker {

    private const val TAG = "NaviVoice"

    /** 双回调重复文本的去重窗口。 */
    private const val DEDUP_WINDOW_MS = 1000L

    internal enum class VoiceCategory {
        CAMERA, SPEED_LIMIT, LANE, STRAIGHT, FACILITY, NORMAL
    }

    private val CAMERA_KEYWORDS = listOf("拍照", "电子眼", "探头", "测速", "摄像头", "违章")

    private val SPEED_KEYWORDS = listOf("限速", "超速")

    /** 区间测速文本（优先于 [CAMERA_KEYWORDS] 的"测速"命中，归限速提醒管控）。 */
    private val INTERVAL_PATTERN = Regex("区间测速|区间限速")

    private val LANE_KEYWORDS = listOf("车道")

    /** 转向动词：含这些词的文本算转向播报，不归 LANE（否则关车道会连转向一起静音）。 */
    private val TURN_KEYWORDS = listOf("左转", "右转", "掉头", "转弯")

    private val FACILITY_KEYWORDS = listOf("服务区", "隧道", "收费站", "停车场")

    /** "继续直行/继续行驶"类途中提醒（机动路口直行指令不含"继续/保持"）。 */
    private val STRAIGHT_PATTERN = Regex("继续.{0,8}直行|保持.{0,8}直行|继续沿|继续行驶|继续前行")

    private var appContext: Context? = null
    private var tts: TextToSpeech? = null

    @Volatile
    private var ready = false

    private var lastText: String = ""
    private var lastAt = 0L

    /**
     * 导航播报音频属性：[AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE]。
     * AA 宿主按 usage 分流：该 usage 进车机「导航」通道（独立导航音量、车机自动
     * 压低其他音源），USAGE_MEDIA 进「音乐」通道。TTS 缺省 = USAGE_MEDIA（AOSP
     * [TextToSpeech.Engine.DEFAULT_STREAM] = STREAM_MUSIC）会被当音乐混音、与
     * 音乐抢同一音量轴，故显式声明导航语义；手机本地该 usage 仍映射媒体流，
     * 单机音量行为不变。语音助手走独立 voice-search 通道，与此无关。
     */
    private val navAudioAttributes: AudioAttributes by lazy {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }

    private var audioManager: AudioManager? = null

    /** 播报期间持有的瞬时音频焦点（播完即还；null = 未持有）。 */
    @Volatile
    private var focusRequest: AudioFocusRequest? = null

    /**
     * 当前活跃播报的 utteranceId：仅在其完成回调时释放焦点——QUEUE_FLUSH 打断
     * 旧播报时 onStop 来自旧 id，焦点须留给刚接管的新播报。
     */
    @Volatile
    private var activeUtteranceId: String? = null

    /**
     * 播报结束（完成/失败/被打断）归还音频焦点。回调可能晚于下一次 speak 的
     * 接管（见 [activeUtteranceId]），故按 id 匹配当前播报才释放。
     */
    private val utteranceListener: UtteranceProgressListener by lazy {
        object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) = releaseFocusIfCurrent(utteranceId)

            override fun onError(utteranceId: String?) = releaseFocusIfCurrent(utteranceId)

            override fun onStop(utteranceId: String?, interrupted: Boolean) =
                releaseFocusIfCurrent(utteranceId)

            private fun releaseFocusIfCurrent(id: String?) {
                if (id != null && id == activeUtteranceId) {
                    activeUtteranceId = null
                    abandonVoiceFocus()
                }
            }
        }
    }

    /** 导航会话开始时初始化 TTS 引擎（无论开关状态，支持中途开启）。 */
    fun start(context: Context) {
        if (tts != null) return
        appContext = context.applicationContext
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.CHINA
                ready = true
            } else {
                Log.w(TAG, "TTS init failed: $status")
            }
        }
        // 均为客户端侧字段写入（AOSP 实证），引擎就绪前后调用等效
        tts?.setAudioAttributes(navAudioAttributes)
        tts?.setOnUtteranceProgressListener(utteranceListener)
    }

    /** 播报一段文本：按分类读开关，新播报打断未播完的旧文本。 */
    fun speak(text: String?) = speakInternal(text, bypassConcise = false)

    /** 合成播报（[GuidanceController]）：绕过简洁静音（主开关/去重仍生效）。 */
    fun speakForce(text: String?) = speakInternal(text, bypassConcise = true)

    private fun speakInternal(text: String?, bypassConcise: Boolean) {
        if (text.isNullOrBlank()) return
        val category = classifyVoiceText(text)
        Log.d(TAG, "speak [$category]: $text")
        if (!ready) return
        val context = appContext ?: return
        if (!Prefs.isVoiceEnabled(context)) return
        val allowed = when (category) {
            VoiceCategory.CAMERA -> Prefs.isVoiceCameraEnabled(context)
            VoiceCategory.SPEED_LIMIT -> Prefs.isVoiceSpeedLimitEnabled(context)
            // 车道/继续直行/设施：详细=引擎原文，简洁=静音（由合成器替代）
            VoiceCategory.LANE,
            VoiceCategory.STRAIGHT,
            VoiceCategory.FACILITY -> !Prefs.isVoiceConcise(context)
            VoiceCategory.NORMAL -> true
        }
        if (!allowed) return
        // 简洁模式：引擎转向类文本静音（由 GuidanceController 合成），安全/终点放行
        if (!bypassConcise &&
            isConciseSuppressed(text, category, Prefs.isVoiceConcise(context))
        ) {
            return
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (text == lastText && now - lastAt < DEDUP_WINDOW_MS) return
        lastText = text
        lastAt = now
        val utteranceId = "navi_$now"
        requestVoiceFocus()
        activeUtteranceId = utteranceId
        val queued = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            ?: TextToSpeech.ERROR
        if (queued == TextToSpeech.ERROR) {
            // 请求未被引擎接收（不会有播报完成回调），焦点即时归还
            activeUtteranceId = null
            abandonVoiceFocus()
        }
    }

    /**
     * 官方导航播报契约（developer.android.com/training/cars/apps/navigation
     * 「Provide audio guidance」）：以导航 usage 请求瞬时+压低型音频焦点，
     * 播报期间音乐让路、播完归还。被拒（失败/延迟）仍照常播报——安全播报
     * 优先于焦点礼仪；延迟授予的请求同样记账，结束后对称归还。焦点变化不
     * 监听：播报本身瞬时（秒级），并发混音由车机按通道处理。
     */
    private fun requestVoiceFocus() {
        if (focusRequest != null) return
        val context = appContext ?: return
        val am = audioManager
            ?: (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
                .also { audioManager = it }
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(navAudioAttributes)
            .setOnAudioFocusChangeListener { }
            .build()
        when (am.requestAudioFocus(request)) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            AudioManager.AUDIOFOCUS_REQUEST_DELAYED,
            -> focusRequest = request
        }
    }

    private fun abandonVoiceFocus() {
        val request = focusRequest ?: return
        focusRequest = null
        audioManager?.abandonAudioFocusRequest(request)
    }

    /** 安全/终点类关键词：简洁模式下不静音。 */
    private val ESSENTIAL_KEYWORDS = listOf("到达", "目的地", "重新规划", "偏航", "新路线", "改道")

    /** 简洁模式是否静音该引擎文本（仅转向类 NORMAL；安全/终点放行）。 */
    internal fun isConciseSuppressed(
        text: String,
        category: VoiceCategory,
        concise: Boolean,
    ): Boolean = concise &&
        category == VoiceCategory.NORMAL &&
        ESSENTIAL_KEYWORDS.none { text.contains(it) }

    /** 停止当前播报（保留引擎，导航会话内使用）。焦点直接归还，不依赖引擎回调。 */
    fun stop() {
        tts?.stop()
        activeUtteranceId = null
        abandonVoiceFocus()
    }

    /** 释放 TTS 引擎（导航会话结束）。 */
    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
        lastText = ""
        activeUtteranceId = null
        abandonVoiceFocus()
    }

    /** 按关键词分类播报文本（区间测速 → 限速提醒优先；单点电子眼其次；含"测速"归电子眼）。 */
    internal fun classifyVoiceText(text: String): VoiceCategory = when {
        INTERVAL_PATTERN.containsMatchIn(text) -> VoiceCategory.SPEED_LIMIT
        CAMERA_KEYWORDS.any { text.contains(it) } -> VoiceCategory.CAMERA
        SPEED_KEYWORDS.any { text.contains(it) } -> VoiceCategory.SPEED_LIMIT
        LANE_KEYWORDS.any { text.contains(it) } &&
            TURN_KEYWORDS.none { text.contains(it) } -> VoiceCategory.LANE
        FACILITY_KEYWORDS.any { text.contains(it) } -> VoiceCategory.FACILITY
        STRAIGHT_PATTERN.containsMatchIn(text) -> VoiceCategory.STRAIGHT
        else -> VoiceCategory.NORMAL
    }
}
