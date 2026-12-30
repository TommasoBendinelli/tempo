package org.tbend.tempo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

class ScheduleTest {
    private val zurich = ZoneId.of("Europe/Zurich")
    private fun at(day: String, time: String) = LocalDate.parse(day).atTime(LocalTime.parse(time)).atZone(zurich).toInstant().toEpochMilli()
    private fun utc(day: String) = LocalDate.parse(day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private fun item(title: String, begin: Long, end: Long, allDay: Boolean = false) =
        Item(title.hashCode().toLong(), 1, title, begin, end, allDay, 0, Kind.EVENT, null, "", "", "Main", true)

    @Test
    fun picturesComeFromTheTitle() {
        assertEquals(Scene.BIRTHDAY, Scene.of("✨Birthday Dad"))
        assertEquals(Scene.CHRISTMAS, Scene.of("Christmas Lunch 🎄"))
        assertEquals(Scene.CHRISTMAS, Scene.of("Lari per natale ✨🎁"))
        assertEquals(Scene.HOLIDAY, Scene.of("TL:.HOLIDAYS"))
        assertEquals(Scene.MEETING, Scene.of("Interview: R&D Industrial Inspection: Felix"))
        assertEquals(Scene.TRAVEL, Scene.of("Train to Milan"))
        assertEquals(Scene.SPORT, Scene.of("Training"))
        assertEquals(Scene.FOOD, Scene.of("Cena da Marco"))
        assertEquals(Scene.MOUNTAINS, Scene.of("Ski weekend"))
        assertNull(Scene.of("D2"))
        assertNull(Scene.of("Call the bank"))
        assertNull(Scene.of("Diss korrigieren und ad Hottiger!"))
        assertNull(Scene.of("Adventure park"))
        assertNull(Scene.of("Operation plan"))
    }

    @Test
    fun theScheduleHasMonthsWeeksDaysAndNow() {
        val d2 = item("D2", utc("2026-12-21"), utc("2026-12-22"), allDay = true)
        val interview = item("Interview", at("2026-12-21", "09:00"), at("2026-12-21", "15:00"))
        val lari = item("Lari per natale", utc("2026-12-21"), utc("2026-12-28"), allDay = true)
        val dinner = item("Dinner", at("2026-12-21", "19:00"), at("2026-12-21", "21:00"))
        val slots = Schedule.slots(listOf(interview, d2, lari, dinner), LocalDate.parse("2026-12-21"), LocalDate.parse("2027-01-04"),
            LocalDate.parse("2026-12-21"), at("2026-12-21", "11:15"), zurich, DayOfWeek.MONDAY)

        assertEquals(Slot.Month(YearMonth.of(2026, 12)), slots[0])
        assertEquals(Slot.Week(LocalDate.parse("2026-12-21"), LocalDate.parse("2026-12-27")), slots[1])
        // Today: the all-day ones, then now (the interview has not ended), then the timed ones; the date on the first.
        val today = slots.filter { Schedule.dayOf(it) == LocalDate.parse("2026-12-21") && (it is Slot.Card || it is Slot.Now) }
        assertEquals(listOf("D2", "Lari per natale", "now", "Interview", "Dinner"),
            today.map { if (it is Slot.Card) it.item.title else "now" })
        assertEquals(listOf(true, false, false, false, false), today.map { (it as? Slot.Card)?.firstOfDay ?: (it as Slot.Now).firstOfDay })
        // A long all-day entry is on each of its days, counted, with its picture on the first only.
        val lariDays = slots.filterIsInstance<Slot.Card>().filter { it.item == lari }
        assertEquals(7, lariDays.size)
        assertEquals("Day 1/7", lariDays.first().part)
        assertEquals("Day 3/7", lariDays[2].part)
        assertEquals(Scene.CHRISTMAS, lariDays.first().scene)
        assertNull(lariDays[1].scene)
        // January's heading comes on the 1st, inside the week of 28 Dec.
        val january = slots.indexOf(Slot.Month(YearMonth.of(2027, 1)))
        val week = slots.indexOf(Slot.Week(LocalDate.parse("2026-12-28"), LocalDate.parse("2027-01-03")))
        assertTrue(week in 0 until january)
        assertEquals("28 Dec – 3 Jan", Schedule.weekLabel(LocalDate.parse("2026-12-28"), LocalDate.parse("2027-01-03")))
        assertEquals("21 – 27 Dec", Schedule.weekLabel(LocalDate.parse("2026-12-21"), LocalDate.parse("2026-12-27")))
        assertEquals(slots.indexOfFirst { it is Slot.Card && it.item == d2 }, Schedule.todayIndex(slots, LocalDate.parse("2026-12-21")))
    }

    @Test
    fun anEmptyTodayStillShowsNow() {
        val slots = Schedule.slots(emptyList(), LocalDate.parse("2026-12-21"), LocalDate.parse("2026-12-23"),
            LocalDate.parse("2026-12-22"), at("2026-12-22", "08:00"), zurich, DayOfWeek.MONDAY)
        assertEquals(Slot.Now(LocalDate.parse("2026-12-22"), true), slots.last())
        assertEquals(slots.size - 1, Schedule.todayIndex(slots, LocalDate.parse("2026-12-22")))
    }
}
