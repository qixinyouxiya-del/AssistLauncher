package com.assistant.opener

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.assistant.opener.core.AppPreferences
import com.assistant.opener.core.AssistantStatusInspector
import com.assistant.opener.core.DeviceRomInfo
import com.assistant.opener.core.DiscoveredActivity
import com.assistant.opener.core.EntryLauncher
import com.assistant.opener.core.EntryStatus
import com.assistant.opener.core.HiddenActivityScanner
import com.assistant.opener.core.InstalledAssistantApp
import com.assistant.opener.core.LaunchResult
import com.assistant.opener.core.ProbedEntry
import com.assistant.opener.core.RomDetector
import com.assistant.opener.databinding.ActivityAdvancedDebugBinding
import com.assistant.opener.shizuku.ShizukuAssistantBridge
import com.assistant.opener.shizuku.ShizukuAvailability
import com.assistant.opener.ui.DiscoveredActivityAdapter
import com.assistant.opener.ui.EdgeToEdgeHelper
import com.assistant.opener.ui.InstalledAssistantAdapter
import com.assistant.opener.ui.ProbedEntryAdapter
import com.assistant.opener.ui.WakeMethodAdapter
import com.assistant.opener.wake.AssistantWakeEngine
import com.assistant.opener.wake.AssistantWakeMethod
import com.assistant.opener.wake.ProbedWakeMethod
import com.assistant.opener.wake.ShowAssistHostMode
import com.assistant.opener.wake.ShowAssistRunner
import com.assistant.opener.wake.WakeDiagnosticRecord
import com.assistant.opener.wake.WakeDiagnosticsStore
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.tabs.TabLayout
import rikka.shizuku.Shizuku
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Advanced Settings & Debugging Console ("高级设置与调试").
 * Preserves 100% of v1.0–v2.3 developer features (all 13 wake methods, Scheme 13 contrast & delay tuning,
 * optional Shizuku integration, 16 OEM hidden settings probes, installed assistant scanner, deep activity scanner,
 * device/ROM/component inspection, and full 3-dimension diagnostics log) cleanly separated from the consumer Home screen.
 */
class AdvancedDebugActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAdvancedDebugBinding
    private lateinit var romInfo: DeviceRomInfo

    private var wakeMethods: List<ProbedWakeMethod> = emptyList()
    private var probedEntries: List<ProbedEntry> = emptyList()
    private var installedAssistants: List<InstalledAssistantApp> = emptyList()
    private var scannedActivities: List<DiscoveredActivity> = emptyList()
    private var activeTabIndex: Int = 0

    // Foreground Activity.showAssist(Bundle) post-call observation state
    private var fgShowAssistRecord: WakeDiagnosticRecord? = null
    private var fgShowAssistStartElapsedMs: Long = 0L
    private var fgShowAssistTrace: MutableList<String> = mutableListOf()

    private val backgroundExecutor = Executors.newSingleThreadExecutor()

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == ShizukuAssistantBridge.REQUEST_CODE_SHIZUKU) {
            runOnUiThread {
                val granted = grantResult == PackageManager.PERMISSION_GRANTED
                showSnackbar(if (granted) "Shizuku 授权成功，现可测试 Shizuku 备选方案" else "Shizuku 授权被拒绝")
                refreshAllData()
            }
        }
    }

    private val shizukuBinderReceivedListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread { refreshAllData() }
    }

    private val shizukuBinderDeadListener = Shizuku.OnBinderDeadListener {
        runOnUiThread { refreshAllData() }
    }

    private val wakeMethodAdapter = WakeMethodAdapter(
        onTestClick = { probed ->
            runSingleWakeTest(probed.method, "高级调试「测试唤醒」")
        },
        onSelectForTileClick = { probed ->
            AppPreferences.saveSelectedWakeMethodId(this, probed.method.id)
            showSnackbar("已将全局唤醒方案设为：${probed.method.title}")
            refreshAllData()
        }
    )

    private val entryAdapter = ProbedEntryAdapter(
        onLaunchClick = { probed ->
            handleLaunchResult(EntryLauncher.launchEntry(this, probed.entry))
        },
        onCopyAdbClick = { probed ->
            copyToClipboard("ADB 打开默认数字助理", probed.entry.adbCommand, "已复制 ADB 命令到剪贴板")
        }
    )

    private val assistantAdapter = InstalledAssistantAdapter(
        onCopyForceAdb = { app ->
            copyToClipboard("ADB 强设默认数字助理", app.adbForceCommand, "已复制 ADB 强设命令到剪贴板")
        }
    )

    private val scannerAdapter = DiscoveredActivityAdapter(
        onLaunchClick = { activity ->
            handleLaunchResult(EntryLauncher.launchDiscoveredActivity(this, activity))
        },
        onCopyAdbClick = { activity ->
            copyToClipboard("ADB 启动隐藏页面", activity.adbCommand, "已复制 ADB 命令到剪贴板")
        }
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAdvancedDebugBinding.inflate(layoutInflater)
        setContentView(binding.root)

        EdgeToEdgeHelper.apply(
            activity = this,
            rootView = binding.rootCoordinator,
            topBarView = binding.appBarLayout,
            bottomScrollView = binding.scrollContent
        )

        romInfo = RomDetector.detect()
        registerShizukuListeners()
        setupViews()
        refreshAllData()

        if (intent.getBooleanExtra(EXTRA_SCROLL_TO_LOGS, false)) {
            binding.tabLayout.getTabAt(0)?.select()
            activeTabIndex = 0
            renderActiveTab()
            renderDiagnosticsLogs()
            binding.nestedScrollView.post {
                binding.nestedScrollView.smoothScrollTo(0, binding.diagnosticsCard.top)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        recordForegroundShowAssistEvent("AdvancedDebugActivity.onResume()")
        refreshAllData()
    }

    override fun onPause() {
        super.onPause()
        recordForegroundShowAssistEvent("AdvancedDebugActivity.onPause()（调用后进入暂停）")
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            recordForegroundShowAssistEvent(
                "AdvancedDebugActivity.onWindowFocusChanged(false)（调用后窗口失焦）",
                markFocusLost = true
            )
        } else {
            recordForegroundShowAssistEvent("AdvancedDebugActivity.onWindowFocusChanged(true)（焦点回归）")
        }
    }

    private fun recordForegroundShowAssistEvent(event: String, markFocusLost: Boolean = false) {
        val current = fgShowAssistRecord ?: return
        val elapsed = SystemClock.elapsedRealtime() - fgShowAssistStartElapsedMs
        if (elapsed > 3500L) {
            fgShowAssistRecord = null
            return
        }
        fgShowAssistTrace += "+${elapsed.coerceAtLeast(0L)}ms $event"
        val updated = current.copy(
            windowFocusLost = if (markFocusLost) true else current.windowFocusLost,
            lifecycleTrace = fgShowAssistTrace.toList()
        )
        fgShowAssistRecord = updated
        WakeDiagnosticsStore.upsert(applicationContext, updated)
        renderDiagnosticsLogs()
    }

    override fun onDestroy() {
        unregisterShizukuListeners()
        backgroundExecutor.shutdown()
        super.onDestroy()
    }

    private fun registerShizukuListeners() {
        runCatching {
            Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
            Shizuku.addBinderReceivedListener(shizukuBinderReceivedListener)
            Shizuku.addBinderDeadListener(shizukuBinderDeadListener)
        }
    }

    private fun unregisterShizukuListeners() {
        runCatching {
            Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
            Shizuku.removeBinderReceivedListener(shizukuBinderReceivedListener)
            Shizuku.removeBinderDeadListener(shizukuBinderDeadListener)
        }
    }

    private fun setupViews() {
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_refresh) {
                refreshAllData()
                showSnackbar("已重新扫描设备状态、唤醒方式与隐藏入口")
                true
            } else {
                false
            }
        }

        binding.tvRomBadge.text =
            "${romInfo.romFamily.displayName} (${romInfo.romVersion}) · Android ${romInfo.androidRelease} · ${romInfo.model}"
        binding.tvRomTip.text = romInfo.tip

        // Debug tips toggle (default OFF)
        binding.switchShowDebugTips.isChecked = AppPreferences.isShowDebugTipsEnabled(this)
        binding.switchShowDebugTips.setOnCheckedChangeListener { _, isChecked ->
            AppPreferences.setShowDebugTipsEnabled(this, isChecked)
            showSnackbar(
                if (isChecked) "已开启调试 Toast 提示"
                else "已关闭调试提示（正常唤醒保持静默）"
            )
        }

        binding.btnQuickWake.setOnClickListener { runPreferredWakeTest() }
        binding.btnForceOpen.setOnClickListener {
            handleLaunchResult(EntryLauncher.launchBestAvailable(this, romInfo.romFamily))
        }

        val resetToDefaultAction = {
            AppPreferences.saveSelectedWakeMethodId(this, AssistantWakeMethod.ACTIVITY_SHOW_ASSIST.id)
            showSnackbar("已恢复默认唤醒方案：方案 13（推荐 · 原生系统唤醒）")
            refreshAllData()
        }
        binding.btnTopResetDefault.setOnClickListener { resetToDefaultAction() }
        binding.btnResetAutoWake.setOnClickListener { resetToDefaultAction() }

        val copyLogsAction = {
            val allText = buildDiagnosticsExportBundle()
            copyToClipboard("一键唤醒诊断信息", allText, "已复制诊断信息到剪贴板")
        }
        val clearLogsAction = {
            WakeDiagnosticsStore.clear(this)
            renderDiagnosticsLogs()
            showSnackbar("已清空诊断日志")
        }
        binding.btnTopCopyLogs.setOnClickListener { copyLogsAction() }
        binding.btnTopClearLogs.setOnClickListener { clearLogsAction() }
        binding.btnCopyLogs.setOnClickListener { copyLogsAction() }
        binding.btnClearLogs.setOnClickListener { clearLogsAction() }

        // Scheme 13 contrast tests & adjustable delays (underlying constants unchanged)
        binding.btnTestShowAssistTranslucent.setOnClickListener {
            launchTranslucentShowAssistTest("高级调试「方案 13 透明中转页测试」")
        }
        binding.btnTestShowAssistForeground.setOnClickListener {
            runForegroundShowAssistContrastTest()
        }
        binding.btnPinShowAssistToTile.setOnClickListener {
            AppPreferences.saveSelectedWakeMethodId(this, AssistantWakeMethod.ACTIVITY_SHOW_ASSIST.id)
            showSnackbar("已将全局唤醒方案设为方案 13（推荐 · 原生系统唤醒）")
            refreshAllData()
        }

        val initialInvokeDelay = AppPreferences.getShowAssistInvokeDelayMs(this)
        val initialExitDelay = AppPreferences.getShowAssistExitDelayMs(this)
        binding.sliderInvokeDelay.value = initialInvokeDelay.toFloat()
        binding.tvInvokeDelayLabel.text = "透明页调用延迟（获得焦点后等待）：$initialInvokeDelay ms"
        binding.sliderInvokeDelay.addOnChangeListener { _, value, fromUser ->
            val ms = value.toInt()
            binding.tvInvokeDelayLabel.text = "透明页调用延迟（获得焦点后等待）：$ms ms"
            if (fromUser) {
                AppPreferences.setShowAssistInvokeDelayMs(this, ms)
                wakeMethods = AssistantWakeEngine.probeAllMethods(this)
                wakeMethodAdapter.submitList(wakeMethods)
            }
        }

        binding.sliderExitDelay.value = initialExitDelay.toFloat()
        binding.tvExitDelayLabel.text = "透明页安全退出超时（防过早 finish）：$initialExitDelay ms"
        binding.sliderExitDelay.addOnChangeListener { _, value, fromUser ->
            val ms = value.toInt()
            binding.tvExitDelayLabel.text = "透明页安全退出超时（防过早 finish）：$ms ms"
            if (fromUser) {
                AppPreferences.setShowAssistExitDelayMs(this, ms)
                wakeMethods = AssistantWakeEngine.probeAllMethods(this)
                wakeMethodAdapter.submitList(wakeMethods)
            }
        }

        binding.btnRefreshShizuku.setOnClickListener {
            refreshAllData()
            showSnackbar("已重新检测 Shizuku 状态")
        }

        binding.btnRequestShizuku.setOnClickListener {
            val req = ShizukuAssistantBridge.requestPermission()
            req.onFailure { err ->
                showSnackbar(err.message ?: "无法请求 Shizuku 授权，请确认已安装并启动 Shizuku")
            }
        }

        binding.swipeRefresh.setOnRefreshListener {
            refreshAllData()
            binding.swipeRefresh.isRefreshing = false
        }

        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        binding.recyclerView.adapter = wakeMethodAdapter

        binding.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                activeTabIndex = tab.position
                renderActiveTab()
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
    }

    private fun refreshAllData() {
        val currentStatus = AssistantStatusInspector.inspectCurrentAssistant(this)
        binding.tvCurrentAssistantName.text = currentStatus.displayName
        binding.tvCurrentAssistantDetail.text = buildString {
            append(currentStatus.assistantSettingRaw ?: currentStatus.voiceServiceRaw ?: "Settings.Secure.assistant = (空)")
        }

        val selectedWakeId = AppPreferences.getSelectedWakeMethodId(this)
        val selectedLabel = AssistantWakeMethod.displayNameForSelectedId(selectedWakeId)
        binding.tvActiveSchemeSummary.text = "当前唤醒方案：$selectedLabel"
        binding.tvSelectedWakeStrategy.text = "当前方式：$selectedLabel"

        renderShizukuCard()

        wakeMethods = AssistantWakeEngine.probeAllMethods(this)
        probedEntries = EntryLauncher.probeAllEntries(this, romInfo.romFamily)
        installedAssistants = AssistantStatusInspector.listInstalledAssistants(this, currentStatus)
        scannedActivities = HiddenActivityScanner.scan(this)

        wakeMethodAdapter.submitList(wakeMethods)
        entryAdapter.submitList(probedEntries)
        assistantAdapter.submitList(installedAssistants)
        scannerAdapter.submitList(scannedActivities)

        renderDiagnosticsLogs()
        renderActiveTab()
    }

    private fun buildDiagnosticsExportBundle(): String {
        val current = AssistantStatusInspector.inspectCurrentAssistant(this)
        val selectedId = AppPreferences.getSelectedWakeMethodId(this)
        val header = buildString {
            append("=== 设备与配置摘要 ===\n")
            append("设备：${romInfo.brand} ${romInfo.model} | ROM：${romInfo.romFamily.displayName} (${romInfo.romVersion}) | Android ${romInfo.androidRelease} (SDK ${romInfo.sdkInt})\n")
            append("当前默认助理：${current.displayName} (state=${current.readState})\n")
            append("原始配置：assistant=${current.assistantSettingRaw ?: "(空)"} | voice_interaction_service=${current.voiceServiceRaw ?: "(空)"}\n")
            append("当前唤醒方案：$selectedId\n")
            append("透明页延迟：invoke=${AppPreferences.getShowAssistInvokeDelayMs(this@AdvancedDebugActivity)}ms / exit=${AppPreferences.getShowAssistExitDelayMs(this@AdvancedDebugActivity)}ms\n")
            append("====================\n\n")
        }
        return header + WakeDiagnosticsStore.formatAllForExport(WakeDiagnosticsStore.getAll(this))
    }

    private fun renderShizukuCard() {
        val snapshot = ShizukuAssistantBridge.inspectStatus(this)
        binding.tvShizukuBadge.text = snapshot.availability.title
        val (bgColor, fgColor) = when (snapshot.availability) {
            ShizukuAvailability.READY -> R.color.status_available_bg to R.color.status_available_fg
            ShizukuAvailability.PERMISSION_DENIED, ShizukuAvailability.NOT_RUNNING ->
                R.color.status_protected_bg to R.color.status_protected_fg
            ShizukuAvailability.NOT_INSTALLED -> R.color.status_missing_bg to R.color.status_missing_fg
        }
        binding.tvShizukuBadge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, bgColor))
        binding.tvShizukuBadge.setTextColor(ContextCompat.getColor(this, fgColor))

        val versionSuffix = snapshot.version?.let { "（API v$it）" }.orEmpty()
        binding.tvShizukuDetail.text = "${snapshot.availability.detail}$versionSuffix"
        binding.tvShizukuLimits.text = snapshot.limitationSummary
        binding.btnRequestShizuku.isEnabled = snapshot.availability == ShizukuAvailability.PERMISSION_DENIED
    }

    private fun renderDiagnosticsLogs() {
        val records = WakeDiagnosticsStore.getAll(this)
        binding.tvDiagnosticsLog.text = if (records.isEmpty()) {
            "暂无调用诊断日志。点击任意唤醒方式的「独立测试」或使用控制中心「唤醒助理」磁贴后，这里会记录完整诊断信息。"
        } else {
            WakeDiagnosticsStore.formatAllForExport(records)
        }
    }

    private fun renderActiveTab() {
        val isWakeTab = activeTabIndex == 0
        binding.wakeHeaderPanel.visibility = if (isWakeTab) View.VISIBLE else View.GONE
        binding.diagnosticsCard.visibility = if (isWakeTab) View.VISIBLE else View.GONE

        when (activeTabIndex) {
            0 -> {
                val showAssistReady = wakeMethods.any {
                    it.method == AssistantWakeMethod.ACTIVITY_SHOW_ASSIST && it.available
                }
                val nativeReady = wakeMethods.count {
                    it.method != AssistantWakeMethod.ACTIVITY_SHOW_ASSIST && !it.method.requiresShizuku && it.available
                }
                val shizukuReady = wakeMethods.count { it.method.requiresShizuku && it.available }
                binding.tvSectionSummary.text =
                    "默认推荐：方案 13 原生系统唤醒（${if (showAssistReady) "就绪" else "VIMS空"}） · 其他 12 项高级备选（原生 Intent $nativeReady 项 / Shizuku $shizukuReady 项）"
                binding.tvEmptyState.visibility = View.GONE
                binding.recyclerView.adapter = wakeMethodAdapter
            }

            1 -> {
                val availableCount = probedEntries.count { it.status == EntryStatus.AVAILABLE }
                val protectedCount = probedEntries.count { it.status == EntryStatus.PERMISSION_PROTECTED }
                binding.tvSectionSummary.text =
                    "共探测 ${probedEntries.size} 个隐藏设置入口：${availableCount} 个可直接打开，${protectedCount} 个需系统权限/ADB"
                binding.tvEmptyState.visibility = View.GONE
                binding.recyclerView.adapter = entryAdapter
            }

            2 -> {
                binding.tvSectionSummary.text =
                    "检测到 ${installedAssistants.size} 个支持数字助理协议的应用（系统隐藏 UI 时可复制 ADB 命令直接切换）"
                binding.tvEmptyState.text = getString(R.string.empty_assistants)
                binding.tvEmptyState.visibility = if (installedAssistants.isEmpty()) View.VISIBLE else View.GONE
                binding.recyclerView.adapter = assistantAdapter
            }

            else -> {
                val directCount = scannedActivities.count { it.canLaunchDirectly }
                binding.tvSectionSummary.text =
                    "动态扫描系统包共发现 ${scannedActivities.size} 个相关页面（其中 ${directCount} 个 exported=true 可尝试直达）"
                binding.tvEmptyState.text = getString(R.string.empty_scanner)
                binding.tvEmptyState.visibility = if (scannedActivities.isEmpty()) View.VISIBLE else View.GONE
                binding.recyclerView.adapter = scannerAdapter
            }
        }
    }

    private fun runSingleWakeTest(method: AssistantWakeMethod, source: String) {
        if (method == AssistantWakeMethod.ACTIVITY_SHOW_ASSIST) {
            launchTranslucentShowAssistTest(source)
            return
        }
        val showDebug = AppPreferences.isShowDebugTipsEnabled(this)
        if (method.requiresShizuku) {
            showSnackbar("正在通过 Shizuku 执行：${method.title}...")
            val appCtx = applicationContext
            backgroundExecutor.execute {
                val outcome = AssistantWakeEngine.invokeMethod(appCtx, method, source)
                runOnUiThread {
                    renderDiagnosticsLogs()
                    if (!outcome.succeeded) {
                        showSnackbar(outcome.userMessage)
                    } else if (showDebug) {
                        Toast.makeText(this, outcome.userMessage, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        } else {
            val outcome = AssistantWakeEngine.invokeMethod(this, method, source)
            renderDiagnosticsLogs()
            if (!outcome.succeeded) {
                showSnackbar(outcome.userMessage)
            } else if (showDebug) {
                Toast.makeText(this, outcome.userMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun launchTranslucentShowAssistTest(source: String) {
        val intent = Intent(this, WakeAssistantActivity::class.java).apply {
            action = WakeAssistantActivity.ACTION_WAKE_ASSISTANT
            putExtra(WakeAssistantActivity.EXTRA_SOURCE, source)
            putExtra(WakeAssistantActivity.EXTRA_FROM_TILE, false)
            putExtra(WakeAssistantActivity.EXTRA_FORCE_SHOW_ASSIST_ONLY, true)
            putExtra(WakeAssistantActivity.EXTRA_LAUNCH_NONCE, System.nanoTime())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        startActivity(intent)
    }

    private fun runForegroundShowAssistContrastTest() {
        val startMs = SystemClock.elapsedRealtime()
        val recordId = UUID.randomUUID().toString()
        val trace = mutableListOf<String>()
        trace += "+0ms 普通前台对照测试触发（AdvancedDebugActivity 当前位于前台）"
        fgShowAssistStartElapsedMs = startMs
        fgShowAssistTrace = trace

        val snapshot = ShowAssistRunner.execute(
            activity = this,
            hostMode = ShowAssistHostMode.FOREGROUND_MAIN,
            source = "高级调试「方案 13 普通前台页对照」",
            recordId = recordId,
            startElapsedMs = startMs,
            lifecycleTrace = trace,
            invokeDelayMs = 0,
            exitDelayMs = null
        )
        fgShowAssistRecord = snapshot.record
        renderDiagnosticsLogs()
        if (AppPreferences.isShowDebugTipsEnabled(this) || !snapshot.apiReturnedTrue) {
            Toast.makeText(this, snapshot.toastMessage, Toast.LENGTH_LONG).show()
        }
    }

    private fun runPreferredWakeTest() {
        val selectedId = AppPreferences.getSelectedWakeMethodId(this)
        if (selectedId == AssistantWakeMethod.ACTIVITY_SHOW_ASSIST.id) {
            launchTranslucentShowAssistTest("高级调试「测试当前方案」")
            return
        }
        val showDebug = AppPreferences.isShowDebugTipsEnabled(this)
        val methods = AssistantWakeEngine.resolveMethodsToTry(this)
        val needsWorker = methods.any { it.requiresShizuku }
        if (needsWorker) {
            val appCtx = applicationContext
            backgroundExecutor.execute {
                val outcome = AssistantWakeEngine.invokePreferredOrAuto(
                    context = appCtx,
                    source = "高级调试「测试当前方案」",
                    allowShizukuOnCurrentThread = true
                )
                runOnUiThread {
                    renderDiagnosticsLogs()
                    if (!outcome.succeeded) {
                        showSnackbar(outcome.userMessage)
                    } else if (showDebug) {
                        Toast.makeText(this, outcome.userMessage, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        } else {
            val outcome = AssistantWakeEngine.invokePreferredOrAuto(
                context = this,
                source = "高级调试「测试当前方案」",
                allowShizukuOnCurrentThread = false
            )
            renderDiagnosticsLogs()
            if (!outcome.succeeded) {
                showSnackbar(outcome.userMessage)
            } else if (showDebug) {
                Toast.makeText(this, outcome.userMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun handleLaunchResult(result: LaunchResult) {
        when (result) {
            is LaunchResult.Success -> {
                if (AppPreferences.isShowDebugTipsEnabled(this)) {
                    Toast.makeText(this, "已打开：${result.entryTitle}", Toast.LENGTH_SHORT).show()
                }
            }

            is LaunchResult.Failure -> {
                showSnackbar(result.reason)
            }
        }
    }

    private fun copyToClipboard(label: String, text: String, toastMessage: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        showSnackbar(toastMessage)
    }

    private fun showSnackbar(message: String) {
        Snackbar.make(binding.rootCoordinator, message, Snackbar.LENGTH_LONG).show()
    }

    companion object {
        const val EXTRA_SCROLL_TO_LOGS = "extra_scroll_to_logs"
    }
}
