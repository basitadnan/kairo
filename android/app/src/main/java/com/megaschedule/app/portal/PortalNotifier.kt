package com.megaschedule.app.portal

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.megaschedule.app.MainActivity
import com.megaschedule.app.R
import com.megaschedule.app.portal.core.AlertKind
import com.megaschedule.app.portal.core.Change
import com.megaschedule.app.portal.core.MachineEffect
import com.megaschedule.app.portal.core.Reminder
import java.util.concurrent.atomic.AtomicInteger

/**
 * Local notifications only. Text is short: course name + what changed.
 * Never includes marks breakdown, attendance details or anything from cookies.
 */
object PortalNotifier {
    const val EXTRA_OPEN_LOGIN = "portal_open_login"
    private const val CHANNEL_ALERTS = "portal_alerts"
    private const val CHANNEL_SERVICE = "portal_service"
    private const val ID_ONGOING = 2001
    private const val ID_ALERT = 2002
    private val nextChangeId = AtomicInteger(3100)

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val alerts = NotificationChannel(
            CHANNEL_ALERTS,
            "Portal alerts",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply { description = "New assignments, absences, marks and session alerts" }
        val service = NotificationChannel(
            CHANNEL_SERVICE,
            "Portal monitoring",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Ongoing notification while portal monitoring is on"
            setShowBadge(false)
        }
        nm.createNotificationChannel(alerts)
        nm.createNotificationChannel(service)
    }

    private fun smallIcon(): Int = R.drawable.ic_portal

    fun ongoingNotification(context: Context, text: String): Notification {
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(smallIcon())
            .setContentTitle("Kairo Portal")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .build()
    }

    fun updateOngoing(context: Context, text: String) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            ensureChannels(context)
            nm.notify(ID_ONGOING, ongoingNotification(context, text))
        } catch (e: Exception) {
            // Notification permission denied: monitoring continues without it.
        }
    }

    fun cancelOngoing(context: Context) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.cancel(ID_ONGOING)
        } catch (e: Exception) {
            // ignore
        }
    }

    fun showAlert(context: Context, effect: MachineEffect.Notify) {
        val openLogin = effect.kind == AlertKind.SESSION_EXPIRED
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_OPEN_LOGIN, openLogin)
        val pending = PendingIntent.getActivity(
            context,
            if (openLogin) 1 else 2,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = when (effect.kind) {
            AlertKind.SESSION_EXPIRED -> "CUOnline session expired"
            AlertKind.CLOUDFLARE -> "CUOnline challenge"
            AlertKind.PAUSED -> "Portal monitor paused"
        }
        post(context, ID_ALERT, title, effect.message, pending)
    }

    /** One deadline nudge per record; later stages replace the same notification. */
    fun notifyDeadline(context: Context, reminder: Reminder, text: String) {
        val id = 7000 + (reminder.key.hashCode() and 0x3FF)
        val open = PendingIntent.getActivity(
            context,
            id,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        post(context, id, reminder.courseName, text, open)
    }

    fun notifyChanges(context: Context, changes: List<Change>) {
        for (c in changes) {
            val open = PendingIntent.getActivity(
                context,
                nextChangeId.get(),
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            post(context, nextChangeId.incrementAndGet(), c.courseName, c.message, open)
        }
    }

    private fun post(context: Context, id: Int, title: String, text: String, pending: PendingIntent) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            ensureChannels(context)
            val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
                .setSmallIcon(smallIcon())
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pending)
                .build()
            nm.notify(id, notification)
        } catch (e: Exception) {
            // Permission denied or notifications disabled: fail silent.
        }
    }

    fun notificationsEnabled(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return nm.areNotificationsEnabled()
    }
}
