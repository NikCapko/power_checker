package com.nikcapko.powerchecker

import android.content.Context
import android.content.SharedPreferences

/**
 * Хранение настроек между запусками приложения (SharedPreferences).
 *
 * Не сохраняются только транзитные поля [Settings.viewWidth] / [Settings.viewHeight]:
 * они всегда пересчитываются из реального размера вью.
 */
object SettingsStore {

    private const val FILE = "powerchecker_settings"

    private const val KEY_ROI_SET = "roi_set"
    private const val KEY_ROI_CX = "roi_cx"
    private const val KEY_ROI_CY = "roi_cy"
    private const val KEY_ROI_R = "roi_r"
    private const val KEY_THRESHOLD = "threshold"
    private const val KEY_HYSTERESIS = "hysteresis"
    private const val KEY_CONFIRM_FRAMES = "confirm_frames"
    private const val KEY_REDNESS_MIN = "redness_min"
    private const val KEY_MIN_LUMA = "min_luma"
    private const val KEY_SOUND = "sound"
    private const val KEY_VIBRATE = "vibrate"
    private const val KEY_MONITORING = "monitoring"
    private const val KEY_CALIB_OFF = "calib_off"
    private const val KEY_CALIB_ON = "calib_on"
    private const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
    private const val KEY_ON_DURATION = "on_duration_ms"

    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs == null) {
            prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        }
    }

    fun load(): Settings {
        val p = prefs ?: return Settings()
        val d = Settings()
        val roi = if (p.getBoolean(KEY_ROI_SET, false)) {
            Roi(
                cx = p.getFloat(KEY_ROI_CX, 0.5f).coerceIn(0f, 1f),
                cy = p.getFloat(KEY_ROI_CY, 0.5f).coerceIn(0f, 1f),
                r = p.getFloat(KEY_ROI_R, 0.06f).coerceIn(0.005f, 1f),
            )
        } else null

        return Settings(
            roi = roi,
            threshold = p.getFloat(KEY_THRESHOLD, d.threshold),
            hysteresis = p.getFloat(KEY_HYSTERESIS, d.hysteresis),
            confirmFrames = p.getInt(KEY_CONFIRM_FRAMES, d.confirmFrames),
            rednessMin = p.getFloat(KEY_REDNESS_MIN, d.rednessMin),
            minLuma = p.getFloat(KEY_MIN_LUMA, d.minLuma),
            sound = p.getBoolean(KEY_SOUND, d.sound),
            vibrate = p.getBoolean(KEY_VIBRATE, d.vibrate),
            monitoring = p.getBoolean(KEY_MONITORING, d.monitoring),
            calibOff = p.getFloatOrNull(KEY_CALIB_OFF),
            calibOn = p.getFloatOrNull(KEY_CALIB_ON),
            keepScreenOn = p.getBoolean(KEY_KEEP_SCREEN_ON, d.keepScreenOn),
            onDurationMs = p.getInt(KEY_ON_DURATION, d.onDurationMs),
        )
    }

    fun save(s: Settings) {
        val p = prefs ?: return
        val e = p.edit().putBoolean(KEY_ROI_SET, s.roi != null)
        if (s.roi != null) {
            e.putFloat(KEY_ROI_CX, s.roi.cx)
                .putFloat(KEY_ROI_CY, s.roi.cy)
                .putFloat(KEY_ROI_R, s.roi.r)
        }
        e.putFloat(KEY_THRESHOLD, s.threshold)
            .putFloat(KEY_HYSTERESIS, s.hysteresis)
            .putInt(KEY_CONFIRM_FRAMES, s.confirmFrames)
            .putFloat(KEY_REDNESS_MIN, s.rednessMin)
            .putFloat(KEY_MIN_LUMA, s.minLuma)
            .putBoolean(KEY_SOUND, s.sound)
            .putBoolean(KEY_VIBRATE, s.vibrate)
            .putBoolean(KEY_MONITORING, s.monitoring)
            .putFloatOrRemove(KEY_CALIB_OFF, s.calibOff)
            .putFloatOrRemove(KEY_CALIB_ON, s.calibOn)
            .putBoolean(KEY_KEEP_SCREEN_ON, s.keepScreenOn)
            .putInt(KEY_ON_DURATION, s.onDurationMs)
            .apply()
    }

    private fun SharedPreferences.getFloatOrNull(key: String): Float? =
        if (contains(key)) getFloat(key, 0f) else null

    private fun SharedPreferences.Editor.putFloatOrRemove(
        key: String,
        value: Float?,
    ): SharedPreferences.Editor = if (value != null) putFloat(key, value) else remove(key)
}
