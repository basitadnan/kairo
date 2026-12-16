package com.megaschedule.app.portal

import android.content.Context

data class PortalConfig(
    val enabled: Boolean = false,
    val keepAliveMin: Int = 12,
    val sweepMin: Int = 45,
    val quietStartMin: Int = 0,
    val quietEndMin: Int = 7 * 60,
    val keepAliveInQuiet: Boolean = true,
    val onlyThisDevice: Boolean = true,
    val dryRun: Boolean = false,
    val setupDone: Boolean = false,
)

object PortalSettings {
    private const val PREFS = "portal_prefs"

    fun load(context: Context): PortalConfig {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return PortalConfig(
            enabled = p.getBoolean("enabled", false),
            keepAliveMin = p.getInt("keepAliveMin", 12).coerceIn(5, 60),
            sweepMin = p.getInt("sweepMin", 45).coerceIn(30, 60),
            quietStartMin = p.getInt("quietStartMin", 0).coerceIn(0, 1439),
            quietEndMin = p.getInt("quietEndMin", 420).coerceIn(0, 1439),
            keepAliveInQuiet = p.getBoolean("keepAliveInQuiet", true),
            onlyThisDevice = p.getBoolean("onlyThisDevice", true),
            dryRun = p.getBoolean("dryRun", false),
            setupDone = p.getBoolean("setupDone", false),
        )
    }

    fun save(context: Context, cfg: PortalConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("enabled", cfg.enabled)
            .putInt("keepAliveMin", cfg.keepAliveMin.coerceIn(5, 60))
            .putInt("sweepMin", cfg.sweepMin.coerceIn(30, 60))
            .putInt("quietStartMin", cfg.quietStartMin.coerceIn(0, 1439))
            .putInt("quietEndMin", cfg.quietEndMin.coerceIn(0, 1439))
            .putBoolean("keepAliveInQuiet", cfg.keepAliveInQuiet)
            .putBoolean("onlyThisDevice", cfg.onlyThisDevice)
            .putBoolean("dryRun", cfg.dryRun)
            .putBoolean("setupDone", cfg.setupDone)
            .commit()
    }
}
