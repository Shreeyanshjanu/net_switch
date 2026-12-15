package com.example.net_switch.priv

import android.os.Build
import com.example.net_switch.INetworkSwitchService
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.system.exitProcess

class NetworkSwitchUserService : INetworkSwitchService.Stub() {

    override fun getAllowedNetworkTypes(slotIndex: Int): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return "UNSUPPORTED_SDK"
        }
        val (exitCode, stdout, stderr) = runCommand(
            arrayOf("cmd", "phone", "get-allowed-network-types-for-users", "-s", slotIndex.toString())
        )
        return if (exitCode == 0 && stdout.isNotBlank()) {
            stdout.trim()
        } else {
            "ERROR:${stderr.ifBlank { "exit=$exitCode" }}"
        }
    }

    override fun setAllowedNetworkTypes(slotIndex: Int, binaryBitmask: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val (exitCode, _, _) = runCommand(
            arrayOf(
                "cmd", "phone", "set-allowed-network-types-for-users",
                "-s", slotIndex.toString(),
                binaryBitmask
            )
        )
        return exitCode == 0
    }

    override fun destroy() {
        exitProcess(0)
    }

    private fun runCommand(cmd: Array<String>): Triple<Int, String, String> {
        val process = ProcessBuilder(*cmd).start()
        val stdout = BufferedReader(InputStreamReader(process.inputStream)).use { it.readText() }
        val stderr = BufferedReader(InputStreamReader(process.errorStream)).use { it.readText() }
        val exitCode = process.waitFor()
        return Triple(exitCode, stdout, stderr)
    }
}
