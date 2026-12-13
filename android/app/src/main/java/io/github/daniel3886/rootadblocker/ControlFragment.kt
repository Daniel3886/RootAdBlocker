package io.github.daniel3886.rootadblocker

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.snackbar.Snackbar
import io.github.daniel3886.rootadblocker.databinding.FragmentControlBinding
import java.io.IOException
import java.text.NumberFormat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class ControlFragment : Fragment() {

    private enum class State { NO_ROOT, STOPPED, STARTING, RUNNING }

    private var _binding: FragmentControlBinding? = null
    private val binding get() = _binding!!
    private lateinit var settings: Settings
    private var state = State.STOPPED
    private var busy = false

    /** Why the last Start failed, shown until the next successful start. */
    private var startError: String? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentControlBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        settings = Settings(requireContext())
        binding.swipe.setOnRefreshListener { viewLifecycleOwner.lifecycleScope.launch { refresh() } }
        binding.startStopButton.setOnClickListener {
            if (state == State.STOPPED) runAction(::start) else runAction { Backend.stop(requireContext()) }
        }
        binding.restartButton.setOnClickListener {
            runAction {
                val stopped = Backend.stop(requireContext())
                if (stopped.success) start() else stopped
            }
        }
        binding.reloadButton.setOnClickListener { reloadBlocklist() }
        binding.changeFolderButton.setOnClickListener { (activity as? MainActivity)?.openSettings() }

        // Refresh while the tab is on screen, faster while the blocker is starting.
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    refresh()
                    delay(if (state == State.STARTING) 2_000 else 5_000)
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private suspend fun start(): Backend.Result {
        val result = Backend.start(requireContext(), settings.repoPath)
        startError = if (result.success) null else result.output
        return result
    }

    private fun runAction(action: suspend () -> Backend.Result) {
        if (busy) return
        busy = true
        render()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = action()
                if (result.success) snackbar(result.output.ifBlank { "Done" })
            } finally {
                busy = false
                refresh()
            }
        }
    }

    private fun reloadBlocklist() {
        viewLifecycleOwner.lifecycleScope.launch {
            val message = try {
                getString(R.string.reloaded, NumberFormat.getInstance().format(settings.api().reloadBlocklist()))
            } catch (e: IOException) {
                e.message ?: e.toString()
            }
            snackbar(message)
            refresh()
        }
    }

    private suspend fun refresh() {
        val context = context ?: return
        if (!Backend.hasRoot()) {
            state = State.NO_ROOT
            _binding?.swipe?.isRefreshing = false
            render()
            return
        }
        val api = settings.api()
        val stats = try {
            api.stats()
        } catch (e: IOException) {
            null
        }
        state = when {
            stats != null -> State.RUNNING
            Backend.isProcessRunning(context) -> State.STARTING
            else -> State.STOPPED
        }
        val blockedQueries = if (stats != null) {
            try {
                ActivityLog.fromQueries(api.logs())
            } catch (e: IOException) {
                emptyList()
            }
        } else {
            emptyList()
        }
        val events = ActivityLog.merge(ActivityLog.fromLog(Backend.log(context, settings.repoPath)), blockedQueries)

        val b = _binding ?: return
        b.swipe.isRefreshing = false
        val numbers = NumberFormat.getInstance()
        b.statTotal.text = stats?.let { numbers.format(it.totalQueries) } ?: getString(R.string.no_value)
        b.statBlocked.text = stats?.let { numbers.format(it.blocked) } ?: getString(R.string.no_value)
        b.statBlockedShare.text = stats?.takeIf { it.totalQueries > 0 }?.let {
            getString(R.string.stat_blocked_share, NumberFormat.getPercentInstance().format(it.blocked.toDouble() / it.totalQueries))
        }.orEmpty()
        b.statBlocklist.text = stats?.let { numbers.format(it.blocklistSize) } ?: getString(R.string.no_value)
        b.folderPath.text = settings.repoPath
        b.logText.text = ActivityLog.render(events).ifBlank { getString(R.string.no_activity) }
        render()
    }

    private fun render() {
        val b = _binding ?: return
        val context = requireContext()
        val (label, color, detail) = when (state) {
            State.RUNNING -> Triple(R.string.status_running, R.color.green, R.string.detail_running)
            State.STARTING -> Triple(R.string.status_starting, R.color.amber, R.string.detail_starting)
            State.STOPPED -> Triple(R.string.status_stopped, R.color.red, R.string.detail_stopped)
            State.NO_ROOT -> Triple(R.string.status_no_root, R.color.red, R.string.detail_no_root)
        }
        b.statusText.setText(label)
        b.statusText.setTextColor(ContextCompat.getColor(context, color))
        b.statusDetail.setText(detail)
        b.statusIcon.setImageResource(if (state == State.RUNNING) R.drawable.ic_shield_check else R.drawable.ic_shield_off)
        b.statusIcon.setColorFilter(ContextCompat.getColor(context, color))
        b.statusIcon.setBackgroundResource(
            when (state) {
                State.RUNNING -> R.drawable.bg_status_green
                State.STARTING -> R.drawable.bg_status_amber
                else -> R.drawable.bg_status_red
            },
        )

        val stopped = state == State.STOPPED || state == State.NO_ROOT
        b.errorBox.visibility = if (state == State.STOPPED && startError != null) View.VISIBLE else View.GONE
        b.errorText.text = startError
        b.startStopButton.setText(if (stopped) R.string.start else R.string.stop)
        b.startStopButton.backgroundTintList =
            ContextCompat.getColorStateList(context, if (stopped) R.color.green_strong else R.color.red_strong)
        val canAct = !busy && state != State.NO_ROOT
        b.startStopButton.isEnabled = canAct
        b.restartButton.visibility = if (stopped) View.GONE else View.VISIBLE
        b.restartButton.isEnabled = canAct
        b.reloadButton.isEnabled = state == State.RUNNING
        b.blocklistCard.visibility = if (stopped) View.GONE else View.VISIBLE
        b.folderCard.visibility = if (stopped) View.VISIBLE else View.GONE
    }

    private fun snackbar(message: String) {
        _binding?.let { Snackbar.make(it.root, message, Snackbar.LENGTH_LONG).show() }
    }
}
