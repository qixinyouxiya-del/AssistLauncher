package com.assistant.opener.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build

data class DiscoveredActivity(
    val packageName: String,
    val className: String,
    val label: String,
    val exported: Boolean,
    val permission: String?
) {
    val canLaunchDirectly: Boolean
        get() = exported && permission.isNullOrBlank()

    val shortComponent: String
        get() = ComponentName(packageName, className).flattenToShortString()

    val adbCommand: String
        get() = AdbCommandBuilder.startComponent(packageName, className)

    fun toLaunchIntent(): Intent = Intent()
        .setComponent(ComponentName(packageName, className))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

object HiddenActivityScanner {

    private val candidatePackages = listOf(
        "com.android.settings",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.miui.securitycenter",
        "com.oplus.safecenter",
        "com.coloros.safecenter",
        "com.vivo.permissionmanager",
        "com.iqoo.secure",
        "com.huawei.systemmanager",
        "com.hihonor.systemmanager",
        "com.hihonor.settings",
        "com.meizu.safe"
    )

    internal val matchKeywords = listOf(
        "assist",
        "voiceinput",
        "voice_input",
        "defaultapp",
        "default_app",
        "manageassist",
        "defaultassist",
        "preferredsettings",
        "数字助理",
        "语音输入",
        "默认应用",
        "语音助手"
    )

    internal fun matchesKeyword(className: String, label: String): Boolean {
        val target = "$className $label".lowercase()
        return matchKeywords.any { target.contains(it) }
    }

    fun scan(context: Context): List<DiscoveredActivity> {
        val pm = context.packageManager
        val discovered = linkedMapOf<String, DiscoveredActivity>()

        for (pkg in candidatePackages) {
            val pkgInfo = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(
                        pkg,
                        PackageManager.PackageInfoFlags.of(
                            (PackageManager.GET_ACTIVITIES or PackageManager.MATCH_DISABLED_COMPONENTS).toLong()
                        )
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(
                        pkg,
                        PackageManager.GET_ACTIVITIES or PackageManager.MATCH_DISABLED_COMPONENTS
                    )
                }
            }.getOrNull() ?: continue

            val activities: Array<ActivityInfo> = pkgInfo.activities ?: continue
            for (act in activities) {
                val label = runCatching { act.loadLabel(pm).toString() }.getOrNull().orEmpty()
                if (!matchesKeyword(act.name, label)) continue

                val key = "${act.packageName}/${act.name}"
                discovered[key] = DiscoveredActivity(
                    packageName = act.packageName,
                    className = act.name,
                    label = label.ifBlank { act.name.substringAfterLast('.') },
                    exported = act.exported,
                    permission = act.permission
                )
            }
        }

        return discovered.values.sortedWith(
            compareBy<DiscoveredActivity>(
                { if (it.canLaunchDirectly) 0 else 1 },
                { if (it.className.contains("assist", ignoreCase = true) || it.className.contains("voice", ignoreCase = true)) 0 else 1 },
                { it.packageName },
                { it.className }
            )
        )
    }
}
