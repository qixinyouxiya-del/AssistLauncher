package com.assistant.opener.wake

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class WakeDiagnosticRecord(
    val timestamp: String,
    val source: String,
    val methodId: String,
    val methodTitle: String,
    val defaultAssistantDisplay: String,
    val defaultAssistantRaw: String,
    val intentOrCommandSummary: String,
    val resolvedCandidates: List<String>,
    val actualTargetComponent: String?,
    val succeeded: Boolean,
    val permissionException: String?,
    val failureReason: String?,
    val recordId: String = UUID.randomUUID().toString(),
    val statusBadgeOverride: String? = null,
    val systemAccepted: Boolean? = null,
    val windowFocusLost: Boolean? = null,
    val lifecycleTrace: List<String> = emptyList()
) {
    fun formatDetailed(): String = buildString {
        val statusIcon = statusBadgeOverride ?: if (succeeded) "✅ 已发出调用" else "❌ 失败"
        append("[$timestamp] $statusIcon · 来源：$source\n")
        append("方式：$methodTitle ($methodId)\n")
        append("当前默认助理：$defaultAssistantDisplay\n")
        append("系统配置值：$defaultAssistantRaw\n")
        append("调用详情：$intentOrCommandSummary\n")

        if (systemAccepted != null) {
            val acceptedText = if (systemAccepted) "true（系统已受理请求，不等同于助理已弹出）" else "false（系统拒绝或无活跃 VoiceInteractionService）"
            append("系统是否受理 (showAssist)：$acceptedText\n")
        }
        if (windowFocusLost != null) {
            val focusText = if (windowFocusLost) "是（观察到窗口失焦，仅作参考信号，不等同于助理已弹出）" else "否（观察窗口内未发生失焦）"
            append("窗口是否失焦：$focusText\n")
        }
        if (lifecycleTrace.isNotEmpty()) {
            append("Activity 生命周期与焦点轨迹：\n")
            lifecycleTrace.forEach { step ->
                append("  • $step\n")
            }
        }

        if (resolvedCandidates.isNotEmpty()) {
            append("Intent 解析候选 (${resolvedCandidates.size})：\n")
            resolvedCandidates.forEachIndexed { idx, cand ->
                append("  ${idx + 1}. $cand\n")
            }
        } else if (systemAccepted == null) {
            append("Intent 解析候选：无匹配 Activity（或为 Shizuku 系统级事件）\n")
        }

        append("实际目标组件：${actualTargetComponent ?: "(无)"}\n")
        if (!permissionException.isNullOrBlank()) {
            append("权限/异常信息：$permissionException\n")
        }
        if (!failureReason.isNullOrBlank()) {
            append("诊断结论：$failureReason\n")
        }
    }.trimEnd()
}

object WakeDiagnosticsStore {

    private const val PREFS_NAME = "assistant_wake_diagnostics"
    private const val KEY_LOGS_JSON = "logs_json"
    private const val MAX_RECORDS = 30

    @Synchronized
    fun append(context: Context, record: WakeDiagnosticRecord) {
        val current = getAll(context).toMutableList()
        current.add(0, record)
        saveAll(context, current.take(MAX_RECORDS))
    }

    /**
     * Inserts or updates an existing diagnostic record in-place (used by showAssist telemetry
     * to append post-call focus loss and lifecycle transitions without creating duplicate entries).
     */
    @Synchronized
    fun upsert(context: Context, record: WakeDiagnosticRecord) {
        val current = getAll(context).toMutableList()
        val index = current.indexOfFirst { it.recordId == record.recordId }
        if (index >= 0) {
            current[index] = record
        } else {
            current.add(0, record)
        }
        saveAll(context, current.take(MAX_RECORDS))
    }

    @Synchronized
    fun getAll(context: Context): List<WakeDiagnosticRecord> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LOGS_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val candsJson = obj.optJSONArray("resolvedCandidates")
                    val cands = buildList {
                        if (candsJson != null) {
                            for (j in 0 until candsJson.length()) {
                                add(candsJson.optString(j))
                            }
                        }
                    }
                    val traceJson = obj.optJSONArray("lifecycleTrace")
                    val trace = buildList {
                        if (traceJson != null) {
                            for (j in 0 until traceJson.length()) {
                                add(traceJson.optString(j))
                            }
                        }
                    }
                    val sysAccepted = if (obj.has("systemAccepted") && !obj.isNull("systemAccepted")) {
                        obj.optBoolean("systemAccepted")
                    } else null
                    val focusLost = if (obj.has("windowFocusLost") && !obj.isNull("windowFocusLost")) {
                        obj.optBoolean("windowFocusLost")
                    } else null

                    add(
                        WakeDiagnosticRecord(
                            recordId = obj.optString("recordId").ifBlank { UUID.randomUUID().toString() },
                            timestamp = obj.optString("timestamp"),
                            source = obj.optString("source"),
                            methodId = obj.optString("methodId"),
                            methodTitle = obj.optString("methodTitle"),
                            defaultAssistantDisplay = obj.optString("defaultAssistantDisplay"),
                            defaultAssistantRaw = obj.optString("defaultAssistantRaw"),
                            intentOrCommandSummary = obj.optString("intentOrCommandSummary"),
                            resolvedCandidates = cands,
                            actualTargetComponent = obj.optString("actualTargetComponent").ifBlank { null },
                            succeeded = obj.optBoolean("succeeded"),
                            permissionException = obj.optString("permissionException").ifBlank { null },
                            failureReason = obj.optString("failureReason").ifBlank { null },
                            statusBadgeOverride = obj.optString("statusBadgeOverride").ifBlank { null },
                            systemAccepted = sysAccepted,
                            windowFocusLost = focusLost,
                            lifecycleTrace = trace
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_LOGS_JSON)
            .apply()
    }

    fun formatAllForExport(records: List<WakeDiagnosticRecord>): String {
        if (records.isEmpty()) return "暂无调用诊断日志。"
        return records.joinToString("\n----------------------------------------\n") { it.formatDetailed() }
    }

    fun nowTimestamp(): String =
        SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Date())

    private fun saveAll(context: Context, records: List<WakeDiagnosticRecord>) {
        val arr = JSONArray()
        for (r in records) {
            val obj = JSONObject()
            obj.put("recordId", r.recordId)
            obj.put("timestamp", r.timestamp)
            obj.put("source", r.source)
            obj.put("methodId", r.methodId)
            obj.put("methodTitle", r.methodTitle)
            obj.put("defaultAssistantDisplay", r.defaultAssistantDisplay)
            obj.put("defaultAssistantRaw", r.defaultAssistantRaw)
            obj.put("intentOrCommandSummary", r.intentOrCommandSummary)
            val cands = JSONArray()
            r.resolvedCandidates.forEach { cands.put(it) }
            obj.put("resolvedCandidates", cands)
            obj.put("actualTargetComponent", r.actualTargetComponent ?: "")
            obj.put("succeeded", r.succeeded)
            obj.put("permissionException", r.permissionException ?: "")
            obj.put("failureReason", r.failureReason ?: "")
            obj.put("statusBadgeOverride", r.statusBadgeOverride ?: "")
            if (r.systemAccepted != null) obj.put("systemAccepted", r.systemAccepted)
            if (r.windowFocusLost != null) obj.put("windowFocusLost", r.windowFocusLost)
            val traceArr = JSONArray()
            r.lifecycleTrace.forEach { traceArr.put(it) }
            obj.put("lifecycleTrace", traceArr)
            arr.put(obj)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LOGS_JSON, arr.toString())
            .apply()
    }
}
