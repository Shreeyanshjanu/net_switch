package com.example.net_switch.qs

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.example.net_switch.MainActivity
import com.example.net_switch.NetworkController
import com.example.net_switch.R
import com.example.net_switch.priv.NetworkModeLogic
import com.example.net_switch.priv.PrivilegeMode
import com.example.net_switch.priv.TargetNetworkMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Quick Settings tile: tap toggles 5G Auto <-> 4G (LTE preferred or LTE only,
 * configurable in the app). The tile label always reflects the mode read back
 * from Telephony – never an optimistic/fake state.
 *
 * Note: tiles in STATE_UNAVAILABLE receive no clicks, so "setup required" is
 * shown as STATE_INACTIVE and a tap opens the app.
 */
class NetworkTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var controller: NetworkController
    private var refreshJob: Job? = null
    @Volatile private var switching = false

    override fun onCreate() {
        super.onCreate()
        controller = NetworkController.get(applicationContext)
    }

    override fun onTileAdded() {
        super.onTileAdded()
        refresh()
    }

    override fun onStartListening() {
        super.onStartListening()
        if (!switching) refresh()
    }

    override fun onStopListening() {
        refreshJob?.cancel()
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        if (switching) return
        if (isLocked) unlockAndRun { handleClick() } else handleClick()
    }

    private fun handleClick() {
        scope.launch {
            val privilege = withContext(Dispatchers.IO) { controller.bridge.activePrivilegeMode() }
            if (privilege == PrivilegeMode.NONE || controller.unsupportedReason(privilege) != null) {
                openSettings()
                return@launch
            }

            switching = true
            try {
                val current = withContext(Dispatchers.IO) { controller.readModeState().mode }
                if (current == TargetNetworkMode.UNKNOWN) {
                    openSettings()
                    return@launch
                }
                val next = NetworkModeLogic.nextTileMode(current, controller.getTileFourGMode())
                render(Tile.STATE_ACTIVE, "Switching…", next.label, next == TargetNetworkMode.FIVE_G_PREFERRED)

                val result = withContext(Dispatchers.IO) { controller.switchTo(next) }
                result.onFailure { err ->
                    Toast.makeText(
                        applicationContext, "Network switch failed: ${err.message}", Toast.LENGTH_LONG
                    ).show()
                }
            } finally {
                switching = false
            }
            refresh()
        }
    }

    private fun openSettings() {
        val intent = Intent(android.provider.Settings.ACTION_NETWORK_OPERATOR_SETTINGS)
        if (intent.resolveActivity(packageManager) == null) intent.setClass(this, MainActivity::class.java)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }

    private fun refresh() {
        refreshJob?.cancel()
        refreshJob = scope.launch {
            val reason = withContext(Dispatchers.IO) { controller.unsupportedReason() }
            if (reason != null) {
                val sub = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) "Android 12+ needed" else "Mobile network settings"
                render(Tile.STATE_INACTIVE, "4G / 5G", sub, false)
                return@launch
            }
            val (state, live) = withContext(Dispatchers.IO) {
                val s = controller.readModeState()
                s to controller.monitor.liveNetworkLabel(controller.getSelectedSlot())
            }
            when (state.mode) {
                TargetNetworkMode.FIVE_G_PREFERRED -> render(Tile.STATE_ACTIVE, "5G Auto", live, true)
                TargetNetworkMode.FOUR_G_PREFERRED -> render(Tile.STATE_INACTIVE, "4G / LTE", live, false)
                TargetNetworkMode.FOUR_G_ONLY -> render(Tile.STATE_INACTIVE, "4G Only", live, false)
                TargetNetworkMode.LEGACY_ONLY -> render(Tile.STATE_INACTIVE, "2G / 3G", "Tap for 5G Auto", false)
                TargetNetworkMode.UNKNOWN -> render(Tile.STATE_INACTIVE, "4G / 5G", state.error ?: "Unknown", false)
            }
        }
    }

    private fun render(state: Int, label: String, subtitle: String, is5g: Boolean) {
        val tile = qsTile ?: return
        tile.state = state
        tile.label = label
        tile.icon = Icon.createWithResource(this, if (is5g) R.drawable.ic_tile_5g else R.drawable.ic_tile_4g)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = subtitle.take(40)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) tile.stateDescription = "$label, $subtitle"
        tile.updateTile()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
