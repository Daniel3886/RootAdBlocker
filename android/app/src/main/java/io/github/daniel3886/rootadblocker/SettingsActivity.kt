package io.github.daniel3886.rootadblocker

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.daniel3886.rootadblocker.databinding.ActivitySettingsBinding
import java.io.IOException
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var settings: Settings
    private var latest: Releases.Release? = null
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        settings = Settings(this)

        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.repoInput.setText(settings.repoPath)
        binding.portInput.setText(settings.apiPort.toString())
        binding.bootSwitch.isChecked = settings.startOnBoot
        binding.bootSwitch.setOnCheckedChangeListener { _, checked -> settings.startOnBoot = checked }
        binding.checkButton.setOnClickListener { checkForUpdates() }
        binding.updateButton.setOnClickListener { update() }
        binding.migrateButton.setOnClickListener { findOldSetups() }

        checkForUpdates()
    }

    override fun onPause() {
        super.onPause()
        saveInstallFields()
    }

    private fun saveInstallFields() {
        binding.repoInput.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { settings.repoPath = it }
        val port = binding.portInput.text?.toString()?.toIntOrNull()
        if (port != null && port in 1..65535) {
            settings.apiPort = port
            binding.portLayout.error = null
        } else {
            binding.portLayout.error = getString(R.string.invalid_port)
        }
    }

    private fun checkForUpdates() {
        if (busy) return
        busy = true
        showChecking(getString(R.string.checking))
        lifecycleScope.launch {
            saveInstallFields()
            val installed = if (Backend.hasRoot()) Backend.installedRelease(this@SettingsActivity, settings.repoPath) else null
            try {
                val release = Releases.latest()
                latest = release
                if (installed == release.tag) showUpToDate(installed) else showUpdateAvailable(installed, release.tag)
            } catch (e: IOException) {
                showChecking(getString(R.string.check_failed, e.message ?: e.toString()), failed = true)
            } finally {
                busy = false
            }
        }
    }

    private fun update() {
        val release = latest ?: return
        if (busy) return
        busy = true
        binding.updateButton.isEnabled = false
        binding.updateButton.text = getString(R.string.updating, release.tag)
        lifecycleScope.launch {
            saveInstallFields()
            try {
                val jar = Releases.download(release, cacheDir)
                val result = Backend.install(this@SettingsActivity, settings.repoPath, jar.absolutePath, release.tag)
                jar.delete()
                if (result.success) {
                    showUpToDate(release.tag)
                } else {
                    showChecking(getString(R.string.update_failed, result.output), failed = true)
                }
            } catch (e: IOException) {
                showChecking(getString(R.string.update_failed, e.message ?: e.toString()), failed = true)
            } finally {
                busy = false
                binding.updateButton.isEnabled = true
                binding.updateButton.setText(R.string.update_to_latest)
            }
        }
    }

    private fun findOldSetups() {
        if (busy) return
        busy = true
        binding.migrateButton.isEnabled = false
        binding.migrateButton.setText(R.string.migrate_looking)
        lifecycleScope.launch {
            saveInstallFields()
            if (!Backend.hasRoot()) {
                resetMigrateButton()
                showMessage(R.string.migrate_failed, getString(R.string.status_no_root))
                return@launch
            }
            val folders = Backend.oldSetups(this@SettingsActivity, settings.repoPath)
            resetMigrateButton()
            when (folders.size) {
                0 -> showMessage(R.string.migrate, getString(R.string.migrate_none))

                1 -> confirmMigrate(folders.single())

                else -> MaterialAlertDialogBuilder(this@SettingsActivity)
                    .setTitle(R.string.migrate_pick)
                    .setItems(folders.map { it.substringAfterLast('/') }.toTypedArray()) { _, i -> confirmMigrate(folders[i]) }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun confirmMigrate(from: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.migrate_confirm_title, from.substringAfterLast('/')))
            .setMessage(R.string.migrate_confirm_message)
            .setPositiveButton(R.string.migrate_copy) { _, _ -> migrate(from) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun migrate(from: String) {
        if (busy) return
        busy = true
        binding.migrateButton.isEnabled = false
        binding.migrateButton.setText(R.string.migrate_running)
        lifecycleScope.launch {
            val result = try {
                Backend.migrate(this@SettingsActivity, from, settings.repoPath)
            } catch (e: IOException) {
                Backend.Result(false, e.message ?: e.toString())
            }
            resetMigrateButton()
            // The script's own lines say what was copied or kept, and why it refused.
            showMessage(if (result.success) R.string.migrate_done else R.string.migrate_failed, result.output)
            if (result.success) checkForUpdates()
        }
    }

    private fun resetMigrateButton() {
        busy = false
        binding.migrateButton.isEnabled = true
        binding.migrateButton.setText(R.string.migrate)
    }

    private fun showMessage(title: Int, message: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    private fun showUpdateAvailable(installed: String?, latestTag: String) {
        binding.updateAvailable.visibility = View.VISIBLE
        binding.upToDate.visibility = View.GONE
        binding.installedVersion.text = installed ?: getString(R.string.unknown_version)
        binding.latestVersion.text = latestTag
    }

    private fun showUpToDate(installed: String) {
        binding.updateAvailable.visibility = View.GONE
        binding.upToDate.visibility = View.VISIBLE
        binding.upToDateIcon.visibility = View.VISIBLE
        binding.upToDateTitle.setText(R.string.up_to_date)
        binding.upToDateTitle.setTextColor(ContextCompat.getColor(this, R.color.text))
        binding.upToDateDetail.text =
            getString(R.string.up_to_date_detail, installed, Times.format(System.currentTimeMillis(), "HH:mm"))
        binding.checkButton.isEnabled = true
    }

    /** The up-to-date block reused for "checking…" and errors, so the card keeps its size. */
    private fun showChecking(message: String, failed: Boolean = false) {
        binding.updateAvailable.visibility = View.GONE
        binding.upToDate.visibility = View.VISIBLE
        binding.upToDateIcon.visibility = View.GONE
        binding.upToDateTitle.text = message
        binding.upToDateTitle.setTextColor(ContextCompat.getColor(this, if (failed) R.color.red else R.color.text_muted))
        binding.upToDateDetail.text = ""
        binding.checkButton.isEnabled = failed
    }
}
