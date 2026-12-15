package com.example.net_switch

import android.content.Context
import android.content.Intent
import android.provider.Settings

// Resolve only system activities, including OEMs with a single wireless settings page.
fun networkSettings(context: Context): Sequence<Intent> = sequenceOf(
    Settings.ACTION_NETWORK_OPERATOR_SETTINGS,
    Settings.ACTION_DATA_ROAMING_SETTINGS,
    Settings.ACTION_WIRELESS_SETTINGS,
    Settings.ACTION_SETTINGS,
).mapNotNull { action ->
    val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val activity = context.packageManager.resolveActivity(intent,
        android.content.pm.PackageManager.MATCH_SYSTEM_ONLY or
            android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
        ?: return@mapNotNull null
    if (!activity.exported || (activity.permission != null &&
        context.checkSelfPermission(activity.permission) != android.content.pm.PackageManager.PERMISSION_GRANTED)) {
        return@mapNotNull null
    }
    intent.setClassName(activity.packageName, activity.name)
}
