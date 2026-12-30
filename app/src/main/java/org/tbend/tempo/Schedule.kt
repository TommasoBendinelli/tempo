package org.tbend.tempo

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/*
 * The Schedule tab (21 Dec 2026: "a new tab that is exactly as in Google, with the different things"): the days down
 * the left, each entry a card in its calendar's colour, a picture on the ones about a birthday, Christmas, holidays,
 * a trip, a meal…, the months and weeks as headings, and a line where now is. The pictures are Tempo's own drawings.
 */

/** One line of the Schedule. [firstOfDay]: the line that shows the date on the left. */
sealed class Slot {
    data class Month(val month: YearMonth) : Slot()
    data class Week(val first: LocalDate, val last: LocalDate) : Slot()
    data class Card(val item: Item, val day: LocalDate, val firstOfDay: Boolean, val part: String?, val scene: Scene?) : Slot()
    data class Now(val day: LocalDate, val firstOfDay: Boolean) : Slot()
}

/** The pictures: an entry gets one when a word of its title is about it (English, Italian, German, French). */
enum class Scene(private vararg val words: String) {
    BIRTHDAY("birthday", "bday", "b-day", "compleanno", "geburtstag", "geburi", "anniversaire", "cumpleaños", "🎂"),
    CHRISTMAS("christmas", "xmas", "natale", "weihnacht", "noël", "noel", "🎄", "🎅"),
    PARTY("party", "festa", "fest", "silvester", "capodanno", "new year", "wedding", "matrimonio", "hochzeit", "🎉", "🥳"),
    HOLIDAY("holiday", "vacation", "vacanza", "vacanze", "ferie", "ferien", "urlaub", "beach", "spiaggia", "🏖"),
    TRAVEL("flight", "flug", "volo", "airport", "aeroporto", "flughafen", "train", "zug", "treno", "trip", "travel",
        "reise", "viaggio", "✈"),
    FOOD("lunch", "dinner", "brunch", "breakfast", "pranzo", "cena", "colazione", "mittagessen", "abendessen", "znacht",
        "zmittag", "restaurant", "ristorante", "aperitivo", "apero", "apéro", "🍽"),
    MEETING("interview", "meeting", "colloquio", "riunione", "sitzung", "besprechung", "workshop", "seminar", "review",
        "standup", "stand-up"),
    SPORT("gym", "fitness", "run", "running", "yoga", "pilates", "tennis", "football", "calcio", "palestra", "training",
        "swim", "swimming", "nuoto", "schwimmen", "padel", "climbing", "boulder", "bouldern", "workout", "crossfit"),
    MOUNTAINS("ski", "skiing", "sci", "hike", "hiking", "wandern", "wanderung", "escursione", "montagna", "berg",
        "snowboard", "🏔", "⛷"),
    DOCTOR("doctor", "dottore", "medico", "arzt", "ärztin", "dentist", "dentista", "zahnarzt", "physio", "fisioterapia",
        "hospital", "ospedale", "spital", "checkup", "check-up"),
    MUSIC("concert", "konzert", "concerto", "opera", "oper", "theater", "theatre", "teatro", "cinema", "kino", "movie",
        "film", "🎵", "🎶"),

    // The month headings' pictures, by season (no words).
    WINTER, SPRING, SUMMER, AUTUMN;

    private fun matches(lower: String, words: List<String>): Boolean = this.words.any { k ->
        when {
            k.any { !it.isLetter() && it != '-' } -> lower.contains(k)
            k.length >= 6 -> words.any { it.startsWith(k) }
            else -> words.any { it == k || it == k + "s" }
        }
    }

    companion object {
        fun of(title: String): Scene? {
            val lower = title.lowercase(Locale.ROOT)
            val words = lower.split(Regex("[^\\p{L}\\-]+")).filter(String::isNotEmpty)
            return entries.firstOrNull { it.words.isNotEmpty() && it.matches(lower, words) }
        }

        fun season(month: YearMonth): Scene = when (month.monthValue) {
            12, 1, 2 -> WINTER
            3, 4, 5 -> SPRING
            6, 7, 8 -> SUMMER
            else -> AUTUMN
        }
    }
}

object Schedule {
    /** From [from] to [to]: a heading for each month and week, and every day that has entries (today always). On
     *  today, the line for [now] goes before the first timed entry that has not ended. */
    fun slots(items: List<Item>, from: LocalDate, to: LocalDate, today: LocalDate, now: Long, zone: ZoneId,
              firstDayOfWeek: DayOfWeek): List<Slot> {
        val days = Days.byDay(items, from, to, zone).toMap()
        return buildList {
            var day = from
            while (!day.isAfter(to)) {
                if (day == from || day.dayOfMonth == 1) add(Slot.Month(YearMonth.from(day)))
                if (day == from || day.dayOfWeek == firstDayOfWeek) {
                    val first = day.with(TemporalAdjusters.previousOrSame(firstDayOfWeek))
                    add(Slot.Week(first, first.plusDays(6)))
                }
                val list = days[day].orEmpty()
                val nowAt = if (day == today) list.indexOfFirst { !it.allDay && maxOf(it.end, it.begin) > now }
                    .let { if (it < 0) list.size else it } else -1
                var first = true
                list.forEachIndexed { i, item ->
                    if (i == nowAt) { add(Slot.Now(day, first)); first = false }
                    add(card(item, day, first, zone))
                    first = false
                }
                if (nowAt == list.size) add(Slot.Now(day, first))
                day = day.plusDays(1)
            }
        }
    }

    private fun card(item: Item, day: LocalDate, first: Boolean, zone: ZoneId): Slot.Card {
        val start = Days.firstDay(item, zone)
        val end = Days.lastDay(item, zone)
        val part = if (item.allDay && end != start)
            "Day ${ChronoUnit.DAYS.between(start, day) + 1}/${ChronoUnit.DAYS.between(start, end) + 1}" else null
        val scene = if (item.kind == Kind.EVENT && day == start) Scene.of(item.shownTitle) else null
        return Slot.Card(item, day, first, part, scene)
    }

    /** The line the Schedule opens at: today's first. */
    fun todayIndex(slots: List<Slot>, today: LocalDate): Int = slots.indexOfFirst {
        (it is Slot.Card && it.day == today) || (it is Slot.Now && it.day == today)
    }.coerceAtLeast(0)

    /** The day a line belongs to, for the month in the title while scrolling. */
    fun dayOf(slot: Slot): LocalDate = when (slot) {
        is Slot.Month -> slot.month.atDay(1)
        is Slot.Week -> slot.first
        is Slot.Card -> slot.day
        is Slot.Now -> slot.day
    }

    private val dayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

    /** "21 – 27 Dec", or "28 Dec – 3 Jan" across two months. */
    fun weekLabel(first: LocalDate, last: LocalDate): String =
        if (first.month == last.month) "${first.dayOfMonth} – ${dayMonth.format(last)}"
        else "${dayMonth.format(first)} – ${dayMonth.format(last)}"
}
