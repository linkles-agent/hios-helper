package dev.linkle.hioshelper

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.PowerManager
import android.provider.Settings
import org.json.JSONObject

enum class Rating(val label: String) {
    Recommended("Safe"),
    Advanced("Advanced"),
    Expert("Expert"),
    Unsafe("Unsafe"),
    Unlisted("Unknown")
}

enum class AppState { Enabled, Disabled, Removed }

data class UadEntry(
    val list: String,
    val rating: Rating,
    val description: String,
    val neededBy: List<String> = emptyList(),
    val dependencies: List<String> = emptyList(),
)

data class Pkg(
    val id: String,
    val label: String,
    val system: Boolean,
    val state: AppState,
    val uad: UadEntry?,
    val hios: Boolean,
    /** Non-null when HiOS Helper refuses to disable/uninstall this app. */
    val protectedReason: String?,
    /** Size of the APK files (base + splits); always available. */
    val apkBytes: Long = 0L,
    /** Last install/update time. */
    val updated: Long = 0L,
) {
    val rating: Rating get() = uad?.rating ?: Rating.Unlisted
}

/** Package descriptions/ratings bundled from Universal Android Debloater (GPL-3.0). */
object BloatDb {
    @Volatile private var cache: Map<String, UadEntry>? = null

    fun get(ctx: Context): Map<String, UadEntry> = cache ?: synchronized(this) {
        cache ?: parse(ctx.assets.open("uad.json").bufferedReader().use { it.readText() }).also { cache = it }
    }

    fun parse(text: String): Map<String, UadEntry> {
        val root = JSONObject(text)
        val out = HashMap<String, UadEntry>(root.length() * 2)
        val keys = root.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val o = root.getJSONObject(id)
            val rating = runCatching { Rating.valueOf(o.optString("r")) }.getOrNull() ?: Rating.Unlisted
            fun arr(k: String): List<String> {
                val a = o.optJSONArray(k) ?: return emptyList()
                return (0 until a.length()).map { a.getString(it) }
            }
            out[id] = UadEntry(o.optString("l"), rating, o.optString("d"), arr("n"), arr("p"))
        }
        return out
    }
}

object Packages {
    private val HIOS_PREFIXES = listOf(
        "com.transsion", "com.trassion", "com.talpa", "com.transsnet", "net.bat.", "tech.palm.",
        "com.sh.smart", "com.zaz.", "com.afmobi", "com.gallery20", "com.hoffnung", "com.infinix",
        "com.itel", "com.facemoji", "android.autoinstalls.config.transsion", "cn.wps.moffice.lite.abroad.transsion",
    )

    fun isHios(id: String): Boolean = HIOS_PREFIXES.any { id.startsWith(it) } || id.contains("transsion")

    /** Android user id of this app (0 for the main user). */
    fun userId(): Int = android.os.Process.myUid() / 100000

    private const val SCAN_FLAGS = PackageManager.MATCH_UNINSTALLED_PACKAGES or PackageManager.MATCH_DISABLED_COMPONENTS

    @SuppressLint("QueryPermissionsNeeded")
    @Suppress("DEPRECATION")
    fun scan(ctx: Context): List<Pkg> {
        val pm = ctx.packageManager
        val db = BloatDb.get(ctx)
        val prot = protectedReasons(ctx)
        return pm.getInstalledPackages(SCAN_FLAGS)
            .mapNotNull { pi -> pi.applicationInfo?.let { build(ctx, it, db, prot, pi.lastUpdateTime) } }
            .sortedWith(compareBy<Pkg>({ it.rating.ordinal }, { it.label.lowercase() }))
    }

    @Suppress("DEPRECATION")
    fun one(ctx: Context, id: String): Pkg? {
        val pi = runCatching { ctx.packageManager.getPackageInfo(id, SCAN_FLAGS) }.getOrNull() ?: return null
        val ai = pi.applicationInfo ?: return null
        return build(ctx, ai, BloatDb.get(ctx), protectedReasons(ctx), pi.lastUpdateTime)
    }

    private fun apkSize(ai: ApplicationInfo): Long {
        val paths = listOfNotNull(ai.sourceDir) + ai.splitSourceDirs.orEmpty()
        return paths.sumOf { runCatching { java.io.File(it).length() }.getOrDefault(0L) }
    }

    @Suppress("DEPRECATION")
    fun stateOf(ctx: Context, id: String): AppState? {
        val ai = runCatching { ctx.packageManager.getApplicationInfo(id, SCAN_FLAGS) }.getOrNull() ?: return null
        return stateOf(ctx.packageManager, ai)
    }

    private fun stateOf(pm: PackageManager, ai: ApplicationInfo): AppState {
        if (ai.flags and ApplicationInfo.FLAG_INSTALLED == 0) return AppState.Removed
        val setting = runCatching { pm.getApplicationEnabledSetting(ai.packageName) }.getOrNull()
        val disabled = setting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
            setting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER ||
            setting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED ||
            !ai.enabled
        return if (disabled) AppState.Disabled else AppState.Enabled
    }

    private fun build(
        ctx: Context, ai: ApplicationInfo, db: Map<String, UadEntry>, prot: Map<String, String>, updated: Long,
    ): Pkg {
        val pm = ctx.packageManager
        val label = runCatching { ai.loadLabel(pm).toString() }.getOrNull()?.takeIf { it.isNotBlank() } ?: ai.packageName
        return Pkg(
            id = ai.packageName,
            label = label,
            system = ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
            state = stateOf(pm, ai),
            uad = db[ai.packageName],
            hios = isHios(ai.packageName),
            protectedReason = prot[ai.packageName],
            apkBytes = apkSize(ai),
            updated = updated,
        )
    }

    /** Apps we never disable: ourselves, Shizuku, the core UI, the current launcher and keyboard. */
    fun protectedReasons(ctx: Context): Map<String, String> {
        val m = linkedMapOf(
            ctx.packageName to "This is HiOS Helper itself.",
            Shell.SHIZUKU_PKG to "HiOS Helper needs Shizuku to work.",
            "android" to "Core Android system.",
            "com.android.systemui" to "System UI (status bar, navigation). Disabling it breaks the phone.",
            "com.android.settings" to "The Settings app.",
            "com.android.phone" to "Phone/SIM service.",
            "com.android.providers.settings" to "Stores system settings.",
            "com.android.packageinstaller" to "Needed to install APKs (like HiOS Helper updates).",
            "com.google.android.packageinstaller" to "Needed to install APKs (like HiOS Helper updates).",
            "com.android.permissioncontroller" to "Handles app permissions.",
            "com.google.android.permissioncontroller" to "Handles app permissions.",
        )
        val home = runCatching {
            ctx.packageManager.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY
            )?.activityInfo?.packageName
        }.getOrNull()
        if (home != null && home != "android") m[home] = "Your current home screen (launcher)."
        val ime = runCatching {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')
        }.getOrNull()
        if (!ime.isNullOrBlank()) m[ime] = "Your current keyboard."
        return m
    }

    data class LaunchApp(val id: String, val label: String, val system: Boolean, val exempt: Boolean)

    /** Apps that have a launcher icon (candidates for keep-alive). */
    @SuppressLint("QueryPermissionsNeeded")
    fun launchable(ctx: Context): List<LaunchApp> {
        val pm = ctx.packageManager
        val power = ctx.getSystemService(PowerManager::class.java)
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .map {
                LaunchApp(
                    id = it.packageName,
                    label = runCatching { it.loadLabel(pm).toString() }.getOrDefault(it.packageName),
                    system = it.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                    exempt = runCatching { power.isIgnoringBatteryOptimizations(it.packageName) }.getOrDefault(false),
                )
            }
            .sortedBy { it.label.lowercase() }
    }
}
