package dev.linkle.hioshelper

import org.json.JSONObject

/** Result of a shell command run through Shizuku. */
data class ShellResult(val code: Int, val out: String) {
    val ok: Boolean get() = code == 0
}

/** Contents of update.json attached to each GitHub release. */
data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val size: Long,
    val notes: String,
)

/** Pure parsing helpers (no Android dependencies, unit-tested). */
object Parsers {
    private val PKG = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    private val CLS = Regex("^[A-Za-z0-9_.$]+$")

    /** Package names go into shell commands, so only allow real package-name characters. */
    fun isValidPackage(p: String): Boolean = PKG.matches(p)
    fun isValidClass(c: String): Boolean = CLS.matches(c)

    /** ShellService returns "<code>\n<output>". */
    fun decodeShell(raw: String?): ShellResult {
        if (raw == null) return ShellResult(-1, "no response")
        val nl = raw.indexOf('\n')
        val head = if (nl < 0) raw else raw.substring(0, nl)
        val code = head.trim().toIntOrNull() ?: -1
        val out = if (nl < 0) "" else raw.substring(nl + 1)
        return ShellResult(code, out.trimEnd())
    }

    /**
     * `cmd deviceidle whitelist` prints lines like "user,com.foo,10123",
     * "system,com.bar,1000" or "system-excidle,com.baz,10050".
     * Returns package -> set of list kinds.
     */
    fun parseDeviceIdleWhitelist(out: String): Map<String, Set<String>> {
        val map = HashMap<String, MutableSet<String>>()
        for (line in out.lineSequence()) {
            val parts = line.trim().split(',')
            if (parts.size < 2) continue
            val kind = parts[0].trim()
            val pkg = parts[1].trim()
            if (kind.isEmpty() || !isValidPackage(pkg)) continue
            map.getOrPut(pkg) { linkedSetOf() }.add(kind)
        }
        return map
    }

    /**
     * `cmd appops get <pkg> <OP>` prints "OP: ignore; time=..." (or "Uid mode: OP: ignore"),
     * or "No operations." when the op was never changed. Returns the mode, or null for default.
     */
    fun parseAppOpMode(out: String, op: String): String? {
        var uidMode: String? = null
        for (raw in out.lineSequence()) {
            val line = raw.trim()
            val isUid = line.startsWith("Uid mode:")
            val body = if (isUid) line.removePrefix("Uid mode:").trim() else line
            if (!body.startsWith("$op:")) continue
            val mode = body.removePrefix("$op:").trim().takeWhile { it != ';' && !it.isWhitespace() }
            if (mode.isEmpty()) continue
            if (isUid) uidMode = mode else return mode
        }
        return uidMode
    }

    /** True when the mode blocks background running. */
    fun isRestrictiveMode(mode: String?): Boolean = mode == "ignore" || mode == "deny" || mode == "errored"

    /** `am get-standby-bucket <pkg>` prints a number. */
    fun parseBucket(out: String): Int? =
        out.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() }?.toIntOrNull()

    fun bucketName(b: Int?): String = when (b) {
        null -> "Unknown"
        5 -> "Exempted"
        10 -> "Active"
        20 -> "Working set"
        30 -> "Frequent"
        40 -> "Rare"
        45 -> "Restricted"
        50 -> "Never"
        else -> "Bucket $b"
    }

    /** "AutoStartManagerActivity" -> "Auto Start Manager". */
    fun prettyClass(cls: String): String {
        val simple = cls.substringAfterLast('.').substringAfterLast('$')
            .removeSuffix("Activity").removeSuffix("Act")
        return simple.replace(Regex("(?<=[a-z0-9])(?=[A-Z])"), " ")
            .replace('_', ' ').trim().ifEmpty { cls }
    }

    private val SHA256 = Regex("^[0-9a-fA-F]{64}$")

    fun parseUpdateManifest(text: String): UpdateInfo {
        val o = JSONObject(text)
        val info = UpdateInfo(
            versionCode = o.getInt("versionCode"),
            versionName = o.getString("versionName"),
            apkUrl = o.getString("apk"),
            sha256 = o.getString("sha256"),
            size = o.optLong("size", 0L),
            notes = o.optString("notes", ""),
        )
        require(info.apkUrl.startsWith("https://github.com/") || info.apkUrl.startsWith("https://objects.githubusercontent.com/")) {
            "unexpected download host"
        }
        require(SHA256.matches(info.sha256)) { "bad checksum in update.json" }
        return info
    }

    private val HM = Regex("^(\\d+)h(?:(\\d+)m?)?$")
    private val M = Regex("^(\\d+)(?:m|min)?$")

    /** "15, 30, 1h, 1h30, 90m" -> [15, 30, 60, 90]. Keeps 1..1439 minutes, sorted, max 12. */
    fun parsePresets(text: String): List<Int> =
        text.lowercase().split(Regex("[,;\\s]+")).mapNotNull { raw ->
            val t = raw.trim()
            if (t.isEmpty()) return@mapNotNull null
            HM.matchEntire(t)?.let { m ->
                val h = m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
                val mm = m.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return@mapNotNull null
                return@mapNotNull h * 60 + mm
            }
            M.matchEntire(t)?.groupValues?.get(1)?.toIntOrNull()
        }.filter { it in 1..1439 }.distinct().sorted().take(12)

    /** 45 -> "45 min", 60 -> "1 h", 90 -> "1 h 30". */
    fun durationLabel(min: Int): String = when {
        min < 60 -> "$min min"
        min % 60 == 0 -> "${min / 60} h"
        else -> "${min / 60} h ${min % 60}"
    }

    /** Inverse of [parsePresets] for one value: 45 -> "45", 90 -> "1h30". */
    fun presetToken(min: Int): String = when {
        min < 60 -> "$min"
        min % 60 == 0 -> "${min / 60}h"
        else -> "${min / 60}h${min % 60}"
    }
}
