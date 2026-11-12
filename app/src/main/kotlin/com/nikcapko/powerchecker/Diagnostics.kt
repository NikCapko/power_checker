package com.nikcapko.powerchecker

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Journal {
    private lateinit var file: File
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "monitor.log")
    }

    fun log(msg: String) {
        Log.d("LedMonitor", msg)
        if (!::file.isInitialized) return
        synchronized(this) {
            runCatching {
                if (file.length() > 256_000)
                    file.writeText(file.readLines().takeLast(400).joinToString("\n") + "\n")
                file.appendText("${fmt.format(Date())} $msg\n")
            }
        }
    }

    fun tail(n: Int = 80): List<String> = synchronized(this) {
        runCatching { file.readLines().takeLast(n) }.getOrElse { emptyList() }
    }
}

data class Diag(
    val frames: Long = 0,        // сколько кадров реально доставила камера
    val skipped: Long = 0,       // пропущено троттлингом
    val rebinds: Int = 0,
    val lastFrameAt: Long = 0L,  // «камера жива» — обновляется ДО любых проверок
    val cameraState: String = "-",
    val lastError: String? = null
)

object Diagnostics {

    private val _state = MutableStateFlow(Diag())
    val state = _state.asStateFlow()
    val lastFrameAt get() = _state.value.lastFrameAt

    fun frame() = _state.update {
        it.copy(
            frames = it.frames + 1,
            lastFrameAt = SystemClock.elapsedRealtime()
        )
    }

    fun skip() = _state.update { it.copy(skipped = it.skipped + 1) }
    fun rebind() = _state.update { it.copy(rebinds = it.rebinds + 1) }
    fun cameraState(s: String) = _state.update { it.copy(cameraState = s) }
    fun error(tag: String, t: Throwable) {
        Log.e(tag, "error", t)
        _state.update { it.copy(lastError = "$tag: ${t.javaClass.simpleName}: ${t.message}") }
    }

    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())

    private fun reason(r: Int) = when (r) {
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY (LMK)"
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED (свайп/-force stop)"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_OTHER -> "OTHER (часто OEM-киллер или Doze)"
        ApplicationExitInfo.REASON_FREEZER -> "FREEZER"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNAL (kill -9)"
        else -> "reason=$r"
    }

    fun logExitReasons(ctx: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        val am = ctx.getSystemService(ActivityManager::class.java)
        am.getHistoricalProcessExitReasons(ctx.packageName, 0, 6).forEach {
            Journal.log(
                "EXIT ${fmt.format(Date(it.timestamp))} ${reason(it.reason)} " +
                        "desc=${it.description} pss=${it.pss}Kb rss=${it.rss}Kb"
            )
        }
    }
}
