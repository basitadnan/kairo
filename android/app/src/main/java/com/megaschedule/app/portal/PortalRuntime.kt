package com.megaschedule.app.portal

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.megaschedule.app.portal.core.SessionMachine

/** Startup / stop decisions shared by the plugin, login activity, boot receiver and service. */
object PortalRuntime {
    const val ACTION_REFRESH_NOW = "com.megaschedule.app.portal.action.REFRESH_NOW"

    fun init(context: Context) {
        PortalStore.init(context)
        PortalNotifier.ensureChannels(context)
    }

    fun shouldRun(context: Context): Boolean {
        val cfg = PortalSettings.load(context)
        return cfg.enabled && cfg.onlyThisDevice && CookieVault.hasSession(context)
    }

    /** Starts or stops the foreground service to match settings, session and state machine. */
    fun syncServiceState(context: Context) {
        init(context)
        if (!shouldRun(context) || PortalStore.machine().stopped) {
            stopService(context)
            return
        }
        startService(context, null)
    }

    fun startService(context: Context, action: String?) {
        val intent = Intent(context, PortalService::class.java)
        if (action != null) intent.action = action
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (e: Exception) {
            // Background start restrictions (e.g. after boot on some OEMs): the user can reopen the app.
        }
    }

    fun stopService(context: Context) {
        try {
            context.stopService(Intent(context, PortalService::class.java))
        } catch (e: Exception) {
            // ignore
        }
        PortalNotifier.cancelOngoing(context)
    }

    /** Called once the login WebView captured fresh cookies. */
    fun onLoggedIn(context: Context) {
        init(context)
        val machine = SessionMachine(PortalStore.machine())
        machine.onLogin()
        PortalStore.setMachine(machine.state)
        if (shouldRun(context)) {
            startService(context, ACTION_REFRESH_NOW)
        }
    }

    /** User pressed "Refresh now": clear pause/backoff and run one sweep immediately. */
    fun refreshNow(context: Context): Boolean {
        init(context)
        val cfg = PortalSettings.load(context)
        if (!CookieVault.hasSession(context)) return false
        if (!cfg.enabled) return false
        if (!cfg.onlyThisDevice) return false
        val machine = SessionMachine(PortalStore.machine())
        machine.manualRefresh()
        PortalStore.setMachine(machine.state)
        startService(context, ACTION_REFRESH_NOW)
        return true
    }
}
