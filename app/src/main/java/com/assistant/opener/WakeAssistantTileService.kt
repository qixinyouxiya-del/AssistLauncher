package com.assistant.opener

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.assistant.opener.core.AppPreferences
import com.assistant.opener.wake.AssistantWakeMethod

/**
 * Independent Quick Settings Tile ("唤醒助理").
 * Collapses the control center immediately and wakes the current system default digital assistant,
 * rather than opening the Default Digital Assistant settings screen.
 */
class WakeAssistantTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = getString(R.string.tile_wake_label)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val selectedId = AppPreferences.getSelectedWakeMethodId(this@WakeAssistantTileService)
                val shortSub = when (selectedId) {
                    AssistantWakeMethod.ACTIVITY_SHOW_ASSIST.id -> "原生唤醒"
                    AssistantWakeMethod.SHIZUKU_KEYCODE_ASSIST.id -> "Shizuku 悬浮"
                    AssistantWakeMethod.SHIZUKU_KEYCODE_VOICE_ASSIST.id -> "Shizuku 语音"
                    else -> AssistantWakeMethod.byId(selectedId)?.category?.label ?: "原生唤醒"
                }
                subtitle = shortSub
            }
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val selectedId = AppPreferences.getSelectedWakeMethodId(this)
        val isShowAssistMode = selectedId == AssistantWakeMethod.ACTIVITY_SHOW_ASSIST.id

        val intent = Intent(this, WakeAssistantActivity::class.java).apply {
            action = WakeAssistantActivity.ACTION_WAKE_ASSISTANT
            putExtra(WakeAssistantActivity.EXTRA_SOURCE, "控制中心「唤醒助理」磁贴")
            putExtra(WakeAssistantActivity.EXTRA_FROM_TILE, true)
            putExtra(WakeAssistantActivity.EXTRA_FORCE_SHOW_ASSIST_ONLY, isShowAssistMode)
            putExtra(WakeAssistantActivity.EXTRA_LAUNCH_NONCE, System.nanoTime())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val optionsBundle = runCatching {
                ActivityOptions.makeBasic()
                    .setPendingIntentCreatorBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                    .toBundle()
            }.getOrNull()

            val pendingIntent = PendingIntent.getActivity(
                this,
                REQUEST_CODE_WAKE_TILE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                optionsBundle
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        private const val REQUEST_CODE_WAKE_TILE = 2002
    }
}
