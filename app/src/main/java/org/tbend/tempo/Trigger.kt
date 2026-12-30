package org.tbend.tempo

import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

enum class TriggerKind(val word: String) { ARRIVE("arrive"), LEAVE("leave"), CONNECT("connect"), MEET("meet"), SHOP("shop"), SOMEDAY("someday"), COMPUTER("computer") }

/**
 * What a reminder waits for instead of a time (user, 27 Dec 2026: "a reminder with conditional constraints, i.e.
 * when they should be reminded"): arriving at or leaving a place, a Bluetooth device such as the car connecting, or
 * meeting someone the calendar names ([Meetings]), or being at any shop of a chain or kind ([Shops]),
 * maybe only on some days and between some hours. It is one line of the entry's description, so the calendar keeps it:
 * `When in Tempo: arrive; Home; 47.38,8.55; MO,TU; 18:00-22:00; every`.
 */
data class Trigger(
    val kind: TriggerKind,
    /** The place or device as shown: "Home". */
    val name: String,
    /** "latitude,longitude", the Bluetooth addresses, any of which counts, the person's name, or the chains and kinds of shop: "coop,migros". */
    val target: String,
    /** Only on these days; empty: any day. */
    val days: Set<DayOfWeek> = emptySet(),
    /** Only from [from] until [to] (over midnight when [to] is earlier); null: any time. */
    val from: LocalTime? = null,
    val to: LocalTime? = null,
    /** Rings every time it happens until ticked Done; otherwise only the next time. */
    val every: Boolean = false,
) {
    /**
     * Whether crossing the edge of its place, inwards or outwards, is what it waits for. Google Play Services forgets on which side
     * the phone was when it restarts, and then tells of leaving a place the phone was never at (seen in practice): only a real crossing counts.
     */
    fun crossed(entered: Boolean, wasInside: Boolean): Boolean = entered != wasInside && (if (kind == TriggerKind.LEAVE) !entered else entered)
    /** Waits for nothing: a to-do, shown under "No date" and never ringing. */
    val isBacklog: Boolean get() = kind == TriggerKind.SOMEDAY
    val isPlace: Boolean get() = kind == TriggerKind.ARRIVE || kind == TriggerKind.LEAVE
    /** Google Play Services watches places for it, so Tempo needs the position. */
    val watchesPlaces: Boolean get() = isPlace || kind == TriggerKind.SHOP
    val terms: List<String> get() = target.split(',').map(String::trim).filter(String::isNotEmpty)
    val latitude: Double get() = target.substringBefore(',').toDouble()
    val longitude: Double get() = target.substringAfter(',').toDouble()
    val addresses: List<String> get() = target.split(',').map { it.trim().uppercase(Locale.ROOT) }

    val whenLabel: String get() = when (kind) {
        TriggerKind.ARRIVE -> "When I arrive at $name"
        TriggerKind.LEAVE -> "When I leave $name"
        TriggerKind.CONNECT -> "When $name connects"
        TriggerKind.MEET -> "When I meet $name"
        TriggerKind.SHOP -> "When I’m at $name"
        TriggerKind.SOMEDAY -> "No date"
        TriggerKind.COMPUTER -> "When I’m at my computer"
    }

    val daysLabel: String get() = when {
        days.isEmpty() || days.size == 7 -> "Any day"
        days == WORKDAYS -> "Mon–Fri"
        days == SHOPPING_DAYS -> "Mon–Sat"
        else -> days.sorted().joinToString(", ") { it.getDisplayName(TextStyle.SHORT, Locale.ENGLISH) }
    }

    val hoursLabel: String get() = if (from == null || to == null) "Any time" else "$from–$to"

    val ringsLabel: String get() = if (every) "Every time, until it’s done" else "The next time only"

    /** "When I arrive at Home · Mon–Fri · 18:00–22:00 · every time" */
    val label: String get() = listOfNotNull(whenLabel, daysLabel.takeIf { it != "Any day" }, hoursLabel.takeIf { it != "Any time" },
        "every time".takeIf { every && kind !in setOf(TriggerKind.MEET, TriggerKind.SHOP, TriggerKind.COMPUTER) }).joinToString(" · ")

    /** Whether it may ring at [at]. The hours after midnight of a window belong to the day it began. */
    fun allows(at: ZonedDateTime): Boolean {
        val time = at.toLocalTime()
        val day = when {
            from == null || to == null || from == to -> at.dayOfWeek
            from < to -> if (time >= from && time < to) at.dayOfWeek else return false
            time >= from -> at.dayOfWeek
            time < to -> at.dayOfWeek.minus(1)
            else -> return false
        }
        return days.isEmpty() || day in days
    }

    fun line(): String = LINE + " " + listOfNotNull(
        kind.word, name.replace(Regex("[;\\s]+"), " ").trim(), target,
        days.takeIf { it.isNotEmpty() && it.size < 7 }?.sorted()?.joinToString(",") { it.name.take(2) },
        if (from != null && to != null) "$from-$to" else null,
        "every".takeIf { every },
    ).joinToString("; ")

    companion object {
        const val LINE = "When in Tempo:"
        /**
         * A to-do without a time (user, 29 Dec 2026: "Thoughts is never for reminder or to dos, is just Tempo"). Until then the
         * Backlog only showed notes of Thoughts.
         */
        val BACKLOG = Trigger(TriggerKind.SOMEDAY, "Backlog", "none")
        /**
         * While the user works on their Mac (user, 30 Dec 2026: the motorway vignette "should be like when you're on a computer").
         * The phone cannot tell: the Mac tells the gate, and Quiora writes it, once a day until it is done.
         */
        val COMPUTER = Trigger(TriggerKind.COMPUTER, "my computer", "mac", every = true)
        val WORKDAYS = DayOfWeek.entries.take(5).toSet()
        val SHOPPING_DAYS = DayOfWeek.entries.take(6).toSet()

        /** At any of these shops while they are likely open, until it is done. */
        fun shop(name: String, terms: List<String>) =
            Trigger(TriggerKind.SHOP, name, terms.joinToString(","), SHOPPING_DAYS, LocalTime.of(7, 0), LocalTime.of(22, 0), every = true)
        private val HOURS = Regex("(\\d\\d:\\d\\d)-(\\d\\d:\\d\\d)")

        /** The condition in a [description]; null without one, or when it cannot be read. */
        fun of(description: String?): Trigger? = runCatching {
            val line = description.orEmpty().lines().firstOrNull { it.trim().startsWith(LINE) } ?: return null
            val parts = line.trim().removePrefix(LINE).split(';').map(String::trim)
            var result = Trigger(TriggerKind.entries.first { it.word == parts[0] }, parts[1], parts[2])
            if (result.kind == TriggerKind.SHOP) check(result.terms.isNotEmpty())
            if (result.isPlace) check(result.latitude in -90.0..90.0 && result.longitude in -180.0..180.0)
            for (part in parts.drop(3).filter(String::isNotEmpty)) {
                val hours = HOURS.matchEntire(part)
                result = when {
                    part == "every" -> result.copy(every = true)
                    hours != null -> result.copy(from = LocalTime.parse(hours.groupValues[1]), to = LocalTime.parse(hours.groupValues[2]))
                    else -> result.copy(days = part.split(',').map { d -> DayOfWeek.entries.first { it.name.startsWith(d.trim()) } }.toSet())
                }
            }
            result
        }.getOrNull()
    }
}
