package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.File
import java.util.concurrent.TimeUnit

data class ShellResult(val code: Int, val out: String) { val ok get() = code == 0 }

data class ShellState(
    val shizukuInstalled: Boolean = false,
    val shizukuRunning: Boolean = false,
    val shizukuGranted: Boolean = false,
    val suFound: Boolean = false,
    val rootGranted: Boolean = false,
) {
    val label get() = when {
        rootGranted -> tr(S.root_mode)
        shizukuGranted -> tr(S.shizuku_mode)
        else -> tr(S.standard_mode_no_root)
    }
}

/** Runs fixed system commands through Shizuku or root. Without either, this does nothing. */
object Shell {
    const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
    private const val REQ = 7001
    private val _state = MutableStateFlow(ShellState())
    val state: StateFlow<ShellState> = _state.asStateFlow()
    val ready get() = _state.value.run { rootGranted || shizukuGranted }

    @Volatile private var service: IShellService? = null

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(Core.app.packageName, ShellService::class.java.name))
            .daemon(false).processNameSuffix("shell").version(1)
    }
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = IShellService.Stub.asInterface(binder)
        }
        override fun onServiceDisconnected(name: ComponentName) { service = null }
    }

    internal fun init() {
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener { service = null; refresh() }
        Shizuku.addRequestPermissionResultListener { _, _ -> refresh() }
        refresh()
        // Only use root if the user explicitly enabled it before.
        Core.scope.launch { if (Core.prefs.get(Prefs.USE_ROOT)) requestRoot() }
    }

    fun refresh() {
        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = running && runCatching {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        val installed = runCatching { Core.app.packageManager.getPackageInfo(SHIZUKU_PKG, 0) }.isSuccess
        val su = (System.getenv("PATH").orEmpty().split(':') + listOf("/sbin", "/system/xbin", "/su/bin"))
            .any { it.isNotEmpty() && File(it, "su").exists() }
        _state.value = _state.value.copy(shizukuInstalled = installed, shizukuRunning = running, shizukuGranted = granted, suFound = su)
        if (granted && service == null) runCatching { Shizuku.bindUserService(args, connection) }
    }

    /** False when Shizuku is not running. */
    fun requestShizuku(): Boolean {
        refresh()
        if (!_state.value.shizukuRunning) return false
        if (!_state.value.shizukuGranted) runCatching { Shizuku.requestPermission(REQ) }
        return true
    }

    suspend fun requestRoot(): Boolean = withContext(Dispatchers.IO) {
        val ok = run(listOf("su", "-c", "id"), 30).let { it.ok && "uid=0" in it.out }
        Core.prefs.set(Prefs.USE_ROOT, ok)
        _state.value = _state.value.copy(rootGranted = ok)
        ok
    }

    suspend fun dropRoot() {
        Core.prefs.set(Prefs.USE_ROOT, false)
        _state.value = _state.value.copy(rootGranted = false)
    }

    suspend fun exec(vararg cmd: String): ShellResult = withContext(Dispatchers.IO) {
        val s = _state.value
        when {
            s.rootGranted -> run(listOf("su", "-c", cmd.joinToString(" ") { quote(it) }))
            s.shizukuGranted -> {
                if (service == null) {
                    refresh()
                    withTimeoutOrNull(8000) { while (service == null) delay(50) }
                }
                val raw = runCatching { service?.exec(arrayOf(*cmd)) }.getOrNull()
                    ?: return@withContext ShellResult(-1, tr(S.shizuku_service_not_reachable))
                ShellResult(raw.substringBefore('\n').toIntOrNull() ?: -1, raw.substringAfter('\n', ""))
            }
            else -> ShellResult(-1, tr(S.no_shizuku_or_root_active))
        }
    }

    internal fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    internal fun run(cmd: List<String>, timeoutSec: Long = 90): ShellResult = try {
        val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
        p.outputStream.close()
        val sb = StringBuilder()
        val reader = Thread {
            runCatching {
                p.inputStream.bufferedReader().forEachLine { if (sb.length < 400_000) sb.append(it).append('\n') }
            }
        }.apply { start() }
        if (p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
            reader.join(2000)
            ShellResult(p.exitValue(), sb.toString().trim())
        } else {
            p.destroyForcibly()
            ShellResult(-1, "Timed out")
        }
    } catch (e: Exception) {
        ShellResult(-1, e.message ?: "Execution failed")
    }
}

/** Runs in the Shizuku process with shell privileges. */
class ShellService : IShellService.Stub() {
    override fun destroy() { System.exit(0) }
    override fun exec(cmd: Array<String>): String = Shell.run(cmd.toList()).let { "${it.code}\n${it.out}" }
}
