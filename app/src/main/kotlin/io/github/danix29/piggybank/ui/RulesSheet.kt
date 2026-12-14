package io.github.danix29.piggybank.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.data.CategoryRef
import io.github.danix29.piggybank.data.RuleEntity
import io.github.danix29.piggybank.data.followersOf
import io.github.danix29.piggybank.piggy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SEARCH_FROM = 12

private fun String.asName() = replaceFirstChar { it.uppercase() }

/** What the app learned from the corrections of the user. Only read while the sheet is open. */
@Composable
fun RulesSheet(state: UiState, act: Act, onClose: () -> Unit) {
    val dao = LocalContext.current.piggy.database.dao()
    val rules by remember(dao) { dao.observeRules() }.collectAsStateWithLifecycle(emptyList())
    val aliases by remember(dao) { dao.observeAliases() }.collectAsStateWithLifecycle(emptyList())
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var writing by rememberSaveable { mutableStateOf(false) }
    if (writing) return AdvancedRuleEditor(state, act) { writing = false }

    rules.find { it.merchantKey == editing }?.let { return RuleEditor(it, rules, state, act) { editing = null } }
    Sheet(onClose) {
        Text("Reglas y comercios", style = MaterialTheme.typography.titleLarge)
        Muted(if (rules.isEmpty()) "Cuando cambies la categoría de un movimiento, la recordaré para ese comercio." else "Toca una regla para cambiarla o borrarla.")
        if (rules.size >= SEARCH_FROM) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Buscar") })
        val wanted = query.trim().lowercase()
        Column {
            rules.filter { wanted in it.merchantKey || wanted in it.category.label.lowercase() }.forEach { rule ->
                Line(rule.merchantKey.asName(), "${rule.category.icon} ${rule.category.label}", onClick = { editing = rule.merchantKey })
            }
        }
        Text("Mis reglas", fontWeight = FontWeight.Medium)
        if (state.advancedRules.isEmpty()) Muted("Las reglas que escribas a mano, con el importe o la cuenta, aparecerán aquí.")
        state.advancedRules.forEach { rule ->
            Panel {
                Text(describeRule(rule.toCore(), state).ifEmpty { "Sin condiciones" })
                Muted("→ ${labelOf(rule.customId?.let { CategoryRef.Custom(it) } ?: CategoryRef.Builtin(rule.category), state)}")
                TextButton(onClick = { act { deleteAdvancedRule(rule.id) } }) { Text("Borrar regla") }
            }
        }
        SecondaryButton("Nueva regla") { writing = true }
        if (state.shopNames.isNotEmpty()) {
            Text("Nombres de comercio", fontWeight = FontWeight.Medium)
            state.shopNames.forEach { (key, display) ->
                Panel {
                    Text("${key.asName()} se ve como «$display»")
                    TextButton(onClick = { act { renameShop(key, null) } }) { Text("Volver al original") }
                }
            }
        }
        if (aliases.isNotEmpty()) {
            Text("Nombres del mismo comercio", fontWeight = FontWeight.Medium)
            aliases.forEach { alias ->
                Panel {
                    Text("${alias.first.asName()} = ${alias.second.asName()}")
                    TextButton(onClick = { act { deleteAlias(alias) } }) { Text("Son comercios distintos") }
                }
            }
        }
    }
}

@Composable
private fun RuleEditor(rule: RuleEntity, rules: List<RuleEntity>, state: UiState, act: Act, onClose: () -> Unit) {
    var category by rememberSaveable { mutableStateOf(rule.category) }
    var older by rememberSaveable { mutableStateOf(false) }
    val followers by produceState(0, rule, rules, state.movements) {
        value = withContext(Dispatchers.Default) { followersOf(rule, rules, state.movements).size }
    }
    Sheet(onClose) {
        Text(rule.merchantKey.asName(), style = MaterialTheme.typography.titleLarge)
        Choices(Category.entries, category, { "${it.icon} ${it.label}" }) { category = it }
        if (category != rule.category && followers > 0) {
            Toggle("Cambiar también los anteriores", if (followers == 1) "1 movimiento" else "$followers movimientos", older) { older = it }
        }
        Row {
            Button(enabled = category != rule.category, onClick = { act { changeRule(rule.merchantKey, category, older) }; onClose() }) { Text("Guardar") }
            TextButton(onClick = onClose) { Text("Volver") }
        }
        TextButton(onClick = { act { deleteRule(rule.merchantKey) }; onClose() }) { Text("Olvidar esta regla", color = MaterialTheme.colorScheme.error) }
    }
}
