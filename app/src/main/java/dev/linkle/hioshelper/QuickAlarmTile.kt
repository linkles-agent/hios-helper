package dev.linkle.hioshelper

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile that pops up the quick-alarm panel. */
class QuickAlarmTile : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val t = qsTile ?: return
        t.state = Tile.STATE_INACTIVE
        t.label = "Quick alarm"
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = "Alarm in…"
        t.updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { openPanel() } else openPanel()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openPanel() {
        val intent = Intent(this, QuickAlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
