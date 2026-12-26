package com.assistant.opener.wake

import com.assistant.opener.shizuku.ShizukuAssistantBridge
import com.assistant.opener.shizuku.ShizukuCommandValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeLogicTest {

    @Test
    fun autoOrderPrioritizesShizukuOverlayWhenReadyAndPreferred() {
        val withShizuku = AssistantWakeMethod.autoOrder(preferShizuku = true, shizukuReady = true)
        assertEquals(AssistantWakeMethod.SHIZUKU_KEYCODE_ASSIST, withShizuku[0])
        assertEquals(AssistantWakeMethod.SHIZUKU_KEYCODE_VOICE_ASSIST, withShizuku[1])
        assertEquals(AssistantWakeMethod.ACTION_ASSIST_DEFAULT_PKG, withShizuku[2])

        val withoutShizuku = AssistantWakeMethod.autoOrder(preferShizuku = true, shizukuReady = false)
        assertEquals(AssistantWakeMethod.ACTION_ASSIST_DEFAULT_PKG, withoutShizuku[0])
        assertTrue(withoutShizuku.none { it.requiresShizuku })

        val shizukuDisabledByUser = AssistantWakeMethod.autoOrder(preferShizuku = false, shizukuReady = true)
        assertEquals(AssistantWakeMethod.ACTION_ASSIST_DEFAULT_PKG, shizukuDisabledByUser[0])
        assertTrue(shizukuDisabledByUser.none { it.requiresShizuku })
    }

    @Test
    fun shizukuCommandValidatorAllowsOnlyAssistantWakeCommands() {
        assertTrue(ShizukuCommandValidator.isAllowed(listOf("input", "keyevent", "219")))
        assertTrue(ShizukuCommandValidator.isAllowed(listOf("input", "keyevent", "231")))
        assertTrue(ShizukuCommandValidator.isAllowed(listOf("cmd", "statusbar", "collapse")))
        assertTrue(
            ShizukuCommandValidator.isAllowed(
                listOf("am", "start", "--user", "0", "-a", "android.intent.action.ASSIST", "-p", "com.example.assist")
            )
        )
        assertTrue(
            ShizukuCommandValidator.isAllowed(
                listOf("am", "start", "--user", "0", "-a", "android.intent.action.VOICE_ASSIST")
            )
        )

        // Reject arbitrary commands, non-assist keycodes, and settings intents
        assertFalse(ShizukuCommandValidator.isAllowed(listOf("input", "keyevent", "26")))
        assertFalse(ShizukuCommandValidator.isAllowed(listOf("rm", "-rf", "/")))
        assertFalse(
            ShizukuCommandValidator.isAllowed(
                listOf("am", "start", "--user", "0", "-a", "android.settings.VOICE_INPUT_SETTINGS")
            )
        )
        assertFalse(
            ShizukuCommandValidator.isAllowed(
                listOf("am", "start", "--user", "0", "-a", "android.intent.action.ASSIST", "-p", "bad;pkg")
            )
        )
    }

    @Test
    fun shizukuReplyParserExtractsExitCodeUidAndErrors() {
        val ok = ShizukuAssistantBridge.parseServiceReply("EXIT=0|UID=2000|OUT=", null)
        assertTrue(ok.succeeded)
        assertEquals(2000, ok.uid)
        assertEquals(0, ok.exitCode)

        val fail = ShizukuAssistantBridge.parseServiceReply("EXIT=1|UID=2000|OUT=SecurityException", null)
        assertFalse(fail.succeeded)
        assertEquals(1, fail.exitCode)
        assertTrue(fail.error!!.contains("SecurityException"))

        val denied = ShizukuAssistantBridge.parseServiceReply("DENIED|command not in allowlist", 2000)
        assertFalse(denied.succeeded)
        assertTrue(denied.error!!.contains("DENIED"))
    }

    @Test
    fun diagnosticRecordFormatsCandidatesTargetAndPermissionException() {
        val record = WakeDiagnosticRecord(
            timestamp = "12:34:56.789",
            source = "控制中心「唤醒助理」磁贴",
            methodId = AssistantWakeMethod.ACTION_ASSIST_DEFAULT_PKG.id,
            methodTitle = AssistantWakeMethod.ACTION_ASSIST_DEFAULT_PKG.title,
            defaultAssistantDisplay = "TestAssistant",
            defaultAssistantRaw = "assistant=com.example.assist/.VoiceService",
            intentOrCommandSummary = "action=android.intent.action.ASSIST, package=com.example.assist",
            resolvedCandidates = listOf("com.example.assist/.AssistActivity (exported=false)"),
            actualTargetComponent = "com.example.assist/.AssistActivity",
            succeeded = false,
            permissionException = "SecurityException: Permission Denial",
            failureReason = "目标组件未导出"
        )
        val formatted = record.formatDetailed()
        assertTrue(formatted.contains("❌ 失败"))
        assertTrue(formatted.contains("控制中心「唤醒助理」磁贴"))
        assertTrue(formatted.contains("com.example.assist/.AssistActivity (exported=false)"))
        assertTrue(formatted.contains("SecurityException: Permission Denial"))
    }

    @Test
    fun shizukuAmCommandIncludesPackageOnlyWhenDefaultAssistantIsPresent() {
        val withPkg = AssistantWakeEngine.buildShizukuAmCommand("android.intent.action.ASSIST", "com.example.assist")
        assertEquals(
            listOf("am", "start", "--user", "0", "-a", "android.intent.action.ASSIST", "-p", "com.example.assist"),
            withPkg
        )

        val withoutPkg = AssistantWakeEngine.buildShizukuAmCommand("android.intent.action.VOICE_ASSIST", null)
        assertEquals(
            listOf("am", "start", "--user", "0", "-a", "android.intent.action.VOICE_ASSIST"),
            withoutPkg
        )
    }

    @Test
    fun allThirteenWakeMethodsPresentAndShowAssistIsIndependent() {
        val methods = AssistantWakeMethod.values().toList()
        assertEquals(13, methods.size)
        assertTrue(AssistantWakeMethod.ACTIVITY_SHOW_ASSIST in methods)
        assertFalse(AssistantWakeMethod.ACTIVITY_SHOW_ASSIST.requiresShizuku)
        assertEquals(WakeMethodCategory.PUBLIC_ACTIVITY_API, AssistantWakeMethod.ACTIVITY_SHOW_ASSIST.category)
        // Auto mode keeps existing 12-method chain untouched so Scheme 13 stays completely independent
        assertFalse(
            AssistantWakeMethod.ACTIVITY_SHOW_ASSIST in
                AssistantWakeMethod.autoOrder(preferShizuku = false, shizukuReady = false)
        )
    }

    @Test
    fun showAssistOneShotGuardPreventsRepeatedTriggersOnFocusReturn() {
        val guard = ShowAssistOneShotGuard()

        // Not resumed yet -> must not trigger
        assertEquals(ShowAssistFocusAction.IGNORE_ALREADY_TRIGGERED, guard.onWindowFocusGained(isResumed = false))

        // First resumed focus gain -> schedules once
        assertEquals(ShowAssistFocusAction.SCHEDULE_ONCE, guard.onWindowFocusGained(isResumed = true))

        // Duplicate focus gain before invoke -> ignored
        assertEquals(ShowAssistFocusAction.IGNORE_ALREADY_TRIGGERED, guard.onWindowFocusGained(isResumed = true))

        guard.markInvoked()

        // Focus lost after invoke (assistant or external window took focus)
        assertTrue(guard.onWindowFocusLost())
        assertTrue(guard.observedPostInvokeFocusLoss)

        // Focus returns after assistant closes -> must finish instead of re-triggering
        assertEquals(ShowAssistFocusAction.FINISH_AFTER_FOCUS_RETURNED, guard.onWindowFocusGained(isResumed = true))

        // Explicit new user action resets guard cleanly
        guard.resetForNewUserAction()
        assertEquals(ShowAssistFocusAction.SCHEDULE_ONCE, guard.onWindowFocusGained(isResumed = true))
    }

    @Test
    fun showAssistDiagnosisSeparatesSystemAcceptanceFromConfirmedPopup() {
        val diagTrue = ShowAssistRunner.buildDiagnosis(
            apiReturnedTrue = true,
            exceptionStr = null,
            hasVoiceService = true,
            hasFocus = true,
            lifecycleState = "RESUMED",
            hostMode = ShowAssistHostMode.TRANSLUCENT_TRAMPOLINE
        )
        assertTrue(diagTrue.contains("不等同于助理悬浮窗已成功弹出"))

        val diagFalseNoVims = ShowAssistRunner.buildDiagnosis(
            apiReturnedTrue = false,
            exceptionStr = null,
            hasVoiceService = false,
            hasFocus = true,
            lifecycleState = "RESUMED",
            hostMode = ShowAssistHostMode.FOREGROUND_MAIN
        )
        assertTrue(diagFalseNoVims.contains("voice_interaction_service 为空"))
        assertTrue(diagFalseNoVims.contains("未回退任何普通 Intent"))
    }

    @Test
    fun diagnosticRecordSeparatelyFormatsAcceptanceFocusLossAndLifecycleTrace() {
        val record = WakeDiagnosticRecord(
            timestamp = "12:00:00.000",
            source = "主页「方案 13 透明中转页测试」",
            methodId = AssistantWakeMethod.ACTIVITY_SHOW_ASSIST.id,
            methodTitle = AssistantWakeMethod.ACTIVITY_SHOW_ASSIST.title,
            defaultAssistantDisplay = "SystemAssistant",
            defaultAssistantRaw = "voice_interaction_service=com.example/.VoiceSvc",
            intentOrCommandSummary = "Activity.showAssist(Bundle())",
            resolvedCandidates = emptyList(),
            actualTargetComponent = "VIMS.showSessionForActiveService",
            succeeded = true,
            permissionException = null,
            failureReason = "请以实机弹出为准",
            statusBadgeOverride = "🟡 系统已受理（待实机确认）",
            systemAccepted = true,
            windowFocusLost = true,
            lifecycleTrace = listOf("+0ms onCreate", "+20ms onResume", "+170ms showAssist()=true", "+260ms onWindowFocusChanged(false)")
        )
        val text = record.formatDetailed()
        assertTrue(text.contains("🟡 系统已受理（待实机确认）"))
        assertTrue(text.contains("系统是否受理 (showAssist)：true"))
        assertTrue(text.contains("窗口是否失焦：是"))
        assertTrue(text.contains("Activity 生命周期与焦点轨迹："))
        assertTrue(text.contains("+260ms onWindowFocusChanged(false)"))
    }
}
