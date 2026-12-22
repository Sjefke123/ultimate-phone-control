package com.ultimate.phonecontrol.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.sqrt

data class Bench(val single: Float, val multi: Float, val memGbs: Float, val writeMbs: Float, val readMbs: Float) {
    fun metrics() = listOf("CPU, één kern" to single, "CPU, alle kernen" to multi, "Geheugen" to memGbs, "Opslag schrijven" to writeMbs)
}

enum class Verdict(val text: String) { BETTER("Aantoonbaar sneller"), WORSE("Aantoonbaar trager"), NONE("Geen aantoonbaar verschil") }
data class Comparison(val name: String, val before: Float, val after: Float, val verdict: Verdict) { val pct get() = if (before == 0f) 0f else (after - before) * 100 / before }

object Benchmark {
    private fun cpu(ms: Long): Long {
        val end = System.nanoTime() + ms * 1_000_000
        var n = 3L
        var work = 0L
        while (System.nanoTime() < end) repeat(200) {
            val lim = sqrt(n.toDouble()).toLong()
            var d = 3L
            while (d <= lim) { work++; if (n % d == 0L) break; d += 2 }
            n += 2
            if (n > 2_000_000) n = 3
        }
        return work
    }

    suspend fun run(ms: Long = 1200, onStep: (String) -> Unit = {}): Bench = withContext(Dispatchers.Default) {
        onStep("Eén kern"); cpu(200)
        val single = cpu(ms) / ms.toFloat()
        onStep("Alle kernen")
        val sums = LongArray(Runtime.getRuntime().availableProcessors())
        sums.indices.map { i -> Thread { sums[i] = cpu(ms) }.apply { start() } }.forEach { it.join() }
        onStep("Geheugen")
        val src = ByteArray(16 shl 20) { it.toByte() }
        val dst = ByteArray(16 shl 20)
        val t0 = System.nanoTime()
        repeat(24) { System.arraycopy(src, 0, dst, 0, src.size) }
        val mem = 24f * src.size / (System.nanoTime() - t0)
        onStep("Opslag")
        val f = File(Core.app.cacheDir, "bench.bin")
        try {
            val buf = ByteArray(4 shl 20).also { java.util.Random(1).nextBytes(it) }
            val w0 = System.nanoTime()
            RandomAccessFile(f, "rw").use { r -> repeat(24) { r.write(buf) }; r.fd.sync() }
            val w = 96f / ((System.nanoTime() - w0) / 1e9f)
            val r0 = System.nanoTime()
            RandomAccessFile(f, "r").use { r -> while (r.read(buf) > 0) Unit }
            Bench(single, sums.sum() / ms.toFloat(), mem, w, 96f / ((System.nanoTime() - r0) / 1e9f))
        } finally { f.delete() }
    }

    /** Pas een verschil als alle metingen gescheiden liggen én het groter is dan 3%: anders is het meetruis. */
    fun compare(before: List<Bench>, after: List<Bench>): List<Comparison> = before.first().metrics().indices.map { i ->
        val b = before.map { it.metrics()[i].second }.sorted()
        val a = after.map { it.metrics()[i].second }.sorted()
        val mb = b[b.size / 2]; val ma = a[a.size / 2]
        Comparison(before.first().metrics()[i].first, mb, ma, when {
            a.first() > b.last() && ma > mb * 1.03f -> Verdict.BETTER
            a.last() < b.first() && ma < mb * .97f -> Verdict.WORSE
            else -> Verdict.NONE
        })
    }
}
