package io.github.danix29.piggybank.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.SPANISH
import io.github.danix29.piggybank.core.MonthPoint
import io.github.danix29.piggybank.core.niceCeiling
import java.time.format.TextStyle as MonthStyle

/** Compact amount without cents for axes and calendar cells: 850, 1,2k, 15k. */
fun compactEuros(minor: Long): String {
    if (io.github.danix29.piggybank.Discreet.on) return "••"
    val euros = minor / 100.0
    val size = kotlin.math.abs(euros)
    return when {
        size >= 9_950 -> "%.0fk".format(SPANISH, euros / 1_000)
        size >= 999.5 -> "%.1fk".format(SPANISH, euros / 1_000)
        size >= 9.95 -> "%.0f".format(SPANISH, euros)
        else -> "%.1f".format(SPANISH, euros)
    }.replace(",0", "")
}

@Composable
fun LegendKey(text: String, color: Color) = Row(
    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Box(Modifier.size(8.dp).background(color, CircleShape))
    Muted(text)
}

private class Frame(val left: Float, val bottom: Float, val width: Float)

/** Hairline grid with three ticks. Returns where the data goes. */
private fun DrawScope.grid(top: Long, measurer: TextMeasurer, style: TextStyle, line: Color): Frame {
    val labels = listOf(0L, top / 2, top).map { measurer.measure(compactEuros(it), style) }
    val left = labels.maxOf { it.size.width } + 8.dp.toPx()
    val bottom = size.height - 22.dp.toPx()
    val ceiling = labels.first().size.height / 2f
    labels.forEachIndexed { i, label ->
        val y = bottom - (bottom - ceiling) * i / 2
        drawLine(line, Offset(left, y), Offset(size.width, y), 1.dp.toPx())
        drawText(label, topLeft = Offset(left - 8.dp.toPx() - label.size.width, y - label.size.height / 2f))
    }
    return Frame(left, bottom, size.width - left)
}

private fun DrawScope.height(value: Long, top: Long, bottom: Float, ceiling: Float) = (bottom - ceiling) * value / top

/** Income and expenses side by side. Tapping a month selects it; the caller shows its exact numbers. */
@Composable
fun IncomeExpenseChart(points: List<MonthPoint>, selected: Int, onSelect: (Int) -> Unit) {
    val colors = LocalMoneyColors.current
    val measurer = rememberTextMeasurer()
    val muted = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val strong = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurface)
    val line = MaterialTheme.colorScheme.outlineVariant
    val highlight = MaterialTheme.colorScheme.surfaceVariant
    val top = niceCeiling(points.maxOf { maxOf(it.income, it.expense) })
    // The names of the months are measured when the chart changes, not on every frame.
    val names = remember(points, muted, strong) {
        points.map { point ->
            val name = point.month.month.getDisplayName(MonthStyle.NARROW, SPANISH).takeIf { points.size > 6 }
                ?: point.month.month.getDisplayName(MonthStyle.SHORT, SPANISH).trimEnd('.')
            measurer.measure(name, muted) to measurer.measure(name, strong)
        }
    }
    val shape = remember { Path() }
    val summary = points.joinToString(". ") {
        "${it.month.month.getDisplayName(MonthStyle.FULL, SPANISH)}: ingresos ${compactEuros(it.income)} euros, gastos ${compactEuros(it.expense)} euros"
    }
    Canvas(
        Modifier.fillMaxWidth().height(190.dp).semantics { contentDescription = summary }
            .pointerInput(points.size) {
                detectTapGestures { tap ->
                    val left = 34.dp.toPx()
                    val slot = (size.width - left) / points.size
                    if (tap.x >= left) onSelect(((tap.x - left) / slot).toInt().coerceIn(points.indices))
                }
            }
            // Sliding the finger along the chart moves the selection.
            .pointerInput(points.size) {
                fun at(x: Float) { val left = 34.dp.toPx(); if (x >= left) onSelect(((x - left) / ((size.width - left) / points.size)).toInt().coerceIn(points.indices)) }
                detectHorizontalDragGestures(onDragStart = { at(it.x) }) { change, _ -> at(change.position.x) }
            },
    ) {
        val ceiling = measurer.measure("0", muted).size.height / 2f
        val frame = grid(top, measurer, muted, line)
        val slot = frame.width / points.size
        val bar = minOf(18.dp.toPx(), slot * 0.3f)
        val gap = 2.dp.toPx()
        points.forEachIndexed { i, point ->
            val center = frame.left + slot * (i + 0.5f)
            if (i == selected) {
                drawRoundRect(highlight, Offset(center - slot / 2 + 1, 0f), Size(slot - 2, size.height), CornerRadius(8.dp.toPx()))
            }
            column(shape, colors.income, center - gap / 2 - bar, bar, height(point.income, top, frame.bottom, ceiling), frame.bottom)
            column(shape, colors.expense, center + gap / 2, bar, height(point.expense, top, frame.bottom, ceiling), frame.bottom)
            val label = names[i].let { if (i == selected) it.second else it.first }
            drawText(label, topLeft = Offset(center - label.size.width / 2f, size.height - label.size.height))
        }
    }
}

/** Rounded at the data end, square on the baseline. */
private fun DrawScope.column(shape: Path, color: Color, x: Float, width: Float, height: Float, bottom: Float) {
    if (height <= 0f) return
    val radius = CornerRadius(minOf(4.dp.toPx(), height, width / 2))
    shape.rewind()
    shape.addRoundRect(RoundRect(Rect(x, bottom - height, x + width, bottom), topLeft = radius, topRight = radius))
    drawPath(shape, color)
}

/** This month against the previous one, which stays in grey as the reference. */
@Composable
fun SpendingPaceChart(current: List<Long>, previous: List<Long>, days: Int, selectedDay: Int, onSelect: (Int) -> Unit) {
    val color = LocalMoneyColors.current.expense
    val reference = MaterialTheme.colorScheme.onSurfaceVariant
    val surface = MaterialTheme.colorScheme.background
    val measurer = rememberTextMeasurer()
    val muted = MaterialTheme.typography.labelSmall.copy(color = reference)
    val line = MaterialTheme.colorScheme.outlineVariant
    val cursor = MaterialTheme.colorScheme.outline
    val top = niceCeiling(maxOf(current.maxOrNull() ?: 0, previous.maxOrNull() ?: 0))
    val path = remember { Path() }
    val summary = "Gasto acumulado: ${compactEuros(current.lastOrNull() ?: 0)} euros este mes, ${compactEuros(previous.lastOrNull() ?: 0)} euros el mes anterior completo"
    Canvas(
        Modifier.fillMaxWidth().height(170.dp).semantics { contentDescription = summary }
            .pointerInput(days) {
                detectTapGestures { tap ->
                    val left = 34.dp.toPx()
                    onSelect((((tap.x - left) / (size.width - left)) * (days - 1)).toInt().plus(1).coerceIn(1, days))
                }
            }
            .pointerInput(days) {
                fun at(x: Float) { val left = 34.dp.toPx(); onSelect((((x - left) / (size.width - left)) * (days - 1)).toInt().plus(1).coerceIn(1, days)) }
                detectHorizontalDragGestures(onDragStart = { at(it.x) }) { change, _ -> at(change.position.x) }
            },
    ) {
        val ceiling = measurer.measure("0", muted).size.height / 2f
        val frame = grid(top, measurer, muted, line)
        val usable = frame.width - 6.dp.toPx()
        fun at(day: Int, value: Long) =
            Offset(frame.left + usable * (day - 1) / (days - 1), frame.bottom - height(value, top, frame.bottom, ceiling))
        fun trace(values: List<Long>, ink: Color) {
            path.rewind()
            values.forEachIndexed { i, v -> at(i + 1, v).let { if (i == 0) path.moveTo(it.x, it.y) else path.lineTo(it.x, it.y) } }
            drawPath(path, ink, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        val x = at(selectedDay, 0).x
        drawLine(cursor, Offset(x, ceiling), Offset(x, frame.bottom), 1.dp.toPx())
        trace(previous, reference)
        trace(current, color)
        fun dot(values: List<Long>, ink: Color) {
            val value = values.getOrNull(selectedDay - 1) ?: return
            drawCircle(surface, 6.dp.toPx(), at(selectedDay, value))
            drawCircle(ink, 4.dp.toPx(), at(selectedDay, value))
        }
        dot(previous, reference)
        dot(current, color)
        listOf(1, days / 2, days).forEach { day ->
            val label = measurer.measure("$day", muted)
            val left = (at(day, 0).x - label.size.width / 2f).coerceAtMost(size.width - label.size.width)
            drawText(label, topLeft = Offset(left, size.height - label.size.height))
        }
    }
}
