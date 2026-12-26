package com.assistant.opener.core

import android.annotation.SuppressLint
import android.os.Build

enum class RomFamily(val displayName: String) {
    XIAOMI_HYPEROS("小米 HyperOS / MIUI"),
    OPPO_COLOROS("OPPO / 一加 / 真我 ColorOS"),
    VIVO_ORIGINOS("vivo / iQOO OriginOS"),
    HUAWEI_HARMONY("华为 HarmonyOS / EMUI"),
    HONOR_MAGICOS("荣耀 MagicOS"),
    MEIZU_FLYME("魅族 Flyme"),
    NUBIA_MYOS("努比亚 / 红魔 MyOS"),
    LENOVO_ZUI("联想 / 摩托罗拉 ZUI"),
    SAMSUNG_ONEUI("三星 One UI"),
    AOSP_OTHER("原生 Android / 其他国产系统")
}

data class DeviceRomInfo(
    val brand: String,
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdkInt: Int,
    val romFamily: RomFamily,
    val romVersion: String,
    val tip: String
)

object RomDetector {

    fun detect(): DeviceRomInfo {
        val brand = Build.BRAND.orEmpty()
        val manufacturer = Build.MANUFACTURER.orEmpty()
        val model = Build.MODEL.orEmpty()
        val combined = "$brand $manufacturer ${Build.DISPLAY.orEmpty()}".lowercase()

        val hyperOs = getProp("ro.mi.os.version.name")
        val miui = getProp("ro.miui.ui.version.name")
        val oplus = getProp("ro.build.version.oplusrom").ifEmpty { getProp("ro.build.version.opporom") }
        val vivo = getProp("ro.vivo.os.build.display.id")
            .ifEmpty { getProp("ro.vivo.product.version") }
            .ifEmpty { getProp("ro.vivo.os.version") }
        val magic = getProp("ro.build.version.magic")
        val harmony = getProp("hw_sc.build.platform.version")
        val emui = getProp("ro.build.version.emui")
        val flyme = getProp("ro.build.display.id").takeIf { it.contains("flyme", ignoreCase = true) }.orEmpty()

        val (family, version) = when {
            hyperOs.isNotEmpty() -> RomFamily.XIAOMI_HYPEROS to "HyperOS $hyperOs"
            miui.isNotEmpty() || combined.contains("xiaomi") || combined.contains("redmi") || combined.contains("poco") ->
                RomFamily.XIAOMI_HYPEROS to (miui.ifEmpty { "MIUI / HyperOS" })

            magic.isNotEmpty() || combined.contains("honor") ->
                RomFamily.HONOR_MAGICOS to (magic.ifEmpty { "MagicOS" })

            harmony.isNotEmpty() || emui.isNotEmpty() || combined.contains("huawei") ->
                RomFamily.HUAWEI_HARMONY to (if (harmony.isNotEmpty()) "HarmonyOS $harmony" else emui.ifEmpty { "HarmonyOS / EMUI" })

            oplus.isNotEmpty() || combined.contains("oppo") || combined.contains("oneplus") || combined.contains("realme") ->
                RomFamily.OPPO_COLOROS to (oplus.ifEmpty { "ColorOS" })

            vivo.isNotEmpty() || combined.contains("vivo") || combined.contains("iqoo") ->
                RomFamily.VIVO_ORIGINOS to (vivo.ifEmpty { "OriginOS" })

            flyme.isNotEmpty() || combined.contains("meizu") ->
                RomFamily.MEIZU_FLYME to (flyme.ifEmpty { "Flyme" })

            combined.contains("nubia") || combined.contains("zte") ->
                RomFamily.NUBIA_MYOS to "MyOS"

            combined.contains("lenovo") || combined.contains("motorola") ->
                RomFamily.LENOVO_ZUI to "ZUI / MyUX"

            combined.contains("samsung") ->
                RomFamily.SAMSUNG_ONEUI to "One UI"

            else ->
                RomFamily.AOSP_OTHER to "Android ${Build.VERSION.RELEASE}"
        }

        return DeviceRomInfo(
            brand = brand.ifEmpty { "Unknown" },
            manufacturer = manufacturer.ifEmpty { "Unknown" },
            model = model.ifEmpty { "Unknown" },
            androidRelease = Build.VERSION.RELEASE ?: "?",
            sdkInt = Build.VERSION.SDK_INT,
            romFamily = family,
            romVersion = version,
            tip = tipFor(family)
        )
    }

    fun tipFor(family: RomFamily): String = when (family) {
        RomFamily.XIAOMI_HYPEROS ->
            "使用步骤：① 点击上方「强制打开更换默认数字助理设置」选定你常用的数字助理；② 在下拉控制中心添加「唤醒助理」磁贴（或创建桌面快捷方式），即可使用默认「原生系统唤醒」弹出悬浮助理，无需 ADB、Shizuku 或 Root。提示：国行澎湃OS 清后台后如重置助理，可配合「默认数字助理」磁贴快速重设。"
        RomFamily.OPPO_COLOROS ->
            "使用步骤：① 点击上方按钮设置默认数字助理（并开启屏幕内容与截图辅助）；② 在下拉控制中心添加「唤醒助理」磁贴，即可随时原生悬浮唤醒，无需 ADB、Shizuku 或 Root。"
        RomFamily.VIVO_ORIGINOS ->
            "使用步骤（vivo / OriginOS 实机已验证）：① 先点上方按钮设置默认数字助理；② 下拉控制中心添加「唤醒助理」磁贴（或桌面快捷方式），即可在任意界面使用默认「原生系统唤醒」弹出悬浮助理，全程无需 ADB、Shizuku 或 Root。"
        RomFamily.HUAWEI_HARMONY ->
            "使用步骤：① 先尝试通过上方入口设置默认数字助理；② 在控制中心添加「唤醒助理」磁贴即可尝试原生系统唤醒。如系统限制了 UI，可在「已安装助理」查看高级备选命令。"
        RomFamily.HONOR_MAGICOS ->
            "使用步骤：① 先点上方按钮设置默认数字助理；② 在下拉控制中心添加「唤醒助理」磁贴即可原生唤醒，无需额外授权。"
        RomFamily.MEIZU_FLYME ->
            "使用步骤：① 先点上方按钮设置默认数字助理；② 在下拉控制中心添加「唤醒助理」磁贴即可原生唤醒，无需额外授权。"
        else ->
            "使用步骤：① 先点上方按钮设置系统默认数字助理；② 在下拉控制中心添加「唤醒助理」磁贴（或创建桌面快捷方式），即可在任意界面一键原生唤醒悬浮助理，无需 ADB、Shizuku 或 Root。"
    }

    @SuppressLint("PrivateApi")
    private fun getProp(key: String): String {
        return try {
            val clazz = Class.forName("android.os.SystemProperties")
            val method = clazz.getMethod("get", String::class.java, String::class.java)
            (method.invoke(null, key, "") as? String).orEmpty().trim()
        } catch (_: Throwable) {
            ""
        }
    }
}
