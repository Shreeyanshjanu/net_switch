package com.example.net_switch.priv

import android.content.Context
import android.os.Process
import com.example.net_switch.INetworkSwitchService
import kotlin.system.exitProcess

/**
 * Shizuku UserService. Shizuku starts this class in a separate process via
 * app_process, running as the Shizuku server's UID: 2000 (adb shell) when
 * Shizuku was started with Wireless Debugging, or 0 when started with root.
 *
 * Both UIDs pass TelephonyShellCommand.checkShellUid(), so the AOSP
 * `cmd phone *-allowed-network-types-for-users` commands are permitted.
 * Only these two fixed commands are exposed – no arbitrary shell access.
 */
class NetworkSwitchUserService : INetworkSwitchService.Stub {

    constructor() : super()

    /** Shizuku 13+ passes a Context when this constructor exists. */
    @Suppress("UNUSED_PARAMETER")
    constructor(context: Context) : super()

    override fun destroy() {
        exitProcess(0)
    }

    override fun getAllowedNetworkTypes(slotIndex: Int): String =
        ShellRunner.run(NetworkModeLogic.getCommand(slotIndex)).encode()

    override fun setAllowedNetworkTypes(slotIndex: Int, binaryBitmask: String): String {
        // Validate input: binary digits only, so nothing else reaches the shell.
        if (binaryBitmask.isEmpty() || binaryBitmask.any { it != '0' && it != '1' }) {
            return ShellRunner.Output(ShellRunner.EXIT_ERROR, "", "Invalid bitmask").encode()
        }
        val mask = java.lang.Long.parseLong(binaryBitmask, 2)
        return ShellRunner.run(NetworkModeLogic.setCommand(slotIndex, mask)).encode()
    }

    override fun getUid(): Int = Process.myUid()
}
