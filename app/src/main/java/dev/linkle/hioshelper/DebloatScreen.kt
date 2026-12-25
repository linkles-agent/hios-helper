package dev.linkle.hioshelper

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Scope(val label: String) {
    Hios("HiOS apps"),
    Listed("All known"),
    System("System"),
    User("User apps"),
    Off("Turned off"),
}

private fun Pkg.matches(scope: Scope, ratings: Set<Rating>, q: String): Boolean {
    val scopeOk = when (scope) {
        Scope.Hios -> hios
        Scope.Listed -> uad != null
        Scope.System -> system
        Scope.User -> !system
        Scope.Off -> state != AppState.Enabled
    }
    return scopeOk && rating in ratings &&
        (q.isBlank() || label.contains(q, true) || id.contains(q, true))
}

enum class SortBy(val label: String, val defaultDesc: Boolean) {
    Rating("Safety rating", false),
    Name("Name", false),
    Size("Size", true),
    Updated("Last updated", true),
    Package("Package name", false),
}

fun sortComparator(by: SortBy, sizes: Map<String, Long>): Comparator<Pkg> = when (by) {
    SortBy.Rating -> compareBy<Pkg>({ it.rating.ordinal }, { it.label.lowercase() })
    SortBy.Name -> compareBy<Pkg>({ it.label.lowercase() }, { it.id })
    SortBy.Size -> compareBy<Pkg>({ sizes[it.id] ?: it.apkBytes }, { it.label.lowercase() })
    SortBy.Updated -> compareBy<Pkg>({ it.updated }, { it.label.lowercase() })
    SortBy.Package -> compareBy<Pkg> { it.id }
}

fun ratingHint(r: Rating): String = when (r) {
    Rating.Recommended -> "Safe: removing it shouldn't break anything important."
    Rating.Advanced -> "Advanced: may remove a feature you use. Read the description first."
    Rating.Expert -> "Expert: can break important features. Only if you know what it does."
    Rating.Unsafe -> "Unsafe: can break the phone, even cause a boot loop that needs a factory reset."
    Rating.Unlisted -> "Unknown: not in the debloat list. Look it up before touching it."
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebloatScreen(shell: Shell.State, snack: SnackbarHostState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var all by remember { mutableStateOf<List<Pkg>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) { all = withContext(Dispatchers.IO) { Packages.scan(ctx) } }

    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(Scope.Hios) }
    var ratings by remember { mutableStateOf(Rating.entries.toSet()) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var detail by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<Pair<Actions.Op, List<Pkg>>?>(null) }
    var progress by remember { mutableStateOf<String?>(null) }

    val uiPrefs = remember { ctx.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE) }
    var sortBy by remember {
        mutableStateOf(runCatching { SortBy.valueOf(uiPrefs.getString("debloat_sort", null) ?: "") }.getOrDefault(SortBy.Rating))
    }
    var sortDesc by remember { mutableStateOf(uiPrefs.getBoolean("debloat_desc", false)) }
    var sortMenu by remember { mutableStateOf(false) }
    var sizes by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var sizeAccess by remember { mutableStateOf(Sizes.hasAccess(ctx)) }

    val list = all
    // Full sizes need usage access; Shizuku can grant it silently.
    LaunchedEffect(list, shell, sizeAccess) {
        if (list == null) return@LaunchedEffect
        if (!sizeAccess && shell == Shell.State.Ready) sizeAccess = Sizes.grantViaShizuku(ctx)
        if (sizeAccess) sizes = withContext(Dispatchers.IO) { Sizes.full(ctx, list.map { it.id }) }
    }
    val shown = remember(list, query, filter, ratings, sortBy, sortDesc, sizes) {
        val c = sortComparator(sortBy, sizes)
        list?.filter { it.matches(filter, ratings, query) }?.sortedWith(if (sortDesc) c.reversed() else c) ?: emptyList()
    }
    fun setSort(by: SortBy, desc: Boolean) {
        sortBy = by; sortDesc = desc
        uiPrefs.edit().putString("debloat_sort", by.name).putBoolean("debloat_desc", desc).apply()
    }
    val ready = shell == Shell.State.Ready

    fun run(op: Actions.Op, pkgs: List<Pkg>) {
        if (pkgs.isEmpty()) return
        scope.launch {
            progress = "${op.ing}…"
            val res = Actions.perform(ctx, op, pkgs) { i, p -> progress = "${op.ing} ${i + 1}/${pkgs.size}: ${p.label}" }
            val updated = withContext(Dispatchers.IO) { pkgs.mapNotNull { Packages.one(ctx, it.id) }.associateBy { it.id } }
            all = all?.map { updated[it.id] ?: it }
            selected = emptySet()
            progress = null
            snack.showSnackbar(Actions.summary(op, res))
        }
    }

    fun request(op: Actions.Op, pkgs: List<Pkg>) {
        val ok = Actions.applicable(op, pkgs)
        if (ok.isEmpty()) {
            scope.launch { snack.showSnackbar("Nothing in the selection can be ${op.verb.lowercase()}d") }
            return
        }
        if (op == Actions.Op.Enable || op == Actions.Op.Restore) run(op, ok) else pending = op to ok
    }

    Column(Modifier.fillMaxSize()) {
        SetupCard(shell)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            placeholder = { Text("Search apps or package names") },
            singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Filled.Clear, "Clear") }
            },
        )
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(Scope.entries) { s ->
                FilterChip(filter == s, { filter = s; selected = emptySet() }, { Text(s.label) })
            }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(Rating.entries) { r ->
                FilterChip(r in ratings, { ratings = if (r in ratings) ratings - r else ratings + r }, { Text(r.label) })
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (list == null) "Loading apps…" else "${shown.size} apps",
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
            )
            Box {
                TextButton({ sortMenu = true }) { Text(sortBy.label) }
                DropdownMenu(sortMenu, { sortMenu = false }) {
                    for (s in SortBy.entries) {
                        DropdownMenuItem(
                            text = { Text(s.label + if (s == sortBy) "  ✓" else "") },
                            onClick = { sortMenu = false; setSort(s, if (s == sortBy) sortDesc else s.defaultDesc) },
                        )
                    }
                }
            }
            TextButton({ setSort(sortBy, !sortDesc) }) { Text(if (sortDesc) "↓" else "↑") }
            TextButton({
                selected = shown.filter { it.rating == Rating.Recommended && it.state == AppState.Enabled && it.protectedReason == null }
                    .map { it.id }.toSet()
            }) { Text("Select safe") }
            IconButton({ all = null; sizeAccess = Sizes.hasAccess(ctx); reload++ }) { Icon(Icons.Filled.Refresh, "Reload") }
        }
        if (sortBy == SortBy.Size && !sizeAccess && list != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Showing APK sizes only. Full sizes (with data) need usage access.",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton({
                    if (!ctx.tryStart(android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS))) {
                        ctx.toast("Can't open usage access settings")
                    }
                }) { Text("Allow") }
            }
        }
        progress?.let {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 12.dp))
            Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
        }
        if (list == null) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            LazyColumn(Modifier.weight(1f)) {
                items(shown, key = { it.id }) { p ->
                    PkgRow(
                        p = p,
                        size = sizes[p.id] ?: p.apkBytes,
                        checked = p.id in selected,
                        onCheck = { c -> selected = if (c) selected + p.id else selected - p.id },
                        onClick = { detail = p.id },
                    )
                }
                if (shown.isEmpty()) item {
                    Text("Nothing matches these filters.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (selected.isNotEmpty()) {
            val sel = list.orEmpty().filter { it.id in selected }
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${sel.size} selected", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                        TextButton({ selected = emptySet() }) { Text("Clear") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ request(Actions.Op.Restore, sel) }, enabled = ready) { Text("Restore") }
                        OutlinedButton({ request(Actions.Op.Uninstall, sel) }, enabled = ready) { Text("Uninstall") }
                        Button({ request(Actions.Op.Disable, sel) }, enabled = ready) { Text("Disable") }
                    }
                }
            }
        }
    }

    val dp = detail?.let { id -> all?.firstOrNull { it.id == id } }
    if (dp != null) {
        ModalBottomSheet(onDismissRequest = { detail = null }) {
            PkgDetail(dp, ready) { op -> detail = null; request(op, listOf(dp)) }
        }
    }

    pending?.let { (op, pkgs) ->
        val destructive = op == Actions.Op.Disable || op == Actions.Op.Uninstall
        val risky = pkgs.filter { it.rating == Rating.Expert || it.rating == Rating.Unsafe || it.rating == Rating.Unlisted }
        val unsafe = pkgs.any { it.rating == Rating.Unsafe }
        var ack by remember(pending) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("${op.verb} ${pkgs.size} app${if (pkgs.size == 1) "" else "s"}?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        pkgs.take(12).joinToString("\n") { "• ${it.label}" } +
                            if (pkgs.size > 12) "\n…and ${pkgs.size - 12} more" else ""
                    )
                    if (op == Actions.Op.Disable) Text("Disabled apps stay on the phone but can't run. You can turn them back on any time from here or the History tab.")
                    if (op == Actions.Op.Uninstall) Text("Removes the app for your user only; the system copy stays, so Restore can bring it back. Its data and updates are deleted.")
                    if (destructive && risky.isNotEmpty()) Text(
                        "⚠ ${risky.size} of these are rated Expert, Unsafe or Unknown: " +
                            risky.take(5).joinToString { it.label } + if (risky.size > 5) "…" else "",
                        color = MaterialTheme.colorScheme.error,
                    )
                    if (destructive && unsafe) Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(ack, { ack = it })
                        Text("I understand this can break my phone and may need a factory reset.")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { pending = null; run(op, pkgs) },
                    enabled = !(destructive && unsafe) || ack,
                ) { Text(op.verb) }
            },
            dismissButton = { TextButton({ pending = null }) { Text("Cancel") } },
        )
    }
}

@Composable
fun PkgRow(p: Pkg, size: Long, checked: Boolean, onCheck: (Boolean) -> Unit, onClick: () -> Unit) {
    val ctx = LocalContext.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 4.dp, end = 12.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheck, enabled = p.protectedReason == null)
        AppIcon(p.id, 36.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(p.label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Text(
                if (size > 0) "${android.text.format.Formatter.formatShortFileSize(ctx, size)} · ${p.id}" else p.id,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(6.dp))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            RatingBadge(p.rating)
            StateBadge(p.state)
        }
    }
}

@Composable
fun PkgDetail(p: Pkg, ready: Boolean, onOp: (Actions.Op) -> Unit) {
    val ctx = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(p.id, 48.dp)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(p.label, style = MaterialTheme.typography.titleLarge)
                Text(p.id, style = MaterialTheme.typography.bodySmall, color = muted)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RatingBadge(p.rating)
            StateBadge(p.state)
            Badge(if (p.system) "System" else "User", MaterialTheme.colorScheme.surfaceVariant, muted)
            p.uad?.let { Badge(it.list, MaterialTheme.colorScheme.surfaceVariant, muted) }
        }
        Text(ratingHint(p.rating), style = MaterialTheme.typography.bodySmall, color = muted)
        p.protectedReason?.let { Text("Protected: $it", color = MaterialTheme.colorScheme.error) }
        Text(
            p.uad?.description?.takeIf { it.isNotBlank() }
                ?: "This app isn't in the debloat list, so there's no info on what it does.",
            style = MaterialTheme.typography.bodyMedium,
        )
        p.uad?.neededBy?.takeIf { it.isNotEmpty() }?.let {
            Text("Needed by: ${it.joinToString()}", style = MaterialTheme.typography.bodySmall)
        }
        p.uad?.dependencies?.takeIf { it.isNotEmpty() }?.let {
            Text("Related: ${it.joinToString()}", style = MaterialTheme.typography.bodySmall)
        }
        if (!ready) Text("Start Shizuku to make changes.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        val canRemove = p.protectedReason == null
        when (p.state) {
            AppState.Enabled -> if (canRemove) {
                Button({ onOp(Actions.Op.Disable) }, Modifier.fillMaxWidth(), enabled = ready) { Text("Disable") }
                OutlinedButton({ onOp(Actions.Op.Uninstall) }, Modifier.fillMaxWidth(), enabled = ready) { Text("Uninstall for this user") }
            }
            AppState.Disabled -> {
                Button({ onOp(Actions.Op.Enable) }, Modifier.fillMaxWidth(), enabled = ready) { Text("Enable again") }
                if (canRemove) OutlinedButton({ onOp(Actions.Op.Uninstall) }, Modifier.fillMaxWidth(), enabled = ready) { Text("Uninstall for this user") }
            }
            AppState.Removed ->
                Button({ onOp(Actions.Op.Restore) }, Modifier.fillMaxWidth(), enabled = ready) { Text("Restore") }
        }
        if (p.state != AppState.Removed) {
            TextButton({ if (!ctx.tryStart(appInfoIntent(p.id))) ctx.toast("Can't open app info") }) { Text("Open app info") }
        }
    }
}
