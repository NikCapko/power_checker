package com.nikcapko.powerchecker

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.*
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

class Beeper(private val context: Context) {

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var player: MediaPlayer? = null

    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)              // не глушится беззвучным режимом
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31)
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else context.getSystemService(Vibrator::class.java)

    /**
     * @param onDurationMs длительность сигнала «ВКЛ» (для «ВЫКЛ» всегда короткий)
     */
    fun signal(ledOn: Boolean, sound: Boolean, vibrate: Boolean, onDurationMs: Int = 2000) {
        if (sound) {
            val ms = if (ledOn) onDurationMs.coerceIn(200, 30_000) else 200
            val f1 = if (ledOn) 880.0 else 660.0
            val f2 = if (ledOn) 1320.0 else 660.0
            val warble = if (ledOn) 250 else 0               // смена частоты каждые 250 мс
            io.execute {
                val f = runCatching { toneFile(ms, f1, f2, warble) }
                    .onFailure { Log.e("Beeper", "tone gen", it) }
                    .getOrNull() ?: return@execute
                main.post { play(f) }
            }
        }
        if (vibrate) main.post { buzz(ledOn) }
    }

    fun stop() = main.post {
        runCatching { player?.stop() }
        releasePlayer()
    }

    fun release() {
        stop()
        io.shutdown()
    }

    // ---------- воспроизведение ----------
    private fun play(file: File) {
        runCatching { player?.stop() }
        releasePlayer()

        val mp = MediaPlayer()
        player = mp
        runCatching {
            mp.setAudioAttributes(attrs)
            mp.setDataSource(file.absolutePath)
            mp.setOnPreparedListener { p ->
                if (player === p) runCatching { p.start() }   // успели отменить — не играем
            }
            mp.setOnCompletionListener { p -> if (player === p) releasePlayer() }
            mp.setOnErrorListener { p, what, extra ->
                Log.e("Beeper", "MediaPlayer error $what/$extra")
                if (player === p) releasePlayer()
                true
            }
            mp.prepareAsync()
        }.onFailure {
            Log.e("Beeper", "play failed", it)
            if (player === mp) releasePlayer()
        }
    }

    private fun releasePlayer() {
        player?.let { runCatching { it.release() } }
        player = null
    }

    private fun buzz(ledOn: Boolean) {
        val v = vibrator ?: return
        runCatching {
            if (ledOn) v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 150, 400), -1))
            else v.vibrate(VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    // ---------- генерация WAV (кэшируется) ----------
    private fun toneFile(ms: Int, f1: Double, f2: Double, warbleMs: Int): File {
        val key = "tone_${ms}_${f1.toInt()}_${f2.toInt()}_$warbleMs.wav"
        val out = File(context.cacheDir, key)
        if (out.exists() && out.length() > 44) return out

        val sr = 22050
        val n = sr * ms / 1000
        val fade = (sr * 0.015).toInt()                     // 15 мс, чтобы не щёлкало
        val tmp = File(out.absolutePath + ".tmp")

        var written = 0

        FileOutputStream(tmp).use { fos ->
            fos.write(ByteArray(44))                        // место под заголовок
            val buf = ByteArray(4096)
            var phase = 0.0
            var i = 0
            while (i < n) {
                val f = if (warbleMs > 0 && (i * 1000 / sr) / warbleMs % 2 == 0) f1 else f2
                var k = 0
                while (k + 2 <= buf.size && i < n) {
                    phase += 2 * PI * f / sr
                    if (phase > 2 * PI) phase -= 2 * PI
                    val env = min(1.0, min(i.toDouble(), (n - i).toDouble()) / fade)
                    val s = (sin(phase) * env * 0.8 * Short.MAX_VALUE).toInt().toShort()
                    buf[k] = (s.toInt() and 0xFF).toByte()
                    buf[k + 1] = ((s.toInt() shr 8) and 0xFF).toByte()
                    k += 2
                    i++
                }
                fos.write(buf, 0, k)
                written += k
            }
            fos.flush()
        }

        RandomAccessFile(tmp, "rw").use { raf ->
            raf.seek(0)
            raf.write(wavHeader(written, sr))
        }
        if (out.exists()) out.delete()
        tmp.renameTo(out)
        return out
    }

    private fun wavHeader(dataLen: Int, sr: Int): ByteArray {
        fun le(v: Int) = byteArrayOf(
            (v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte(),
            ((v shr 16) and 0xFF).toByte(), ((v shr 24) and 0xFF).toByte()
        )

        fun sh(v: Int) = byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte())
        return "RIFF".toByteArray() + le(36 + dataLen) + "WAVEfmt ".toByteArray() +
                le(16) + sh(1) + sh(1) + le(sr) + le(sr * 2) + sh(2) + sh(16) +
                "data".toByteArray() + le(dataLen)
    }
}