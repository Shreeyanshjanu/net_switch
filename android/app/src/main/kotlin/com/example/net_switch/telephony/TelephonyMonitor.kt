package com.example.net_switch.telephony

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.CarrierConfigManager
import android.telephony.PhoneStateListener
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class SimSlot(val slotIndex: Int, val subId: Int, val carrierName: String, val displayName: String)

/**
 * Unprivileged telephony reads: SIM list, live RAT (TelephonyDisplayInfo),
 * and best-effort 4G/5G capability detection.
 */
class TelephonyMonitor(private val context: Context) {

    private val telephonyManager =
        context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
    private val subscriptionManager =
        context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager

    private val executor: Executor = Executors.newSingleThreadExecutor()
    private var activeCallback: Any? = null
    private var listeningTm: TelephonyManager? = null

    @Volatile
    var lastDisplayLabel: String? = null
        private set

    fun hasTelephonyFeature(): Boolean {
        val pm = context.packageManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_RADIO_ACCESS)
        } else {
            pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
        }
    }

    fun hasReadPhoneStatePermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    // ---------------------------------------------------------------- SIMs

    @SuppressLint("MissingPermission")
    fun activeSims(): List<SimSlot> {
        if (!hasReadPhoneStatePermission()) return emptyList()
        return try {
            (subscriptionManager.activeSubscriptionInfoList ?: emptyList()).map {
                SimSlot(
                    slotIndex = it.simSlotIndex,
                    subId = it.subscriptionId,
                    carrierName = it.carrierName?.toString().orEmpty(),
                    displayName = it.displayName?.toString().orEmpty(),
                )
            }.sortedBy { it.slotIndex }
        } catch (ignored: SecurityException) {
            emptyList()
        }
    }

    fun defaultDataSlotIndex(): Int {
        val subId = SubscriptionManager.getDefaultDataSubscriptionId()
        if (subId == SubscriptionManager.INVALID_SUBSCRIPTION_ID) return 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val slot = SubscriptionManager.getSlotIndex(subId)
            if (slot >= 0) return slot
        }
        return activeSims().firstOrNull { it.subId == subId }?.slotIndex ?: 0
    }

    fun subIdForSlot(slotIndex: Int): Int =
        activeSims().firstOrNull { it.slotIndex == slotIndex }?.subId
            ?: SubscriptionManager.getDefaultDataSubscriptionId()

    private fun tmForSlot(slotIndex: Int): TelephonyManager {
        val subId = subIdForSlot(slotIndex)
        return if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            telephonyManager.createForSubscriptionId(subId)
        } else {
            telephonyManager
        }
    }

    // ------------------------------------------------------------ Live RAT

    /** Current network as shown in the status bar (5G NSA / 5G SA / LTE+ ...). */
    @SuppressLint("MissingPermission")
    fun liveNetworkLabel(slotIndex: Int): String {
        if (!hasTelephonyFeature()) return "No cellular radio"
        fetchDisplayInfoOnce(slotIndex)?.let { return it }
        if (!hasReadPhoneStatePermission()) return "Phone permission needed"
        return try {
            networkTypeToLabel(tmForSlot(slotIndex).dataNetworkType)
        } catch (ignored: SecurityException) {
            "Phone permission needed"
        }
    }

    /** Registering a callback delivers the current value immediately; take it and unregister. */
    @SuppressLint("MissingPermission")
    private fun fetchDisplayInfoOnce(slotIndex: Int, timeoutMs: Long = 800L): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !hasReadPhoneStatePermission()) return null
        val tm = tmForSlot(slotIndex)
        val latch = CountDownLatch(1)
        var label: String? = null
        val cb: Any = try {
            register(tm) { label = it; latch.countDown() }
        } catch (ignored: Exception) {
            return null
        }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        unregister(tm, cb)
        label?.let { lastDisplayLabel = it }
        return label
    }

    @SuppressLint("MissingPermission")
    private fun register(tm: TelephonyManager, onLabel: (String) -> Unit): Any {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val callback = object : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
                override fun onDisplayInfoChanged(telephonyDisplayInfo: TelephonyDisplayInfo) {
                    onLabel(formatDisplayInfo(telephonyDisplayInfo))
                }
            }
            tm.registerTelephonyCallback(executor, callback)
            callback
        } else {
            @Suppress("DEPRECATION")
            val listener = object : PhoneStateListener(executor) {
                @Deprecated("Deprecated in API 31")
                override fun onDisplayInfoChanged(telephonyDisplayInfo: TelephonyDisplayInfo) {
                    onLabel(formatDisplayInfo(telephonyDisplayInfo))
                }
            }
            @Suppress("DEPRECATION")
            tm.listen(listener, PhoneStateListener.LISTEN_DISPLAY_INFO_CHANGED)
            listener
        }
    }

    private fun unregister(tm: TelephonyManager, cb: Any) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && cb is TelephonyCallback) {
                tm.unregisterTelephonyCallback(cb)
            } else if (cb is PhoneStateListener) {
                @Suppress("DEPRECATION")
                tm.listen(cb, PhoneStateListener.LISTEN_NONE)
            }
        } catch (ignored: Exception) {
        }
    }

    @Synchronized
    fun startListening(slotIndex: Int, onChanged: (String) -> Unit): Boolean {
        stopListening()
        if (!hasTelephonyFeature() || Build.VERSION.SDK_INT < Build.VERSION_CODES.R ||
            !hasReadPhoneStatePermission()
        ) return false
        val tm = tmForSlot(slotIndex)
        return try {
            activeCallback = register(tm) { label ->
                lastDisplayLabel = label
                onChanged(label)
            }
            listeningTm = tm
            true
        } catch (ignored: Exception) {
            false
        }
    }

    @Synchronized
    fun stopListening() {
        val tm = listeningTm
        val cb = activeCallback
        if (tm != null && cb != null) unregister(tm, cb)
        activeCallback = null
        listeningTm = null
    }

    // -------------------------------------------------------- Capabilities

    /**
     * Best-effort capability detection without privileged permissions.
     * TelephonyManager.getSupportedRadioAccessFamily() needs READ_PRIVILEGED_PHONE_STATE,
     * so it normally throws SecurityException for third-party apps.
     */
    @SuppressLint("MissingPermission")
    fun capabilities(slotIndex: Int): Map<String, Any?> {
        var modemMask: Long? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            modemMask = try {
                telephonyManager.supportedRadioAccessFamily
            } catch (ignored: SecurityException) {
                null
            } catch (ignored: Exception) {
                null
            }
        }

        val carrierNr = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && hasReadPhoneStatePermission()) {
            try {
                val ccm = context.getSystemService(CarrierConfigManager::class.java)
                val cfg = ccm?.getConfigForSubId(subIdForSlot(slotIndex))
                val arr = cfg?.getIntArray(CarrierConfigManager.KEY_CARRIER_NR_AVAILABILITIES_INT_ARRAY)
                arr?.forEach {
                    when (it) {
                        CarrierConfigManager.CARRIER_NR_AVAILABILITY_NSA -> carrierNr += "NSA"
                        CarrierConfigManager.CARRIER_NR_AVAILABILITY_SA -> carrierNr += "SA"
                    }
                }
            } catch (ignored: Exception) {
            }
        }

        val seen5g = lastDisplayLabel?.startsWith("5G") == true
        val nr: String
        val nrSource: String
        when {
            modemMask != null && (modemMask and (1L shl (TelephonyManager.NETWORK_TYPE_NR - 1))) != 0L -> {
                nr = "supported"; nrSource = "modem radio family"
            }
            modemMask != null -> {
                nr = "unsupported"; nrSource = "modem radio family"
            }
            seen5g -> {
                nr = "supported"; nrSource = "connected to 5G"
            }
            carrierNr.isNotEmpty() -> {
                nr = "likely"; nrSource = "carrier config offers 5G ${carrierNr.joinToString("/")}"
            }
            else -> {
                nr = "unknown"; nrSource = "modem info needs privileged permission"
            }
        }

        val lte = when {
            modemMask != null -> if ((modemMask and (1L shl (TelephonyManager.NETWORK_TYPE_LTE - 1))) != 0L) "supported" else "unsupported"
            !hasTelephonyFeature() -> "unsupported"
            else -> "likely"
        }

        return mapOf(
            "lte" to lte,
            "nr" to nr,
            "nrSource" to nrSource,
            "carrierNr" to carrierNr.distinct(),
        )
    }

    // ------------------------------------------------------------- Labels

    @Suppress("DEPRECATION")
    private fun formatDisplayInfo(info: TelephonyDisplayInfo): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "Unknown"
        return when (info.overrideNetworkType) {
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA -> "5G (NSA)"
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA_MMWAVE,
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> "5G+"
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA -> "4G LTE+"
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO -> "4G LTE-A Pro"
            else -> networkTypeToLabel(info.networkType)
        }
    }

    private fun networkTypeToLabel(type: Int): String = when (type) {
        TelephonyManager.NETWORK_TYPE_NR -> "5G (SA)"
        TelephonyManager.NETWORK_TYPE_LTE -> "4G LTE"
        TelephonyManager.NETWORK_TYPE_HSPAP,
        TelephonyManager.NETWORK_TYPE_HSPA,
        TelephonyManager.NETWORK_TYPE_HSDPA,
        TelephonyManager.NETWORK_TYPE_HSUPA,
        TelephonyManager.NETWORK_TYPE_UMTS,
        TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "3G"
        TelephonyManager.NETWORK_TYPE_EDGE,
        TelephonyManager.NETWORK_TYPE_GPRS,
        TelephonyManager.NETWORK_TYPE_GSM -> "2G"
        TelephonyManager.NETWORK_TYPE_IWLAN -> "Wi-Fi Calling"
        TelephonyManager.NETWORK_TYPE_UNKNOWN -> "No data connection"
        else -> "Cellular ($type)"
    }
}
