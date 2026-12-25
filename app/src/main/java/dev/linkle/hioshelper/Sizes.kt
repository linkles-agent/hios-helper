package dev.linkle.hioshelper

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Process
import android.os.storage.StorageManager

/**
 * Full app sizes (app + data + cache), like Settings shows. Needs usage access, which
 * HiOS Helper can grant itself through Shizuku; without it callers fall back to APK size.
 */
object Sizes {
    fun hasAccess(ctx: Context): Boolean = runCatching {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    /** Grants usage access via Shizuku. Returns true if access is now available. */
    suspend fun grantViaShizuku(ctx: Context): Boolean {
        if (!Shell.isReady) return false
        Shell.run("appops set ${ctx.packageName} GET_USAGE_STATS allow")
        return hasAccess(ctx)
    }

    /** Package -> total bytes. Missing entries mean "unknown" (use APK size). */
    fun full(ctx: Context, ids: Collection<String>): Map<String, Long> {
        if (!hasAccess(ctx)) return emptyMap()
        val ssm = ctx.getSystemService(StorageStatsManager::class.java) ?: return emptyMap()
        val user = Process.myUserHandle()
        val out = HashMap<String, Long>(ids.size * 2)
        for (id in ids) {
            runCatching {
                val s = ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT, id, user)
                // dataBytes already includes cacheBytes.
                out[id] = s.appBytes + s.dataBytes
            }
        }
        return out
    }
}
