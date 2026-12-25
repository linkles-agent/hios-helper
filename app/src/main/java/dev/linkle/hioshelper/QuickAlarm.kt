package dev.linkle.hioshelper

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.AlarmClock
import java.util.Calendar

/** Sets one-off alarms in the phone's Clock app, N minutes from now. */
object QuickAlarm {
    const val ACTION = "dev.linkle.hioshelper.QUICK_ALARM"
    const val EXTRA_MINUTES = "minutes"
    const val SILENT = "silent"

    data class Config(
        val presets: List<Int> = listOf(15, 30, 45, 60, 90, 120),
        val label: String = "Quick alarm",
        val vibrate: Boolean = true,
        /** null = Clock app's default sound, [SILENT], or a ringtone URI. */
        val ringtone: String? = null,
        val ringtoneTitle: String? = null,
        val skipUi: Boolean = true,
        val roundTo5: Boolean = false,
        val sleepCycles: Boolean = false,
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("quickalarm", Context.MODE_PRIVATE)

    fun load(ctx: Context): Config {
        val p = prefs(ctx)
        val d = Config()
        return Config(
            presets = Parsers.parsePresets(p.getString("presets", null) ?: "").ifEmpty { d.presets },
            label = p.getString("label", d.label) ?: d.label,
            vibrate = p.getBoolean("vibrate", d.vibrate),
            ringtone = p.getString("ringtone", null),
            ringtoneTitle = p.getString("ringtone_title", null),
            skipUi = p.getBoolean("skip_ui", d.skipUi),
            roundTo5 = p.getBoolean("round5", d.roundTo5),
            sleepCycles = p.getBoolean("cycles", d.sleepCycles),
        )
    }

    fun save(ctx: Context, c: Config) {
        prefs(ctx).edit()
            .putString("presets", c.presets.joinToString(","))
            .putString("label", c.label)
            .putBoolean("vibrate", c.vibrate)
            .putString("ringtone", c.ringtone)
            .putString("ringtone_title", c.ringtoneTitle)
            .putBoolean("skip_ui", c.skipUi)
            .putBoolean("round5", c.roundTo5)
            .putBoolean("cycles", c.sleepCycles)
            .apply()
        updateShortcuts(ctx, c)
    }

    /** Wall-clock time the alarm would ring at, as a Calendar (seconds zeroed). */
    fun target(minutes: Int, roundTo5: Boolean, now: Long = System.currentTimeMillis()): Calendar =
        Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.MINUTE, minutes)
            if (roundTo5) {
                val m = get(Calendar.MINUTE) % 5
                if (m != 0) add(Calendar.MINUTE, 5 - m)
            }
        }

    fun formatTime(ctx: Context, cal: Calendar): String =
        android.text.format.DateFormat.getTimeFormat(ctx).format(cal.time)

    data class Result(val ok: Boolean, val message: String)

    fun set(ctx: Context, minutes: Int, c: Config = load(ctx)): Result {
        val cal = target(minutes, c.roundTo5)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, cal.get(Calendar.HOUR_OF_DAY))
            putExtra(AlarmClock.EXTRA_MINUTES, cal.get(Calendar.MINUTE))
            if (c.label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, c.label)
            putExtra(AlarmClock.EXTRA_VIBRATE, c.vibrate)
            putExtra(AlarmClock.EXTRA_SKIP_UI, c.skipUi)
            when (c.ringtone) {
                null -> {}
                SILENT -> putExtra(AlarmClock.EXTRA_RINGTONE, AlarmClock.VALUE_RINGTONE_SILENT)
                else -> putExtra(AlarmClock.EXTRA_RINGTONE, c.ringtone)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val time = formatTime(ctx, cal)
        if (!ctx.tryStart(intent)) {
            return Result(false, "No Clock app can set alarms. If you disabled the Clock app in Debloat, turn it back on.")
        }
        prefs(ctx).edit().putLong("last_at", cal.timeInMillis).putInt("last_min", minutes).apply()
        return Result(true, "Alarm set for $time (${Parsers.durationLabel(minutes)} from now)")
    }

    fun last(ctx: Context): Long = prefs(ctx).getLong("last_at", 0L)

    fun showAlarmsIntent() = Intent(AlarmClock.ACTION_SHOW_ALARMS)

    /** Sleep cycles: ~15 min to fall asleep, then 90-minute cycles. */
    fun cycleMinutes(n: Int) = 15 + 90 * n

    /** Long-press shortcuts on the launcher icon for the first presets. */
    fun updateShortcuts(ctx: Context, c: Config = load(ctx)) {
        if (Build.VERSION.SDK_INT < 25) return
        runCatching {
            val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return
            val max = minOf(3, sm.maxShortcutCountPerActivity)
            val list = c.presets.take(max).map { m ->
                ShortcutInfo.Builder(ctx, "alarm_$m")
                    .setShortLabel("Alarm +${Parsers.durationLabel(m)}")
                    .setLongLabel("Set alarm ${Parsers.durationLabel(m)} from now")
                    .setIcon(Icon.createWithResource(ctx, R.drawable.ic_shortcut_alarm))
                    .setIntent(
                        Intent(ctx, QuickAlarmActivity::class.java).setAction(ACTION).putExtra(EXTRA_MINUTES, m)
                    )
                    .build()
            }
            sm.dynamicShortcuts = list
        }
    }

    /** Android 13+: one-tap prompt to add the Quick Settings tile. */
    fun requestTile(ctx: Context, onResult: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < 33) {
            onResult("Pull down Quick Settings, tap the pencil/edit button and drag \"Quick alarm\" in.")
            return
        }
        val sbm = ctx.getSystemService(StatusBarManager::class.java)
        sbm.requestAddTileService(
            ComponentName(ctx, QuickAlarmTile::class.java),
            "Quick alarm",
            Icon.createWithResource(ctx, R.drawable.ic_alarm),
            ctx.mainExecutor,
        ) { code ->
            onResult(
                when (code) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Tile added"
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "The tile is already in Quick Settings"
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> "Tile not added"
                    else -> "Couldn't add automatically. Edit Quick Settings and drag \"Quick alarm\" in."
                }
            )
        }
    }
}
