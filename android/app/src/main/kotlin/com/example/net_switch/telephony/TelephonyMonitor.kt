package com.example.net_switch.telephony

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

class TelephonyMonitor(private val context: Context) {

    private val telephonyManager =
        context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
    private val subscriptionManager =
        context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager

    private val executor = Executors.newSingleThreadExecutor()
    private var activeCallback: Any? = null
    private var scopedTm: TelephonyManager? = null

    fun hasTelephonyFeature(): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    fun hasReadPhoneStatePermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED

    fun getDefaultDataSlotIndex(): Int {
        val defaultDataSubId = SubscriptionManager.getDefaultDataSubscriptionId()
        if (defaultDataSubId == SubscriptionManager.INVALID_SUBSCRIPTION_ID) return 0
        val slot = SubscriptionManager.getSlotIndex(defaultDataSubId)
        return if (slot >= 0) slot else 0
    }

    @SuppressLint("MissingPermission")
    fun getSimInfoSummary(): Map<String, Any?> {
        if (!hasReadPhoneStatePermission()) {
            return mapOf(
                "hasPermission" to false,
                "carrierName" to "Permission required",
                "slotIndex" to 0,
                "simCount" to 0
            )
        }
        val activeSubs: List<SubscriptionInfo> =
            subscriptionManager.activeSubscriptionInfoList ?: emptyList()
        val defaultSubId = SubscriptionManager.getDefaultDataSubscriptionId()
        val defaultSub = activeSubs.firstOrNull { it.subscriptionId == defaultSubId }
            ?: activeSubs.firstOrNull()

        return mapOf(
            "hasPermission" to true,
            "carrierName" to (defaultSub?.carrierName?.toString() ?: "No SIM"),
            "slotIndex" to (defaultSub?.simSlotIndex ?: 0),
            "subId" to (defaultSub?.subscriptionId ?: SubscriptionManager.INVALID_SUBSCRIPTION_ID),
            "simCount" to activeSubs.size
        )
    }

    @SuppressLint("MissingPermission")
    fun getCurrentLiveNetworkLabel(displayInfo: TelephonyDisplayInfo? = null): String {
        if (!hasTelephonyFeature()) return "No Cellular Radio"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && displayInfo != null) {
            return formatDisplayInfo(displayInfo)
        }

        if (!hasReadPhoneStatePermission()) return "Grant Phone permission"

        val dataSubId = SubscriptionManager.getDefaultDataSubscriptionId()
        val tm = if (dataSubId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            telephonyManager.createForSubscriptionId(dataSubId)
        } else {
            telephonyManager
        }

        return networkTypeToLabel(tm.dataNetworkType)
    }

    @SuppressLint("MissingPermission")
    fun startListening(onChanged: (String) -> Unit) {
        stopListening()
        if (!hasTelephonyFeature()) return

        val dataSubId = SubscriptionManager.getDefaultDataSubscriptionId()
        val tm = if (dataSubId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            telephonyManager.createForSubscriptionId(dataSubId)
        } else {
            telephonyManager
        }
        scopedTm = tm

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val callback = object : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
                override fun onDisplayInfoChanged(telephonyDisplayInfo: TelephonyDisplayInfo) {
                    onChanged(formatDisplayInfo(telephonyDisplayInfo))
                }
            }
            tm.registerTelephonyCallback(executor, callback)
            activeCallback = callback
        } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.R && hasReadPhoneStatePermission()) {
            @Suppress("DEPRECATION")
            val listener = object : PhoneStateListener() {
                @Deprecated("Deprecated in API 31")
                override fun onDisplayInfoChanged(telephonyDisplayInfo: TelephonyDisplayInfo) {
                    onChanged(formatDisplayInfo(telephonyDisplayInfo))
                }
            }
            @Suppress("DEPRECATION")
            tm.listen(listener, PhoneStateListener.LISTEN_DISPLAY_INFO_CHANGED)
            activeCallback = listener
        }
    }

    fun stopListening() {
        val tm = scopedTm ?: return
        val cb = activeCallback ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && cb is TelephonyCallback) {
            tm.unregisterTelephonyCallback(cb)
        } else if (cb is PhoneStateListener) {
            @Suppress("DEPRECATION")
            tm.listen(cb, PhoneStateListener.LISTEN_NONE)
        }
        activeCallback = null
    }

    private fun formatDisplayInfo(info: TelephonyDisplayInfo): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "Unknown"
        return when (info.overrideNetworkType) {
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA -> "5G (NSA)"
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA_MMWAVE,
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> "5G+ / UW"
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
        TelephonyManager.NETWORK_TYPE_UMTS -> "3G"
        TelephonyManager.NETWORK_TYPE_EDGE,
        TelephonyManager.NETWORK_TYPE_GPRS,
        TelephonyManager.NETWORK_TYPE_GSM -> "2G"
        TelephonyManager.NETWORK_TYPE_IWLAN -> "Wi-Fi Calling"
        TelephonyManager.NETWORK_TYPE_UNKNOWN -> "Disconnected / Idle"
        else -> "Cellular ($type)"
    }
}
