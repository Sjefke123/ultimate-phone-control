package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Temporary settings of a game or automation, with the values that were there right before. */
internal data class Layer(val owner: String, val preset: String, val under: String, val old: Map<Knob, Int>) {
    fun toJson(): JSONObject = JSONObject().put("owner", owner).put("preset", preset).put("under", under).put("old", JSONObject(encodeKnobs(old)))
    companion object {
        fun list(s: String): List<Layer> = runCatching { JSONArray(s) }.getOrElse { JSONArray() }.let { a ->
            List(a.length()) { a.getJSONObject(it) }.map { Layer(it.getString("owner"), it.getString("preset"), it.optString("under"), decodeKnobs(it.getJSONObject("old").toString())) }
        }
        fun encode(l: List<Layer>): String = JSONArray(l.map { it.toJson() }).toString()
    }
}

/** What a preset would do on this device right now, without changing anything. */
data class Plan(val knob: Knob, val from: Int?, val to: Int, val status: Status, val note: String)

/**
 * Applies changes as transactions. The old values are saved before the first write, so an interrupted change is always rolled back.
 * Games and automations use layers: when they end, exactly their changes are undone.
 */
object PresetEngine {
    private val lock = Mutex()
    private val prefs get() = Core.prefs

    private suspend fun old(k: Knob): Int? = SystemControl.read(k) ?: if (k == Knob.FIXED_PERFORMANCE) 0 else null

    private suspend fun change(k: Knob, v: Int, source: String, before: Int?): Outcome {
        var r = SystemControl.apply(k, v)
        if (r.status == Status.FAILED && before != null) {
            // Failed but possibly half applied: automatically put the old value back.
            val now = SystemControl.read(k)
            if (now != null && now != before) {
                val back = SystemControl.rewrite(k, before) == null
                r = r.copy(detail = r.detail + if (back) tr(S.old_value_restored_automatically) else tr(S.restore_failed_please_check_this_yourself))
            }
        }
        if (r.status != Status.ALREADY)
            Core.db.dao().add(Tx(time = System.currentTimeMillis(), source = source, knob = k.name, oldValue = before, newValue = v,
                status = r.status.name, detail = r.detail, access = k.access?.title ?: tr(S.none)))
        return r
    }

    /** Manual brightness only makes sense after the automatic mode is set. */
    private fun ordered(m: Map<Knob, Int>) = m.entries.sortedBy { it.key == Knob.BRIGHTNESS }

    private class Done(val old: Map<Knob, Int>, val results: Map<Knob, Outcome>, val stuck: Set<Knob>) {
        /** Settings that really changed, with their old value. Includes the ones that failed halfway and could not be put back yet. */
        val changed get() = old.filterKeys { results[it]?.status == Status.DONE || it in stuck }
        val open get() = results.filterValues { it.status == Status.FAILED || it.status == Status.NEEDS_ACCESS }.keys
    }

    /** The journal is written before the first change and removed by [commit] together with the new state, in one atomic write. */
    private suspend fun transact(source: String, values: Map<Knob, Int>, commit: suspend (Done) -> List<Pair<Pref<*>, Any>>): Done {
        val before = values.keys.mapNotNull { k -> old(k)?.let { k to it } }.toMap()
        prefs.set(Prefs.JOURNAL, JSONObject().put("source", source).put("old", JSONObject(encodeKnobs(before))).toString())
        val results = LinkedHashMap<Knob, Outcome>()
        try {
            for ((k, v) in ordered(values)) results[k] = change(k, v, source, before[k])
            val stuck = before.filter { (k, v) -> results[k]?.status == Status.FAILED && SystemControl.read(k).let { it == null || !SystemControl.same(k, it, v) } }.keys
            val done = Done(before, results, stuck)
            val state = commit(done)
            prefs.edit { e ->
                state.forEach { (p, v) -> @Suppress("UNCHECKED_CAST") (e.set((p as Pref<Any>).key, v)) }
                e.remove(Prefs.JOURNAL.key)
            }
            Core.db.dao().trimTx()
            return done
        } catch (t: Throwable) {
            withContext(NonCancellable) { rollback() }
            throw t
        }
    }

    /** Returns the number of settings put back after an interrupted change. */
    private suspend fun rollback(): Int {
        val j = prefs.get(Prefs.JOURNAL).takeIf { it.isNotEmpty() } ?: return 0
        val before = runCatching { decodeKnobs(JSONObject(j).getJSONObject("old").toString()) }.getOrElse { emptyMap() }
        var n = 0
        val left = mutableMapOf<Knob, Int>()
        for ((k, v) in ordered(before)) {
            val now = SystemControl.read(k)
            if (now == v) continue
            // Not readable now, for example because Shizuku stopped at the restart: try again once access is back.
            if (now == null) { left[k] = v; continue }
            val r = change(k, v, tr(S.interrupted_change), now)
            if (r.status == Status.DONE) n++ else left[k] = v
        }
        val base = decodeKnobs(prefs.get(Prefs.BASELINE))
        val retry = prefs.get(Prefs.RETRY)
        prefs.edit { it[Prefs.BASELINE.key] = encodeKnobs(left + base); it[Prefs.RETRY.key] = retry + left.keys.map { k -> k.name }; it.remove(Prefs.JOURNAL.key) }
        return n
    }

    /**
     * Battery presets never make something worse than the user already had: a shorter timeout or lower brightness stays.
     */
    internal fun tighten(p: Preset, base: Map<Knob, Int>, now: Map<Knob, Int>): Map<Knob, Int> = if (!p.saves) p.relevant() else p.relevant().mapValues { (k, v) ->
        val had = base[k] ?: now[k]
        when (k) {
            Knob.TIMEOUT -> if (had != null && had > 0) minOf(v, had) else v
            // The manual value only counts if the display was not on automatic.
            Knob.BRIGHTNESS -> if (had != null && had > 0 && (base[Knob.AUTO_BRIGHTNESS] ?: now[Knob.AUTO_BRIGHTNESS]) == 0) minOf(v, had) else v
            else -> v
        }
    }

    private suspend fun values(p: Preset, under: Map<Knob, Int>): Map<Knob, Int> {
        val now = listOf(Knob.TIMEOUT, Knob.BRIGHTNESS, Knob.AUTO_BRIGHTNESS).mapNotNull { k -> SystemControl.read(k)?.let { k to it } }.toMap()
        return tighten(p, under, now)
    }

    suspend fun plan(p: Preset): List<Plan> = values(p, merged(layers())).map { (k, v) ->
        val from = old(k)
        val no = SystemControl.unsupported(k)
        val need = k.access?.takeIf { !it.granted() }
        val blind = SystemControl.unreadable(k, from)
        when {
            no != null -> Plan(k, from, v, Status.UNSUPPORTED, no)
            from != null && SystemControl.same(k, from, v) -> Plan(k, from, v, Status.ALREADY, tr(S.already_set))
            need != null -> Plan(k, from, v, Status.NEEDS_ACCESS, tr(S.requires, need.title))
            blind != null -> Plan(k, from, v, blind.status, blind.detail)
            else -> Plan(k, from, v, Status.DONE, "${from?.let { k.format(it) } ?: tr(S.unknown)} → ${k.format(v)}")
        }
    }

    private suspend fun <T> locked(block: suspend () -> T): T { Recovery.await(); return lock.withLock { block() } }

    /** The user's own values: what was set before the oldest layer that touched a setting. */
    private fun merged(layers: List<Layer>): Map<Knob, Int> = layers.asReversed().fold(emptyMap<Knob, Int>()) { m, l -> m + l.old }

    private suspend fun layers() = Layer.list(prefs.get(Prefs.LAYERS))

    /** Everything that can go back to its old value. */
    val changed: Flow<Map<Knob, Int>> get() = combine(prefs.flow(Prefs.LAYERS), prefs.flow(Prefs.BASELINE)) { l, b -> merged(Layer.list(l)) + decodeKnobs(b) }

    private suspend fun leftovers(open: Map<Knob, Int>): List<Pair<Pref<*>, Any>> = if (open.isEmpty()) emptyList() else
        listOf(Prefs.BASELINE to encodeKnobs(open + decodeKnobs(prefs.get(Prefs.BASELINE))), Prefs.RETRY to (prefs.get(Prefs.RETRY) + open.keys.map { it.name }))

    /** A choice of the user: replaces the previous preset and everything games or automations changed. */
    suspend fun apply(p: Preset): List<Outcome> = locked {
        val under = merged(layers())
        val want = values(p, under)
        val back = under - want.keys
        val r = transact(p.name, back + want) { d ->
            val mine = want.keys.mapNotNull { k -> (under[k] ?: d.changed[k])?.let { k to it } }.toMap()
            val any = want.keys.any { it !in d.open && d.results[it]?.status != Status.UNSUPPORTED }
            leftovers(back.filterKeys { it in d.open }) + listOf(Prefs.LAYERS to Layer.encode(if (mine.isEmpty()) emptyList() else listOf(Layer(PRESET, p.id, "", mine))),
                Prefs.ACTIVE_PRESET to (if (any) p.id else ""))
        }
        Automation.sample()
        want.keys.map { r.results.getValue(it) }
    }

    suspend fun applyOne(k: Knob, v: Int, source: String = tr(S.manual)): Outcome = locked {
        val under = merged(layers())
        transact(source, mapOf(k to v)) { d ->
            // While a layer holds this setting, that layer already knows the user's own value.
            listOf(Prefs.BASELINE to encodeKnobs(d.changed.filterKeys { it !in under } + decodeKnobs(prefs.get(Prefs.BASELINE))))
        }.results.getValue(k)
    }

    /** Applies settings for a game or automation. [pop] puts back exactly what was there before. */
    suspend fun push(owner: String, presetId: String, name: String, values: Map<Knob, Int>): List<Outcome> {
        pop(owner)
        return locked {
            val layers = layers()
            val under = prefs.get(Prefs.ACTIVE_PRESET)
            val r = transact(name, values) { d ->
                listOf(Prefs.LAYERS to Layer.encode(layers + Layer(owner, presetId, under, d.changed)), Prefs.ACTIVE_PRESET to presetId.ifEmpty { under })
            }
            Automation.sample()
            r.results.values.toList()
        }
    }

    suspend fun push(owner: String, p: Preset, extra: Map<Knob, Int> = emptyMap()) = push(owner, p.id, p.name, values(p, emptyMap()) + extra)

    suspend fun pop(owner: String): List<Outcome> = locked { popLocked(owner) }

    private suspend fun popLocked(owner: String): List<Outcome> {
        val layers = layers()
        val i = layers.indexOfFirst { it.owner == owner }
        if (i < 0) return emptyList()
        val l = layers[i]
        val above = layers.drop(i + 1)
        // A setting that a newer layer also changed stays; that layer inherits the older value.
        val now = l.old.filterKeys { k -> above.none { k in it.old } }
        val rest = l.old - now.keys
        val moved = mutableSetOf<Knob>()
        val newAbove = above.mapIndexed { n, a ->
            val mine = rest.filterKeys { it in a.old && moved.add(it) }
            a.copy(old = a.old + mine, under = if (n == 0) l.under else a.under)
        }
        val d = transact(tr(S.restore), now) { d ->
            leftovers(now.filterKeys { it in d.open }) + (Prefs.LAYERS to Layer.encode(layers.take(i) + newAbove)) +
                (if (above.isEmpty()) listOf(Prefs.ACTIVE_PRESET to l.under) else emptyList())
        }
        return d.results.values.toList()
    }

    suspend fun layerOwners(): Set<String> = layers().map { it.owner }.toSet()

    /** Reverts exactly one earlier change. */
    suspend fun revert(t: Tx): Outcome {
        val k = Knob.entries.find { it.name == t.knob }
        val old = t.oldValue
        if (k == null || old == null) return Outcome(t.knob, Status.UNSUPPORTED, tr(S.the_old_value_is_unknown))
        val r = applyOne(k, old, tr(S.revert))
        if (r.status == Status.DONE || r.status == Status.ALREADY) Core.db.dao().markReverted(t.id)
        return r
    }

    /** Puts every setting back to the value from before the first change. */
    suspend fun restore(): List<Outcome> = locked {
        val want = merged(layers()) + decodeKnobs(prefs.get(Prefs.BASELINE))
        val r = transact(tr(S.restore), want) { d ->
            listOf(Prefs.BASELINE to encodeKnobs(want.filterKeys { it in d.open }), Prefs.LAYERS to "[]",
                Prefs.ACTIVE_PRESET to "", Prefs.RETRY to d.open.map { it.name }.toSet())
        }
        Automation.sample()
        r.results.values.toList()
    }

    /** After a restart: rolls back an interrupted change and ends game sessions that no longer exist. Returns the number of restored settings. */
    internal suspend fun recover(): Int = lock.withLock {
        var n = rollback()
        for (o in layerOwners().filter { it.startsWith(GAME) }) n += popLocked(o).count { it.status == Status.DONE }
        n
    }

    /** Settings that needed Shizuku or root to be restored are tried again once access is back. */
    internal suspend fun retry(): Int = locked {
        val names = prefs.get(Prefs.RETRY)
        if (names.isEmpty()) return@locked 0
        val base = decodeKnobs(prefs.get(Prefs.BASELINE))
        val want = base.filterKeys { it.name in names }
        val r = transact(tr(S.restore), want) { d ->
            listOf(Prefs.BASELINE to encodeKnobs(base.filterKeys { it !in want || it in d.open }), Prefs.RETRY to d.open.map { it.name }.toSet())
        }
        r.results.values.count { it.status == Status.DONE }
    }

    suspend fun find(id: String): Preset? = Presets.all.find { it.id == id }
        ?: Core.db.dao().presets().first().mapNotNull { runCatching { Preset.fromJson(it.json) }.getOrNull() }.find { it.id == id }

    const val GAME = "game:"
    private const val PRESET = "preset"
}
