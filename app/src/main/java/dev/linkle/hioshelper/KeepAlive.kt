package dev.linkle.hioshelper

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.PowerManager

/** Background-killing fixes: Android-level ones via Shizuku, HiOS-level ones via shortcuts. */
object KeepAlive {
    const val PHONE_MASTER = "com.transsion.phonemaster"

    data class Status(
        val exempt: Boolean,
        val exemptKinds: Set<String>,
        val runAnyBg: String?,
        val runBg: String?,
        val bucket: Int?,
        val viaShizuku: Boolean,
    ) {
        val backgroundAllowed: Boolean get() = !Parsers.isRestrictiveMode(runAnyBg) && !Parsers.isRestrictiveMode(runBg)
        val allGood: Boolean get() = exempt && (!viaShizuku || backgroundAllowed)
    }

    suspend fun status(ctx: Context, pkg: String): Status {
        val power = ctx.getSystemService(PowerManager::class.java)
        val exemptLocal = runCatching { power.isIgnoringBatteryOptimizations(pkg) }.getOrDefault(false)
        if (!Shell.isReady || !Parsers.isValidPackage(pkg)) {
            return Status(exemptLocal, emptySet(), null, null, null, false)
        }
        val wl = Parsers.parseDeviceIdleWhitelist(Shell.run("cmd deviceidle whitelist").out)
        val kinds = wl[pkg].orEmpty()
        val a = Parsers.parseAppOpMode(Shell.run("cmd appops get $pkg RUN_ANY_IN_BACKGROUND").out, "RUN_ANY_IN_BACKGROUND")
        val b = Parsers.parseAppOpMode(Shell.run("cmd appops get $pkg RUN_IN_BACKGROUND").out, "RUN_IN_BACKGROUND")
        val bucket = Parsers.parseBucket(Shell.run("am get-standby-bucket $pkg").out)
        return Status(exemptLocal || kinds.isNotEmpty(), kinds, a, b, bucket, true)
    }

    /** Battery-optimization exemption (also exempts from app standby) + allow background running. */
    suspend fun apply(pkg: String): ShellResult = runAll(
        listOf(
            "cmd deviceidle whitelist +$pkg",
            "cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow",
            "cmd appops set $pkg RUN_IN_BACKGROUND allow",
        )
    )

    suspend fun revert(pkg: String): ShellResult = runAll(
        listOf(
            "cmd deviceidle whitelist -$pkg",
            "cmd appops set $pkg RUN_ANY_IN_BACKGROUND default",
            "cmd appops set $pkg RUN_IN_BACKGROUND default",
        )
    )

    private suspend fun runAll(cmds: List<String>): ShellResult {
        var code = 0
        val sb = StringBuilder()
        for (c in cmds) {
            val r = Shell.run(c)
            if (!r.ok) code = r.code
            sb.append("$ ").append(c).append('\n')
            if (r.out.isNotBlank()) sb.append(r.out).append('\n')
        }
        return ShellResult(code, sb.toString().trimEnd())
    }

    data class Shortcut(val pkg: String, val cls: String, val appLabel: String, val title: String)

    private val INTERESTING = Regex(
        "(?i)(auto.?start|autoboot|auto.?launch|self.?start|startup|boot|launch.?(manag|control)|" +
            "background|backrun|bg.?run|protect|white.?list|keep.?alive|power|battery|sleep|freez|" +
            "app.?manag|high.?power|optimi[sz]|smart.?scene|clean|accelerat|boost|permission)"
    )

    /**
     * Battery/auto-start screens that HiOS ships on this phone. Menu layouts change between
     * HiOS versions, so we look at what is actually installed instead of hard-coding paths.
     */
    @Suppress("DEPRECATION")
    fun shortcuts(ctx: Context): List<Shortcut> {
        val pm = ctx.packageManager
        val pkgs = pm.getInstalledPackages(0).map { it.packageName }
            .filter { it.startsWith("com.transsion") || it.startsWith("com.talpa") || it == "com.android.settings" }
            .sortedBy { if (it == PHONE_MASTER) 0 else if (it == "com.android.settings") 2 else 1 }
        val out = ArrayList<Shortcut>()
        for (p in pkgs) {
            val info = runCatching { pm.getPackageInfo(p, PackageManager.GET_ACTIVITIES) }.getOrNull() ?: continue
            val appLabel = runCatching { info.applicationInfo?.loadLabel(pm)?.toString() }.getOrNull() ?: p
            val acts = info.activities ?: continue
            for (a in acts) {
                if (!a.exported || !a.enabled) continue
                val simple = a.name.substringAfterLast('.')
                if (!INTERESTING.containsMatchIn(simple)) continue
                // Settings has hundreds of screens; keep only clearly battery/background related ones.
                if (p == "com.android.settings" &&
                    !Regex("(?i)(battery|power|background|auto.?start|startup|optimi)").containsMatchIn(simple)
                ) continue
                out += Shortcut(p, a.name, appLabel, Parsers.prettyClass(a.name))
            }
        }
        return out.distinctBy { it.pkg + "/" + it.cls }
    }

    /** The Phone Master screen most likely to be auto-start management, if any. */
    fun autoStartShortcut(list: List<Shortcut>): Shortcut? =
        list.firstOrNull { it.pkg == PHONE_MASTER && Regex("(?i)(auto.?start|autoboot|self.?start|startup)").containsMatchIn(it.cls) }
            ?: list.firstOrNull { Regex("(?i)(auto.?start|autoboot|self.?start)").containsMatchIn(it.cls) }

    fun batteryShortcut(list: List<Shortcut>): Shortcut? =
        list.firstOrNull { it.pkg.contains("battery") || it.pkg.contains("powercenter") }

    fun phoneMasterIntent(ctx: Context): Intent? =
        ctx.packageManager.getLaunchIntentForPackage(PHONE_MASTER)
}
