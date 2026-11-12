package com.nikcapko.powerchecker

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class LogItem(val time: Long, val on: Boolean, val score: Float)

data class UiState(
    val settings: Settings = Settings(),
    val score: Float = 0f,
    val meanLuma: Float = 0f,
    val ledOn: Boolean? = null,   // null = ещё не определено
    val changes: Int = 0,
    val log: List<LogItem> = emptyList()
)

class LedViewModel(app: Application) : AndroidViewModel(app) {

    private val beeper = Beeper(app)
    private val _ui = MutableStateFlow(UiState())
    val ui = _ui.asStateFlow()

    val analyzer = LedAnalyzer({ _ui.value.settings }, ::onFrame)

    private var smoothed = 0f
    private var stable: Boolean? = null
    private var candidate: Boolean? = null
    private var streak = 0

    // --- настройки ---
    fun setViewSize(w: Int, h: Int) = update { it.copy(viewWidth = w, viewHeight = h) }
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

    fun testBeep() = beeper.signal(ledOn = true, sound = true, vibrate = false)

    fun calibrate(on: Boolean) {
        val score = _ui.value.score
        _ui.update { ui ->
            val s = ui.settings
            val off = if (on) s.calibOff else score
            val onV = if (on) score else s.calibOn
            val thr = if (off != null && onV != null && onV > off)
                off + 0.6f * (onV - off) else s.threshold
            ui.copy(settings = s.copy(calibOff = off, calibOn = onV, threshold = thr))
        }
    }

    fun resetCalibration() = update { it.copy(calibOff = null, calibOn = null) }

    fun resetState() {
        stable = null; candidate = null; streak = 0; smoothed = 0f
        _ui.update { it.copy(ledOn = null) }
    }

    private inline fun update(crossinline f: (Settings) -> Settings) =
        _ui.update { it.copy(settings = f(it.settings)) }

    // --- обработка кадра ---
    private fun onFrame(f: Frame) {
        if (!f.roiValid) return
        val s = _ui.value.settings
        smoothed = if (smoothed == 0f) f.score else smoothed * 0.5f + f.score * 0.5f

        var event: Boolean? = null
        if (s.monitoring) {
            val onThr = s.threshold
            val offThr = s.threshold * (1f - s.hysteresis)
            val c = when {
                smoothed >= onThr -> true
                smoothed <= offThr -> false
                else -> stable            // «мёртвая зона» — состояние держим
            }
            if (c != null && c != stable) {
                if (c == candidate) streak++ else {
                    candidate = c; streak = 1
                }
                if (streak >= s.confirmFrames) {
                    val prev = stable
                    stable = c; candidate = null; streak = 0
                    if (prev != null) event = c   // первая фиксация — без сигнала
                }
            } else {
                candidate = null; streak = 0
            }
        }

        val now = System.currentTimeMillis()
        _ui.update { ui ->
            ui.copy(
                score = smoothed,
                meanLuma = f.meanLuma,
                ledOn = stable,
                changes = ui.changes + if (event != null) 1 else 0,
                log = if (event != null)
                    (listOf(LogItem(now, event, smoothed)) + ui.log).take(30)
                else ui.log
            )
        }
        if (event != null) beeper.signal(event, s.sound, s.vibrate)
    }

    override fun onCleared() {
        beeper.release()
    }
}