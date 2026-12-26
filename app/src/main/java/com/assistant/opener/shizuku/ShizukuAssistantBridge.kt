package com.assistant.opener.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

enum class ShizukuAvailability(val title: String, val detail: String) {
    NOT_INSTALLED(
        "未安装（无需配置）",
        "未检测到 Shizuku。普通用户无需安装或配置，默认的「原生系统唤醒（方案 13）」已开箱即用；仅当个别机型原生唤醒不可用时再考虑此高级备选。"
    ),
    NOT_RUNNING(
        "未启动（可选）",
        "已检测到 Shizuku，但服务未运行。如仅使用默认「原生系统唤醒」则无需启动 Shizuku。"
    ),
    PERMISSION_DENIED(
        "等待授权（可选）",
        "Shizuku 服务运行中。如需使用下方 Shizuku 高级备选方案，可点击授权；默认原生唤醒不依赖此授权。"
    ),
    READY(
        "Shizuku 已就绪",
        "已连接 Shizuku，如需调试下方 Shizuku 高级备选方案可随时测试。"
    )
}

data class ShizukuStatusSnapshot(
    val availability: ShizukuAvailability,
    val uid: Int?,
    val version: Int?,
    val limitationSummary: String
)

data class ShizukuExecResult(
    val succeeded: Boolean,
    val uid: Int?,
    val exitCode: Int?,
    val output: String,
    val error: String?
)

object ShizukuAssistantBridge {

    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val REQUEST_CODE_SHIZUKU = 20017

    private val cachedService = AtomicReference<IShizukuWakeService?>(null)
    private var activeConnection: ServiceConnection? = null

    fun inspectStatus(context: Context): ShizukuStatusSnapshot {
        val installed = isShizukuInstalled(context)
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

        if (!binderAlive) {
            return ShizukuStatusSnapshot(
                availability = if (installed) ShizukuAvailability.NOT_RUNNING else ShizukuAvailability.NOT_INSTALLED,
                uid = null,
                version = null,
                limitationSummary = permissionBoundaryNote(uid = null)
            )
        }

        val uid = runCatching { Shizuku.getUid() }.getOrNull()
        val version = runCatching { Shizuku.getVersion() }.getOrNull()
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        return ShizukuStatusSnapshot(
            availability = if (granted) ShizukuAvailability.READY else ShizukuAvailability.PERMISSION_DENIED,
            uid = uid,
            version = version,
            limitationSummary = permissionBoundaryNote(uid)
        )
    }

    fun requestPermission(): Result<Unit> = runCatching {
        if (!Shizuku.pingBinder()) {
            throw IllegalStateException("Shizuku 服务未运行，请先打开 Shizuku 启动服务")
        }
        if (Shizuku.isPreV11()) {
            throw IllegalStateException("当前 Shizuku 版本过旧（< v11），请升级 Shizuku")
        }
        Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
    }

    fun permissionBoundaryNote(uid: Int?): String {
        val identity = when (uid) {
            0 -> "当前身份：Root (UID=0)"
            2000 -> "当前身份：ADB Shell (UID=2000)"
            else -> "当前未连接 Shizuku（普通应用权限）"
        }
        return "$identity。\n" +
            "• 普通应用权限：可合法调用 ACTION_ASSIST / ACTION_VOICE_ASSIST / ACTION_VOICE_COMMAND，但无法直接调用系统签名权限（BIND_VOICE_INTERACTION / INJECT_EVENTS），部分国产 ROM 上会打开助理全屏页而非悬浮层。\n" +
            "• Shizuku Shell (UID=2000)：拥有 INJECT_EVENTS 与 Shell 级 am start 能力，可通过 input keyevent 219 (KEYCODE_ASSIST) / 231 (KEYCODE_VOICE_ASSIST) 直接走系统 PhoneWindowManager 拉起原生悬浮数字助理层并保留当前应用；但仍不具备系统签名权限，且手机重启后需重新通过无线调试启动 Shizuku（除非使用 Root/Sui）。"
    }

    /**
     * Executes an allowlisted wake command via Shizuku UserService. Must be called off the main thread.
     */
    fun executeAllowlistedCommand(context: Context, argv: List<String>): ShizukuExecResult {
        val status = inspectStatus(context)
        if (status.availability != ShizukuAvailability.READY) {
            return ShizukuExecResult(
                succeeded = false,
                uid = status.uid,
                exitCode = null,
                output = "",
                error = "Shizuku 不可用：${status.availability.title}（${status.availability.detail}）"
            )
        }

        val service = getOrBindService(context)
            ?: return ShizukuExecResult(
                succeeded = false,
                uid = status.uid,
                exitCode = null,
                output = "",
                error = "连接 Shizuku UserService 超时（3.5s）。请确认 Shizuku 处于运行中、后台未被 OriginOS 限制且本应用已获授权。"
            )

        return try {
            val raw = service.execAllowlisted(argv.toTypedArray()).orEmpty()
            parseServiceReply(raw, status.uid)
        } catch (t: Throwable) {
            cachedService.set(null)
            ShizukuExecResult(
                succeeded = false,
                uid = status.uid,
                exitCode = null,
                output = "",
                error = "Shizuku IPC 调用异常：${t.javaClass.simpleName}: ${t.message}"
            )
        }
    }

    @Synchronized
    private fun getOrBindService(context: Context): IShizukuWakeService? {
        val existing = cachedService.get()
        if (existing != null && existing.asBinder().isBinderAlive) {
            return existing
        }

        val latch = CountDownLatch(1)
        val boundRef = AtomicReference<IShizukuWakeService?>(null)

        val userServiceArgs = Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ShizukuWakeUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("shizuku_wake")
            .debuggable(false)
            .version(2)

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                val iface = binder?.takeIf { it.isBinderAlive }?.let {
                    IShizukuWakeService.Stub.asInterface(it)
                }
                cachedService.set(iface)
                boundRef.set(iface)
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                cachedService.set(null)
            }
        }

        activeConnection = connection
        return try {
            Shizuku.bindUserService(userServiceArgs, connection)
            latch.await(3500, TimeUnit.MILLISECONDS)
            boundRef.get() ?: cachedService.get()
        } catch (_: Throwable) {
            cachedService.set(null)
            null
        }
    }

    internal fun parseServiceReply(raw: String, fallbackUid: Int?): ShizukuExecResult {
        if (raw.startsWith("EXIT=")) {
            val exitCode = raw.substringAfter("EXIT=").substringBefore("|").toIntOrNull()
            val uid = raw.substringAfter("UID=", "").substringBefore("|").toIntOrNull() ?: fallbackUid
            val output = raw.substringAfter("OUT=", "")
            val ok = exitCode == 0
            return ShizukuExecResult(
                succeeded = ok,
                uid = uid,
                exitCode = exitCode,
                output = output,
                error = if (ok) null else "命令退出码=$exitCode${if (output.isNotBlank()) "，输出：$output" else ""}"
            )
        }
        return ShizukuExecResult(
            succeeded = false,
            uid = fallbackUid,
            exitCode = null,
            output = raw,
            error = raw.ifBlank { "Shizuku 返回空结果" }
        )
    }

    private fun isShizukuInstalled(context: Context): Boolean {
        val pm = context.packageManager
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(SHIZUKU_PACKAGE, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(SHIZUKU_PACKAGE, 0)
            }
            true
        }.getOrDefault(false)
    }
}
