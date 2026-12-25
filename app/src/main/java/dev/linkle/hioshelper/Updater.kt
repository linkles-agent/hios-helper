package dev.linkle.hioshelper

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Self-update from GitHub Releases. Each release carries `update.json` (see release.sh):
 * the app reads releases/latest/download/update.json, downloads the APK, checks size, SHA-256,
 * package name, version and signing certificate, then installs it — silently through Shizuku
 * when it's connected, otherwise through Android's package installer.
 */
object Updater {
    const val REPO = "linkles-agent/hios-helper"
    const val REPO_URL = "https://github.com/$REPO"
    private const val MANIFEST_URL = "$REPO_URL/releases/latest/download/update.json"
    private const val CHECK_EVERY_MS = 3 * 60 * 60 * 1000L
    private const val WORK = "update-check"

    enum class Phase { Idle, Checking, UpToDate, Available, Downloading, Installing, Error }

    data class UiState(
        val phase: Phase = Phase.Idle,
        val release: UpdateInfo? = null,
        val progress: Float = 0f,
        val message: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)
    fun autoCheck(ctx: Context) = prefs(ctx).getBoolean("auto_check", true)
    fun autoInstall(ctx: Context) = prefs(ctx).getBoolean("auto_install", true)
    fun lastCheck(ctx: Context) = prefs(ctx).getLong("last_check", 0L)

    fun setAutoCheck(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("auto_check", on).apply()
        schedule(ctx)
    }

    fun setAutoInstall(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("auto_install", on).apply()

    /** Periodic background check (WorkManager), every 12 hours on any network. */
    fun schedule(ctx: Context) {
        val wm = WorkManager.getInstance(ctx)
        if (!autoCheck(ctx)) {
            wm.cancelUniqueWork(WORK); return
        }
        val req = PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(1, TimeUnit.HOURS)
            .build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    /** Called when the app opens: quiet check if the last one is old. */
    fun checkIfDue(ctx: Context) {
        if (!autoCheck(ctx)) return
        if (System.currentTimeMillis() - lastCheck(ctx) < CHECK_EVERY_MS) return
        val p = _state.value.phase
        if (p == Phase.Checking || p == Phase.Downloading || p == Phase.Installing) return
        scope.launch { check(ctx, quiet = true) }
    }

    fun checkNow(ctx: Context) {
        scope.launch { check(ctx, quiet = false) }
    }

    /** Returns the newer release, or null. */
    suspend fun check(ctx: Context, quiet: Boolean): UpdateInfo? {
        if (!quiet) _state.value = UiState(Phase.Checking)
        return try {
            val text = withContext(Dispatchers.IO) { httpText(MANIFEST_URL) }
            val info = Parsers.parseUpdateManifest(text)
            prefs(ctx).edit().putLong("last_check", System.currentTimeMillis()).apply()
            if (info.versionCode > BuildConfig.VERSION_CODE) {
                _state.value = UiState(Phase.Available, info)
                info
            } else {
                _state.value = UiState(Phase.UpToDate, info, message = "You're on the latest version")
                null
            }
        } catch (t: Throwable) {
            if (!quiet) _state.value = UiState(Phase.Error, message = "Couldn't check for updates: ${describe(t)}")
            null
        }
    }

    /** Download + verify + install. [relaunch] reopens the app after a Shizuku install. */
    fun startUpdate(ctx: Context, relaunch: Boolean) {
        val p = _state.value.phase
        if (p == Phase.Downloading || p == Phase.Installing) return
        scope.launch { update(ctx.applicationContext, relaunch) }
    }

    suspend fun update(ctx: Context, relaunch: Boolean): Boolean {
        val info = _state.value.release?.takeIf { it.versionCode > BuildConfig.VERSION_CODE }
            ?: check(ctx, quiet = false) ?: return false
        return try {
            _state.value = UiState(Phase.Downloading, info, 0f)
            val file = download(ctx, info) { prog -> _state.value = UiState(Phase.Downloading, info, prog) }
            withContext(Dispatchers.IO) { verify(ctx, file, info) }
            _state.value = UiState(Phase.Installing, info, message = "Installing ${info.versionName}…")
            install(ctx, file, relaunch)
            true
        } catch (t: Throwable) {
            fail("Update failed: ${describe(t)}", info)
            false
        }
    }

    fun fail(msg: String, info: UpdateInfo? = _state.value.release) {
        _state.value = UiState(Phase.Error, info, message = msg)
    }

    private fun describe(t: Throwable): String = when (t) {
        is java.net.UnknownHostException -> "no internet connection"
        is java.net.SocketTimeoutException -> "connection timed out"
        is java.io.FileNotFoundException -> "no release published yet"
        else -> t.message ?: t.javaClass.simpleName
    }

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "HiOSHelper/${BuildConfig.VERSION_NAME}")
        c.setRequestProperty("Cache-Control", "no-cache")
        if (c.responseCode == 404) throw java.io.FileNotFoundException(url)
        if (c.responseCode !in 200..299) throw IllegalStateException("HTTP ${c.responseCode}")
        return c
    }

    private fun httpText(url: String): String {
        val c = open(url)
        try {
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** Download into app-specific external storage (readable by Shizuku's shell) or cache. */
    private suspend fun download(ctx: Context, info: UpdateInfo, progress: (Float) -> Unit): File =
        withContext(Dispatchers.IO) {
            val dir = (ctx.getExternalFilesDir("updates") ?: File(ctx.cacheDir, "updates")).apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val out = File(dir, "update-${info.versionCode}.apk")
            val c = open(info.apkUrl)
            try {
                val total = if (info.size > 0) info.size else c.contentLengthLong
                val md = MessageDigest.getInstance("SHA-256")
                c.inputStream.use { input ->
                    out.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var lastTick = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            o.write(buf, 0, n)
                            md.update(buf, 0, n)
                            done += n
                            val now = System.currentTimeMillis()
                            if (total > 0 && now - lastTick > 150) {
                                lastTick = now
                                withContext(Dispatchers.Main) { progress(done.toFloat() / total) }
                            }
                        }
                    }
                }
                val sha = md.digest().joinToString("") { "%02x".format(it) }
                if (info.size > 0 && out.length() != info.size) throw IllegalStateException("download incomplete")
                if (!sha.equals(info.sha256, ignoreCase = true)) throw IllegalStateException("checksum mismatch")
            } catch (t: Throwable) {
                out.delete(); throw t
            } finally {
                c.disconnect()
            }
            out
        }

    @Suppress("DEPRECATION")
    private fun certs(pi: PackageInfo?): Set<String> {
        if (pi == null) return emptySet()
        val sigs = if (Build.VERSION.SDK_INT >= 28) pi.signingInfo?.apkContentsSigners else pi.signatures
        val md = MessageDigest.getInstance("SHA-256")
        return sigs.orEmpty().map { s -> md.digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    }

    @Suppress("DEPRECATION")
    private fun verify(ctx: Context, file: File, info: UpdateInfo) {
        val pm = ctx.packageManager
        val flag = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.path, flag) ?: throw IllegalStateException("downloaded file isn't a valid APK")
        if (archive.packageName != ctx.packageName) throw IllegalStateException("APK is for another app (${archive.packageName})")
        val code = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
        if (code <= BuildConfig.VERSION_CODE) throw IllegalStateException("APK isn't newer than this version")
        if (code != info.versionCode.toLong()) throw IllegalStateException("APK version doesn't match the release")
        val mine = certs(pm.getPackageInfo(ctx.packageName, flag))
        val theirs = certs(archive)
        if (mine.isNotEmpty() && theirs.isNotEmpty() && mine != theirs) throw IllegalStateException("APK is signed with a different key")
    }

    private val SAFE_PATH = Regex("^[A-Za-z0-9/._-]+$")

    private suspend fun install(ctx: Context, file: File, relaunch: Boolean) {
        val path = file.absolutePath
        // Silent path: Shizuku's shell can read app-specific external storage.
        if (Shell.isReady && path.startsWith("/storage/") && SAFE_PATH.matches(path)) {
            val pkg = ctx.packageName
            val restart = if (relaunch) " && am start -n $pkg/.MainActivity" else ""
            val r = Shell.run("cat '$path' | pm install -r -i $pkg -S ${file.length()}$restart")
            // On success Android kills this process, so we usually never get here.
            if (r.out.contains("Success")) return
            // Otherwise fall through to the system installer.
        }
        withContext(Dispatchers.IO) { sessionInstall(ctx, file) }
    }

    private fun sessionInstall(ctx: Context, file: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            s.openWrite("base.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                s.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallReceiver::class.java).setPackage(ctx.packageName), flags)
            s.commit(pi.intentSender)
        }
    }
}

class UpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (!Updater.autoCheck(ctx)) return Result.success()
        val info = Updater.check(ctx, quiet = true) ?: return Result.success()
        if (!Updater.autoInstall(ctx)) {
            Notifier.updateAvailable(ctx, info); return Result.success()
        }
        // Give Shizuku a moment to hand over its binder so the install can be silent.
        withContext(Dispatchers.Main) { Shell.refresh() }
        repeat(10) { if (!Shell.isReady) delay(500) }
        val ok = Updater.update(ctx, relaunch = false)
        if (!ok) Notifier.updateAvailable(ctx, info)
        return Result.success()
    }
}
