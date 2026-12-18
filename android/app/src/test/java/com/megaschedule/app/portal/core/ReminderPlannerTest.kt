package com.megaschedule.app.portal.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderPlannerTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    private fun item(
        dueInH: Double,
        done: Boolean = false,
        kind: String = KIND_ASSIGNMENT,
        key: String = "c1|assignment:Essay 1|24/12/2026 11:59:00 PM",
    ) = ReminderItem(key, "Business Economics", "Essay 1", kind, done, now + (dueInH * hour).toLong())

    @Test
    fun firesEachStageOnceAsDeadlineNears() {
        assertEquals(listOf(48, 24, 12, 2), ReminderPlanner.STAGES_HOURS)
        var fired: Map<String, List<Int>> = emptyMap()

        var plan = ReminderPlanner.plan(now, listOf(item(dueInH = 49.0)), fired)
        assertTrue(plan.reminders.isEmpty())
        assertTrue(plan.fired.isEmpty())

        plan = ReminderPlanner.plan(now, listOf(item(dueInH = 47.9)), fired)
        assertEquals(listOf(48), plan.reminders.map { it.stageHours })
        fired = plan.fired

        plan = ReminderPlanner.plan(now, listOf(item(dueInH = 40.0)), fired)
        assertTrue(plan.reminders.isEmpty())
        fired = plan.fired

        plan = ReminderPlanner.plan(now, listOf(item(dueInH = 23.9)), fired)
        assertEquals(listOf(24), plan.reminders.map { it.stageHours })
        fired = plan.fired

        plan = ReminderPlanner.plan(now, listOf(item(dueInH = 11.5)), fired)
        assertEquals(listOf(12), plan.reminders.map { it.stageHours })
        fired = plan.fired

        plan = ReminderPlanner.plan(now, listOf(item(dueInH = 1.5)), fired)
        assertEquals(listOf(2), plan.reminders.map { it.stageHours })
        fired = plan.fired

        plan = ReminderPlanner.plan(now, listOf(item(dueInH = -0.5)), fired)
        assertTrue(plan.reminders.isEmpty())
        assertTrue(plan.fired.isEmpty())
    }

    @Test
    fun completedItemsNeverRemindAndDropState() {
        val fired = mapOf("c1|assignment:Essay 1|24/12/2026 11:59:00 PM" to listOf(48))
        val plan = ReminderPlanner.plan(now, listOf(item(dueInH = 5.0, done = true)), fired)
        assertTrue(plan.reminders.isEmpty())
        assertTrue(plan.fired.isEmpty())
    }

    @Test
    fun firstSeenInsideWindowFiresOnlyMostSpecificStage() {
        val plan = ReminderPlanner.plan(now, listOf(item(dueInH = 5.0)), emptyMap())
        assertEquals(listOf(12), plan.reminders.map { it.stageHours })
        assertEquals(listOf(48, 24, 12), plan.fired.values.first())

        val later = ReminderPlanner.plan(now, listOf(item(dueInH = 1.0)), plan.fired)
        assertEquals(listOf(2), later.reminders.map { it.stageHours })
    }

    @Test
    fun quizCarriesKindAndItsOwnKey() {
        val q = item(dueInH = 30.0, kind = KIND_QUIZ, key = "c1|quiz:Quiz 2")
        val plan = ReminderPlanner.plan(now, listOf(q), emptyMap())
        assertEquals(1, plan.reminders.size)
        assertEquals(KIND_QUIZ, plan.reminders[0].kind)
        assertEquals("c1|quiz:Quiz 2", plan.reminders[0].key)
        assertEquals(48, plan.reminders[0].stageHours)
    }

    @Test
    fun multipleItemsAreIndependent() {
        val a = item(dueInH = 30.0)
        val b = item(dueInH = 10.0, key = "c1|assignment:Lab 2|24/12/2026 11:59:00 PM")
        val plan = ReminderPlanner.plan(now, listOf(a, b), emptyMap())
        assertEquals(listOf(48, 12), plan.reminders.map { it.stageHours })
        assertEquals(2, plan.fired.size)
    }
}
