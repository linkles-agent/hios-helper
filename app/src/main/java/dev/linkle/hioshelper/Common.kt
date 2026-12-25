package dev.linkle.hioshelper

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.LruCache
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

fun Context.tryStart(intent: Intent?): Boolean {
    if (intent == null) return false
    return try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    } catch (_: Exception) {
        false
    }
}

fun appInfoIntent(pkg: String) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null))

fun Context.openShizuku() {
    if (tryStart(packageManager.getLaunchIntentForPackage(Shell.SHIZUKU_PKG))) return
    if (tryStart(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${Shell.SHIZUKU_PKG}")))) return
    tryStart(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")))
}

fun Context.isInstalled(pkg: String): Boolean =
    runCatching { packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)

private val icons = LruCache<String, ImageBitmap>(400)

@Composable
fun AppIcon(pkg: String, size: Dp) {
    val ctx = LocalContext.current
    val bmp by produceState(icons.get(pkg), pkg) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    @Suppress("DEPRECATION")
                    val ai = ctx.packageManager.getApplicationInfo(pkg, android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES)
                    ai.loadIcon(ctx.packageManager).toBitmap(96, 96).asImageBitmap()
                }.getOrNull()?.also { icons.put(pkg, it) }
            }
        }
    }
    val b = bmp
    if (b != null) Image(b, null, Modifier.size(size))
    else Box(Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
}

@Composable
fun Badge(text: String, bg: Color, fg: Color) {
    Surface(color = bg, contentColor = fg, shape = RoundedCornerShape(6.dp)) {
        Text(text, Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
    }
}

fun ratingColors(r: Rating): Pair<Color, Color> = when (r) {
    Rating.Recommended -> Color(0xFF2E7D32) to Color.White
    Rating.Advanced -> Color(0xFFF9A825) to Color.Black
    Rating.Expert -> Color(0xFFEF6C00) to Color.White
    Rating.Unsafe -> Color(0xFFC62828) to Color.White
    Rating.Unlisted -> Color(0xFF757575) to Color.White
}

@Composable
fun RatingBadge(r: Rating) {
    val (bg, fg) = ratingColors(r)
    Badge(r.label, bg, fg)
}

@Composable
fun StateBadge(s: AppState) {
    when (s) {
        AppState.Enabled -> {}
        AppState.Disabled -> Badge("Disabled", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
        AppState.Removed -> Badge("Uninstalled", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
    }
}

@Composable
fun ShizukuChip(state: Shell.State) {
    val (txt, col) = when (state) {
        Shell.State.Ready -> "Shizuku" to Color(0xFF43A047)
        Shell.State.Connecting -> "Connecting" to Color(0xFFF9A825)
        else -> "No Shizuku" to Color(0xFFE53935)
    }
    Row(
        Modifier.padding(end = 12.dp).clip(RoundedCornerShape(50))
            .clickable { DiagState.open = true }
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(col))
        Spacer(Modifier.width(6.dp))
        Text(txt, style = MaterialTheme.typography.labelMedium)
    }
}

/** Explains how to get Shizuku running. Shown until it is connected. */
@Composable
fun SetupCard(state: Shell.State) {
    if (state == Shell.State.Ready) return
    val ctx = LocalContext.current
    val installed = ctx.isInstalled(Shell.SHIZUKU_PKG)
    Card(
        Modifier.fillMaxWidth().padding(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (state) {
                Shell.State.Connecting -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Connecting to Shizuku…")
                }
                Shell.State.NeedsPermission -> {
                    Text("Allow HiOS Helper in Shizuku", fontWeight = FontWeight.Bold)
                    Text("Shizuku is running. Tap below and choose Allow.")
                    Button({ Shell.requestPermission() }) { Text("Grant permission") }
                }
                Shell.State.Denied -> {
                    Text("Shizuku permission denied", fontWeight = FontWeight.Bold)
                    Text("Open Shizuku → Authorized applications and switch HiOS Helper on.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ ctx.openShizuku() }) { Text("Open Shizuku") }
                        OutlinedButton({ Shell.requestPermission() }) { Text("Ask again") }
                    }
                }
                Shell.State.Outdated -> {
                    Text("Shizuku is too old", fontWeight = FontWeight.Bold)
                    Text("Update Shizuku to version 11 or newer.")
                    Button({ ctx.openShizuku() }) { Text("Update Shizuku") }
                }
                else -> {
                    Text("Shizuku needed for changes", fontWeight = FontWeight.Bold)
                    Text(
                        "HiOS Helper uses Shizuku to get ADB-level access without root. You can look around " +
                            "without it, but disabling apps and changing battery rules needs it.\n\n" +
                            (if (installed) "" else "1. Install Shizuku.\n") +
                            "${if (installed) "1" else "2"}. Settings → System → Developer options → turn on Wireless debugging " +
                            "(tap Build number 7 times in About phone to unlock Developer options).\n" +
                            "${if (installed) "2" else "3"}. In Shizuku, tap Pairing, then start it via Wireless debugging.\n" +
                            "Shizuku stops after a reboot; start it again the same way."
                    )
                    Button({ ctx.openShizuku() }) { Text(if (installed) "Open Shizuku" else "Get Shizuku") }
                    if (installed) Text(
                        "Shizuku says it's running but this stays red? Close HiOS Helper from Recents and open it again: " +
                            "Shizuku only hands over its connection when an app starts. Also allow Shizuku to auto-start in Phone Master.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (state == Shell.State.NeedsPermission) Text(
                "No pop-up? HiOS may be blocking it. Open Shizuku → Authorized applications and switch HiOS Helper on there.",
                style = MaterialTheme.typography.bodySmall,
            )
            if (state == Shell.State.Connecting) Text(
                "Taking long? Tap Details and send a screenshot.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton({ DiagState.open = true }, contentPadding = PaddingValues(0.dp)) { Text("Details") }
        }
    }
}

object DiagState {
    var open by mutableStateOf(false)
}

@Composable
fun DiagnosticsDialog() {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val text = remember(tick) { Shell.diagnostics(ctx) }
    LaunchedEffect(Unit) {
        while (true) { kotlinx.coroutines.delay(1500); tick++ }
    }
    AlertDialog(
        onDismissRequest = { DiagState.open = false },
        title = { Text("Shizuku details") },
        text = {
            Text(
                text,
                Modifier.verticalScroll(rememberScrollState()),
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
            )
        },
        confirmButton = {
            TextButton({
                val cm = ctx.getSystemService(ClipboardManager::class.java)
                cm.setPrimaryClip(ClipData.newPlainText("HiOS Helper diagnostics", text))
                ctx.toast("Copied")
            }) { Text("Copy") }
        },
        dismissButton = {
            Row {
                TextButton({ Shell.requestPermission(); Shell.refresh(); tick++ }) { Text("Retry") }
                TextButton({ DiagState.open = false }) { Text("Close") }
            }
        },
    )
}
