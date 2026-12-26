package com.assistant.opener

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.assistant.opener.core.AppPreferences
import com.assistant.opener.core.EntryLauncher
import com.assistant.opener.core.LaunchResult
import com.assistant.opener.core.RomDetector

/**
 * Transparent zero-flicker trampoline used by desktop shortcuts, static app shortcuts,
 * and Quick Settings tile to immediately open the hidden Default Digital Assistant settings page.
 */
class DirectLaunchActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val romInfo = RomDetector.detect()
        when (val result = EntryLauncher.launchBestAvailable(this, romInfo.romFamily)) {
            is LaunchResult.Success -> {
                if (AppPreferences.isShowDebugTipsEnabled(this)) {
                    Toast.makeText(this, "已打开：${result.entryTitle}", Toast.LENGTH_SHORT).show()
                }
            }

            is LaunchResult.Failure -> {
                val fallback = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    putExtra(
                        MainActivity.EXTRA_FALLBACK_ERROR,
                        "直达失败（${result.reason}），请在下方尝试其他入口或复制 ADB 命令"
                    )
                }
                startActivity(fallback)
            }
        }
        finish()
    }

    companion object {
        const val ACTION_DIRECT_LAUNCH = "com.assistant.opener.ACTION_DIRECT_LAUNCH"
    }
}
