package dev.linkle.hioshelper

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Connection to Shizuku. Commands run through the shell-privileged [ShellService] (a Shizuku
 * user service). If that service won't start, falls back to Shizuku's remote process API.
 */
object Shell {
    enum class State { NotRunning, Outdated, NeedsPermission, Denied, Connecting, Ready }

    const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
    private const val REQ = 4242
    private const val BIND_TIMEOUT_MS = 8_000L

    private val _state = MutableStateFlow(State.NotRunning)
    val state: StateFlow<State> = _state

    @Volatile private var service: IShellService? = null
    @Volatile private var waiter = CompletableDeferred<IShellService>()
    @Volatile private var binding = false
    @Volatile private var bindStartedAt = 0L
    /** User service didn't come up; use the remote-process fallback instead. */
    @Volatile private var useFallback = false
    @Volatile var lastError: String? = null
        private set
    @Volatile private var binderReceived = false
    private lateinit var pkg: String

    private val events = ArrayDeque<String>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private fun log(msg: String) {
        synchronized(events) {
            events.addLast("${timeFmt.format(Date())} $msg")
            while (events.size > 30) events.removeFirst()
        }
    }

    val isReady: Boolean get() = service != null || (useFallback && hasPermission())

    private fun hasPermission(): Boolean = runCatching {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            binding = false
            if (binder != null && binder.pingBinder()) {
                log("user service connected")
                val s = IShellService.Stub.asInterface(binder)
                service = s
                useFallback = false
                waiter.complete(s)
                _state.value = State.Ready
            } else {
                log("user service connected with a dead binder")
                lastError = "Shell service connected but its binder is dead"
                refresh()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            log("user service disconnected")
            dropService()
            refresh()
        }
    }

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(pkg, ShellService::class.java.name))
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    fun init(ctx: Context) {
        pkg = ctx.packageName
        Shizuku.addBinderReceivedListenerSticky {
            binderReceived = true
            log("binder received")
            refresh()
        }
        Shizuku.addBinderDeadListener {
            log("binder died (Shizuku stopped)")
            dropService()
            _state.value = State.NotRunning
        }
        Shizuku.addRequestPermissionResultListener { _, result ->
            log("permission result: ${if (result == PackageManager.PERMISSION_GRANTED) "granted" else "denied"}")
            if (result == PackageManager.PERMISSION_GRANTED) refresh() else _state.value = State.Denied
        }
    }

    private fun dropService() {
        service = null
        binding = false
        if (waiter.isCompleted) waiter = CompletableDeferred()
    }

    /** Re-check Shizuku and connect the shell service if possible. Safe to call often (main thread). */
    fun refresh() {
        try {
            if (!Shizuku.pingBinder()) {
                dropService(); _state.value = State.NotRunning; return
            }
            if (Shizuku.isPreV11() || Shizuku.getVersion() < 10) {
                _state.value = State.Outdated; return
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                _state.value = if (Shizuku.shouldShowRequestPermissionRationale()) State.Denied else State.NeedsPermission
                return
            }
            if (service != null || useFallback) {
                _state.value = State.Ready; return
            }
            if (binding) {
                if (SystemClock.elapsedRealtime() - bindStartedAt > BIND_TIMEOUT_MS) {
                    log("user service timed out; trying fallback")
                    lastError = "Shell service didn't start in ${BIND_TIMEOUT_MS / 1000}s"
                    runCatching { Shizuku.unbindUserService(args, conn, true) }
                    binding = false
                    enableFallback()
                }
                return
            }
            binding = true
            bindStartedAt = SystemClock.elapsedRealtime()
            _state.value = State.Connecting
            log("binding user service")
            Shizuku.bindUserService(args, conn)
        } catch (t: Throwable) {
            binding = false
            lastError = "refresh: $t"
            log("error: $t")
            // Don't claim Shizuku is off when it's on but something else failed.
            if (hasPermission()) enableFallback() else _state.value = State.NotRunning
        }
    }

    private fun enableFallback() {
        val probe = runCatching { fallbackRun("id") }.getOrElse { ShellResult(-1, it.toString()) }
        if (probe.ok) {
            log("fallback works: ${probe.out.take(60)}")
            useFallback = true
            _state.value = State.Ready
        } else {
            log("fallback failed: ${probe.out.take(200)}")
            lastError = (lastError?.let { "$it\n" } ?: "") + "Fallback failed: ${probe.out.take(300)}"
            _state.value = State.Connecting
        }
    }

    /** Shizuku.newProcess is private in API 13 but still present; used only when the user service fails. */
    private fun fallbackRun(cmd: String): ShellResult {
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
        )
        m.isAccessible = true
        val p = m.invoke(null, arrayOf("sh", "-c", "$cmd 2>&1"), null, null) as Process
        val out = p.inputStream.bufferedReader().use { it.readText() }
        val code = p.waitFor()
        return ShellResult(code, out.trimEnd())
    }

    fun requestPermission() {
        try {
            if (Shizuku.pingBinder()) {
                log("requesting permission")
                Shizuku.requestPermission(REQ)
            }
        } catch (t: Throwable) {
            lastError = "requestPermission: $t"
            log("error: $t")
        }
    }

    /** Run a command as the shell user. Never throws. */
    suspend fun run(cmd: String): ShellResult = withContext(Dispatchers.IO) {
        if (useFallback && service == null) {
            return@withContext runCatching { fallbackRun(cmd) }.getOrElse { ShellResult(-1, it.toString()) }
        }
        var s = service
        if (s == null) {
            withContext(Dispatchers.Main) { refresh() }
            s = withTimeoutOrNull(BIND_TIMEOUT_MS + 2_000) { waiter.await() }
        }
        if (s == null) {
            if (useFallback) return@withContext runCatching { fallbackRun(cmd) }.getOrElse { ShellResult(-1, it.toString()) }
            return@withContext ShellResult(-1, "Shizuku is not connected")
        }
        try {
            Parsers.decodeShell(s.run(cmd))
        } catch (t: Throwable) {
            ShellResult(-1, t.toString())
        }
    }

    /** Plain-text status for the "Details" panel, so problems can be reported. */
    fun diagnostics(ctx: Context): String = buildString {
        appendLine("HiOS Helper ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("Build: ${Build.DISPLAY}")
        val mgr = runCatching { ctx.packageManager.getPackageInfo(SHIZUKU_PKG, 0).versionName }.getOrNull()
        appendLine("Shizuku app: ${mgr ?: "not installed"}")
        val ping = runCatching { Shizuku.pingBinder() }.getOrElse { false }
        appendLine("Binder received: $binderReceived, alive: $ping")
        if (ping) {
            runCatching {
                val uid = Shizuku.getUid()
                appendLine("Server: v${Shizuku.getVersion()}, uid $uid (${if (uid == 0) "root" else "adb"})")
                val granted = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                appendLine("Permission: ${if (granted) "granted" else "not granted"}, rationale=${Shizuku.shouldShowRequestPermissionRationale()}")
            }.onFailure { appendLine("Server query failed: $it") }
        }
        appendLine("State: ${_state.value}, service=${service != null}, binding=$binding, fallback=$useFallback")
        lastError?.let { appendLine("Last error: $it") }
        appendLine("Events:")
        synchronized(events) { events.forEach { appendLine("  $it") } }
    }
}
