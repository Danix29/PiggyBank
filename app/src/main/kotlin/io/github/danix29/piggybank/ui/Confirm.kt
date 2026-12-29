package io.github.danix29.piggybank.ui

import androidx.compose.runtime.staticCompositionLocalOf
import io.github.danix29.piggybank.data.Ledger

/**
 * Asks for the fingerprint or the screen lock again before something that cannot be undone, then runs the action.
 * Without any lock on the phone there is nothing to ask for, so it runs at once.
 */
/**
 * Does a change that can be taken back: [block] returns what undoes it. The screen offers it for a few seconds.
 * The message never carries amounts or names.
 */
val LocalUndoable = staticCompositionLocalOf<(String, suspend Ledger.() -> (suspend Ledger.() -> Unit)?) -> Unit> { { _, _ -> } }

/** Proposes something for a few seconds. The message never carries amounts or names. */
val LocalOffer = staticCompositionLocalOf<(String, String, suspend Ledger.() -> Unit) -> Unit> { { _, _, _ -> } }

val LocalConfirm = staticCompositionLocalOf<(String, () -> Unit) -> Unit> { { _, action -> action() } }

/** Like [LocalConfirm], but for secrets: without a screen lock on the phone it refuses instead of going ahead. */
val LocalSecureConfirm = staticCompositionLocalOf<(String, () -> Unit, () -> Unit) -> Unit> { { _, _, refused -> refused() } }
