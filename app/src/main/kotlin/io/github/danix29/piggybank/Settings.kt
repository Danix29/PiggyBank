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
)

class Settings(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val preferences: StateFlow<Preferences> = state.asStateFlow()

    private fun load(): Preferences {
        val base = Preferences()
        return Preferences(
            theme = ThemeMode.entries.find { it.name == store.getString("theme", null) } ?: base.theme,
            lock = store.getBoolean("lock", base.lock),
            sources = store.getStringSet("sources", null)
                ?.mapNotNull { name -> Source.entries.find { it.name == name } }?.toSet() ?: base.sources,
            alertDays = store.getInt("alertDays", base.alertDays).coerceIn(1, 7),
        )
    }

    fun change(transform: (Preferences) -> Preferences) {
        state.update(transform)
        val value = state.value
        store.edit {
            putString("theme", value.theme.name)
            putBoolean("lock", value.lock)
            putStringSet("sources", value.sources.map { it.name }.toSet())
            putInt("alertDays", value.alertDays)
        }
    }
}
