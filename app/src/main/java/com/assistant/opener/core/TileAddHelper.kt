package com.assistant.opener.core

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.assistant.opener.R
import com.assistant.opener.WakeAssistantActivity
import com.assistant.opener.WakeAssistantTileService
import java.util.concurrent.atomic.AtomicBoolean

sealed class TileAddOutcome {
    data object Added : TileAddOutcome()
    data object AlreadyAdded : TileAddOutcome()
    data class FallbackToManual(val userReason: String) : TileAddOutcome()
}

object TileAddHelper {

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Attempts official Android 13+ StatusBarManager.requestAddTileService() for WakeAssistantTileService.
     * Handles all result/error codes, OEM silent drops, exceptions, and Android < 13 gracefully.
     */
    fun requestAddWakeTile(context: Context, onResult: (TileAddOutcome) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            onResult(TileAddOutcome.FallbackToManual("当前系统版本不支持一键弹窗添加，请按以下步骤手动添加到控制中心。"))
            return
        }

        val statusBarManager = context.getSystemService(StatusBarManager::class.java)
        if (statusBarManager == null) {
            onResult(TileAddOutcome.FallbackToManual("当前系统未提供快捷添加服务，请按以下步骤手动添加。"))
            return
        }

        val delivered = AtomicBoolean(false)
        val deliverOnce: (TileAddOutcome) -> Unit = { outcome ->
            if (delivered.compareAndSet(false, true)) {
                mainHandler.post { onResult(outcome) }
            }
        }

        // Some OEM ROMs ignore requestAddTileService silently without invoking the callback.
        val timeoutRunnable = Runnable {
            deliverOnce(
                TileAddOutcome.FallbackToManual("系统未弹出添加窗口，请按下方图文步骤手动添加「唤醒助理」磁贴。")
            )
        }
        mainHandler.postDelayed(timeoutRunnable, 4000L)

        try {
            statusBarManager.requestAddTileService(
                ComponentName(context, WakeAssistantTileService::class.java),
                context.getString(R.string.tile_wake_label),
                Icon.createWithResource(context, R.drawable.ic_wake_assistant_tile),
                ContextCompat.getMainExecutor(context)
            ) { resultCode ->
                mainHandler.removeCallbacks(timeoutRunnable)
                when (resultCode) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                        deliverOnce(TileAddOutcome.Added)

                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                        deliverOnce(TileAddOutcome.AlreadyAdded)

                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED ->
                        deliverOnce(TileAddOutcome.FallbackToManual("您未完成弹窗添加，也可以按下方步骤随时手动添加。"))

                    StatusBarManager.TILE_ADD_REQUEST_ERROR_REQUEST_IN_PROGRESS ->
                        deliverOnce(TileAddOutcome.FallbackToManual("系统正在处理添加请求，若未看到弹窗请按下方步骤手动添加。"))

                    else ->
                        deliverOnce(TileAddOutcome.FallbackToManual("当前系统限制了自动添加磁贴，请按下方图文步骤手动添加。"))
                }
            }
        } catch (_: Throwable) {
            mainHandler.removeCallbacks(timeoutRunnable)
            deliverOnce(TileAddOutcome.FallbackToManual("当前系统暂不支持直接弹窗添加，请按下方图文步骤手动添加。"))
        }
    }

    /**
     * Conservative, non-fabricated OEM tip for pulling down the Control Center.
     */
    fun oemControlCenterHint(romFamily: RomFamily): String = when (romFamily) {
        RomFamily.VIVO_ORIGINOS ->
            "vivo / iQOO 提示：通常从屏幕右上角向下滑动可打开控制中心，点击右上角编辑图标即可管理快捷开关。"
        RomFamily.XIAOMI_HYPEROS ->
            "小米 / Redmi 提示：通常从屏幕右上角向下滑动打开控制中心，点击编辑按钮即可在下方未添加区域找到「唤醒助理」。"
        RomFamily.OPPO_COLOROS ->
            "OPPO / 一加 / 真我提示：从屏幕顶部或右上角下滑展开控制中心，点击编辑或更多图标即可调整快捷开关。"
        RomFamily.SAMSUNG_ONEUI ->
            "三星提示：从屏幕顶部下拉两次或从右上角下拉展开快捷面板，点击铅笔图标进入编辑即可添加。"
        RomFamily.HUAWEI_HARMONY, RomFamily.HONOR_MAGICOS ->
            "华为 / 荣耀提示：从屏幕右上角下拉打开控制中心，点击右上角编辑图标即可编辑快捷开关。"
        else ->
            "提示：部分机型需要从屏幕右上角下拉，或连续下滑两次才能展开完整控制中心。"
    }
}

object DesktopShortcutHelper {

    /**
     * Requests pinning the unified consumer desktop shortcut named "唤醒助理".
     */
    fun pinWakeAssistantShortcut(context: Context): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
            return false
        }
        val launchIntent = Intent(context, WakeAssistantActivity::class.java).apply {
            action = WakeAssistantActivity.ACTION_WAKE_ASSISTANT
            putExtra(WakeAssistantActivity.EXTRA_SOURCE, "桌面「唤醒助理」快捷方式")
            putExtra(WakeAssistantActivity.EXTRA_FROM_TILE, false)
        }
        val shortcut = ShortcutInfoCompat.Builder(context, "pinned_wake_default_assistant")
            .setShortLabel(context.getString(R.string.tile_wake_label))
            .setLongLabel(context.getString(R.string.tile_wake_label))
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_wake))
            .setIntent(launchIntent)
            .build()
        return ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
    }
}
