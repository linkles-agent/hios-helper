package dev.linkle.hioshelper

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

/** Connection to Shizuku and the shell-privileged [ShellService]. */
object Shell {
    enum class State { NotRunning, Outdated, NeedsPermission, Denied, Connecting, Ready }

    const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
    private const val REQ = 4242

    private val _state = MutableStateFlow(State.NotRunning)
    val state: StateFlow<State> = _state

    @Volatile private var service: IShellService? = null
    @Volatile private var waiter = CompletableDeferred<IShellService>()
    @Volatile private var binding = false
    private lateinit var pkg: String

    val isReady: Boolean get() = service != null

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            binding = false
            if (binder != null && binder.pingBinder()) {
                val s = IShellService.Stub.asInterface(binder)
                service = s
                waiter.complete(s)
                _state.value = State.Ready
            } else {
                refresh()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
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
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener {
            dropService()
            _state.value = State.NotRunning
        }
        Shizuku.addRequestPermissionResultListener { _, result ->
            if (result == PackageManager.PERMISSION_GRANTED) refresh() else _state.value = State.Denied
        }
    }

    private fun dropService() {
        service = null
        binding = false
        if (waiter.isCompleted) waiter = CompletableDeferred()
    }

    /** Re-check Shizuku and connect the shell service if possible. Safe to call often. */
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
            if (service != null) {
                _state.value = State.Ready; return
            }
            if (!binding) {
                binding = true
                _state.value = State.Connecting
                Shizuku.bindUserService(args, conn)
            }
        } catch (t: Throwable) {
            binding = false
            _state.value = State.NotRunning
        }
    }

    fun requestPermission() {
        try {
            if (Shizuku.pingBinder()) Shizuku.requestPermission(REQ)
        } catch (_: Throwable) {
        }
    }

    /** Run a command as the shell user. Never throws. */
    suspend fun run(cmd: String): ShellResult = withContext(Dispatchers.IO) {
        var s = service
        if (s == null) {
            withContext(Dispatchers.Main) { refresh() }
            s = withTimeoutOrNull(10_000) { waiter.await() }
        }
        if (s == null) return@withContext ShellResult(-1, "Shizuku is not connected")
        try {
            Parsers.decodeShell(s.run(cmd))
        } catch (t: Throwable) {
            ShellResult(-1, t.toString())
        }
    }
}
