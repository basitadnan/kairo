package com.megaschedule.app.portal.core

import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * Portal page parsers. They read table cells / known containers only and never
 * read anchors, except course IDs on the courses page (explicitly allowed).
 * Any class or shape they do not recognise returns Broken instead of guessing.
 */
internal fun norm(text: String?): String =
    (text ?: "").replace('\u00A0', ' ').replace(Regex("\\s+"), " ").trim()

object CoursesParser {
    private val SET_COURSE = Regex("/Courses/SetCourse/(\\d+)")
    private val BAR_ID = Regex("^bar_(\\d+)")

    fun parse(html: String): ParseResult<List<CourseRef>> {
        val doc = Jsoup.parse(html)

        // Primary: /Courses/SetCourse/{id} links (only place anchors are read).
        val fromLinks = doc.select("a[href]").mapNotNull { a ->
            val m = SET_COURSE.find(a.attr("href")) ?: return@mapNotNull null
            val name = norm(a.text()).ifEmpty { norm(a.attr("title")) }
            if (name.isEmpty()) null else CourseRef(m.groupValues[1], name)
        }.distinctBy { it.id }
        if (fromLinks.isNotEmpty()) return ParseResult.Data(fromLinks)

        // Fallback: dashboard table section#RegisteredCourses (course id lives in div#bar_<id>-Class).
        val rows = doc.select("section#RegisteredCourses table tbody tr")
        if (rows.isEmpty()) {
            return if (doc.selectFirst("section#RegisteredCourses") != null) {
                ParseResult.Empty
            } else {
                ParseResult.Broken(BrokenReason.MISSING_CONTAINER, "no SetCourse links or RegisteredCourses table")
            }
        }
        val courses = ArrayList<CourseRef>()
        for (tr in rows) {
            val name = norm(tr.selectFirst("td.sis-dash-course-name")?.text())
            val idEl = tr.selectFirst("div[id^=bar_], [id^=bar_]")
            // Zero-attendance rows have no bar_ element; their course id is still in the row's onclick route.
            val idMatch = idEl?.let { BAR_ID.find(it.id()) }
                ?: SET_COURSE.find(tr.attr("onclick"))
            if (name.isEmpty() || idMatch == null) {
                return ParseResult.Broken(BrokenReason.UNKNOWN_SHAPE, "registered course row missing name or id")
            }
            courses += CourseRef(idMatch.groupValues[1], name)
        }
        return ParseResult.Data(courses.distinctBy { it.id })
    }
}

object AttendanceParser {
    private val KNOWN_STATUS = setOf("present", "absent", "late")

    fun parse(html: String): ParseResult<AttendanceData> {
        val doc = Jsoup.parse(html)
        val tables = doc.select("table.sis-att-table")
        if (tables.isEmpty()) {
            // Courses without any scheduled classes render the portal's inline empty state, not a table.
            if (doc.selectFirst("p.sis-empty-inline") != null) return ParseResult.Empty
            return ParseResult.Broken(BrokenReason.MISSING_CONTAINER, "no table.sis-att-table")
        }
        val rows = ArrayList<AttendanceRow>()
        val summaries = ArrayList<AttendanceSummary>()
        val sections = doc.select("section.sis-att-card")

        if (sections.isNotEmpty()) {
            for (section in sections) {
                val table = section.selectFirst("table.sis-att-table") ?: continue
                val name = section.id().ifBlank { "Attendance" }
                section.selectFirst("div.sis-att-summary")?.let { summary ->
                    parseSummary(name, summary)?.let { summaries += it }
                }
                val broken = parseTable(name, table, rows)
                if (broken != null) return broken
            }
        } else {
            for (table in tables) {
                val broken = parseTable("Attendance", table, rows)
                if (broken != null) return broken
            }
        }
        if (rows.isEmpty()) return ParseResult.Empty
        return ParseResult.Data(AttendanceData(rows, summaries))
    }

    private fun parseSummary(section: String, summary: Element): AttendanceSummary? {
        val strongs = summary.select("p.sis-att-chart-summary strong")
        var recorded = norm(strongs.getOrNull(0)?.text())
        var percentage = norm(strongs.getOrNull(1)?.text())
        if (percentage.isEmpty()) {
            percentage = Regex("(\\d+(?:\\.\\d+)?\\s*%)").find(summary.text())
                ?.groupValues?.get(1)?.replace(" ", "") ?: ""
        }
        var present = ""
        var absent = ""
        for (li in summary.select("li")) {
            val label = norm(li.selectFirst("em")?.text()).lowercase()
            val value = norm(li.selectFirst("span")?.text())
            if (label.startsWith("present")) present = value
            if (label.startsWith("absent")) absent = value
        }
        if (recorded.isEmpty() && percentage.isEmpty() && present.isEmpty() && absent.isEmpty()) return null
        if (recorded.isEmpty()) recorded = ""
        return AttendanceSummary(section, recorded, percentage, present, absent)
    }

    private fun parseTable(section: String, table: Element, out: MutableList<AttendanceRow>): ParseResult.Broken? {
        val body = table.selectFirst("tbody")
        val trs = body?.children()?.toList()?.filter { it.tagName() == "tr" } ?: emptyList()
        for (tr in trs) {
            val tds = tr.children().toList().filter { it.tagName() == "td" }
            if (tds.size < 3) {
                return ParseResult.Broken(BrokenReason.UNKNOWN_SHAPE, "attendance row has ${tds.size} cells")
            }
            val span = tds[1].selectFirst("span.sis-att-status")
                ?: return ParseResult.Broken(BrokenReason.UNKNOWN_SHAPE, "attendance status span missing")
            val kind = span.classNames().firstOrNull { it.startsWith("is-") }?.removePrefix("is-")
            if (kind == null || kind !in KNOWN_STATUS) {
                return ParseResult.Broken(BrokenReason.UNKNOWN_SHAPE, "unknown attendance status class '${kind ?: ""}'")
            }
            out += AttendanceRow(
                section = section,
                topic = norm(tds[0].text()),
                status = norm(span.text()).ifEmpty { kind },
                statusKind = kind,
                start = norm(tds[2].text()),
                end = if (tds.size >= 4) norm(tds[3].text()) else "",
            )
        }
        return null
    }
}

object MarksParser {
    fun parse(html: String): ParseResult<MarksData> {
        val doc = Jsoup.parse(html)
        val container = doc.selectFirst("div.sis-marks-summary")
            ?: return ParseResult.Broken(BrokenReason.MISSING_CONTAINER, "no div.sis-marks-summary")
        val rows = ArrayList<MarkRow>()
        var section: String? = null
        for (child in container.children()) {
            when {
                child.hasClass("sis-marks-section-head") -> section = norm(child.text())
                child.hasClass("sis-marks-table") -> {
                    val sec = section
                        ?: return ParseResult.Broken(BrokenReason.UNKNOWN_SHAPE, "marks table before section head")
                    val broken = parseTable(sec, child, rows)
                    if (broken != null) return broken
                }
                child.tagName() == "p" && child.hasClass("sis-marks-empty") -> Unit
                else -> return ParseResult.Broken(
                    BrokenReason.UNKNOWN_SHAPE,
                    "unexpected child <${child.tagName()} class=\"${child.className()}\">",
                )
            }
        }
        if (rows.isEmpty()) return ParseResult.Empty
        return ParseResult.Data(MarksData(rows))
    }

    private fun parseTable(section: String, table: Element, out: MutableList<MarkRow>): ParseResult.Broken? {
        val body = table.selectFirst("tbody") ?: return null
        for (tr in body.children().toList().filter { it.tagName() == "tr" }) {
            val tds = tr.children().toList().filter { it.tagName() == "td" }
            if (tds.size < 3) {
                return ParseResult.Broken(BrokenReason.UNKNOWN_SHAPE, "marks row has ${tds.size} cells")
            }
            val score = tds[1].selectFirst("span.sis-marks-score")
                ?: return ParseResult.Broken(BrokenReason.UNKNOWN_SHAPE, "marks score span missing")
            val hasTotal = tds.size >= 4
            out += MarkRow(
                section = section,
                title = norm(tds[0].text()),
                obtained = norm(score.text()),
                total = if (hasTotal) norm(tds[2].text()) else "",
                date = norm(tds[if (hasTotal) 3 else 2].text()),
            )
        }
        return null
    }
}

object AssignmentsParser {
    private val EMPTY_PHRASE = Regex("no assignments", RegexOption.IGNORE_CASE)
    private val DATE_TIME = Regex(
        """^(\d{1,2})/(\d{1,2})/(\d{4})\s+(\d{1,2}):(\d{2})(?::(\d{2}))?\s*([AaPp][Mm])?$""",
    )

    fun parse(html: String): ParseResult<AssignmentsData> {
        val doc = Jsoup.parse(html)
        val wrap = doc.selectFirst("div.asg-wrap")
            ?: return ParseResult.Broken(BrokenReason.MISSING_CONTAINER, "no div.asg-wrap")
        val empty = wrap.selectFirst("p.sis-empty-inline")
        if (empty != null) {
            val text = norm(empty.text())
            if (EMPTY_PHRASE.containsMatchIn(text)) return ParseResult.Empty
            return ParseResult.Broken(BrokenReason.UNKNOWN_SHAPE, "unrecognized empty-state message")
        }
        val table = wrap.selectFirst("table.asg-table")
            ?: return ParseResult.Broken(BrokenReason.UNKNOWN_SHAPE, "no table.asg-table")
        val body = table.selectFirst("tbody") ?: return ParseResult.Empty
        val rows = ArrayList<AssignmentRow>()
        for (tr in body.children().toList().filter { it.tagName() == "tr" }) {
            val titleEl = tr.selectFirst("td.asg-title")
                ?: return ParseResult.Broken(BrokenReason.UNKNOWN_SHAPE, "assignment row missing title cell")
            val title = norm(titleEl.text())
            if (title.isEmpty()) return ParseResult.Broken(BrokenReason.UNKNOWN_SHAPE, "assignment row has empty title")
            // Portal columns: #, title, posted date, due date, weight, type, actions, submitted.
            val due = tr.select("td.asg-muted").getOrNull(1)?.let { norm(it.text()) }.orEmpty()
            // Submitted rows show span.asg-done ("Submitted"); open ones offer an upload action instead.
            val submitted = tr.selectFirst("span.asg-done") != null
            rows += AssignmentRow(title, due, portalDateTimeIso(due).orEmpty(), if (submitted) "submitted" else "pending")
        }
        if (rows.isEmpty()) return ParseResult.Empty
        return ParseResult.Data(AssignmentsData(rows))
    }

    /**
     * Portal timestamps look like "24/12/2026 11:59:00 PM" (day-first, like the
     * portal's other date labels). Returns local ISO "yyyy-MM-ddTHH:mm:ss" so
     * JS Date.parse gets an unambiguous value, or null if unrecognised.
     */
    internal fun portalDateTimeIso(text: String): String? {
        val m = DATE_TIME.matchEntire(text.trim()) ?: return null
        val a = m.groupValues[1].toInt()
        val b = m.groupValues[2].toInt()
        val year = m.groupValues[3].toInt()
        var hour = m.groupValues[4].toInt()
        val minute = m.groupValues[5].toInt()
        val second = m.groupValues[6].ifEmpty { "0" }.toInt()
        val meridiem = m.groupValues[7].uppercase()
        val day: Int
        val month: Int
        when {
            a > 12 && b <= 12 -> { day = a; month = b }
            b > 12 && a <= 12 -> { day = b; month = a }
            else -> { month = a; day = b } // month-first, matching the portal's US-style datetimes
        }
        if (month !in 1..12 || day !in 1..31 || minute !in 0..59 || second !in 0..59) return null
        if (meridiem == "AM" || meridiem == "PM") {
            if (hour !in 1..12) return null
            if (meridiem == "AM" && hour == 12) hour = 0
            if (meridiem == "PM" && hour < 12) hour += 12
        } else if (hour !in 0..23) return null
        return "%04d-%02d-%02dT%02d:%02d:%02d".format(year, month, day, hour, minute, second)
    }
}

/**
 * Quizzes page (/Quizzes/Index): a table inside div.quiz_listing, or a
 * "No quizzes available" inline empty state. Columns: #, Topic, start, end,
 * total marks, duration/attempts, status, action. Attempted quizzes show
 * span.attempted and link to GetAttemptedQuizDetails; unattempted ones show a
 * Start action instead.
 */
object QuizzesParser {
    private val EMPTY_PHRASE = Regex("no quizzes", RegexOption.IGNORE_CASE)

    fun parse(html: String): ParseResult<QuizzesData> {
        val doc = Jsoup.parse(html)
        val wrap = doc.selectFirst("div.quiz_listing")
            ?: return ParseResult.Broken(BrokenReason.MISSING_CONTAINER, "no div.quiz_listing")
        val empty = wrap.selectFirst("p.sis-empty-inline")
        if (empty != null) {
            val text = norm(empty.text())
            if (EMPTY_PHRASE.containsMatchIn(text)) return ParseResult.Empty
            return ParseResult.Broken(BrokenReason.UNKNOWN_SHAPE, "unrecognized empty-state message")
        }
        val table = wrap.selectFirst("table")
            ?: return ParseResult.Broken(BrokenReason.UNKNOWN_SHAPE, "no quiz table")
        val body = table.selectFirst("tbody") ?: return ParseResult.Empty
        val rows = ArrayList<QuizRow>()
        for (tr in body.children().toList().filter { it.tagName() == "tr" }) {
            val tds = tr.children().toList().filter { it.tagName() == "td" }
            if (tds.size < 4) return ParseResult.Broken(BrokenReason.UNKNOWN_SHAPE, "quiz row has ${tds.size} cells")
            val title = norm(tds[1].text())
            if (title.isEmpty()) return ParseResult.Broken(BrokenReason.UNKNOWN_SHAPE, "quiz row has empty topic")
            val end = norm(tds[3].text())
            val attempted = tr.selectFirst("span.attempted") != null ||
                tr.select("a").any { it.attr("href").contains("AttemptedQuiz", ignoreCase = true) }
            rows += QuizRow(
                title = title,
                dueDate = end,
                dueAt = AssignmentsParser.portalDateTimeIso(end).orEmpty(),
                status = if (attempted) "attempted" else "available",
            )
        }
        if (rows.isEmpty()) return ParseResult.Empty
        return ParseResult.Data(QuizzesData(rows))
    }
}
