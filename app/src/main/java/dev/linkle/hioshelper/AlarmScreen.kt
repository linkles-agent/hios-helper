package dev.linkle.hioshelper

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

/** Current time, ticking every second while on screen. */
@Composable
private fun rememberNow(): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1000 - value % 1000)
        }
    }
    return now
}

/** The preset grid. Used both in the pop-up panel and the Alarm tab. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickAlarmPanel(onSet: (QuickAlarm.Result) -> Unit, onSettings: (() -> Unit)?) {
    val ctx = LocalContext.current
    val cfg = remember { QuickAlarm.load(ctx) }
    val now = rememberNow()
    var custom by remember { mutableFloatStateOf(9f) } // slider positions 1..48, each worth 5 min
    val customMin = (custom.toInt().coerceIn(1, 48)) * 5
    fun at(m: Int) = QuickAlarm.formatTime(ctx, QuickAlarm.target(m, cfg.roundTo5, now))

    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Alarm in…", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Now ${QuickAlarm.formatTime(ctx, Calendar.getInstance().apply { timeInMillis = now })}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (onSettings != null) IconButton(onSettings) { Icon(Icons.Filled.Settings, "Quick alarm settings") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (m in cfg.presets) {
                ElevatedCard(onClick = { onSet(QuickAlarm.set(ctx, m, cfg)) }) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("+${Parsers.durationLabel(m)}", fontWeight = FontWeight.Bold)
                        Text(at(m), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        if (cfg.sleepCycles) {
            Text("Sleep cycles (15 min to fall asleep + 90 min each)", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (n in 1..6) {
                    val m = QuickAlarm.cycleMinutes(n)
                    AssistChip(onClick = { onSet(QuickAlarm.set(ctx, m, cfg)) }, label = { Text("$n × · ${at(m)}") })
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Slider(custom, { custom = it }, Modifier.weight(1f), valueRange = 1f..48f, steps = 46)
            Spacer(Modifier.width(8.dp))
            Button({ onSet(QuickAlarm.set(ctx, customMin, cfg)) }) {
                Text("+${Parsers.durationLabel(customMin)} · ${at(customMin)}")
            }
        }
    }
}

@Composable
fun AlarmScreen(snack: SnackbarHostState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var cfg by remember { mutableStateOf(QuickAlarm.load(ctx)) }
    var presetText by remember { mutableStateOf(cfg.presets.joinToString(", ") { Parsers.presetToken(it) }) }
    var labelText by remember { mutableStateOf(cfg.label) }
    var panelKey by remember { mutableIntStateOf(0) }

    fun update(c: QuickAlarm.Config) {
        cfg = c
        QuickAlarm.save(ctx, c)
        panelKey++
    }
    fun commitPresets() {
        val p = Parsers.parsePresets(presetText)
        if (p.isEmpty()) {
            scope.launch { snack.showSnackbar("Couldn't read those presets; keeping the old ones") }
            presetText = cfg.presets.joinToString(", ") { Parsers.presetToken(it) }
        } else if (p != cfg.presets) {
            update(cfg.copy(presets = p))
            presetText = p.joinToString(", ") { Parsers.presetToken(it) }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        @Suppress("DEPRECATION")
        val uri: Uri? = res.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        val c = when {
            uri == null -> cfg.copy(ringtone = QuickAlarm.SILENT, ringtoneTitle = "Silent")
            uri == Settings.System.DEFAULT_ALARM_ALERT_URI -> cfg.copy(ringtone = null, ringtoneTitle = null)
            else -> cfg.copy(
                ringtone = uri.toString(),
                ringtoneTitle = runCatching { RingtoneManager.getRingtone(ctx, uri)?.getTitle(ctx) }.getOrNull() ?: "Custom",
            )
        }
        update(c)
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(Modifier.fillMaxWidth()) {
            androidx.compose.runtime.key(panelKey) {
                QuickAlarmPanel(onSet = { r -> scope.launch { snack.showSnackbar(r.message) } }, onSettings = null)
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Open it quickly", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Add the Quick alarm tile to your Quick Settings: pull down, tap it, pick a time. " +
                        "Long-pressing the HiOS Helper icon also offers your first three presets.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ QuickAlarm.requestTile(ctx) { msg -> scope.launch { snack.showSnackbar(msg) } } }) { Text("Add tile") }
                    OutlinedButton({
                        if (!ctx.tryStart(QuickAlarm.showAlarmsIntent())) ctx.toast("Couldn't open the Clock app")
                    }) { Text("Clock alarms") }
                }
                val last = QuickAlarm.last(ctx)
                if (last > System.currentTimeMillis()) {
                    Text(
                        "Last quick alarm: ${QuickAlarm.formatTime(ctx, Calendar.getInstance().apply { timeInMillis = last })}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Defaults", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = presetText,
                    onValueChange = { presetText = it },
                    label = { Text("Presets") },
                    supportingText = { Text("Minutes, comma-separated. 1h or 1h30 work too.") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { commitPresets() }),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused) commitPresets() },
                )
                OutlinedTextField(
                    value = labelText,
                    onValueChange = { labelText = it },
                    label = { Text("Alarm label") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { update(cfg.copy(label = labelText.trim())) }),
                    modifier = Modifier.fillMaxWidth().onFocusChanged {
                        if (!it.isFocused && labelText.trim() != cfg.label) update(cfg.copy(label = labelText.trim()))
                    },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Sound", style = MaterialTheme.typography.titleSmall)
                        Text(cfg.ringtoneTitle ?: "Clock app default", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton({
                        val i = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, Settings.System.DEFAULT_ALARM_ALERT_URI)
                            .putExtra(
                                RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,
                                when (cfg.ringtone) {
                                    null -> Settings.System.DEFAULT_ALARM_ALERT_URI
                                    QuickAlarm.SILENT -> null
                                    else -> Uri.parse(cfg.ringtone)
                                },
                            )
                        runCatching { picker.launch(i) }.onFailure { ctx.toast("No sound picker on this phone") }
                    }) { Text("Change") }
                }
                Toggle("Vibrate", null, cfg.vibrate) { update(cfg.copy(vibrate = it)) }
                Toggle(
                    "Set without opening the Clock app", "Off: the Clock app opens so you can check the alarm.",
                    cfg.skipUi,
                ) { update(cfg.copy(skipUi = it)) }
                Toggle("Round up to 5 minutes", "e.g. 01:47 becomes 01:50.", cfg.roundTo5) { update(cfg.copy(roundTo5 = it)) }
                Toggle(
                    "Show sleep-cycle times", "Wake-up times for 1–6 sleep cycles of 90 min, plus 15 min to fall asleep.",
                    cfg.sleepCycles,
                ) { update(cfg.copy(sleepCycles = it)) }
                Text(
                    "Alarms are set in your phone's Clock app as one-time alarms, to the minute. Whether the label, sound " +
                        "and vibration are used depends on the Clock app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Toggle(title: String, body: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (body != null) Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChange)
    }
}
