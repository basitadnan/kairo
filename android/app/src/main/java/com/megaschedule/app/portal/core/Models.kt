package com.megaschedule.app.portal.core

/** The per-course pages the monitor is allowed to read. */
enum class Page(val apiPath: String, val label: String) {
    ATTENDANCE("/Attendance/Index", "Attendance"),
    MARKS("/MarksSummary/Index", "Marks"),
    ASSIGNMENTS("/Assignments/Index", "Assignments"),
    QUIZZES("/Quizzes/Index", "Quizzes");

    companion object {
        val ORDERED: List<Page> = listOf(ATTENDANCE, MARKS, ASSIGNMENTS, QUIZZES)
    }
}

data class CourseRef(val id: String, val name: String)

/** Normalized, hash-free record used for diffing and for showing in the UI. */
data class PortalRecord(
    val key: String,
    val kind: String,
    val fields: Map<String, String>,
)

const val KIND_ATTENDANCE = "attendance"
const val KIND_ATTENDANCE_SUMMARY = "attendance_summary"
const val KIND_MARK = "mark"
const val KIND_ASSIGNMENT = "assignment"
const val KIND_QUIZ = "quiz"

enum class BrokenReason {
    LOGIN_REDIRECT,
    CLOUDFLARE,
    SERVER_ERROR,
    HTTP_ERROR,
    NO_COURSE_SELECTED,
    MISSING_CONTAINER,
    UNKNOWN_SHAPE,
}

sealed class ParseResult<out T> {
    data class Data<T>(val value: T) : ParseResult<T>()
    object Empty : ParseResult<Nothing>()
    data class Broken(val reason: BrokenReason, val detail: String = "") : ParseResult<Nothing>()
}

/** Result of classifying one (course, page) response. Never diff a [Broken] result. */
sealed class PageState {
    data class HasData(val records: List<PortalRecord>) : PageState()
    object Empty : PageState()
    data class Broken(val reason: BrokenReason, val detail: String = "") : PageState()
}

data class AttendanceRow(
    val section: String,
    val topic: String,
    val status: String,
    val statusKind: String,
    val start: String,
    val end: String,
)

data class AttendanceSummary(
    val section: String,
    val recorded: String,
    val percentage: String,
    val present: String,
    val absent: String,
)

data class AttendanceData(val rows: List<AttendanceRow>, val summaries: List<AttendanceSummary>)

data class MarkRow(
    val section: String,
    val title: String,
    val obtained: String,
    val total: String,
    val date: String,
)

data class MarksData(val rows: List<MarkRow>)

data class AssignmentRow(val title: String, val dueDate: String, val dueAt: String = "", val status: String = "pending")

data class AssignmentsData(val rows: List<AssignmentRow>)

/** status: "available" (Start shown) or "attempted" (Details shown). */
data class QuizRow(val title: String, val dueDate: String, val dueAt: String = "", val status: String = "available")

data class QuizzesData(val rows: List<QuizRow>)

/** Turns parsed page data into normalized diffable records. */
object RecordMapper {

    fun attendance(data: AttendanceData): List<PortalRecord> {
        val out = ArrayList<PortalRecord>()
        for (s in data.summaries) {
            if (s.recorded.isEmpty() && s.percentage.isEmpty() && s.present.isEmpty() && s.absent.isEmpty()) continue
            out += PortalRecord(
                key = "attendance_summary:${s.section}",
                kind = KIND_ATTENDANCE_SUMMARY,
                fields = linkedMapOf(
                    "section" to s.section,
                    "recorded" to s.recorded,
                    "percentage" to s.percentage,
                    "present" to s.present,
                    "absent" to s.absent,
                ),
            )
        }
        for (r in data.rows) {
            out += PortalRecord(
                key = "attendance:${r.section}|${r.topic}|${r.start}|${r.end}",
                kind = KIND_ATTENDANCE,
                fields = linkedMapOf(
                    "section" to r.section,
                    "topic" to r.topic,
                    "status" to r.status,
                    "statusKind" to r.statusKind,
                    "start" to r.start,
                    "end" to r.end,
                ),
            )
        }
        return out
    }

    fun marks(data: MarksData): List<PortalRecord> = data.rows.map { r ->
        PortalRecord(
            key = "mark:${r.section}|${r.title}",
            kind = KIND_MARK,
            fields = linkedMapOf(
                "section" to r.section,
                "title" to r.title,
                "obtained" to r.obtained,
                "total" to r.total,
                "date" to r.date,
            ),
        )
    }

    fun assignments(data: AssignmentsData): List<PortalRecord> = data.rows.map { r ->
        PortalRecord(
            key = "assignment:${r.title}|${r.dueDate}",
            kind = KIND_ASSIGNMENT,
            fields = linkedMapOf(
                "title" to r.title,
                "due" to r.dueDate,
                "dueAt" to r.dueAt,
                "status" to r.status,
            ),
        )
    }

    fun quizzes(data: QuizzesData): List<PortalRecord> = data.rows.map { r ->
        PortalRecord(
            key = "quiz:${r.title}",
            kind = KIND_QUIZ,
            fields = linkedMapOf(
                "title" to r.title,
                "due" to r.dueDate,
                "dueAt" to r.dueAt,
                "status" to r.status,
            ),
        )
    }
}
