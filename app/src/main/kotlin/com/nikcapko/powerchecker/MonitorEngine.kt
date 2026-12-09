package com.nikcapko.powerchecker

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class LogItem(val time: Long, val on: Boolean, val score: Float)
data class LedEvent(val time: Long, val on: Boolean, val score: Float)

data class DetectionState(
    val score: Float = 0f,
    val meanLuma: Float = 0f,
    val ledOn: Boolean? = null,
    val changes: Int = 0,
    val log: List<LogItem> = emptyList(),
    val lastFrameAt: Long = 0L
)

object MonitorEngine {

    val settings = MutableStateFlow(Settings())
    val state = MutableStateFlow(DetectionState())

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()
    fun markRunning(v: Boolean) {
        _running.value = v
    }

    private val _events = MutableSharedFlow<LedEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<LedEvent> = _events

    /** Интервал между анализируемыми кадрами: экран вкл — чаще, выкл — экономно. */
    @Volatile
    var frameIntervalMs = 80L

    private var beeper: Beeper? = null
    private var settingsLoaded = false

    fun attach(context: Context) {
        if (beeper == null) beeper = Beeper(context.applicationContext)
        SettingsStore.init(context)
        if (!settingsLoaded) {
            settings.value = SettingsStore.load()
            settingsLoaded = true
        }
    }

    val analyzer = LedAnalyzer({ settings.value }, { frameIntervalMs }, ::onFrame)

    private var smoothed = 0f
    private var stable: Boolean? = null
    private var candidate: Boolean? = null
    private var streak = 0

    // --- API настроек для UI ---
    fun setViewSize(w: Int, h: Int) {
        // транзитные поля: не сохраняем в prefs
        settings.update { it.copy(viewWidth = w, viewHeight = h) }
    }

    fun setRoi(cx: Float, cy: Float) = update {
        it.copy(roi = Roi(cx.coerceIn(0f, 1f), cy.coerceIn(0f, 1f), it.roi?.r ?: 0.06f))
    }

    fun setRadius(r: Float) = update { it.copy(roi = (it.roi ?: Roi(0.5f, 0.5f, r)).copy(r = r)) }
    fun setThreshold(t: Float) = update { it.copy(threshold = t, calibOff = null, calibOn = null) }
    fun toggleSound() = update { it.copy(sound = !it.sound) }
    fun toggleVibrate() = update { it.copy(vibrate = !it.vibrate) }
    fun toggleMonitoring() {
        update { it.copy(monitoring = !it.monitoring) }; resetState()
    }
    fun setOnDuration(ms: Int) = update { it.copy(onDurationMs = ms.coerceIn(300, 10_000)) }
    fun stopSound() { beeper?.stop() }
    fun toggleKeepScreenOn() = update { it.copy(keepScreenOn = !it.keepScreenOn) }
    fun testBeep() = beeper?.signal(
        ledOn = true, sound = true, vibrate = false,
        onDurationMs = settings.value.onDurationMs
    )
    fun resetCalibration() = update { it.copy(calibOff = null, calibOn = null) }

    fun calibrate(on: Boolean) {
        val score = state.value.score
        settings.update { s ->
            val off = if (on) s.calibOff else score
            val onV = if (on) score else s.calibOn
            val thr =
                if (off != null && onV != null && onV > off) off + 0.6f * (onV - off) else s.threshold
            s.copy(calibOff = off, calibOn = onV, threshold = thr)
        }
        SettingsStore.save(settings.value)
    }

    fun resetState() {
        stable = null; candidate = null; streak = 0; smoothed = 0f
        state.update { it.copy(ledOn = null, score = 0f) }
    }

    private fun update(f: (Settings) -> Settings) {
        settings.update(f)
        SettingsStore.save(settings.value)
    }

    // --- машина состояний (вызывается из потока анализатора) ---
    private fun onFrame(f: Frame) {
        val ts = SystemClock.elapsedRealtime()
        if (!f.roiValid) {
            state.update { it.copy(lastFrameAt = ts) }
            return
        }
        val s = settings.value
        smoothed = if (smoothed == 0f) f.score else smoothed * 0.5f + f.score * 0.5f

        var event: Boolean? = null
        if (s.monitoring) {
            val onThr = s.threshold
            val offThr = s.threshold * (1f - s.hysteresis)
            val c = when {
                smoothed >= onThr -> true
                smoothed <= offThr -> false
                else -> stable
            }
            if (c != null && c != stable) {
                if (c == candidate) streak++ else {
                    candidate = c; streak = 1
                }
                if (streak >= s.confirmFrames) {
                    val prev = stable
                    stable = c; candidate = null; streak = 0
                    if (prev != null) event = c
                }
            } else {
                candidate = null; streak = 0
            }
        }

        val now = System.currentTimeMillis()
        state.update { st ->
            st.copy(
                score = smoothed,
                meanLuma = f.meanLuma,
                ledOn = stable,
                lastFrameAt = SystemClock.elapsedRealtime(),
                changes = st.changes + if (event != null) 1 else 0,
                log = if (event != null) (listOf(
                    LogItem(
                        now,
                        event,
                        smoothed
                    )
                ) + st.log).take(50) else st.log
            )
        }
        if (event != null) {
            beeper?.signal(event, s.sound, s.vibrate, s.onDurationMs)   // ← 4-й аргумент
            _events.tryEmit(LedEvent(now, event, smoothed))
        }
    }
}
