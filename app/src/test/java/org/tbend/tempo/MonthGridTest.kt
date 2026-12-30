package org.tbend.tempo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

class MonthGridTest {
    private val zurich = ZoneId.of("Europe/Zurich")
    private val december = YearMonth.of(2026, 12)

    private fun allDay(title: String, first: String, last: String = first) = Item(1, 1, title,
        LocalDate.parse(first).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        LocalDate.parse(last).plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        true, 0, Kind.EVENT, null, "", "", "Main", true)

    private fun timed(title: String, from: String, to: String) = Item(1, 1, title,
        LocalDateTime.parse(from).atZone(zurich).toInstant().toEpochMilli(),
        LocalDateTime.parse(to).atZone(zurich).toInstant().toEpochMilli(),
        false, 0, Kind.EVENT, null, "", "", "Main", true)

    private fun grid(vararg items: Item) = MonthGrid.of(december, items.toList(), zurich, DayOfWeek.MONDAY)
    private fun MonthGrid.Week.places() = chips.associate { it.item.title to Triple(it.first, it.last, it.lane) }

    @Test
    fun theGridIsSixWeeksFromTheWeekOfThe1st() {
        assertEquals(LocalDate.parse("2026-11-30"), MonthGrid.start(december, DayOfWeek.MONDAY))
        assertEquals(LocalDate.parse("2027-01-10"), MonthGrid.end(december, DayOfWeek.MONDAY))
        assertEquals(LocalDate.parse("2026-11-29"), MonthGrid.start(december, DayOfWeek.SUNDAY))
        assertEquals(6, grid().weeks.size)
    }

    @Test
    fun aLongEntryIsOneBarInEachOfItsWeeks() {
        val weeks = grid(allDay("Ferien", "2026-11-28", "2026-12-08")).weeks
        assertEquals(Triple(0, 6, 0), weeks[0].places()["Ferien"])
        assertEquals(Triple(0, 1, 0), weeks[1].places()["Ferien"])
        assertTrue(weeks[2].chips.isEmpty())
    }

    @Test
    fun barsComeFirstAndSingleEntriesFillTheFreeRows() {
        val places = grid(
            timed("early", "2026-12-14T08:00", "2026-12-14T09:00"),
            allDay("Sara", "2026-12-17", "2026-12-18"),
            timed("friday", "2026-12-18T08:00", "2026-12-18T09:00"),
            allDay("OP1", "2026-12-14", "2026-12-18"),
            timed("saturday", "2026-12-19T08:00", "2026-12-19T09:00"),
        ).weeks[2].places()
        assertEquals(Triple(0, 4, 0), places["OP1"])
        assertEquals(Triple(3, 4, 1), places["Sara"])
        assertEquals(Triple(0, 0, 1), places["early"])
        assertEquals(Triple(4, 4, 2), places["friday"])
        assertEquals(Triple(5, 5, 0), places["saturday"])
    }

    @Test
    fun anEveningPastMidnightStaysOnItsDay() {
        val places = grid(timed("party", "2026-12-19T20:00", "2026-12-20T02:00"), timed("trip", "2026-12-15T18:00", "2026-12-17T10:00")).weeks[2].places()
        assertEquals(Triple(5, 5, 0), places["party"])
        assertEquals(Triple(1, 3, 0), places["trip"])
    }

    @Test
    fun aFullDayShowsMoreInItsLastRow() {
        val day = (1..4).map { timed("e$it", "2026-12-14T0$it:00", "2026-12-14T0$it:30") }
        val week = grid(*day.toTypedArray(), timed("other", "2026-12-15T08:00", "2026-12-15T09:00")).weeks[2]
        val (all, none) = week.fit(4)
        assertEquals(5, all.size)
        assertTrue(none.isEmpty())
        val (some, more) = week.fit(3)
        assertEquals(setOf("e1", "e2", "other"), some.map { it.item.title }.toSet())
        assertEquals(setOf(0), more)
    }

    @Test
    fun aBarInTheLastRowOfAFullDayIsCountedOnAllItsDays() {
        val week = grid(
            allDay("long", "2026-12-14", "2026-12-18"),
            allDay("short", "2026-12-14", "2026-12-15"),
            timed("one", "2026-12-14T08:00", "2026-12-14T09:00"),
        ).weeks[2]
        val (shown, more) = week.fit(2)
        assertEquals(listOf("long"), shown.map { it.item.title })
        assertEquals(setOf(0, 1), more)
    }
}
