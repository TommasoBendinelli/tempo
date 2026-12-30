package org.tbend.tempo

import java.text.Normalizer
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

/**
 * When the user meets someone, as far as the calendar tells ([TriggerKind.MEET]; user, 27 Dec 2026: "smart enough,
 * like when I meet Elio"). An entry counts when its title, its `With:` line or its guests name the person. In another
 * person's calendar the entry must name the user too: that person may meet them alone.
 */
object Meetings {
    const val BEFORE_MILLIS = 60 * 60_000L
    /** A ring this late still helps; later the meeting is probably over. */
    private const val LATE_MILLIS = 30 * 60_000L
    private val ALL_DAY_AT = LocalTime.of(9, 0)
    private val WORD = Regex("[\\p{L}\\p{N}]+")

    /** A ring for [event]: an hour [before] (there may be something to take along), then as it starts. */
    data class Ring(val event: Item, val at: Long, val starts: Long, val before: Boolean) {
        val key: String get() = "${event.key}:${if (before) "before" else "start"}"
    }

    fun words(text: String): Set<String> =
        WORD.findAll(Normalizer.normalize(text, Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT))
            .map { it.value }.toSet()

    /** [guests]: the names and addresses of the entry's guests; [mine]: the calendars that are the user's own. */
    fun names(event: Item, person: String, guests: String, mine: Set<Long>, me: Set<String>): Boolean {
        val wanted = words(person)
        if (wanted.isEmpty() || event.kind != Kind.EVENT) return false
        val said = words(event.title + " " + event.withPerson?.let { it.name + " " + it.email.orEmpty() }.orEmpty())
        val found = said.containsAll(wanted) || guests.lines().any { words(it).containsAll(wanted) }
        return found && (event.calendarId in mine || (said + words(guests)).any { it in me })
    }

    /** The rings for [events] that are still of use at [now], the earliest first. */
    fun rings(events: List<Item>, now: Long, zone: ZoneId): List<Ring> = events.flatMap { event ->
        if (event.allDay) {
            val at = Days.firstDay(event, zone).atTime(ALL_DAY_AT).atZone(zone).toInstant().toEpochMilli()
            listOf(Ring(event, at, at, before = false))
        } else listOf(Ring(event, event.begin - BEFORE_MILLIS, event.begin, before = true), Ring(event, event.begin, event.begin, before = false))
    }.filter { if (it.before) now < it.starts else now < it.starts + LATE_MILLIS }.sortedBy { it.at }

    /** "Elio dinner · 19:00" */
    fun text(ring: Ring, zone: ZoneId): String =
        ring.event.shownTitle + if (ring.event.allDay) "" else " · " + Days.time(Instant.ofEpochMilli(ring.starts).toEpochMilli(), zone)
}
