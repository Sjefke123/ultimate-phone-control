package com.ultimate.phonecontrol.performance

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
        scope.launch { try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { err = e.message ?: "Unknown error" } finally { step = null } }
    }
    Page("Benchmark") {
        item {
            NeonCard {
                Title("Single measurement")
                Body("Measures processor, memory and storage. Scores can only be compared within this app.", Modifier.padding(vertical = 8.dp))
                NeonButton("Start measurement", Modifier.fillMaxWidth(), step == null, Icons.Rounded.Timer) { go { step = "Start"; res = Benchmark.run { step = it } } }
            }
        }
        item {
            NeonCard {
                Title("Before and after a preset")
                Body("Three measurements before and three after applying, about 30 seconds. The preset stays active afterwards; restore it under Presets.", Modifier.padding(vertical = 8.dp))
                Chips(options, pick, { it.name }) { pick = it }
                Spacer(Modifier.height(8.dp))
                NeonButton("Compare", Modifier.fillMaxWidth(), step == null, Icons.Rounded.Balance) {
                    go {
                        cmp = null
                        val b = List(3) { i -> Benchmark.run { s -> step = "Before, measurement ${i + 1}: $s" } }
                        step = "Applying ${pick.name}"
                        applied = PresetEngine.apply(pick)
                        delay(2000) // let the system settle
                        val a = List(3) { i -> Benchmark.run { s -> step = "After, measurement ${i + 1}: $s" } }
                        cmp = pick.name to Benchmark.compare(b, a)
                    }
                }
            }
        }
        step?.let { item { Loading(it) } }
        err?.let { item { NeonCard { Body("Measurement failed: $it", color = Neon.bad) } } }
        cmp?.let { (n, l) ->
            item {
                NeonCard(glow = true) {
                    Title("Effect of $n")
                    l.forEach { RowItem(it.name, "%.1f → %.1f (%+.1f%%). %s".format(it.before, it.after, it.pct, it.verdict.text),
                        when (it.verdict) { Verdict.BETTER -> Icons.Rounded.TrendingUp; Verdict.WORSE -> Icons.Rounded.TrendingDown; else -> Icons.Rounded.DragHandle },
                        when (it.verdict) { Verdict.BETTER -> LocalAccent.current.main; Verdict.WORSE -> Neon.bad; else -> Neon.dim }) }
                    Body("Applied: ${applied.count { it.status == Status.DONE || it.status == Status.ALREADY }} of ${applied.size} settings. Hz and animations make the device smoother, but not computationally faster.")
                }
            }
        }
        res?.let { b ->
            item {
                NeonCard(glow = true) {
                    KeyValue("CPU, single core", "%.0f points".format(b.single)); KeyValue("CPU, all cores", "%.0f points".format(b.multi))
                    KeyValue("Memory copy", "%.1f GB/s".format(b.memGbs)); KeyValue("Storage write", "%.0f MB/s".format(b.writeMbs)); KeyValue("Storage read", "%.0f MB/s".format(b.readMbs))
                    Body("Reads can come out higher because Android keeps files in memory.")
                }
            }
        }
    }
}
