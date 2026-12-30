package org.tbend.tempo

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** A single reminder keeps its local clock time across midnight, including daylight saving changes. */
object ReminderDates {
    val firstDay: LocalDate = LocalDate.of(2026, 12, 24)

    fun canMove(item: Item): Boolean = item.kind == Kind.REMINDER && item.writable && !item.done &&
        item.seriesId == null && !item.repeating && item.trigger == null

    fun due(item: Item, since: LocalDate, today: LocalDate, zone: ZoneId): Boolean {
        if (!canMove(item)) return false
        val day = Days.firstDay(item, zone)
        return day >= maxOf(firstDay, since) && Days.lastDay(item, zone) < today
    }

    fun move(item: Item, day: LocalDate, zone: ZoneId, time: LocalTime? = null): Item {
        require(canMove(item))
        val clock = if (item.allDay) ZoneOffset.UTC else zone
        val original = Instant.ofEpochMilli(item.begin).atZone(clock)
        val newStart = if (item.allDay) day.atStartOfDay(clock)
            else day.atTime(time ?: original.toLocalTime()).atZone(clock)
        val start = newStart.toInstant().toEpochMilli()
        return item.copy(begin = start, end = start + (item.end - item.begin).coerceAtLeast(0))
    }
}
