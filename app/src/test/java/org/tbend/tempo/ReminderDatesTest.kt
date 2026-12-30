package org.tbend.tempo

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

class ReminderDatesTest {
    private val zone = ZoneId.of("Europe/Zurich")
    private val start = LocalDate.of(2026, 12, 24)
    private val today = start.plusDays(1)
    private fun reminder(date: LocalDate): Item {
        val at = date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        return Item(42, 1, "A", at, at, false, 0, Kind.REMINDER, null, "", "Reminder from Thoughts", "Local", true)
    }

    @Test fun movesOnlyWhenTheDayHasEnded() {
        val original = reminder(start)
        assertTrue(ReminderDates.due(original, start, today, zone))
        assertFalse(ReminderDates.due(reminder(start.minusDays(6)), start.minusDays(10), today, zone))
        assertFalse(ReminderDates.due(reminder(today), start, today, zone))
        assertFalse(ReminderDates.due(reminder(today.plusDays(1)), start, today, zone))
        val carried = ReminderDates.move(original, today, zone)
        assertEquals(reminder(today), carried)
        assertFalse(ReminderDates.due(carried, start, today, zone))
        assertTrue(ReminderDates.due(carried, today, today.plusDays(1), zone))
    }

    @Test fun keepsCompletedEntriesEventsAndSeriesIntact() {
        val item = reminder(start)
        val skipped = listOf(item.copy(description = Done.with(item.description, item.begin, true)),
            item.copy(kind = Kind.EVENT), item.copy(kind = Kind.TODO), item.copy(writable = false),
            item.copy(rrule = "FREQ=DAILY"), item.copy(seriesId = 3L))
        skipped.forEach { assertFalse(ReminderDates.due(it, start, today, zone)) }
    }

    @Test fun catchUpRespectsStartOfEnabledPeriod() {
        val later = today.plusDays(6)
        assertTrue(ReminderDates.due(reminder(start), start, later, zone))
        assertFalse(ReminderDates.due(reminder(start), today, later, zone))
        assertEquals(reminder(later), ReminderDates.move(reminder(start), later, zone))
    }

    @Test fun preservesWallClockTimeAcrossShortAndLongDays() {
        for (date in listOf(LocalDate.of(2027, 3, 27), LocalDate.of(2027, 10, 30))) {
            val next = date.plusDays(1)
            assertEquals(reminder(next), ReminderDates.move(reminder(date), next, zone))
        }
    }

    @Test fun customTimeAndUndoKeepLengthAndIdentity() {
        val source = reminder(today)
        val original = source.copy(end = source.begin + 3600000L)
        val newDay = today.plusDays(7)
        val moved = ReminderDates.move(original, newDay, zone, LocalTime.of(8, 45))
        assertEquals("08:45", Days.time(moved.begin, zone))
        assertEquals(newDay, Days.firstDay(moved, zone))
        assertEquals(original, ReminderDates.move(moved, today, zone, LocalTime.NOON))
    }

    @Test fun allDayRemindersKeepUtcMidnights() {
        val startUtc = start.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val original = reminder(start).copy(begin = startUtc, end = startUtc + 86400000L, allDay = true)
        val moved = ReminderDates.move(original, today, ZoneId.of("America/Los_Angeles"))
        assertEquals(original.end, moved.begin)
        assertEquals(86400000L, moved.end - moved.begin)
    }
}
