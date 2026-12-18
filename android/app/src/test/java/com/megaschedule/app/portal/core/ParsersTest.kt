package com.megaschedule.app.portal.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParsersTest {
    private fun fixture(name: String): String {
        val stream = javaClass.classLoader!!.getResourceAsStream("fixtures/$name")
            ?: error("missing fixture $name")
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    @Test
    fun attendanceDataParsesBothSectionsAndStatuses() {
        val result = AttendanceParser.parse(fixture("attendance_data.html"))
        val data = (result as ParseResult.Data).value
        assertEquals(5, data.rows.size)
        assertEquals(listOf("present", "absent", "present", "late", "present"), data.rows.map { it.statusKind })
        assertEquals("Class", data.rows[0].section)
        assertEquals("Intro to HTML", data.rows[0].topic)
        assertEquals("Absent", data.rows[1].status)
        assertEquals("Lab", data.rows[4].section)
        assertEquals("", data.rows[4].topic)
        assertTrue(data.rows[1].start.contains("Wed 03, 2026"))
        assertEquals(2, data.summaries.size)
        assertEquals("Class", data.summaries[0].section)
        assertEquals("4", data.summaries[0].recorded)
        assertEquals("75%", data.summaries[0].percentage)
        assertEquals("3", data.summaries[0].present)
        assertEquals("1", data.summaries[0].absent)
        assertEquals("100%", data.summaries[1].percentage)
    }

    @Test
    fun attendanceEmptyTableIsLegitimateEmpty() {
        assertEquals(ParseResult.Empty, AttendanceParser.parse(fixture("attendance_empty.html")))
    }

    @Test
    fun attendanceInlineEmptyStateIsLegitimateEmpty() {
        assertEquals(ParseResult.Empty, AttendanceParser.parse(fixture("attendance_empty_inline.html")))
    }

    @Test
    fun attendancePageWithoutTableOrEmptyMarkerIsBroken() {
        val r = AttendanceParser.parse("<html><body><div class='content_area'></div></body></html>")
        assertEquals(BrokenReason.MISSING_CONTAINER, (r as ParseResult.Broken).reason)
    }

    @Test
    fun attendanceUnknownStatusClassIsBroken() {
        val r = AttendanceParser.parse(fixture("attendance_unknown_status.html"))
        assertTrue(r is ParseResult.Broken)
        assertEquals(BrokenReason.UNKNOWN_SHAPE, (r as ParseResult.Broken).reason)
    }

    @Test
    fun attendanceMissingTableIsBroken() {
        val r = AttendanceParser.parse(fixture("missing_container.html"))
        assertEquals(BrokenReason.MISSING_CONTAINER, (r as ParseResult.Broken).reason)
    }

    @Test
    fun marksDataParsesSectionsAndScores() {
        val data = (MarksParser.parse(fixture("marks_data.html")) as ParseResult.Data).value
        assertEquals(4, data.rows.size)
        assertEquals(listOf("Quizzes", "Quizzes", "Assignments", "Midterm Marks"), data.rows.map { it.section })
        assertEquals("Quiz 1", data.rows[0].title)
        assertEquals("8.0", data.rows[0].obtained)
        assertEquals("10.0", data.rows[0].total)
        assertEquals("Mon, 01 January 2026", data.rows[0].date)
        assertEquals("28.0", data.rows[3].obtained)
    }

    @Test
    fun marksEmptyAndUnknownShapes() {
        assertEquals(ParseResult.Empty, MarksParser.parse(fixture("marks_empty.html")))
        val unknown = MarksParser.parse(fixture("marks_unknown.html"))
        assertEquals(BrokenReason.UNKNOWN_SHAPE, (unknown as ParseResult.Broken).reason)
        val missing = MarksParser.parse(fixture("missing_container.html"))
        assertEquals(BrokenReason.MISSING_CONTAINER, (missing as ParseResult.Broken).reason)
    }

    @Test
    fun assignmentsEmptyAndUnknownItemMarkup() {
        assertEquals(ParseResult.Empty, AssignmentsParser.parse(fixture("assignments_empty.html")))
        val unknown = AssignmentsParser.parse(fixture("assignments_unknown.html"))
        assertEquals(BrokenReason.UNKNOWN_SHAPE, (unknown as ParseResult.Broken).reason)
        val missing = AssignmentsParser.parse(fixture("missing_container.html"))
        assertEquals(BrokenReason.MISSING_CONTAINER, (missing as ParseResult.Broken).reason)
    }

    @Test
    fun assignmentsTableParsesRowsAndDueDates() {
        val data = (AssignmentsParser.parse(fixture("assignments_with_items.html")) as ParseResult.Data).value
        assertEquals(2, data.rows.size)
        assertEquals("Essay 1", data.rows[0].title)
        assertEquals("24/12/2026 11:59:00 PM", data.rows[0].dueDate)
        assertEquals("2026-12-24T23:59:00", data.rows[0].dueAt)
        assertEquals("pending", data.rows[0].status)
        assertEquals("Presentation", data.rows[1].title)
        assertEquals("2027-01-05T09:00:00", data.rows[1].dueAt)
        assertEquals("submitted", data.rows[1].status)
    }

    @Test
    fun assignmentDueDateParserHandlesBothMeridiemsAndJunk() {
        assertEquals("2026-12-24T00:30:00", AssignmentsParser.portalDateTimeIso("24/12/2026 12:30:00 AM"))
        assertEquals("2026-12-24T12:05:00", AssignmentsParser.portalDateTimeIso("24/12/2026 12:05:00 PM"))
        assertEquals("2026-12-24T23:59:00", AssignmentsParser.portalDateTimeIso("24/12/2026 23:59"))
        assertEquals("2026-12-24T09:00:00", AssignmentsParser.portalDateTimeIso("12/24/2026 9:00:00 AM"))
        // month-first when ambiguous, matching the portal's US-style datetimes
        assertEquals("2027-01-05T09:00:00", AssignmentsParser.portalDateTimeIso("01/05/2027 9:00:00 AM"))
        assertEquals("2026-12-05T23:59:00", AssignmentsParser.portalDateTimeIso("12/5/2026 11:59:00 PM"))
        assertEquals("2026-09-15T09:00:00", AssignmentsParser.portalDateTimeIso("9/15/2026 9:00:00 AM"))
        assertEquals(null, AssignmentsParser.portalDateTimeIso(""))
        assertEquals(null, AssignmentsParser.portalDateTimeIso("—"))
        assertEquals(null, AssignmentsParser.portalDateTimeIso("32/13/2026 9:00:00 AM"))
    }

    @Test
    fun assignmentsRealRedactedSampleParses() {
        // Redacted capture of the actual portal page with one posted assignment.
        val data = (AssignmentsParser.parse(fixture("assignments_real_redacted.html")) as ParseResult.Data).value
        assertEquals(1, data.rows.size)
        assertTrue(data.rows[0].title.startsWith("x"))
        assertEquals("00/00/0000 00:00:00 xx", data.rows[0].dueDate)
        assertEquals("", data.rows[0].dueAt)
        assertEquals("submitted", data.rows[0].status)
    }

    @Test
    fun quizzesEmptyAndRealRedactedSample() {
        assertEquals(ParseResult.Empty, QuizzesParser.parse(fixture("quizzes_empty_real_redacted.html")))
        val data = (QuizzesParser.parse(fixture("quizzes_real_redacted.html")) as ParseResult.Data).value
        assertEquals(4, data.rows.size)
        assertTrue(data.rows.all { it.status == "attempted" })
        assertTrue(data.rows[0].title.startsWith("x"))
        assertEquals("", data.rows[0].dueAt) // redacted timestamps are not valid dates
    }

    @Test
    fun quizzesUnattemptedRowIsAvailable() {
        val html = """
            <html><body><div class="table-responsive quiz_listing">
              <table class="table"><tbody>
                <tr>
                  <td>0</td><td>Quiz 1</td>
                  <td>12/15/2026 9:00:00 AM</td><td>12/22/2026 11:59:00 PM</td>
                  <td>10</td><td>10 Minutes(1)</td>
                  <td class="actions"><span class="notattempted">Not Attempted</span></td>
                  <td class="actions"><a class="startquiz" href="/Quizzes/StartQuiz/1">Start</a></td>
                </tr>
                <tr>
                  <td>1</td><td>Quiz 0</td>
                  <td>9/15/2026 9:00:00 AM</td><td>9/20/2026 11:59:00 PM</td>
                  <td>10</td><td>10 Minutes(1)</td>
                  <td class="actions"><span class="attempted">Attempted</span></td>
                  <td class="actions"><a class="startquiz" href="/Quizzes/GetAttemptedQuizDetails">Details</a></td>
                </tr>
              </tbody></table>
            </div></body></html>
        """.trimIndent()
        val data = (QuizzesParser.parse(html) as ParseResult.Data).value
        assertEquals(2, data.rows.size)
        assertEquals("Quiz 1", data.rows[0].title)
        assertEquals("available", data.rows[0].status)
        assertEquals("2026-12-22T23:59:00", data.rows[0].dueAt)
        assertEquals("attempted", data.rows[1].status)
        assertEquals("2026-09-20T23:59:00", data.rows[1].dueAt)
    }

    @Test
    fun quizPageMissingContainerIsBroken() {
        val r = QuizzesParser.parse("<html><body><p>nothing here</p></body></html>")
        assertEquals(BrokenReason.MISSING_CONTAINER, (r as ParseResult.Broken).reason)
    }

    @Test
    fun coursesFromSetCourseLinks() {
        val data = CoursesParser.parse(fixture("courses_links.html")) as ParseResult.Data
        assertEquals(3, data.value.size)
        assertEquals(CourseRef("201", "CS101 Web Systems"), data.value[0])
        assertEquals(CourseRef("202", "MATH102 Calculus"), data.value[1])
        assertEquals(CourseRef("203", "ENG103 Writing"), data.value[2])
    }

    @Test
    fun coursesFromDashboardFallback() {
        val data = CoursesParser.parse(fixture("courses_dashboard.html")) as ParseResult.Data
        assertEquals(2, data.value.size)
        assertEquals(CourseRef("301", "Web Systems"), data.value[0])
        assertEquals(CourseRef("302", "Calculus II"), data.value[1])
    }

    @Test
    fun coursesFromDashboardZeroAttendanceRowsUseOnclickCourseId() {
        val data = CoursesParser.parse(fixture("courses_dashboard_zero_attendance.html")) as ParseResult.Data
        assertEquals(4, data.value.size)
        assertEquals(CourseRef("401", "Data Structures"), data.value[0])
        assertEquals(CourseRef("403", "Physics"), data.value[2])
        assertEquals(CourseRef("404", "English"), data.value[3])
    }

    @Test
    fun classifiesLoginRedirectByFinalUrlNotStatus() {
        val state = Classifier.classifyPage(
            Page.ATTENDANCE,
            "https://sis.comsats.edu.pk/Login/Index",
            200,
            fixture("login_redirect.html"),
        )
        assertEquals(BrokenReason.LOGIN_REDIRECT, (state as PageState.Broken).reason)
    }

    @Test
    fun classifiesCloudflareChallenge() {
        val state = Classifier.classifyPage(
            Page.MARKS,
            "https://sis.comsats.edu.pk/MarksSummary/Index",
            403,
            fixture("cloudflare.html"),
        )
        assertEquals(BrokenReason.CLOUDFLARE, (state as PageState.Broken).reason)
    }

    @Test
    fun coursePageRedirectedToCoursesIsNoCourseSelected() {
        val state = Classifier.classifyPage(
            Page.ATTENDANCE,
            "https://sis.comsats.edu.pk/Courses",
            200,
            fixture("courses_dashboard.html"),
        )
        assertEquals(BrokenReason.NO_COURSE_SELECTED, (state as PageState.Broken).reason)
    }

    @Test
    fun serverErrorAndMissingContainerAreBroken() {
        val server = Classifier.classifyPage(Page.MARKS, "https://sis.comsats.edu.pk/MarksSummary/Index", 500, "oops")
        assertEquals(BrokenReason.SERVER_ERROR, (server as PageState.Broken).reason)
        val missing = Classifier.classifyPage(
            Page.ASSIGNMENTS,
            "https://sis.comsats.edu.pk/Assignments/Index",
            200,
            fixture("missing_container.html"),
        )
        assertEquals(BrokenReason.MISSING_CONTAINER, (missing as PageState.Broken).reason)
    }

    @Test
    fun classifiesValidPagesIntoNormalizedRecords() {
        val attendance = Classifier.classifyPage(
            Page.ATTENDANCE,
            "https://sis.comsats.edu.pk/Attendance/Index",
            200,
            fixture("attendance_data.html"),
        ) as PageState.HasData
        assertEquals(5, attendance.records.count { it.kind == KIND_ATTENDANCE })
        assertEquals(2, attendance.records.count { it.kind == KIND_ATTENDANCE_SUMMARY })

        val marks = Classifier.classifyPage(
            Page.MARKS,
            "https://sis.comsats.edu.pk/MarksSummary/Index",
            200,
            fixture("marks_data.html"),
        ) as PageState.HasData
        assertEquals(4, marks.records.size)
        assertEquals("mark:Quizzes|Quiz 1", marks.records[0].key)

        val assignments = Classifier.classifyPage(
            Page.ASSIGNMENTS,
            "https://sis.comsats.edu.pk/Assignments/Index",
            200,
            fixture("assignments_empty.html"),
        )
        assertEquals(PageState.Empty, assignments)
    }

    @Test
    fun allowlistIsExactPathsOnly() {
        assertTrue(PortalPolicy.isAllowedRequestPath("/Courses"))
        assertTrue(PortalPolicy.isAllowedRequestPath("/Courses/SetCourse/123"))
        assertTrue(PortalPolicy.isAllowedRequestPath("/Attendance/Index"))
        assertTrue(PortalPolicy.isAllowedRequestPath("/Assignments/Index"))
        assertTrue(PortalPolicy.isAllowedRequestPath("/Quizzes/Index"))
        assertTrue(PortalPolicy.isAllowedRequestPath("/MarksSummary/Index"))

        assertFalse(PortalPolicy.isAllowedRequestPath("/Courses/Index"))
        assertFalse(PortalPolicy.isAllowedRequestPath("/Courses/SetCourse/abc"))
        assertFalse(PortalPolicy.isAllowedRequestPath("/Courses/SetCourse/1/extra"))
        assertFalse(PortalPolicy.isAllowedRequestPath("/Attendance/MarkPresent"))
        assertFalse(PortalPolicy.isAllowedRequestPath("/Login/Index"))
        assertFalse(PortalPolicy.isAllowedRequestPath("/Announcements"))
        assertTrue(PortalPolicy.isAllowedFollowPath("/Courses/Index"))
        assertTrue(PortalPolicy.isLoginPath("/Login/Index"))
        assertTrue(PortalPolicy.isAnnouncementsPath("/Announcements"))
        assertEquals("/MarksSummary/Index", PortalPolicy.pathOf("https://sis.comsats.edu.pk/MarksSummary/Index?x=1#y"))
    }
}
