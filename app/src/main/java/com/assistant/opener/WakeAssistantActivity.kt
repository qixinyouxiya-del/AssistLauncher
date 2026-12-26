package com.assistant.opener

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import com.assistant.opener.core.AppPreferences
import com.assistant.opener.wake.AssistantWakeEngine
import com.assistant.opener.wake.AssistantWakeMethod
import com.assistant.opener.wake.ShowAssistFocusAction
import com.assistant.opener.wake.ShowAssistHostMode
import com.assistant.opener.wake.ShowAssistOneShotGuard
import com.assistant.opener.wake.ShowAssistRunner
import com.assistant.opener.wake.WakeDiagnosticRecord
import com.assistant.opener.wake.WakeDiagnosticsStore
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Zero-flicker translucent trampoline with an isolated taskAffinity and excludeFromRecents=true.
 * - For Scheme 13 (Activity.showAssist): waits until RESUMED + window focus gained + first frame,
 *   calls Activity.showAssist(Bundle()) strictly ONCE per user action with ZERO Intent fallback,
 *   avoids premature finish, observes post-call focus/lifecycle changes, and guarantees safe exit
 *   via finishAndRemoveTask() on timeout, focus return, back press, or user tap.
 * - For Schemes 1–12: preserves exact v2.0.0 Intent / Shizuku wake behavior.
 */
class WakeAssistantActivity : AppCompatActivity() {

    private val oneShotGuard = ShowAssistOneShotGuard()
    private val lifecycleTrace = mutableListOf<String>()

    private var isShowAssistSession: Boolean = false
    private var sessionSource: String = "快捷唤醒"
    private var sessionRecordId: String = ""
    private var sessionStartElapsedMs: Long = 0L
    private var activeLaunchNonce: Long = -1L
    private var invokeDelayMs: Int = AppPreferences.DEFAULT_SHOW_ASSIST_INVOKE_DELAY_MS
    private var exitDelayMs: Int = AppPreferences.DEFAULT_SHOW_ASSIST_EXIT_DELAY_MS
    private var lastDiagnosticRecord: WakeDiagnosticRecord? = null

    private var pendingInvokeRunnable: Runnable? = null
    private var pendingExitRunnable: Runnable? = null
    private var pendingHardWatchdogRunnable: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        suppressTransitions()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isShowAssistSession) {
                    appendTraceAndPersist("用户按返回键 → 立即退出透明中转页")
                }
                finishAndRemoveTaskSilently()
            }
        })

        handleLaunchIntent(intent, fromOnCreate = true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent, fromOnCreate = false)
    }

    private fun handleLaunchIntent(launchIntent: Intent, fromOnCreate: Boolean) {
        val source = launchIntent.getStringExtra(EXTRA_SOURCE) ?: "快捷唤醒"
        val fromTile = launchIntent.getBooleanExtra(EXTRA_FROM_TILE, false)
        val forceShowAssistOnly = launchIntent.getBooleanExtra(EXTRA_FORCE_SHOW_ASSIST_ONLY, false)
        val selectedId = AppPreferences.getSelectedWakeMethodId(this)
        val shouldUseShowAssist = forceShowAssistOnly || selectedId == AssistantWakeMethod.ACTIVITY_SHOW_ASSIST.id

        if (!shouldUseShowAssist) {
            isShowAssistSession = false
            cancelAllTimers()
            runLegacyWakeFlow(source, fromTile)
            return
        }

        val incomingNonce = launchIntent.getLongExtra(EXTRA_LAUNCH_NONCE, System.nanoTime())
        if (!fromOnCreate && incomingNonce == activeLaunchNonce && oneShotGuard.hasScheduledOrInvoked) {
            // Same user action already processed; do not re-trigger.
            return
        }

        // Start a fresh one-shot showAssist session for this explicit user action
        cancelAllTimers()
        activeLaunchNonce = incomingNonce
        isShowAssistSession = true
        sessionSource = source
        sessionRecordId = UUID.randomUUID().toString()
        sessionStartElapsedMs = SystemClock.elapsedRealtime()
        invokeDelayMs = AppPreferences.getShowAssistInvokeDelayMs(this)
        exitDelayMs = AppPreferences.getShowAssistExitDelayMs(this)
        lastDiagnosticRecord = null
        oneShotGuard.resetForNewUserAction()
        lifecycleTrace.clear()
        lifecycleTrace += "+0ms ${if (fromOnCreate) "onCreate" else "onNewIntent"} (fromTile=$fromTile, invokeDelay=${invokeDelayMs}ms, exitDelay=${exitDelayMs}ms)"

        // Hard safety watchdog so this translucent Activity can NEVER hang if focus never arrives
        val hardTimeoutMs = (invokeDelayMs + exitDelayMs + 1500L).coerceIn(2500L, 6500L)
        val watchdog = Runnable {
            if (!isFinishing && !isDestroyed) {
                if (!oneShotGuard.hasInvoked) {
                    recordNeverFocusedTimeout(hardTimeoutMs)
                } else {
                    appendTraceAndPersist("硬超时保护到达(${hardTimeoutMs}ms) → 自动退出透明中转页")
                }
                finishAndRemoveTaskSilently()
            }
        }
        pendingHardWatchdogRunnable = watchdog
        mainHandler.postDelayed(watchdog, hardTimeoutMs)
    }

    override fun onStart() {
        super.onStart()
        if (isShowAssistSession) {
            appendTraceAndPersist("onStart()")
        }
    }

    override fun onResume() {
        super.onResume()
        if (isShowAssistSession) {
            appendTraceAndPersist("onResume() (hasWindowFocus=${hasWindowFocus()})")
            if (hasWindowFocus()) {
                handleFocusGained("onResume(已持有焦点)")
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!isShowAssistSession) return

        if (hasFocus) {
            handleFocusGained("onWindowFocusChanged(true)")
        } else {
            val postInvoke = oneShotGuard.onWindowFocusLost()
            appendTraceAndPersist(
                label = if (postInvoke) "onWindowFocusChanged(false)（调用后窗口失焦）" else "onWindowFocusChanged(false)（调用前失焦）",
                markFocusLost = postInvoke
            )
        }
    }

    override fun onPause() {
        super.onPause()
        if (isShowAssistSession) {
            val postInvoke = oneShotGuard.onPaused()
            appendTraceAndPersist(
                if (postInvoke) "onPause()（调用后进入暂停）" else "onPause()"
            )
        }
    }

    override fun onStop() {
        super.onStop()
        if (isShowAssistSession) {
            appendTraceAndPersist("onStop()")
            if (oneShotGuard.hasInvoked && !isFinishing) {
                // Another full-screen activity or session covered us completely; clean up without lingering in Recents
                finishAndRemoveTaskSilently()
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean {
        if (isShowAssistSession && event?.action == MotionEvent.ACTION_UP) {
            // Never block normal user interaction on the underlying screen
            appendTraceAndPersist("检测到用户点击屏幕 → 主动取消等待并退出透明中转页")
            finishAndRemoveTaskSilently()
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun onDestroy() {
        cancelAllTimers()
        if (isShowAssistSession && lastDiagnosticRecord != null) {
            appendTraceAndPersist("onDestroy()（透明中转页已销毁，已从最近任务移除）")
        }
        super.onDestroy()
    }

    private fun handleFocusGained(triggerTag: String) {
        val isResumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        when (oneShotGuard.onWindowFocusGained(isResumed)) {
            ShowAssistFocusAction.SCHEDULE_ONCE -> {
                appendTraceAndPersist("$triggerTag → 确认前台且获焦点，等待首帧及调用延迟(${invokeDelayMs}ms)")
                val decor = window?.decorView
                if (decor != null) {
                    decor.post { scheduleDelayedShowAssist() }
                } else {
                    scheduleDelayedShowAssist()
                }
            }

            ShowAssistFocusAction.FINISH_AFTER_FOCUS_RETURNED -> {
                appendTraceAndPersist("$triggerTag → 焦点已返回（不重复触发 showAssist）→ 自动安全退出")
                finishAndRemoveTaskSilently()
            }

            ShowAssistFocusAction.IGNORE_ALREADY_TRIGGERED -> {
                appendTraceAndPersist("$triggerTag → 已触发过或未 RESUMED，忽略（防重复唤醒）")
            }
        }
    }

    private fun scheduleDelayedShowAssist() {
        if (isFinishing || isDestroyed || oneShotGuard.hasInvoked) return
        val runnable = Runnable {
            if (isFinishing || isDestroyed || oneShotGuard.hasInvoked) return@Runnable
            oneShotGuard.markInvoked()
            val snapshot = ShowAssistRunner.execute(
                activity = this,
                hostMode = ShowAssistHostMode.TRANSLUCENT_TRAMPOLINE,
                source = sessionSource,
                recordId = sessionRecordId,
                startElapsedMs = sessionStartElapsedMs,
                lifecycleTrace = lifecycleTrace,
                invokeDelayMs = invokeDelayMs,
                exitDelayMs = exitDelayMs
            )
            lastDiagnosticRecord = snapshot.record
            val showDebug = AppPreferences.isShowDebugTipsEnabled(this)
            if (showDebug) {
                Toast.makeText(applicationContext, snapshot.toastMessage, Toast.LENGTH_LONG).show()
            } else if (!snapshot.apiReturnedTrue || snapshot.exceptionMessage != null) {
                Toast.makeText(
                    applicationContext,
                    getString(R.string.wake_failed_user_tip),
                    Toast.LENGTH_LONG
                ).show()
            }

            // Avoid premature finish so system VoiceInteractionSessionConnection can establish session cleanly
            val graceMs = if (snapshot.apiReturnedTrue) exitDelayMs.toLong() else 280L
            val exitRunnable = Runnable {
                if (!isFinishing && !isDestroyed) {
                    val reason = if (snapshot.apiReturnedTrue) {
                        "退出延迟/安全超时到达(${graceMs}ms, 期间失焦=${oneShotGuard.observedPostInvokeFocusLoss}) → 自动退出透明中转页"
                    } else {
                        "未受理/异常后延迟(${graceMs}ms) → 自动退出透明中转页"
                    }
                    appendTraceAndPersist(reason)
                    finishAndRemoveTaskSilently()
                }
            }
            pendingExitRunnable = exitRunnable
            mainHandler.postDelayed(exitRunnable, graceMs)
        }
        pendingInvokeRunnable = runnable
        if (invokeDelayMs <= 0) {
            mainHandler.post(runnable)
        } else {
            mainHandler.postDelayed(runnable, invokeDelayMs.toLong())
        }
    }

    private fun recordNeverFocusedTimeout(timeoutMs: Long) {
        val elapsed = (SystemClock.elapsedRealtime() - sessionStartElapsedMs).coerceAtLeast(0L)
        lifecycleTrace += "+${elapsed}ms 等待窗口焦点超时(${timeoutMs}ms)，未能调用 Activity.showAssist(Bundle())"
        val current = com.assistant.opener.core.AssistantStatusInspector.inspectCurrentAssistant(this)
        val rawSetting =
            "assistant=${current.assistantSettingRaw ?: "(空)"} | voice_interaction_service=${current.voiceServiceRaw ?: "(空)"}"
        val record = WakeDiagnosticRecord(
            recordId = sessionRecordId,
            timestamp = WakeDiagnosticsStore.nowTimestamp(),
            source = sessionSource,
            methodId = AssistantWakeMethod.ACTIVITY_SHOW_ASSIST.id,
            methodTitle = "${AssistantWakeMethod.ACTIVITY_SHOW_ASSIST.title} · ${ShowAssistHostMode.TRANSLUCENT_TRAMPOLINE.label}",
            defaultAssistantDisplay = current.displayName,
            defaultAssistantRaw = rawSetting,
            intentOrCommandSummary = "Activity.showAssist(Bundle()) 未触发（透明中转页未在 ${timeoutMs}ms 内获得窗口焦点）| 兜底=禁用",
            resolvedCandidates = emptyList(),
            actualTargetComponent = "ActivityClientController.showAssistFromActivity（未到达）",
            succeeded = false,
            permissionException = null,
            failureReason = "透明中转页在安全超时内未获得窗口焦点（可能受控制中心遮挡或系统后台拦截），为防阻塞已安全退出且未回退任何 Intent。",
            statusBadgeOverride = "❌ 未获焦点（安全超时退出）",
            systemAccepted = false,
            windowFocusLost = false,
            lifecycleTrace = lifecycleTrace.toList()
        )
        lastDiagnosticRecord = record
        WakeDiagnosticsStore.upsert(applicationContext, record)
    }

    private fun appendTraceAndPersist(label: String, markFocusLost: Boolean = false) {
        val elapsed = (SystemClock.elapsedRealtime() - sessionStartElapsedMs).coerceAtLeast(0L)
        lifecycleTrace += "+${elapsed}ms $label"
        val existing = lastDiagnosticRecord ?: return
        val updated = existing.copy(
            windowFocusLost = if (markFocusLost) true else existing.windowFocusLost,
            lifecycleTrace = lifecycleTrace.toList()
        )
        lastDiagnosticRecord = updated
        WakeDiagnosticsStore.upsert(applicationContext, updated)
    }

    private fun runLegacyWakeFlow(source: String, fromTile: Boolean) {
        val appContext = applicationContext
        val showDebug = AppPreferences.isShowDebugTipsEnabled(this)
        val methodsToTry = AssistantWakeEngine.resolveMethodsToTry(this)
        val firstNeedsShizuku = methodsToTry.firstOrNull()?.requiresShizuku == true

        if (firstNeedsShizuku) {
            val delayMs = if (fromTile) ORIGINOS_TILE_COLLAPSE_DELAY_MS else 100L
            finishAndRemoveTaskSilently()
            wakeExecutor.execute {
                if (delayMs > 0) {
                    runCatching { Thread.sleep(delayMs) }
                }
                val outcome = AssistantWakeEngine.invokePreferredOrAuto(
                    context = appContext,
                    source = source,
                    allowShizukuOnCurrentThread = true
                )
                if (!outcome.succeeded) {
                    mainHandler.post {
                        val msg = if (showDebug) outcome.userMessage else appContext.getString(R.string.wake_failed_user_tip)
                        Toast.makeText(appContext, msg, Toast.LENGTH_LONG).show()
                    }
                } else if (showDebug) {
                    mainHandler.post {
                        Toast.makeText(appContext, outcome.userMessage, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        } else {
            val outcome = AssistantWakeEngine.invokePreferredOrAuto(
                context = this,
                source = source,
                allowShizukuOnCurrentThread = false
            )
            if (!outcome.succeeded) {
                val msg = if (showDebug) outcome.userMessage else getString(R.string.wake_failed_user_tip)
                Toast.makeText(appContext, msg, Toast.LENGTH_LONG).show()
            } else if (showDebug) {
                Toast.makeText(appContext, outcome.userMessage, Toast.LENGTH_SHORT).show()
            }
            finishAndRemoveTaskSilently()
        }
    }

    private fun cancelAllTimers() {
        pendingInvokeRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingExitRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingHardWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingInvokeRunnable = null
        pendingExitRunnable = null
        pendingHardWatchdogRunnable = null
    }

    private fun finishAndRemoveTaskSilently() {
        cancelAllTimers()
        if (!isFinishing && !isDestroyed) {
            finishAndRemoveTask()
        }
        suppressTransitions()
    }

    private fun suppressTransitions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        const val ACTION_WAKE_ASSISTANT = "com.assistant.opener.ACTION_WAKE_ASSISTANT"
        const val EXTRA_SOURCE = "extra_wake_source"
        const val EXTRA_FROM_TILE = "extra_from_tile"
        const val EXTRA_FORCE_SHOW_ASSIST_ONLY = "extra_force_show_assist_only"
        const val EXTRA_LAUNCH_NONCE = "extra_launch_nonce"

        // Tuned for vivo OriginOS / Android 17 control center collapse animation for Shizuku keyevent mode
        private const val ORIGINOS_TILE_COLLAPSE_DELAY_MS = 320L

        private val wakeExecutor = Executors.newSingleThreadExecutor()
        private val mainHandler = Handler(Looper.getMainLooper())
    }
}
