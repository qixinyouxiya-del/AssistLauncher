package com.assistant.opener

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.assistant.opener.core.AppPreferences
import com.assistant.opener.core.AssistantReadState
import com.assistant.opener.core.AssistantStatusInspector
import com.assistant.opener.core.CurrentAssistantStatus
import com.assistant.opener.core.DesktopShortcutHelper
import com.assistant.opener.core.EntryLauncher
import com.assistant.opener.core.LaunchResult
import com.assistant.opener.core.RomDetector
import com.assistant.opener.core.TileAddHelper
import com.assistant.opener.core.TileAddOutcome
import com.assistant.opener.databinding.ActivityMainBinding
import com.assistant.opener.ui.EdgeToEdgeHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar

/**
 * Consumer-first Home Screen ("一键唤醒" / "Assist Launcher").
 * Intentionally contains zero developer/debug jargon and performs zero full-package scans on startup.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var lastStatus: CurrentAssistantStatus? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        EdgeToEdgeHelper.apply(
            activity = this,
            rootView = binding.rootCoordinator,
            topBarView = binding.appBarLayout,
            bottomScrollView = binding.scrollContent
        )

        // Ensure legacy settings from older versions (v1.0–v2.3) are migrated cleanly on upgrade.
        AppPreferences.migrateLegacyPreferences(this)

        setupViews()
        refreshAssistantCard()

        val fallbackError = intent.getStringExtra(EXTRA_FALLBACK_ERROR)
        if (!fallbackError.isNullOrBlank()) {
            showSnackbar(fallbackError)
        } else if (!AppPreferences.isOnboardingCompleted(this)) {
            startActivity(Intent(this, OnboardingActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        refreshAssistantCard()
    }

    private fun setupViews() {
        binding.toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_settings) {
                startActivity(Intent(this, SettingsActivity::class.java))
                true
            } else {
                false
            }
        }

        binding.btnChangeAssistant.setOnClickListener {
            openDefaultAssistantSettings()
        }

        // Primary CTA: immediately invoke current wake method (default: verified Scheme 13).
        // Silent during normal usage — no debug toast or confirmation popup.
        binding.btnWakeNow.setOnClickListener {
            launchWakeAssistant("主页「立即唤醒」")
        }

        // Subtle clickable caption leading straight to the reset-to-None troubleshooting guide.
        binding.tvWakeHintLink.setOnClickListener {
            startActivity(Intent(this, TroubleshootActivity::class.java))
        }

        // Quick Action 1: Add Control Center Tile (official API 33+ request with manual guide fallback)
        binding.itemAddTile.setOnClickListener {
            requestAddControlCenterTile()
        }

        // Quick Action 2: Add Desktop Shortcut ("唤醒助理")
        binding.itemAddShortcut.setOnClickListener {
            requestAddDesktopShortcut()
        }

        // Quick Action 3: Change Default Digital Assistant
        binding.itemChangeDefault.setOnClickListener {
            openDefaultAssistantSettings()
        }

        // Quick Action 4: Troubleshooting
        binding.itemTroubleshoot.setOnClickListener {
            startActivity(Intent(this, TroubleshootActivity::class.java))
        }
    }

    private fun refreshAssistantCard() {
        val status = AssistantStatusInspector.inspectCurrentAssistant(this)
        lastStatus = status

        when (status.readState) {
            AssistantReadState.CONFIGURED -> {
                AppPreferences.saveLastKnownAssistantName(this, status.displayName)
                binding.tvAssistantLabel.visibility = View.VISIBLE
                binding.tvAssistantLabel.text = "当前默认数字助理"
                binding.tvAssistantName.text = status.displayName
                binding.tvAssistantStatus.visibility = View.VISIBLE
                binding.tvAssistantStatus.text = "已设置默认助理"
                binding.tvAssistantStatus.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_available_bg))
                binding.tvAssistantStatus.setTextColor(ContextCompat.getColor(this, R.color.status_available_fg))
                binding.tvAssistantSubMessage.visibility = View.GONE
                binding.btnChangeAssistant.text = "更换默认助理"

                if (status.appIcon != null) {
                    binding.ivAssistantIcon.setImageDrawable(status.appIcon)
                } else {
                    binding.ivAssistantIcon.setImageResource(R.drawable.ic_assistant_placeholder)
                }
            }

            AssistantReadState.NOT_SET -> {
                binding.tvAssistantLabel.visibility = View.GONE
                binding.tvAssistantName.text = "尚未设置数字助理"
                binding.tvAssistantStatus.visibility = View.GONE
                binding.tvAssistantSubMessage.visibility = View.VISIBLE
                binding.tvAssistantSubMessage.text = "请先选择一个支持数字助理功能的应用。"
                binding.btnChangeAssistant.text = "立即设置"
                binding.ivAssistantIcon.setImageResource(R.drawable.ic_assistant_placeholder)
            }

            AssistantReadState.UNREADABLE -> {
                binding.tvAssistantLabel.visibility = View.GONE
                binding.tvAssistantName.text = "暂时无法读取"
                binding.tvAssistantStatus.visibility = View.VISIBLE
                binding.tvAssistantStatus.text = "状态未知"
                binding.tvAssistantStatus.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_protected_bg))
                binding.tvAssistantStatus.setTextColor(ContextCompat.getColor(this, R.color.status_protected_fg))
                binding.tvAssistantSubMessage.visibility = View.VISIBLE
                binding.tvAssistantSubMessage.text = "系统暂时限制读取默认助理状态，您仍可直接尝试唤醒或前往设置查看。"
                binding.btnChangeAssistant.text = "前往设置"
                binding.ivAssistantIcon.setImageResource(R.drawable.ic_assistant_placeholder)
            }
        }
    }

    private fun launchWakeAssistant(source: String) {
        val intent = Intent(this, WakeAssistantActivity::class.java).apply {
            action = WakeAssistantActivity.ACTION_WAKE_ASSISTANT
            putExtra(WakeAssistantActivity.EXTRA_SOURCE, source)
            putExtra(WakeAssistantActivity.EXTRA_FROM_TILE, false)
            putExtra(WakeAssistantActivity.EXTRA_LAUNCH_NONCE, System.nanoTime())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        startActivity(intent)
    }

    private fun openDefaultAssistantSettings() {
        lastStatus?.takeIf { it.isConfigured }?.let {
            AppPreferences.saveLastKnownAssistantName(this, it.displayName)
        }
        val romInfo = RomDetector.detect()
        val result = EntryLauncher.launchBestAvailable(this, romInfo.romFamily)
        if (result is LaunchResult.Failure) {
            Snackbar.make(
                binding.rootCoordinator,
                "未能直接打开系统数字助理设置，可在「设置 → 高级设置与调试」尝试其他入口。",
                Snackbar.LENGTH_LONG
            )
                .setAction("前往排查") {
                    startActivity(Intent(this, TroubleshootActivity::class.java))
                }
                .show()
        }
    }

    private fun requestAddControlCenterTile() {
        TileAddHelper.requestAddWakeTile(this) { outcome ->
            if (isFinishing || isDestroyed) return@requestAddWakeTile
            when (outcome) {
                TileAddOutcome.Added ->
                    showSnackbar("「唤醒助理」已添加到控制中心，下拉即可使用。")

                TileAddOutcome.AlreadyAdded ->
                    showSnackbar("「唤醒助理」已在控制中心中，下拉即可使用。")

                is TileAddOutcome.FallbackToManual -> {
                    val intent = Intent(this, TileGuideActivity::class.java).apply {
                        putExtra(TileGuideActivity.EXTRA_NOTICE, outcome.userReason)
                    }
                    startActivity(intent)
                }
            }
        }
    }

    private fun requestAddDesktopShortcut() {
        val requested = DesktopShortcutHelper.pinWakeAssistantShortcut(this)
        if (requested) {
            showSnackbar("已请求创建「唤醒助理」桌面快捷方式，如未弹出请在系统应用权限中允许创建桌面快捷方式。")
        } else {
            MaterialAlertDialogBuilder(this)
                .setTitle("无法自动添加桌面快捷方式")
                .setMessage("当前系统桌面暂不支持一键创建快捷方式。您也可以长按本应用图标选择「唤醒助理」，或将「唤醒助理」添加到控制中心磁贴。")
                .setPositiveButton("查看磁贴教程") { _, _ ->
                    startActivity(Intent(this, TileGuideActivity::class.java))
                }
                .setNegativeButton("知道了", null)
                .show()
        }
    }

    private fun showSnackbar(message: String) {
        Snackbar.make(binding.rootCoordinator, message, Snackbar.LENGTH_LONG).show()
    }

    companion object {
        const val EXTRA_FALLBACK_ERROR = "extra_fallback_error"
    }
}
