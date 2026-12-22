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
import android.app.Activity
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

@Composable
fun ClipboardScreen() {
    val c = LocalContext.current
    val cm = remember { c.getSystemService(ClipboardManager::class.java) }
    val clips by Core.db.dao().clips().collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    fun save(t: String) { if (t.isNotBlank() && clips.none { it.text == t }) scope.launch { Core.db.dao().put(Clip(text = t.take(20_000), time = System.currentTimeMillis())) } }
    Page("Klembord") {
        item {
            NeonCard {
                Body("Android laat apps het klembord alleen lezen als ze open zijn. Bewaar daarom zelf wat je wilt houden. Teksten blijven op dit toestel.")
                NeonButton("Klembord nu bewaren", Modifier.fillMaxWidth().padding(vertical = 10.dp), icon = Icons.Rounded.ContentPaste) {
                    val d = cm.primaryClip
                    val secret = Build.VERSION.SDK_INT >= 33 && d?.description?.extras?.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE) == true
                    if (secret) c.toast("Dit is als gevoelig gemarkeerd en wordt niet bewaard") else { val t = d?.getItemAt(0)?.coerceToText(c)?.toString().orEmpty(); if (t.isBlank()) c.toast("Het klembord is leeg") else save(t) }
                }
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Nieuwe notitie") })
                GhostButton("Notitie bewaren", Modifier.fillMaxWidth().padding(top = 8.dp), text.isNotBlank()) { save(text); text = "" }
            }
        }
        if (clips.isEmpty()) item { NeonCard { Body("Nog niets bewaard.") } }
        items(clips, { it.id }) { x ->
            NeonCard {
                Text(x.text, color = Neon.text, maxLines = 6)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Body(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(x.time)), Modifier.weight(1f))
                    IconButton({ scope.launch { Core.db.dao().put(x.copy(pinned = !x.pinned)) } }) { Icon(Icons.Rounded.PushPin, if (x.pinned) "Losmaken" else "Vastzetten", tint = if (x.pinned) LocalAccent.current.main else Neon.dim) }
                    IconButton({ cm.setPrimaryClip(ClipData.newPlainText("tekst", x.text)) }) { Icon(Icons.Rounded.ContentCopy, "Kopiëren", tint = Neon.dim) }
                    IconButton({ scope.launch { Core.db.dao().deleteClip(x.id) } }) { Icon(Icons.Rounded.Delete, "Verwijderen", tint = Neon.dim) }
                }
            }
        }
    }
}

internal fun qr(text: String): ImageBitmap? = runCatching {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 640, 640)
    val px = IntArray(640 * 640) { if (m[it % 640, it / 640]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
    android.graphics.Bitmap.createBitmap(px, 640, 640, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}.getOrNull()

@Composable
fun QrScreen() {
    val c = LocalContext.current
    val tick = rememberResumeTick()
    var n by remember { mutableIntStateOf(0) }
    val ask = rememberAccessRequest { n++ }
    val ok = remember(tick, n) { Access.CAMERA.granted() }
    var found by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    Page("QR-codes") {
        item { Head("Scannen") }
        item {
            NeonCard {
                when {
                    !ok -> { Body(Access.CAMERA.why); NeonButton("Camera toestaan", Modifier.padding(top = 8.dp)) { ask(Access.CAMERA) } }
                    found == null -> Scanner { found = it }
                    else -> {
                        val f = found!!
                        Text(f, color = Neon.text)
                        // Alleen webadressen openen, en pas nadat het volledige adres zichtbaar is.
                        val web = f.startsWith("https://", true) || f.startsWith("http://", true)
                        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (web) NeonButton("Openen") { if (!c.openFirst(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(f)))) c.toast("Geen browser gevonden") }
                            GhostButton("Kopiëren") { c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("qr", f)) }
                            GhostButton("Opnieuw") { found = null }
                        }
                    }
                }
            }
        }
        item { Head("Maken") }
        item { NeonCard { OutlinedTextField(text, { text = it.take(1000) }, Modifier.fillMaxWidth(), label = { Text("Tekst of webadres") }); val img = remember(text) { if (text.isBlank()) null else qr(text) }; img?.let { Image(it, "QR-code van de ingevoerde tekst", Modifier.fillMaxWidth().padding(top = 12.dp).aspectRatio(1f).clip(RoundedCornerShape(12.dp))) } } }
    }
}

@Composable
private fun Scanner(onFound: (String) -> Unit) {
    val c = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val pool = remember { Executors.newSingleThreadExecutor() }
    var err by remember { mutableStateOf(false) }
    val view = remember { PreviewView(c) }
    DisposableEffect(owner) {
        val fut = ProcessCameraProvider.getInstance(c)
        var disposed = false
        fut.addListener({
            if (!disposed) runCatching {
                val p = fut.get()
                val reader = MultiFormatReader()
                val an = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                an.setAnalyzer(pool) { img ->
                    img.use {
                        val pl = it.planes[0]; val b = ByteArray(pl.buffer.remaining()); pl.buffer.get(b)
                        val s = PlanarYUVLuminanceSource(b, pl.rowStride, it.height, 0, 0, minOf(it.width, pl.rowStride), it.height, false)
                        runCatching { reader.decodeWithState(BinaryBitmap(HybridBinarizer(s))).text }.getOrNull()?.let { t -> ContextCompat.getMainExecutor(c).execute { onFound(t) } }
                        reader.reset()
                    }
                }
                p.unbindAll()
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, Preview.Builder().build().apply { surfaceProvider = view.surfaceProvider }, an)
            }.onFailure { err = true }
        }, ContextCompat.getMainExecutor(c))
        onDispose { disposed = true; if (fut.isDone) runCatching { fut.get().unbindAll() }; pool.shutdown() }
    }
    if (err) Body("De camera is niet beschikbaar.") else AndroidView({ view }, Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(16.dp)))
}

object Torch {
    val on = MutableStateFlow(false)
    fun toggle(c: Context): Boolean = runCatching {
        val m = c.getSystemService(CameraManager::class.java)
        val id = m.cameraIdList.first { m.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        m.setTorchMode(id, !on.value); on.value = !on.value
    }.isSuccess
}

/** Neemt het scherm op zonder geluid, na de officiële toestemmingsdialoog van Android. */
class RecorderService : Service() {
    companion object { val running = MutableStateFlow(false); val last = MutableStateFlow<File?>(null); val error = MutableStateFlow<String?>(null) }
    private var proj: MediaProjection? = null
    private var disp: VirtualDisplay? = null
    private var rec: MediaRecorder? = null
    private var file: File? = null
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == "stop") { stopSelf(); return START_NOT_STICKY }
        val data: Intent? = @Suppress("DEPRECATION") i?.getParcelableExtra("data")
        if (data == null || rec != null) { if (rec == null) stopSelf(); return START_NOT_STICKY }
        val stop = android.app.PendingIntent.getService(this, 3, Intent(this, RecorderService::class.java).setAction("stop"), android.app.PendingIntent.FLAG_IMMUTABLE)
        ServiceCompat.startForeground(this, 2, NotificationCompat.Builder(this, Notify.SERVICE).setSmallIcon(com.ultimate.phonecontrol.core.R.drawable.ic_stat).setContentTitle("Schermopname loopt").setOngoing(true).setContentIntent(Notify.open(this, "quick")).addAction(0, "Stoppen", stop).build(),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)
        try {
            val m = resources.displayMetrics
            @Suppress("DEPRECATION") val b = if (Build.VERSION.SDK_INT >= 30) getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds.let { it.width() to it.height() } else android.graphics.Point().also { getSystemService(WindowManager::class.java).defaultDisplay.getRealSize(it) }.let { it.x to it.y }
            val k = minOf(1f, 1920f / maxOf(b.first, b.second))
            val w = (b.first * k).toInt() / 16 * 16; val h = (b.second * k).toInt() / 16 * 16
            val out = File(getExternalFilesDir(null), "opnames").apply { mkdirs() }.resolve("opname-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())}.mp4")
            @Suppress("DEPRECATION") val r = (if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()).apply {
                setVideoSource(MediaRecorder.VideoSource.SURFACE); setOutputFormat(MediaRecorder.OutputFormat.MPEG_4); setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                setVideoSize(w, h); setVideoFrameRate(60); setVideoEncodingBitRate(12_000_000); setOutputFile(out.path); prepare()
            }
            rec = r; file = out
            val p = getSystemService(MediaProjectionManager::class.java).getMediaProjection(Activity.RESULT_OK, data)!!
            p.registerCallback(object : MediaProjection.Callback() { override fun onStop() { stopSelf() } }, Handler(Looper.getMainLooper()))
            proj = p
            disp = p.createVirtualDisplay("opname", w, h, m.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null)
            r.start(); running.value = true; error.value = null
        } catch (e: Exception) { error.value = "Opnemen lukt niet op dit toestel: ${e.message}"; stopSelf() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        val was = running.value
        val ok = runCatching { rec?.stop() }.isSuccess
        rec?.release(); disp?.release(); proj?.stop()
        if (was && ok) last.value = file else file?.delete()
        running.value = false
        super.onDestroy()
    }
}

@Composable
fun QuickScreen() {
    val c = LocalContext.current
    val torch by Torch.on.collectAsStateWithLifecycle()
    val recording by RecorderService.running.collectAsStateWithLifecycle()
    val last by RecorderService.last.collectAsStateWithLifecycle()
    val err by RecorderService.error.collectAsStateWithLifecycle()
    val start = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK && r.data != null) ContextCompat.startForegroundService(c, Intent(c, RecorderService::class.java).putExtra("data", r.data))
    }
    Page("Snelle acties") {
        item { NeonCard { Toggle("Zaklamp", "", torch) { if (!Torch.toggle(c)) c.toast("Dit toestel heeft geen bruikbare zaklamp") } } }
        item {
            NeonCard(glow = recording) {
                Title("Schermopname")
                Body("Neemt het scherm op zonder geluid. Android vraagt elke keer toestemming.", Modifier.padding(vertical = 8.dp))
                err?.let { Body(it, color = Neon.bad) }
                NeonButton(if (recording) "Opname stoppen" else "Opname starten", Modifier.fillMaxWidth(), icon = if (recording) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord) {
                    if (recording) c.stopService(Intent(c, RecorderService::class.java)) else start.launch(c.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
                }
                last?.let { f -> RowItem("Laatste opname", f.length().asBytes(), Icons.Rounded.Movie) { c.view(f) }; GhostButton("Delen of bewaren", Modifier.fillMaxWidth()) { c.view(f, true) } }
            }
        }
        item { Head("Snelkoppelingen") }
        item {
            NeonCard {
                RowItem("Meldingsgeschiedenis", icon = Icons.Rounded.History) { c.openSettings("android.settings.NOTIFICATION_HISTORY", "android.settings.NOTIFICATION_SETTINGS") }
                RowItem("App vastzetten en vergrendelen", "Beveiligingsinstellingen", Icons.Rounded.Lock) { c.openSettings(Settings.ACTION_SECURITY_SETTINGS) }
                if (Build.VERSION.SDK_INT >= 29) RowItem("Volumepaneel", icon = Icons.Rounded.VolumeUp) { c.openFirst(Intent(Settings.Panel.ACTION_VOLUME)) }
                if (Build.VERSION.SDK_INT >= 29) RowItem("Internetpaneel", icon = Icons.Rounded.Wifi) { c.openFirst(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)) }
                RowItem("Camera", icon = Icons.Rounded.PhotoCamera) { c.openFirst(Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) }
            }
        }
        item { NeonCard { Body("In het bedieningspaneel van Android kun je tegels toevoegen voor Optimaliseren, Gaming en Zaklamp. De widget staat bij Widgets op je startscherm.") } }
    }
}
