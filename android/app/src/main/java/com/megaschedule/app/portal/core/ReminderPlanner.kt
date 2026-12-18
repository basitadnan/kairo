package com.megaschedule.app.portal.core

/** One unfinished assignment/quiz that may need a deadline nudge. */
data class ReminderItem(
    val key: String,
    val courseName: String,
    val title: String,
    val kind: String,
    val done: Boolean,
    val dueMs: Long,
)

data class Reminder(
    val key: String,
    val courseName: String,
    val title: String,
    val kind: String,
    val stageHours: Int,
    val dueMs: Long,
)

data class ReminderPlan(
    /** Stages already fired for still-open items; completed/past items are dropped. */
    val fired: Map<String, List<Int>>,
    val reminders: List<Reminder>,
)

/**
 * Pure deadline-reminder logic: nudge once per stage while an assignment is
 * unsubmitted or a quiz is unattempted. Stages are hours before the deadline.
 * If an item is first seen already inside a window, only its most specific
 * crossed stage fires (older stages are marked done so there is no burst).
 */
object ReminderPlanner {
    val STAGES_HOURS: List<Int> = listOf(48, 24, 12, 2)
    private const val HOUR_MS = 3_600_000L

    fun plan(
        now: Long,
        items: List<ReminderItem>,
        fired: Map<String, List<Int>>,
        stages: List<Int> = STAGES_HOURS,
    ): ReminderPlan {
        val outFired = LinkedHashMap<String, List<Int>>()
        val reminders = ArrayList<Reminder>()
        for (item in items) {
            if (item.done) continue
            val remaining = item.dueMs - now
            if (remaining <= 0L) continue
            val already = fired[item.key].orEmpty()
            val satisfied = stages.filter { remaining <= it * HOUR_MS }
            if (satisfied.isEmpty()) {
                if (already.isNotEmpty()) outFired[item.key] = already
                continue
            }
            val fresh = satisfied.filter { it !in already }
            outFired[item.key] = (already + satisfied).distinct().sortedDescending()
            if (fresh.isEmpty()) continue
            reminders += Reminder(
                key = item.key,
                courseName = item.courseName,
                title = item.title,
                kind = item.kind,
                stageHours = fresh.minOrNull()!!,
                dueMs = item.dueMs,
            )
        }
        return ReminderPlan(outFired, reminders)
    }
}
