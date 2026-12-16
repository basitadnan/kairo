package com.megaschedule.app.portal

import android.content.Context
import com.megaschedule.app.portal.core.BrokenReason
import com.megaschedule.app.portal.core.Cadence
import com.megaschedule.app.portal.core.Classifier
import com.megaschedule.app.portal.core.CourseRef
import com.megaschedule.app.portal.core.DiffEngine
import com.megaschedule.app.portal.core.MachineEffect
import com.megaschedule.app.portal.core.Page
import com.megaschedule.app.portal.core.PageState
import com.megaschedule.app.portal.core.ParseResult
import com.megaschedule.app.portal.core.PortalPolicy
import com.megaschedule.app.portal.core.PortalRecord
import com.megaschedule.app.portal.core.SessionMachine
import com.megaschedule.app.portal.core.SweepSignal

/**
 * Runs keep-alive and full sweeps sequentially on the service's worker thread.
 * All network calls go through [PortalHttp] (GET + path allowlist only).
 */
class PortalEngine(context: Context) {
    private val app = context.applicationContext

    data class Outcome(val stop: Boolean = false, val backoffMs: Long = 0L)

    fun runKeepAlive(): Outcome {
        PortalStore.init(app)
        val cookie = CookieVault.load(app) ?: return Outcome(stop = true)
        val http = PortalHttp(cookie)
        val now = System.currentTimeMillis()
        return when (val fetched = http.get("/Courses")) {
            is Fetched.Ok -> {
                when (val parsed = Classifier.classifyCourses(fetched.finalUrl, fetched.status, fetched.body)) {
                    is ParseResult.Data -> {
                        PortalStore.setCourses((parsed as ParseResult.Data<List<CourseRef>>).value)
                        PortalStore.setLastKeepAlive(now)
                        Outcome()
                    }
                    ParseResult.Empty -> {
                        PortalStore.setLastKeepAlive(now)
                        Outcome()
                    }
                    is ParseResult.Broken -> {
                        if (parsed.reason == BrokenReason.MISSING_CONTAINER || parsed.reason == BrokenReason.UNKNOWN_SHAPE) {
                            SampleStore.save(app, "courses", fetched.body)
                        }
                        applySignal(signalFor(parsed.reason))
                    }
                }
            }
            Fetched.Expired -> applySignal(SweepSignal.EXPIRED)
            Fetched.Cloudflare -> applySignal(SweepSignal.CLOUDFLARE)
            Fetched.NetworkDown -> applySignal(SweepSignal.NETWORK_ERROR)
            Fetched.ServerError -> applySignal(SweepSignal.SERVER_ERROR)
            Fetched.NoCourseSelected -> applySignal(SweepSignal.UNEXPECTED)
            is Fetched.Blocked -> applySignal(SweepSignal.UNEXPECTED)
        }
    }

    fun runSweep(): Outcome {
        PortalStore.init(app)
        val cookie = CookieVault.load(app) ?: return Outcome(stop = true)
        val cfg = PortalSettings.load(app)

        val machine = SessionMachine(PortalStore.machine())
        val startEffects = machine.startSweep()
        PortalStore.setMachine(machine.state)
        if (startEffects.any { it is MachineEffect.StopPolling }) return Outcome(stop = true)

        val startedAt = System.currentTimeMillis()
        PortalStore.setSweepAttempt(startedAt)
        PortalNotifier.updateOngoing(app, "Checking CUOnline…")

        val http = PortalHttp(cookie)
        var terminal: SweepSignal? = null
        var anyUnexpected = false

        // 1. Course list (also counts as the keep-alive request for this cycle).
        gap()
        val coursesFetched = http.get("/Courses")
        var courses: List<CourseRef> = emptyList()
        when (coursesFetched) {
            is Fetched.Ok -> {
                when (val parsed = Classifier.classifyCourses(coursesFetched.finalUrl, coursesFetched.status, coursesFetched.body)) {
                    is ParseResult.Data -> {
                        courses = (parsed as ParseResult.Data<List<CourseRef>>).value
                        PortalStore.setCourses(courses)
                        PortalStore.setLastKeepAlive(startedAt)
                    }
                    ParseResult.Empty -> anyUnexpected = true
                    is ParseResult.Broken -> {
                        if (parsed.reason == BrokenReason.MISSING_CONTAINER || parsed.reason == BrokenReason.UNKNOWN_SHAPE) {
                            SampleStore.save(app, "courses", coursesFetched.body)
                        }
                        terminal = signalFor(parsed.reason)
                    }
                }
            }
            Fetched.Expired -> terminal = SweepSignal.EXPIRED
            Fetched.Cloudflare -> terminal = SweepSignal.CLOUDFLARE
            Fetched.NetworkDown -> terminal = SweepSignal.NETWORK_ERROR
            Fetched.ServerError -> terminal = SweepSignal.SERVER_ERROR
            Fetched.NoCourseSelected -> terminal = SweepSignal.UNEXPECTED
            is Fetched.Blocked -> terminal = SweepSignal.UNEXPECTED
        }
        if (terminal != null) return applySignal(terminal!!)
        if (courses.isEmpty()) anyUnexpected = true

        // 2. Per course: SetCourse, then Attendance, Marks, Assignments sequentially.
        for (course in courses) {
            if (terminal != null) break
            gap()
            val selectSignal = selectSignal(http.get(PortalPolicy.setCoursePath(course.id)))
            if (selectSignal != null) {
                terminal = selectSignal
                break
            }
            for (page in Page.ORDERED) {
                if (terminal != null) break
                var retriedNoCourse = false
                while (true) {
                    gap()
                    val fetched = http.get(page.apiPath)
                    if (fetched is Fetched.NoCourseSelected ||
                        (fetched is Fetched.Ok && PortalPolicy.isCourseListPath(PortalPolicy.pathOf(fetched.finalUrl)))
                    ) {
                        // No course selected is not expiry: re-select and retry this page once.
                        if (!retriedNoCourse) {
                            retriedNoCourse = true
                            gap()
                            val retrySignal = selectSignal(http.get(PortalPolicy.setCoursePath(course.id)))
                            if (retrySignal != null) {
                                terminal = retrySignal
                                break
                            }
                            continue
                        }
                        PortalStore.putCheck(
                            course.id, page,
                            PortalStore.CheckInfo(System.currentTimeMillis(), "BROKEN", BrokenReason.NO_COURSE_SELECTED.name),
                        )
                        anyUnexpected = true
                        break
                    }
                    if (fetched is Fetched.Expired) { terminal = SweepSignal.EXPIRED; break }
                    if (fetched is Fetched.Cloudflare) { terminal = SweepSignal.CLOUDFLARE; break }
                    if (fetched is Fetched.NetworkDown) { terminal = SweepSignal.NETWORK_ERROR; break }
                    if (fetched is Fetched.ServerError) { terminal = SweepSignal.SERVER_ERROR; break }
                    if (fetched is Fetched.Blocked) {
                        PortalStore.putCheck(
                            course.id, page,
                            PortalStore.CheckInfo(System.currentTimeMillis(), "BROKEN", "REDIRECT_BLOCKED"),
                        )
                        anyUnexpected = true
                        break
                    }
                    if (fetched !is Fetched.Ok) break

                    val now = System.currentTimeMillis()
                    when (val state = Classifier.classifyPage(page, fetched.finalUrl, fetched.status, fetched.body)) {
                        is PageState.HasData -> {
                            record(course, page, state.records, cfg, now)
                            PortalStore.putCheck(course.id, page, PortalStore.CheckInfo(now, "HAS_DATA"))
                        }
                        PageState.Empty -> {
                            record(course, page, emptyList(), cfg, now)
                            PortalStore.putCheck(course.id, page, PortalStore.CheckInfo(now, "EMPTY"))
                        }
                        is PageState.Broken -> when (state.reason) {
                            BrokenReason.LOGIN_REDIRECT -> terminal = SweepSignal.EXPIRED
                            BrokenReason.CLOUDFLARE -> terminal = SweepSignal.CLOUDFLARE
                            BrokenReason.SERVER_ERROR -> terminal = SweepSignal.SERVER_ERROR
                            BrokenReason.NO_COURSE_SELECTED -> {
                                if (!retriedNoCourse) {
                                    retriedNoCourse = true
                                    gap()
                                    val retrySignal = selectSignal(http.get(PortalPolicy.setCoursePath(course.id)))
                                    if (retrySignal != null) {
                                        terminal = retrySignal
                                        break
                                    }
                                    continue
                                }
                                PortalStore.putCheck(
                                    course.id, page,
                                    PortalStore.CheckInfo(now, "BROKEN", BrokenReason.NO_COURSE_SELECTED.name),
                                )
                                anyUnexpected = true
                            }
                            else -> {
                                if (state.reason == BrokenReason.MISSING_CONTAINER ||
                                    state.reason == BrokenReason.UNKNOWN_SHAPE ||
                                    state.reason == BrokenReason.HTTP_ERROR
                                ) {
                                    SampleStore.save(app, page.name.lowercase(), fetched.body)
                                }
                                val detail = state.reason.name + if (state.detail.isNotEmpty()) ": ${state.detail}" else ""
                                PortalStore.putCheck(course.id, page, PortalStore.CheckInfo(now, "BROKEN", detail))
                                anyUnexpected = true
                            }
                        }
                    }
                    break
                }
            }
        }

        if (terminal != null) return applySignal(terminal!!)
        PortalStore.setLastSweep(System.currentTimeMillis())
        return if (anyUnexpected) {
            applySignal(SweepSignal.UNEXPECTED)
        } else {
            applySignal(SweepSignal.SUCCESS)
        }
    }

    private fun record(course: CourseRef, page: Page, records: List<PortalRecord>, cfg: PortalConfig, now: Long) {
        val snap = PortalStore.snapshot(course.id, page)
        val previous = snap?.records
        val pending = snap?.pending?.associateBy { it.key } ?: emptyMap()
        val result = DiffEngine.diff(page, course, previous, records, pending)
        PortalStore.putSnapshot(course.id, page, records, result.pendingRemovals.values.toList())
        if (!result.baseline && result.changes.isNotEmpty()) {
            val prefix = if (cfg.dryRun) "[dry run] " else ""
            PortalStore.addChanges(now, result.changes.map { "$prefix${it.courseName}: ${it.message}" })
            if (!cfg.dryRun) PortalNotifier.notifyChanges(app, result.changes)
        }
    }

    private fun selectSignal(fetched: Fetched): SweepSignal? = when (fetched) {
        is Fetched.Ok -> if (fetched.status >= 400) SweepSignal.UNEXPECTED else null
        Fetched.Expired -> SweepSignal.EXPIRED
        Fetched.Cloudflare -> SweepSignal.CLOUDFLARE
        Fetched.NetworkDown -> SweepSignal.NETWORK_ERROR
        Fetched.ServerError -> SweepSignal.SERVER_ERROR
        Fetched.NoCourseSelected -> SweepSignal.UNEXPECTED
        is Fetched.Blocked -> SweepSignal.UNEXPECTED
    }

    private fun signalFor(reason: BrokenReason): SweepSignal = when (reason) {
        BrokenReason.LOGIN_REDIRECT -> SweepSignal.EXPIRED
        BrokenReason.CLOUDFLARE -> SweepSignal.CLOUDFLARE
        BrokenReason.SERVER_ERROR -> SweepSignal.SERVER_ERROR
        else -> SweepSignal.UNEXPECTED
    }

    private fun applySignal(signal: SweepSignal): Outcome {
        val machine = SessionMachine(PortalStore.machine())
        val effects = machine.onSignal(signal)
        PortalStore.setMachine(machine.state)
        var outcome = Outcome()
        for (e in effects) {
            when (e) {
                is MachineEffect.Notify -> PortalNotifier.showAlert(app, e)
                MachineEffect.StopPolling -> outcome = outcome.copy(stop = true)
                is MachineEffect.ScheduleBackoff -> outcome = outcome.copy(backoffMs = e.delayMs)
                MachineEffect.RetrySetCourse -> Unit
            }
        }
        return outcome
    }

    private fun gap() {
        try {
            Thread.sleep(Cadence.interRequestDelayMs())
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}
