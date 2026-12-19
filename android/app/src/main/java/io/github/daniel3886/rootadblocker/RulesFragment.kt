package io.github.daniel3886.rootadblocker

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import io.github.daniel3886.rootadblocker.databinding.FragmentRulesBinding
import io.github.daniel3886.rootadblocker.databinding.ItemRuleBinding
import java.io.IOException
import kotlinx.coroutines.launch

/** Your own BLOCK and ALLOW rules. They win over the blocklist. */
class RulesFragment : Fragment() {

    private var _binding: FragmentRulesBinding? = null
    private val binding get() = _binding!!
    private lateinit var settings: Settings
    private var rules: List<ApiClient.Rule>? = null
    private val adapter = Adapter(::confirmDelete)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentRulesBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        settings = Settings(requireContext())
        binding.list.layoutManager = LinearLayoutManager(requireContext())
        binding.list.addItemDecoration(DividerItemDecoration(requireContext(), DividerItemDecoration.VERTICAL))
        binding.list.adapter = adapter
        binding.swipe.setOnRefreshListener { refresh() }
        binding.filters.setOnCheckedStateChangeListener { _, _ -> render() }
        binding.blockButton.setOnClickListener { addRule(block = true) }
        binding.allowButton.setOnClickListener { addRule(block = false) }
        binding.domainInput.setOnEditorActionListener { _, actionId, _ ->
            (actionId == EditorInfo.IME_ACTION_DONE).also { if (it) addRule(block = true) }
        }
        render()
        refresh()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun refresh() {
        viewLifecycleOwner.lifecycleScope.launch {
            rules = try {
                settings.api().rules()
            } catch (e: IOException) {
                null
            }
            _binding?.swipe?.isRefreshing = false
            render()
        }
    }

    private fun render() {
        val b = _binding ?: return
        val all = rules.orEmpty()
        val blocked = all.count { it.isBlock }
        b.filterAll.text = chipLabel(R.string.filter_all, all.size)
        b.filterBlocked.text = chipLabel(R.string.filter_blocked, blocked)
        b.filterAllowed.text = chipLabel(R.string.filter_allowed, all.size - blocked)

        val shown = when (b.filters.checkedChipId) {
            R.id.filterBlocked -> all.filter { it.isBlock }
            R.id.filterAllowed -> all.filterNot { it.isBlock }
            else -> all
        }
        val count = resources.getQuantityString(R.plurals.rule_count, shown.size, shown.size)
        b.caption.text = when (b.filters.checkedChipId) {
            R.id.filterBlocked -> getString(R.string.rule_count_blocked, count)
            R.id.filterAllowed -> getString(R.string.rule_count_allowed, count)
            else -> count
        }
        adapter.submit(shown)
        b.emptyText.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        b.emptyText.setText(if (rules == null) R.string.unreachable else R.string.rules_empty)
    }

    private fun chipLabel(label: Int, count: Int) = if (rules == null) getString(label) else "${getString(label)}  $count"

    private fun addRule(block: Boolean) {
        val domain = binding.domainInput.text?.toString()?.trim().orEmpty()
        if (domain.isEmpty()) {
            binding.domainLayout.error = getString(R.string.domain_missing)
            return
        }
        binding.domainLayout.error = null
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                settings.api().addRule(domain, block)
                _binding?.domainInput?.text = null
                refresh()
            } catch (e: IOException) {
                _binding?.domainLayout?.error = e.message ?: e.toString()
            }
        }
    }

    private fun confirmDelete(rule: ApiClient.Rule) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.delete_rule_title)
            .setMessage(getString(R.string.delete_rule_message, rule.domain))
            .setPositiveButton(R.string.delete) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        settings.api().deleteRule(rule.id)
                        refresh()
                    } catch (e: IOException) {
                        _binding?.let { Snackbar.make(it.root, e.message ?: e.toString(), Snackbar.LENGTH_LONG).show() }
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private class Adapter(private val onDelete: (ApiClient.Rule) -> Unit) : RecyclerView.Adapter<Adapter.Holder>() {

        class Holder(val binding: ItemRuleBinding) : RecyclerView.ViewHolder(binding.root)

        private var items: List<ApiClient.Rule> = emptyList()

        @SuppressLint("NotifyDataSetChanged")
        fun submit(newItems: List<ApiClient.Rule>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ItemRuleBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val rule = items[position]
            val b = holder.binding
            val context = b.root.context
            b.domain.text = rule.domain
            b.tag.setText(if (rule.isBlock) R.string.blocked else R.string.allowed)
            b.tag.setTextColor(ContextCompat.getColor(context, if (rule.isBlock) R.color.red else R.color.green))
            b.tag.setBackgroundResource(if (rule.isBlock) R.drawable.bg_tag_red else R.drawable.bg_tag_green)
            b.deleteButton.contentDescription = context.getString(R.string.delete_rule, rule.domain)
            b.deleteButton.setOnClickListener { onDelete(rule) }
        }

        override fun getItemCount() = items.size
    }
}
