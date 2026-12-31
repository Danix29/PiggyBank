package io.github.danix29.piggybank.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.data.MovementEntity
import io.github.danix29.piggybank.formatMoney
import io.github.danix29.piggybank.spokenMoney
import io.github.danix29.piggybank.short
import java.time.LocalDate

private val rounded = RoundedCornerShape(16.dp)

@Composable
fun Glyph(@DrawableRes id: Int, description: String?, tint: Color = MaterialTheme.colorScheme.onSurface) =
    Icon(painterResource(id), description, tint = tint)

/** What the user typed in the search of the settings. */
val LocalSearch = androidx.compose.runtime.compositionLocalOf { "" }

@Composable
fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    // The search of the settings hides the sections that do not match; everywhere else the query is empty.
    if (!io.github.danix29.piggybank.core.matchesSearch(LocalSearch.current, title, io.github.danix29.piggybank.core.SettingsIndex.keywordsOf(title))) return
    Column(Modifier.fillMaxWidth().padding(top = 32.dp)) {
        Text(
            title, Modifier.padding(start = 4.dp, bottom = 10.dp).semantics { heading() },
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary,
        )
        Card(content)
    }
}

/** A block of its own on the background, so where one ends and the next begins is plain to see. */
@Composable
fun Card(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().clip(rounded).background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, rounded).padding(horizontal = 14.dp, vertical = 14.dp),
    content = content,
)

@Composable
fun Panel(modifier: Modifier = Modifier, highlight: Boolean = false, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val line = if (highlight) LocalMoneyColors.current.warning else MaterialTheme.colorScheme.outlineVariant
    Column(
        modifier.fillMaxWidth().padding(bottom = 12.dp).clip(rounded).background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .border(1.dp, line, rounded)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp), content = content,
    )
}

/** Row with a title, an optional detail and a value on the right. At least 48 dp high so it is easy to tap. */
@Composable
fun Line(title: String, detail: String? = null, value: String? = null, valueColor: Color = Color.Unspecified, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .heightIn(min = 48.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Muted(detail)
        }
        if (value != null) {
            Text(value, Modifier.padding(start = 12.dp), color = valueColor, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun SecondaryButton(text: String, enabled: Boolean = true, onClick: () -> Unit) = OutlinedButton(
    onClick, enabled = enabled, colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary),
) { Text(text) }

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun Bar(fraction: Float, color: Color = MaterialTheme.colorScheme.primary) {
    Box(
        Modifier.fillMaxWidth().padding(bottom = 6.dp).height(6.dp).clip(RoundedCornerShape(3.dp))
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction.coerceIn(0f, 1f), 0f..1f) }
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(color))
    }
}

/** Switches a breakdown between where the money goes and where it comes from. */
@Composable
fun FlowSwitch(income: Boolean, onChange: (Boolean) -> Unit) = SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 28.dp)) {
    listOf(false to "Gastos", true to "Ingresos").forEachIndexed { index, (value, label) ->
        SegmentedButton(
            selected = income == value, onClick = { onChange(value) }, shape = SegmentedButtonDefaults.itemShape(index, 2),
            colors = SegmentedButtonDefaults.colors(inactiveContainerColor = Color.Transparent),
        ) { Text(label) }
    }
}

/** The movements behind one figure of a breakdown. */
class Detail(val title: String, val movements: List<MovementEntity>)

@Composable
fun DetailSheet(detail: Detail, state: UiState, onOpen: (Long) -> Unit, onClose: () -> Unit) = Sheet(onClose) {
    Text(detail.title, style = MaterialTheme.typography.titleLarge)
    Column {
        detail.movements.sortedByDescending { kotlin.math.abs(it.amountMinor) }
            .forEach { MovementRow(it, state, showDate = true, onClick = { onClose(); onOpen(it.id) }) }
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun MovementRow(movement: MovementEntity, state: UiState, showDate: Boolean = false, selected: Boolean = false, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val positive = movement.amountMinor > 0 && !movement.internal
    // Worked out once per row, not once per use: a list can draw dozens of rows while it scrolls.
    val dateText = if (showDate) state.dayOf(movement).short(LocalDate.now(state.zone)) else null
    Row(
        Modifier.fillMaxWidth().then(if (selected) Modifier.background(MaterialTheme.colorScheme.primaryContainer) else Modifier)
            .combinedClickable(onLongClick = onLongClick, onClick = onClick).heightIn(min = 56.dp).padding(vertical = 8.dp)
            .semantics(mergeDescendants = true) {
                this.selected = selected
                contentDescription = listOfNotNull(
                    state.displayName(movement.concept).ifEmpty { "Sin concepto" }, state.categoryName(movement),
                    dateText, spokenMoney(movement.amountMinor, movement.currency),
                    if (movement.pending && !movement.provisional) "por revisar" else null,
                ).joinToString(", ")
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(state.categoryIcon(movement), Modifier.width(36.dp), style = MaterialTheme.typography.titleMedium)
        Column(Modifier.weight(1f)) {
            Text(state.displayName(movement.concept).ifEmpty { "Sin concepto" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val details = listOfNotNull(
                state.accountLabel(movement.accountId),
                dateText,
                // Each side of a refund says who the other one is, so the pair is seen from both.
                state.movement(movement.refundOf)?.takeIf { movement.amountMinor > 0 }?.let { "Devuelve ${state.displayName(it.concept).ifEmpty { "un gasto" }}" },
                state.refunded[movement.id]?.takeIf { movement.amountMinor < 0 }?.let { "Devuelto ${formatMoney(it)}" },
                if (movement.transferId != null) "Traspaso" else state.categoryName(movement),
                if (movement.provisional) "Retención" else if (movement.pending) "Por revisar" else null,
                if (movement.excluded) "Fuera de estadísticas" else null,
                state.tags[movement.id]?.takeIf { it.isNotEmpty() }?.sorted()?.joinToString(" ") { "#$it" },
                movement.note.ifEmpty { null },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (movement.accountId != null) BankDot(bankOf(movement.accountId))
                Text(
                details.joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = if (movement.pending && !movement.provisional) LocalMoneyColors.current.warning else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            (if (positive) "+" else "") + formatMoney(movement.amountMinor, movement.currency),
            Modifier.padding(start = 12.dp), fontWeight = FontWeight.Medium,
            color = when {
                movement.internal -> MaterialTheme.colorScheme.onSurfaceVariant
                positive -> LocalMoneyColors.current.income
                else -> MaterialTheme.colorScheme.onSurface
            },
        )
    }
}
