package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
import android.util.Base64
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class BackupPart(@param:androidx.annotation.StringRes val titleId: Int, val private: Boolean = false) {
    SETTINGS(S.app_settings_and_theme), PRESETS(S.custom_presets), RULES(S.automations),
    GAMES(S.gaming_profiles, true), WALLPAPER(S.custom_background, true), CLIPS(S.clipboard_notes, true),;
    val title get() = tr(titleId)
}

object Backup {
    private const val FORMAT = 1
    private val dao get() = Core.db.dao()
    val wallpaperFile get() = File(Core.app.filesDir, "wallpaper.jpg")
    private val recovery get() = File(Core.app.filesDir, "recovery.json")
    val hasRecovery get() = recovery.exists()

    suspend fun export(parts: Set<BackupPart>): String {
        val o = JSONObject().put("app", "ultimate-phone-control").put("format", FORMAT).put("time", System.currentTimeMillis())
        for (p in parts) when (p) {
            BackupPart.SETTINGS -> o.put(p.name, JSONObject().apply {
                Prefs.exportable.forEach { pref -> put(pref.key.name, Core.prefs.get(pref).let { if (it is Set<*>) JSONArray(it) else it }) }
            })
            BackupPart.PRESETS -> o.put(p.name, JSONArray(dao.presets().first().map { JSONObject(it.json) }))
            BackupPart.RULES -> o.put(p.name, JSONArray(dao.rules().first().map {
                JSONObject().put("type", it.type).put("enabled", it.enabled).put("threshold", it.threshold).put("preset", it.presetId)
                    .put("start", it.startMin).put("end", it.endMin)
            }))
            BackupPart.GAMES -> o.put(p.name, JSONArray(dao.games().first().map {
                JSONObject().put("pkg", it.pkg).put("preset", it.presetId).put("overlay", it.overlay).put("hidden", it.hidden)
                    .put("brightness", it.brightness).put("timeout", it.timeoutSec).put("dnd", it.dnd).put("ping", it.ping)
            }))
            BackupPart.WALLPAPER -> if (wallpaperFile.exists()) o.put(p.name, Base64.encodeToString(wallpaperFile.readBytes(), Base64.NO_WRAP))
            BackupPart.CLIPS -> o.put(p.name, JSONArray(dao.clips().first().map { JSONObject().put("text", it.text).put("time", it.time).put("pinned", it.pinned) }))
        }
        return o.toString(2)
    }

    /** Validates the whole file before anything is overwritten, and saves a restore point first. */
    suspend fun import(text: String, makeRecovery: Boolean = true): List<String> {
        val o = runCatching { JSONObject(text) }.getOrElse { error(tr(S.this_is_not_a_valid_json)) }
        require(o.optString("app") == "ultimate-phone-control") { tr(S.this_file_is_not_a_backup) }
        require(o.optInt("format") in 1..FORMAT) { tr(S.this_backup_was_made_with_a) }
        fun list(k: String) = o.optJSONArray(k)?.let { a -> List(a.length()) { a.getJSONObject(it) } }
        val presets = list("PRESETS")?.map { Preset.fromJson(it.toString()) }?.filter { p -> Presets.all.none { it.id == p.id } }
        val rules = list("RULES")?.mapNotNull { r ->
            val t = RuleType.entries.find { it.name == r.getString("type") } ?: return@mapNotNull null
            val threshold = r.getInt("threshold").let { if (t.options.isEmpty() || it in t.options) it else t.default }
            Rule(t.name, r.getBoolean("enabled"), threshold, r.optString("preset"), r.optInt("start").coerceIn(0, 1439), r.optInt("end").coerceIn(0, 1439))
        }
        val games = list("GAMES")?.map { GameEntry(it.getString("pkg"), it.getString("preset"), it.getBoolean("overlay"), it.optBoolean("hidden"),
            it.optInt("brightness", -1).coerceIn(-1, 100), it.optInt("timeout", -1).coerceIn(-1, 1800), it.optInt("dnd", -1).coerceIn(-1, 1), it.optBoolean("ping")) }
        val clips = list("CLIPS")?.map { Clip(text = it.getString("text"), time = it.getLong("time"), pinned = it.optBoolean("pinned")) }
        val wall = o.optString("WALLPAPER").takeIf { it.isNotEmpty() }?.let { Base64.decode(it, Base64.DEFAULT) }

        if (makeRecovery) recovery.writeText(export(BackupPart.entries.toSet() - BackupPart.CLIPS))
        val done = mutableListOf<String>()
        o.optJSONObject("SETTINGS")?.let { s ->
            for (p in Prefs.exportable) if (s.has(p.key.name)) restore(p, s)
            done += BackupPart.SETTINGS.title
        }
        presets?.let { dao.clearPresets(); it.forEach { p -> dao.put(CustomPreset(p.id, p.toJson().toString())) }; done += BackupPart.PRESETS.title }
        rules?.let { dao.clearRules(); it.forEach { r -> dao.put(r) }; Automation.schedule(Core.app); done += BackupPart.RULES.title }
        games?.let { dao.clearGames(); it.forEach { g -> dao.put(g) }; done += BackupPart.GAMES.title }
        clips?.let { new ->
            val have = dao.clips().first().map { it.text }.toSet()
            new.filter { it.text !in have }.forEach { dao.put(it) }
            done += BackupPart.CLIPS.title
        }
        wall?.let { wallpaperFile.writeBytes(it); Core.prefs.set(Prefs.WALLPAPER, "${wallpaperFile.path}?${System.currentTimeMillis()}"); done += BackupPart.WALLPAPER.title }
        return done
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun restore(p: Pref<*>, s: JSONObject) {
        val k = p.key.name
        when (p.default) {
            is Boolean -> Core.prefs.set(p as Pref<Boolean>, s.getBoolean(k))
            is Int -> Core.prefs.set(p as Pref<Int>, s.getInt(k).coerceIn(1, 10_000))
            is String -> Core.prefs.set(p as Pref<String>, s.getString(k))
            is Set<*> -> {
                val a = s.getJSONArray(k)
                // Deleting without asking must never be enabled by an imported file.
                val keep = Core.prefs.get(Prefs.ACTIONS).contains(OneClick.CLEAN_JUNK.name)
                Core.prefs.set(p as Pref<Set<String>>, List(a.length()) { a.getString(it) }
                    .filter { n -> OneClick.entries.any { it.name == n } && (keep || n != OneClick.CLEAN_JUNK.name) }.toSet())
            }
        }
    }

    suspend fun undoImport(): List<String> = import(recovery.readText(), makeRecovery = false)

    suspend fun factoryReset() {
        recovery.writeText(export(BackupPart.entries.toSet() - BackupPart.CLIPS))
        val keep = Prefs.undo.map { it to Core.prefs.get(it) } // otherwise reverting is impossible
        Core.prefs.reset()
        @Suppress("UNCHECKED_CAST")
        Core.prefs.edit { e -> keep.forEach { (p, v) -> e[(p as Pref<Any>).key] = v as Any } }
        dao.clearPresets(); dao.clearRules(); dao.clearGames()
        Automation.schedule(Core.app)
    }
}
