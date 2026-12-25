package io.github.daniel3886.rootadblocker

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.text.inSpans
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.snackbar.Snackbar
import io.github.daniel3886.rootadblocker.databinding.FragmentQueriesBinding
import io.github.daniel3886.rootadblocker.databinding.ItemQueryBinding
import io.github.daniel3886.rootadblocker.databinding.SheetQueryBinding
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The last 100 DNS queries. Tap one to allow, block or copy its domain. */
class QueriesFragment : Fragment() {

    private var _binding: FragmentQueriesBinding? = null
    private val binding get() = _binding!!
    private lateinit var settings: Settings
    private var entries: List<ApiClient.QueryEntry>? = null
    private val adapter = Adapter(::showActions)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentQueriesBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        settings = Settings(requireContext())
        binding.list.layoutManager = LinearLayoutManager(requireContext())
        binding.list.addItemDecoration(DividerItemDecoration(requireContext(), DividerItemDecoration.VERTICAL))
        binding.list.adapter = adapter
        binding.swipe.setOnRefreshListener { viewLifecycleOwner.lifecycleScope.launch { refresh() } }
        binding.filters.setOnCheckedStateChangeListener { _, _ -> render() }
        binding.addButton.setOnClickListener { (activity as? MainActivity)?.selectTab(R.id.nav_rules) }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    refresh()
                    delay(10_000)
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private suspend fun refresh() {
        entries = try {
            settings.api().logs()
        } catch (e: IOException) {
            null
        }
        _binding?.swipe?.isRefreshing = false
        render()
    }

    private fun render() {
        val b = _binding ?: return
        val shown = entries.orEmpty().filter {
            when (b.filters.checkedChipId) {
                R.id.filterBlocked -> it.blocked
                R.id.filterAllowed -> !it.blocked
                else -> true
            }
        }
        adapter.submit(shown)
        b.emptyText.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        b.emptyText.setText(if (entries == null) R.string.unreachable else R.string.queries_empty)
    }

    private fun showActions(entry: ApiClient.QueryEntry) {
        val context = requireContext()
        val dialog = BottomSheetDialog(context)
        val sheet = SheetQueryBinding.inflate(layoutInflater)
        sheet.domain.text = entry.domain
        sheet.detail.text = getString(
            R.string.query_detail,
            getString(if (entry.blocked) R.string.blocked else R.string.allowed),
            entry.clientIp,
            Times.format(Times.parseMillis(entry.timestamp), "HH:mm:ss"),
        )
        sheet.allowAction.setOnClickListener {
            dialog.dismiss()
            addRule(entry.domain, block = false)
        }
        sheet.blockAction.setOnClickListener {
            dialog.dismiss()
            addRule(entry.domain, block = true)
        }
        sheet.copyAction.setOnClickListener {
            dialog.dismiss()
            context.getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText(entry.domain, entry.domain))
            snackbar(getString(R.string.copied, entry.domain))
        }
        sheet.cancelAction.setOnClickListener { dialog.dismiss() }
        dialog.setContentView(sheet.root)
        dialog.show()
    }

    private fun addRule(domain: String, block: Boolean) {
        viewLifecycleOwner.lifecycleScope.launch {
            val message = try {
                val rule = settings.api().addRule(domain, block)
                getString(R.string.rule_added, rule.domain, getString(if (rule.isBlock) R.string.blocked else R.string.allowed))
            } catch (e: IOException) {
                e.message ?: e.toString()
            }
            snackbar(message)
        }
    }

    private fun snackbar(message: String) {
        _binding?.let { Snackbar.make(it.root, message, Snackbar.LENGTH_LONG).show() }
    }

    private class Adapter(private val onClick: (ApiClient.QueryEntry) -> Unit) : RecyclerView.Adapter<Adapter.Holder>() {

        class Holder(val binding: ItemQueryBinding) : RecyclerView.ViewHolder(binding.root)

        private var items: List<ApiClient.QueryEntry> = emptyList()

        @SuppressLint("NotifyDataSetChanged")
        fun submit(newItems: List<ApiClient.QueryEntry>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ItemQueryBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val entry = items[position]
            val b = holder.binding
            val context = b.root.context
            b.domain.text = entry.domain
            b.dot.setBackgroundResource(if (entry.blocked) R.drawable.bg_dot_red else R.drawable.bg_dot_green)
            val status = context.getString(if (entry.blocked) R.string.blocked else R.string.allowed)
            val rest = listOf(entry.clientIp, Times.format(Times.parseMillis(entry.timestamp), "HH:mm:ss"))
                .filter { it.isNotBlank() }
                .joinToString("") { " · $it" }
            b.detail.text = SpannableStringBuilder()
                .inSpans(
                    ForegroundColorSpan(ContextCompat.getColor(context, if (entry.blocked) R.color.red else R.color.green)),
                    StyleSpan(Typeface.BOLD),
                ) { append(status) }
                .append(rest)
            b.root.setOnClickListener { onClick(entry) }
        }

        override fun getItemCount() = items.size
    }
}
