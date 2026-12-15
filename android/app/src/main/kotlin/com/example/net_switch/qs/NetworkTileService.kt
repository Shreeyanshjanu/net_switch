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
import com.example.net_switch.priv.PrivilegeMode
import com.example.net_switch.priv.TargetNetworkMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NetworkTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var controller: NetworkController

    override fun onCreate() {
        super.onCreate()
        controller = NetworkController(applicationContext)
    }

    override fun onStartListening() {
        super.onStartListening()
        scope.launch {
            refreshTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val action = Runnable {
            scope.launch {
                val priv = controller.bridge.activePrivilegeMode()
                if (priv == PrivilegeMode.NONE || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                    withContext(Dispatchers.Main) {
                        val intent = Intent(this@NetworkTileService, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            val pi = PendingIntent.getActivity(
                                this@NetworkTileService, 0, intent,
                                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                            )
                            startActivityAndCollapse(pi)
                        } else {
                            @Suppress("DEPRECATION")
                            startActivityAndCollapse(intent)
                        }
                    }
                    return@launch
                }

                val slot = controller.getSelectedSlot()
                val current = controller.bridge.readCurrentTargetMode(slot)
                // Toggles between 5G Auto and 4G / LTE
                val next = if (current == TargetNetworkMode.FIVE_G_PREFERRED) {
                    TargetNetworkMode.FOUR_G_PREFERRED
                } else {
                    TargetNetworkMode.FIVE_G_PREFERRED
                }

                withContext(Dispatchers.Main) {
                    updateTileUi(
                        state = Tile.STATE_ACTIVE,
                        label = "Switching...",
                        subtitle = next.label,
                        is5g = next == TargetNetworkMode.FIVE_G_PREFERRED
                    )
                }

                val result = controller.switchTo(next)
                withContext(Dispatchers.Main) {
                    result.onFailure { err ->
                        Toast.makeText(
                            this@NetworkTileService,
                            "Switch failed: ${err.message}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                refreshTile()
            }
        }

        if (isLocked) {
            unlockAndRun(action)
        } else {
            action.run()
        }
    }

    private suspend fun refreshTile() {
        val priv = controller.bridge.activePrivilegeMode()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            withContext(Dispatchers.Main) {
                updateTileUi(Tile.STATE_INACTIVE, "4G / 5G", "Android 12+ req.", false)
            }
            return
        }
        if (priv == PrivilegeMode.NONE) {
            withContext(Dispatchers.Main) {
                updateTileUi(Tile.STATE_INACTIVE, "4G / 5G", "Tap to setup", false)
            }
            return
        }

        val slot = controller.getSelectedSlot()
        val mode = controller.bridge.readCurrentTargetMode(slot)
        val live = controller.monitor.getCurrentLiveNetworkLabel()

        withContext(Dispatchers.Main) {
            when (mode) {
                TargetNetworkMode.FIVE_G_PREFERRED -> updateTileUi(
                    state = Tile.STATE_ACTIVE,
                    label = "5G Auto",
                    subtitle = live,
                    is5g = true
                )
                TargetNetworkMode.FOUR_G_PREFERRED -> updateTileUi(
                    state = Tile.STATE_INACTIVE,
                    label = "4G / LTE",
                    subtitle = live,
                    is5g = false
                )
                TargetNetworkMode.FOUR_G_ONLY -> updateTileUi(
                    state = Tile.STATE_INACTIVE,
                    label = "4G Only",
                    subtitle = live,
                    is5g = false
                )
                TargetNetworkMode.UNKNOWN -> updateTileUi(
                    state = Tile.STATE_INACTIVE,
                    label = "Network Mode",
                    subtitle = "Unavailable",
                    is5g = false
                )
            }
        }
    }

    private fun updateTileUi(state: Int, label: String, subtitle: String, is5g: Boolean) {
        val tile = qsTile ?: return
        tile.state = state
        tile.label = label
        tile.icon = Icon.createWithResource(
            this,
            if (is5g) R.drawable.ic_tile_5g else R.drawable.ic_tile_4g
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            tile.stateDescription = "$label ($subtitle)"
        }
        tile.updateTile()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
