package com.megaschedule.app.portal.core

/**
 * Classifies raw HTTP responses before parsing:
 * login redirects, Cloudflare challenges and HTTP errors are detected by final
 * URL / body markers, never by assuming status codes mean one thing.
 */
object Classifier {
    private val CF_MARKERS = listOf(
        "just a moment",
        "cf-challenge",
        "challenge-platform",
        "cf-browser-verification",
        "attention required! | cloudflare",
        "checking your browser",
    )

    fun isCloudflare(status: Int, body: String): Boolean {
        val lower = body.lowercase()
        if (CF_MARKERS.any { lower.contains(it) }) return true
        return (status == 403 || status == 429 || status == 503) && lower.contains("cloudflare")
    }

    /** Shared response pre-checks. Returns null when the body can be parsed. */
    fun precheck(finalUrl: String, status: Int, body: String, allowCourseList: Boolean): ParseResult.Broken? {
        val path = PortalPolicy.pathOf(finalUrl)
        if (PortalPolicy.isLoginPath(path)) {
            return ParseResult.Broken(BrokenReason.LOGIN_REDIRECT, "redirected to login")
        }
        if (isCloudflare(status, body)) {
            return ParseResult.Broken(BrokenReason.CLOUDFLARE, "Cloudflare challenge")
        }
        if (status >= 500) return ParseResult.Broken(BrokenReason.SERVER_ERROR, "HTTP $status")
        if (status >= 400) return ParseResult.Broken(BrokenReason.HTTP_ERROR, "HTTP $status")
        if (!allowCourseList && PortalPolicy.isCourseListPath(path)) {
            return ParseResult.Broken(BrokenReason.NO_COURSE_SELECTED, "redirected to course list")
        }
        return null
    }

    fun classifyCourses(finalUrl: String, status: Int, body: String): ParseResult<List<CourseRef>> {
        precheck(finalUrl, status, body, allowCourseList = true)?.let { return it }
        return CoursesParser.parse(body)
    }

    fun classifyPage(page: Page, finalUrl: String, status: Int, body: String): PageState {
        precheck(finalUrl, status, body, allowCourseList = false)?.let {
            return PageState.Broken(it.reason, it.detail)
        }
        return when (page) {
            Page.ATTENDANCE -> map(AttendanceParser.parse(body)) { RecordMapper.attendance(it) }
            Page.MARKS -> map(MarksParser.parse(body)) { RecordMapper.marks(it) }
            Page.ASSIGNMENTS -> map(AssignmentsParser.parse(body)) { RecordMapper.assignments(it) }
            Page.QUIZZES -> map(QuizzesParser.parse(body)) { RecordMapper.quizzes(it) }
        }
    }

    private fun <T> map(result: ParseResult<T>, records: (T) -> List<PortalRecord>): PageState = when (result) {
        is ParseResult.Data -> {
            val list = records(result.value)
            if (list.isEmpty()) PageState.Empty else PageState.HasData(list)
        }
        is ParseResult.Empty -> PageState.Empty
        is ParseResult.Broken -> PageState.Broken(result.reason, result.detail)
    }
}
