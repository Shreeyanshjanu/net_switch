package com.example.net_switch.priv

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.telephony.TelephonyManager
import com.example.net_switch.BuildConfig
import com.example.net_switch.INetworkSwitchService
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

enum class PrivilegeMode {
    SHIZUKU,
    ROOT,
    NONE
}

enum class TargetNetworkMode(val id: String, val label: String) {
    FIVE_G_PREFERRED("5g_preferred", "5G Auto"),
    FOUR_G_PREFERRED("4g_preferred", "4G / LTE"),
    FOUR_G_ONLY("4g_only", "4G Only"),
    UNKNOWN("unknown", "Unknown");

    companion object {
        fun fromId(id: String?): TargetNetworkMode =
            entries.firstOrNull { it.id == id } ?: UNKNOWN
    }
}

class PrivilegeBridge(private val context: Context) {

    companion object {
        private const val DEFAULT_ALL_WITH_NR =
            TelephonyManager.NETWORK_TYPE_BITMASK_NR or
            TelephonyManager.NETWORK_TYPE_BITMASK_LTE or
            TelephonyManager.NETWORK_TYPE_BITMASK_UMTS or
            TelephonyManager.NETWORK_TYPE_BITMASK_HSDPA or
            TelephonyManager.NETWORK_TYPE_BITMASK_HSUPA or
            TelephonyManager.NETWORK_TYPE_BITMASK_HSPA or
            TelephonyManager.NETWORK_TYPE_BITMASK_HSPAP or
            TelephonyManager.NETWORK_TYPE_BITMASK_GPRS or
            TelephonyManager.NETWORK_TYPE_BITMASK_EDGE or
            TelephonyManager.NETWORK_TYPE_BITMASK_GSM

        private const val DEFAULT_LTE_ONLY = TelephonyManager.NETWORK_TYPE_BITMASK_LTE
    }

    @Volatile
    private var cachedService: INetworkSwitchService? = null

    private val userServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(context.packageName, NetworkSwitchUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("netswitch_service")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    fun isShizukuInstalled(): Boolean = try {
        context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
        true
    } catch (_: Exception) {
        false
    }

    fun isShizukuRunning(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Exception) {
        false
    }

    fun hasShizukuPermission(): Boolean {
        if (!isShizukuRunning()) return false
        return try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) {
            false
        }
    }

    fun isRootAvailable(): Boolean = try {
        val process = ProcessBuilder("su", "-c", "id").start()
        val out = BufferedReader(InputStreamReader(process.inputStream)).use { it.readText() }
        process.waitFor() == 0 && out.contains("uid=0")
    } catch (_: Exception) {
        false
    }

    fun activePrivilegeMode(): PrivilegeMode {
        if (hasShizukuPermission()) return PrivilegeMode.SHIZUKU
        if (isRootAvailable()) return PrivilegeMode.ROOT
        return PrivilegeMode.NONE
    }

    private fun getOrBindShizukuService(): INetworkSwitchService? {
        cachedService?.let {
            if (it.asBinder().isBinderAlive) return it
        }
        if (!hasShizukuPermission()) return null

        val latch = CountDownLatch(1)
        var bound: INetworkSwitchService? = null

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                bound = INetworkSwitchService.Stub.asInterface(service)
                cachedService = bound
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                cachedService = null
            }
        }

        try {
            Shizuku.bindUserService(userServiceArgs, connection)
            latch.await(3, TimeUnit.SECONDS)
        } catch (_: Exception) {
            return null
        }
        return bound
    }

    fun readAllowedTypesString(slotIndex: Int): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return when (activePrivilegeMode()) {
            PrivilegeMode.SHIZUKU -> {
                val res = getOrBindShizukuService()?.getAllowedNetworkTypes(slotIndex)
                if (res != null && !res.startsWith("ERROR:") && res != "UNSUPPORTED_SDK") res else null
            }
            PrivilegeMode.ROOT -> runRootRead(slotIndex)
            PrivilegeMode.NONE -> null
        }
    }

    fun readCurrentTargetMode(slotIndex: Int): TargetNetworkMode {
        val raw = readAllowedTypesString(slotIndex) ?: return TargetNetworkMode.UNKNOWN
        val tokens = raw.split("|").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        return when {
            tokens.contains("NR") -> TargetNetworkMode.FIVE_G_PREFERRED
            tokens == setOf("LTE") || tokens == setOf("LTE", "LTE_CA") -> TargetNetworkMode.FOUR_G_ONLY
            tokens.contains("LTE") -> TargetNetworkMode.FOUR_G_PREFERRED
            else -> TargetNetworkMode.UNKNOWN
        }
    }

    fun switchMode(slotIndex: Int, target: TargetNetworkMode): Result<TargetNetworkMode> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return Result.failure(UnsupportedOperationException("Requires Android 12 (API 31+) for cmd phone bitmask API."))
        }

        val privilege = activePrivilegeMode()
        if (privilege == PrivilegeMode.NONE) {
            return Result.failure(SecurityException("No Shizuku or Root privileges available."))
        }

        val currentRaw = readAllowedTypesString(slotIndex)
        val currentMask = currentRaw?.let { parsePipeNamesToBitmask(it) } ?: DEFAULT_ALL_WITH_NR

        val newMask: Long = when (target) {
            TargetNetworkMode.FIVE_G_PREFERRED -> {
                val base = if (currentMask == DEFAULT_LTE_ONLY) DEFAULT_ALL_WITH_NR else currentMask
                base or TelephonyManager.NETWORK_TYPE_BITMASK_NR or TelephonyManager.NETWORK_TYPE_BITMASK_LTE
            }
            TargetNetworkMode.FOUR_G_PREFERRED -> {
                val base = if (currentMask == DEFAULT_LTE_ONLY) DEFAULT_ALL_WITH_NR else currentMask
                (base and TelephonyManager.NETWORK_TYPE_BITMASK_NR.inv()) or TelephonyManager.NETWORK_TYPE_BITMASK_LTE
            }
            TargetNetworkMode.FOUR_G_ONLY -> DEFAULT_LTE_ONLY
            TargetNetworkMode.UNKNOWN -> return Result.failure(IllegalArgumentException("Invalid target mode"))
        }

        val binaryMask = java.lang.Long.toBinaryString(newMask)

        val ok = when (privilege) {
            PrivilegeMode.SHIZUKU ->
                getOrBindShizukuService()?.setAllowedNetworkTypes(slotIndex, binaryMask) == true
            PrivilegeMode.ROOT ->
                runRootWrite(slotIndex, binaryMask)
            PrivilegeMode.NONE -> false
        }

        if (!ok) {
            return Result.failure(IllegalStateException("Telephony service rejected bitmask update."))
        }

        val verified = readCurrentTargetMode(slotIndex)
        return if (verified != TargetNetworkMode.UNKNOWN) {
            Result.success(verified)
        } else {
            Result.success(target)
        }
    }

    private fun parsePipeNamesToBitmask(pipeNames: String): Long {
        var mask = 0L
        for (token in pipeNames.split("|")) {
            mask = mask or when (token.trim()) {
                "GPRS" -> TelephonyManager.NETWORK_TYPE_BITMASK_GPRS
                "EDGE" -> TelephonyManager.NETWORK_TYPE_BITMASK_EDGE
                "UMTS" -> TelephonyManager.NETWORK_TYPE_BITMASK_UMTS
                "CDMA" -> TelephonyManager.NETWORK_TYPE_BITMASK_CDMA
                "EVDO_0" -> TelephonyManager.NETWORK_TYPE_BITMASK_EVDO_0
                "EVDO_A" -> TelephonyManager.NETWORK_TYPE_BITMASK_EVDO_A
                "1xRTT" -> TelephonyManager.NETWORK_TYPE_BITMASK_1xRTT
                "HSDPA" -> TelephonyManager.NETWORK_TYPE_BITMASK_HSDPA
                "HSUPA" -> TelephonyManager.NETWORK_TYPE_BITMASK_HSUPA
                "HSPA" -> TelephonyManager.NETWORK_TYPE_BITMASK_HSPA
                "IDEN" -> TelephonyManager.NETWORK_TYPE_BITMASK_IDEN
                "EVDO_B" -> TelephonyManager.NETWORK_TYPE_BITMASK_EVDO_B
                "LTE" -> TelephonyManager.NETWORK_TYPE_BITMASK_LTE
                "EHRPD" -> TelephonyManager.NETWORK_TYPE_BITMASK_EHRPD
                "HSPA+" -> TelephonyManager.NETWORK_TYPE_BITMASK_HSPAP
                "GSM" -> TelephonyManager.NETWORK_TYPE_BITMASK_GSM
                "TD_SCDMA" -> TelephonyManager.NETWORK_TYPE_BITMASK_TD_SCDMA
                "IWLAN" -> TelephonyManager.NETWORK_TYPE_BITMASK_IWLAN
                "LTE_CA" -> @Suppress("DEPRECATION") TelephonyManager.NETWORK_TYPE_BITMASK_LTE_CA
                "NR" -> TelephonyManager.NETWORK_TYPE_BITMASK_NR
                else -> 0L
            }
        }
        return if (mask == 0L) DEFAULT_ALL_WITH_NR else mask
    }

    private fun runRootRead(slotIndex: Int): String? = try {
        val process = ProcessBuilder(
            "su", "-c", "cmd phone get-allowed-network-types-for-users -s $slotIndex"
        ).start()
        val out = BufferedReader(InputStreamReader(process.inputStream)).use { it.readText().trim() }
        if (process.waitFor() == 0 && out.isNotBlank()) out else null
    } catch (_: Exception) {
        null
    }

    private fun runRootWrite(slotIndex: Int, binaryMask: String): Boolean = try {
        val process = ProcessBuilder(
            "su", "-c", "cmd phone set-allowed-network-types-for-users -s $slotIndex $binaryMask"
        ).start()
        process.waitFor() == 0
    } catch (_: Exception) {
        false
    }
}
