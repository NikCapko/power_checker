package com.nikcapko.powerchecker

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt

/**
 * Все настройки и диагностика в одном нижнем листе.
 * Главный экран остаётся максимально простым: камера + статус + старт/стоп.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSheet(
    ui: UiState,
    actions: LedActions,
    onDismiss: () -> Unit
) {
    val s = ui.settings
    val ctx = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            Text("Настройки", style = MaterialTheme.typography.titleLarge)

            SectionHeader("Обнаружение")
            LabeledSlider(
                label = "Порог срабатывания: ${(s.threshold * 100).roundToInt()}%",
                value = s.threshold,
                range = 0.02f..0.6f,
                onChange = actions.setThreshold
            )
            LabeledSlider(
                label = "Размер зоны: ${((s.roi?.r ?: 0.06f) * 100).roundToInt()}%",
                value = s.roi?.r ?: 0.06f,
                range = 0.02f..0.25f,
                onChange = actions.setRadius
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ actions.calibrate(false) }) { Text("Калибр. ⚫") }
                OutlinedButton({ actions.calibrate(true) }) { Text("Калибр. 🔴") }
            }
            if (s.calibOff != null || s.calibOn != null) {
                Text(
                    "off=${s.calibOff?.let { (it * 100).roundToInt() }}%  " +
                            "on=${s.calibOn?.let { (it * 100).roundToInt() }}%",
                    style = MaterialTheme.typography.bodySmall
                )
                TextButton({ actions.resetCalibration() }) { Text("Сбросить калибровку") }
            }

            SheetDivider()
            SectionHeader("Оповещения")
            SwitchRow("🔊 Звук", s.sound, actions.toggleSound)
            SwitchRow("📳 Вибрация", s.vibrate, actions.toggleVibrate)
            SwitchRow(
                if (s.monitoring) "👁 Слежение: активно" else "⏸ Слежение: пауза",
                s.monitoring,
                actions.toggleMonitoring
            )
            LabeledSlider(
                label = "Длительность сигнала: ${"%.1f".format(s.onDurationMs / 1000f)} с",
                value = s.onDurationMs.toFloat(),
                range = 300f..10_000f,
                onChange = { actions.setOnDuration(it.roundToInt()) },
                steps = 31
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ actions.testBeep() }) { Text("🔔 Тест") }
                OutlinedButton({ actions.stopSound() }) { Text("🔇 Стоп звука") }
            }

            SheetDivider()
            SectionHeader("Фон и разрешения")
            SwitchRow("☀️ Не гасить экран", s.keepScreenOn, actions.toggleKeepScreenOn)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ requestBatteryExemption(ctx) }) { Text("🔋 Батарея") }
                OutlinedButton({
                    ContextCompat.startForegroundService(
                        ctx,
                        Intent(ctx, LedService::class.java)
                            .setAction(LedService.ACTION_REBIND)
                    )
                }) { Text("🔄 Перепривязать") }
            }

            SheetDivider()
            DiagnosticsSection(ui)

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
    )
}

@Composable
private fun SheetDivider() {
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onChange: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = { onChange() })
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    steps: Int = 0
) {
    Text(label, style = MaterialTheme.typography.bodySmall)
    Slider(
        value = value,
        onValueChange = onChange,
        valueRange = range,
        steps = steps
    )
}
