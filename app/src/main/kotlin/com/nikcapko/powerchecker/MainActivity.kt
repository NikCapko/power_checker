package com.nikcapko.powerchecker

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val vm: LedViewModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { RedLedTheme { LedRoute(vm) } }
    }
}

@Composable
private fun RedLedTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = if (dark)
            darkColorScheme(primary = Color(0xFFFF7A7A), secondary = Color(0xFF80CBC4))
        else
            lightColorScheme(primary = Color(0xFFC62828), secondary = Color(0xFF00695C)),
        content = content
    )
}

// LedRoute: камера + уведомления (Android 13+)
@Composable
private fun LedRoute(vm: LedViewModel) {
    val ctx = LocalContext.current
    fun cameraOk() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    var granted by remember { mutableStateOf(cameraOk()) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted = cameraOk() }

    LaunchedEffect(Unit) {
        val need = buildList {
            if (!cameraOk()) add(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (need.isNotEmpty()) launcher.launch(need.toTypedArray())
    }

    if (granted) LedScreen(vm) else Box(Modifier.fillMaxSize(), Alignment.Center) {
        Button({ launcher.launch(arrayOf(Manifest.permission.CAMERA)) }) { Text("📷 Разрешить камеру") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LedScreen(vm: LedViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val s = ui.settings
    val holder = remember { CameraHolder() }

    // опциональный «не гасить экран»
    val view = LocalView.current
    DisposableEffect(s.keepScreenOn) {
        view.keepScreenOn = s.keepScreenOn
        onDispose { view.keepScreenOn = false }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Red LED Watch") },
            actions = {
                Text(
                    when (ui.ledOn) {
                        true -> "🔴 ВКЛ"; false -> "⚫ ВЫКЛ"; null -> "❔ —"
                    },
                    modifier = Modifier.padding(end = 16.dp),
                    style = MaterialTheme.typography.titleMedium
                )
            }
        )
    }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onSizeChanged { vm.setViewSize(it.width, it.height) }
            ) {
                CameraPreview(active = ui.serviceRunning, modifier = Modifier.fillMaxSize())

                RoiOverlay(
                    roi = s.roi,
                    ledOn = ui.ledOn,
                    onTap = { x, y -> vm.setRoi(x, y); CameraHub.focusNormalized(x, y) },
                    onDrag = { x, y -> vm.setRoi(x, y) }
                )

                if (!ui.serviceRunning) {
                    Text("Сервис остановлен — нажми «▶️ Слежение»",
                        Modifier.align(Alignment.Center)
                            .background(Color.Black.copy(0.6f), RoundedCornerShape(8.dp)).padding(10.dp),
                        color = Color.White)
                }

                if (s.roi == null) {
                    Text(
                        "Тапни по индикатору — выберем зону наблюдения",
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(12.dp)
                            .background(Color.Black.copy(0.55f), RoundedCornerShape(8.dp))
                            .padding(8.dp),
                        color = Color.White
                    )
                }
            }

            Controls(
                vm = vm,
                ui = ui,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp)
            )
        }
    }
}

@Composable
private fun RoiOverlay(
    roi: Roi?,
    ledOn: Boolean?,
    onTap: (Float, Float) -> Unit,
    onDrag: (Float, Float) -> Unit
) {
    val color = when (ledOn) {
        true -> Color(0xFF4CAF50); false -> Color(0xFFBDBDBD); null -> Color(0xFFFFC107)
    }
    Canvas(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures { o -> onTap(o.x / size.width, o.y / size.height) }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    onDrag(change.position.x / size.width, change.position.y / size.height)
                }
            }
    ) {
        if (roi == null) return@Canvas
        val c = Offset(roi.cx * size.width, roi.cy * size.height)
        val r = roi.r * min(size.width, size.height)
        drawCircle(color.copy(alpha = 0.15f), r, c)
        drawCircle(color, r, c, style = Stroke(3.dp.toPx()))
        drawLine(color, Offset(c.x - r, c.y), Offset(c.x + r, c.y), 1.dp.toPx())
        drawLine(color, Offset(c.x, c.y - r), Offset(c.x, c.y + r), 1.dp.toPx())
    }
}

@Composable
private fun Controls(
    vm: LedViewModel,
    ui: UiState,
    modifier: Modifier
) {
    val s = ui.settings
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "Сигнал: ${(ui.score * 100).roundToInt()}%   " +
                    "порог: ${(s.threshold * 100).roundToInt()}%   " +
                    "яркость: ${ui.meanLuma.roundToInt()}"
        )
        LinearProgressIndicator(
            progress = { ui.score.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth()
        )

        Text("Порог срабатывания", style = MaterialTheme.typography.bodySmall)
        Slider(value = s.threshold, onValueChange = vm::setThreshold, valueRange = 0.02f..0.6f)

        Text("Размер зоны", style = MaterialTheme.typography.bodySmall)
        Slider(
            value = s.roi?.r ?: 0.06f,
            onValueChange = vm::setRadius,
            valueRange = 0.02f..0.25f
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(s.sound, { vm.toggleSound() }); Text("🔊 звук")
            Spacer(Modifier.width(16.dp))
            Switch(s.vibrate, { vm.toggleVibrate() }); Text("📳 вибро")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(s.monitoring, { vm.toggleMonitoring() })
            Text(if (s.monitoring) "👁 слежу" else "⏸ пауза")
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ vm.calibrate(false) }) { Text("Калибр. ⚫") }
            OutlinedButton({ vm.calibrate(true) }) { Text("Калибр. 🔴") }
            Button({ vm.testBeep() }) { Text("🔔") }
        }
        if (s.calibOff != null || s.calibOn != null) {
            Text(
                "off=${s.calibOff?.let { (it * 100).roundToInt() }}%  " +
                        "on=${s.calibOn?.let { (it * 100).roundToInt() }}%",
                style = MaterialTheme.typography.bodySmall
            )
            TextButton({ vm.resetCalibration() }) { Text("Сбросить калибровку") }
        }

        Text("Смен состояния: ${ui.changes}", style = MaterialTheme.typography.titleSmall)
        val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
        ui.log.take(6).forEach {
            Text(
                "${fmt.format(Date(it.time))}  ${if (it.on) "🔴 ВКЛ" else "⚫ ВЫКЛ"}  " +
                        "${(it.score * 100).roundToInt()}%",
                style = MaterialTheme.typography.bodySmall
            )
        }

        // В Controls — новые элементы управления
        val ctx = LocalContext.current

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ui.serviceRunning) {
                Button({ LedService.stop(ctx) }) { Text("⏹ Стоп") }
            } else {
                // старт строго из видимой Activity — иначе камера будет заблокирована
                Button({ LedService.start(ctx) }) { Text("▶️ Слежение (фон)") }
            }
            OutlinedButton({ requestBatteryExemption(ctx) }) { Text("🔋") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(s.keepScreenOn, { vm.toggleKeepScreenOn() }); Text("☀️ не гасить экран")
        }
        Text(
            if (ui.serviceRunning) "🌙 Работает и с погашенным экраном"
            else "Сервис остановлен — детекции нет",
            style = MaterialTheme.typography.bodySmall
        )

        // Controls — строка диагностики (сразу видно, какая из трёх причин)
        val diag by Diagnostics.state.collectAsStateWithLifecycle()
        Text("кадров ${diag.frames} • skip ${diag.skipped} • rebind ${diag.rebinds} • ${diag.cameraState}",
            style = MaterialTheme.typography.bodySmall)
        diag.lastError?.let { Text("⚠ $it", color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall) }
        OutlinedButton({ LedService.start(ctx) }) { Text("🔄 Перепривязать") } // ACTION_REBIND можно добавить по аналогии

        Text("Длительность сигнала «ВКЛ»: ${"%.1f".format(s.onDurationMs / 1000f)} с")
        Slider(
            value = s.onDurationMs.toFloat(),
            onValueChange = { vm.setOnDuration(it.roundToInt()) },
            valueRange = 300f..10_000f,
            steps = 31
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ vm.testBeep() }) { Text("🔔 Тест ВКЛ") }
            OutlinedButton({ vm.stopSound() }) { Text("🔇 Стоп") }
        }
    }
}