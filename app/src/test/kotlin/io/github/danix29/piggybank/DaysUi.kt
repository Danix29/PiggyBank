package io.github.danix29.piggybank

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performClick

/** The days of the history start closed: waits for them and opens the first one. */
fun ComposeTestRule.openFirstDay() {
    val closed = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Cerrado")
    waitUntil(5_000) { onAllNodes(closed).fetchSemanticsNodes().isNotEmpty() }
    onAllNodes(closed)[0].performClick()
    waitForIdle()
}
