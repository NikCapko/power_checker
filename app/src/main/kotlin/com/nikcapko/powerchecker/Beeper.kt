package com.nikcapko.powerchecker

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.annotation.RequiresApi

class Beeper(context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val tone = ToneGenerator(AudioManager.STREAM_ALARM, 100)
    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31)
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else context.getSystemService(Vibrator::class.java)

    @RequiresApi(Build.VERSION_CODES.O)
    fun signal(ledOn: Boolean, sound: Boolean, vibrate: Boolean) {
        main.post {
            if (sound) {
                tone.startTone(
                    if (ledOn) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_NACK,
                    250
                )
            }
            if (vibrate) {
                vibrator?.vibrate(
                    VibrationEffect.createOneShot(
                        if (ledOn) 120L else 60L, VibrationEffect.DEFAULT_AMPLITUDE
                    )
                )
            }
        }
    }

    fun release() {
        tone.release()
    }
}