package io.github.danix29.piggybank.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.core.plural
import io.github.danix29.piggybank.formatSigned

/** Neighbouring days never share a tone, so where one ends and the next starts is seen without reading. */
private val nightTones = listOf(Color(0xFF1B2233), Color(0xFF2A1D31), Color(0xFF14282A), Color(0xFF2B2418), Color(0xFF222222))
private val dayTones = listOf(Color(0xFFE4EBFA), Color(0xFFF3E5F5), Color(0xFFDFF1F0), Color(0xFFFAF0DC), Color(0xFFFFFFFF))

/** One day of the history, closed until touched. It fades into the color of how the day went, next to its net. */
@Composable
fun DayHeader(position: Int, label: String, count: Int, netMinor: Long, open: Boolean, onToggle: () -> Unit) {
    val tones = if (LocalDark.current) nightTones else dayTones
    val tone = tones[position % tones.size]
    val money = LocalMoneyColors.current
    val end = when {
        netMinor > 0 -> money.income
        netMinor < 0 -> money.expense
        else -> MaterialTheme.colorScheme.outline
    }.copy(alpha = 0.5f)
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(14.dp))
            .background(Brush.horizontalGradient(0f to tone, 0.55f to tone, 1f to end))
            .clickable(role = Role.Button, onClickLabel = if (open) "Cerrar día" else "Abrir día", onClick = onToggle)
            .semantics { stateDescription = if (open) "Abierto" else "Cerrado" }
            .heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (open) "▾" else "▸", Modifier.padding(end = 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Muted(plural(count, "movimiento", "movimientos"))
        }
        Text(formatSigned(netMinor), Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}
