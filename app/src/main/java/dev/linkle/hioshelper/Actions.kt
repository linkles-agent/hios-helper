package dev.linkle.hioshelper

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Debloat operations. Every one is reversible and logged in [History]. */
object Actions {
    enum class Op(val verb: String, val ing: String) {
        Disable("Disable", "Disabling"),
        Uninstall("Uninstall", "Uninstalling"),
        Enable("Enable", "Enabling"),
        Restore("Restore", "Restoring"),
    }

    data class Outcome(val pkg: String, val label: String, val ok: Boolean, val message: String)

    /** Which packages of [pkgs] the op actually applies to. */
    fun applicable(op: Op, pkgs: Collection<Pkg>): List<Pkg> = pkgs.filter {
        when (op) {
            Op.Disable -> it.state == AppState.Enabled && it.protectedReason == null
            Op.Uninstall -> it.state != AppState.Removed && it.protectedReason == null
            Op.Enable -> it.state == AppState.Disabled
            Op.Restore -> it.state != AppState.Enabled
        }
    }

    suspend fun perform(ctx: Context, op: Op, pkgs: List<Pkg>, progress: (Int, Pkg) -> Unit): List<Outcome> {
        val out = ArrayList<Outcome>()
        val u = Packages.userId()
        for ((i, p) in pkgs.withIndex()) {
            withContext(Dispatchers.Main) { progress(i, p) }
            if (!Parsers.isValidPackage(p.id)) {
                out += Outcome(p.id, p.label, false, "Invalid package name"); continue
            }
            if (p.protectedReason != null && (op == Op.Disable || op == Op.Uninstall)) {
                out += Outcome(p.id, p.label, false, p.protectedReason); continue
            }
            val r = when (op) {
                Op.Disable -> Shell.run("pm disable-user --user $u ${p.id}")
                Op.Uninstall -> Shell.run("pm uninstall -k --user $u ${p.id}")
                Op.Enable -> Shell.run("pm enable --user $u ${p.id}")
                Op.Restore -> {
                    val state = withContext(Dispatchers.IO) { Packages.stateOf(ctx, p.id) }
                    val a = if (state == AppState.Removed) Shell.run("cmd package install-existing --user $u ${p.id}") else null
                    val b = Shell.run("pm enable --user $u ${p.id}")
                    ShellResult(b.code, listOfNotNull(a?.out, b.out).joinToString("\n"))
                }
            }
            // Trust the real package state, not the command's exit code.
            val now = withContext(Dispatchers.IO) { Packages.stateOf(ctx, p.id) }
            val ok = when (op) {
                Op.Disable -> now == AppState.Disabled
                Op.Uninstall -> now == AppState.Removed
                Op.Enable, Op.Restore -> now == AppState.Enabled
            }
            val action = when (op) {
                Op.Disable -> Action.Disable
                Op.Uninstall -> Action.Uninstall
                Op.Enable -> Action.Enable
                Op.Restore -> Action.Restore
            }
            val msg = r.out.ifBlank { if (ok) "Done" else "No output (exit ${r.code})" }
            History.add(HistoryEntry(System.currentTimeMillis(), p.id, p.label, action, ok, msg))
            out += Outcome(p.id, p.label, ok, msg)
        }
        return out
    }

    fun summary(op: Op, res: List<Outcome>): String {
        val ok = res.count { it.ok }
        val bad = res.size - ok
        val past = when (op) {
            Op.Disable -> "Disabled"; Op.Uninstall -> "Uninstalled"; Op.Enable -> "Enabled"; Op.Restore -> "Restored"
        }
        return if (bad == 0) "$past $ok app${if (ok == 1) "" else "s"}"
        else "$past $ok, failed $bad: ${res.first { !it.ok }.let { "${it.label} – ${it.message.lineSequence().firstOrNull()?.take(120)}" }}"
    }

    /** ADB commands that recreate the current debloat on another phone or after a reset. */
    fun adbScript(pkgs: List<Pkg>): String = buildString {
        appendLine("# HiOS Helper debloat list")
        appendLine("# Run from a PC with adb, or paste the commands (without \"adb shell\") into a Shizuku terminal.")
        for (p in pkgs.sortedBy { it.id }) {
            when (p.state) {
                AppState.Disabled -> appendLine("adb shell pm disable-user --user 0 ${p.id}   # ${p.label}")
                AppState.Removed -> appendLine("adb shell pm uninstall -k --user 0 ${p.id}   # ${p.label}")
                AppState.Enabled -> {}
            }
        }
    }
}
