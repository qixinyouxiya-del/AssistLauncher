package com.assistant.opener

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.assistant.opener.core.AppPreferences
import com.assistant.opener.core.AssistantReadState
import com.assistant.opener.core.AssistantStatusInspector
import com.assistant.opener.core.DesktopShortcutHelper
import com.assistant.opener.core.EntryLauncher
import com.assistant.opener.core.LaunchResult
import com.assistant.opener.core.RomDetector
import com.assistant.opener.core.TileAddHelper
import com.assistant.opener.core.TileAddOutcome
import com.assistant.opener.databinding.ActivityOnboardingBinding
import com.assistant.opener.ui.EdgeToEdgeHelper
import com.google.android.material.snackbar.Snackbar

/**
 * Clean 3-step consumer onboarding flow (skippable, replayable from Settings).
 * Step 1: Select Digital Assistant -> Step 2: Test Wake (user confirms result) -> Step 3: Add Quick Entry.
 */
class OnboardingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOnboardingBinding
    private var currentStep: Int = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        EdgeToEdgeHelper.apply(
            activity = this,
            rootView = binding.rootCoordinator,
            topBarView = binding.appBarLayout,
            bottomScrollView = binding.scrollContent
        )

        setupControls()
        renderStep()
    }

    override fun onResume() {
        super.onResume()
        refreshStepOneAssistantStatus()
    }

    private fun setupControls() {
        binding.btnSkipOnboarding.setOnClickListener {
            completeAndExit()
        }

        binding.btnBackStep.setOnClickListener {
            if (currentStep > 1) {
                currentStep--
                renderStep()
            }
        }

        // Step 1
        binding.btnStep1Secondary.setOnClickListener {
            openDefaultAssistantSettings()
        }

        // Step 2: Test Wake — user explicitly confirms whether assistant actually appeared
        binding.btnStep2TestWake.setOnClickListener {
            val intent = Intent(this, WakeAssistantActivity::class.java).apply {
                action = WakeAssistantActivity.ACTION_WAKE_ASSISTANT
                putExtra(WakeAssistantActivity.EXTRA_SOURCE, "新手引导「立即测试」")
                putExtra(WakeAssistantActivity.EXTRA_FROM_TILE, false)
                putExtra(WakeAssistantActivity.EXTRA_LAUNCH_NONCE, System.nanoTime())
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            }
            startActivity(intent)
        }

        binding.btnStep2Success.setOnClickListener {
            currentStep = 3
            renderStep()
        }

        binding.btnStep2NoResponse.setOnClickListener {
            startActivity(Intent(this, TroubleshootActivity::class.java))
        }

        // Step 3: Add Quick Entry
        binding.btnStep3AddTile.setOnClickListener {
            TileAddHelper.requestAddWakeTile(this) { outcome ->
                if (isFinishing || isDestroyed) return@requestAddWakeTile
                when (outcome) {
                    TileAddOutcome.Added ->
                        showSnackbar("「唤醒助理」已添加到控制中心！")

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

        binding.btnStep3AddShortcut.setOnClickListener {
            val requested = DesktopShortcutHelper.pinWakeAssistantShortcut(this)
            if (requested) {
                showSnackbar("已请求创建「唤醒助理」桌面快捷方式。")
            } else {
                showSnackbar("当前桌面暂不支持直接创建快捷方式，推荐使用控制中心磁贴。")
            }
        }

        binding.btnStep3Finish.setOnClickListener {
            completeAndExit()
        }
    }

    private fun renderStep() {
        binding.tvStepIndicator.text = "步骤 $currentStep / 3"
        binding.stepProgress.progress = currentStep
        binding.btnBackStep.visibility = if (currentStep > 1) View.VISIBLE else View.INVISIBLE

        binding.stepOneContainer.visibility = if (currentStep == 1) View.VISIBLE else View.GONE
        binding.stepTwoContainer.visibility = if (currentStep == 2) View.VISIBLE else View.GONE
        binding.stepThreeContainer.visibility = if (currentStep == 3) View.VISIBLE else View.GONE

        if (currentStep == 1) {
            refreshStepOneAssistantStatus()
        }
    }

    private fun refreshStepOneAssistantStatus() {
        val status = AssistantStatusInspector.inspectCurrentAssistant(this)
        when (status.readState) {
            AssistantReadState.CONFIGURED -> {
                AppPreferences.saveLastKnownAssistantName(this, status.displayName)
                if (status.appIcon != null) {
                    binding.ivStep1AssistantAppIcon.setImageDrawable(status.appIcon)
                    binding.ivStep1Icon.setImageDrawable(status.appIcon)
                } else {
                    binding.ivStep1AssistantAppIcon.setImageResource(R.drawable.ic_assistant_placeholder)
                    binding.ivStep1Icon.setImageResource(R.drawable.ic_assistant_placeholder)
                }
                binding.tvStep1AssistantTitle.text = status.displayName
                binding.tvStep1AssistantSubtitle.text = "已设置默认数字助理，可直接进入下一步"
                binding.btnStep1Primary.text = "下一步"
                binding.btnStep1Primary.setOnClickListener {
                    currentStep = 2
                    renderStep()
                }
                binding.btnStep1Secondary.visibility = View.VISIBLE
                binding.btnStep1Secondary.text = "更换数字助理"
            }

            AssistantReadState.NOT_SET -> {
                binding.ivStep1AssistantAppIcon.setImageResource(R.drawable.ic_assistant_placeholder)
                binding.ivStep1Icon.setImageResource(R.drawable.ic_assistant_placeholder)
                binding.tvStep1AssistantTitle.text = "尚未设置数字助理"
                binding.tvStep1AssistantSubtitle.text = "请先在系统设置中选择一个支持数字助理的应用"
                binding.btnStep1Primary.text = "选择数字助理"
                binding.btnStep1Primary.setOnClickListener {
                    openDefaultAssistantSettings()
                }
                binding.btnStep1Secondary.visibility = View.VISIBLE
                binding.btnStep1Secondary.text = "我已选好，下一步"
                binding.btnStep1Secondary.setOnClickListener {
                    currentStep = 2
                    renderStep()
                }
            }

            AssistantReadState.UNREADABLE -> {
                binding.ivStep1AssistantAppIcon.setImageResource(R.drawable.ic_assistant_placeholder)
                binding.ivStep1Icon.setImageResource(R.drawable.ic_assistant_placeholder)
                binding.tvStep1AssistantTitle.text = "暂时无法读取当前状态"
                binding.tvStep1AssistantSubtitle.text = "您可以先前往系统设置确认，或直接进入下一步测试"
                binding.btnStep1Primary.text = "选择数字助理"
                binding.btnStep1Primary.setOnClickListener {
                    openDefaultAssistantSettings()
                }
                binding.btnStep1Secondary.visibility = View.VISIBLE
                binding.btnStep1Secondary.text = "直接进入下一步"
                binding.btnStep1Secondary.setOnClickListener {
                    currentStep = 2
                    renderStep()
                }
            }
        }
    }

    private fun openDefaultAssistantSettings() {
        val result = EntryLauncher.launchBestAvailable(this, RomDetector.detect().romFamily)
        if (result is LaunchResult.Failure) {
            showSnackbar("未能自动跳转系统数字助理设置，请前往系统「设置 → 应用 → 默认应用」手动选择。")
        }
    }

    private fun completeAndExit() {
        AppPreferences.setOnboardingCompleted(this, true)
        finish()
    }

    private fun showSnackbar(message: String) {
        Snackbar.make(binding.rootCoordinator, message, Snackbar.LENGTH_LONG).show()
    }
}
