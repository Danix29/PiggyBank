package io.github.danix29.piggybank.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.core.Templates
import io.github.danix29.piggybank.data.NoticeEntity

private val currencyWords = setOf("€", "EUR", "euro", "euros")

private class Word(val text: String, val range: IntRange)

private val wordPattern = Regex("""\S+""")
private fun wordsOf(text: String): List<Word> = wordPattern.findAll(text).map { Word(it.value, it.range) }.toList()

/**
 * The user marks the amount and the shop on one notice that could not be read, and the app learns that wording.
 * Nothing leaves the phone: the pattern keeps the words around and lets every number vary.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun TeachSheet(notice: NoticeEntity, act: Act, onClose: () -> Unit) {
    val text = notice.text
    val words = remember(text) { wordsOf(text) }
    var amount by rememberSaveable { mutableStateOf<Int?>(null) }
    var shopFrom by rememberSaveable { mutableStateOf<Int?>(null) }
    var shopTo by rememberSaveable { mutableStateOf<Int?>(null) }
    var noShop by rememberSaveable { mutableStateOf(false) }
    var income by rememberSaveable { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    /** "23,40 €" is one thing for the user, so the symbol that follows is taken with it. */
    fun amountRange(i: Int): IntRange {
        val next = words.getOrNull(i + 1)?.takeIf { it.text.trimEnd('.', ',') in currencyWords }
        return words[i].range.first..(next ?: words[i]).range.last
    }
    val amountMarked = amount?.let(::amountRange)
    val shopMarked = if (noShop) null else shopFrom?.let { from -> words[from].range.first..words[shopTo ?: from].range.last }
    val step = when {
        amount == null -> 1
        shopFrom == null && !noShop -> 2
        shopTo == null && !noShop -> 3
        else -> 4
    }
    val template = remember(amountMarked, shopMarked, income, step) {
        if (step < 4 || amountMarked == null) null else Templates.build(notice.source, text, amountMarked, shopMarked, income)
    }

    Sheet(onClose) {
        Text("Enseñar a leer este aviso", style = MaterialTheme.typography.titleLarge)
        Text(
            when (step) {
                1 -> "Toca el importe."
                2 -> "Toca la primera palabra del comercio, o di que no tiene."
                3 -> "Toca la última palabra del comercio."
                else -> "¿Es un gasto o un ingreso?"
            },
            fontWeight = FontWeight.Medium,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            words.forEachIndexed { i, word ->
                val inAmount = amountMarked != null && word.range.first >= amountMarked.first && word.range.last <= amountMarked.last
                val inShop = shopMarked != null && word.range.first >= shopMarked.first && word.range.last <= shopMarked.last
                FilterChip(
                    selected = inAmount || inShop,
                    onClick = {
                        failed = false
                        when (step) {
                            1 -> amount = i
                            2 -> shopFrom = i
                            3 -> if (i >= (shopFrom ?: i)) shopTo = i
                            else -> Unit
                        }
                    },
                    label = { Text(word.text) },
                )
            }
        }
        if (step == 2) TextButton(onClick = { noShop = true }) { Text("No tiene comercio") }
        if (step >= 4) {
            Choices(listOf(false, true), income, { if (it) "Ingreso" else "Gasto" }) { income = it }
            if (template == null) Text("No he podido aprender este formato. Prueba a marcar el importe otra vez.", color = LocalMoneyColors.current.warning)
            else Muted("Aprenderé las palabras de alrededor y dejaré que cambien los números.")
        }
        Row {
            Button(enabled = template != null, onClick = { act { saveTemplate(template!!) }; onClose() }) { Text("Aprender") }
            TextButton(onClick = { amount = null; shopFrom = null; shopTo = null; noShop = false; failed = false }) { Text("Empezar otra vez") }
            TextButton(onClick = onClose) { Text("Cancelar") }
        }
    }
}
