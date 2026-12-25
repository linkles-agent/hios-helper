package dev.linkle.hioshelper

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

/** Banner shown on every tab while an update is available or installing. */
@Composable
fun UpdateBanner() {
    val ctx = LocalContext.current
    val st by Updater.state.collectAsState()
    val info = st.release
    val show = when (st.phase) {
        Updater.Phase.Available, Updater.Phase.Downloading, Updater.Phase.Installing -> true
        Updater.Phase.Error -> info != null && info.versionCode > BuildConfig.VERSION_CODE
        else -> false
    }
    if (!show || info == null) return
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Update ${info.versionName} available", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                if (st.phase == Updater.Phase.Available || st.phase == Updater.Phase.Error) {
                    Button({ Updater.startUpdate(ctx, relaunch = true) }) { Text("Update") }
                }
            }
            UpdateProgress(st)
        }
    }
}

@Composable
private fun UpdateProgress(st: Updater.UiState) {
    when (st.phase) {
        Updater.Phase.Checking -> LinearProgressIndicator(Modifier.fillMaxWidth())
        Updater.Phase.Downloading -> {
            LinearProgressIndicator({ st.progress }, Modifier.fillMaxWidth())
            Text("Downloading… ${(st.progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
        }
        Updater.Phase.Installing -> {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(st.message ?: "Installing…", style = MaterialTheme.typography.bodySmall)
        }
        Updater.Phase.Error -> Text(st.message ?: "Error", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        Updater.Phase.UpToDate -> Text(st.message ?: "Up to date", style = MaterialTheme.typography.bodySmall)
        else -> {}
    }
}

@Composable
fun AppScreen() {
    val ctx = LocalContext.current
    val st by Updater.state.collectAsState()
    var autoCheck by remember { mutableStateOf(Updater.autoCheck(ctx)) }
    var autoInstall by remember { mutableStateOf(Updater.autoInstall(ctx)) }
    val canInstall = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    val busy = st.phase == Updater.Phase.Checking || st.phase == Updater.Phase.Downloading || st.phase == Updater.Phase.Installing

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("HiOS Helper ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleLarge)
                val last = Updater.lastCheck(ctx)
                Text(
                    if (last == 0L) "Never checked for updates" else "Last checked ${fmt.format(Date(last))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                UpdateProgress(st)
                st.release?.takeIf { it.versionCode > BuildConfig.VERSION_CODE && it.notes.isNotBlank() }?.let {
                    Text("What's new in ${it.versionName}:\n${it.notes}", style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ Updater.checkNow(ctx) }, enabled = !busy) { Text("Check now") }
                    val info = st.release
                    if (info != null && info.versionCode > BuildConfig.VERSION_CODE) {
                        Button({ Updater.startUpdate(ctx, relaunch = true) }, enabled = !busy) { Text("Install ${info.versionName}") }
                    }
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SettingRow(
                    "Check for updates automatically",
                    "When the app opens and every 12 hours in the background.",
                    autoCheck,
                ) { autoCheck = it; Updater.setAutoCheck(ctx, it) }
                SettingRow(
                    "Install updates automatically",
                    "Silent when Shizuku is running. Otherwise Android may ask you to confirm, and you'll get a notification.",
                    autoInstall,
                    enabled = autoCheck,
                ) { autoInstall = it; Updater.setAutoInstall(ctx, it) }
                if (!canInstall) {
                    Text(
                        "Without Shizuku, updates need the \"Install unknown apps\" permission for HiOS Helper.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedButton({
                        ctx.tryStart(
                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                        )
                    }) { Text("Allow installing updates") }
                }
                Text(
                    "Updates come from GitHub Releases and are checked against this app's signing key before installing.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton({ DiagState.open = true }) { Text("Shizuku details") }
                TextButton({ ctx.tryStart(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.REPO_URL))) }) { Text("Source code on GitHub") }
                TextButton({ ctx.tryStart(Intent(Intent.ACTION_VIEW, Uri.parse("${Updater.REPO_URL}/releases"))) }) { Text("All releases") }
                Text(
                    "License GPL-3.0. App descriptions and ratings come from the Universal Android Debloater lists (GPL-3.0).",
                    Modifier.padding(horizontal = 12.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SettingRow(title: String, body: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked && enabled, onChange, enabled = enabled)
    }
}
