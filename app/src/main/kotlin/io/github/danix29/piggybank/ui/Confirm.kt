package io.github.danix29.piggybank.ui

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Asks for the fingerprint or the screen lock again before something that cannot be undone, then runs the action.
 * Without any lock on the phone there is nothing to ask for, so it runs at once.
 */
val LocalConfirm = staticCompositionLocalOf<(String, () -> Unit) -> Unit> { { _, action -> action() } }
