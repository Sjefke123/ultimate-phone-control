package com.ultimate.phonecontrol.performance

import com.ultimate.phonecontrol.core.R.string as S
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ultimate.phonecontrol.core.*
import com.ultimate.phonecontrol.design.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun BenchmarkScreen() {
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<String?>(null) }
    var res by remember { mutableStateOf<Bench?>(null) }
    var cmp by remember { mutableStateOf<Pair<String, List<Comparison>>?>(null) }
    var applied by remember { mutableStateOf<List<Outcome>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }
    val options = remember { (if (RedMagic.detected) listOf(Presets.redmagic.first()) else emptyList()) + Presets.performance.filter { it.id in setOf("ultimate", "extreme_perf", "sustained", "standard") } + Presets.battery.filter { it.id == "saver" } }
    var pick by remember { mutableStateOf(options.first()) }
    fun go(block: suspend () -> Unit) {
        err = null
        scope.launch { try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { err = e.message ?: tr(S.unknown_error) } finally { step = null } }
    }
    Page(tr(S.benchmark)) {
        item {
            NeonCard {
                Title(tr(S.single_measurement))
                Body(tr(S.measures_processor_memory_and_storage_scores), Modifier.padding(vertical = 8.dp))
                NeonButton(tr(S.start_measurement), Modifier.fillMaxWidth(), step == null, Icons.Rounded.Timer) { go { step = tr(S.start); res = Benchmark.run { step = it } } }
            }
        }
        item {
            NeonCard {
                Title(tr(S.before_and_after_a_preset))
                Body(tr(S.three_measurements_before_and_three_after), Modifier.padding(vertical = 8.dp))
                Chips(options, pick, { it.name }) { pick = it }
                Spacer(Modifier.height(8.dp))
                NeonButton(tr(S.compare), Modifier.fillMaxWidth(), step == null, Icons.Rounded.Balance) {
                    go {
                        cmp = null
                        val b = List(3) { i -> Benchmark.run { s -> step = tr(S.before_measurement, i + 1, s) } }
                        step = tr(S.applying_2, pick.name)
                        applied = PresetEngine.apply(pick)
                        delay(2000) // let the system settle
                        val a = List(3) { i -> Benchmark.run { s -> step = tr(S.after_measurement, i + 1, s) } }
                        cmp = pick.name to Benchmark.compare(b, a)
                    }
                }
            }
        }
        step?.let { item { Loading(it) } }
        err?.let { item { NeonCard { Body(tr(S.measurement_failed, it), color = Neon.bad) } } }
        cmp?.let { (n, l) ->
            item {
                NeonCard(glow = true) {
                    Title(tr(S.effect_of, n))
                    l.forEach { RowItem(it.name, "%.1f → %.1f (%+.1f%%). %s".format(it.before, it.after, it.pct, it.verdict.text),
                        when (it.verdict) { Verdict.BETTER -> Icons.Rounded.TrendingUp; Verdict.WORSE -> Icons.Rounded.TrendingDown; else -> Icons.Rounded.DragHandle },
                        when (it.verdict) { Verdict.BETTER -> LocalAccent.current.main; Verdict.WORSE -> Neon.bad; else -> Neon.dim }) }
                    Body(tr(S.applied_of_settings_hz_and_animations, applied.count { it.status == Status.DONE || it.status == Status.ALREADY }, applied.size))
                }
            }
        }
        res?.let { b ->
            item {
                NeonCard(glow = true) {
                    KeyValue(tr(S.cpu_single_core), tr(S.points, b.single)); KeyValue(tr(S.cpu_all_cores), tr(S.points, b.multi))
                    KeyValue(tr(S.memory_copy), tr(S.gb_s, b.memGbs)); KeyValue(tr(S.storage_write), tr(S.mb_s, b.writeMbs)); KeyValue(tr(S.storage_read), tr(S.mb_s, b.readMbs))
                    Body(tr(S.reads_can_come_out_higher_because))
                }
            }
        }
    }
}
