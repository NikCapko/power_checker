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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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

internal class LedActions(
    val setViewSize: (Int, Int) -> Unit = { _, _ -> },
    val setRoi: (Float, Float) -> Unit = { _, _ -> },
    val setRadius: (Float) -> Unit = {},
    val setThreshold: (Float) -> Unit = {},
    val toggleSound: () -> Unit = {},
    val toggleVibrate: () -> Unit = {},
    val toggleMonitoring: () -> Unit = {},
    val toggleKeepScreenOn: () -> Unit = {},
    val calibrate: (Boolean) -> Unit = {},
    val resetCalibration: () -> Unit = {},
    val testBeep: () -> Unit = {},
    val setOnDuration: (Int) -> Unit = {},
    val stopSound: () -> Unit = {},
)

@Composable
private fun LedScreen(vm: LedViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val actions = remember(vm) {
        LedActions(
            setViewSize = vm::setViewSize,
            setRoi = vm::setRoi,
            setRadius = vm::setRadius,
            setThreshold = vm::setThreshold,
            toggleSound = vm::toggleSound,
            toggleVibrate = vm::toggleVibrate,
            toggleMonitoring = vm::toggleMonitoring,
            toggleKeepScreenOn = vm::toggleKeepScreenOn,
            calibrate = vm::calibrate,
            resetCalibration = vm::resetCalibration,
            testBeep = vm::testBeep,
            setOnDuration = vm::setOnDuration,
            stopSound = vm::stopSound
        )
    }
    LedScreen(ui = ui, actions = actions)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LedScreen(ui: UiState, actions: LedActions) {
    val s = ui.settings
    var showSettings by remember { mutableStateOf(false) }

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
                        true -> "🔴 ВКЛ"
                        false -> "⚫ ВЫКЛ"
                        null -> "❔ —"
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
            CameraPane(
                ui = ui,
                actions = actions,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )

            BottomBar(
                ui = ui,
                onOpenSettings = { showSettings = true }
            )
        }
    }

    if (showSettings) {
        SettingsSheet(
            ui = ui,
            actions = actions,
            onDismiss = { showSettings = false }
        )
    }
}

@Composable
private fun CameraPane(
    ui: UiState,
    actions: LedActions,
    modifier: Modifier
) {
    val s = ui.settings
    Box(
        modifier
            .onSizeChanged { actions.setViewSize(it.width, it.height) }
    ) {
        CameraPreview(
            active = ui.serviceRunning,
            modifier = Modifier.fillMaxSize(),
        )

        RoiOverlay(
            roi = s.roi,
            ledOn = ui.ledOn,
            onTap = { x, y ->
                actions.setRoi(x, y)
                CameraHub.focusNormalized(x, y)
            },
            onDrag = { x, y -> actions.setRoi(x, y) }
        )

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
}

@Composable
private fun BottomBar(
    ui: UiState,
    onOpenSettings: () -> Unit
) {
    val ctx = LocalContext.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        shadowElevation = 8.dp
    ) {
        Column(
            Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Сигнал ${(ui.score * 100).roundToInt()}%",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = if (ui.serviceRunning) "🌙 слежу" else "детекции нет",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            LinearProgressIndicator(
                progress = { ui.score.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        if (ui.serviceRunning) LedService.stop(ctx) else LedService.start(ctx)
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(text = if (ui.serviceRunning) "⏹ Остановить" else "▶️ Слежение")
                }
                OutlinedButton(onClick = onOpenSettings) { Text(text = "⚙️ Настройки") }
            }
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
        true -> Color(0xFF4CAF50)
        false -> Color(0xFFBDBDBD)
        null -> Color(0xFFFFC107)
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

@Preview(showSystemUi = true)
@Composable
private fun LedScreenPreview() {
    val now = 1_796_811_630_000L
    RedLedTheme {
        LedScreen(
            ui = UiState(
                settings = Settings(
                    roi = Roi(0.5f, 0.5f, 0.08f),
                    threshold = 0.24f,
                    vibrate = false,
                    calibOff = 0.04f,
                    calibOn = 0.38f,
                    keepScreenOn = true,
                    onDurationMs = 3000
                ),
                score = 0.42f,
                meanLuma = 96f,
                ledOn = true,
                changes = 3,
                log = listOf(
                    LogItem(time = now, on = true, score = 0.44f),
                    LogItem(time = now - 65_000L, on = false, score = 0.05f),
                    LogItem(time = now - 68_000L, on = true, score = 0.41f),
                ),
                serviceRunning = true,
            ),
            actions = LedActions(),
        )
    }
}
