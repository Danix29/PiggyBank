package io.github.danix29.piggybank.alerts

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Groups a burst of triggers, like a wallet notice and its bank one, into a single [action] after [delayMs].
 * It waits inside a coroutine of a process that is alive anyway, so it adds no wakeup. An action already running is not
 * interrupted: a trigger that arrives meanwhile runs it again afterwards.
 */
class Debounce(private val scope: CoroutineScope, private val delayMs: Long, private val action: suspend () -> Unit) {
    private val lock = Any()
    private var timer: Job? = null
    private var running = false
    private var again = false

    fun trigger() {
        synchronized(lock) {
            if (running) {
                again = true
                return
            }
            timer?.cancel()
            timer = scope.launch { delay(delayMs); run() }
        }
    }

    private suspend fun run() {
        synchronized(lock) { running = true; again = false }
        try {
            action()
        } finally {
            val repeat = synchronized(lock) { running = false; again }
            if (repeat) trigger()
        }
    }
}
