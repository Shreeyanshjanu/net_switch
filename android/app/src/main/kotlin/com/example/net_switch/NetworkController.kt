package com.example.net_switch

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.quicksettings.TileService
import com.example.net_switch.priv.NetworkBits
import com.example.net_switch.priv.NetworkModeLogic
import com.example.net_switch.priv.PrivilegeBridge
import com.example.net_switch.priv.PrivilegeMode
import com.example.net_switch.priv.TargetNetworkMode
import com.example.net_switch.qs.NetworkTileService
import com.example.net_switch.telephony.TelephonyMonitor

/**
 * Single source of truth shared by MainActivity (Flutter) and NetworkTileService.
 * All methods except the pref getters/setters block: call them off the main thread.
 */
class NetworkController private constructor(private val context: Context) {

    companion object {
        private const val PREFS = "net_switch_prefs"
        private const val KEY_SLOT = "selected_slot"
        private const val KEY_TILE_4G_MODE = "tile_4g_mode"
        private const val KEY_LEGACY_BITS = "legacy_bits_"

        @Volatile
        private var instance: NetworkController? = null

        fun get(context: Context): NetworkController =
            instance ?: synchronized(this) {
                instance ?: NetworkController(context.applicationContext).also { instance = it }
            }
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val switchLock = Any()

    val bridge: PrivilegeBridge = PrivilegeBridge.get(context)
    val monitor: TelephonyMonitor = TelephonyMonitor(context)

    // ------------------------------------------------------------- Settings

    fun getSelectedSlot(): Int {
        val saved = prefs.getInt(KEY_SLOT, -1)
        if (saved >= 0) {
            val sims = monitor.activeSims()
            if (sims.isEmpty() || sims.any { it.slotIndex == saved }) return saved
        }
        return monitor.defaultDataSlotIndex()
    }

    fun setSelectedSlot(slotIndex: Int) {
        prefs.edit().putInt(KEY_SLOT, slotIndex).apply()
    }

    fun getTileFourGMode(): TargetNetworkMode {
        val mode = TargetNetworkMode.fromId(prefs.getString(KEY_TILE_4G_MODE, null))
        return if (mode == TargetNetworkMode.FOUR_G_ONLY) mode else TargetNetworkMode.FOUR_G_PREFERRED
    }

    fun setTileFourGMode(mode: TargetNetworkMode) {
        val safe = if (mode == TargetNetworkMode.FOUR_G_ONLY) mode else TargetNetworkMode.FOUR_G_PREFERRED
        prefs.edit().putString(KEY_TILE_4G_MODE, safe.id).apply()
    }

    private fun rememberLegacyBits(slot: Int, mask: Long) {
        val legacy = mask and NetworkBits.LEGACY
        if (legacy != 0L) prefs.edit().putLong(KEY_LEGACY_BITS + slot, legacy).apply()
    }

    private fun rememberedLegacyBits(slot: Int): Long? =
        prefs.getLong(KEY_LEGACY_BITS + slot, 0L).takeIf { it != 0L }

    // ---------------------------------------------------------------- State

    data class ModeState(
        val privilege: PrivilegeMode,
        val mask: Long?,
        val mode: TargetNetworkMode,
        val error: String?,
    )

    fun readModeState(slot: Int = getSelectedSlot()): ModeState {
        val privilege = bridge.activePrivilegeMode()
        if (privilege == PrivilegeMode.NONE) {
            return ModeState(privilege, null, TargetNetworkMode.UNKNOWN, unsupportedReason(privilege))
        }
        val res = bridge.readAllowedMask(slot, privilege)
        val mask = res.getOrNull()
        mask?.let { rememberLegacyBits(slot, it) }
        return ModeState(
            privilege = privilege,
            mask = mask,
            mode = NetworkModeLogic.classify(mask),
            error = res.exceptionOrNull()?.message,
        )
    }

    fun unsupportedReason(privilege: PrivilegeMode = bridge.activePrivilegeMode()): String? = when {
        !monitor.hasTelephonyFeature() -> "This device has no cellular radio."
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ->
            "Switching needs Android 12 or newer (allowed-network-types API). Use system settings instead."
        privilege == PrivilegeMode.NONE ->
            "Android blocks normal apps from changing the network mode (MODIFY_PHONE_STATE is a " +
                "system-only permission). Start Shizuku and authorize this app, or grant root."
        else -> null
    }

    fun getStatusSnapshot(): Map<String, Any?> {
        val slot = getSelectedSlot()
        val shizuku = bridge.shizukuState()
        val state = readModeState(slot)
        val sims = monitor.activeSims()
        val live = monitor.liveNetworkLabel(slot)
        val selectedSim = sims.firstOrNull { it.slotIndex == slot }

        return mapOf(
            "hasTelephony" to monitor.hasTelephonyFeature(),
            "sdkInt" to Build.VERSION.SDK_INT,
            "androidRelease" to Build.VERSION.RELEASE,
            "manufacturer" to Build.MANUFACTURER,
            "model" to Build.MODEL,
            "phonePermission" to monitor.hasReadPhoneStatePermission(),
            "privilegeMode" to state.privilege.name,
            "switchingSupported" to (state.privilege != PrivilegeMode.NONE &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && monitor.hasTelephonyFeature()),
            "unsupportedReason" to unsupportedReason(state.privilege),
            "shizukuInstalled" to shizuku.installed,
            "shizukuRunning" to shizuku.running,
            "shizukuGranted" to shizuku.granted,
            "shizukuUid" to shizuku.uid,
            "shizukuLegacy" to shizuku.legacyVersion,
            "shizukuPermanentlyDenied" to (shizuku.running && !shizuku.granted && bridge.shizukuPermanentlyDenied()),
            "rootAvailable" to bridge.cachedRootAvailable(),
            "currentMode" to state.mode.id,
            "currentModeLabel" to state.mode.label,
            "allowedMask" to state.mask,
            "rawAllowedTypes" to state.mask?.let { NetworkModeLogic.maskToNames(it) },
            "readError" to state.error,
            "liveNetwork" to live,
            "slotIndex" to slot,
            "carrierName" to (selectedSim?.carrierName ?: if (sims.isEmpty()) "No SIM detected" else "Unknown"),
            "sims" to sims.map {
                mapOf("slotIndex" to it.slotIndex, "subId" to it.subId,
                    "carrierName" to it.carrierName, "displayName" to it.displayName)
            },
            "capabilities" to monitor.capabilities(slot),
            "tileFourGMode" to getTileFourGMode().id,
        )
    }

    // ------------------------------------------------------------ Switching

    fun switchTo(target: TargetNetworkMode): Result<TargetNetworkMode> = synchronized(switchLock) {
        if (target !in TargetNetworkMode.SELECTABLE) {
            return Result.failure(IllegalArgumentException("Unsupported target mode: ${target.id}"))
        }
        unsupportedReason()?.let { return Result.failure(UnsupportedOperationException(it)) }

        val slot = getSelectedSlot()
        val privilege = bridge.activePrivilegeMode()
        val current = bridge.readAllowedMask(slot, privilege).getOrNull()
        current?.let { rememberLegacyBits(slot, it) }

        val newMask = NetworkModeLogic.computeMask(current, target, rememberedLegacyBits(slot))
        val result = bridge.writeAllowedMask(slot, newMask, privilege)
            .map { NetworkModeLogic.classify(it) }
        requestTileRefresh()
        return result
    }

    /** Tile tap: 5G Auto <-> configured 4G mode. */
    fun toggleFromTile(): Result<TargetNetworkMode> {
        val current = readModeState().mode
        return switchTo(NetworkModeLogic.nextTileMode(current, getTileFourGMode()))
    }

    fun requestTileRefresh() {
        try {
            TileService.requestListeningState(context, ComponentName(context, NetworkTileService::class.java))
        } catch (ignored: Exception) {
        }
    }
}
