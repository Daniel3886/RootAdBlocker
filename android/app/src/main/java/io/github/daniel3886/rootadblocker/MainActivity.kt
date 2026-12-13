package io.github.daniel3886.rootadblocker

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import io.github.daniel3886.rootadblocker.databinding.ActivityMainBinding
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.inflateMenu(R.menu.main)
        binding.toolbar.setOnMenuItemClickListener {
            openSettings()
            true
        }
        binding.bottomNav.setOnItemSelectedListener { item ->
            show(item.itemId)
            true
        }

        if (savedInstanceState == null) {
            show(R.id.nav_control)
            // Hold the launch screen until the root prompt is answered, so the
            // first screen the user sees already knows whether it has root.
            lifecycleScope.launch {
                val settings = Settings(this@MainActivity)
                if (Backend.hasRoot() && !settings.hasRepoPath) {
                    Backend.detectRepos(this@MainActivity).singleOrNull()?.let { settings.repoPath = it }
                }
                binding.launchScreen.visibility = View.GONE
            }
        } else {
            binding.launchScreen.visibility = View.GONE
        }
    }

    fun selectTab(itemId: Int) {
        binding.bottomNav.selectedItemId = itemId
    }

    fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    private fun show(itemId: Int) {
        val fragment: Fragment = when (itemId) {
            R.id.nav_queries -> QueriesFragment()
            R.id.nav_rules -> RulesFragment()
            else -> ControlFragment()
        }
        supportFragmentManager.beginTransaction().replace(R.id.container, fragment).commit()
    }
}
