package com.example.net_switch.priv

import android.os.Build
import java.util.concurrent.TimeUnit

/**
 * Runs a process with a timeout and captures stdout/stderr on separate threads
 * (prevents pipe-buffer deadlocks). Used both in the app process (root path)
 * and inside the Shizuku UserService process (shell UID 2000).
 */
object ShellRunner {

    data class Output(val exitCode: Int, val stdout: String, val stderr: String) {
        /** Compact encoding for passing over AIDL as a single String. */
        fun encode(): String = "$exitCode$SEP$stdout$SEP$stderr"
    }

    private const val SEP = '\u0000'
    const val EXIT_TIMEOUT = -2
    const val EXIT_ERROR = -1

    fun decode(encoded: String?): Output {
        if (encoded == null) return Output(EXIT_ERROR, "", "No response from privileged service")
        val parts = encoded.split(SEP, limit = 3)
        return Output(
            exitCode = parts.getOrNull(0)?.toIntOrNull() ?: EXIT_ERROR,
            stdout = parts.getOrNull(1) ?: "",
            stderr = parts.getOrNull(2) ?: "",
        )
    }

    fun run(command: List<String>, timeoutMs: Long = 8_000L): Output {
        return try {
            val process = ProcessBuilder(command).start()
            runCatching { process.outputStream.close() }

            var stdout = ""
            var stderr = ""
            val outThread = Thread { stdout = process.inputStream.bufferedReader().use { it.readText() } }
            val errThread = Thread { stderr = process.errorStream.bufferedReader().use { it.readText() } }
            outThread.start()
            errThread.start()

            val finished = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            } else {
                process.waitFor()
                true
            }
            if (!finished) {
                process.destroy()
                return Output(EXIT_TIMEOUT, "", "Timed out after ${timeoutMs}ms: ${command.firstOrNull()}")
            }
            outThread.join(1_000L)
            errThread.join(1_000L)
            Output(process.exitValue(), stdout, stderr)
        } catch (e: Exception) {
            Output(EXIT_ERROR, "", e.message ?: e.javaClass.simpleName)
        }
    }
}
