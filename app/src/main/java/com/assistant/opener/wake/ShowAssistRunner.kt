package com.assistant.opener.wake

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.assistant.opener.core.AssistantStatusInspector

enum class ShowAssistHostMode(val label: String) {
    TRANSLUCENT_TRAMPOLINE("透明中转 Activity (WakeAssistantActivity)"),
    FOREGROUND_MAIN("普通前台 Activity (MainActivity)")
}

enum class ShowAssistFocusAction {
    SCHEDULE_ONCE,
    IGNORE_ALREADY_TRIGGERED,
    FINISH_AFTER_FOCUS_RETURNED
}

/**
 * Pure state machine guaranteeing one-shot Activity.showAssist(Bundle) invocation per user action,
 * preventing repeated wakeups when window focus returns after the assistant overlay closes.
 */
class ShowAssistOneShotGuard {
    var hasScheduledOrInvoked: Boolean = false
        private set
    var hasInvoked: Boolean = false
        private set
    var observedPostInvokeFocusLoss: Boolean = false
        private set
    var observedPostInvokePause: Boolean = false
        private set

    fun resetForNewUserAction() {
        hasScheduledOrInvoked = false
        hasInvoked = false
        observedPostInvokeFocusLoss = false
        observedPostInvokePause = false
    }

    fun onWindowFocusGained(isResumed: Boolean): ShowAssistFocusAction {
        if (hasInvoked && observedPostInvokeFocusLoss) {
            return ShowAssistFocusAction.FINISH_AFTER_FOCUS_RETURNED
        }
        if (hasScheduledOrInvoked) {
            return ShowAssistFocusAction.IGNORE_ALREADY_TRIGGERED
        }
        if (!isResumed) {
            return ShowAssistFocusAction.IGNORE_ALREADY_TRIGGERED
        }
        hasScheduledOrInvoked = true
        return ShowAssistFocusAction.SCHEDULE_ONCE
    }

    fun markInvoked() {
        hasScheduledOrInvoked = true
        hasInvoked = true
    }

    fun onWindowFocusLost(): Boolean {
        if (hasInvoked) {
            observedPostInvokeFocusLoss = true
            return true
        }
        return false
    }

    fun onPaused(): Boolean {
        if (hasInvoked) {
            observedPostInvokePause = true
            return true
        }
        return false
    }
}

data class ShowAssistCallSnapshot(
    val record: WakeDiagnosticRecord,
    val apiReturnedTrue: Boolean,
    val exceptionMessage: String?,
    val toastMessage: String
)

object ShowAssistRunner {

    /**
     * Executes public API Activity.showAssist(Bundle()) directly on the given Activity.
     * - Zero Intent fallback on false or exception.
     * - Zero Shizuku / ADB / Root / Accessibility dependency.
     * - Passes an empty Bundle(); never collects or saves user screen content.
     */
    fun execute(
        activity: Activity,
        hostMode: ShowAssistHostMode,
        source: String,
        recordId: String,
        startElapsedMs: Long,
        lifecycleTrace: MutableList<String>,
        invokeDelayMs: Int,
        exitDelayMs: Int?
    ): ShowAssistCallSnapshot {
        val current = AssistantStatusInspector.inspectCurrentAssistant(activity)
        val rawSetting =
            "assistant=${current.assistantSettingRaw ?: "(空)"} | voice_interaction_service=${current.voiceServiceRaw ?: "(空)"}"

        val lifecycleState = (activity as? LifecycleOwner)?.lifecycle?.currentState?.name ?: "UNKNOWN"
        val hasFocus = activity.hasWindowFocus()
        val decorView = activity.window?.decorView
        val attached = decorView?.isAttachedToWindow ?: false
        val visibilityStr = when (decorView?.windowVisibility) {
            View.VISIBLE -> "VISIBLE"
            View.INVISIBLE -> "INVISIBLE"
            View.GONE -> "GONE"
            else -> "UNKNOWN"
        }

        val elapsedAtCall = (SystemClock.elapsedRealtime() - startElapsedMs).coerceAtLeast(0L)
        lifecycleTrace += "+${elapsedAtCall}ms 调用前状态: lifecycle=$lifecycleState, hasWindowFocus=$hasFocus, attached=$attached, windowVisibility=$visibilityStr, isFinishing=${activity.isFinishing}"

        var apiResult = false
        var exceptionStr: String? = null
        try {
            // Strictly pass empty Bundle() — no screen content capture or storage.
            apiResult = activity.showAssist(Bundle())
            val elapsedAfter = (SystemClock.elapsedRealtime() - startElapsedMs).coerceAtLeast(0L)
            lifecycleTrace += "+${elapsedAfter}ms Activity.showAssist(Bundle()) 返回: $apiResult"
        } catch (t: Throwable) {
            val elapsedAfter = (SystemClock.elapsedRealtime() - startElapsedMs).coerceAtLeast(0L)
            exceptionStr = "${t.javaClass.simpleName}: ${t.message}"
            lifecycleTrace += "+${elapsedAfter}ms Activity.showAssist(Bundle()) 抛出异常: $exceptionStr"
        }

        val hasVoiceService = !current.voiceServiceRaw.isNullOrBlank()
        val diagnosis = buildDiagnosis(
            apiReturnedTrue = apiResult,
            exceptionStr = exceptionStr,
            hasVoiceService = hasVoiceService,
            hasFocus = hasFocus,
            lifecycleState = lifecycleState,
            hostMode = hostMode
        )

        val delaySummary = if (exitDelayMs != null) {
            "调用延迟=${invokeDelayMs}ms, 退出延迟/超时=${exitDelayMs}ms"
        } else {
            "普通前台直调（无透明退出超时）"
        }

        val badge = when {
            exceptionStr != null -> "❌ 调用异常"
            apiResult -> "🟡 系统已受理（待实机确认）"
            else -> "❌ 未受理（返回 false）"
        }

        val record = WakeDiagnosticRecord(
            recordId = recordId,
            timestamp = WakeDiagnosticsStore.nowTimestamp(),
            source = source,
            methodId = AssistantWakeMethod.ACTIVITY_SHOW_ASSIST.id,
            methodTitle = "${AssistantWakeMethod.ACTIVITY_SHOW_ASSIST.title} · ${hostMode.label}",
            defaultAssistantDisplay = current.displayName,
            defaultAssistantRaw = rawSetting,
            intentOrCommandSummary = "Activity.showAssist(Bundle()) | 模式=${hostMode.label} | $delaySummary | 兜底=禁用（绝不回退任何 Intent）",
            resolvedCandidates = emptyList(),
            actualTargetComponent = "ActivityClientController.showAssistFromActivity → VIMS.showSessionForActiveService(SHOW_SOURCE_APPLICATION)",
            succeeded = apiResult,
            permissionException = exceptionStr,
            failureReason = diagnosis,
            statusBadgeOverride = badge,
            systemAccepted = apiResult,
            windowFocusLost = false,
            lifecycleTrace = lifecycleTrace.toList()
        )
        WakeDiagnosticsStore.upsert(activity.applicationContext, record)

        val toast = when {
            exceptionStr != null -> "showAssist 异常：$exceptionStr（未回退 Intent）"
            apiResult -> "showAssist 返回 true（系统已受理，请以实机是否弹出助理为准）"
            else -> "showAssist 返回 false（未受理，未回退 Intent，请查看诊断日志）"
        }
        return ShowAssistCallSnapshot(record, apiResult, exceptionStr, toast)
    }

    internal fun buildDiagnosis(
        apiReturnedTrue: Boolean,
        exceptionStr: String?,
        hasVoiceService: Boolean,
        hasFocus: Boolean,
        lifecycleState: String,
        hostMode: ShowAssistHostMode
    ): String {
        if (exceptionStr != null) {
            return "调用抛出异常（$exceptionStr）。按要求未做任何 Intent 回退。"
        }
        if (apiReturnedTrue) {
            return "Activity.showAssist(Bundle()) 返回 true，仅表明 WM 校验通过且系统 VIMS 已受理会话请求（SHOW_SOURCE_APPLICATION），" +
                "不等同于助理悬浮窗已成功弹出。请结合下方「窗口是否失焦」「生命周期轨迹」及实机屏幕画面共同判断。"
        }
        val reasons = buildList {
            if (!hasVoiceService) {
                add("当前系统 voice_interaction_service 为空（VIMS.mImpl == null），仅注册 ACTION_ASSIST 的普通助理无法通过 showAssist 唤醒")
            }
            if (!hasFocus || lifecycleState != Lifecycle.State.RESUMED.name) {
                add("调用瞬间窗口未完全处于顶层焦点可见状态（lifecycle=$lifecycleState, hasWindowFocus=$hasFocus），WM 校验 top==caller && top.nowVisible 未通过")
            }
            if (hostMode == ShowAssistHostMode.TRANSLUCENT_TRAMPOLINE) {
                add("若从控制中心触发，可适当调大「调用延迟」等待控制中心完全收起；也可使用「普通前台页对照测试」排查是否为透明页差异或 ROM 拦截")
            } else {
                add("普通前台页也返回 false，说明当前 ROM/VIMS 拒绝了 SHOW_SOURCE_APPLICATION 或当前默认助理未运行活跃的 VoiceInteractionService")
            }
        }
        return "Activity.showAssist(Bundle()) 返回 false（系统未受理，按要求未回退任何普通 Intent）。可能原因：${reasons.joinToString("；")}。"
    }
}
