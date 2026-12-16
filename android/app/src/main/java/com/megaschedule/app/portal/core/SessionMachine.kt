package com.megaschedule.app.portal.core

import kotlin.math.min
import kotlin.random.Random

enum class Health(val label: String) {
    CONNECTED("Connected"),
    CHECKING("Checking"),
    EXPIRED("Session expired"),
    NETWORK_DOWN("Network down"),
    SERVER_ERROR("Server error"),
    CLOUDFLARE("Cloudflare challenge"),
    PAUSED("Paused"),
}

enum class AlertKind { SESSION_EXPIRED, CLOUDFLARE, PAUSED }

sealed class MachineEffect {
    data class Notify(val kind: AlertKind, val message: String) : MachineEffect()
    object StopPolling : MachineEffect()
    data class ScheduleBackoff(val delayMs: Long) : MachineEffect()
    object RetrySetCourse : MachineEffect()
}

enum class SweepSignal {
    SUCCESS,
    EXPIRED,
    CLOUDFLARE,
    NETWORK_ERROR,
    SERVER_ERROR,
    NO_COURSE_SELECTED,
    UNEXPECTED,
}

data class MachineState(
    val health: Health = Health.CONNECTED,
    val consecutiveFailures: Int = 0,
    val consecutiveUnexpectedSweeps: Int = 0,
    val backoffMs: Long = 0,
    val expiredNotified: Boolean = false,
    val pauseReason: String? = null,
    val retriedNoCourse: Boolean = false,
    val lastError: String? = null,
) {
    val stopped: Boolean get() = health == Health.EXPIRED || health == Health.CLOUDFLARE || health == Health.PAUSED
}

/**
 * Session health state machine. Pure logic: the service feeds it sweep signals
 * and performs the returned effects (notify, stop, wait, retry SetCourse).
 */
class SessionMachine(initial: MachineState = MachineState()) {
    var state: MachineState = initial
        private set

    fun startSweep(): List<MachineEffect> {
        if (state.stopped) return listOf(MachineEffect.StopPolling)
        state = state.copy(health = Health.CHECKING, retriedNoCourse = false)
        return emptyList()
    }

    /** User pressed "Refresh now": clears pause/backoff so one probe runs, keeps expiry notice dedupe. */
    fun manualRefresh(): List<MachineEffect> {
        state = state.copy(
            health = Health.CHECKING,
            consecutiveFailures = 0,
            backoffMs = 0,
            consecutiveUnexpectedSweeps = 0,
            pauseReason = null,
            retriedNoCourse = false,
            lastError = null,
        )
        return emptyList()
    }

    /** Fresh cookies were captured in the login WebView. */
    fun onLogin() {
        state = MachineState(health = Health.CHECKING)
    }

    fun onSignal(signal: SweepSignal): List<MachineEffect> = when (signal) {
        SweepSignal.SUCCESS -> {
            state = state.copy(
                health = Health.CONNECTED,
                consecutiveFailures = 0,
                backoffMs = 0,
                consecutiveUnexpectedSweeps = 0,
                expiredNotified = false,
                pauseReason = null,
                retriedNoCourse = false,
                lastError = null,
            )
            emptyList()
        }

        SweepSignal.EXPIRED -> {
            val effects = ArrayList<MachineEffect>()
            if (!state.expiredNotified) {
                effects += MachineEffect.Notify(AlertKind.SESSION_EXPIRED, "Session expired, tap to log in")
            }
            state = state.copy(health = Health.EXPIRED, expiredNotified = true, backoffMs = 0)
            effects += MachineEffect.StopPolling
            effects
        }

        SweepSignal.CLOUDFLARE -> {
            state = state.copy(health = Health.CLOUDFLARE, pauseReason = "Cloudflare challenge detected", backoffMs = 0)
            listOf(
                MachineEffect.Notify(AlertKind.CLOUDFLARE, "Cloudflare challenge — monitoring stopped"),
                MachineEffect.StopPolling,
            )
        }

        SweepSignal.NETWORK_ERROR -> onFailure(Health.NETWORK_DOWN, "network")
        SweepSignal.SERVER_ERROR -> onFailure(Health.SERVER_ERROR, "server")

        SweepSignal.NO_COURSE_SELECTED -> {
            if (!state.retriedNoCourse) {
                state = state.copy(retriedNoCourse = true)
                listOf(MachineEffect.RetrySetCourse)
            } else {
                onSignal(SweepSignal.UNEXPECTED)
            }
        }

        SweepSignal.UNEXPECTED -> {
            val n = state.consecutiveUnexpectedSweeps + 1
            if (n >= 3) {
                state = state.copy(
                    health = Health.PAUSED,
                    consecutiveUnexpectedSweeps = n,
                    pauseReason = "Stopped after 3 unexpected results",
                    backoffMs = 0,
                )
                listOf(
                    MachineEffect.Notify(AlertKind.PAUSED, "Portal monitor paused after 3 unexpected results"),
                    MachineEffect.StopPolling,
                )
            } else {
                state = state.copy(
                    consecutiveUnexpectedSweeps = n,
                    health = if (state.health == Health.CHECKING) Health.CONNECTED else state.health,
                )
                emptyList()
            }
        }
    }

    private fun onFailure(health: Health, error: String): List<MachineEffect> {
        val failures = state.consecutiveFailures + 1
        val delay = backoffDelayMs(failures)
        state = state.copy(
            health = health,
            consecutiveFailures = failures,
            backoffMs = delay,
            lastError = error,
        )
        return listOf(MachineEffect.ScheduleBackoff(delay))
    }

    companion object {
        const val MAX_BACKOFF_MS = 30 * 60_000L

        fun backoffDelayMs(failures: Int): Long {
            if (failures <= 0) return 0
            val shift = min(failures - 1, 10)
            return min(60_000L shl shift, MAX_BACKOFF_MS)
        }
    }
}
