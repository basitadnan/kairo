package com.megaschedule.app.portal

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.result.ActivityResult
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import com.getcapacitor.PermissionState
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.ActivityCallback
import com.getcapacitor.annotation.CapacitorPlugin
import com.getcapacitor.annotation.Permission
import com.getcapacitor.annotation.PermissionCallback
import com.megaschedule.app.portal.core.Change
import com.megaschedule.app.portal.core.ChangeKind
import com.megaschedule.app.portal.core.CourseRef
import com.megaschedule.app.portal.core.Health
import com.megaschedule.app.portal.core.Page
import com.megaschedule.app.portal.core.PortalRecord
import com.megaschedule.app.portal.core.SessionMachine

@CapacitorPlugin(
    name = "PortalMonitor",
    permissions = [
        Permission(
            alias = "notifications",
            strings = [Manifest.permission.POST_NOTIFICATIONS],
        ),
    ],
)
class PortalMonitorPlugin : Plugin() {

    companion object {
        @Volatile
        private var loginRequested = false

        /** Called when the user taps the "session expired" notification. */
        @JvmStatic
        fun requestOpenLogin() {
            loginRequested = true
        }
    }

    private fun recordToJs(r: PortalRecord): JSObject {
        val o = JSObject()
        o.put("key", r.key)
        o.put("kind", r.kind)
        val f = JSObject()
        r.fields.forEach { (k, v) -> f.put(k, v) }
        o.put("fields", f)
        return o
    }

    private fun statusJson(): JSObject {
        val ctx = context
        PortalRuntime.init(ctx)
        val cfg = PortalSettings.load(ctx)
        val m = PortalStore.machine()
        val out = JSObject()
        out.put("enabled", cfg.enabled)
        out.put("keepAliveMin", cfg.keepAliveMin)
        out.put("sweepMin", cfg.sweepMin)
        out.put("quietStartMin", cfg.quietStartMin)
        out.put("quietEndMin", cfg.quietEndMin)
        out.put("keepAliveInQuiet", cfg.keepAliveInQuiet)
        out.put("onlyThisDevice", cfg.onlyThisDevice)
        out.put("dryRun", cfg.dryRun)
        out.put("setupDone", cfg.setupDone)
        out.put("hasSession", CookieVault.hasSession(ctx))
        out.put("notificationsEnabled", PortalNotifier.notificationsEnabled(ctx))
        out.put("health", m.health.name)
        out.put("healthLabel", m.health.label)
        out.put("pauseReason", m.pauseReason ?: "")
        out.put("lastError", m.lastError ?: "")
        out.put("backoffMs", m.backoffMs)
        out.put("consecutiveUnexpectedSweeps", m.consecutiveUnexpectedSweeps)
        out.put("lastKeepAliveAt", PortalStore.lastKeepAliveAt())
        out.put("lastSweepAt", PortalStore.lastSweepAt())
        out.put("lastSweepAttemptAt", PortalStore.lastSweepAttemptAt())

        val checks = PortalStore.checksAll()
        val snaps = PortalStore.snapshotAll()
        val coursesArr = JSArray()
        for (c in PortalStore.courses()) {
            val co = JSObject()
            co.put("id", c.id)
            co.put("name", c.name)
            val checksObj = JSObject()
            val dataObj = JSObject()
            for (p in Page.ORDERED) {
                val k = PortalStore.key(c.id, p)
                checks[k]?.let { ci ->
                    val o = JSObject()
                    o.put("at", ci.at)
                    o.put("state", ci.state)
                    o.put("detail", ci.detail)
                    checksObj.put(p.name, o)
                }
                snaps[k]?.let { snap ->
                    val arr = JSArray()
                    snap.records.forEach { arr.put(recordToJs(it)) }
                    dataObj.put(p.name, arr)
                }
            }
            co.put("checks", checksObj)
            co.put("data", dataObj)
            coursesArr.put(co)
        }
        out.put("courses", coursesArr)

        val changesArr = JSArray()
        PortalStore.recentChanges().forEach { ch ->
            val o = JSObject()
            o.put("at", ch.at)
            o.put("text", ch.text)
            changesArr.put(o)
        }
        out.put("changes", changesArr)

        val samplesArr = JSArray()
        SampleStore.list(ctx).forEach { f ->
            val o = JSObject()
            o.put("name", f.name)
            o.put("path", f.absolutePath)
            o.put("size", f.length())
            o.put("at", f.lastModified())
            samplesArr.put(o)
        }
        out.put("samples", samplesArr)
        out.put("samplesDir", SampleStore.dir(ctx).absolutePath)
        return out
    }

    @PluginMethod
    fun getStatus(call: PluginCall) {
        call.resolve(statusJson())
    }

    @PluginMethod
    fun updateSettings(call: PluginCall) {
        val ctx = context
        PortalRuntime.init(ctx)
        val cur = PortalSettings.load(ctx)
        fun b(key: String, def: Boolean): Boolean = call.getBoolean(key, def) ?: def
        fun i(key: String, def: Int): Int = call.getInt(key, def) ?: def
        val cfg = PortalConfig(
            enabled = b("enabled", cur.enabled),
            keepAliveMin = i("keepAliveMin", cur.keepAliveMin).coerceIn(5, 60),
            sweepMin = i("sweepMin", cur.sweepMin).coerceIn(30, 60),
            quietStartMin = i("quietStartMin", cur.quietStartMin).coerceIn(0, 1439),
            quietEndMin = i("quietEndMin", cur.quietEndMin).coerceIn(0, 1439),
            keepAliveInQuiet = b("keepAliveInQuiet", cur.keepAliveInQuiet),
            onlyThisDevice = b("onlyThisDevice", cur.onlyThisDevice),
            dryRun = b("dryRun", cur.dryRun),
            setupDone = b("setupDone", cur.setupDone),
        )
        val wasEnabled = cur.enabled
        PortalSettings.save(ctx, cfg)
        if (cfg.enabled && !wasEnabled) {
            val m = SessionMachine(PortalStore.machine())
            if (m.state.health == Health.PAUSED || m.state.health == Health.CLOUDFLARE) {
                m.manualRefresh()
                PortalStore.setMachine(m.state)
            }
        }
        PortalRuntime.syncServiceState(ctx)
        if (cfg.enabled && !wasEnabled && PortalRuntime.shouldRun(ctx) && !PortalStore.machine().stopped) {
            PortalRuntime.refreshNow(ctx)
        }
        call.resolve(statusJson())
    }

    @PluginMethod
    fun refreshNow(call: PluginCall) {
        val ctx = context
        PortalRuntime.init(ctx)
        if (!CookieVault.hasSession(ctx)) {
            call.reject("Not logged in to CUOnline yet")
            return
        }
        val cfg = PortalSettings.load(ctx)
        if (!cfg.enabled) {
            call.reject("Portal sync is off")
            return
        }
        if (!cfg.onlyThisDevice) {
            call.reject("This device is set not to poll")
            return
        }
        if (!PortalRuntime.refreshNow(ctx)) {
            call.reject("Could not start refresh")
            return
        }
        call.resolve(JSObject().put("started", true))
    }

    @PluginMethod
    fun openLogin(call: PluginCall) {
        val intent = Intent(context, PortalLoginActivity::class.java)
        startActivityForResult(call, intent, "loginResult")
    }

    @ActivityCallback
    private fun loginResult(call: PluginCall?, result: ActivityResult) {
        if (call == null) return
        val loggedIn = result.resultCode == Activity.RESULT_OK
        if (loggedIn && PortalSettings.load(context).enabled && PortalRuntime.shouldRun(context)) {
            PortalRuntime.startService(context, PortalRuntime.ACTION_REFRESH_NOW)
        }
        val r = JSObject()
        r.put("loggedIn", loggedIn)
        call.resolve(r)
    }

    @PluginMethod
    fun forgetSession(call: PluginCall) {
        val ctx = context
        PortalRuntime.init(ctx)
        PortalRuntime.stopService(ctx)
        CookieVault.clear(ctx)
        PortalStore.clearData()
        SampleStore.clear(ctx)
        call.resolve(statusJson())
    }

    @PluginMethod
    fun requestNotificationPermission(call: PluginCall) {
        if (Build.VERSION.SDK_INT < 33 || getPermissionState("notifications") == PermissionState.GRANTED) {
            call.resolve(JSObject().put("granted", PortalNotifier.notificationsEnabled(context)))
            return
        }
        requestPermissionForAlias("notifications", call, "notificationPermissionCallback")
    }

    @PermissionCallback
    private fun notificationPermissionCallback(call: PluginCall?) {
        val r = JSObject()
        r.put("granted", getPermissionState("notifications") == PermissionState.GRANTED)
        call?.resolve(r)
    }

    @PluginMethod
    fun consumeLoginRequest(call: PluginCall) {
        val r = JSObject()
        r.put("requested", loginRequested)
        loginRequested = false
        call.resolve(r)
    }

    /** Posts a sample change alert through the same path real portal changes use. */
    @PluginMethod
    fun sendTestNotification(call: PluginCall) {
        val ctx = context
        PortalRuntime.init(ctx)
        if (!PortalNotifier.notificationsEnabled(ctx)) {
            call.resolve(JSObject().put("posted", false).put("reason", "Notifications are blocked in Android settings"))
            return
        }
        PortalNotifier.notifyChanges(
            ctx,
            listOf(
                Change(
                    kind = ChangeKind.NEW_ASSIGNMENT,
                    page = Page.ASSIGNMENTS,
                    courseId = "test",
                    courseName = "Kairo test alert",
                    message = "Test notification — real portal changes arrive like this.",
                ),
            ),
        )
        call.resolve(JSObject().put("posted", true))
    }

    @PluginMethod
    fun openBatterySettings(call: PluginCall) {
        val ctx = context
        val primary = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        val opened = startFirst(ctx, listOf(primary, appInfoIntent(ctx)))
        call.resolve(JSObject().put("opened", opened))
    }

    @PluginMethod
    fun openAppInfo(call: PluginCall) {
        val opened = startFirst(context, listOf(appInfoIntent(context)))
        call.resolve(JSObject().put("opened", opened))
    }

    @PluginMethod
    fun openAutoStartSettings(call: PluginCall) {
        // OEM auto-start managers are not standard; try known components then fall back to app info.
        val candidates = listOf(
            "com.transsion.phonemaster" to "com.transsion.phonemaster.ui.activity.AutoStartActivity",
            "com.transsion.phonemaster" to "com.transsion.phonemaster.ui.activity.AutoStartManagerActivity",
            "com.mediatek.security" to "com.mediatek.security.ui.AutoStartManagementActivity",
            "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
            "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
            "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
            "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
            "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
        )
        val intents = candidates.map { (pkg, cls) ->
            Intent().setComponent(ComponentName(pkg, cls))
        } + appInfoIntent(context)
        val opened = startFirst(context, intents)
        call.resolve(JSObject().put("opened", opened))
    }

    private fun appInfoIntent(ctx: android.content.Context): Intent =
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${ctx.packageName}"),
        )

    private fun startFirst(ctx: android.content.Context, intents: List<Intent>): Boolean {
        for (intent in intents) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(intent)
                return true
            } catch (e: Exception) {
                // try next candidate
            }
        }
        return false
    }
}
