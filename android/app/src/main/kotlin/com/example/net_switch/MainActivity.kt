package com.example.net_switch

import android.Manifest
import android.app.StatusBarManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.example.net_switch.priv.PrivilegeBridge
import com.example.net_switch.priv.TargetNetworkMode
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
import rikka.shizuku.Shizuku

class MainActivity : FlutterActivity() {

    companion object {
        private const val METHOD_CHANNEL = "com.example.net_switch/methods"
        private const val EVENT_CHANNEL = "com.example.net_switch/events"
        private const val REQ_PHONE = 1001
        private const val REQ_SHIZUKU = 1002
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var controller: NetworkController
    private var pendingPhoneResult: MethodChannel.Result? = null
    private var pendingShizukuResult: MethodChannel.Result? = null
    private var eventSink: EventChannel.EventSink? = null

    private val shizukuPermissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == REQ_SHIZUKU) {
                runOnUiThread {
                    pendingShizukuResult?.success(grantResult == PackageManager.PERMISSION_GRANTED)
                    pendingShizukuResult = null
                }
            }
        }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        controller = NetworkController.get(applicationContext)
        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)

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
                    controller.monitor.stopListening()
                }
            })
    }

    private fun startLiveUpdates() {
        if (eventSink == null) return
        scope.launch {
            val slot = withContext(Dispatchers.IO) { controller.getSelectedSlot() }
            controller.monitor.startListening(slot) { label ->
                runOnUiThread { eventSink?.success(label) }
            }
        }
    }

    private fun handleMethod(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "getStatus" -> scope.launch {
                val snapshot = withContext(Dispatchers.IO) { controller.getStatusSnapshot() }
                result.success(snapshot)
            }

            "setNetworkMode" -> {
                val target = TargetNetworkMode.fromId(call.argument<String>("mode"))
                scope.launch {
                    val res = withContext(Dispatchers.IO) { controller.switchTo(target) }
                    result.success(
                        res.fold(
                            onSuccess = { mapOf("success" to true, "mode" to it.id) },
                            onFailure = { mapOf("success" to false, "error" to (it.message ?: "Unknown error")) },
                        )
                    )
                }
            }

            "setSlot" -> {
                val slot = call.argument<Int>("slot") ?: 0
                controller.setSelectedSlot(slot)
                startLiveUpdates()
                controller.requestTileRefresh()
                result.success(true)
            }

            "setTileFourGMode" -> {
                controller.setTileFourGMode(TargetNetworkMode.fromId(call.argument<String>("mode")))
                result.success(true)
            }

            "requestPhonePermission" -> {
                if (controller.monitor.hasReadPhoneStatePermission()) {
                    result.success(true)
                } else {
                    pendingPhoneResult?.success(false)
                    pendingPhoneResult = result
                    requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE), REQ_PHONE)
                }
            }

            "requestShizukuPermission" -> {
                val bridge = controller.bridge
                when {
                    !bridge.isShizukuRunning() -> result.success(false)
                    bridge.hasShizukuPermission() -> result.success(true)
                    Shizuku.isPreV11() -> result.error("SHIZUKU_OLD", "Shizuku is too old; update it.", null)
                    else -> {
                        pendingShizukuResult?.success(false)
                        pendingShizukuResult = result
                        Shizuku.requestPermission(REQ_SHIZUKU)
                    }
                }
            }

            "requestAddTile" -> requestAddTile(result)

            "openMobileNetworkSettings" -> result.success(
                tryStart(Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS)) ||
                    tryStart(Intent(Settings.ACTION_DATA_ROAMING_SETTINGS)) ||
                    tryStart(Intent(Settings.ACTION_WIRELESS_SETTINGS))
            )

            "openShizukuApp" -> {
                val launch = packageManager.getLaunchIntentForPackage(PrivilegeBridge.SHIZUKU_PACKAGE)
                result.success(
                    if (launch != null) tryStart(launch)
                    else tryStart(Intent(Intent.ACTION_VIEW,
                        Uri.parse("market://details?id=${PrivilegeBridge.SHIZUKU_PACKAGE}"))) ||
                        tryStart(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")))
                )
            }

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
            val sbm = getSystemService(StatusBarManager::class.java)
            sbm.requestAddTileService(
                ComponentName(this, NetworkTileService::class.java),
                getString(R.string.tile_label),
                Icon.createWithResource(this, R.drawable.ic_tile_5g),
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
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        if (::controller.isInitialized) controller.monitor.stopListening()
        scope.cancel()
        super.onDestroy()
    }
}
