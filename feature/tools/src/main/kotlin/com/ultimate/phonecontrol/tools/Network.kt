package com.ultimate.phonecontrol.tools

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ultimate.phonecontrol.core.*
import com.ultimate.phonecontrol.design.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.net.ConnectivityManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

private data class Speed(val down: Float, val up: Float, val ping: NetStats?)

private object Net {
    private const val HOST = "https://speed.cloudflare.com"

    /** Vier parallelle downloads gedurende maximaal acht seconden; de aanloop telt niet mee. */
    fun download(onMbps: (Float) -> Unit): Float {
        val total = java.util.concurrent.atomic.AtomicLong()
        val errors = java.util.concurrent.atomic.AtomicReference<Exception>()
        val end = System.nanoTime() + 8_000_000_000
        val ts = List(4) {
            Thread {
                try {
                    while (System.nanoTime() < end) {
                        val h = URL("$HOST/__down?bytes=25000000").openConnection() as HttpURLConnection
                        h.connectTimeout = 5000; h.readTimeout = 5000
                        try { h.inputStream.use { s -> val b = ByteArray(65536); while (System.nanoTime() < end) { val n = s.read(b); if (n < 0) break; total.addAndGet(n.toLong()) } } } finally { h.disconnect() }
                    }
                } catch (e: Exception) { errors.set(e) }
            }.apply { start() }
        }
        Thread.sleep(1500)
        val b0 = total.get(); val t0 = System.nanoTime()
        while (ts.any { it.isAlive }) { Thread.sleep(250); onMbps((total.get() - b0) * 8000f / (System.nanoTime() - t0)) }
        val r = (total.get() - b0) * 8000f / (System.nanoTime() - t0)
        if (total.get() == 0L) throw errors.get() ?: java.io.IOException("Geen gegevens ontvangen")
        return r
    }

    fun upload(): Float {
        val data = ByteArray(1 shl 20).also { java.util.Random().nextBytes(it) }
        var sent = 0L
        val t0 = System.nanoTime()
        while (System.nanoTime() - t0 < 6_000_000_000) {
            val h = URL("$HOST/__up").openConnection() as HttpURLConnection
            h.connectTimeout = 5000; h.readTimeout = 15000; h.doOutput = true; h.requestMethod = "POST"
            h.setFixedLengthStreamingMode(4 * data.size)
            try { h.outputStream.use { o -> repeat(4) { o.write(data) } }; h.responseCode; sent += 4 * data.size } finally { h.disconnect() }
        }
        return sent * 8000f / (System.nanoTime() - t0)
    }

    /** Eén echte DNS-vraag via UDP; geeft de antwoordtijd in milliseconden. */
    fun dns(server: String): Float? = runCatching {
        DatagramSocket().use { s ->
            s.soTimeout = 1500
            val id = (System.nanoTime() and 0xffff).toInt()
            val q = ByteArrayOutputStream().apply {
                write(byteArrayOf((id shr 8).toByte(), id.toByte(), 1, 0, 0, 1, 0, 0, 0, 0, 0, 0))
                "example.com".split('.').forEach { write(it.length); write(it.toByteArray()) }
                write(byteArrayOf(0, 0, 1, 0, 1))
            }.toByteArray()
            val t = System.nanoTime()
            s.send(DatagramPacket(q, q.size, InetAddress.getByName(server), 53))
            val r = DatagramPacket(ByteArray(512), 512)
            s.receive(r)
            if (r.data[0] != q[0] || r.data[1] != q[1]) null else (System.nanoTime() - t) / 1e6f
        }
    }.getOrNull()
}

@Composable
fun NetworkScreen() {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    val resume = rememberResumeTick()
    var speed by remember { mutableStateOf<Speed?>(null) }
    var state by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var warn by remember { mutableStateOf(false) }
    var dns by remember { mutableStateOf<List<Pair<String, Float?>>>(emptyList()) }
    val snap by remember { DeviceInfo.live(3000) }.collectAsStateWithLifecycle(null)
    val cm = remember { c.getSystemService(ConnectivityManager::class.java) }
    fun test() {
        err = null; speed = null
        scope.launch {
            try {
                state = "Vertraging meten"
                val p = withContext(Dispatchers.IO) { NetProbe.stats(List(10) { NetProbe.rtt() }) }
                val d = withContext(Dispatchers.IO) { Net.download { m -> state = "Downloaden: %.0f Mbit/s".format(m) } }
                state = "Uploaden"
                speed = Speed(d, withContext(Dispatchers.IO) { Net.upload() }, p)
            } catch (e: java.io.IOException) { err = "De testserver is niet bereikbaar (${e.message})" } finally { state = null }
        }
    }
    if (warn) Confirm("Mobiele data gebruiken?", "Een test kan op een snel netwerk honderden MB verbruiken.", "Toch testen", onDismiss = { warn = false }) { test() }
    Page("Netwerk") {
        item {
            NeonCard {
                Title("Snelheidstest")
                speed?.let { KeyValue("Download", "%.1f Mbit/s".format(it.down)); KeyValue("Upload", "%.1f Mbit/s".format(it.up)); it.ping?.let { p -> KeyValue("Vertraging", "%.0f ms, schommeling %.1f ms".format(p.avgMs, p.jitterMs)) } }
                err?.let { Body(it, color = Neon.bad) }
                Body("Verstuurt en ontvangt willekeurige gegevens via speed.cloudflare.com.", Modifier.padding(vertical = 6.dp))
                NeonButton(state ?: "Test starten", Modifier.fillMaxWidth(), state == null, Icons.Rounded.Speed) { if (cm.isActiveNetworkMetered) warn = true else test() }
            }
        }
        item {
            NeonCard {
                Title("Verbinding")
                KeyValue("Type", snap?.network ?: "Lezen")
                val lp = remember(snap?.network) { cm.getLinkProperties(cm.activeNetwork) }
                KeyValue("Interface", lp?.interfaceName ?: "Geen"); KeyValue("IP-adres", lp?.linkAddresses?.joinToString("\n") { it.address.hostAddress.orEmpty() } ?: "Geen")
                KeyValue("Dataverbinding met limiet", if (cm.isActiveNetworkMetered) "Ja" else "Nee")
            }
        }
        item {
            NeonCard {
                Title("DNS")
                KeyValue("Servers", remember(snap?.network) { NetProbe.dnsServers() }.joinToString("\n").ifEmpty { "Onbekend" })
                val lp = remember(snap?.network) { cm.getLinkProperties(cm.activeNetwork) }
                if (Build.VERSION.SDK_INT >= 28) KeyValue("Privé-DNS", if (lp?.isPrivateDnsActive == true) lp.privateDnsServerName ?: "Automatisch" else "Uit")
                dns.forEach { (n, ms) -> KeyValue(n, ms?.let { "%.0f ms".format(it) } ?: "Geen antwoord") }
                GhostButton("Openbare DNS-servers vergelijken", Modifier.fillMaxWidth()) {
                    scope.launch { dns = withContext(Dispatchers.IO) { listOf("Cloudflare" to "1.1.1.1", "Google" to "8.8.8.8", "Quad9" to "9.9.9.9", "AdGuard" to "94.140.14.14").map { (n, ip) -> n to List(4) { Net.dns(ip) }.filterNotNull().minOrNull() }.sortedBy { it.second ?: Float.MAX_VALUE } } }
                }
            }
        }
        item { Head("Wifi-analyse") }
        item { AccessCard(Access.LOCATION, resume) }
        item { WifiCard(tick + resume) { tick++ } }
        item { NeonCard { RowItem("Wifi-instellingen", icon = Icons.Rounded.Wifi) { c.openSettings(Settings.ACTION_WIFI_SETTINGS) }; RowItem("Datagebruik per app", icon = Icons.Rounded.DataUsage) { c.openSettings(Settings.ACTION_DATA_USAGE_SETTINGS) } } }
    }
}

private fun ch(f: Int) = when { f == 2484 -> 14; f < 3000 -> (f - 2407) / 5; f < 5950 -> (f - 5000) / 5; else -> (f - 5950) / 5 }
private fun band(f: Int) = when { f < 3000 -> "2,4 GHz"; f < 5950 -> "5 GHz"; else -> "6 GHz" }

@Suppress("DEPRECATION", "MissingPermission")
@Composable
private fun WifiCard(tick: Int, refresh: () -> Unit) {
    val c = LocalContext.current
    val wm = remember { c.applicationContext.getSystemService(WifiManager::class.java) }
    val info = remember(tick) { runCatching { wm.connectionInfo }.getOrNull()?.takeIf { it.networkId != -1 || it.linkSpeed > 0 } }
    var list by remember { mutableStateOf<List<ScanResult>>(emptyList()) }
    LaunchedEffect(tick) { repeat(4) { list = runCatching { wm.scanResults }.getOrNull().orEmpty().sortedByDescending { it.level }; delay(2000) } }
    NeonCard {
        if (info != null && info.linkSpeed > 0) { KeyValue("Verbonden", "${band(info.frequency)}, kanaal ${ch(info.frequency)}"); KeyValue("Signaal", "${info.rssi} dBm"); KeyValue("Verbindingssnelheid", "${info.linkSpeed} Mbit/s") }
        if (list.isEmpty()) Body("Geen netwerken gevonden. Zet wifi en locatie aan en geef locatietoegang.")
        else {
            val busy = list.groupBy { band(it.frequency) to ch(it.frequency) }
            val best = listOf(1, 6, 11).minBy { x -> list.filter { it.frequency < 3000 && kotlin.math.abs(ch(it.frequency) - x) < 5 }.sumOf { (it.level + 100).coerceAtLeast(0) } }
            Body("Rustigste kanaal op 2,4 GHz: $best. Kanalen kies je in je router.")
            list.take(25).forEach { r -> RowItem(r.SSID.orEmpty().ifEmpty { "Verborgen netwerk" }, "${band(r.frequency)}, kanaal ${ch(r.frequency)}, ${busy[band(r.frequency) to ch(r.frequency)]?.size} op dit kanaal", Icons.Rounded.Wifi, trailing = { Text("${r.level} dBm", color = if (r.level > -65) LocalAccent.current.main else if (r.level > -80) Neon.warn else Neon.bad) }) }
        }
        GhostButton("Opnieuw scannen", Modifier.fillMaxWidth()) { val ok = runCatching { wm.startScan() }.getOrDefault(false); if (!ok) c.toast("Android staat maar enkele scans per twee minuten toe; dit zijn de laatste resultaten"); refresh() }
    }
}
