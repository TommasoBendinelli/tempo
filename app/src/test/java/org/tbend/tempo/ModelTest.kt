package org.tbend.tempo

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class ModelTest {
    private val zurich = ZoneId.of("Europe/Zurich")

    private fun item(begin: Long, end: Long, allDay: Boolean = false, kind: Kind = Kind.EVENT, title: String = "x", rrule: String? = null) =
        Item(1, 1, title, begin, end, allDay, 0, kind, rrule, "", "", "Main", true)

    private fun at(day: String, time: String) = LocalDate.parse(day).atTime(java.time.LocalTime.parse(time)).atZone(zurich).toInstant().toEpochMilli()
    private fun utc(day: String) = LocalDate.parse(day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    @Test
    fun anAllDayEntryIsOnItsUtcDayWhateverTheZone() {
        val birthday = item(utc("2026-12-24"), utc("2026-12-25"), allDay = true)
        assertEquals(LocalDate.parse("2026-12-24"), Days.firstDay(birthday, zurich))
        assertEquals(LocalDate.parse("2026-12-24"), Days.lastDay(birthday, ZoneId.of("America/Los_Angeles")))
    }

    @Test
    fun aLongEventIsOnEachOfItsDays() {
        val trip = item(at("2026-12-20", "18:00"), at("2026-12-22", "10:00"))
        val days = Days.byDay(listOf(trip), LocalDate.parse("2026-12-19"), LocalDate.parse("2026-12-31"), zurich)
        assertEquals(listOf("2026-12-20", "2026-12-21", "2026-12-22").map(LocalDate::parse), days.map { it.first })
        assertEquals("From 18:00", Days.timeLabel(trip, LocalDate.parse("2026-12-20"), zurich))
        assertEquals("All day", Days.timeLabel(trip, LocalDate.parse("2026-12-21"), zurich))
        assertEquals("Until 10:00", Days.timeLabel(trip, LocalDate.parse("2026-12-22"), zurich))
    }

    @Test
    fun anEventEndingAtMidnightIsOnOneDay() {
        val evening = item(at("2026-12-20", "20:00"), at("2026-12-21", "00:00"))
        assertEquals(LocalDate.parse("2026-12-20"), Days.lastDay(evening, zurich))
        assertEquals("20:00–00:00", Days.timeLabel(evening, LocalDate.parse("2026-12-20"), zurich))
    }

    @Test
    fun allDayEntriesComeFirstThenByTime() {
        val late = item(at("2026-12-20", "18:00"), at("2026-12-20", "19:00"), title = "late")
        val early = item(at("2026-12-20", "08:00"), at("2026-12-20", "09:00"), title = "early")
        val holiday = item(utc("2026-12-20"), utc("2026-12-21"), allDay = true, title = "holiday")
        val day = Days.byDay(listOf(late, early, holiday), LocalDate.parse("2026-12-20"), LocalDate.parse("2026-12-20"), zurich)
        assertEquals(listOf("holiday", "early", "late"), day.single().second.map { it.title })
    }

    @Test
    fun aReminderShowsOnlyItsTime() {
        val reminder = item(at("2026-12-20", "07:30"), at("2026-12-20", "07:30"), kind = Kind.REMINDER)
        assertEquals("07:30", Days.timeLabel(reminder, LocalDate.parse("2026-12-20"), zurich))
    }

    @Test
    fun kindsAreRecognised() {
        assertEquals(Kind.TODO, Kinds.of("To-do from Thoughts: …\n\nthoughts-todo:abc", 3, 3))
        assertEquals(Kind.REMINDER, Kinds.of("", 3, 3))
        assertEquals(Kind.REMINDER, Kinds.of("Reminder from Thoughts", 1, 3))
        assertEquals(Kind.REMINDER, Kinds.of("Reminder from Tempo\n\nbring the key", 1, null))
        assertEquals(Kind.EVENT, Kinds.of("Dinner", 1, 3))
    }

    @Test
    fun repeatsRoundTrip() {
        val friday = LocalDate.parse("2026-12-18")
        for (repeat in Repeat.choices) assertEquals(repeat, Repeat.of(repeat.rrule(friday)))
        assertEquals("FREQ=WEEKLY;BYDAY=FR", Repeat.WEEKLY.rrule(friday))
        assertEquals(Repeat.OTHER, Repeat.of("FREQ=WEEKLY;INTERVAL=2;BYDAY=FR"))
        assertEquals(Repeat.OTHER, Repeat.of("FREQ=DAILY;UNTIL=20270101T000000Z"))
        assertEquals(Repeat.WEEKLY, Repeat.of("FREQ=WEEKLY;WKST=MO;BYDAY=TU"))
    }

    @Test
    fun theNoteLeavesOutTheMarkers() {
        val todo = item(0, 0, kind = Kind.TODO, title = "☐ Call Anna").copy(
            description = "To-do from Thoughts: finish or change it there, and this entry follows.\n\nthoughts-todo:42")
        assertEquals("Call Anna", todo.shownTitle)
        assertEquals("", todo.note)
        assertEquals("bring the key", item(0, 0).copy(description = "Reminder from Tempo\n\nbring the key").note)
    }

    @Test
    fun alertLabels() {
        assertEquals("No alert", Alerts.label(null))
        assertEquals("At the time", Alerts.label(0))
        assertEquals("10 min before", Alerts.label(10))
        assertEquals("2 hours before", Alerts.label(120))
        assertEquals("1 day before", Alerts.label(1440))
    }

    @Test
    fun durations() {
        assertEquals("PT0S", CalendarStore.duration(0, false))
        assertEquals("PT3600S", CalendarStore.duration(3_600_000, false))
        assertEquals("P2D", CalendarStore.duration(2 * 86_400_000L, true))
    }

    @Test
    fun exdates() {
        val first = CalendarStore.withExdate(null, at("2026-12-21", "08:00"), false)
        assertEquals("20261221T070000Z", first)
        assertEquals("20261221T070000Z,20261222T070000Z", CalendarStore.withExdate(first, at("2026-12-22", "08:00"), false))
        assertEquals("20261224", CalendarStore.withExdate("", utc("2026-12-24"), true))
    }

    @Test
    fun weekdaysStartOnAWeekday() {
        assertEquals(2L, Repeat.firstDayShift(Repeat.WEEKDAYS, LocalDate.parse("2026-12-19")))
        assertEquals(1L, Repeat.firstDayShift(Repeat.WEEKDAYS, LocalDate.parse("2026-12-20")))
        assertEquals(0L, Repeat.firstDayShift(Repeat.WEEKDAYS, LocalDate.parse("2026-12-21")))
        assertEquals(0L, Repeat.firstDayShift(Repeat.DAILY, LocalDate.parse("2026-12-19")))
    }

    @Test
    fun oncePerRepeatKeepsEarliestOccurrenceOfEachSeries() {
        val w1 = item(at("2027-01-02", "08:00"), at("2027-01-02", "08:00"), kind = Kind.REMINDER, title = "Laundry", rrule = "FREQ=WEEKLY")
            .copy(eventId = 10, seriesId = 10)
        val w2 = w1.copy(begin = at("2027-01-09", "08:00"), end = at("2027-01-09", "08:00"))
        val exception = w1.copy(eventId = 99, seriesId = 10, begin = at("2027-01-16", "09:00"), end = at("2027-01-16", "09:00"), rrule = null)
        val otherSeries = w1.copy(eventId = 20, seriesId = 20, begin = at("2027-01-03", "08:00"), end = at("2027-01-03", "08:00"), title = "Other")
        val oneOff1 = item(at("2026-12-26", "18:00"), at("2026-12-26", "18:00"), kind = Kind.REMINDER, title = "One").copy(eventId = 1)
        val oneOff2 = item(at("2026-12-27", "18:00"), at("2026-12-27", "18:00"), kind = Kind.REMINDER, title = "Two").copy(eventId = 2)
        val result = Days.oncePerRepeat(listOf(w2, exception, otherSeries, oneOff2, w1, oneOff1))
        assertEquals(listOf(1L, 2L, 10L, 20L), result.map { it.eventId })
        assertEquals(at("2027-01-02", "08:00"), result.single { it.eventId == 10L }.begin)
    }

    @Test
    fun oncePerRepeatDistinguishesCalendars() {
        val cal1 = item(at("2027-01-02", "08:00"), at("2027-01-02", "08:00"), kind = Kind.REMINDER, rrule = "FREQ=WEEKLY")
            .copy(eventId = 10, calendarId = 1, seriesId = 10)
        val cal2 = cal1.copy(calendarId = 2, begin = at("2027-01-03", "08:00"), end = at("2027-01-03", "08:00"))
        assertEquals(listOf(1L, 2L), Days.oncePerRepeat(listOf(cal2, cal1)).map { it.calendarId })
    }
}
