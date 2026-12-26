package com.assistant.opener.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.assistant.opener.R
import com.assistant.opener.core.DiscoveredActivity
import com.assistant.opener.core.EntryStatus
import com.assistant.opener.core.InstalledAssistantApp
import com.assistant.opener.core.ProbedEntry
import com.assistant.opener.databinding.ItemDiscoveredActivityBinding
import com.assistant.opener.databinding.ItemInstalledAssistantBinding
import com.assistant.opener.databinding.ItemLaunchEntryBinding
import com.assistant.opener.databinding.ItemWakeMethodBinding
import com.assistant.opener.wake.ProbedWakeMethod

class ProbedEntryAdapter(
    private val onLaunchClick: (ProbedEntry) -> Unit,
    private val onCopyAdbClick: (ProbedEntry) -> Unit
) : RecyclerView.Adapter<ProbedEntryAdapter.ViewHolder>() {

    private var items: List<ProbedEntry> = emptyList()

    fun submitList(newItems: List<ProbedEntry>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemLaunchEntryBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(
        private val binding: ItemLaunchEntryBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: ProbedEntry) {
            val ctx = binding.root.context
            binding.tvCategory.text = item.entry.category
            binding.tvPinnedTag.visibility = if (item.isPinnedWorking) View.VISIBLE else View.GONE
            binding.tvTitle.text = item.entry.title
            binding.tvSubtitle.text = item.entry.subtitle

            val comp = item.resolvedComponent
            if (comp != null) {
                binding.tvComponent.visibility = View.VISIBLE
                val permSuffix = item.requiredPermission?.let { "\n权限要求：$it" }.orEmpty()
                binding.tvComponent.text = "目标组件：$comp$permSuffix"
            } else {
                binding.tvComponent.visibility = View.GONE
            }

            binding.tvStatusBadge.text = item.status.label
            val (bgColor, fgColor) = when (item.status) {
                EntryStatus.AVAILABLE -> R.color.status_available_bg to R.color.status_available_fg
                EntryStatus.PERMISSION_PROTECTED -> R.color.status_protected_bg to R.color.status_protected_fg
                EntryStatus.NOT_FOUND -> R.color.status_missing_bg to R.color.status_missing_fg
            }
            binding.tvStatusBadge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, bgColor))
            binding.tvStatusBadge.setTextColor(ContextCompat.getColor(ctx, fgColor))

            binding.root.alpha = if (item.status == EntryStatus.NOT_FOUND) 0.62f else 1.0f
            binding.btnLaunch.isEnabled = item.status != EntryStatus.NOT_FOUND

            binding.root.setOnClickListener {
                if (item.status != EntryStatus.NOT_FOUND) onLaunchClick(item)
            }
            binding.btnLaunch.setOnClickListener { onLaunchClick(item) }
            binding.btnCopyAdb.setOnClickListener { onCopyAdbClick(item) }
        }
    }
}

class InstalledAssistantAdapter(
    private val onCopyForceAdb: (InstalledAssistantApp) -> Unit
) : RecyclerView.Adapter<InstalledAssistantAdapter.ViewHolder>() {

    private var items: List<InstalledAssistantApp> = emptyList()

    fun submitList(newItems: List<InstalledAssistantApp>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemInstalledAssistantBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(
        private val binding: ItemInstalledAssistantBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: InstalledAssistantApp) {
            binding.tvAppName.text = item.appLabel
            binding.tvPackageName.text = item.packageName
            binding.tvDefaultBadge.visibility = if (item.isCurrentDefault) View.VISIBLE else View.GONE
            if (item.icon != null) {
                binding.ivAppIcon.setImageDrawable(item.icon)
            } else {
                binding.ivAppIcon.setImageResource(R.drawable.ic_assistant_shortcut)
            }

            val caps = buildList {
                if (item.voiceInteractionComponent != null) add("语音交互服务 (VoiceInteractionService)")
                if (item.assistActivityComponent != null) add("助理唤醒页 (ACTION_ASSIST)")
            }
            binding.tvCapabilities.text = "支持能力：${caps.joinToString(" · ")}"
            binding.btnCopyForceAdb.setOnClickListener { onCopyForceAdb(item) }
        }
    }
}

class DiscoveredActivityAdapter(
    private val onLaunchClick: (DiscoveredActivity) -> Unit,
    private val onCopyAdbClick: (DiscoveredActivity) -> Unit
) : RecyclerView.Adapter<DiscoveredActivityAdapter.ViewHolder>() {

    private var items: List<DiscoveredActivity> = emptyList()

    fun submitList(newItems: List<DiscoveredActivity>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemDiscoveredActivityBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(
        private val binding: ItemDiscoveredActivityBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: DiscoveredActivity) {
            val ctx = binding.root.context
            binding.tvActivityLabel.text = item.label
            val permLine = item.permission?.let { "\n权限：$it" }.orEmpty()
            binding.tvComponentName.text = "${item.shortComponent}$permLine"

            val (badgeText, bgColor, fgColor) = if (item.canLaunchDirectly) {
                Triple("exported=true 可直达", R.color.status_available_bg, R.color.status_available_fg)
            } else {
                Triple("隐藏/受保护 (ADB)", R.color.status_protected_bg, R.color.status_protected_fg)
            }
            binding.tvExportedBadge.text = badgeText
            binding.tvExportedBadge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, bgColor))
            binding.tvExportedBadge.setTextColor(ContextCompat.getColor(ctx, fgColor))

            binding.root.setOnClickListener { onLaunchClick(item) }
            binding.btnTryOpen.setOnClickListener { onLaunchClick(item) }
            binding.btnCopyCmd.setOnClickListener { onCopyAdbClick(item) }
        }
    }
}

class WakeMethodAdapter(
    private val onTestClick: (ProbedWakeMethod) -> Unit,
    private val onSelectForTileClick: (ProbedWakeMethod) -> Unit
) : RecyclerView.Adapter<WakeMethodAdapter.ViewHolder>() {

    private var items: List<ProbedWakeMethod> = emptyList()

    fun submitList(newItems: List<ProbedWakeMethod>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemWakeMethodBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(
        private val binding: ItemWakeMethodBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: ProbedWakeMethod) {
            val ctx = binding.root.context
            binding.tvWakeCategory.text = item.method.category.label
            binding.tvTileSelectedTag.visibility = if (item.isSelectedForTile) View.VISIBLE else View.GONE
            binding.tvWakeTitle.text = item.method.title
            binding.tvWakeDesc.text = item.method.description
            binding.tvOverlayNote.text = "悬浮能力：${item.method.overlayPriorityNote}"
            binding.tvResolvedTarget.text = item.resolvedSummary

            binding.tvWakeStatusBadge.text = item.statusBadge
            val (bgColor, fgColor) = when {
                item.available -> R.color.status_available_bg to R.color.status_available_fg
                item.method.requiresShizuku -> R.color.status_protected_bg to R.color.status_protected_fg
                else -> R.color.status_missing_bg to R.color.status_missing_fg
            }
            binding.tvWakeStatusBadge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, bgColor))
            binding.tvWakeStatusBadge.setTextColor(ContextCompat.getColor(ctx, fgColor))

            binding.btnSelectForTile.text = if (item.isSelectedForTile) {
                ctx.getString(R.string.action_selected_for_tile)
            } else {
                ctx.getString(R.string.action_select_for_tile)
            }
            binding.btnSelectForTile.isEnabled = !item.isSelectedForTile

            binding.btnTestWake.setOnClickListener { onTestClick(item) }
            binding.btnSelectForTile.setOnClickListener { onSelectForTileClick(item) }
        }
    }
}
