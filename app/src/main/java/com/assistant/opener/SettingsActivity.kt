package com.assistant.opener

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.assistant.opener.core.DesktopShortcutHelper
import com.assistant.opener.databinding.ActivitySettingsBinding
import com.assistant.opener.ui.EdgeToEdgeHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar

/**
 * Secondary consumer Settings menu separating guides, troubleshooting, and Advanced Settings & Debugging.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        EdgeToEdgeHelper.apply(
            activity = this,
            rootView = binding.rootCoordinator,
            topBarView = binding.appBarLayout,
            bottomScrollView = binding.scrollContent
        )

        binding.toolbar.setNavigationOnClickListener { finish() }

        val versionName = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull().orEmpty().ifBlank { "2.5.0" }
        binding.tvAboutSubtitle.text = "${getString(R.string.app_name)} · v$versionName"

        binding.rowOnboarding.setOnClickListener {
            startActivity(Intent(this, OnboardingActivity::class.java))
        }

        binding.rowTileGuide.setOnClickListener {
            startActivity(Intent(this, TileGuideActivity::class.java))
        }

        binding.rowShortcutGuide.setOnClickListener {
            showDesktopShortcutGuideDialog()
        }

        binding.rowTroubleshoot.setOnClickListener {
            startActivity(Intent(this, TroubleshootActivity::class.java))
        }

        binding.rowAdvancedDebug.setOnClickListener {
            startActivity(Intent(this, AdvancedDebugActivity::class.java))
        }

        binding.rowAbout.setOnClickListener {
            showAboutDialog(versionName)
        }
    }

    private fun showDesktopShortcutGuideDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle("桌面快捷方式教程")
            .setMessage(
                "1. 点击下方「创建桌面快捷方式」，会在桌面生成名为「唤醒助理」的独立图标。\n\n" +
                    "2. 如果点击后没有自动出现在桌面，请在系统「设置 → 应用管理 → 本应用 → 权限」中开启「创建桌面快捷方式」后重试。\n\n" +
                    "3. 您也可以在桌面长按本应用图标，直接选择「唤醒助理」「助理设置」或「使用帮助」。"
            )
            .setPositiveButton("创建桌面快捷方式") { _, _ ->
                val requested = DesktopShortcutHelper.pinWakeAssistantShortcut(this)
                val msg = if (requested) {
                    "已请求创建「唤醒助理」桌面快捷方式。"
                } else {
                    "当前桌面暂不支持直接创建快捷方式，建议使用控制中心「唤醒助理」磁贴。"
                }
                Snackbar.make(binding.rootCoordinator, msg, Snackbar.LENGTH_LONG).show()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showAboutDialog(versionName: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle("${getString(R.string.app_name)} (Assist Launcher)")
            .setMessage(
                "版本：v$versionName\n\n" +
                    "本应用用于更便捷地唤醒系统当前默认数字助理，不绑定任何特定 AI 应用，不占用系统默认助理位置。\n\n" +
                    "隐私与精简承诺：\n" +
                    "• 无需 Root、无需 Shizuku、无需无障碍权限\n" +
                    "• 无广告、无联网统计、无账号登录\n" +
                    "• 不采集或保存任何用户屏幕内容\n\n" +
                    "说明：不同手机系统及数字助理应用的兼容表现存在差异，如遇问题请使用「唤醒故障排查」。"
            )
            .setPositiveButton("确定", null)
            .show()
    }
}
