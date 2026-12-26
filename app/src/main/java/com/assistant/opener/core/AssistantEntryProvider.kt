package com.assistant.opener.core

import android.content.ComponentName
import android.content.Intent
import android.provider.Settings

enum class EntryStatus(val label: String) {
    AVAILABLE("可直接打开"),
    PERMISSION_PROTECTED("需系统权限/ADB"),
    NOT_FOUND("当前系统无此入口")
}

data class LaunchEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: String,
    val priority: Int = 20,
    val preferredRoms: Set<RomFamily> = emptySet(),
    val adbCommand: String,
    val intentFactory: () -> Intent
)

data class ProbedEntry(
    val entry: LaunchEntry,
    val status: EntryStatus,
    val resolvedComponent: String?,
    val requiredPermission: String?,
    val isPinnedWorking: Boolean = false
)

object AdbCommandBuilder {

    fun startAction(action: String, extras: Map<String, String> = emptyMap()): String {
        val sb = StringBuilder("adb shell am start -a ").append(shellToken(action))
        extras.forEach { (key, value) ->
            sb.append(" --es ").append(shellToken(key)).append(' ').append(shellToken(value))
        }
        return sb.toString()
    }

    fun startComponent(
        packageName: String,
        className: String,
        action: String? = null,
        extras: Map<String, String> = emptyMap()
    ): String {
        val sb = StringBuilder("adb shell am start")
        if (!action.isNullOrBlank()) {
            sb.append(" -a ").append(shellToken(action))
        }
        sb.append(" -n ").append(shellToken("$packageName/$className"))
        extras.forEach { (key, value) ->
            sb.append(" --es ").append(shellToken(key)).append(' ').append(shellToken(value))
        }
        return sb.toString()
    }

    fun forceSetAssistant(
        packageName: String,
        voiceInteractionComponent: String?,
        assistActivityComponent: String?
    ): String {
        val lines = mutableListOf<String>()
        lines += "adb shell cmd role add-role-holder --user 0 android.app.role.ASSISTANT ${shellToken(packageName)}"
        val targetComponent = voiceInteractionComponent ?: assistActivityComponent
        if (!targetComponent.isNullOrBlank()) {
            lines += "adb shell settings put secure assistant ${shellToken(targetComponent)}"
        }
        if (!voiceInteractionComponent.isNullOrBlank()) {
            lines += "adb shell settings put secure voice_interaction_service ${shellToken(voiceInteractionComponent)}"
        }
        return lines.joinToString("\n")
    }

    internal fun shellToken(raw: String): String {
        val safe = raw.all { it.isLetterOrDigit() || it in "._/:-" }
        return if (safe && raw.isNotEmpty()) raw else "'${raw.replace("'", "'\"'\"'")}'"
    }
}

object EntryRanker {

    fun rank(
        entries: List<ProbedEntry>,
        romFamily: RomFamily
    ): List<ProbedEntry> {
        return entries.sortedWith(
            compareBy<ProbedEntry>(
                { if (it.isPinnedWorking && it.status != EntryStatus.NOT_FOUND) 0 else 1 },
                { statusWeight(it.status) },
                { it.entry.priority },
                { if (it.entry.preferredRoms.isEmpty() || romFamily in it.entry.preferredRoms) 0 else 1 },
                { if (romFamily in it.entry.preferredRoms) 0 else 1 }
            )
        )
    }

    private fun statusWeight(status: EntryStatus): Int = when (status) {
        EntryStatus.AVAILABLE -> 0
        EntryStatus.PERMISSION_PROTECTED -> 1
        EntryStatus.NOT_FOUND -> 2
    }
}

object AssistantEntryProvider {

    const val ACTION_MANAGE_DEFAULT_APP = "android.intent.action.MANAGE_DEFAULT_APP"
    const val EXTRA_ROLE_NAME = "android.intent.extra.ROLE_NAME"
    const val ROLE_ASSISTANT = "android.app.role.ASSISTANT"
    const val EXTRA_SHOW_FRAGMENT = ":settings:show_fragment"

    fun buildAllEntries(): List<LaunchEntry> = listOf(
        LaunchEntry(
            id = "aosp_voice_input_settings",
            title = "原生「数字助理与语音输入」设置（首选）",
            subtitle = "Settings.ACTION_VOICE_INPUT_SETTINGS — 绝大多数国产系统均保留此隐藏入口",
            category = "推荐直达",
            priority = 5,
            adbCommand = AdbCommandBuilder.startAction(Settings.ACTION_VOICE_INPUT_SETTINGS),
            intentFactory = {
                Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ),
        LaunchEntry(
            id = "aosp_manage_assist_activity",
            title = "直连 AOSP ManageAssistActivity",
            subtitle = "com.android.settings/.Settings\$ManageAssistActivity（绕过隐式 Intent 拦截）",
            category = "推荐直达",
            priority = 10,
            adbCommand = AdbCommandBuilder.startComponent(
                "com.android.settings",
                "com.android.settings.Settings\$ManageAssistActivity"
            ),
            intentFactory = {
                Intent().setComponent(
                    ComponentName(
                        "com.android.settings",
                        "com.android.settings.Settings\$ManageAssistActivity"
                    )
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ),
        LaunchEntry(
            id = "oplus_subsettings_manage_assist",
            title = "ColorOS / 一加 / 真我 专属数字助理页",
            subtitle = "com.oplus.settings.OplusSubSettings → ManageAssist",
            category = "厂商专属",
            priority = 10,
            preferredRoms = setOf(RomFamily.OPPO_COLOROS),
            adbCommand = AdbCommandBuilder.startComponent(
                "com.android.settings",
                "com.oplus.settings.OplusSubSettings",
                extras = mapOf(EXTRA_SHOW_FRAGMENT to "com.android.settings.applications.assist.ManageAssist")
            ),
            intentFactory = {
                Intent().setComponent(
                    ComponentName("com.android.settings", "com.oplus.settings.OplusSubSettings")
                )
                    .putExtra(EXTRA_SHOW_FRAGMENT, "com.android.settings.applications.assist.ManageAssist")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ),
        LaunchEntry(
            id = "oplus_subsettings_assist_picker",
            title = "ColorOS / 一加 / 真我 默认助理选择器",
            subtitle = "com.oplus.settings.OplusSubSettings → DefaultAssistPicker",
            category = "厂商专属",
            priority = 12,
            preferredRoms = setOf(RomFamily.OPPO_COLOROS),
            adbCommand = AdbCommandBuilder.startComponent(
                "com.android.settings",
                "com.oplus.settings.OplusSubSettings",
                extras = mapOf(EXTRA_SHOW_FRAGMENT to "com.android.settings.applications.defaultapps.DefaultAssistPicker")
            ),
            intentFactory = {
                Intent().setComponent(
                    ComponentName("com.android.settings", "com.oplus.settings.OplusSubSettings")
                )
                    .putExtra(EXTRA_SHOW_FRAGMENT, "com.android.settings.applications.defaultapps.DefaultAssistPicker")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ),
        LaunchEntry(
            id = "huawei_manage_assist",
            title = "华为 HarmonyOS / EMUI 数字助理页",
            subtitle = "com.android.settings/com.huawei.settings.Settings\$ManageAssistActivity",
            category = "厂商专属",
            priority = 10,
            preferredRoms = setOf(RomFamily.HUAWEI_HARMONY),
            adbCommand = AdbCommandBuilder.startComponent(
                "com.android.settings",
                "com.huawei.settings.Settings\$ManageAssistActivity"
            ),
            intentFactory = {
                Intent().setComponent(
                    ComponentName(
                        "com.android.settings",
                        "com.huawei.settings.Settings\$ManageAssistActivity"
                    )
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ),
        LaunchEntry(
            id = "honor_manage_assist",
            title = "荣耀 MagicOS 数字助理页",
            subtitle = "com.hihonor.settings/com.android.settings.Settings\$ManageAssistActivity",
            category = "厂商专属",
            priority = 10,
            preferredRoms = setOf(RomFamily.HONOR_MAGICOS),
            adbCommand = AdbCommandBuilder.startComponent(
                "com.hihonor.settings",
                "com.android.settings.Settings\$ManageAssistActivity"
            ),
            intentFactory = {
                Intent().setComponent(
                    ComponentName(
                        "com.hihonor.settings",
                        "com.android.settings.Settings\$ManageAssistActivity"
                    )
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ),
        LaunchEntry(
            id = "aosp_subsettings_manage_assist",
            title = "AOSP SubSettings 注入（数字助理页）",
            subtitle = "com.android.settings/.SubSettings → ManageAssist",
            category = "深度注入",
            priority = 15,
            adbCommand = AdbCommandBuilder.startComponent(
                "com.android.settings",
                "com.android.settings.SubSettings",
                extras = mapOf(EXTRA_SHOW_FRAGMENT to "com.android.settings.applications.assist.ManageAssist")
            ),
            intentFactory = {
                Intent().setComponent(
                    ComponentName("com.android.settings", "com.android.settings.SubSettings")
                )
                    .putExtra(EXTRA_SHOW_FRAGMENT, "com.android.settings.applications.assist.ManageAssist")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ),
        LaunchEntry(
            id = "aosp_subsettings_default_assist_picker",
            title = "AOSP SubSettings 注入（直接选助理）",
            subtitle = "com.android.settings/.SubSettings → DefaultAssistPicker",
            category = "深度注入",
            priority = 16,
            adbCommand = AdbCommandBuilder.startComponent(
                "com.android.settings",
                "com.android.settings.SubSettings",
                extras = mapOf(EXTRA_SHOW_FRAGMENT to "com.android.settings.applications.defaultapps.DefaultAssistPicker")
            ),
            intentFactory = {
                Intent().setComponent(
                    ComponentName("com.android.settings", "com.android.settings.SubSettings")
                )
                    .putExtra(EXTRA_SHOW_FRAGMENT, "com.android.settings.applications.defaultapps.DefaultAssistPicker")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ),
        LaunchEntry(
            id = "role_manage_default_app",
            title = "Android RoleManager 默认数字助理",
            subtitle = "ACTION_MANAGE_DEFAULT_APP (ROLE_ASSISTANT)",
            category = "角色管理",
            priority = 20,
            adbCommand = AdbCommandBuilder.startAction(
                ACTION_MANAGE_DEFAULT_APP,
                mapOf(EXTRA_ROLE_NAME to ROLE_ASSISTANT)
            ),
            intentFactory = {
                Intent(ACTION_MANAGE_DEFAULT_APP)
                    .putExtra(EXTRA_ROLE_NAME, ROLE_ASSISTANT)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ),
        LaunchEntry(
            id = "google_perm_controller_default_assist",
            title = "Google PermissionController 助理选择器",
            subtitle = "com.google.android.permissioncontroller → DefaultAppActivity",
            category = "角色管理",
            priority = 22,
            adbCommand = AdbCommandBuilder.startComponent(
                "com.google.android.permissioncontroller",
                "com.android.permissioncontroller.role.ui.DefaultAppActivity",
                action = ACTION_MANAGE_DEFAULT_APP,
                extras = mapOf(EXTRA_ROLE_NAME to ROLE_ASSISTANT)
            ),
            intentFactory = {
                Intent(ACTION_MANAGE_DEFAULT_APP)
                    .setComponent(
                        ComponentName(
                            "com.google.android.permissioncontroller",
                            "com.android.permissioncontroller.role.ui.DefaultAppActivity"
                        )
                    )
                    .putExtra(EXTRA_ROLE_NAME, ROLE_ASSISTANT)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ),
        LaunchEntry(
            id = "aosp_perm_controller_default_assist",
            title = "AOSP PermissionController 助理选择器",
            subtitle = "com.android.permissioncontroller → DefaultAppActivity",
            category = "角色管理",
            priority = 23,
            adbCommand = AdbCommandBuilder.startComponent(
                "com.android.permissioncontroller",
                "com.android.permissioncontroller.role.ui.DefaultAppActivity",
                action = ACTION_MANAGE_DEFAULT_APP,
                extras = mapOf(EXTRA_ROLE_NAME to ROLE_ASSISTANT)
            ),
            intentFactory = {
                Intent(ACTION_MANAGE_DEFAULT_APP)
                    .setComponent(
                        ComponentName(
                            "com.android.permissioncontroller",
                            "com.android.permissioncontroller.role.ui.DefaultAppActivity"
                        )
                    )
                    .putExtra(EXTRA_ROLE_NAME, ROLE_ASSISTANT)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ),
        LaunchEntry(
            id = "aosp_manage_default_apps",
            title = "原生「默认应用」总览页",
            subtitle = "Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS（含数字助理入口）",
            category = "通用兜底",
            priority = 30,
            adbCommand = AdbCommandBuilder.startAction(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
            intentFactory = {
                Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ),
        LaunchEntry(
            id = "aosp_manage_default_apps_explicit",
            title = "显式 AOSP ManageDefaultAppsActivity",
            subtitle = "com.android.settings/.Settings\$ManageDefaultAppsActivity",
            category = "通用兜底",
            priority = 32,
            adbCommand = AdbCommandBuilder.startComponent(
                "com.android.settings",
                "com.android.settings.Settings\$ManageDefaultAppsActivity"
            ),
            intentFactory = {
                Intent().setComponent(
                    ComponentName(
                        "com.android.settings",
                        "com.android.settings.Settings\$ManageDefaultAppsActivity"
                    )
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ),
        LaunchEntry(
            id = "miui_default_app_settings",
            title = "小米 HyperOS / MIUI 默认应用设置",
            subtitle = "com.android.settings/.applications.DefaultAppSettingsActivity",
            category = "厂商专属",
            priority = 35,
            preferredRoms = setOf(RomFamily.XIAOMI_HYPEROS),
            adbCommand = AdbCommandBuilder.startComponent(
                "com.android.settings",
                "com.android.settings.applications.DefaultAppSettingsActivity"
            ),
            intentFactory = {
                Intent().setComponent(
                    ComponentName(
                        "com.android.settings",
                        "com.android.settings.applications.DefaultAppSettingsActivity"
                    )
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ),
        LaunchEntry(
            id = "miui_preferred_settings",
            title = "MIUI 传统默认应用页",
            subtitle = "com.android.settings/.applications.PreferredSettings",
            category = "厂商专属",
            priority = 36,
            preferredRoms = setOf(RomFamily.XIAOMI_HYPEROS),
            adbCommand = AdbCommandBuilder.startComponent(
                "com.android.settings",
                "com.android.settings.applications.PreferredSettings"
            ),
            intentFactory = {
                Intent().setComponent(
                    ComponentName(
                        "com.android.settings",
                        "com.android.settings.applications.PreferredSettings"
                    )
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        ),
        LaunchEntry(
            id = "vivo_default_apps",
            title = "vivo / OriginOS 默认应用设置",
            subtitle = "com.android.settings/com.vivo.settings.applications.DefaultAppsActivity",
            category = "厂商专属",
            priority = 35,
            preferredRoms = setOf(RomFamily.VIVO_ORIGINOS),
            adbCommand = AdbCommandBuilder.startComponent(
                "com.android.settings",
                "com.vivo.settings.applications.DefaultAppsActivity"
            ),
            intentFactory = {
                Intent().setComponent(
                    ComponentName(
                        "com.android.settings",
                        "com.vivo.settings.applications.DefaultAppsActivity"
                    )
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    )
}
