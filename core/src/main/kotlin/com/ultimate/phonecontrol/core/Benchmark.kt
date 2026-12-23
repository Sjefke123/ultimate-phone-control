package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.sqrt

data class Bench(val single: Float, val multi: Float, val memGbs: Float, val writeMbs: Float, val readMbs: Float) {
    fun metrics() = listOf(tr(S.cpu_single_core) to single, tr(S.cpu_all_cores) to multi, tr(S.memory) to memGbs, tr(S.storage_write) to writeMbs)
}

enum class Verdict(@param:androidx.annotation.StringRes val textId: Int) { BETTER(S.demonstrably_faster), WORSE(S.demonstrably_slower), NONE(S.no_demonstrable_difference);
    val text get() = tr(textId)
}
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
        onStep(tr(S.single_core)); cpu(200)
        val single = cpu(ms) / ms.toFloat()
        onStep(tr(S.all_cores))
        val sums = LongArray(Runtime.getRuntime().availableProcessors())
        sums.indices.map { i -> Thread { sums[i] = cpu(ms) }.apply { start() } }.forEach { it.join() }
        onStep(tr(S.memory))
        val src = ByteArray(16 shl 20) { it.toByte() }
        val dst = ByteArray(16 shl 20)
        val t0 = System.nanoTime()
        repeat(24) { System.arraycopy(src, 0, dst, 0, src.size) }
        val mem = 24f * src.size / (System.nanoTime() - t0)
        onStep(tr(S.storage))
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

    /** Only a difference if all measurements are separated and it exceeds 3%: otherwise it is noise. */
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
