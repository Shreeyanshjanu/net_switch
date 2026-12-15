package com.example.net_switch

import android.content.Context
import android.os.Build
import com.example.net_switch.priv.PrivilegeBridge
import com.example.net_switch.priv.PrivilegeMode
import com.example.net_switch.priv.TargetNetworkMode
import com.example.net_switch.telephony.TelephonyMonitor

class NetworkController(private val context: Context) {

    private val prefs = context.getSharedPreferences("net_switch_prefs", Context.MODE_PRIVATE)
    val bridge = PrivilegeBridge(context)
    val monitor = TelephonyMonitor(context)

    fun getSelectedSlot(): Int {
        val saved = prefs.getInt("selected_slot", -1)
        return if (saved >= 0) saved else monitor.getDefaultDataSlotIndex()
    }

    fun setSelectedSlot(slotIndex: Int) {
        prefs.edit().putInt("selected_slot", slotIndex).apply()
    }

    fun getStatusSnapshot(): Map<String, Any?> {
        val slot = getSelectedSlot()
        val priv = bridge.activePrivilegeMode()
        val currentAllowed = if (priv != PrivilegeMode.NONE) {
            bridge.readCurrentTargetMode(slot)
        } else {
            TargetNetworkMode.UNKNOWN
        }
        val rawAllowed = if (priv != PrivilegeMode.NONE) {
            bridge.readAllowedTypesString(slot)
        } else null

        val simInfo = monitor.getSimInfoSummary()

        return mapOf(
            "hasTelephony" to monitor.hasTelephonyFeature(),
            "sdkInt" to Build.VERSION.SDK_INT,
            "switchingSupported" to (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && priv != PrivilegeMode.NONE),
            "privilegeMode" to priv.name,
            "shizukuInstalled" to bridge.isShizukuInstalled(),
            "shizukuRunning" to bridge.isShizukuRunning(),
            "shizukuGranted" to bridge.hasShizukuPermission(),
            "currentTargetMode" to currentAllowed.id,
            "currentTargetLabel" to currentAllowed.label,
            "rawAllowedTypes" to (rawAllowed ?: ""),
            "liveNetworkLabel" to monitor.getCurrentLiveNetworkLabel(),
            "slotIndex" to slot,
            "simInfo" to simInfo
        )
    }

    fun switchTo(mode: TargetNetworkMode): Result<TargetNetworkMode> {
        val slot = getSelectedSlot()
        val res = bridge.switchMode(slot, mode)
        res.onSuccess { confirmedMode ->
            prefs.edit().putString("last_confirmed_mode", confirmedMode.id).apply()
        }
        return res
    }
}
