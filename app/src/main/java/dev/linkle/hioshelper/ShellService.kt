package dev.linkle.hioshelper

import kotlin.system.exitProcess

/**
 * Runs inside a separate process started by Shizuku with shell (ADB) privileges.
 * Must keep a public no-arg constructor.
 */
class ShellService : IShellService.Stub() {
    override fun destroy() {
        exitProcess(0)
    }

    override fun run(cmd: String?): String {
        if (cmd.isNullOrBlank()) return "-1\nempty command"
        return try {
            val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().use { it.readText() }
            val code = p.waitFor()
            "$code\n$out"
        } catch (t: Throwable) {
            "-1\n$t"
        }
    }
}
