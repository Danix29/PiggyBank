package io.github.danix29.piggybank.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.danix29.piggybank.capture.NoticeListener
import io.github.danix29.piggybank.piggy

/** The three first steps. Each is done by itself when its work is there; once all are, or the user hides it, the card is gone. */
data class OnboardingStep(val title: String, val detail: String, val done: Boolean)

fun onboardingSteps(listening: Boolean, state: UiState) = listOf(
    OnboardingStep("1. Permiso para leer los avisos", "Solo las apps de banco que elijas.", listening),
    OnboardingStep("2. Tus cuentas principales", "Pon el saldo de tu cuenta, en Ajustes → Cuentas y saldos.", state.balances.isNotEmpty()),
    OnboardingStep("3. Un extracto o una inversión", "Importa un extracto del banco o añade una inversión.", state.assets.isNotEmpty() || state.movements.any { it.imported }),
)

@Composable
fun OnboardingCard(state: UiState, act: Act, onSettings: () -> Unit) {
    if (state.appSettings["onboarding.done"] == "1" || state.accounts.isEmpty()) return
    val context = LocalContext.current
    val steps = onboardingSteps(NoticeListener.isAllowed(context) || !NoticeListener.isEnabled(context), state)
    if (steps.all { it.done }) return
    Section("Para empezar, en tres pasos") {
        Panel(highlight = true) {
            steps.forEach { Line((if (it.done) "✓ " else "") + it.title, it.detail) }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Ir a Ajustes", onClick = onSettings)
                SecondaryButton("Ocultar") { act { setSetting("onboarding.done", "1") } }
            }
        }
    }
}
