package org.tbend.tempo

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** Calendar colours as Tempo draws them. */
object Colors {
    /** For a calendar without a colour (a local one, such as "local account"): Google Calendar's Peacock blue. */
    const val NO_COLOR = 0xFF039BE5.toInt()

    /** [color] made opaque; none (NULL, read as 0: transparent) becomes [NO_COLOR], so its bell and dot show. */
    fun shown(color: Int): Int = if (color ushr 24 == 0) (if (color == 0) NO_COLOR else color or 0xFF000000.toInt()) else color
}

/** What a calendar entry is: an event (a block of time), a reminder (a moment with a bell) or a Thoughts to-do. */
enum class Kind { EVENT, REMINDER, TODO }

/** One occurrence of a calendar entry, as CalendarContract.Instances gives it. */
data class Item(
    val eventId: Long,
    val calendarId: Long,
    val title: String,
    val begin: Long,
    val end: Long,
    val allDay: Boolean,
    val color: Int,
    val kind: Kind,
    val rrule: String?,
    val location: String,
    val description: String,
    val calendarName: String,
    val writable: Boolean,
    // Recurrence exceptions have their own event ID but still belong to the original series.
    val seriesId: Long? = eventId.takeUnless { rrule.isNullOrBlank() },
    val eventZone: String? = null,
    /** An invitation not answered yet. */
    val pending: Boolean = false,
) {
    /** One occurrence: a repeating entry has one per time it happens. */
    val key: String get() = "$eventId:$begin"
    val repeating: Boolean get() = !rrule.isNullOrBlank()

    /** The title without the "☐ " Thoughts puts before a to-do (the row shows a box instead). */
    val shownTitle: String get() = if (kind == Kind.TODO) title.removePrefix(Kinds.TODO_TITLE_PREFIX) else title

    /** The description without the lines Thoughts and Tempo write to recognise their entries. */
    /** A reminder ticked Done for this time ([Done]); written in the entry, so every device sees it. */
    val done: Boolean get() = kind == Kind.REMINDER && begin in Done.times(description)

    /** What it waits for instead of a time ([Trigger]). */
    val trigger: Trigger? = if (kind == Kind.REMINDER) Trigger.of(description) else null

    /** Who this entry is done with ([WithPerson]), when copied from a person's calendar. */
    val withPerson: WithPerson? = WithPerson.of(description)

    /** Its subgoals ([Steps]); those of a Thoughts to-do are in Thoughts. */
    val steps: List<Step> get() = if (kind == Kind.REMINDER) Steps.of(description, begin.takeIf { repeating }) else emptyList()

    /** The description for an entry of its own made from this one time: with the ticks this time has. */
    val ownDescription: String get() = if (kind == Kind.REMINDER && repeating) Steps.with(description, steps) else description

    /** The Thoughts to-do this entry stands for. */
    val todoId: String? get() = if (kind != Kind.TODO) null else
        description.lines().firstOrNull { it.trim().startsWith(Kinds.TODO_ID) }?.trim()?.removePrefix(Kinds.TODO_ID)?.trim()

    val note: String get() = description.lines()
        .filterNot { line ->
            val trimmed = line.trim()
            kind == Kind.REMINDER && Steps.isLine(line) || trimmed.startsWith(Done.LINE) || trimmed.startsWith(Trigger.LINE) || trimmed.startsWith(WithPerson.LINE, ignoreCase = true) ||
                trimmed.startsWith(Kinds.THOUGHTS_REMINDER) || trimmed.startsWith(Kinds.TEMPO_REMINDER) ||
                trimmed.startsWith(Kinds.TODO_ID) || trimmed.startsWith("To-do from Thoughts")
        }
        .joinToString("\n").trim()
}

/**
 * Done for reminders (user, 24 Dec 2026: "not hide, put like done. So you can click done"). The times a reminder
 * was done go in one line of its description, so Google Calendar keeps them and every device sees them:
 * `Done in Tempo: 1766574000000,1766660400000` (each a time it happens, epoch millis). A one-off reminder done
 * also loses its alerts (it must not ring for something done); the line keeps them, `; alerts 10,30`, so Not
 * done puts them back.
 */
object Done {
    const val LINE = "Done in Tempo:"
    private const val ALERTS = "; alerts "

    private fun line(description: String?): String? =
        description.orEmpty().lines().firstOrNull { it.trim().startsWith(LINE) }?.trim()

    fun times(description: String?): Set<Long> =
        line(description)?.removePrefix(LINE)?.substringBefore(ALERTS)?.split(',')
            ?.mapNotNull { it.trim().toLongOrNull() }?.toSet().orEmpty()

    fun alerts(description: String?): List<Int> =
        line(description)?.substringAfter(ALERTS, "")?.split(',')?.mapNotNull { it.trim().toIntOrNull() }.orEmpty()

    /** [description] with [begin] done or not; [alerts] the alerts kept for Not done (null: keep the kept ones). */
    fun with(description: String?, begin: Long, done: Boolean, alerts: List<Int>? = null): String {
        val times = (if (done) times(description) + begin else times(description) - begin).sorted()
        val kept = alerts ?: alerts(description)
        val rest = description.orEmpty().lines().filterNot { it.trim().startsWith(LINE) }.joinToString("\n").trimEnd()
        if (times.isEmpty()) return rest
        val line = LINE + " " + times.joinToString(",") + if (kept.isEmpty()) "" else ALERTS + kept.joinToString(",")
        return if (rest.isEmpty()) line else rest + "\n" + line
    }
}

object Kinds {
    const val THOUGHTS_REMINDER = "Reminder from Thoughts"
    const val TEMPO_REMINDER = "Reminder from Tempo"
    const val TODO_ID = "thoughts-todo:"
    const val TODO_TITLE_PREFIX = "☐ "

    /** The calendar the user makes on calendar.google.com for reminders and dated to-dos. */
    const val REMINDERS_CALENDAR = "Reminders"

    fun of(description: String?, calendarId: Long, remindersCalendarId: Long?): Kind {
        val text = description.orEmpty()
        if (text.contains(TODO_ID)) return Kind.TODO
        if (remindersCalendarId != null && calendarId == remindersCalendarId) return Kind.REMINDER
        val start = text.trimStart()
        return if (start.startsWith(THOUGHTS_REMINDER) || start.startsWith(TEMPO_REMINDER)) Kind.REMINDER else Kind.EVENT
    }

    fun isRemindersCalendar(name: String): Boolean = name.trim().equals(REMINDERS_CALENDAR, ignoreCase = true)
}

/** How often an entry repeats, and its RRULE. */
enum class Repeat(val label: String) {
    NEVER("Never"),
    DAILY("Every day"),
    WEEKDAYS("Every weekday (Mon–Fri)"),
    WEEKLY("Every week"),
    MONTHLY("Every month"),
    YEARLY("Every year"),
    OTHER("As set in Google Calendar");

    /** The RRULE for an entry first on [date]; null when it happens once (or for [OTHER], which is kept as it is). */
    fun rrule(date: LocalDate): String? = when (this) {
        NEVER, OTHER -> null
        DAILY -> "FREQ=DAILY"
        WEEKDAYS -> "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR"
        WEEKLY -> "FREQ=WEEKLY;BYDAY=" + date.dayOfWeek.name.take(2)
        MONTHLY -> "FREQ=MONTHLY;BYMONTHDAY=" + date.dayOfMonth
        YEARLY -> "FREQ=YEARLY"
    }

    companion object {
        /** The choice an RRULE matches; [OTHER] for a rule Tempo cannot write (an end date, every 2 weeks…). */
        fun of(rrule: String?): Repeat {
            if (rrule.isNullOrBlank()) return NEVER
            val parts = rrule.split(';').mapNotNull {
                val i = it.indexOf('=')
                if (i < 0) null else it.substring(0, i).uppercase() to it.substring(i + 1).uppercase()
            }.toMap()
            val extra = parts.keys - setOf("FREQ", "BYDAY", "BYMONTHDAY", "WKST", "INTERVAL")
            if (extra.isNotEmpty() || (parts["INTERVAL"] ?: "1") != "1") return OTHER
            val days = parts["BYDAY"]?.split(',')?.toSet()
            return when (parts["FREQ"]) {
                "DAILY" -> if (days == null) DAILY else OTHER
                "WEEKLY" -> when {
                    days == setOf("MO", "TU", "WE", "TH", "FR") -> WEEKDAYS
                    days == null || days.size == 1 -> WEEKLY
                    else -> OTHER
                }
                "MONTHLY" -> if (days == null) MONTHLY else OTHER
                "YEARLY" -> if (days == null) YEARLY else OTHER
                else -> OTHER
            }
        }

        /** Days to move a first time on [date] so it is one the rule keeps: a weekend to Monday for Mon–Fri. */
        fun firstDayShift(repeat: Repeat, date: LocalDate): Long = when {
            repeat != WEEKDAYS -> 0
            date.dayOfWeek == DayOfWeek.SATURDAY -> 2
            date.dayOfWeek == DayOfWeek.SUNDAY -> 1
            else -> 0
        }

        /** The choices the editor offers. */
        val choices = listOf(NEVER, DAILY, WEEKDAYS, WEEKLY, MONTHLY, YEARLY)
    }
}

/** When the phone rings before an entry: null is no alert. */
object Alerts {
    val choices: List<Int?> = listOf(null, 0, 5, 10, 30, 60, 120, 1440)

    fun label(minutes: Int?): String = when {
        minutes == null -> "No alert"
        minutes == 0 -> "At the time"
        minutes < 60 -> "$minutes min before"
        minutes % 1440 == 0 -> (minutes / 1440).let { if (it == 1) "1 day before" else "$it days before" }
        minutes % 60 == 0 -> (minutes / 60).let { if (it == 1) "1 hour before" else "$it hours before" }
        else -> "$minutes min before"
    }
}

/** Rows of a list: a day heading, or one entry on that day. */
sealed class Row {
    data class Header(val text: String, val today: Boolean) : Row()
    data class Entry(val item: Item, val day: LocalDate) : Row()
    data class Backlog(val item: BacklogItem) : Row()
    /** [action]: a tap does something about it. */
    data class Note(val text: String, val action: Boolean = false) : Row()
}

object Days {
    private val utc: ZoneId = ZoneOffset.UTC

    /** The first day [item] is on. All-day entries are stored at UTC midnights, whatever the phone's zone. */
    fun firstDay(item: Item, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(item.begin).atZone(if (item.allDay) utc else zone).toLocalDate()

    /** The last day [item] is on (its end is exclusive). */
    fun lastDay(item: Item, zone: ZoneId): LocalDate {
        val first = firstDay(item, zone)
        if (item.end <= item.begin) return first
        val last = Instant.ofEpochMilli(item.end - 1).atZone(if (item.allDay) utc else zone).toLocalDate()
        return if (last.isBefore(first)) first else last
    }

    fun covers(item: Item, day: LocalDate, zone: ZoneId): Boolean =
        !day.isBefore(firstDay(item, zone)) && !day.isAfter(lastDay(item, zone))

    /** Within a day: all-day entries first, then by time, then by title. */
    fun order(): Comparator<Item> = compareBy<Item>({ !it.allDay }, { it.begin }, { it.shownTitle.lowercase() })

    /** Keeps only the earliest occurrence of each repeating series; non-repeating entries stay. */
    fun oncePerRepeat(items: List<Item>): List<Item> {
        val seen = mutableSetOf<Pair<Long, Long>>()
        return items.sortedBy { it.begin }.filter { item ->
            val series = item.seriesId ?: return@filter true
            seen.add(item.calendarId to series)
        }
    }

    /** The entries on each day from [from] to [to], only the days that have some; an entry over several days is on each. */
    fun byDay(items: List<Item>, from: LocalDate, to: LocalDate, zone: ZoneId): List<Pair<LocalDate, List<Item>>> {
        val days = sortedMapOf<LocalDate, MutableList<Item>>()
        for (item in items) {
            var day = maxOf(firstDay(item, zone), from)
            val last = minOf(lastDay(item, zone), to)
            while (!day.isAfter(last)) {
                days.getOrPut(day) { mutableListOf() } += item
                day = day.plusDays(1)
            }
        }
        val order = order()
        return days.map { (day, list) -> day to list.sortedWith(order) }
    }

    fun rows(days: List<Pair<LocalDate, List<Item>>>, today: LocalDate): List<Row> = buildList {
        for ((day, items) in days) {
            add(Row.Header(heading(day, today), day == today))
            items.forEach { add(Row.Entry(it, day)) }
        }
    }

    private val dayFormat = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val dayYearFormat = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

    fun date(day: LocalDate, today: LocalDate): String =
        (if (day.year == today.year) dayFormat else dayYearFormat).format(day)

    fun heading(day: LocalDate, today: LocalDate): String = when (day) {
        today -> "Today · " + date(day, today)
        today.plusDays(1) -> "Tomorrow · " + date(day, today)
        today.minusDays(1) -> "Yesterday · " + date(day, today)
        else -> date(day, today)
    }

    fun time(millis: Long, zone: ZoneId): String = timeFormat.format(Instant.ofEpochMilli(millis).atZone(zone))

    /** The time an entry shows on [day]: "All day", "09:00" for a reminder, "09:00–10:00", or the part of a longer one. */
    fun timeLabel(item: Item, day: LocalDate, zone: ZoneId): String {
        if (item.allDay) return "All day"
        if (item.kind != Kind.EVENT || item.end <= item.begin) return time(item.begin, zone)
        val first = firstDay(item, zone)
        val last = lastDay(item, zone)
        return when {
            first == last -> time(item.begin, zone) + "–" + time(item.end, zone)
            day == first -> "From " + time(item.begin, zone)
            day == last -> "Until " + time(item.end, zone)
            else -> "All day"
        }
    }

    /** Short weekday names in [locale]'s order starting at [first]. */
    fun weekdayLetters(first: DayOfWeek, locale: Locale): List<String> =
        (0L until 7L).map { first.plus(it).getDisplayName(TextStyle.SHORT, locale).take(2) }
}
