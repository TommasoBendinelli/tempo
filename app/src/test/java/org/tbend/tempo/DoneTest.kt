package org.tbend.tempo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DoneTest {
    private val thoughts = "Reminder from Thoughts\nBring them back"

    @Test fun doneKeepsTheDescriptionAndItsFirstLine() {
        val done = Done.with(thoughts, 100L, true, listOf(10))
        assertTrue(done.startsWith("Reminder from Thoughts"))
        assertEquals(setOf(100L), Done.times(done))
        assertEquals(listOf(10), Done.alerts(done))
        assertEquals(Kind.REMINDER, Kinds.of(done, 1, null))
    }

    @Test fun notDoneTakesTheLineAway() =
        assertEquals(thoughts, Done.with(Done.with(thoughts, 100L, true, listOf(10)), 100L, false, emptyList()))

    @Test fun aRepeatingReminderIsDoneOneTimeAtATime() {
        val twice = Done.with(Done.with("", 100L, true), 200L, true)
        assertEquals(setOf(100L, 200L), Done.times(twice))
        assertEquals(setOf(200L), Done.times(Done.with(twice, 100L, false)))
    }

    @Test fun theNoteLeavesTheLineOut() {
        val item = Item(1, 1, "Pay wifi", 100L, 100L, false, 0, Kind.REMINDER, null, "", Done.with(thoughts, 100L, true), "local", true)
        assertTrue(item.done)
        assertEquals("Bring them back", item.note)
        assertFalse(item.copy(begin = 200L).done)
    }
}
