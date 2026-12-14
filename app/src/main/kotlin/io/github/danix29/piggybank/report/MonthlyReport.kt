package io.github.danix29.piggybank.report

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.LedgerLine
import io.github.danix29.piggybank.core.MerchantCard
import io.github.danix29.piggybank.core.Spend
import io.github.danix29.piggybank.core.summarize
import io.github.danix29.piggybank.core.topMerchants
import io.github.danix29.piggybank.core.inMonth
import java.io.OutputStream
import java.time.YearMonth

/** What the report says. Made from the figures of the app only; nothing is looked up anywhere. */
data class ReportData(
    val title: String, val income: Long, val expense: Long, val previousExpense: Long, val categories: List<Pair<Category, Long>>,
    val merchants: List<MerchantCard>, val savingsPercent: Int?,
) {
    val net: Long get() = income - expense
}

fun reportData(title: String, lines: List<LedgerLine>, spends: List<Spend>, month: YearMonth): ReportData {
    val now = summarize(lines, month)
    val before = summarize(lines, month.minusMonths(1))
    return ReportData(
        title, now.income, now.expense, before.expense, now.byCategory.entries.filter { it.value > 0 }.sortedByDescending { it.value }.map { it.key to it.value },
        topMerchants(spends.inMonth(month), month.year, 5), if (now.income > 0) (now.net * 100 / now.income).toInt() else null,
    )
}

private fun euros(minor: Long) = "%s%d,%02d €".format(if (minor < 0) "-" else "", kotlin.math.abs(minor) / 100, kotlin.math.abs(minor) % 100)

/** One A4 page drawn with the PDF support of Android: generated on the phone, never uploaded. */
fun writeReport(data: ReportData, out: OutputStream) {
    val document = PdfDocument()
    try {
        val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        val canvas = page.canvas
        val ink = Paint().apply { color = 0xFF1B1B1B.toInt(); textSize = 12f; isAntiAlias = true }
        val bold = Paint(ink).apply { typeface = Typeface.DEFAULT_BOLD; textSize = 14f }
        val muted = Paint(ink).apply { color = 0xFF6B6B6B.toInt(); textSize = 10f }
        val bar = Paint().apply { color = 0xFFC62828.toInt() }
        var y = 56f
        canvas.drawText("PiggyBank · ${data.title}", 40f, y, Paint(bold).apply { textSize = 20f }); y += 34f
        canvas.drawText("Ingresos ${euros(data.income)}   Gastos ${euros(data.expense)}   Neto ${euros(data.net)}", 40f, y, bold); y += 18f
        data.savingsPercent?.let { canvas.drawText("Ahorro: $it % de lo ingresado", 40f, y, ink); y += 16f }
        if (data.previousExpense > 0) {
            val diff = data.expense - data.previousExpense
            canvas.drawText((if (diff >= 0) "${euros(diff)} más" else "${euros(-diff)} menos") + " de gasto que el mes anterior", 40f, y, ink); y += 16f
        }
        y += 14f
        canvas.drawText("Dónde se fue el dinero", 40f, y, bold); y += 20f
        val largest = data.categories.firstOrNull()?.second?.coerceAtLeast(1) ?: 1
        data.categories.take(12).forEach { (category, total) ->
            canvas.drawText(category.label, 40f, y, ink)
            canvas.drawRect(200f, y - 9f, 200f + 250f * total / largest, y, bar)
            canvas.drawText(euros(total), 470f, y, ink); y += 18f
        }
        y += 14f
        canvas.drawText("Comercios con más gasto", 40f, y, bold); y += 20f
        data.merchants.forEach { m ->
            canvas.drawText("${m.name} (${m.count})".take(46), 40f, y, ink); canvas.drawText(euros(m.total), 470f, y, ink); y += 18f
        }
        canvas.drawText("Generado en tu móvil. Nada de esto sale de él.", 40f, 810f, muted)
        document.finishPage(page)
        document.writeTo(out)
    } finally {
        document.close()
    }
}
