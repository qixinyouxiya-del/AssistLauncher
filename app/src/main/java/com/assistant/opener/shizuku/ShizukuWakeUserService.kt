package com.assistant.opener.shizuku

import android.os.Process
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.system.exitProcess

/**
 * Narrow, strictly allowlisted Shizuku UserService running with Shell (UID 2000) or Root (UID 0).
 * Only permits legitimate assistant wake keyevents and activity-manager assistant intents.
 */
class ShizukuWakeUserService : IShizukuWakeService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun getUid(): Int = Process.myUid()

    override fun execAllowlisted(argv: Array<out String>?): String {
        val args = argv?.toList().orEmpty()
        if (!ShizukuCommandValidator.isAllowed(args)) {
            return "DENIED|command not in assistant-wake allowlist: ${args.joinToString(" ")}"
        }

        return try {
            val process = ProcessBuilder(args)
                .redirectErrorStream(true)
                .start()
            val output = BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                reader.readText().trim()
            }
            val code = process.waitFor()
            "EXIT=$code|UID=${Process.myUid()}|OUT=$output"
        } catch (t: Throwable) {
            "ERROR|${t.javaClass.simpleName}: ${t.message}"
        }
    }
}

object ShizukuCommandValidator {

    private val allowedAssistActions = setOf(
        "android.intent.action.ASSIST",
        "android.intent.action.VOICE_ASSIST",
        "android.intent.action.VOICE_COMMAND"
    )

    fun isAllowed(args: List<String>): Boolean {
        if (args.isEmpty()) return false
        return when {
            // input keyevent 219 (KEYCODE_ASSIST) or 231 (KEYCODE_VOICE_ASSIST)
            args.size == 3 &&
                args[0] == "input" &&
                args[1] == "keyevent" &&
                (args[2] == "219" || args[2] == "231") -> true

            // cmd statusbar collapse
            args == listOf("cmd", "statusbar", "collapse") -> true

            // am start --user 0 -a <allowedAssistAction> [-p <package>]
            args.size >= 6 &&
                args[0] == "am" &&
                args[1] == "start" &&
                args[2] == "--user" &&
                args[3] == "0" &&
                args[4] == "-a" &&
                args[5] in allowedAssistActions &&
                validateOptionalPackage(args.drop(6)) -> true

            else -> false
        }
    }

    private fun validateOptionalPackage(rest: List<String>): Boolean {
        if (rest.isEmpty()) return true
        if (rest.size == 2 && rest[0] == "-p") {
            val pkg = rest[1]
            return pkg.isNotEmpty() && pkg.all { it.isLetterOrDigit() || it == '.' || it == '_' }
        }
        return false
    }
}
