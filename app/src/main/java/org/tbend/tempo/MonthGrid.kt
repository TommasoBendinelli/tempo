package org.tbend.tempo

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** A month as Google Calendar lays it out: six weeks, each entry a chip in a lane, one over several days a single bar. */
class MonthGrid(val month: YearMonth, val start: LocalDate, val weeks: List<Week>) {
    /** [item] on the columns [first] to [last] of a week (0 to 6), [lane] rows below the day numbers. */
    data class Chip(val item: Item, val first: Int, val last: Int, val lane: Int)

    data class Week(val chips: List<Chip>) {
        /**
         * The chips that fit in [lanes] rows, and the columns that hold more: those show "•••" in the last row.
         * A bar that would run through a "•••" is left out of that row as a whole.
         */
        fun fit(lanes: Int): Pair<List<Chip>, Set<Int>> {
            val more = chips.filter { it.lane >= lanes }.flatMap { it.first..it.last }.toMutableSet()
            if (more.isEmpty()) return chips to emptySet()
            val last = lanes - 1
            val dropped = chips.filter { chip -> chip.lane == last && (chip.first..chip.last).any { it in more } }.toSet()
            dropped.forEach { more += it.first..it.last }
            return chips.filter { it.lane < lanes && it !in dropped } to more
        }
    }

    companion object {
        const val WEEKS = 6
        private const val DAY_MILLIS = 86_400_000L

        /** The first day the grid shows (the start of the week holding the 1st). */
        fun start(month: YearMonth, firstDay: DayOfWeek): LocalDate =
            month.atDay(1).with(TemporalAdjusters.previousOrSame(firstDay))

        fun end(month: YearMonth, firstDay: DayOfWeek): LocalDate = start(month, firstDay).plusDays(WEEKS * 7 - 1L)

        fun of(month: YearMonth, items: List<Item>, zone: ZoneId, firstDay: DayOfWeek): MonthGrid {
            val start = start(month, firstDay)
            val spans = items.map { Span(it, Days.firstDay(it, zone), lastShown(it, zone)) }
                .filter { !it.last.isBefore(start) && it.first.isBefore(start.plusDays(WEEKS * 7L)) }
                // Bars first, the longer ones on top, so a week reads the same on each of its days.
                .sortedWith(compareBy<Span>({ it.first == it.last }, { if (it.first == it.last) 0L else it.first.toEpochDay() },
                    { -ChronoUnit.DAYS.between(it.first, it.last) }).thenBy(Days.order()) { it.item })
            return MonthGrid(month, start, (0L until WEEKS).map { week(start.plusWeeks(it), spans) })
        }

        private class Span(val item: Item, val first: LocalDate, val last: LocalDate)

        /** An evening that ends after midnight stays on the day it starts. */
        private fun lastShown(item: Item, zone: ZoneId): LocalDate =
            if (!item.allDay && item.end - item.begin < DAY_MILLIS) Days.firstDay(item, zone) else Days.lastDay(item, zone)

        private fun week(monday: LocalDate, spans: List<Span>): Week {
            val sunday = monday.plusDays(6)
            val taken = mutableListOf<BooleanArray>()
            return Week(spans.filter { !it.last.isBefore(monday) && !it.first.isAfter(sunday) }.map { span ->
                val first = ChronoUnit.DAYS.between(monday, maxOf(span.first, monday)).toInt()
                val last = ChronoUnit.DAYS.between(monday, minOf(span.last, sunday)).toInt()
                var lane = taken.indexOfFirst { row -> (first..last).none { row[it] } }
                if (lane < 0) { lane = taken.size; taken += BooleanArray(7) }
                for (column in first..last) taken[lane][column] = true
                Chip(span.item, first, last, lane)
            })
        }
    }
}
