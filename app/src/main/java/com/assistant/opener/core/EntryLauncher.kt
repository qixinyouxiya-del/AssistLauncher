package com.assistant.opener.core

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build

sealed class LaunchResult {
    data class Success(val entryTitle: String, val entryId: String) : LaunchResult()
    data class Failure(val reason: String, val triedCount: Int) : LaunchResult()
}

object AppPreferences {
    private const val PREFS_NAME = "assistant_opener_prefs"
    internal const val LEGACY_KEY_AUTO_LAUNCH = "auto_launch_on_open"
    internal const val LEGACY_DEFAULT_WAKE_METHOD_ID = "auto_smart"
    const val DEFAULT_WAKE_METHOD_ID = "activity_show_assist"
    internal const val KEY_MIGRATION_VERSION = "prefs_migration_version"
    internal const val CURRENT_MIGRATION_VERSION = 4
    private const val KEY_LAST_WORKING_ENTRY = "last_working_entry_id"
    internal const val KEY_WAKE_METHOD_ID = "selected_wake_method_id"
    private const val KEY_PREFER_SHIZUKU_AUTO = "prefer_shizuku_in_auto"
    private const val KEY_SHOW_ASSIST_INVOKE_DELAY_MS = "show_assist_invoke_delay_ms"
    private const val KEY_SHOW_ASSIST_EXIT_DELAY_MS = "show_assist_exit_delay_ms"
    private const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"
    internal const val KEY_SHOW_DEBUG_TIPS = "show_debug_tips"
    private const val KEY_LAST_KNOWN_ASSISTANT_NAME = "last_known_assistant_name"

    const val DEFAULT_SHOW_ASSIST_INVOKE_DELAY_MS = 150
    const val DEFAULT_SHOW_ASSIST_EXIT_DELAY_MS = 1750
    const val MIN_SHOW_ASSIST_INVOKE_DELAY_MS = 0
    const val MAX_SHOW_ASSIST_INVOKE_DELAY_MS = 1000
    const val STEP_SHOW_ASSIST_INVOKE_DELAY_MS = 50
    const val MIN_SHOW_ASSIST_EXIT_DELAY_MS = 500
    const val MAX_SHOW_ASSIST_EXIT_DELAY_MS = 4000
    const val STEP_SHOW_ASSIST_EXIT_DELAY_MS = 250

    /**
     * Runs idempotent preference migrations on upgrade:
     * - Clears legacy "auto_launch_on_open" lockout flag from v1.0–v2.1.
     * - Migrates legacy default wake strategy ("auto_smart" or unset) to Scheme 13 ("activity_show_assist"),
     *   while preserving any specific wake method explicitly chosen by the user.
     * - Ensures debug toast tips default to false on upgrade to consumer v2.5.0.
     * Returns true if a previously enabled auto-launch flag was found and reset.
     */
    fun migrateLegacyPreferences(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return migrateLegacyPreferences(prefs)
    }

    internal fun migrateLegacyPreferences(prefs: android.content.SharedPreferences): Boolean {
        val hadLegacyEnabled = prefs.getBoolean(LEGACY_KEY_AUTO_LAUNCH, false)
        val hasLegacyKey = prefs.contains(LEGACY_KEY_AUTO_LAUNCH)
        val migratedVersion = prefs.getInt(KEY_MIGRATION_VERSION, 0)
        if (hasLegacyKey || migratedVersion < CURRENT_MIGRATION_VERSION) {
            val editor = prefs.edit()
                .remove(LEGACY_KEY_AUTO_LAUNCH)
                .putInt(KEY_MIGRATION_VERSION, CURRENT_MIGRATION_VERSION)

            if (migratedVersion < 3) {
                val existingWake = prefs.getString(KEY_WAKE_METHOD_ID, null)
                if (existingWake.isNullOrBlank() || existingWake == LEGACY_DEFAULT_WAKE_METHOD_ID) {
                    editor.putString(KEY_WAKE_METHOD_ID, DEFAULT_WAKE_METHOD_ID)
                }
            }
            if (migratedVersion < 4 && !prefs.contains(KEY_SHOW_DEBUG_TIPS)) {
                editor.putBoolean(KEY_SHOW_DEBUG_TIPS, false)
            }
            editor.apply()
        }
        return hadLegacyEnabled
    }

    fun isOnboardingCompleted(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ONBOARDING_COMPLETED, false)

    fun setOnboardingCompleted(context: Context, completed: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ONBOARDING_COMPLETED, completed)
            .apply()
    }

    fun isShowDebugTipsEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SHOW_DEBUG_TIPS, false)

    fun setShowDebugTipsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SHOW_DEBUG_TIPS, enabled)
            .apply()
    }

    fun getLastKnownAssistantName(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_KNOWN_ASSISTANT_NAME, null)
            ?.takeIf { it.isNotBlank() }

    fun saveLastKnownAssistantName(context: Context, name: String) {
        if (name.isBlank()) return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_KNOWN_ASSISTANT_NAME, name)
            .apply()
    }

    fun getLastWorkingEntryId(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_WORKING_ENTRY, null)

    fun saveLastWorkingEntryId(context: Context, entryId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_WORKING_ENTRY, entryId)
            .apply()
    }

    fun getSelectedWakeMethodId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        migrateLegacyPreferences(prefs)
        val saved = prefs.getString(KEY_WAKE_METHOD_ID, null)
        return if (saved.isNullOrBlank()) DEFAULT_WAKE_METHOD_ID else saved
    }

    fun saveSelectedWakeMethodId(context: Context, methodId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_WAKE_METHOD_ID, methodId)
            .putInt(KEY_MIGRATION_VERSION, CURRENT_MIGRATION_VERSION)
            .apply()
    }

    fun isPreferShizukuInAuto(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PREFER_SHIZUKU_AUTO, true)

    fun setPreferShizukuInAuto(context: Context, prefer: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PREFER_SHIZUKU_AUTO, prefer)
            .apply()
    }

    internal fun snapToStep(raw: Int, min: Int, max: Int, step: Int): Int {
        val clamped = raw.coerceIn(min, max)
        val steps = ((clamped - min) + step / 2) / step
        return (min + steps * step).coerceIn(min, max)
    }

    fun getShowAssistInvokeDelayMs(context: Context): Int {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_SHOW_ASSIST_INVOKE_DELAY_MS, DEFAULT_SHOW_ASSIST_INVOKE_DELAY_MS)
        return snapToStep(raw, MIN_SHOW_ASSIST_INVOKE_DELAY_MS, MAX_SHOW_ASSIST_INVOKE_DELAY_MS, STEP_SHOW_ASSIST_INVOKE_DELAY_MS)
    }

    fun setShowAssistInvokeDelayMs(context: Context, delayMs: Int) {
        val snapped = snapToStep(delayMs, MIN_SHOW_ASSIST_INVOKE_DELAY_MS, MAX_SHOW_ASSIST_INVOKE_DELAY_MS, STEP_SHOW_ASSIST_INVOKE_DELAY_MS)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_SHOW_ASSIST_INVOKE_DELAY_MS, snapped)
            .apply()
    }

    fun getShowAssistExitDelayMs(context: Context): Int {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_SHOW_ASSIST_EXIT_DELAY_MS, DEFAULT_SHOW_ASSIST_EXIT_DELAY_MS)
        return snapToStep(raw, MIN_SHOW_ASSIST_EXIT_DELAY_MS, MAX_SHOW_ASSIST_EXIT_DELAY_MS, STEP_SHOW_ASSIST_EXIT_DELAY_MS)
    }

    fun setShowAssistExitDelayMs(context: Context, delayMs: Int) {
        val snapped = snapToStep(delayMs, MIN_SHOW_ASSIST_EXIT_DELAY_MS, MAX_SHOW_ASSIST_EXIT_DELAY_MS, STEP_SHOW_ASSIST_EXIT_DELAY_MS)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_SHOW_ASSIST_EXIT_DELAY_MS, snapped)
            .apply()
    }
}

object EntryLauncher {

    fun probeAllEntries(context: Context, romFamily: RomFamily): List<ProbedEntry> {
        val pm = context.packageManager
        val pinnedId = AppPreferences.getLastWorkingEntryId(context)
        val probed = AssistantEntryProvider.buildAllEntries().map { entry ->
            probeSingle(pm, entry, pinnedId == entry.id)
        }
        return EntryRanker.rank(probed, romFamily)
    }

    private fun probeSingle(
        pm: PackageManager,
        entry: LaunchEntry,
        isPinnedWorking: Boolean
    ): ProbedEntry {
        val intent = entry.intentFactory()
        val activityInfo = resolveActivityInfo(pm, intent)
            ?: return ProbedEntry(
                entry = entry,
                status = EntryStatus.NOT_FOUND,
                resolvedComponent = null,
                requiredPermission = null,
                isPinnedWorking = isPinnedWorking
            )

        val resolvedComp = ComponentName(activityInfo.packageName, activityInfo.name).flattenToShortString()
        val status = if (activityInfo.exported && activityInfo.permission.isNullOrBlank()) {
            EntryStatus.AVAILABLE
        } else {
            EntryStatus.PERMISSION_PROTECTED
        }

        return ProbedEntry(
            entry = entry,
            status = status,
            resolvedComponent = resolvedComp,
            requiredPermission = activityInfo.permission,
            isPinnedWorking = isPinnedWorking
        )
    }

    fun launchBestAvailable(context: Context, romFamily: RomFamily): LaunchResult {
        val ranked = probeAllEntries(context, romFamily)
        val candidates = ranked.filter { it.status == EntryStatus.AVAILABLE }
            .ifEmpty { ranked.filter { it.status != EntryStatus.NOT_FOUND } }

        var tried = 0
        var lastError = "未在当前系统找到可直接打开的数字助理设置入口"

        for (candidate in candidates) {
            tried++
            val result = launchEntry(context, candidate.entry)
            if (result is LaunchResult.Success) {
                return result
            } else if (result is LaunchResult.Failure) {
                lastError = result.reason
            }
        }

        return LaunchResult.Failure(lastError, tried)
    }

    fun launchEntry(context: Context, entry: LaunchEntry): LaunchResult {
        return try {
            val intent = entry.intentFactory()
            context.startActivity(intent)
            AppPreferences.saveLastWorkingEntryId(context, entry.id)
            LaunchResult.Success(entry.title, entry.id)
        } catch (e: SecurityException) {
            LaunchResult.Failure("系统拒绝访问该隐藏页面（需系统权限或 ADB）：${e.localizedMessage ?: "SecurityException"}", 1)
        } catch (e: ActivityNotFoundException) {
            LaunchResult.Failure("当前系统未找到对应页面：${e.localizedMessage ?: "ActivityNotFoundException"}", 1)
        } catch (e: Throwable) {
            LaunchResult.Failure("打开失败：${e.localizedMessage ?: e.javaClass.simpleName}", 1)
        }
    }

    fun launchDiscoveredActivity(context: Context, activity: DiscoveredActivity): LaunchResult {
        return try {
            context.startActivity(activity.toLaunchIntent())
            LaunchResult.Success(activity.label, activity.shortComponent)
        } catch (e: SecurityException) {
            LaunchResult.Failure("系统拦截了该页面（exported=${activity.exported}），请点击右侧复制 ADB 命令启动", 1)
        } catch (e: ActivityNotFoundException) {
            LaunchResult.Failure("无法启动：页面不存在或已被禁用", 1)
        } catch (e: Throwable) {
            LaunchResult.Failure("启动失败：${e.localizedMessage ?: e.javaClass.simpleName}", 1)
        }
    }

    private fun resolveActivityInfo(pm: PackageManager, intent: Intent): ActivityInfo? {
        val explicitComp = intent.component
        if (explicitComp != null) {
            val info = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getActivityInfo(explicitComp, PackageManager.ComponentInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getActivityInfo(explicitComp, 0)
                }
            }.getOrNull()
            if (info != null) return info
        }

        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        return resolved?.activityInfo
    }
}
