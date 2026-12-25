package dev.linkle.hioshelper

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val GOOD = Color(0xFF43A047)
private val BAD = Color(0xFFE53935)

/** Open a discovered settings screen; falls back to `am start` through Shizuku. */
fun launchShortcut(ctx: Context, scope: CoroutineScope, s: KeepAlive.Shortcut?): Boolean {
    if (s == null) return false
    if (ctx.tryStart(Intent().setClassName(s.pkg, s.cls))) return true
    if (!Shell.isReady || !Parsers.isValidPackage(s.pkg) || !Parsers.isValidClass(s.cls)) return false
    scope.launch {
        val r = Shell.run("am start -n ${s.pkg}/${s.cls}")
        if (!r.ok || r.out.contains("Error", true) || r.out.contains("Exception")) ctx.toast("Couldn't open ${s.title}")
    }
    return true
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeepAliveScreen(shell: Shell.State, snack: SnackbarHostState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<Packages.LaunchApp>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) { apps = withContext(Dispatchers.IO) { Packages.launchable(ctx) } }
    var shortcuts by remember { mutableStateOf<List<KeepAlive.Shortcut>>(emptyList()) }
    LaunchedEffect(Unit) { shortcuts = withContext(Dispatchers.IO) { runCatching { KeepAlive.shortcuts(ctx) }.getOrDefault(emptyList()) } }

    var query by rememberSaveable { mutableStateOf("") }
    var onlyExempt by rememberSaveable { mutableStateOf(false) }
    var showSystem by rememberSaveable { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Packages.LaunchApp?>(null) }
    var finder by remember { mutableStateOf(false) }

    val list = apps
    val shown = remember(list, query, onlyExempt, showSystem) {
        list.orEmpty().filter {
            (!onlyExempt || it.exempt) && (showSystem || !it.system || it.exempt) &&
                (query.isBlank() || it.label.contains(query, true) || it.id.contains(query, true))
        }
    }

    Column(Modifier.fillMaxSize()) {
        SetupCard(shell)
        Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "HiOS stops apps in the background, so notifications and widgets lag or stop. " +
                        "Pick an app to remove Android's limits in one tap and get a checklist for the HiOS-only switches.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({
                        if (!ctx.tryStart(KeepAlive.phoneMasterIntent(ctx))) ctx.toast("Phone Master isn't installed or is disabled")
                    }) { Text("Phone Master") }
                    OutlinedButton({ finder = true }) { Text("HiOS screens (${shortcuts.size})") }
                }
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            placeholder = { Text("Search apps") },
            singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Filled.Clear, "Clear") } },
        )
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(onlyExempt, { onlyExempt = !onlyExempt }, { Text("Battery exempt only") })
            FilterChip(showSystem, { showSystem = !showSystem }, { Text("System apps") })
        }
        if (list == null) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            LazyColumn(Modifier.weight(1f)) {
                items(shown, key = { it.id }) { a ->
                    Row(
                        Modifier.fillMaxWidth().clickable { detail = a }.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIcon(a.id, 36.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                a.id, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (a.exempt) Badge("Battery exempt", GOOD, Color.White)
                    }
                }
            }
        }
    }

    detail?.let { a ->
        ModalBottomSheet(onDismissRequest = { detail = null; reload++ }) {
            KeepAliveDetail(a, shell, shortcuts, snack, scope)
        }
    }
    if (finder) {
        ModalBottomSheet(onDismissRequest = { finder = false }) { FinderSheet(shortcuts, scope) }
    }
}

@Composable
private fun StatusLine(label: String, value: String, good: Boolean?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(10.dp).clip(CircleShape)
                .background(if (good == null) Color.Gray else if (good) GOOD else BAD)
        )
        Spacer(Modifier.width(10.dp))
        Text(label, Modifier.weight(1f))
        Text(value, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun CheckItem(prefs: SharedPreferences, key: String, title: String, body: String, button: String?, onClick: (() -> Unit)?) {
    var checked by remember(key) { mutableStateOf(prefs.getBoolean(key, false)) }
    Row(verticalAlignment = Alignment.Top) {
        Checkbox(checked, { checked = it; prefs.edit().putBoolean(key, it).apply() })
        Column(Modifier.weight(1f).padding(top = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (button != null && onClick != null) {
                TextButton(onClick, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp)) { Text(button) }
            }
        }
    }
}

@Composable
fun KeepAliveDetail(
    a: Packages.LaunchApp,
    shell: Shell.State,
    shortcuts: List<KeepAlive.Shortcut>,
    snack: SnackbarHostState,
    scope: CoroutineScope,
) {
    val ctx = LocalContext.current
    val ready = shell == Shell.State.Ready
    var status by remember { mutableStateOf<KeepAlive.Status?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(a.id, refresh, shell) { status = KeepAlive.status(ctx, a.id) }
    val prefs = remember { ctx.getSharedPreferences("checklist", Context.MODE_PRIVATE) }

    fun change(apply: Boolean) {
        scope.launch {
            busy = true
            val r = if (apply) KeepAlive.apply(a.id) else KeepAlive.revert(a.id)
            History.add(
                HistoryEntry(
                    System.currentTimeMillis(), a.id, a.label,
                    if (apply) Action.KeepAlive else Action.RevertKeepAlive, r.ok, r.out,
                )
            )
            busy = false
            refresh++
            snack.showSnackbar(
                when {
                    !r.ok -> "Some changes failed. Details are in History."
                    apply -> "${a.label}: Android battery limits removed"
                    else -> "${a.label}: back to normal battery rules"
                }
            )
        }
    }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(a.id, 48.dp)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(a.label, style = MaterialTheme.typography.titleLarge)
                Text(a.id, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Text("1. Android battery rules", style = MaterialTheme.typography.titleMedium)
        val s = status
        if (s == null || busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (s != null) {
            StatusLine("Battery optimization", if (s.exempt) "Exempt" else "Optimized", s.exempt)
            if (s.viaShizuku) {
                StatusLine("Background running", if (s.backgroundAllowed) "Allowed" else "Restricted", s.backgroundAllowed)
                StatusLine("App standby", Parsers.bucketName(s.bucket), s.bucket?.let { it <= 10 })
            } else {
                Text("Start Shizuku to see and fix background restrictions.", style = MaterialTheme.typography.bodySmall)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ change(true) }, enabled = ready && !busy) { Text("Keep alive") }
            OutlinedButton({ change(false) }, enabled = ready && !busy) { Text("Undo") }
        }
        Text(
            "Keep alive exempts the app from battery optimization (which also exempts it from app standby) " +
                "and allows it to run in the background.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!ready) {
            OutlinedButton({
                if (!ctx.tryStart(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) ctx.toast("Can't open battery settings")
            }) { Text("Battery optimization list (manual)") }
        }

        HorizontalDivider()
        Text("2. HiOS switches (by hand)", style = MaterialTheme.typography.titleMedium)
        Text(
            "HiOS has its own app killer on top of Android's. Other apps can't change its switches, so " +
                "HiOS Helper opens the right place and you tick them off here.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        CheckItem(
            prefs, "${a.id}:autostart", "Allow auto-start",
            "Phone Master → Auto-start management (on some builds under Toolbox or Permission manager) → switch the app on. " +
                "Newer builds also have Phone Master menu → Settings → Protected apps.",
            "Open Phone Master",
        ) {
            if (!launchShortcut(ctx, scope, KeepAlive.autoStartShortcut(shortcuts)) &&
                !ctx.tryStart(KeepAlive.phoneMasterIntent(ctx))
            ) ctx.toast("Phone Master isn't installed or is disabled")
        }
        CheckItem(
            prefs, "${a.id}:battery", "Allow background activity",
            "App settings → Battery: turn on Allow background activity / Allow background running, and turn off Stop app when idle.",
            "Open app settings",
        ) { if (!ctx.tryStart(appInfoIntent(a.id))) ctx.toast("Can't open app settings") }
        CheckItem(
            prefs, "${a.id}:recents", "Lock it in Recents",
            "Open the app, open Recents, tap the arrow on its card (or long-press it) → Lock. Cleaning Recents then skips it.",
            null, null,
        )
        CheckItem(
            prefs, "global:batterylab", "Power saving for apps off (once for all apps)",
            "Settings → Battery Lab / Battery saving settings → turn off Power Saving Management For Apps, " +
                "Screen-off push block and Sleep mode optimization if you have them.",
            "Open battery settings",
        ) {
            if (!launchShortcut(ctx, scope, KeepAlive.batteryShortcut(shortcuts)) &&
                !ctx.tryStart(Intent(Intent.ACTION_POWER_USAGE_SUMMARY))
            ) ctx.toast("Can't open battery settings")
        }
    }
}

@Composable
fun FinderSheet(shortcuts: List<KeepAlive.Shortcut>, scope: CoroutineScope) {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Text("HiOS screens", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.titleLarge)
        Text(
            "Battery and auto-start screens found on this phone. HiOS menus move around between versions, " +
                "so this lists what's actually installed. Some may open blank or close straight away.",
            Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            style = MaterialTheme.typography.bodySmall,
        )
        if (shortcuts.isEmpty()) {
            Text("Nothing found.", Modifier.padding(20.dp))
        }
        LazyColumn {
            var last: String? = null
            for (s in shortcuts) {
                if (s.appLabel != last) {
                    val header = s.appLabel
                    item(key = "h:" + s.pkg) {
                        Text(
                            header, Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp),
                            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    last = s.appLabel
                }
                item(key = s.pkg + "/" + s.cls) {
                    Column(
                        Modifier.fillMaxWidth()
                            .clickable { if (!launchShortcut(ctx, scope, s)) ctx.toast("Couldn't open ${s.title}") }
                            .padding(horizontal = 20.dp, vertical = 8.dp)
                    ) {
                        Text(s.title)
                        Text(
                            s.cls, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
