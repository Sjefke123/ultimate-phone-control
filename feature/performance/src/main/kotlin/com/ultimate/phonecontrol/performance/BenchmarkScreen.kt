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
        scope.launch { try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { err = e.message ?: "Onbekende fout" } finally { step = null } }
    }
    Page("Benchmark") {
        item {
            NeonCard {
                Title("Losse meting")
                Body("Meet processor, geheugen en opslag. De punten zijn alleen binnen deze app te vergelijken.", Modifier.padding(vertical = 8.dp))
                NeonButton("Meting starten", Modifier.fillMaxWidth(), step == null, Icons.Rounded.Timer) { go { step = "Starten"; res = Benchmark.run { step = it } } }
            }
        }
        item {
            NeonCard {
                Title("Voor en na een preset")
                Body("Drie metingen voor en drie na het toepassen, ongeveer 30 seconden. De preset blijft daarna actief; herstellen kan bij Presets.", Modifier.padding(vertical = 8.dp))
                Chips(options, pick, { it.name }) { pick = it }
                Spacer(Modifier.height(8.dp))
                NeonButton("Vergelijken", Modifier.fillMaxWidth(), step == null, Icons.Rounded.Balance) {
                    go {
                        cmp = null
                        val b = List(3) { i -> Benchmark.run { s -> step = "Voor, meting ${i + 1}: $s" } }
                        step = "${pick.name} toepassen"
                        applied = PresetEngine.apply(pick)
                        delay(2000) // laat het systeem tot rust komen
                        val a = List(3) { i -> Benchmark.run { s -> step = "Na, meting ${i + 1}: $s" } }
                        cmp = pick.name to Benchmark.compare(b, a)
                    }
                }
            }
        }
        step?.let { item { Loading(it) } }
        err?.let { item { NeonCard { Body("Meting mislukt: $it", color = Neon.bad) } } }
        cmp?.let { (n, l) ->
            item {
                NeonCard(glow = true) {
                    Title("Effect van $n")
                    l.forEach { RowItem(it.name, "%.1f → %.1f (%+.1f%%). %s".format(it.before, it.after, it.pct, it.verdict.text),
                        when (it.verdict) { Verdict.BETTER -> Icons.Rounded.TrendingUp; Verdict.WORSE -> Icons.Rounded.TrendingDown; else -> Icons.Rounded.DragHandle },
                        when (it.verdict) { Verdict.BETTER -> LocalAccent.current.main; Verdict.WORSE -> Neon.bad; else -> Neon.dim }) }
                    Body("Toegepast: ${applied.count { it.status == Status.DONE || it.status == Status.ALREADY }} van ${applied.size} instellingen. Hz en animaties maken het toestel vloeiender, maar niet rekenkundig sneller.")
                }
            }
        }
        res?.let { b ->
            item {
                NeonCard(glow = true) {
                    KeyValue("CPU, één kern", "%.0f punten".format(b.single)); KeyValue("CPU, alle kernen", "%.0f punten".format(b.multi))
                    KeyValue("Geheugen kopiëren", "%.1f GB/s".format(b.memGbs)); KeyValue("Opslag schrijven", "%.0f MB/s".format(b.writeMbs)); KeyValue("Opslag lezen", "%.0f MB/s".format(b.readMbs))
                    Body("Lezen kan hoger uitvallen doordat Android bestanden in het geheugen bewaart.")
                }
            }
        }
    }
}
