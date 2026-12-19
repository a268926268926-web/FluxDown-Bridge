package com.galbrena.fluxdownbridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

internal fun shouldRestoreOnBoot(
    action: String?,
    readEnabled: () -> Boolean,
    readRestoreOnBoot: () -> Boolean,
): Boolean {
    if (action != Intent.ACTION_BOOT_COMPLETED) return false
    if (!readEnabled()) return false
    return readRestoreOnBoot()
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (!shouldRestoreOnBoot(
                intent?.action,
                { BridgePrefs.enabled(context) },
                { BridgePrefs.restoreOnBoot(context) },
            )
        ) return
        runCatching { BridgeService.start(context) }
    }
}
