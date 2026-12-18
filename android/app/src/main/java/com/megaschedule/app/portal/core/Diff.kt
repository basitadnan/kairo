package com.megaschedule.app.portal.core

enum class ChangeKind {
    NEW_ABSENCE,
    ATTENDANCE_CHANGE,
    NEW_ASSIGNMENT,
    NEW_QUIZ,
    NEW_MARK,
    MARK_CHANGED,
    REMOVAL,
}

data class Change(
    val kind: ChangeKind,
    val page: Page,
    val courseId: String,
    val courseName: String,
    val message: String,
    /** Set for NEW_ASSIGNMENT so the UI can copy it into Kairo's Tasks. */
    val assignment: AssignmentRow? = null,
)

data class DiffResult(
    val baseline: Boolean,
    val changes: List<Change>,
    /** Records absent in this sweep for the first time; they notify only if still absent next sweep. */
    val pendingRemovals: Map<String, PortalRecord>,
)

object DiffEngine {
    fun diff(
        page: Page,
        course: CourseRef,
        previous: List<PortalRecord>?,
        current: List<PortalRecord>,
        pending: Map<String, PortalRecord>,
    ): DiffResult {
        if (previous == null) {
            return DiffResult(baseline = true, changes = emptyList(), pendingRemovals = emptyMap())
        }
        val prevByKey = previous.associateBy { it.key }
        val curByKey = current.associateBy { it.key }
        val changes = ArrayList<Change>()
        fun emit(kind: ChangeKind, message: String, assignment: AssignmentRow? = null) {
            changes += Change(kind, page, course.id, course.name, message, assignment)
        }

        // 1. Additions and changes.
        for (rec in current) {
            val old = prevByKey[rec.key]
            if (old == null) {
                // Back after a single missing sweep: still known, so no notification.
                if (pending.containsKey(rec.key)) continue
                when (rec.kind) {
                    KIND_ATTENDANCE_SUMMARY -> emit(ChangeKind.ATTENDANCE_CHANGE, summaryText(rec.fields))
                    KIND_ATTENDANCE -> if (rec.fields["statusKind"] == "absent") {
                        emit(ChangeKind.NEW_ABSENCE, absenceText(rec.fields))
                    } else {
                        emit(ChangeKind.ATTENDANCE_CHANGE, attendanceAddedText(rec.fields))
                    }
                    KIND_MARK -> emit(ChangeKind.NEW_MARK, newMarkText(rec.fields))
                    KIND_ASSIGNMENT -> {
                        val title = rec.fields["title"].orEmpty()
                        val due = rec.fields["due"].orEmpty()
                        val msg = if (due.isEmpty()) "New assignment: $title" else "New assignment: $title (due $due)"
                        emit(ChangeKind.NEW_ASSIGNMENT, msg, AssignmentRow(title, due))
                    }
                    KIND_QUIZ -> {
                        val title = rec.fields["title"].orEmpty()
                        val due = rec.fields["due"].orEmpty()
                        val msg = if (due.isEmpty()) "New quiz: $title" else "New quiz: $title (due $due)"
                        emit(ChangeKind.NEW_QUIZ, msg)
                    }
                }
            } else if (old.fields != rec.fields) {
                when (rec.kind) {
                    KIND_ATTENDANCE -> {
                        val wasAbsent = old.fields["statusKind"] == "absent"
                        val isAbsent = rec.fields["statusKind"] == "absent"
                        if (isAbsent && !wasAbsent) {
                            emit(ChangeKind.NEW_ABSENCE, absenceText(rec.fields))
                        } else {
                            val topic = cleanTopic(rec.fields["topic"].orEmpty())
                            emit(
                                ChangeKind.ATTENDANCE_CHANGE,
                                "Attendance updated: $topic ${old.fields["status"]} → ${rec.fields["status"]}".trim(),
                            )
                        }
                    }
                    KIND_ATTENDANCE_SUMMARY -> emit(
                        ChangeKind.ATTENDANCE_CHANGE,
                        summaryChangeText(old.fields, rec.fields),
                    )
                    KIND_MARK -> {
                        val oldScore = scoreText(old.fields)
                        val newScore = scoreText(rec.fields)
                        if (oldScore != newScore) {
                            emit(ChangeKind.MARK_CHANGED, "${rec.fields["title"].orEmpty()}: $oldScore → $newScore")
                        }
                    }
                    KIND_ASSIGNMENT, KIND_QUIZ -> Unit
                }
            }
        }

        // 2. Records that were missing on the previous sweep: notify only if still missing now.
        // Assignments and quizzes are exempt: the portal drops them once their deadline passes.
        val pendingOut = LinkedHashMap<String, PortalRecord>()
        for ((key, old) in pending) {
            if (curByKey.containsKey(key)) continue
            if (isDeadlineDropped(old.kind)) continue
            emit(ChangeKind.REMOVAL, removalText(old))
        }

        // 3. Newly missing records: remember them, do not notify yet.
        for (old in previous) {
            if (curByKey.containsKey(old.key)) continue
            if (pending.containsKey(old.key)) continue
            if (isDeadlineDropped(old.kind)) continue
            pendingOut[old.key] = old
        }

        return DiffResult(baseline = false, changes = changes, pendingRemovals = pendingOut)
    }

    private fun isDeadlineDropped(kind: String): Boolean = kind == KIND_ASSIGNMENT || kind == KIND_QUIZ

    private fun scoreText(f: Map<String, String>): String {
        val obtained = f["obtained"].orEmpty()
        val total = f["total"].orEmpty()
        return if (total.isEmpty()) obtained else "$obtained/$total"
    }

    private fun countText(f: Map<String, String>): String =
        "${f["present"].orEmpty()}/${f["recorded"].orEmpty()}"

    private fun summaryText(f: Map<String, String>): String {
        val section = f["section"].orEmpty()
        val pct = f["percentage"].orEmpty()
        val counts = countText(f)
        return "Attendance $section: $pct${if (counts == "/") "" else " ($counts)"}".replace("  ", " ").trim()
    }

    private fun summaryChangeText(old: Map<String, String>, new: Map<String, String>): String {
        val section = new["section"].orEmpty()
        val oldPct = old["percentage"].orEmpty()
        val newPct = new["percentage"].orEmpty()
        val oldCounts = countText(old)
        val newCounts = countText(new)
        return when {
            oldPct != newPct && oldCounts != newCounts ->
                "Attendance $section: $oldPct → $newPct ($oldCounts → $newCounts)"
            oldPct != newPct -> "Attendance $section: $oldPct → $newPct"
            else -> "Attendance $section count: $oldCounts → $newCounts"
        }.trim()
    }

    /** Portal rows without a topic render as "—" / "-" / "."; treat those as empty. */
    private fun cleanTopic(raw: String): String {
        val t = raw.trim()
        return if (t.isEmpty() || t.all { it == '—' || it == '–' || it == '-' || it == '.' }) "" else t
    }

    private fun absenceText(f: Map<String, String>): String {
        val topic = cleanTopic(f["topic"].orEmpty())
        val section = f["section"].orEmpty()
        val start = f["start"].orEmpty()
        val where = listOf(section, start).filter { it.isNotEmpty() }.joinToString(" ")
        val head = if (topic.isEmpty()) "New absence" else "New absence: $topic"
        return if (where.isEmpty()) head else "$head ($where)"
    }

    private fun attendanceAddedText(f: Map<String, String>): String {
        val status = f["status"].orEmpty()
        val topic = cleanTopic(f["topic"].orEmpty())
        val section = f["section"].orEmpty()
        return "Attendance: $status${if (topic.isEmpty()) "" else " — $topic"}${if (section.isEmpty()) "" else " ($section)"}"
    }

    private fun newMarkText(f: Map<String, String>): String {
        val section = f["section"].orEmpty()
        val title = f["title"].orEmpty()
        val score = scoreText(f)
        return "New $section mark: $title $score".replace("  ", " ").trim()
    }

    private fun removalText(old: PortalRecord): String = when (old.kind) {
        KIND_ATTENDANCE_SUMMARY -> "Attendance summary missing: ${old.fields["section"].orEmpty()}"
        KIND_ATTENDANCE -> {
            val topic = cleanTopic(old.fields["topic"].orEmpty())
            val section = old.fields["section"].orEmpty()
            val start = old.fields["start"].orEmpty()
            val where = listOf(section, start).filter { it.isNotEmpty() }.joinToString(" ")
            "Attendance record missing: ${topic.ifEmpty { "class" }}${if (where.isEmpty()) "" else " ($where)"}"
        }
        KIND_MARK -> "Mark missing: ${old.fields["section"].orEmpty()} ${old.fields["title"].orEmpty()}".trim()
        KIND_ASSIGNMENT -> "Assignment missing: ${old.fields["title"].orEmpty()}"
        else -> "Record missing: ${old.fields["title"].orEmpty()}"
    }
}
