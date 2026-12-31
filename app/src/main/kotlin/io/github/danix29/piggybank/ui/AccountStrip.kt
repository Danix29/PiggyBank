package io.github.danix29.piggybank.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.data.AccountEntity

/** Stands for "no account at all", which an empty selection cannot: that means every one. */
const val NO_ACCOUNT = ""

/** Accounts in one sliding line, several at a time. [hidden] holds the ones switched off. */
@Composable
fun AccountStrip(accounts: List<AccountEntity>, hidden: Set<String>, onChange: (Set<String>) -> Unit) {
    val shown = accounts.count { it.id !in hidden }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Muted("Cuentas · $shown de ${accounts.size}", Modifier.weight(1f))
        TextButton(onClick = { onChange(emptySet()) }, enabled = shown < accounts.size) { Text("Todo") }
        TextButton(onClick = { onChange(accounts.map { it.id }.toSet()) }, enabled = shown > 0) { Text("Ninguno") }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
        accounts.forEach { account ->
            val on = account.id !in hidden
            FilterChip(selected = on, onClick = { onChange(if (on) hidden + account.id else hidden - account.id) }, label = { Text(account.label) })
        }
    }
}
