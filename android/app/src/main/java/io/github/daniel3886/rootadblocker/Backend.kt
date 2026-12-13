package io.github.daniel3886.rootadblocker

import android.content.Context
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Starts and stops the backend through a root shell. The shell functions live
 * in assets/backend.sh; see that file for what each one does.
 */
object Backend {

    data class Result(val success: Boolean, val output: String)

    suspend fun hasRoot(): Boolean = withContext(Dispatchers.IO) {
        Shell.getShell().isRoot
    }

    suspend fun isProcessRunning(context: Context): Boolean =
        run(context, "rab_status").output.trim() == "running"

    suspend fun start(context: Context, repo: String): Result =
        run(context, "rab_start ${quote(repo)}")

    suspend fun stop(context: Context): Result = run(context, "rab_stop")

    suspend fun log(context: Context, repo: String, lines: Int = 200): String =
        run(context, "rab_log ${quote(repo)} $lines").output

    /** The release tag Update last installed, or null for a jar built by hand. */
    suspend fun installedRelease(context: Context, repo: String): String? =
        run(context, "rab_installed ${quote(repo)}").output.trim().ifEmpty { null }

    suspend fun install(context: Context, repo: String, jar: String, tag: String): Result =
        run(context, "rab_install ${quote(repo)} ${quote(jar)} ${quote(tag)}")

    suspend fun detectRepos(context: Context): List<String> =
        run(context, "rab_detect").output.lines().filter { it.isNotBlank() }

    private suspend fun run(context: Context, call: String): Result = withContext(Dispatchers.IO) {
        if (!Shell.getShell().isRoot) {
            return@withContext Result(false, "Root access was denied.")
        }
        val result = context.assets.open("backend.sh").use { script ->
            // A subshell keeps cd, exports and any early return out of the
            // shared root shell.
            Shell.cmd(script).add("( $call ) 2>&1").exec()
        }
        Result(result.isSuccess, result.out.joinToString("\n"))
    }

    /** Single-quotes a value for sh, so paths with spaces or quotes stay one argument. */
    private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"
}
