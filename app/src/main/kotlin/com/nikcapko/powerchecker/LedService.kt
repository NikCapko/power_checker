package com.nikcapko.powerchecker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.annotation.RequiresApi
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class LedService : Service() {

    companion object {
        private const val TAG = "LedService"
        const val ACTION_STOP = "com.example.redled.STOP"
        const val ACTION_REBIND = "com.example.redled.REBIND"
        private const val CH_MONITOR = "monitor"
        private const val CH_ALERTS = "alerts"
        private const val NOTIF_ID = 100

        fun start(ctx: Context) =
            ContextCompat.startForegroundService(ctx, Intent(ctx, LedService::class.java))

        fun stop(ctx: Context) = ctx.stopService(Intent(ctx, LedService::class.java))
    }

    private val lifecycleOwner = ServiceLifecycle()
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val nm by lazy { NotificationManagerCompat.from(this) }
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private var provider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var analysis: ImageAnalysis? = null
    private var observedCamera: Camera? = null
    private var stateObserver: Observer<CameraState>? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var screenReceiver: BroadcastReceiver? = null
    private var screenOn = true
    private var started = false
    private var boundAt = 0L
    private var alertSeq = 1000

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdown()
            return START_NOT_STICKY
        }
        if (started) {
            if (intent?.action == ACTION_REBIND) rebind("manual")
            return START_NOT_STICKY
        }
        started = true
        createChannels()
        try {
            ServiceCompat.startForeground(
                this, NOTIF_ID, buildNotification(statusText()),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            )
        } catch (e: Exception) {
            Diagnostics.error("FGS", e)
            started = false
            stopSelf()
            return START_NOT_STICKY
        }

        acquireWakeLock()
        registerScreenReceiver()
        lifecycleOwner.start()
        MonitorEngine.markRunning(true)
        startCamera()
        observeAlerts()
        startWatchdog()
        startTicker()
        return START_NOT_STICKY
    }

    // ---------------- камера: единственный владелец ----------------
    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                provider = future.get()
                bindCamera("start")
            } catch (e: Exception) {
                Diagnostics.error("provider", e)
                shutdown()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCamera(reason: String) {
        val p = provider ?: return
        try {
            val old = listOfNotNull(preview, analysis).toTypedArray()
            if (old.isNotEmpty()) p.unbind(*old)     // НИКОГДА unbindAll()
            preview = null
            analysis = null
            CameraHub.onUnbound()

            val selector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(1280, 720),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                    )
                ).build()

            val pr = Preview.Builder().setResolutionSelector(selector).build()
            val ia = ImageAnalysis.Builder()
                .setResolutionSelector(selector)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also { it.setAnalyzer(analysisExecutor, MonitorEngine.analyzer) }

            preview = pr
            analysis = ia
            val cam = p.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, pr, ia)
            CameraHub.onBound(pr, cam)               // вернёт surface, если Activity видна
            observeCameraState(cam)
            boundAt = SystemClock.elapsedRealtime()
            Log.i(TAG, "camera bound ($reason)")
        } catch (e: Exception) {
            Diagnostics.error("bind", e)
        }
    }

    private fun rebind(reason: String) {
        Log.w(TAG, "rebind: $reason")
        Diagnostics.rebind()
        MonitorEngine.resetState()
        bindCamera(reason)
    }

    private fun observeCameraState(cam: Camera) {
        val oldObs = stateObserver
        if (oldObs != null) observedCamera?.cameraInfo?.cameraState?.removeObserver(oldObs)
        val obs = Observer<CameraState> { st ->
            val s = "${st.type}${st.error?.let { " / $it" } ?: ""}"
            Log.i(TAG, "cameraState=$s")
            Diagnostics.cameraState(s)
        }
        cam.cameraInfo.cameraState.observe(lifecycleOwner, obs)
        observedCamera = cam
        stateObserver = obs
    }

    /** Самолечение: кадры пропали — перепривязываем сессию. */
    private fun startWatchdog() {
        scope.launch {
            var fails = 0
            while (isActive && started) {
                delay(2000)
                val now = SystemClock.elapsedRealtime()
                if (now - boundAt < 4000) continue          // даём камере открыться
                val idle = now - Diagnostics.lastFrameAt
                if (Diagnostics.lastFrameAt == 0L || idle > 5000) {
                    fails++
                    Log.w(TAG, "frame stall ${idle}ms (attempt $fails)")
                    if (fails <= 5) {
                        rebind("stall ${idle}ms")
                        delay(1000L * fails)
                    } else {
                        Diagnostics.cameraState("STALL — нужен перезапуск")
                    }
                } else fails = 0
            }
        }
    }

    // ---------------- питание / экран ----------------
    private fun acquireWakeLock() {
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RedLed::monitor").apply {
                setReferenceCounted(false)
                acquire(12 * 60 * 60 * 1000L)
            }
    }

    private fun registerScreenReceiver() {
        applyScreenState(getSystemService(PowerManager::class.java).isInteractive)
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                when (i?.action) {
                    Intent.ACTION_SCREEN_OFF -> applyScreenState(false)
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> applyScreenState(true)
                }
            }
        }
        screenReceiver = r
        ContextCompat.registerReceiver(this, r, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun applyScreenState(on: Boolean) {
        screenOn = on
        MonitorEngine.frameIntervalMs = if (on) 80L else 400L
        Log.i(TAG, "screenOn=$on, interval=${MonitorEngine.frameIntervalMs}")
    }

    // ---------------- уведомления ----------------
    @RequiresApi(Build.VERSION_CODES.O)
    private fun createChannels() {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(
            NotificationChannel(CH_MONITOR, "Слежение", NotificationManager.IMPORTANCE_LOW)
                .apply {
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                })
        mgr.createNotificationChannel(
            NotificationChannel(CH_ALERTS, "Смена состояния", NotificationManager.IMPORTANCE_HIGH)
                .apply {
                    setSound(null, null)
                    enableVibration(false)
                })
    }

    private fun statusText(): String {
        val st = MonitorEngine.state.value
        val s = MonitorEngine.settings.value
        val idle = SystemClock.elapsedRealtime() - Diagnostics.lastFrameAt
        val state = when (st.ledOn) {
            true -> "🔴 ВКЛ"
            false -> "⚫ ВЫКЛ"
            null -> "❔…"
        }
        return when {
            !s.monitoring -> "⏸ Пауза • смен: ${st.changes}"
            Diagnostics.lastFrameAt == 0L || idle > 5000 -> "⚠ Нет кадров (${idle / 1000}с) •恢复了…"
            else -> "$state • ${(st.score * 100).roundToInt()}% • смен: ${st.changes}" +
                    if (!screenOn) " • 🌙" else ""
        }
    }

    private fun openIntent() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )!!

    @RequiresApi(Build.VERSION_CODES.O)
    private fun stopIntent() = PendingIntent.getForegroundService(
        this, 1, Intent(this, LedService::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )!!

    private fun buildNotification(text: String): Notification =
        NotificationCompat.Builder(this, CH_MONITOR)
            .setSmallIcon(R.drawable.ic_led)
            .setContentTitle("Слежение за индикатором")
            .setContentText(text)
            .setOngoing(true).setSilent(true).setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent())
            .addAction(0, "⏹ Стоп", stopIntent())
            .build()

    private fun observeAlerts() {
        scope.launch {
            MonitorEngine.events.collect { e ->
                val n = NotificationCompat.Builder(this@LedService, CH_ALERTS)
                    .setSmallIcon(R.drawable.ic_led)
                    .setContentTitle(if (e.on) "🔴 Индикатор ЗАГОРЕЛСЯ" else "⚫ Индикатор ПОГАС")
                    .setContentText("${fmt.format(Date(e.time))} • ${(e.score * 100).roundToInt()}%")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true).setContentIntent(openIntent()).build()
                runCatching { nm.notify(200 + alertSeq++ % 100, n) }
            }
        }
    }

    private fun startTicker() {
        scope.launch {
            var last: String? = null
            while (isActive && started) {
                val text = statusText()
                if (text != last) {
                    last = text
                    runCatching { nm.notify(NOTIF_ID, buildNotification(text)) }
                }
                delay(1000)
            }
        }
    }

    // ---------------- остановка ----------------
    private fun shutdown() {
        if (!started) {
            stopSelf()
            return
        }
        started = false
        scope.cancel()
        CameraHub.detach()
        runCatching {
            val cases = listOfNotNull(preview, analysis).toTypedArray()
            if (cases.isNotEmpty()) provider?.unbind(*cases)
        }
        CameraHub.onUnbound()
        preview = null
        analysis = null
        stateObserver?.let { observedCamera?.cameraInfo?.cameraState?.removeObserver(it) }
        stateObserver = null
        observedCamera = null
        lifecycleOwner.stop()
        analysisExecutor.shutdown()
        screenReceiver?.let { runCatching { unregisterReceiver(it) } }
        screenReceiver = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        MonitorEngine.markRunning(false)
        MonitorEngine.resetState()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }
}
