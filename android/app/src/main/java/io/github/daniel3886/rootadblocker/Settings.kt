package io.github.daniel3886.rootadblocker

import android.content.Context
import androidx.core.content.edit

class Settings(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    val hasRepoPath: Boolean
        get() = prefs.contains(KEY_REPO)

    var repoPath: String
        get() = prefs.getString(KEY_REPO, null) ?: DEFAULT_REPO
        set(value) = prefs.edit { putString(KEY_REPO, value.trimEnd('/')) }

    var apiPort: Int
        get() = prefs.getInt(KEY_PORT, DEFAULT_PORT)
        set(value) = prefs.edit { putInt(KEY_PORT, value) }

    var startOnBoot: Boolean
        get() = prefs.getBoolean(KEY_BOOT, true)
        set(value) = prefs.edit { putBoolean(KEY_BOOT, value) }

    fun api() = ApiClient(apiPort)

    companion object {
        private const val KEY_REPO = "repo_path"
        private const val KEY_PORT = "api_port"
        private const val KEY_BOOT = "start_on_boot"

        // The install folder the README's setup steps create in the Termux home.
        const val DEFAULT_REPO = "/data/data/com.termux/files/home/rootadblocker"
        const val DEFAULT_PORT = 8080
    }
}
