package com.megaschedule.app.portal.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiffTest {
    private val course = CourseRef("201", "CS101 Web Systems")

    private fun rec(key: String, kind: String, vararg fields: Pair<String, String>) =
        PortalRecord(key, kind, linkedMapOf(*fields))

    private fun summary(pct: String, present: String, recorded: String, section: String = "Class") = rec(
        "attendance_summary:$section", KIND_ATTENDANCE_SUMMARY,
        "section" to section, "recorded" to recorded, "percentage" to pct, "present" to present, "absent" to "0",
    )

    private fun attRow(topic: String, statusKind: String, start: String = "Mon 01, 2026 09:00 AM") = rec(
        "attendance:Class|$topic|$start|", KIND_ATTENDANCE,
        "section" to "Class", "topic" to topic, "status" to statusKind.replaceFirstChar { it.uppercase() },
        "statusKind" to statusKind, "start" to start, "end" to "",
    )

    private fun mark(title: String, obtained: String, total: String = "10.0", section: String = "Quizzes") = rec(
        "mark:$section|$title", KIND_MARK,
        "section" to section, "title" to title, "obtained" to obtained, "total" to total, "date" to "Mon, 01 January 2026",
    )

    private fun assignment(title: String, due: String, status: String = "pending") = rec(
        "assignment:$title|$due", KIND_ASSIGNMENT, "title" to title, "due" to due, "status" to status,
    )

    private fun quiz(title: String, due: String, status: String = "available") = rec(
        "quiz:$title", KIND_QUIZ, "title" to title, "due" to due, "status" to status,
    )

    @Test
    fun firstRunStoresBaselineSilently() {
        val result = DiffEngine.diff(
            Page.ASSIGNMENTS, course, null,
            listOf(assignment("Lab 3", "20 Dec 2026")), emptyMap(),
        )
        assertTrue(result.baseline)
        assertTrue(result.changes.isEmpty())
        assertTrue(result.pendingRemovals.isEmpty())
    }

    @Test
    fun newAssignmentEmitsChangeWithStructuredItem() {
        val prev = emptyList<PortalRecord>()
        val next = listOf(assignment("Lab 3", "20 Dec 2026"))
        val result = DiffEngine.diff(Page.ASSIGNMENTS, course, prev, next, emptyMap())
        assertFalse(result.baseline)
        assertEquals(1, result.changes.size)
        val c = result.changes[0]
        assertEquals(ChangeKind.NEW_ASSIGNMENT, c.kind)
        assertEquals(Page.ASSIGNMENTS, c.page)
        assertEquals("201", c.courseId)
        assertEquals("CS101 Web Systems", c.courseName)
        assertTrue(c.message.contains("Lab 3"))
        assertTrue(c.message.contains("20 Dec 2026"))
        assertEquals(AssignmentRow("Lab 3", "20 Dec 2026"), c.assignment)
    }

    @Test
    fun newMarkAndChangedMark() {
        val prev = listOf(mark("Quiz 1", "8.0"))
        val added = listOf(mark("Quiz 1", "8.0"), mark("Quiz 2", "9.5"))
        val r1 = DiffEngine.diff(Page.MARKS, course, prev, added, emptyMap())
        assertEquals(1, r1.changes.size)
        assertEquals(ChangeKind.NEW_MARK, r1.changes[0].kind)
        assertTrue(r1.changes[0].message.contains("Quiz 2"))
        assertTrue(r1.changes[0].message.contains("9.5"))

        val changed = listOf(mark("Quiz 1", "9.0"), mark("Quiz 2", "9.5"))
        val r2 = DiffEngine.diff(Page.MARKS, course, added, changed, emptyMap())
        assertEquals(1, r2.changes.size)
        assertEquals(ChangeKind.MARK_CHANGED, r2.changes[0].kind)
        assertTrue(r2.changes[0].message.contains("8.0/10.0"))
        assertTrue(r2.changes[0].message.contains("9.0/10.0"))

        val unchanged = DiffEngine.diff(Page.MARKS, course, changed, listOf(mark("Quiz 1", "9.0"), mark("Quiz 2", "9.5")), emptyMap())
        assertTrue(unchanged.changes.isEmpty())
    }

    @Test
    fun newAbsenceAndAttendanceSummaryChange() {
        val prev = listOf(
            summary("100%", "1", "1"),
            attRow("Intro", "present"),
        )
        val next = listOf(
            summary("50%", "1", "2"),
            attRow("Intro", "present"),
            attRow("CSS Layout", "absent", "Wed 03, 2026 09:00 AM"),
        )
        val result = DiffEngine.diff(Page.ATTENDANCE, course, prev, next, emptyMap())
        assertTrue(result.changes.any { it.kind == ChangeKind.NEW_ABSENCE && it.message.contains("CSS Layout") })
        val attChange = result.changes.first { it.kind == ChangeKind.ATTENDANCE_CHANGE }
        assertTrue(attChange.message.contains("100%"))
        assertTrue(attChange.message.contains("50%"))
        assertTrue(attChange.message.contains("1/1"))
        assertTrue(attChange.message.contains("1/2"))
    }

    @Test
    fun presentTurningAbsentIsNewAbsence() {
        val prev = listOf(attRow("Intro", "present"))
        val next = listOf(attRow("Intro", "absent"))
        val result = DiffEngine.diff(Page.ATTENDANCE, course, prev, next, emptyMap())
        assertEquals(1, result.changes.size)
        assertEquals(ChangeKind.NEW_ABSENCE, result.changes[0].kind)
    }

    @Test
    fun removalNeedsTwoConsecutiveSweeps() {
        val keep = mark("Quiz 2", "9.5")
        val gone = mark("Quiz 1", "8.0")
        val sweep0 = listOf(gone, keep)
        val sweep1 = listOf(keep)

        // First missing sweep: recorded as pending, no notification.
        val first = DiffEngine.diff(Page.MARKS, course, sweep0, sweep1, emptyMap())
        assertTrue(first.changes.isEmpty())
        assertTrue(first.pendingRemovals.containsKey(gone.key))

        // Second consecutive missing sweep: notify once.
        val second = DiffEngine.diff(Page.MARKS, course, sweep1, sweep1, first.pendingRemovals)
        assertEquals(1, second.changes.size)
        assertEquals(ChangeKind.REMOVAL, second.changes[0].kind)
        assertTrue(second.changes[0].message.contains("Quiz 1"))
        assertTrue(second.pendingRemovals.isEmpty())

        // Third sweep: does not repeat the notification.
        val third = DiffEngine.diff(Page.MARKS, course, sweep1, sweep1, second.pendingRemovals)
        assertTrue(third.changes.isEmpty())
    }

    @Test
    fun recordReappearingClearsPendingRemoval() {
        val gone = mark("Quiz 1", "8.0")
        val keep = mark("Quiz 2", "9.5")
        val sweep0 = listOf(gone, keep)
        val sweep1 = listOf(keep)
        val first = DiffEngine.diff(Page.MARKS, course, sweep0, sweep1, emptyMap())
        val back = DiffEngine.diff(Page.MARKS, course, sweep1, sweep0, first.pendingRemovals)
        assertTrue(back.changes.isEmpty())
        assertTrue(back.pendingRemovals.isEmpty())
    }

    @Test
    fun assignmentDisappearingAfterDeadlineIsSilent() {
        val a = assignment("Lab 3", "20 Dec 2026")
        val first = DiffEngine.diff(Page.ASSIGNMENTS, course, listOf(a), emptyList(), emptyMap())
        assertTrue(first.changes.isEmpty())
        assertTrue(first.pendingRemovals.isEmpty())
        val second = DiffEngine.diff(Page.ASSIGNMENTS, course, emptyList(), emptyList(), first.pendingRemovals)
        assertTrue(second.changes.isEmpty())
    }

    @Test
    fun newQuizEmitsChangeAndAttemptIsSilent() {
        val q = quiz("Quiz 2", "24/12/2026 11:59:00 PM")
        val added = DiffEngine.diff(Page.QUIZZES, course, emptyList(), listOf(q), emptyMap())
        assertEquals(1, added.changes.size)
        assertEquals(ChangeKind.NEW_QUIZ, added.changes[0].kind)
        assertEquals("New quiz: Quiz 2 (due 24/12/2026 11:59:00 PM)", added.changes[0].message)

        val attempted = quiz("Quiz 2", "24/12/2026 11:59:00 PM", status = "attempted")
        val flipped = DiffEngine.diff(Page.QUIZZES, course, listOf(q), listOf(attempted), emptyMap())
        assertTrue(flipped.changes.isEmpty())
    }

    @Test
    fun attendanceMessageIgnoresPlaceholderTopics() {
        val row = attRow("—", "present")
        val result = DiffEngine.diff(Page.ATTENDANCE, course, emptyList(), listOf(row), emptyMap())
        assertEquals(1, result.changes.size)
        assertEquals("Attendance: Present (Class)", result.changes[0].message)
    }
}
