package com.megaschedule.app.portal

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restarts monitoring after reboot or app update, when sync is enabled and a session exists. */
class PortalBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        PortalRuntime.init(context)
        if (PortalRuntime.shouldRun(context) && !PortalStore.machine().stopped) {
            PortalRuntime.startService(context, null)
        }
    }
}
