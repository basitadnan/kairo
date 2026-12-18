package com.megaschedule.app.portal

import android.content.Context
import com.megaschedule.app.portal.core.KIND_ASSIGNMENT
import com.megaschedule.app.portal.core.KIND_QUIZ
import com.megaschedule.app.portal.core.Page
import com.megaschedule.app.portal.core.Reminder
import com.megaschedule.app.portal.core.ReminderItem
import com.megaschedule.app.portal.core.ReminderPlanner
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Deadline nudges for unfinished assignments and unattempted quizzes. Runs on
 * the service worker thread after every sweep and on each tick; reads only the
 * stored snapshots, so it needs no network. Stage bookkeeping lives in
 * portal_state.json ("reminders").
 */
object PortalReminders {
    fun check(context: Context, now: Long = System.currentTimeMillis()) {
        try {
            PortalStore.init(context)
            val cfg = PortalSettings.load(context)
            if (!cfg.enabled) return
            val snaps = PortalStore.snapshotAll()
            val items = ArrayList<ReminderItem>()
            for (course in PortalStore.courses()) {
                for (page in listOf(Page.ASSIGNMENTS, Page.QUIZZES)) {
                    val snap = snaps[PortalStore.key(course.id, page)] ?: continue
                    for (rec in snap.records) {
                        if (rec.kind != KIND_ASSIGNMENT && rec.kind != KIND_QUIZ) continue
                        val dueMs = parseIsoLocal(rec.fields["dueAt"].orEmpty()) ?: continue
                        val status = rec.fields["status"].orEmpty()
                        val done = if (rec.kind == KIND_QUIZ) status == "attempted" else status == "submitted"
                        items += ReminderItem(
                            key = "${course.id}|${rec.key}",
                            courseName = course.name,
                            title = rec.fields["title"].orEmpty().ifEmpty { if (rec.kind == KIND_QUIZ) "Quiz" else "Assignment" },
                            kind = rec.kind,
                            done = done,
                            dueMs = dueMs,
                        )
                    }
                }
            }
            val plan = ReminderPlanner.plan(now, items, PortalStore.reminders())
            if (plan.fired != PortalStore.reminders()) PortalStore.setReminders(plan.fired)
            for (r in plan.reminders) PortalNotifier.notifyDeadline(context, r, message(r))
        } catch (e: Exception) {
            // Reminders must never take the service down.
        }
    }

    fun message(r: Reminder): String {
        val due = dueLabel(r.dueMs)
        val left = stageLabel(r.stageHours)
        return if (r.kind == KIND_QUIZ) {
            "Not attempted yet: ${r.title} — due $due ($left)"
        } else {
            "Not submitted yet: ${r.title} — due $due ($left)"
        }
    }

    /** Wording stays true no matter when the stage is first evaluated. */
    fun stageLabel(hours: Int): String = when {
        hours >= 48 && hours % 24 == 0 -> "less than ${hours / 24} days left"
        hours >= 24 -> "less than $hours hours left"
        hours == 1 -> "less than 1 hour left"
        else -> "less than $hours hours left"
    }

    fun dueLabel(dueMs: Long): String =
        SimpleDateFormat("EEE d MMM, h:mm a", Locale.US).format(Date(dueMs))

    private fun parseIsoLocal(text: String): Long? {
        if (text.isEmpty()) return null
        return try {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).parse(text)?.time
        } catch (e: Exception) {
            null
        }
    }
}
