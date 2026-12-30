package org.tbend.tempo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class TriggerTest {
    @Test fun atTheComputer() {
        assertEquals(Trigger.COMPUTER, Trigger.of(Trigger.COMPUTER.line()))
        assertEquals("When I’m at my computer", Trigger.COMPUTER.label)
        assertFalse(Trigger.COMPUTER.watchesPlaces || Trigger.COMPUTER.isBacklog)
    }

    @Test fun onlyARealCrossingCounts() {
        val leave = Trigger(TriggerKind.LEAVE, "Office", "47.38,8.54")
        val arrive = leave.copy(kind = TriggerKind.ARRIVE)
        assertTrue(leave.crossed(entered = false, wasInside = true))
        assertFalse(leave.crossed(entered = false, wasInside = false))  // Play Services restarted while the phone was elsewhere
        assertFalse(leave.crossed(entered = true, wasInside = false))
        assertTrue(arrive.crossed(entered = true, wasInside = false))
        assertFalse(arrive.crossed(entered = true, wasInside = true))  // it restarted while the phone was there
        assertFalse(arrive.crossed(entered = false, wasInside = true))
    }

    private val zone = ZoneId.of("Europe/Zurich")
    private val home = Trigger(TriggerKind.ARRIVE, "Home", "46.9480,7.4474")
    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone) // 27 = Sunday
    private fun item(t: Trigger, description: String = "Reminder from Tempo\n\nThe small ones\n\n" + t.line()) =
        at(27, 0).toInstant().toEpochMilli().let { Item(7, 1, "Sacchetti", it, it, false, 0, Kind.REMINDER, null, "", description, "local", true) }

    @Test fun theLineKeepsEverything() {
        for (t in listOf(home, home.copy(kind = TriggerKind.LEAVE, every = true),
            home.copy(days = Trigger.WORKDAYS, from = LocalTime.of(18, 0), to = LocalTime.of(22, 30)),
            Trigger(TriggerKind.CONNECT, "VW BT 6076 or MBUX 72265", "74:95:EC:E4:5A:47,64:E2:20:16:6E:F0", setOf(DayOfWeek.SUNDAY)))) {
            assertEquals(t, Trigger.of("Note\n" + t.line()))
        }
        assertEquals("A B", Trigger.of(home.copy(name = "A;\nB").line())!!.name)
    }

    @Test fun aTodoWithoutATimeWaitsForNothing() {
        val todo = item(Trigger.BACKLOG)
        assertEquals(Trigger.BACKLOG, todo.trigger)
        assertTrue(todo.trigger!!.isBacklog)
        assertFalse(todo.trigger!!.watchesPlaces)
        assertEquals("The small ones", todo.note)
        assertFalse(ReminderDates.canMove(todo))   // never carried over to a day
        assertTrue(todo.copy(description = Done.with(todo.description, todo.begin, true)).done)
        assertEquals("No date", Trigger.BACKLOG.label)
        assertFalse(home.isBacklog)
    }

    @Test fun otherDescriptionsHaveNone() {
        assertNull(Trigger.of(null))
        assertNull(Trigger.of("Reminder from Tempo\nBuy milk"))
        assertNull(Trigger.of("When in Tempo: arrive; Home"))
        assertNull(Trigger.of("When in Tempo: arrive; Home; here"))
    }

    @Test fun theNoteAndDoneLeaveItAlone() {
        val item = item(home)
        assertEquals(home, item.trigger)
        assertEquals("The small ones", item.note)
        val done = item.copy(description = Done.with(item.description, item.begin, true))
        assertTrue(done.done)
        assertEquals(home, done.trigger)
        assertFalse(ReminderDates.canMove(item))   // no carrying over to the next day
    }

    @Test fun onlyOnItsDaysAndHours() {
        assertTrue(home.allows(at(27, 3)))
        val evenings = home.copy(days = setOf(DayOfWeek.SUNDAY), from = LocalTime.of(18, 0), to = LocalTime.of(22, 0))
        assertTrue(evenings.allows(at(27, 18)))
        assertFalse(evenings.allows(at(27, 22)))
        assertFalse(evenings.allows(at(28, 19)))
        val night = evenings.copy(from = LocalTime.of(22, 0), to = LocalTime.of(2, 0))
        assertTrue(night.allows(at(27, 23)))
        assertTrue(night.allows(at(28, 1)))    // Sunday's night
        assertFalse(night.allows(at(27, 1)))   // Saturday's
        assertFalse(night.allows(at(27, 12)))
    }

    @Test fun ringsOnceOrEveryTime() {
        val now = at(27, 12)
        val millis = now.toInstant().toEpochMilli()
        assertTrue(Triggers.due(item(home), null, now))
        assertFalse(Triggers.due(item(home), millis - 86_400_000, now))
        val every = item(home.copy(every = true))
        assertTrue(Triggers.due(every, millis - 86_400_000, now))
        assertFalse(Triggers.due(every, millis - 60_000, now))   // still the same time
        assertFalse(Triggers.due(item(home), null, at(26, 23)))   // not before its date
        assertFalse(Triggers.due(every.copy(description = Done.with(every.description, every.begin, true)), null, now))
    }

    @Test fun saysWhatItWaitsFor() {
        assertEquals("When I arrive at Home", home.label)
        assertEquals("When I leave Home · Mon–Fri · 08:00–20:00 · every time",
            home.copy(kind = TriggerKind.LEAVE, days = Trigger.WORKDAYS, from = LocalTime.of(8, 0), to = LocalTime.of(20, 0), every = true).label)
    }
}
