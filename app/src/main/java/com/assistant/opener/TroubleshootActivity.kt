package com.assistant.opener

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.assistant.opener.core.AppPreferences
import com.assistant.opener.core.AssistantStatusInspector
import com.assistant.opener.core.CurrentAssistantStatus
import com.assistant.opener.core.EntryLauncher
import com.assistant.opener.core.LaunchResult
import com.assistant.opener.core.RomDetector
import com.assistant.opener.databinding.ActivityTroubleshootBinding
import com.assistant.opener.ui.EdgeToEdgeHelper
import com.google.android.material.snackbar.Snackbar

/**
 * Consumer Troubleshooting & Repair Guide ("数字助理没有弹出？").
 * Prioritizes the field-verified fix: switch default assistant to "无" and back to original assistant.
 */
class TroubleshootActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTroubleshootBinding
    private var currentStatus: CurrentAssistantStatus? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTroubleshootBinding.inflate(layoutInflater)
        setContentView(binding.root)

        EdgeToEdgeHelper.apply(
            activity = this,
            rootView = binding.rootCoordinator,
            topBarView = binding.appBarLayout,
            bottomScrollView = binding.scrollContent
        )

        binding.toolbar.setNavigationOnClickListener { finish() }

        setupActions()
        refreshDynamicResetHint()
    }

    override fun onResume() {
        super.onResume()
        refreshDynamicResetHint()
    }

    private fun refreshDynamicResetHint() {
        val status = AssistantStatusInspector.inspectCurrentAssistant(this)
        currentStatus = status
        if (status.isConfigured) {
            AppPreferences.saveLastKnownAssistantName(this, status.displayName)
        }
        val rememberedName = status.takeIf { it.isConfigured }?.displayName
            ?: AppPreferences.getLastKnownAssistantName(this)

        binding.tvResetHighlightTip.text = buildResetHighlightTip(rememberedName)
    }

    private fun setupActions() {
        binding.btnOpenAssistSettings.setOnClickListener {
            currentStatus?.takeIf { it.isConfigured }?.let {
                AppPreferences.saveLastKnownAssistantName(this, it.displayName)
            }
            val result = EntryLauncher.launchBestAvailable(this, RomDetector.detect().romFamily)
            if (result is LaunchResult.Failure) {
                showSnackbar("未能直接打开系统数字助理设置，请前往系统「设置 → 应用 → 默认应用」手动调整。")
            }
        }

        binding.btnRetestWake.setOnClickListener {
            val intent = Intent(this, WakeAssistantActivity::class.java).apply {
                action = WakeAssistantActivity.ACTION_WAKE_ASSISTANT
                putExtra(WakeAssistantActivity.EXTRA_SOURCE, "故障排查「重新测试唤醒」")
                putExtra(WakeAssistantActivity.EXTRA_FROM_TILE, false)
                putExtra(WakeAssistantActivity.EXTRA_LAUNCH_NONCE, System.nanoTime())
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            }
            startActivity(intent)
        }

        binding.btnOpenCurrentAssistantApp.setOnClickListener {
            val pkg = currentStatus?.packageName
            if (pkg.isNullOrBlank()) {
                showSnackbar("当前未读取到默认数字助理应用，请先在方法一中设置默认数字助理。")
                return@setOnClickListener
            }
            val launchIntent = packageManager.getLaunchIntentForPackage(pkg)
            if (launchIntent == null) {
                showSnackbar("当前默认数字助理未提供独立桌面入口，请检查系统应用列表。")
                return@setOnClickListener
            }
            runCatching {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launchIntent)
            }.onFailure {
                showSnackbar("暂时无法打开当前数字助理应用，请手动从桌面打开检查。")
            }
        }

        binding.btnEnterAdvancedSettings.setOnClickListener {
            startActivity(Intent(this, AdvancedDebugActivity::class.java))
        }

        binding.btnProblemSolved.setOnClickListener {
            finish()
        }

        binding.btnStillNotWorking.setOnClickListener {
            val intent = Intent(this, AdvancedDebugActivity::class.java).apply {
                putExtra(AdvancedDebugActivity.EXTRA_SCROLL_TO_LOGS, true)
            }
            startActivity(intent)
        }
    }

    private fun showSnackbar(message: String) {
        Snackbar.make(binding.rootCoordinator, message, Snackbar.LENGTH_LONG).show()
    }

    companion object {
        internal fun buildResetHighlightTip(assistantName: String?): String {
            return if (!assistantName.isNullOrBlank()) {
                "如未正确弹出，请先将默认数字助理从 $assistantName 改为「无」，再重新选择 $assistantName。"
            } else {
                "如未正确弹出，请将默认数字助理更换为「无」，再重新选择原来的数字助理。"
            }
        }
    }
}
