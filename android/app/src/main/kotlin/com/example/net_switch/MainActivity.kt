package com.example.net_switch

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.TileService
import androidx.core.app.ActivityCompat
import com.example.net_switch.priv.TargetNetworkMode
import com.example.net_switch.qs.NetworkTileService
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

class MainActivity : FlutterActivity() {

    private val methodChannelName = "com.example.net_switch/methods"
    private val eventChannelName = "com.example.net_switch/events"
    private val phonePermissionRequestCode = 1001
    private val shizukuPermissionRequestCode = 1002

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var controller: NetworkController
    private var pendingPhoneResult: MethodChannel.Result? = null
    private var pendingShizukuResult: MethodChannel.Result? = null

    private val shizukuPermissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == shizukuPermissionRequestCode) {
                pendingShizukuResult?.success(grantResult == PackageManager.PERMISSION_GRANTED)
                pendingShizukuResult = null
            }
        }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        controller = NetworkController(applicationContext)
        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, methodChannelName)
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    "getStatus" -> {
                        scope.launch {
                            val snapshot = controller.getStatusSnapshot()
                            withContext(Dispatchers.Main) { result.success(snapshot) }
                        }
                    }

                    "setNetworkMode" -> {
                        val modeId = call.argument<String>("mode")
                        val target = TargetNetworkMode.fromId(modeId)
                        scope.launch {
                            val switchRes = controller.switchTo(target)
                            TileService.requestListeningState(
                                applicationContext,
                                ComponentName(applicationContext, NetworkTileService::class.java)
                            )
                            withContext(Dispatchers.Main) {
                                switchRes.fold(
                                    onSuccess = { confirmed ->
                                        result.success(mapOf("success" to true, "mode" to confirmed.id))
                                    },
                                    onFailure = { err ->
                                        result.success(mapOf("success" to false, "error" to (err.message ?: "Unknown error")))
                                    }
                                )
                            }
                        }
                    }

                    "requestPhonePermission" -> {
                        if (controller.monitor.hasReadPhoneStatePermission()) {
                            result.success(true)
                        } else {
                            pendingPhoneResult = result
                            ActivityCompat.requestPermissions(
                                this,
                                arrayOf(Manifest.permission.READ_PHONE_STATE),
                                phonePermissionRequestCode
                            )
                        }
                    }

                    "requestShizukuPermission" -> {
                        if (!controller.bridge.isShizukuRunning()) {
                            result.success(false)
                            return@setMethodCallHandler
                        }
                        if (controller.bridge.hasShizukuPermission()) {
                            result.success(true)
                            return@setMethodCallHandler
                        }
                        pendingShizukuResult = result
                        Shizuku.requestPermission(shizukuPermissionRequestCode)
                    }

                    "requestAddTile" -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            val sbm = getSystemService(StatusBarManager::class.java)
                            sbm.requestAddTileService(
                                ComponentName(this, NetworkTileService::class.java),
                                "5G / 4G Switch",
                                Icon.createWithResource(this, R.drawable.ic_tile_5g),
                                mainExecutor
                            ) { status ->
                                result.success(status)
                            }
                        } else {
                            result.success(-1)
                        }
                    }

                    "openMobileNetworkSettings" -> {
                        val intent = Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        startActivity(intent)
                        result.success(true)
                    }

                    "openShizukuApp" -> {
                        val launch = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                        if (launch != null) {
                            startActivity(launch)
                            result.success(true)
                        } else {
                            result.success(false)
                        }
                    }

                    else -> result.notImplemented()
                }
            }

        EventChannel(flutterEngine.dartExecutor.binaryMessenger, eventChannelName)
            .setStreamHandler(object : EventChannel.StreamHandler {
                override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                    controller.monitor.startListening { liveLabel ->
                        runOnUiThread { events?.success(liveLabel) }
                    }
                }

                override fun onCancel(arguments: Any?) {
                    controller.monitor.stopListening()
                }
            })
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == phonePermissionRequestCode) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            pendingPhoneResult?.success(granted)
            pendingPhoneResult = null
        }
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        controller.monitor.stopListening()
        scope.cancel()
        super.onDestroy()
    }
}
