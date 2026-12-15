package com.example.net_switch

import android.Manifest
import android.app.StatusBarManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build

import com.example.net_switch.telephony.TelephonyMonitor
import com.example.net_switch.qs.NetworkTileService
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : FlutterActivity() {

    companion object {
        private const val METHOD_CHANNEL = "com.example.net_switch/methods"
        private const val EVENT_CHANNEL = "com.example.net_switch/events"
        private const val REQ_PHONE = 1001
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var monitor: TelephonyMonitor? = null
    private var pendingPhoneResult: MethodChannel.Result? = null
    private var eventSink: EventChannel.EventSink? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        monitor = runCatching { TelephonyMonitor(applicationContext) }.getOrNull()

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, METHOD_CHANNEL)
            .setMethodCallHandler { call, result -> handleMethod(call, result) }

        EventChannel(flutterEngine.dartExecutor.binaryMessenger, EVENT_CHANNEL)
            .setStreamHandler(object : EventChannel.StreamHandler {
                override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                    eventSink = events
                    startLiveUpdates()
                }

                override fun onCancel(arguments: Any?) {
                    eventSink = null
                    monitor?.stopListening()
                }
            })
    }

    private fun startLiveUpdates() {
        val radio = monitor ?: return
        if (eventSink == null) return
        scope.launch {
            val slot = withContext(Dispatchers.IO) { runCatching { radio.defaultDataSlotIndex() }.getOrDefault(0) }
            if (eventSink != null) runCatching {
                radio.startListening(slot) { label -> runOnUiThread { eventSink?.success(label) } }
            }
        }
    }

    private fun handleMethod(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "getStatus" -> scope.launch {
                val radio = monitor
                val snapshot = withContext(Dispatchers.IO) {
                    val cellular = radio?.hasTelephonyFeature() == true
                    val granted = radio?.hasReadPhoneStatePermission() == true
                    val slot = runCatching { radio?.defaultDataSlotIndex() }.getOrNull() ?: 0
                    val live = if (cellular && granted) {
                        runCatching { radio?.liveNetworkLabel(slot) }.getOrNull()
                    } else null
                    mapOf("hasTelephony" to cellular, "phonePermission" to granted,
                        "sdkInt" to Build.VERSION.SDK_INT, "slotIndex" to slot,
                        "liveNetwork" to (live ?: "Unavailable"))
                }
                result.success(snapshot)
            }

            "requestPhonePermission" -> {
                if (monitor?.hasReadPhoneStatePermission() == true) {
                    result.success(true)
                } else {
                    pendingPhoneResult?.success(false)
                    pendingPhoneResult = result
                    requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE), REQ_PHONE)
                }
            }

            "requestAddTile" -> requestAddTile(result)

            "openMobileNetworkSettings" -> result.success(
                networkSettings(this).any { tryStart(it) }
            )

            else -> result.notImplemented()
        }
    }

    private fun requestAddTile(result: MethodChannel.Result) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            result.success(-1) // Manual add required before Android 13
            return
        }
        var replied = false
        try {
            val sbm = requireNotNull(getSystemService(StatusBarManager::class.java))
            sbm.requestAddTileService(
                ComponentName(this, NetworkTileService::class.java),
                getString(R.string.tile_label),
                Icon.createWithResource(this, R.drawable.ic_tile_network),
                mainExecutor,
            ) { status ->
                if (!replied) {
                    replied = true
                    result.success(status)
                }
            }
        } catch (e: Exception) {
            if (!replied) {
                replied = true
                result.success(-1)
            }
        }
    }

    private fun tryStart(intent: Intent): Boolean = try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (ignored: ActivityNotFoundException) {
        false
    } catch (ignored: SecurityException) {
        false
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PHONE) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            pendingPhoneResult?.success(granted)
            pendingPhoneResult = null
            if (granted) startLiveUpdates()
        }
    }

    override fun onDestroy() {
        monitor?.stopListening()
        scope.cancel()
        super.onDestroy()
    }
}
