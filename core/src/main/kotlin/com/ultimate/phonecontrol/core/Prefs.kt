package com.ultimate.phonecontrol.core

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.store by preferencesDataStore("settings")

class Pref<T>(val key: Preferences.Key<T>, val default: T, val exported: Boolean = true)

class Prefs(private val c: Context) {
    fun <T> flow(p: Pref<T>): Flow<T> = c.store.data.map { it[p.key] ?: p.default }
    suspend fun <T> get(p: Pref<T>): T = flow(p).first()
    suspend fun <T> set(p: Pref<T>, v: T) { c.store.edit { it[p.key] = v } }
    /** Several values in one atomic write. */
    suspend fun edit(block: (MutablePreferences) -> Unit) { c.store.edit { block(it) } }
    suspend fun reset() { c.store.edit { it.clear() } }

    companion object {
        val BACKGROUND = Pref(stringPreferencesKey("background"), "AMOLED")
        val ACCENT = Pref(stringPreferencesKey("accent"), "EMERALD")
        val MOTION = Pref(booleanPreferencesKey("motion"), true)
        val WALLPAPER = Pref(stringPreferencesKey("wallpaper"), "", exported = false)
        val UNUSED_DAYS = Pref(intPreferencesKey("unused_days"), 30)
        val LARGE_MB = Pref(intPreferencesKey("large_mb"), 100)
        val CONSENT = Pref(booleanPreferencesKey("one_click_consent"), false, exported = false)
        val ACTIONS = Pref(stringSetPreferencesKey("one_click_actions"), OneClick.defaults)
        val LOW_REMINDER = Pref(intPreferencesKey("charge_limit"), 80)

        // Internal state: does not belong in an export.
        val USE_ROOT = Pref(booleanPreferencesKey("use_root"), false, exported = false)
        val BASELINE = Pref(stringPreferencesKey("baseline"), "{}", exported = false)
        val ACTIVE_PRESET = Pref(stringPreferencesKey("active_preset"), "", exported = false)
        /** Old values of a change in progress. Not empty after a restart means: it was interrupted. */
        val JOURNAL = Pref(stringPreferencesKey("journal"), "", exported = false)
        /** Values from before the active preset, game or automation. */
        val LAYERS = Pref(stringPreferencesKey("layers"), "[]", exported = false)
        /** Settings that could not be put back yet, for example because Shizuku is not running. */
        val RETRY = Pref(stringSetPreferencesKey("retry"), emptySet(), exported = false)
        val LIMITED = Pref(stringSetPreferencesKey("limited_apps"), emptySet(), exported = false)
        val REMOVED = Pref(stringSetPreferencesKey("removed_apps"), emptySet(), exported = false)
        /** The own selection of system apps to remove. */
        val DEBLOAT = Pref(stringSetPreferencesKey("debloat_selection"), emptySet())
        val HISTORY = Pref(booleanPreferencesKey("battery_history"), true)
        val GAME_WATCH = Pref(booleanPreferencesKey("game_watch"), false, exported = false)
        val RESTRICTED = Pref(stringSetPreferencesKey("restricted_apps"), emptySet(), exported = false)
        val RULE_STATE = Pref(stringPreferencesKey("rule_state"), "{}", exported = false)

        /** Needed to put Android settings back; a reset of the app must not lose this. */
        val undo: List<Pref<*>> = listOf(BASELINE, LAYERS, RETRY, JOURNAL, ACTIVE_PRESET, RESTRICTED, LIMITED, REMOVED)

        val exportable: List<Pref<*>> = listOf(BACKGROUND, ACCENT, MOTION, UNUSED_DAYS, LARGE_MB, ACTIONS, LOW_REMINDER, HISTORY, DEBLOAT)
    }
}
