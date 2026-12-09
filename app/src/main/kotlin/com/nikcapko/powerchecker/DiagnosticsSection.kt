package com.nikcapko.powerchecker

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Техническая информация: счётчики, состояние камеры, журнал смен. */
@Composable
internal fun DiagnosticsSection(ui: UiState) {
    val diag by Diagnostics.state.collectAsStateWithLifecycle()

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = "Диагностика",
            style = MaterialTheme.typography.titleSmall
        )

        Text(
            text = "кадров ${diag.frames} • skip ${diag.skipped} • rebind ${diag.rebinds}",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            text = diag.cameraState,
            style = MaterialTheme.typography.bodySmall,
        )
        diag.lastError?.let {
            Text(
                text = "⚠ $it",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Text(
            text = "Смен состояния: ${ui.changes}",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(top = 8.dp),
        )
        val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
        ui.log.take(6).forEach {
            Text(
                "${fmt.format(Date(it.time))}  ${if (it.on) "🔴 ВКЛ" else "⚫ ВЫКЛ"}  " +
                        "${(it.score * 100).roundToInt()}%",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
