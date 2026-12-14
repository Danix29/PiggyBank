package io.github.danix29.piggybank

import io.github.danix29.piggybank.alerts.Debounce
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DebounceTest {
    @Test fun `a burst runs once, after the pause`() {
        val scope = TestScope()
        var runs = 0
        val debounce = Debounce(scope, 2_000) { runs++ }
        debounce.trigger()
        scope.advanceTimeBy(1_500)
        debounce.trigger()
        scope.advanceTimeBy(1_500)
        scope.runCurrent()
        assertEquals("the second trigger moved the pause", 0, runs)
        scope.advanceTimeBy(600)
        scope.runCurrent()
        assertEquals(1, runs)
        scope.advanceUntilIdle()
        assertEquals(1, runs)
    }

    @Test fun `a trigger during the action runs it again without cutting it`() {
        val scope = TestScope()
        val log = mutableListOf<String>()
        lateinit var debounce: Debounce
        debounce = Debounce(scope, 100) {
            log += "start"
            if (log.size == 1) debounce.trigger()
            delay(500)
            log += "end"
        }
        debounce.trigger()
        scope.advanceUntilIdle()
        assertEquals(listOf("start", "end", "start", "end"), log)
    }
}
