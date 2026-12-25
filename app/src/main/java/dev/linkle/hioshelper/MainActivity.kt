package dev.linkle.hioshelper

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import kotlinx.coroutines.delay

object Nav {
    var tab by mutableIntStateOf(0)
}

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_TAB = "tab"
        const val TAB_ALARM = 2
    }

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AppTheme { AppRoot() } }
        askNotificationsOnce()
        QuickAlarm.updateShortcuts(this)
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        intent?.getIntExtra(EXTRA_TAB, -1)?.takeIf { it >= 0 }?.let { Nav.tab = it; intent.removeExtra(EXTRA_TAB) }
        if (intent?.getBooleanExtra(Notifier.EXTRA_INSTALL, false) == true) {
            intent.removeExtra(Notifier.EXTRA_INSTALL)
            Updater.startUpdate(this, relaunch = true)
        }
    }

    /** Update notifications need this on Android 13+. Asked once. */
    private fun askNotificationsOnce() {
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        if (prefs.getBoolean("asked_notifications", false)) return
        prefs.edit().putBoolean("asked_notifications", true).apply()
        notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onStart() {
        super.onStart()
        App.visible = true
    }

    override fun onStop() {
        App.visible = false
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        Shell.refresh()
        Updater.checkIfDue(this)
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(ctx)
        Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot() {
    val tab = Nav.tab
    val shell by Shell.state.collectAsState()
    val snack = remember { SnackbarHostState() }
    // Shizuku events can be missed (e.g. HiOS freezing us in the background), so poll until connected.
    LaunchedEffect(shell) {
        while (shell != Shell.State.Ready) {
            delay(2000)
            Shell.refresh()
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(listOf("Debloat", "Keep alive", "Quick alarm", "History", "App")[tab]) },
                actions = { ShizukuChip(shell) },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(tab == 0, { Nav.tab = 0 }, { Icon(Icons.Filled.Delete, null) }, label = { Text("Debloat") })
                NavigationBarItem(tab == 1, { Nav.tab = 1 }, { Icon(Icons.Filled.Lock, null) }, label = { Text("Keep alive") })
                NavigationBarItem(tab == 2, { Nav.tab = 2 }, { Icon(painterResource(R.drawable.ic_alarm), null) }, label = { Text("Alarm") })
                NavigationBarItem(tab == 3, { Nav.tab = 3 }, { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text("History") })
                NavigationBarItem(tab == 4, { Nav.tab = 4 }, { Icon(Icons.Filled.Settings, null) }, label = { Text("App") })
            }
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        if (DiagState.open) DiagnosticsDialog()
        Column(Modifier.padding(pad)) {
            if (tab != 4) UpdateBanner()
            Box(Modifier.weight(1f)) {
                when (tab) {
                    0 -> DebloatScreen(shell, snack)
                    1 -> KeepAliveScreen(shell, snack)
                    2 -> AlarmScreen(snack)
                    3 -> HistoryScreen(shell, snack)
                    else -> AppScreen()
                }
            }
        }
    }
}
