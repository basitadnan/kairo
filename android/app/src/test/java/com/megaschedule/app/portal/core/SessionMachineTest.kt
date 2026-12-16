package com.megaschedule.app.portal.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionMachineTest {

    @Test
    fun successConnectsAndResetsCounters() {
        val m = SessionMachine()
        assertTrue(m.startSweep().isEmpty())
        assertEquals(Health.CHECKING, m.state.health)
        assertTrue(m.onSignal(SweepSignal.SUCCESS).isEmpty())
        assertEquals(Health.CONNECTED, m.state.health)
        assertEquals(0, m.state.consecutiveFailures)
        assertEquals(0, m.state.backoffMs)
    }

    @Test
    fun expiryNotifiesOnceThenPausesPolling() {
        val m = SessionMachine()
        m.startSweep()
        val first = m.onSignal(SweepSignal.EXPIRED)
        assertEquals(Health.EXPIRED, m.state.health)
        assertTrue(m.state.expiredNotified)
        assertTrue(first.contains(MachineEffect.StopPolling))
        val note = first.filterIsInstance<MachineEffect.Notify>().single()
        assertEquals(AlertKind.SESSION_EXPIRED, note.kind)
        assertTrue(note.message.contains("Session expired"))

        // Polling stays stopped and there is no second notification.
        assertTrue(m.startSweep().contains(MachineEffect.StopPolling))
        val second = m.onSignal(SweepSignal.EXPIRED)
        assertTrue(second.filterIsInstance<MachineEffect.Notify>().isEmpty())
        assertTrue(second.contains(MachineEffect.StopPolling))
    }

    @Test
    fun loginResetsExpiredStateAndNotifiesAgainIfItExpiresLater() {
        val m = SessionMachine()
        m.startSweep()
        m.onSignal(SweepSignal.EXPIRED)
        m.onLogin()
        assertEquals(Health.CHECKING, m.state.health)
        assertFalse(m.state.expiredNotified)
        assertEquals(Health.CONNECTED, m.onSignal(SweepSignal.SUCCESS).let { m.state.health })
        m.startSweep()
        val again = m.onSignal(SweepSignal.EXPIRED)
        assertEquals(1, again.filterIsInstance<MachineEffect.Notify>().size)
    }

    @Test
    fun noCourseSelectedRetriesSetCourseOncePerSweep() {
        val m = SessionMachine()
        m.startSweep()
        val retry = m.onSignal(SweepSignal.NO_COURSE_SELECTED)
        assertEquals(listOf(MachineEffect.RetrySetCourse), retry)
        assertFalse(m.state.stopped)
        assertFalse(m.state.expiredNotified)
        assertEquals(Health.CHECKING, m.state.health)

        // Second time in the same sweep is not another retry: it counts as an unexpected result.
        val second = m.onSignal(SweepSignal.NO_COURSE_SELECTED)
        assertTrue(second.isEmpty())
        assertEquals(1, m.state.consecutiveUnexpectedSweeps)

        // A new sweep allows one fresh retry.
        m.startSweep()
        assertEquals(listOf(MachineEffect.RetrySetCourse), m.onSignal(SweepSignal.NO_COURSE_SELECTED))
    }

    @Test
    fun networkAndServerErrorsBackOffExponentially() {
        val m = SessionMachine()
        m.startSweep()
        val e1 = m.onSignal(SweepSignal.NETWORK_ERROR)
        assertEquals(Health.NETWORK_DOWN, m.state.health)
        assertEquals(60_000L, (e1.single() as MachineEffect.ScheduleBackoff).delayMs)
        m.onSignal(SweepSignal.NETWORK_ERROR)
        assertEquals(120_000L, m.state.backoffMs)
        m.onSignal(SweepSignal.NETWORK_ERROR)
        assertEquals(240_000L, m.state.backoffMs)

        m.startSweep()
        m.onSignal(SweepSignal.SERVER_ERROR)
        assertEquals(Health.SERVER_ERROR, m.state.health)
        assertEquals(480_000L, m.state.backoffMs)

        // Backoff is capped at 30 minutes.
        repeat(10) { m.onSignal(SweepSignal.NETWORK_ERROR) }
        assertEquals(SessionMachine.MAX_BACKOFF_MS, m.state.backoffMs)

        // Success clears the failure counter.
        m.startSweep()
        m.onSignal(SweepSignal.SUCCESS)
        assertEquals(0, m.state.consecutiveFailures)
        assertEquals(0L, m.state.backoffMs)
        assertEquals(Health.CONNECTED, m.state.health)
    }

    @Test
    fun threeConsecutiveUnexpectedSweepsStopAndReport() {
        val m = SessionMachine()
        m.startSweep()
        assertTrue(m.onSignal(SweepSignal.UNEXPECTED).isEmpty())
        assertEquals(1, m.state.consecutiveUnexpectedSweeps)
        m.startSweep()
        assertTrue(m.onSignal(SweepSignal.UNEXPECTED).isEmpty())
        assertEquals(2, m.state.consecutiveUnexpectedSweeps)
        m.startSweep()
        val third = m.onSignal(SweepSignal.UNEXPECTED)
        assertEquals(Health.PAUSED, m.state.health)
        assertTrue(m.state.stopped)
        assertTrue(third.contains(MachineEffect.StopPolling))
        val note = third.filterIsInstance<MachineEffect.Notify>().single()
        assertEquals(AlertKind.PAUSED, note.kind)

        // Further sweeps do nothing; manual refresh clears the pause for one probe.
        assertTrue(m.startSweep().contains(MachineEffect.StopPolling))
        assertTrue(m.manualRefresh().isEmpty())
        assertEquals(Health.CHECKING, m.state.health)
        assertEquals(0, m.state.consecutiveUnexpectedSweeps)
    }

    @Test
    fun successResetsUnexpectedStreak() {
        val m = SessionMachine()
        m.startSweep(); m.onSignal(SweepSignal.UNEXPECTED)
        m.startSweep(); m.onSignal(SweepSignal.UNEXPECTED)
        m.startSweep(); m.onSignal(SweepSignal.SUCCESS)
        assertEquals(0, m.state.consecutiveUnexpectedSweeps)
        m.startSweep(); m.onSignal(SweepSignal.UNEXPECTED)
        assertFalse(m.state.stopped)
        assertEquals(1, m.state.consecutiveUnexpectedSweeps)
    }

    @Test
    fun cloudflareStopsAndReports() {
        val m = SessionMachine()
        m.startSweep()
        val effects = m.onSignal(SweepSignal.CLOUDFLARE)
        assertEquals(Health.CLOUDFLARE, m.state.health)
        assertTrue(effects.contains(MachineEffect.StopPolling))
        assertEquals(AlertKind.CLOUDFLARE, effects.filterIsInstance<MachineEffect.Notify>().single().kind)
        assertTrue(m.startSweep().contains(MachineEffect.StopPolling))
    }

    @Test
    fun cadenceQuietHoursAndDelays() {
        assertTrue(Cadence.isQuiet(5 * 60, 0, 7 * 60))
        assertFalse(Cadence.isQuiet(8 * 60, 0, 7 * 60))
        assertTrue(Cadence.isQuiet(0, 0, 7 * 60))
        assertTrue(Cadence.isQuiet(6 * 60 + 59, 0, 7 * 60))
        assertFalse(Cadence.isQuiet(7 * 60, 0, 7 * 60))
        assertTrue(Cadence.isQuiet(23 * 60, 22 * 60, 6 * 60))
        assertTrue(Cadence.isQuiet(2 * 60, 22 * 60, 6 * 60))
        assertFalse(Cadence.isQuiet(12 * 60, 22 * 60, 6 * 60))
        assertFalse(Cadence.isQuiet(3 * 60, 3 * 60, 3 * 60))

        assertEquals(60, Cadence.minutesUntilQuietEnd(6 * 60, 0, 7 * 60))
        assertEquals(0, Cadence.minutesUntilQuietEnd(8 * 60, 0, 7 * 60))
        assertEquals(180, Cadence.minutesUntilQuietEnd(23 * 60, 22 * 60, 2 * 60))
        assertEquals(60, Cadence.minutesUntilQuietEnd(1 * 60, 22 * 60, 2 * 60))

        val rnd = kotlin.random.Random(42)
        repeat(50) {
            val delay = Cadence.interRequestDelayMs(rnd)
            assertTrue(delay in 1_000L..2_300L)
        }
        repeat(20) {
            val keep = Cadence.keepAliveDelayMs(12, rnd)
            assertTrue(keep in 12 * 60_000L..13 * 60_000L)
            val sweep = Cadence.sweepDelayMs(45, rnd)
            assertTrue(sweep in 45 * 60_000L..47 * 60_000L)
        }
    }
}
