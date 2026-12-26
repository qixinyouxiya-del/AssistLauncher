package com.assistant.opener.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.provider.Settings

enum class AssistantReadState {
    CONFIGURED,
    NOT_SET,
    UNREADABLE
}

data class CurrentAssistantStatus(
    val readState: AssistantReadState,
    val assistantSettingRaw: String?,
    val voiceServiceRaw: String?,
    val displayName: String,
    val packageName: String?,
    val appIcon: Drawable? = null
) {
    val isConfigured: Boolean
        get() = readState == AssistantReadState.CONFIGURED
}

data class InstalledAssistantApp(
    val packageName: String,
    val appLabel: String,
    val icon: Drawable?,
    val voiceInteractionComponent: String?,
    val assistActivityComponent: String?,
    val isCurrentDefault: Boolean
) {
    val adbForceCommand: String
        get() = AdbCommandBuilder.forceSetAssistant(
            packageName = packageName,
            voiceInteractionComponent = voiceInteractionComponent,
            assistActivityComponent = assistActivityComponent
        )
}

object AssistantStatusInspector {

    /**
     * Lightweight read of the current system default digital assistant.
     * Distinguishes CONFIGURED, NOT_SET, and UNREADABLE without scanning all installed apps.
     */
    fun inspectCurrentAssistant(context: Context): CurrentAssistantStatus {
        val resolver = context.contentResolver
        var readFailureCount = 0

        val assistantRaw = try {
            Settings.Secure.getString(resolver, "assistant")?.takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            readFailureCount++
            null
        }

        val voiceServiceRaw = try {
            Settings.Secure.getString(resolver, "voice_interaction_service")?.takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            readFailureCount++
            null
        }

        val primaryRaw = assistantRaw ?: voiceServiceRaw
        if (primaryRaw.isNullOrBlank()) {
            return if (readFailureCount >= 2) {
                CurrentAssistantStatus(
                    readState = AssistantReadState.UNREADABLE,
                    assistantSettingRaw = null,
                    voiceServiceRaw = null,
                    displayName = "暂时无法读取",
                    packageName = null,
                    appIcon = null
                )
            } else {
                CurrentAssistantStatus(
                    readState = AssistantReadState.NOT_SET,
                    assistantSettingRaw = null,
                    voiceServiceRaw = null,
                    displayName = "尚未设置数字助理",
                    packageName = null,
                    appIcon = null
                )
            }
        }

        val component = ComponentName.unflattenFromString(primaryRaw)
        val pkg = component?.packageName ?: primaryRaw.substringBefore('/')
        val appLabel = resolveAppLabel(context.packageManager, pkg) ?: pkg
        val appIcon = runCatching { context.packageManager.getApplicationIcon(pkg) }.getOrNull()

        return CurrentAssistantStatus(
            readState = AssistantReadState.CONFIGURED,
            assistantSettingRaw = assistantRaw,
            voiceServiceRaw = voiceServiceRaw,
            displayName = appLabel,
            packageName = pkg,
            appIcon = appIcon
        )
    }

    /**
     * Full scan of assistant-capable apps on the device.
     * Only invoked on-demand inside Advanced Settings & Debugging (never on Home screen startup).
     */
    fun listInstalledAssistants(
        context: Context,
        currentStatus: CurrentAssistantStatus
    ): List<InstalledAssistantApp> {
        val pm = context.packageManager
        val voiceMap = linkedMapOf<String, String>()
        val assistActivityMap = linkedMapOf<String, String>()

        val voiceIntent = Intent("android.service.voice.VoiceInteractionService")
        val voiceServices = queryServicesCompat(pm, voiceIntent)
        for (ri in voiceServices) {
            val svc = ri.serviceInfo ?: continue
            voiceMap.putIfAbsent(svc.packageName, ComponentName(svc.packageName, svc.name).flattenToShortString())
        }

        val assistIntent = Intent(Intent.ACTION_ASSIST)
        val assistActivities = queryActivitiesCompat(pm, assistIntent)
        for (ri in assistActivities) {
            val act = ri.activityInfo ?: continue
            assistActivityMap.putIfAbsent(act.packageName, ComponentName(act.packageName, act.name).flattenToShortString())
        }

        val allPackages = (voiceMap.keys + assistActivityMap.keys).distinct()
        return allPackages.map { pkg ->
            val label = resolveAppLabel(pm, pkg) ?: pkg
            val icon = runCatching { pm.getApplicationIcon(pkg) }.getOrNull()
            InstalledAssistantApp(
                packageName = pkg,
                appLabel = label,
                icon = icon,
                voiceInteractionComponent = voiceMap[pkg],
                assistActivityComponent = assistActivityMap[pkg],
                isCurrentDefault = currentStatus.packageName == pkg
            )
        }.sortedWith(
            compareBy<InstalledAssistantApp>(
                { if (it.isCurrentDefault) 0 else 1 },
                { if (it.voiceInteractionComponent != null) 0 else 1 },
                { it.appLabel.lowercase() }
            )
        )
    }

    private fun resolveAppLabel(pm: PackageManager, packageName: String): String? {
        return runCatching {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(appInfo).toString()
        }.getOrNull()
    }

    private fun queryServicesCompat(pm: PackageManager, intent: Intent) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentServices(intent, PackageManager.MATCH_ALL)
        }

    private fun queryActivitiesCompat(pm: PackageManager, intent: Intent) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        }
}
