package dev.linkle.hioshelper

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Pop-up panel (from the Quick Settings tile) or a direct set (from a launcher shortcut
 * carrying [QuickAlarm.EXTRA_MINUTES]).
 */
class QuickAlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val minutes = intent?.getIntExtra(QuickAlarm.EXTRA_MINUTES, -1) ?: -1
        if (minutes > 0) {
            val r = QuickAlarm.set(this, minutes)
            toast(r.message)
            finish()
            return
        }
        setContent {
            AppTheme {
                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f))
                        .clickable(remember { MutableInteractionSource() }, null) { finish() },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Card(
                        Modifier.fillMaxWidth().padding(8.dp).navigationBarsPadding()
                            .clickable(remember { MutableInteractionSource() }, null) {},
                        shape = RoundedCornerShape(24.dp),
                    ) {
                        QuickAlarmPanel(
                            onSet = { r -> toast(r.message); if (r.ok) finish() },
                            onSettings = {
                                startActivity(
                                    Intent(this@QuickAlarmActivity, MainActivity::class.java)
                                        .putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_ALARM)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                )
                                finish()
                            },
                        )
                    }
                }
            }
        }
    }
}
