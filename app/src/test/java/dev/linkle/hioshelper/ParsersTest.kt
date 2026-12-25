package dev.linkle.hioshelper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ParsersTest {
    @Test fun packageNames() {
        assertTrue(Parsers.isValidPackage("com.transsion.phonemaster"))
        assertTrue(Parsers.isValidPackage("net.bat.store"))
        assertFalse(Parsers.isValidPackage("com.foo; reboot"))
        assertFalse(Parsers.isValidPackage("android")) // single segment never goes into a command
        assertFalse(Parsers.isValidPackage("com.foo bar"))
        assertFalse(Parsers.isValidPackage("\$(id).x"))
        assertTrue(Parsers.isValidClass("com.transsion.phonemaster.AutoStartActivity\$Inner"))
        assertFalse(Parsers.isValidClass("com.a/b;rm"))
    }

    @Test fun decode() {
        assertEquals(ShellResult(0, "Success"), Parsers.decodeShell("0\nSuccess\n"))
        assertEquals(255, Parsers.decodeShell("255\nException occurred").code)
        assertEquals(-1, Parsers.decodeShell(null).code)
        assertEquals(ShellResult(0, ""), Parsers.decodeShell("0\n"))
    }

    @Test fun deviceIdle() {
        val out = """
            system-excidle,com.android.providers.downloads,10045
            system,com.google.android.gms,10120
            user,com.whatsapp,10230
            user,dev.linkle.skywidgets,10301
        """.trimIndent()
        val m = Parsers.parseDeviceIdleWhitelist(out)
        assertEquals(setOf("user"), m["com.whatsapp"])
        assertEquals(setOf("system"), m["com.google.android.gms"])
        assertTrue("dev.linkle.skywidgets" in m)
        assertNull(m["com.nope"])
    }

    @Test fun appOps() {
        assertEquals("ignore", Parsers.parseAppOpMode("RUN_ANY_IN_BACKGROUND: ignore; time=+2d3h ago", "RUN_ANY_IN_BACKGROUND"))
        assertEquals("allow", Parsers.parseAppOpMode("RUN_ANY_IN_BACKGROUND: allow", "RUN_ANY_IN_BACKGROUND"))
        assertNull(Parsers.parseAppOpMode("No operations.", "RUN_ANY_IN_BACKGROUND"))
        // RUN_IN_BACKGROUND must not match RUN_ANY_IN_BACKGROUND lines and vice versa
        assertNull(Parsers.parseAppOpMode("RUN_ANY_IN_BACKGROUND: ignore", "RUN_IN_BACKGROUND"))
        assertEquals("ignore", Parsers.parseAppOpMode("Uid mode: RUN_IN_BACKGROUND: ignore", "RUN_IN_BACKGROUND"))
        assertTrue(Parsers.isRestrictiveMode("ignore"))
        assertFalse(Parsers.isRestrictiveMode(null))
        assertFalse(Parsers.isRestrictiveMode("allow"))
    }

    @Test fun buckets() {
        assertEquals(10, Parsers.parseBucket("10\n"))
        assertEquals("Exempted", Parsers.bucketName(5))
        assertEquals("Restricted", Parsers.bucketName(45))
        assertNull(Parsers.parseBucket("Exception"))
    }

    @Test fun pretty() {
        assertEquals("Auto Start Manager", Parsers.prettyClass("com.transsion.phonemaster.AutoStartManagerActivity"))
        assertEquals("Power Usage Summary", Parsers.prettyClass("com.android.settings.Settings\$PowerUsageSummaryActivity"))
    }

    @Test fun bundledListParses() {
        val db = BloatDb.parse(File("src/main/assets/uad.json").readText())
        assertTrue(db.size > 5000)
        assertEquals(Rating.Recommended, db["com.transsnet.store"]?.rating) // Palm Store
        assertEquals(Rating.Recommended, db["com.transsion.phonemaster"]?.rating)
        assertEquals(Rating.Unsafe, db["com.transsion.hilauncher"]?.rating)
        assertTrue(db.values.all { it.rating != Rating.Unlisted })
    }

    @Test fun updateManifest() {
        val sha = "a".repeat(64)
        val info = Parsers.parseUpdateManifest(
            """{"versionCode":3,"versionName":"1.1.0","apk":"https://github.com/linkles-agent/hios-helper/releases/download/v1.1.0/HiOS-Helper-1.1.0.apk","sha256":"$sha","size":123,"notes":"hi"}"""
        )
        assertEquals(3, info.versionCode)
        assertEquals("1.1.0", info.versionName)
        assertEquals(123L, info.size)
        val bad = runCatching {
            Parsers.parseUpdateManifest("""{"versionCode":3,"versionName":"x","apk":"https://evil.example/x.apk","sha256":"$sha"}""")
        }
        assertTrue(bad.isFailure)
        val badSha = runCatching {
            Parsers.parseUpdateManifest("""{"versionCode":3,"versionName":"x","apk":"https://github.com/a/b.apk","sha256":"nope"}""")
        }
        assertTrue(badSha.isFailure)
    }

    @Test fun presets() {
        assertEquals(listOf(15, 30, 60, 90), Parsers.parsePresets("30, 15 1h;1h30, 90m, 30"))
        assertEquals(listOf(5, 45, 135), Parsers.parsePresets("2h15 45min 5"))
        assertEquals(emptyList<Int>(), Parsers.parsePresets("abc, 0, 2000, -5"))
        assertEquals("45 min", Parsers.durationLabel(45))
        assertEquals("1 h", Parsers.durationLabel(60))
        assertEquals("1 h 30", Parsers.durationLabel(90))
        assertEquals("1h30", Parsers.presetToken(90))
        assertEquals(listOf(15, 90, 120), Parsers.parsePresets(listOf(15, 90, 120).joinToString(", ") { Parsers.presetToken(it) }))
    }

    @Test fun alarmTarget() {
        val cal = java.util.Calendar.getInstance().apply { set(2026, 11, 25, 23, 47, 40) }
        val t = QuickAlarm.target(30, false, cal.timeInMillis)
        assertEquals(0, t.get(java.util.Calendar.HOUR_OF_DAY)) // wraps past midnight
        assertEquals(17, t.get(java.util.Calendar.MINUTE))
        val r = QuickAlarm.target(30, true, cal.timeInMillis)
        assertEquals(20, r.get(java.util.Calendar.MINUTE))
        assertEquals(15 + 90 * 3, QuickAlarm.cycleMinutes(3))
    }

    private fun pkg(id: String, label: String, r: Rating, apk: Long, upd: Long) = Pkg(
        id = id, label = label, system = true, state = AppState.Enabled,
        uad = if (r == Rating.Unlisted) null else UadEntry("Oem", r, ""), hios = true, protectedReason = null,
        apkBytes = apk, updated = upd,
    )

    @Test fun sorting() {
        val a = pkg("com.b.store", "Palm Store", Rating.Recommended, 50, 3)
        val b = pkg("com.a.clock", "clock", Rating.Advanced, 10, 9)
        val c = pkg("com.c.launcher", "HiOS Launcher", Rating.Unsafe, 30, 1)
        val l = listOf(a, b, c)
        assertEquals(listOf(a, b, c), l.sortedWith(sortComparator(SortBy.Rating, emptyMap())))
        assertEquals(listOf(b, c, a), l.sortedWith(sortComparator(SortBy.Name, emptyMap())))
        assertEquals(listOf(a, c, b), l.sortedWith(sortComparator(SortBy.Size, emptyMap()).reversed()))
        // full sizes override APK sizes when known
        assertEquals(listOf(b, a, c), l.sortedWith(sortComparator(SortBy.Size, mapOf("com.a.clock" to 999L)).reversed()))
        assertEquals(listOf(b, a, c), l.sortedWith(sortComparator(SortBy.Updated, emptyMap()).reversed()))
        assertEquals(listOf(b, a, c), l.sortedWith(sortComparator(SortBy.Package, emptyMap())))
    }
}
