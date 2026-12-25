package dev.linkle.hioshelper

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class Action(val label: String) {
    Disable("Disabled"),
    Enable("Enabled"),
    Uninstall("Uninstalled"),
    Restore("Restored"),
    KeepAlive("Kept alive"),
    RevertKeepAlive("Keep-alive undone"),
}

data class HistoryEntry(
    val time: Long,
    val pkg: String,
    val label: String,
    val action: Action,
    val ok: Boolean,
    val output: String,
)

/** Log of every change HiOS Helper made, so it can be undone. Stored as JSON in app storage. */
object History {
    private const val MAX = 2000
    private val _entries = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val entries: StateFlow<List<HistoryEntry>> = _entries
    private var file: File? = null

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "history.json")
        _entries.value = load()
    }

    @Synchronized
    fun add(e: HistoryEntry) {
        _entries.value = (listOf(e) + _entries.value).take(MAX)
        save()
    }

    @Synchronized
    fun clear() {
        _entries.value = emptyList()
        save()
    }

    /** Packages HiOS Helper has disabled or uninstalled at some point. */
    fun touchedPackages(): Map<String, String> =
        _entries.value.filter { it.ok && (it.action == Action.Disable || it.action == Action.Uninstall) }
            .associate { it.pkg to it.label }

    private fun load(): List<HistoryEntry> = runCatching {
        val f = file ?: return emptyList()
        if (!f.exists()) return emptyList()
        val a = JSONArray(f.readText())
        (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            val action = runCatching { Action.valueOf(o.getString("a")) }.getOrNull() ?: return@mapNotNull null
            HistoryEntry(o.getLong("t"), o.getString("p"), o.optString("l"), action, o.optBoolean("ok"), o.optString("o"))
        }
    }.getOrDefault(emptyList())

    private fun save() {
        val f = file ?: return
        val a = JSONArray()
        for (e in _entries.value) {
            a.put(JSONObject().put("t", e.time).put("p", e.pkg).put("l", e.label).put("a", e.action.name)
                .put("ok", e.ok).put("o", e.output.take(2000)))
        }
        runCatching {
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(a.toString())
            tmp.renameTo(f)
        }
    }
}
