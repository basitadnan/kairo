package com.megaschedule.app.portal

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import com.megaschedule.app.portal.core.Cadence
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.random.Random

/**
 * Foreground service (specialUse type) that keeps the portal session alive and
 * runs full sweeps on schedule. All network work happens on one worker thread,
 * sequentially. Stops itself on expiry/Cloudflare/3-strikes or when disabled.
 */
class PortalService : Service() {
    private lateinit var handler: Handler
    private lateinit var worker: HandlerThread
    private val tickRunnable = Runnable { tick() }
    private var backoffUntil = 0L

    @Volatile
    private var ending = false

    override fun onCreate() {
        super.onCreate()
        PortalRuntime.init(this)
        worker = HandlerThread("portal-worker").apply { start() }
        handler = Handler(worker.looper)
        startForegroundCompat("Monitoring CUOnline")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        PortalRuntime.init(this)
        if (!PortalRuntime.shouldRun(this)) {
            stopSelfCompat()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelfCompat()
                return START_NOT_STICKY
            }
            PortalRuntime.ACTION_REFRESH_NOW -> {
                handler.removeCallbacks(tickRunnable)
                handler.post { manualRefresh() }
            }
            else -> {
                handler.removeCallbacks(tickRunnable)
                handler.post(tickRunnable)
            }
        }
        return START_STICKY
    }

    private fun tick() {
        if (ending) return
        if (!PortalRuntime.shouldRun(this) || PortalStore.machine().stopped) {
            stopSelfCompat()
            return
        }
        val cfg = PortalSettings.load(this)
        val now = System.currentTimeMillis()
        val quiet = Cadence.isQuiet(minuteOfDay(now), cfg.quietStartMin, cfg.quietEndMin)
        val backoffActive = backoffUntil > now
        var ran = false
        var outcome = PortalEngine.Outcome()
        if (!backoffActive) {
            val lastKeep = PortalStore.lastKeepAliveAt()
            val lastSweep = PortalStore.lastSweepAt()
            val sweepDue = lastSweep == 0L || now - lastSweep >= cfg.sweepMin * Cadence.MINUTE_MS
            val keepDue = lastKeep == 0L || now - lastKeep >= cfg.keepAliveMin * Cadence.MINUTE_MS
            if (sweepDue && !quiet) {
                ran = true
                outcome = PortalEngine(this).runSweep()
            } else if (keepDue && (!quiet || cfg.keepAliveInQuiet)) {
                ran = true
                outcome = PortalEngine(this).runKeepAlive()
            }
        }
        if (ending) return
        if (ran) {
            if (outcome.stop) {
                stopSelfCompat()
                return
            }
            backoffUntil = if (outcome.backoffMs > 0) System.currentTimeMillis() + outcome.backoffMs else 0L
        }
        PortalReminders.check(this)
        updateOngoing(cfg)
        scheduleNext()
    }

    private fun manualRefresh() {
        if (ending) return
        handler.removeCallbacks(tickRunnable)
        if (!PortalRuntime.shouldRun(this)) {
            stopSelfCompat()
            return
        }
        PortalNotifier.updateOngoing(this, "Checking CUOnline…")
        val outcome = PortalEngine(this).runSweep()
        if (ending) return
        if (outcome.stop) {
            stopSelfCompat()
            return
        }
        backoffUntil = if (outcome.backoffMs > 0) System.currentTimeMillis() + outcome.backoffMs else 0L
        PortalReminders.check(this)
        updateOngoing(PortalSettings.load(this))
        scheduleNext()
    }

    private fun scheduleNext() {
        if (ending) return
        if (!PortalRuntime.shouldRun(this) || PortalStore.machine().stopped) {
            stopSelfCompat()
            return
        }
        val cfg = PortalSettings.load(this)
        val now = System.currentTimeMillis()
        val delay: Long = if (backoffUntil > now) {
            backoffUntil - now
        } else {
            val minute = minuteOfDay(now)
            val quiet = Cadence.isQuiet(minute, cfg.quietStartMin, cfg.quietEndMin)
            val lastKeep = PortalStore.lastKeepAliveAt()
            val lastSweep = PortalStore.lastSweepAt()
            val sweepDueDelay =
                if (lastSweep == 0L) 0L else maxOf(0L, lastSweep + cfg.sweepMin * Cadence.MINUTE_MS - now)
            val keepDueDelay =
                if (lastKeep == 0L) 0L else maxOf(0L, lastKeep + cfg.keepAliveMin * Cadence.MINUTE_MS - now)
            if (quiet) {
                val quietEndDelay =
                    Cadence.minutesUntilQuietEnd(minute, cfg.quietStartMin, cfg.quietEndMin) * Cadence.MINUTE_MS
                if (cfg.keepAliveInQuiet) minOf(quietEndDelay, keepDueDelay) else quietEndDelay
            } else {
                minOf(sweepDueDelay, keepDueDelay)
            }
        }
        val wait = if (delay <= 0L) {
            1_000L
        } else {
            delay + if (delay >= Cadence.MINUTE_MS) Random.nextLong(0, 60_000L) else 0L
        }
        handler.removeCallbacks(tickRunnable)
        handler.postDelayed(tickRunnable, wait)
    }

    private fun updateOngoing(cfg: PortalConfig) {
        val last = PortalStore.lastKeepAliveAt()
        val time = if (last > 0L) SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(last)) else "—"
        PortalNotifier.updateOngoing(
            this,
            "Monitoring CUOnline · last check $time · sweep every ${cfg.sweepMin}m",
        )
    }

    private fun minuteOfDay(now: Long): Int {
        val cal = Calendar.getInstance()
        cal.timeInMillis = now
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }

    private fun startForegroundCompat(text: String) {
        val notification = PortalNotifier.ongoingNotification(this, text)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(ID_ONGOING, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(ID_ONGOING, notification)
        }
    }

    private fun stopSelfCompat() {
        if (ending) return
        ending = true
        handler.removeCallbacksAndMessages(null)
        PortalNotifier.cancelOngoing(this)
        if (Build.VERSION.SDK_INT >= 24) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onDestroy() {
        ending = true
        if (::handler.isInitialized) handler.removeCallbacksAndMessages(null)
        if (::worker.isInitialized) worker.quitSafely()
        PortalNotifier.cancelOngoing(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ID_ONGOING = 2001
        const val ACTION_STOP = "com.megaschedule.app.portal.action.STOP"
    }
}
