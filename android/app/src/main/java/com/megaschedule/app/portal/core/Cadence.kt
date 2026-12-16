package com.megaschedule.app.portal.core

import kotlin.random.Random

/** Timing helpers: separate keep-alive and sweep cadences, quiet hours, request spacing. */
object Cadence {
    const val MINUTE_MS = 60_000L
    const val DAY_MINUTES = 1440

    fun isQuiet(minuteOfDay: Int, quietStart: Int, quietEnd: Int): Boolean {
        val start = ((quietStart % DAY_MINUTES) + DAY_MINUTES) % DAY_MINUTES
        val end = ((quietEnd % DAY_MINUTES) + DAY_MINUTES) % DAY_MINUTES
        val m = ((minuteOfDay % DAY_MINUTES) + DAY_MINUTES) % DAY_MINUTES
        if (start == end) return false
        return if (start < end) m >= start && m < end else m >= start || m < end
    }

    /** Minutes from [minuteOfDay] until quiet hours end; 0 when not in quiet hours. */
    fun minutesUntilQuietEnd(minuteOfDay: Int, quietStart: Int, quietEnd: Int): Int {
        if (!isQuiet(minuteOfDay, quietStart, quietEnd)) return 0
        val start = ((quietStart % DAY_MINUTES) + DAY_MINUTES) % DAY_MINUTES
        val end = ((quietEnd % DAY_MINUTES) + DAY_MINUTES) % DAY_MINUTES
        val m = ((minuteOfDay % DAY_MINUTES) + DAY_MINUTES) % DAY_MINUTES
        return if (start < end) {
            end - m
        } else {
            if (m >= start) (DAY_MINUTES - m) + end else end - m
        }
    }

    /** Keep-alive spacing: interval + up to 1 minute of jitter. */
    fun keepAliveDelayMs(intervalMin: Int, random: Random = Random.Default): Long {
        val base = intervalMin.coerceAtLeast(1) * MINUTE_MS
        return base + random.nextLong(0, MINUTE_MS + 1)
    }

    /** Sweep spacing: interval + up to 2 minutes of jitter. */
    fun sweepDelayMs(intervalMin: Int, random: Random = Random.Default): Long {
        val base = intervalMin.coerceAtLeast(1) * MINUTE_MS
        return base + random.nextLong(0, 2 * MINUTE_MS + 1)
    }

    /** Gap between two sequential portal requests: 1-2 s plus up to 300 ms jitter. */
    fun interRequestDelayMs(random: Random = Random.Default): Long =
        1_000L + random.nextLong(0, 1_001L) + random.nextLong(0, 301L)
}
