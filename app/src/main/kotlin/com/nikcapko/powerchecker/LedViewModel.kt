package com.nikcapko.powerchecker

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class UiState(
    val settings: Settings = Settings(),
    val score: Float = 0f,
    val meanLuma: Float = 0f,
    val ledOn: Boolean? = null,
    val changes: Int = 0,
    val log: List<LogItem> = emptyList(),
    val serviceRunning: Boolean = false,
)

class LedViewModel(app: Application) : AndroidViewModel(app) {
    private val e = MonitorEngine
    val ui: StateFlow<UiState> =
        combine(e.settings, e.state, e.running) { s, st, run ->
            UiState(s, st.score, st.meanLuma, st.ledOn, st.changes, st.log, run)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UiState())

    fun setViewSize(w: Int, h: Int) = e.setViewSize(w, h)
    fun setRoi(x: Float, y: Float) = e.setRoi(x, y)
    fun setRadius(r: Float) = e.setRadius(r)
    fun setThreshold(t: Float) = e.setThreshold(t)
    fun toggleSound() = e.toggleSound()
    fun toggleVibrate() = e.toggleVibrate()
    fun toggleMonitoring() = e.toggleMonitoring()
    fun toggleKeepScreenOn() = e.toggleKeepScreenOn()
    fun calibrate(on: Boolean) = e.calibrate(on)
    fun resetCalibration() = e.resetCalibration()
    fun testBeep() = e.testBeep()
    fun setOnDuration(ms: Int) = e.setOnDuration(ms)
    fun stopSound() = e.stopSound()
}
