package com.megaschedule.app.portal.core

/**
 * Read-only navigation policy for the single portal HTTP client.
 *
 * Requests the app may initiate are a strict allowlist of exact paths.
 * Redirects are never followed blindly: only same-host portal redirect targets
 * listed here are accepted as terminal or followed; everything else is blocked.
 */
object PortalPolicy {
    const val BASE_URL = "https://sis.comsats.edu.pk"
    const val HOST = "sis.comsats.edu.pk"

    private val REQUEST_PATTERNS = listOf(
        Regex("^/Courses$"),
        Regex("^/Courses/SetCourse/\\d+$"),
        Regex("^/Attendance/Index$"),
        Regex("^/Assignments/Index$"),
        Regex("^/Quizzes/Index$"),
        Regex("^/MarksSummary/Index$"),
    )

    /** Redirect targets we are willing to follow with a GET (still GET only). */
    private val FOLLOW_PATTERNS = REQUEST_PATTERNS + listOf(
        Regex("^/Courses/Index$"),
    )

    private val TERMINAL_ANNOUNCEMENTS = Regex("^/Announcements/?$")
    private val LOGIN_PATH = Regex("^/Login(/.*)?$")

    fun isAllowedRequestPath(path: String): Boolean = REQUEST_PATTERNS.any { it.matches(path) }

    fun isLoginPath(path: String): Boolean = LOGIN_PATH.matches(path)

    fun isCourseListPath(path: String): Boolean = path == "/Courses" || path == "/Courses/Index"

    fun isAnnouncementsPath(path: String): Boolean = TERMINAL_ANNOUNCEMENTS.matches(path)

    fun isAllowedFollowPath(path: String): Boolean = FOLLOW_PATTERNS.any { it.matches(path) }

    fun setCoursePath(courseId: String): String {
        require(courseId.matches(Regex("\\d+"))) { "course id must be numeric" }
        return "/Courses/SetCourse/$courseId"
    }

    /** Extracts the path (without query/fragment) from an absolute or relative URL. */
    fun pathOf(url: String): String {
        val noQuery = url.substringBefore('?').substringBefore('#')
        val scheme = noQuery.indexOf("://")
        if (scheme >= 0) {
            val slash = noQuery.indexOf('/', scheme + 3)
            return if (slash >= 0) noQuery.substring(slash) else "/"
        }
        return noQuery.ifEmpty { "/" }
    }
}
