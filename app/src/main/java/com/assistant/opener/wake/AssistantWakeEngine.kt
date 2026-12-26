package com.assistant.opener.wake

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.speech.RecognizerIntent
import com.assistant.opener.core.AppPreferences
import com.assistant.opener.core.AssistantStatusInspector
import com.assistant.opener.core.CurrentAssistantStatus
import com.assistant.opener.shizuku.ShizukuAssistantBridge
import com.assistant.opener.shizuku.ShizukuAvailability

enum class WakeMethodCategory(val label: String) {
    PUBLIC_ACTIVITY_API("推荐 · 原生系统唤醒 · 无需额外授权"),
    NATIVE_INTENT("高级备选 · 原生 Intent"),
    SHIZUKU_ENHANCED("高级备选 · Shizuku")
}

enum class AssistantWakeMethod(
    val id: String,
    val title: String,
    val description: String,
    val category: WakeMethodCategory,
    val requiresShizuku: Boolean,
    val overlayPriorityNote: String
) {
    ACTIVITY_SHOW_ASSIST(
        id = "activity_show_assist",
        title = "方案 13：原生系统唤醒（Activity.showAssist）",
        description = "全局默认推荐方案（推荐 · 原生系统唤醒 · 无需额外授权）。零特权、不依赖 ADB/Shizuku/Root/无障碍，在透明中转 Activity 获得窗口焦点后直接触达系统 VoiceInteractionManagerService 弹出悬浮助理；失败时不自动回退或跳转主页。",
        category = WakeMethodCategory.PUBLIC_ACTIVITY_API,
        requiresShizuku = false,
        overlayPriorityNote = "推荐 · 原生系统唤醒 · 无需额外授权（开箱即用）"
    ),
    SHIZUKU_KEYCODE_ASSIST(
        id = "shizuku_keycode_assist",
        title = "Shizuku 系统级悬浮唤醒 (KEYCODE_ASSIST 219)",
        description = "通过 Shizuku 注入硬件助理按键事件 (input keyevent 219)，直接走系统 PhoneWindowManager 拉起当前默认助理的悬浮交互层，完整保留当前前台应用。",
        category = WakeMethodCategory.SHIZUKU_ENHANCED,
        requiresShizuku = true,
        overlayPriorityNote = "最优悬浮层（不离开当前应用）"
    ),
    SHIZUKU_KEYCODE_VOICE_ASSIST(
        id = "shizuku_keycode_voice_assist",
        title = "Shizuku 语音悬浮唤醒 (KEYCODE_VOICE_ASSIST 231)",
        description = "通过 Shizuku 注入语音助理按键事件 (input keyevent 231)，直接唤起当前默认助理的语音悬浮收音层。",
        category = WakeMethodCategory.SHIZUKU_ENHANCED,
        requiresShizuku = true,
        overlayPriorityNote = "最优语音悬浮层（不离开当前应用）"
    ),
    ACTION_ASSIST_DEFAULT_PKG(
        id = "action_assist_default_pkg",
        title = "定向当前默认助理 ACTION_ASSIST",
        description = "动态读取 Settings.Secure 中的当前默认数字助理包名，发送带包名限定的 android.intent.action.ASSIST，避免弹窗选择其他应用。",
        category = WakeMethodCategory.NATIVE_INTENT,
        requiresShizuku = false,
        overlayPriorityNote = "取决于默认助理是否将 ACTION_ASSIST 实现为透明悬浮层"
    ),
    ACTION_ASSIST_IMPLICIT(
        id = "action_assist_implicit",
        title = "原生隐式 ACTION_ASSIST",
        description = "发送标准 Android 隐式 Intent (android.intent.action.ASSIST)，由系统自动路由到当前助理处理器。",
        category = WakeMethodCategory.NATIVE_INTENT,
        requiresShizuku = false,
        overlayPriorityNote = "系统默认路由（部分 ROM 会直接唤起悬浮层）"
    ),
    ACTION_VOICE_ASSIST_DEFAULT_PKG(
        id = "action_voice_assist_default_pkg",
        title = "定向当前默认助理 ACTION_VOICE_ASSIST",
        description = "动态限定当前默认助理包名并发送 android.intent.action.VOICE_ASSIST，优先进入语音助理交互界面。",
        category = WakeMethodCategory.NATIVE_INTENT,
        requiresShizuku = false,
        overlayPriorityNote = "定向语音助理入口"
    ),
    ACTION_VOICE_ASSIST_IMPLICIT(
        id = "action_voice_assist_implicit",
        title = "原生隐式 ACTION_VOICE_ASSIST",
        description = "发送标准 android.intent.action.VOICE_ASSIST，让系统路由到当前支持的语音助理。",
        category = WakeMethodCategory.NATIVE_INTENT,
        requiresShizuku = false,
        overlayPriorityNote = "系统路由语音助理"
    ),
    ACTION_VOICE_COMMAND_DEFAULT_PKG(
        id = "action_voice_command_default_pkg",
        title = "定向当前默认助理 ACTION_VOICE_COMMAND",
        description = "动态限定当前默认助理包名并发送 android.intent.action.VOICE_COMMAND（常用于耳机/快捷语音唤醒）。",
        category = WakeMethodCategory.NATIVE_INTENT,
        requiresShizuku = false,
        overlayPriorityNote = "耳机/快捷语音指令入口"
    ),
    ACTION_VOICE_COMMAND_IMPLICIT(
        id = "action_voice_command_implicit",
        title = "原生隐式 ACTION_VOICE_COMMAND",
        description = "发送标准 Android 隐式 Intent (android.intent.action.VOICE_COMMAND)。",
        category = WakeMethodCategory.NATIVE_INTENT,
        requiresShizuku = false,
        overlayPriorityNote = "系统路由语音指令"
    ),
    VOICE_SEARCH_HANDS_FREE(
        id = "voice_search_hands_free",
        title = "免提语音唤醒 VOICE_SEARCH_HANDS_FREE",
        description = "发送 android.speech.action.VOICE_SEARCH_HANDS_FREE（优先匹配当前默认助理包名，未匹配则回退隐式调用）。",
        category = WakeMethodCategory.NATIVE_INTENT,
        requiresShizuku = false,
        overlayPriorityNote = "免提语音收音入口"
    ),
    SEARCH_LONG_PRESS(
        id = "search_long_press",
        title = "长按搜索唤醒 ACTION_SEARCH_LONG_PRESS",
        description = "发送 Android 原生 android.intent.action.SEARCH_LONG_PRESS（经典长按物理键触发助理协议）。",
        category = WakeMethodCategory.NATIVE_INTENT,
        requiresShizuku = false,
        overlayPriorityNote = "经典硬件长按兼容入口"
    ),
    SHIZUKU_AM_START_ASSIST(
        id = "shizuku_am_start_assist",
        title = "Shizuku Shell 强制 ACTION_ASSIST",
        description = "以 Shell 身份执行 am start --user 0 -a android.intent.action.ASSIST，绕过 Android 15–17 后台启动限制。",
        category = WakeMethodCategory.SHIZUKU_ENHANCED,
        requiresShizuku = true,
        overlayPriorityNote = "绕过后台/非导出限制"
    ),
    SHIZUKU_AM_START_VOICE_ASSIST(
        id = "shizuku_am_start_voice_assist",
        title = "Shizuku Shell 强制 ACTION_VOICE_ASSIST",
        description = "以 Shell 身份执行 am start --user 0 -a android.intent.action.VOICE_ASSIST，绕过后台启动限制。",
        category = WakeMethodCategory.SHIZUKU_ENHANCED,
        requiresShizuku = true,
        overlayPriorityNote = "绕过后台/非导出限制"
    );

    companion object {
        const val AUTO_SMART_ID = "auto_smart"

        fun byId(id: String?): AssistantWakeMethod? = values().firstOrNull { it.id == id }

        fun displayNameForSelectedId(id: String?): String {
            if (id.isNullOrBlank() || id == ACTIVITY_SHOW_ASSIST.id) {
                return "${ACTIVITY_SHOW_ASSIST.title}（默认 · 推荐）"
            }
            if (id == AUTO_SMART_ID) {
                return "高级回退链（旧版自动策略）"
            }
            return byId(id)?.title ?: "${ACTIVITY_SHOW_ASSIST.title}（默认 · 推荐）"
        }

        fun autoOrder(preferShizuku: Boolean, shizukuReady: Boolean): List<AssistantWakeMethod> {
            val nativeOrder = listOf(
                ACTION_ASSIST_DEFAULT_PKG,
                ACTION_VOICE_ASSIST_DEFAULT_PKG,
                ACTION_VOICE_COMMAND_DEFAULT_PKG,
                ACTION_ASSIST_IMPLICIT,
                ACTION_VOICE_ASSIST_IMPLICIT,
                ACTION_VOICE_COMMAND_IMPLICIT,
                VOICE_SEARCH_HANDS_FREE,
                SEARCH_LONG_PRESS
            )
            return if (preferShizuku && shizukuReady) {
                listOf(SHIZUKU_KEYCODE_ASSIST, SHIZUKU_KEYCODE_VOICE_ASSIST) + nativeOrder +
                    listOf(SHIZUKU_AM_START_ASSIST, SHIZUKU_AM_START_VOICE_ASSIST)
            } else {
                nativeOrder
            }
        }
    }
}

data class ProbedWakeMethod(
    val method: AssistantWakeMethod,
    val available: Boolean,
    val statusBadge: String,
    val resolvedSummary: String,
    val isSelectedForTile: Boolean
)

data class WakeOutcome(
    val succeeded: Boolean,
    val method: AssistantWakeMethod,
    val record: WakeDiagnosticRecord,
    val userMessage: String
)

object AssistantWakeEngine {

    const val ACTION_VOICE_ASSIST = "android.intent.action.VOICE_ASSIST"

    fun probeAllMethods(context: Context): List<ProbedWakeMethod> {
        val current = AssistantStatusInspector.inspectCurrentAssistant(context)
        val shizuku = ShizukuAssistantBridge.inspectStatus(context)
        val selectedId = AppPreferences.getSelectedWakeMethodId(context)
        val pm = context.packageManager

        return AssistantWakeMethod.values().map { method ->
            if (method == AssistantWakeMethod.ACTIVITY_SHOW_ASSIST) {
                val hasVoiceService = !current.voiceServiceRaw.isNullOrBlank()
                val invokeDelay = AppPreferences.getShowAssistInvokeDelayMs(context)
                val exitDelay = AppPreferences.getShowAssistExitDelayMs(context)
                val badge = if (hasVoiceService) "公开 API 就绪" else "VIMS 服务为空"
                val summary = buildString {
                    append("目标通道：Activity.showAssist(Bundle()) → VIMS.showSessionForActiveService")
                    append("\n当前 voice_interaction_service：${current.voiceServiceRaw ?: "(空 — 系统可能直接返回 false)"}")
                    append("\n透明页延迟：调用 ${invokeDelay}ms / 安全退出 ${exitDelay}ms（无 Intent 兜底）")
                }
                ProbedWakeMethod(
                    method = method,
                    available = hasVoiceService,
                    statusBadge = badge,
                    resolvedSummary = summary,
                    isSelectedForTile = selectedId == method.id
                )
            } else if (method.requiresShizuku) {
                val ready = shizuku.availability == ShizukuAvailability.READY
                val badge = if (ready) "Shizuku 就绪" else shizuku.availability.title
                val summary = when (method) {
                    AssistantWakeMethod.SHIZUKU_KEYCODE_ASSIST -> "命令：input keyevent 219 (KEYCODE_ASSIST)"
                    AssistantWakeMethod.SHIZUKU_KEYCODE_VOICE_ASSIST -> "命令：input keyevent 231 (KEYCODE_VOICE_ASSIST)"
                    AssistantWakeMethod.SHIZUKU_AM_START_ASSIST -> buildShizukuAmCommand(Intent.ACTION_ASSIST, current.packageName).joinToString(" ")
                    AssistantWakeMethod.SHIZUKU_AM_START_VOICE_ASSIST -> buildShizukuAmCommand(ACTION_VOICE_ASSIST, current.packageName).joinToString(" ")
                    else -> ""
                }
                ProbedWakeMethod(
                    method = method,
                    available = ready,
                    statusBadge = badge,
                    resolvedSummary = summary,
                    isSelectedForTile = selectedId == method.id
                )
            } else {
                val intent = buildIntentForMethod(pm, method, current)
                if (intent == null) {
                    ProbedWakeMethod(
                        method = method,
                        available = false,
                        statusBadge = "未设置默认助理",
                        resolvedSummary = "Settings.Secure 未读取到默认数字助理包名，无法定向调用",
                        isSelectedForTile = selectedId == method.id
                    )
                } else {
                    val candidates = queryCandidates(pm, intent)
                    val best = resolveBest(pm, intent)
                    val available = best != null && best.activityInfo.exported && best.activityInfo.permission.isNullOrBlank()
                    val badge = when {
                        best == null && candidates.isEmpty() -> "无匹配组件"
                        available -> "可调用 (${candidates.size}个匹配)"
                        else -> "受限/需权限"
                    }
                    val targetDesc = best?.activityInfo?.let {
                        val comp = ComponentName(it.packageName, it.name).flattenToShortString()
                        val perm = it.permission?.let { p -> " [perm=$p]" }.orEmpty()
                        "解析目标：$comp (exported=${it.exported}$perm)"
                    } ?: "系统未解析到可响应此 Intent 的 Activity"

                    ProbedWakeMethod(
                        method = method,
                        available = available,
                        statusBadge = badge,
                        resolvedSummary = targetDesc,
                        isSelectedForTile = selectedId == method.id
                    )
                }
            }
        }
    }

    /**
     * Runs a single wake method. For Shizuku methods this MUST be called off the main thread.
     */
    fun invokeMethod(
        context: Context,
        method: AssistantWakeMethod,
        source: String
    ): WakeOutcome {
        val current = AssistantStatusInspector.inspectCurrentAssistant(context)
        val rawSetting = buildRawSettingSummary(current)

        if (method.requiresShizuku) {
            return invokeViaShizuku(context, method, current, rawSetting, source)
        }
        return invokeViaNativeIntent(context, method, current, rawSetting, source)
    }

    /**
     * Invokes whichever method the user selected for the Quick Settings tile, or runs the smart auto chain.
     * Note: If the resolved method requires Shizuku, invoke on a worker thread.
     */
    fun resolveMethodsToTry(context: Context): List<AssistantWakeMethod> {
        val selectedId = AppPreferences.getSelectedWakeMethodId(context)
        val pinned = AssistantWakeMethod.byId(selectedId)
        if (pinned != null) return listOf(pinned)

        val shizukuReady = ShizukuAssistantBridge.inspectStatus(context).availability == ShizukuAvailability.READY
        val preferShizuku = AppPreferences.isPreferShizukuInAuto(context)
        return AssistantWakeMethod.autoOrder(preferShizuku = preferShizuku, shizukuReady = shizukuReady)
    }

    fun invokePreferredOrAuto(
        context: Context,
        source: String,
        allowShizukuOnCurrentThread: Boolean
    ): WakeOutcome {
        val methods = resolveMethodsToTry(context)
        var lastOutcome: WakeOutcome? = null

        for (method in methods) {
            if (method.requiresShizuku && !allowShizukuOnCurrentThread) {
                continue
            }
            val outcome = invokeMethod(context, method, source)
            lastOutcome = outcome
            if (outcome.succeeded) {
                return outcome
            }
        }

        if (lastOutcome != null) return lastOutcome

        val fallbackMethod = AssistantWakeMethod.ACTION_ASSIST_IMPLICIT
        return invokeMethod(context, fallbackMethod, source)
    }

    private fun invokeViaNativeIntent(
        context: Context,
        method: AssistantWakeMethod,
        current: CurrentAssistantStatus,
        rawSetting: String,
        source: String
    ): WakeOutcome {
        val pm = context.packageManager
        val intent = buildIntentForMethod(pm, method, current)
        if (intent == null) {
            val record = WakeDiagnosticRecord(
                timestamp = WakeDiagnosticsStore.nowTimestamp(),
                source = source,
                methodId = method.id,
                methodTitle = method.title,
                defaultAssistantDisplay = current.displayName,
                defaultAssistantRaw = rawSetting,
                intentOrCommandSummary = "无法构造定向 Intent（当前系统未设置默认数字助理）",
                resolvedCandidates = emptyList(),
                actualTargetComponent = null,
                succeeded = false,
                permissionException = null,
                failureReason = "Settings.Secure.assistant 与 voice_interaction_service 均为空，请先在「隐藏入口探测」中设置默认数字助理，或改用隐式唤醒方式。"
            )
            WakeDiagnosticsStore.append(context, record)
            return WakeOutcome(false, method, record, "未检测到默认数字助理，无法定向唤醒")
        }

        val candidates = queryCandidates(pm, intent).map { formatResolveInfo(it) }
        val resolved = resolveBest(pm, intent)
        val targetComp = resolved?.activityInfo?.let {
            ComponentName(it.packageName, it.name).flattenToShortString()
        }
        val intentSummary = formatIntentSummary(intent)

        if (resolved == null && candidates.isEmpty()) {
            val record = WakeDiagnosticRecord(
                timestamp = WakeDiagnosticsStore.nowTimestamp(),
                source = source,
                methodId = method.id,
                methodTitle = method.title,
                defaultAssistantDisplay = current.displayName,
                defaultAssistantRaw = rawSetting,
                intentOrCommandSummary = intentSummary,
                resolvedCandidates = emptyList(),
                actualTargetComponent = null,
                succeeded = false,
                permissionException = "ActivityNotFoundException (pre-check: no matching Activity)",
                failureReason = "当前默认助理或系统未注册 ${intent.action} 响应组件。请尝试其他唤醒方式，或启用 Shizuku KEYCODE_ASSIST 触发系统悬浮层。"
            )
            WakeDiagnosticsStore.append(context, record)
            return WakeOutcome(false, method, record, "${method.title}：无匹配组件")
        }

        return try {
            context.startActivity(intent)
            val record = WakeDiagnosticRecord(
                timestamp = WakeDiagnosticsStore.nowTimestamp(),
                source = source,
                methodId = method.id,
                methodTitle = method.title,
                defaultAssistantDisplay = current.displayName,
                defaultAssistantRaw = rawSetting,
                intentOrCommandSummary = intentSummary,
                resolvedCandidates = candidates,
                actualTargetComponent = targetComp ?: candidates.firstOrNull(),
                succeeded = true,
                permissionException = null,
                failureReason = "Intent 已成功发出。若弹出的是全屏界面而非悬浮层，说明该助理的 ${intent.action} Activity 并非悬浮窗口，可改用 Shizuku KEYCODE_ASSIST (219)。"
            )
            WakeDiagnosticsStore.append(context, record)
            WakeOutcome(true, method, record, "已唤醒：${method.title}")
        } catch (e: SecurityException) {
            val permNote = resolved?.activityInfo?.permission?.let { "目标组件要求权限：$it" }
                ?: "目标组件未导出 (exported=${resolved?.activityInfo?.exported}) 或系统拦截了后台启动"
            val record = WakeDiagnosticRecord(
                timestamp = WakeDiagnosticsStore.nowTimestamp(),
                source = source,
                methodId = method.id,
                methodTitle = method.title,
                defaultAssistantDisplay = current.displayName,
                defaultAssistantRaw = rawSetting,
                intentOrCommandSummary = intentSummary,
                resolvedCandidates = candidates,
                actualTargetComponent = targetComp,
                succeeded = false,
                permissionException = "SecurityException: ${e.message}",
                failureReason = "普通应用权限被系统拒绝（$permNote）。建议使用 Shizuku KEYCODE_ASSIST (219) 或 Shizuku Shell 方式绕过。"
            )
            WakeDiagnosticsStore.append(context, record)
            WakeOutcome(false, method, record, "权限被拒：${e.message ?: "SecurityException"}")
        } catch (e: ActivityNotFoundException) {
            val record = WakeDiagnosticRecord(
                timestamp = WakeDiagnosticsStore.nowTimestamp(),
                source = source,
                methodId = method.id,
                methodTitle = method.title,
                defaultAssistantDisplay = current.displayName,
                defaultAssistantRaw = rawSetting,
                intentOrCommandSummary = intentSummary,
                resolvedCandidates = candidates,
                actualTargetComponent = targetComp,
                succeeded = false,
                permissionException = "ActivityNotFoundException: ${e.message}",
                failureReason = "系统无法启动该 Intent（目标 Activity 不存在或已被禁用）。"
            )
            WakeDiagnosticsStore.append(context, record)
            WakeOutcome(false, method, record, "未找到可启动的目标组件")
        } catch (t: Throwable) {
            val record = WakeDiagnosticRecord(
                timestamp = WakeDiagnosticsStore.nowTimestamp(),
                source = source,
                methodId = method.id,
                methodTitle = method.title,
                defaultAssistantDisplay = current.displayName,
                defaultAssistantRaw = rawSetting,
                intentOrCommandSummary = intentSummary,
                resolvedCandidates = candidates,
                actualTargetComponent = targetComp,
                succeeded = false,
                permissionException = "${t.javaClass.simpleName}: ${t.message}",
                failureReason = "调用发生异常，可能受 OriginOS / Android 17 后台启动策略限制。"
            )
            WakeDiagnosticsStore.append(context, record)
            WakeOutcome(false, method, record, "唤醒异常：${t.javaClass.simpleName}")
        }
    }

    private fun invokeViaShizuku(
        context: Context,
        method: AssistantWakeMethod,
        current: CurrentAssistantStatus,
        rawSetting: String,
        source: String
    ): WakeOutcome {
        val argv = when (method) {
            AssistantWakeMethod.SHIZUKU_KEYCODE_ASSIST -> listOf("input", "keyevent", "219")
            AssistantWakeMethod.SHIZUKU_KEYCODE_VOICE_ASSIST -> listOf("input", "keyevent", "231")
            AssistantWakeMethod.SHIZUKU_AM_START_ASSIST ->
                buildShizukuAmCommand(Intent.ACTION_ASSIST, current.packageName)
            AssistantWakeMethod.SHIZUKU_AM_START_VOICE_ASSIST ->
                buildShizukuAmCommand(ACTION_VOICE_ASSIST, current.packageName)
            else -> listOf("input", "keyevent", "219")
        }

        val result = ShizukuAssistantBridge.executeAllowlistedCommand(context, argv)
        val cmdStr = argv.joinToString(" ")
        val targetDesc = when (method) {
            AssistantWakeMethod.SHIZUKU_KEYCODE_ASSIST ->
                "System PhoneWindowManager → KEYCODE_ASSIST (219) → VoiceInteractionManagerService"
            AssistantWakeMethod.SHIZUKU_KEYCODE_VOICE_ASSIST ->
                "System PhoneWindowManager → KEYCODE_VOICE_ASSIST (231) → VoiceInteractionManagerService"
            else ->
                "Shell UID=${result.uid ?: "?"} → $cmdStr"
        }

        val diagnosis = if (result.succeeded) {
            "Shizuku 执行成功（UID=${result.uid}, exit=${result.exitCode}${if (result.output.isNotBlank()) ", out=${result.output}" else ""}）。" +
                "若屏幕上未弹出悬浮层，请检查当前默认数字助理是否开启了后台自启动，以及系统是否允许按键唤醒。"
        } else {
            result.error ?: "Shizuku 执行失败"
        }

        val record = WakeDiagnosticRecord(
            timestamp = WakeDiagnosticsStore.nowTimestamp(),
            source = source,
            methodId = method.id,
            methodTitle = method.title,
            defaultAssistantDisplay = current.displayName,
            defaultAssistantRaw = rawSetting,
            intentOrCommandSummary = "Shizuku: $cmdStr",
            resolvedCandidates = emptyList(),
            actualTargetComponent = targetDesc,
            succeeded = result.succeeded,
            permissionException = if (result.succeeded) null else result.error,
            failureReason = diagnosis
        )
        WakeDiagnosticsStore.append(context, record)
        val msg = if (result.succeeded) "已通过 Shizuku 触发：${method.title}" else "Shizuku 触发失败：${result.error}"
        return WakeOutcome(result.succeeded, method, record, msg)
    }

    internal fun buildShizukuAmCommand(action: String, defaultPkg: String?): List<String> = buildList {
        add("am")
        add("start")
        add("--user")
        add("0")
        add("-a")
        add(action)
        if (!defaultPkg.isNullOrBlank()) {
            add("-p")
            add(defaultPkg)
        }
    }

    private fun buildIntentForMethod(
        pm: PackageManager,
        method: AssistantWakeMethod,
        current: CurrentAssistantStatus
    ): Intent? {
        val defaultPkg = current.packageName
        val baseFlags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION

        return when (method) {
            AssistantWakeMethod.ACTION_ASSIST_DEFAULT_PKG -> {
                if (defaultPkg.isNullOrBlank()) return null
                Intent(Intent.ACTION_ASSIST)
                    .setPackage(defaultPkg)
                    .putExtra(Intent.EXTRA_ASSIST_PACKAGE, defaultPkg)
                    .addFlags(baseFlags)
            }

            AssistantWakeMethod.ACTION_ASSIST_IMPLICIT ->
                Intent(Intent.ACTION_ASSIST).addFlags(baseFlags)

            AssistantWakeMethod.ACTION_VOICE_ASSIST_DEFAULT_PKG -> {
                if (defaultPkg.isNullOrBlank()) return null
                Intent(ACTION_VOICE_ASSIST)
                    .setPackage(defaultPkg)
                    .addFlags(baseFlags)
            }

            AssistantWakeMethod.ACTION_VOICE_ASSIST_IMPLICIT ->
                Intent(ACTION_VOICE_ASSIST).addFlags(baseFlags)

            AssistantWakeMethod.ACTION_VOICE_COMMAND_DEFAULT_PKG -> {
                if (defaultPkg.isNullOrBlank()) return null
                Intent(Intent.ACTION_VOICE_COMMAND)
                    .setPackage(defaultPkg)
                    .addFlags(baseFlags)
            }

            AssistantWakeMethod.ACTION_VOICE_COMMAND_IMPLICIT ->
                Intent(Intent.ACTION_VOICE_COMMAND).addFlags(baseFlags)

            AssistantWakeMethod.VOICE_SEARCH_HANDS_FREE -> {
                val scoped = defaultPkg?.let {
                    Intent(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE)
                        .setPackage(it)
                        .addFlags(baseFlags)
                }
                if (scoped != null && resolveBest(pm, scoped) != null) {
                    scoped
                } else {
                    Intent(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE).addFlags(baseFlags)
                }
            }

            AssistantWakeMethod.SEARCH_LONG_PRESS ->
                Intent(Intent.ACTION_SEARCH_LONG_PRESS).addFlags(baseFlags)

            else -> null
        }
    }

    private fun buildRawSettingSummary(current: CurrentAssistantStatus): String =
        "assistant=${current.assistantSettingRaw ?: "(空)"} | voice_interaction_service=${current.voiceServiceRaw ?: "(空)"}"

    private fun formatIntentSummary(intent: Intent): String = buildString {
        append("action=${intent.action}")
        intent.`package`?.let { append(", package=$it") }
        intent.component?.let { append(", component=${it.flattenToShortString()}") }
        append(", flags=0x${Integer.toHexString(intent.flags)}")
    }

    private fun formatResolveInfo(ri: ResolveInfo): String {
        val ai = ri.activityInfo ?: return ri.toString()
        val comp = ComponentName(ai.packageName, ai.name).flattenToShortString()
        val perm = ai.permission?.let { ", perm=$it" }.orEmpty()
        return "$comp (exported=${ai.exported}$perm)"
    }

    private fun queryCandidates(pm: PackageManager, intent: Intent): List<ResolveInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }

    private fun resolveBest(pm: PackageManager, intent: Intent): ResolveInfo? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }
}
