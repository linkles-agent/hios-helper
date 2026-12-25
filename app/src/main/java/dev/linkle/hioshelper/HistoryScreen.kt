package dev.linkle.hioshelper

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private fun share(ctx: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    ctx.tryStart(Intent.createChooser(send, "Share debloat list"))
}

@Composable
fun HistoryScreen(shell: Shell.State, snack: SnackbarHostState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val entries by History.entries.collectAsState()
    val ready = shell == Shell.State.Ready
    var restoreList by remember { mutableStateOf<List<Pkg>?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf<HistoryEntry?>(null) }
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }

    fun undo(e: HistoryEntry) {
        scope.launch {
            when (e.action) {
                Action.KeepAlive -> {
                    busy = "Undoing keep alive for ${e.label}…"
                    val r = KeepAlive.revert(e.pkg)
                    History.add(HistoryEntry(System.currentTimeMillis(), e.pkg, e.label, Action.RevertKeepAlive, r.ok, r.out))
                    busy = null
                    snack.showSnackbar(if (r.ok) "${e.label}: back to normal battery rules" else "Undo failed")
                }
                Action.Disable, Action.Uninstall -> {
                    val p = withContext(Dispatchers.IO) { Packages.one(ctx, e.pkg) }
                    if (p == null || p.state == AppState.Enabled) {
                        snack.showSnackbar("${e.label} is already on"); return@launch
                    }
                    val op = if (p.state == AppState.Removed) Actions.Op.Restore else Actions.Op.Enable
                    val res = Actions.perform(ctx, op, listOf(p)) { _, it -> busy = "${op.ing} ${it.label}…" }
                    busy = null
                    snack.showSnackbar(Actions.summary(op, res))
                }
                else -> {}
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        SetupCard(shell)
        Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Every change HiOS Helper makes is logged here. Restore all turns back on every app it disabled or uninstalled. " +
                        "Share list exports your current debloat as ADB commands, handy after a factory reset.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({
                        scope.launch {
                            val touched = History.touchedPackages()
                            val pk = withContext(Dispatchers.IO) {
                                touched.keys.mapNotNull { Packages.one(ctx, it) }.filter { it.state != AppState.Enabled }
                            }
                            if (pk.isEmpty()) snack.showSnackbar("Nothing to restore") else restoreList = pk
                        }
                    }, enabled = ready && busy == null) { Text("Restore all") }
                    OutlinedButton({
                        scope.launch {
                            val off = withContext(Dispatchers.IO) { Packages.scan(ctx).filter { it.state != AppState.Enabled } }
                            if (off.isEmpty()) snack.showSnackbar("No apps are disabled or uninstalled")
                            else share(ctx, Actions.adbScript(off))
                        }
                    }) { Text("Share list") }
                }
            }
        }
        busy?.let {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 12.dp))
            Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
        }
        if (entries.isEmpty()) {
            Text("No changes yet.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
        } else {
            LazyColumn(Modifier.weight(1f)) {
                items(entries) { e ->
                    val undoable = e.ok && (e.action == Action.Disable || e.action == Action.Uninstall || e.action == Action.KeepAlive)
                    Column(
                        Modifier.fillMaxWidth().clickable { expanded = if (expanded == e) null else e }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AppIcon(e.pkg, 32.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("${e.action.label}: ${e.label}")
                                Text(
                                    "${fmt.format(Date(e.time))} · ${e.pkg}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (undoable) TextButton({ undo(e) }, enabled = ready && busy == null) { Text("Undo") }
                            Icon(
                                if (e.ok) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                                if (e.ok) "OK" else "Failed",
                                tint = if (e.ok) Color(0xFF43A047) else MaterialTheme.colorScheme.error,
                            )
                        }
                        if (expanded == e) {
                            Text(
                                e.output.ifBlank { "(no output)" },
                                Modifier.padding(top = 6.dp),
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "App info: Universal Android Debloater lists (GPL-3.0). v${BuildConfig.VERSION_NAME}",
                Modifier.weight(1f).padding(start = 8.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (entries.isNotEmpty()) TextButton({ confirmClear = true }) { Text("Clear log") }
        }
    }

    restoreList?.let { pk ->
        AlertDialog(
            onDismissRequest = { restoreList = null },
            title = { Text("Restore ${pk.size} app${if (pk.size == 1) "" else "s"}?") },
            text = { Text(pk.take(15).joinToString("\n") { "• ${it.label}" } + if (pk.size > 15) "\n…and ${pk.size - 15} more" else "") },
            confirmButton = {
                TextButton({
                    restoreList = null
                    scope.launch {
                        val res = Actions.perform(ctx, Actions.Op.Restore, pk) { i, p -> busy = "Restoring ${i + 1}/${pk.size}: ${p.label}" }
                        busy = null
                        snack.showSnackbar(Actions.summary(Actions.Op.Restore, res))
                    }
                }) { Text("Restore") }
            },
            dismissButton = { TextButton({ restoreList = null }) { Text("Cancel") } },
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear the log?") },
            text = { Text("Apps stay as they are. Restore all will no longer know which apps HiOS Helper turned off (you can still re-enable them from Debloat → Turned off).") },
            confirmButton = { TextButton({ confirmClear = false; History.clear() }) { Text("Clear") } },
            dismissButton = { TextButton({ confirmClear = false }) { Text("Cancel") } },
        )
    }
}
