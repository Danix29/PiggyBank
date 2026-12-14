package io.github.danix29.piggybank

import android.content.Context
import androidx.core.content.edit

/**
 * Says whether the database is worth opening. Android restarts this process often just to listen, and SQLite is most of
 * what it would load. Unknown counts as pending, and the daily check looks at the database anyway.
 */
class WorkHints(context: Context) {
    private val store = context.getSharedPreferences("work", Context.MODE_PRIVATE)

    var hasPendingNotices: Boolean
        get() = store.getBoolean(NOTICES, true)
        set(value) = save(NOTICES, value)

    var hasPendingOutbox: Boolean
        get() = store.getBoolean(OUTBOX, true)
        set(value) = save(OUTBOX, value)

    /** True once after each update, whose new code may know what to do with old data. */
    fun isFirstStart(version: Int): Boolean {
        if (store.getInt(VERSION, 0) == version) return false
        store.edit { putInt(VERSION, version) }
        return true
    }

    /** Written at once when there is work, because the process could be killed right after. */
    private fun save(key: String, value: Boolean) {
        if (store.contains(key) && store.getBoolean(key, true) == value) return
        store.edit(commit = value) { putBoolean(key, value) }
    }

    private companion object {
        const val NOTICES = "pendingNotices"
        const val OUTBOX = "pendingOutbox"
        const val VERSION = "version"
    }
}
