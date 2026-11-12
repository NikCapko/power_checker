package com.nikcapko.powerchecker

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.*
import android.util.Log
import android.util.Size
import androidx.annotation.RequiresApi
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class LedService : Service() {

    companion object {
        private const val TAG = "LedService"
        const val ACTION_STOP = "com.example.redled.STOP"
        private const val CH_MONITOR = "monitor"
        private const val CH_ALERTS = "alerts"
        private const val NOTIF_ID = 100

        fun start(ctx: Context) =
            ContextCompat.startForegroundService(ctx, Intent(ctx, LedService::class.java))

        fun stop(ctx: Context) =
            ctx.stopService(Intent(ctx, LedService::class.java))
    }

    private val lifecycleOwner = ServiceLifecycle()
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val nm by lazy { NotificationManagerCompat.from(this) }
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var screenReceiver: BroadcastReceiver? = null
    private var screenOn = true
    private var started = false
    private var alertSeq = 1000

    override fun onBind(intent: Intent?): android.os.IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdown(); return START_NOT_STICKY
        }
        if (started) return START_NOT_STICKY
        started = true

        createChannels()
        try {
            // тип camera обязателен на Android 14+; вызываем сразу
            ServiceCompat.startForeground(
                this, NOTIF_ID, buildNotification(statusText()),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            )
        } catch (e: Exception) {
            // ForegroundServiceStartNotAllowedException: старт из фона запрещён
            Log.e(TAG, "FGS start failed", e)
            started = false
            stopSelf()
            return START_NOT_STICKY
        }

        acquireWakeLock()
        registerScreenReceiver()
        lifecycleOwner.start()
        MonitorEngine.markRunning(true)
        startCamera()
        observe()

        // START_NOT_STICKY: после убийства процесса система перезапустила бы сервис
        // из фона, а оттуда камера на Android 11+ недоступна — не плодим «зомби».
        return START_NOT_STICKY
    }

    // ---------- камера ----------
    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                val selector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(1280, 720),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()

                // Preview НЕ биндим: при погашенном экране surface не нужен
                val ia = ImageAnalysis.Builder()
                    .setResolutionSelector(selector)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { it.setAnalyzer(analysisExecutor, MonitorEngine.analyzer) }
                analysis = ia

                p.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, ia)
                Log.i(TAG, "analysis bound")
            } catch (e: Exception) {
                Log.e(TAG, "camera bind failed", e)
                shutdown()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    // ---------- CPU не спит ----------
    private fun acquireWakeLock() {
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RedLed::monitor").apply {
            setReferenceCounted(false)
            acquire(12 * 60 * 60 * 1000L)   // страховочный таймаут 12 ч
        }
    }

    // ---------- реакция на экран ----------
    private fun registerScreenReceiver() {
        applyScreenState(getSystemService(PowerManager::class.java).isInteractive)
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                when (i?.action) {
                    Intent.ACTION_SCREEN_OFF -> applyScreenState(false)
                    Intent.ACTION_SCREEN_ON -> applyScreenState(true)
                }
            }
        }
        screenReceiver = r
        ContextCompat.registerReceiver(
            this, r,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    private fun applyScreenState(on: Boolean) {
        screenOn = on
        // ~12 fps с экраном, ~2.5 fps без него (реакция ≈ confirmFrames * 400 мс)
        MonitorEngine.frameIntervalMs = if (on) 80L else 400L
    }

    // ---------- уведомления ----------
    @RequiresApi(Build.VERSION_CODES.O)
    private fun createChannels() {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(
            NotificationChannel(CH_MONITOR, "Слежение", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false); setSound(null, null); enableVibration(false)
            }
        )
        mgr.createNotificationChannel(
            NotificationChannel(
                CH_ALERTS,
                "Смена состояния",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                // звук делает Beeper по alarm-стриму, канал — только heads-up
                setSound(null, null); enableVibration(false)
            }
        )
    }

    private fun statusText(): String {
        val st = MonitorEngine.state.value
        val s = MonitorEngine.settings.value
        val stale = st.lastFrameAt == 0L ||
                SystemClock.elapsedRealtime() - st.lastFrameAt > 3000L
        val state = when (st.ledOn) {
            true -> "🔴 ВКЛ"; false -> "⚫ ВЫКЛ"; null -> "❔…"
        }
        return when {
            !s.monitoring -> "⏸ Пауза • смен: ${st.changes}"
            stale -> "⚠ Нет кадров с камеры • смен: ${st.changes}"
            else -> "$state • ${(st.score * 100).roundToInt()}% • смен: ${st.changes}" +
                    if (!screenOn) " • 🌙" else ""
        }
    }

    private fun openIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    @RequiresApi(Build.VERSION_CODES.O)
    private fun stopIntent(): PendingIntent = PendingIntent.getForegroundService(
        this, 1, Intent(this, LedService::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildNotification(text: String): Notification =
        NotificationCompat.Builder(this, CH_MONITOR)
            .setSmallIcon(R.drawable.ic_led)
            .setContentTitle("Слежение за индикатором")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent())
            .addAction(0, "⏹ Стоп", stopIntent())
            .build()

    private fun observe() {
        scope.launch {
            MonitorEngine.events.collect { e ->
                val n = NotificationCompat.Builder(this@LedService, CH_ALERTS)
                    .setSmallIcon(R.drawable.ic_led)
                    .setContentTitle(if (e.on) "🔴 Индикатор ЗАГОРЕЛСЯ" else "⚫ Индикатор ПОГАС")
                    .setContentText("${fmt.format(Date(e.time))} • сигнал ${(e.score * 100).roundToInt()}%")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .setContentIntent(openIntent())
                    .build()
                runCatching {
                    nm.notify(
                        alertSeq++ % 100 + 200,
                        n
                    )
                } // нет POST_NOTIFICATIONS — не падаем
            }
        }
        scope.launch {
            var last: String? = null
            while (isActive) {
                val text = statusText()
                if (text != last) {
                    last = text
                    runCatching { nm.notify(NOTIF_ID, buildNotification(text)) }
                }
                delay(1000)
            }
        }
    }

    // ---------- остановка ----------
    private fun shutdown() {
        if (!started) {
            stopSelf(); return
        }
        started = false
        scope.cancel()
        runCatching { provider?.unbind(analysis) }   // НЕ unbindAll — убьём превью Activity
        analysis = null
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
        shutdown(); super.onDestroy()
    }
}