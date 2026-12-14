package io.github.danix29.piggybank

import android.content.Context
import androidx.core.content.edit
import io.github.danix29.piggybank.core.Source
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ThemeMode { SUN, AUTO, MOON }

data class Preferences(
    val theme: ThemeMode = ThemeMode.MOON,
    val lock: Boolean = !BuildConfig.DEBUG,
    val sources: Set<Source> = Source.entries.toSet(),
    val alertDays: Int = 3,
    /** Seconds away before the app asks again. [NEVER] keeps it open until Android closes it. */
    val lockAfterSec: Int = 60,
    val discreet: Boolean = false,
    val hideAmountsInAlerts: Boolean = false,
    val wifiOnly: Boolean = false,
    val beta: Boolean = false,
) {
    companion object {
        const val NEVER = -1
        val LOCK_CHOICES = listOf(0, 30, 60, 300, NEVER)
    }
}

class Settings(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load().also { Discreet.on = it.discreet })
    val preferences: StateFlow<Preferences> = state.asStateFlow()

    private fun load(): Preferences {
        val base = Preferences()
        return Preferences(
            theme = ThemeMode.entries.find { it.name == store.getString("theme", null) } ?: base.theme,
            lock = store.getBoolean("lock", base.lock),
            sources = store.getStringSet("sources", null)
                ?.mapNotNull { name -> Source.entries.find { it.name == name } }?.toSet() ?: base.sources,
            alertDays = store.getInt("alertDays", base.alertDays).coerceIn(1, 7),
            lockAfterSec = store.getInt("lockAfterSec", base.lockAfterSec).takeIf { it in Preferences.LOCK_CHOICES } ?: base.lockAfterSec,
            discreet = store.getBoolean("discreet", false),
            hideAmountsInAlerts = store.getBoolean("hideAmountsInAlerts", false),
            wifiOnly = store.getBoolean("wifiOnly", false),
            beta = store.getBoolean("beta", false),
        )
    }

    /** True once for each new version, except on the very first start, where there is nothing new to tell. */
    fun isNewVersion(code: Int): Boolean {
        val seen = store.getInt("seenVersion", 0)
        if (seen == code) return false
        store.edit { putInt("seenVersion", code) }
        return seen != 0
    }

    fun change(transform: (Preferences) -> Preferences) {
        state.update(transform)
        val value = state.value
        Discreet.on = value.discreet
        store.edit {
            putString("theme", value.theme.name)
            putBoolean("lock", value.lock)
            putStringSet("sources", value.sources.map { it.name }.toSet())
            putInt("alertDays", value.alertDays)
            putInt("lockAfterSec", value.lockAfterSec)
            putBoolean("discreet", value.discreet)
            putBoolean("hideAmountsInAlerts", value.hideAmountsInAlerts)
            putBoolean("wifiOnly", value.wifiOnly)
            putBoolean("beta", value.beta)
        }
    }
}
