package com.assistant.opener

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.assistant.opener.core.RomDetector
import com.assistant.opener.core.TileAddHelper
import com.assistant.opener.core.TileAddOutcome
import com.assistant.opener.databinding.ActivityTileGuideBinding
import com.assistant.opener.ui.EdgeToEdgeHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar

/**
 * Illustrated 4-step guide for adding the "唤醒助理" Control Center Quick Settings tile,
 * paired with Android 13+ StatusBarManager.requestAddTileService() auto-add support.
 */
class TileGuideActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTileGuideBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTileGuideBinding.inflate(layoutInflater)
        setContentView(binding.root)

        EdgeToEdgeHelper.apply(
            activity = this,
            rootView = binding.rootCoordinator,
            topBarView = binding.appBarLayout,
            bottomScrollView = binding.scrollContent
        )

        binding.toolbar.setNavigationOnClickListener { finish() }

        val customNotice = intent.getStringExtra(EXTRA_NOTICE)
        val oemHint = TileAddHelper.oemControlCenterHint(RomDetector.detect().romFamily)
        binding.tvGuideNotice.text = if (!customNotice.isNullOrBlank()) {
            "$customNotice\n\n$oemHint"
        } else {
            oemHint
        }

        binding.btnTryAutoAddTile.setOnClickListener {
            TileAddHelper.requestAddWakeTile(this) { outcome ->
                if (isFinishing || isDestroyed) return@requestAddWakeTile
                when (outcome) {
                    TileAddOutcome.Added -> {
                        Snackbar.make(binding.rootCoordinator, "「唤醒助理」磁贴已添加成功！", Snackbar.LENGTH_LONG).show()
                    }

                    TileAddOutcome.AlreadyAdded -> {
                        Snackbar.make(binding.rootCoordinator, "「唤醒助理」磁贴已在控制中心中，下拉即可使用。", Snackbar.LENGTH_LONG).show()
                    }

                    is TileAddOutcome.FallbackToManual -> {
                        binding.tvGuideNotice.text = "${outcome.userReason}\n\n$oemHint"
                        Snackbar.make(binding.rootCoordinator, outcome.userReason, Snackbar.LENGTH_LONG).show()
                    }
                }
            }
        }

        binding.btnTileNotFound.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("找不到「唤醒助理」磁贴？")
                .setMessage("请确认应用已经正常安装并至少打开过一次，展开全部快捷开关，检查未添加区域。如仍未出现，可尝试重启手机后再次查看。")
                .setPositiveButton("知道了", null)
                .show()
        }

        binding.btnTileDone.setOnClickListener {
            finish()
        }
    }

    companion object {
        const val EXTRA_NOTICE = "extra_tile_guide_notice"
    }
}
