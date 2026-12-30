package org.tbend.tempo

import android.Manifest
import android.accounts.Account
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import android.provider.CalendarContract.Reminders
import androidx.core.content.ContextCompat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** A calendar on the phone (Google's, or a local one). */
data class Cal(
    val id: Long,
    val name: String,
    val color: Int,
    val account: String,
    val accountType: String,
    val writable: Boolean,
    val primary: Boolean,
    val visible: Boolean,
    val ownerAccount: String = "",
)

/** A new or changed entry, as the editor fills it in. */
data class Draft(
    val kind: Kind,
    val title: String,
    val calendarId: Long,
    val allDay: Boolean,
    val start: ZonedDateTime,
    val end: ZonedDateTime,
    val repeat: Repeat,
    val alertMinutes: Int?,
    val location: String,
    val description: String,
    /** For [Repeat.OTHER]: the rule the entry already has, kept as it is. */
    val keptRrule: String? = null,
)

/** Reads and writes the phone's calendars through CalendarContract; Google Calendar syncs them. */
class CalendarStore(private val context: Context) {
    private val resolver: ContentResolver get() = context.contentResolver

    fun canRead(): Boolean = granted(Manifest.permission.READ_CALENDAR)
    fun canWrite(): Boolean = granted(Manifest.permission.WRITE_CALENDAR)

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /** Synced calendars: primary ones first, then by name. */
    fun calendars(): List<Cal> {
        val result = mutableListOf<Cal>()
        resolver.query(Calendars.CONTENT_URI,
            arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.CALENDAR_COLOR, Calendars.ACCOUNT_NAME,
                Calendars.ACCOUNT_TYPE, Calendars.CALENDAR_ACCESS_LEVEL, Calendars.IS_PRIMARY, Calendars.VISIBLE,
                Calendars.OWNER_ACCOUNT),
            "${Calendars.SYNC_EVENTS} = 1", null, null)?.use { c ->
            while (c.moveToNext()) {
                result += Cal(
                    id = c.getLong(0),
                    name = c.getString(1).orEmpty(),
                    color = Colors.shown(c.getInt(2)),
                    account = c.getString(3).orEmpty(),
                    accountType = c.getString(4).orEmpty(),
                    writable = c.getInt(5) >= Calendars.CAL_ACCESS_CONTRIBUTOR,
                    primary = !c.isNull(6) && c.getInt(6) == 1,
                    visible = c.getInt(7) == 1,
                    ownerAccount = c.getString(8).orEmpty(),
                )
            }
        }
        return result.sortedWith(compareBy<Cal>({ !it.primary }, { it.account.lowercase() }, { it.name.lowercase() }))
    }

    fun remindersCalendar(calendars: List<Cal>): Cal? =
        calendars.firstOrNull { it.writable && Kinds.isRemindersCalendar(it.name) }

    /** The entries between [from] and [to] (epoch millis) in the calendars [shown]; declined and cancelled ones left out. */
    fun items(from: Long, to: Long, shown: Set<Long>, calendars: List<Cal>): List<Item> {
        val byId = calendars.associateBy(Cal::id)
        val reminders = remindersCalendar(calendars)?.id
        val projection = arrayOf(Instances.EVENT_ID, Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY,
            Instances.CALENDAR_ID, Instances.DISPLAY_COLOR, Instances.DESCRIPTION, Instances.EVENT_LOCATION, Instances.RRULE,
            Instances.SELF_ATTENDEE_STATUS, Instances.STATUS, Events.ORIGINAL_ID, Events.RDATE, Events.EVENT_TIMEZONE)
        val result = mutableListOf<Item>()
        Instances.query(resolver, projection, from, to)?.use { c ->
            while (c.moveToNext()) {
                val calendarId = c.getLong(5)
                if (calendarId !in shown) continue
                if (!c.isNull(10) && c.getInt(10) == Attendees.ATTENDEE_STATUS_DECLINED) continue
                if (!c.isNull(11) && c.getInt(11) == Events.STATUS_CANCELED) continue
                val description = c.getString(7).orEmpty()
                val calendar = byId[calendarId]
                result += Item(
                    eventId = c.getLong(0),
                    calendarId = calendarId,
                    title = c.getString(1).orEmpty().ifBlank { "(No title)" },
                    begin = c.getLong(2),
                    end = c.getLong(3),
                    allDay = c.getInt(4) == 1,
                    color = Colors.shown(c.getInt(6)),
                    kind = Kinds.of(description, calendarId, reminders),
                    rrule = c.getString(9),
                    eventZone = c.getString(14),
                    seriesId = when {
                        !c.isNull(12) -> c.getLong(12)
                        !c.getString(9).isNullOrBlank() || !c.getString(13).isNullOrBlank() -> c.getLong(0)
                        else -> null
                    },
                    location = c.getString(8).orEmpty(),
                    description = description,
                    calendarName = calendar?.name.orEmpty(),
                    writable = calendar?.writable == true,
                    pending = !c.isNull(10) && c.getInt(10) == Attendees.ATTENDEE_STATUS_INVITED,
                )
            }
        }
        return result
    }

    /** The reminders that wait for something ([Trigger]), done ones too, whatever their date. */
    fun conditional(calendars: List<Cal>): List<Item> {
        val byId = calendars.associateBy(Cal::id)
        val reminders = remindersCalendar(calendars)?.id
        val result = mutableListOf<Item>()
        resolver.query(Events.CONTENT_URI,
            arrayOf(Events._ID, Events.CALENDAR_ID, Events.TITLE, Events.DTSTART, Events.DISPLAY_COLOR, Events.DESCRIPTION, Events.STATUS),
            "${Events.DELETED} = 0 AND ${Events.RRULE} IS NULL AND ${Events.DESCRIPTION} LIKE ?", arrayOf("%${Trigger.LINE}%"),
            Events.DTSTART)?.use { c ->
            while (c.moveToNext()) {
                val calendar = byId[c.getLong(1)] ?: continue
                if (!c.isNull(6) && c.getInt(6) == Events.STATUS_CANCELED) continue
                val description = c.getString(5).orEmpty()
                result += Item(eventId = c.getLong(0), calendarId = calendar.id, title = c.getString(2).orEmpty().ifBlank { "(No title)" },
                    begin = c.getLong(3), end = c.getLong(3), allDay = false, color = Colors.shown(c.getInt(4)),
                    kind = Kinds.of(description, calendar.id, reminders), rrule = null, location = "", description = description,
                    calendarName = calendar.name, writable = calendar.writable)
            }
        }
        return result.filter { it.trigger != null }
    }

    /** The guests of the entries, by event: a line "name address" each. */
    fun guests(events: Set<Long>): Map<Long, String> {
        val result = mutableMapOf<Long, MutableList<String>>()
        for (part in events.chunked(400)) {
            resolver.query(Attendees.CONTENT_URI, arrayOf(Attendees.EVENT_ID, Attendees.ATTENDEE_NAME, Attendees.ATTENDEE_EMAIL),
                "${Attendees.EVENT_ID} IN (${part.joinToString(",")})", null, null)?.use { c ->
                while (c.moveToNext()) result.getOrPut(c.getLong(0)) { mutableListOf() } +=
                    listOf(c.getString(1).orEmpty(), c.getString(2).orEmpty()).filter(String::isNotBlank).distinct().joinToString(" ")
            }
        }
        return result.mapValues { it.value.joinToString("\n") }
    }

    /** The times a series skips (its EXDATE), and whether any was changed on its own. */
    fun exceptions(eventId: Long): Pair<String, Boolean> {
        val skipped = resolver.query(ContentUris.withAppendedId(Events.CONTENT_URI, eventId), arrayOf(Events.EXDATE), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }.orEmpty()
        val alone = resolver.query(Events.CONTENT_URI, arrayOf(Events._ID), "${Events.ORIGINAL_ID} = ? AND ${Events.DELETED} = 0",
            arrayOf(eventId.toString()), null)?.use { it.count > 0 } == true
        return skipped to alone
    }

    fun insertRaw(values: ContentValues): Long =
        ContentUris.parseId(resolver.insert(Events.CONTENT_URI, values) ?: error("The calendar did not take the entry"))

    /** Changes only the columns in [values]; everything else of the entry stays as it is. */
    fun change(eventId: Long, values: ContentValues) {
        check(resolver.update(ContentUris.withAppendedId(Events.CONTENT_URI, eventId), values, null, null) == 1) { "The entry is gone" }
    }

    /** The minutes before the entry its alerts ring. */
    fun alerts(eventId: Long): List<Int> {
        val result = mutableListOf<Int>()
        resolver.query(Reminders.CONTENT_URI, arrayOf(Reminders.MINUTES), "${Reminders.EVENT_ID} = ?",
            arrayOf(eventId.toString()), null)?.use { c -> while (c.moveToNext()) result += c.getInt(0) }
        return result.sorted()
    }

    /** The first time of a (repeating) entry, the start of the whole series. */
    fun seriesStart(eventId: Long): Long? =
        resolver.query(ContentUris.withAppendedId(Events.CONTENT_URI, eventId), arrayOf(Events.DTSTART), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getLong(0) else null }

    fun insert(draft: Draft): Long {
        val uri = resolver.insert(Events.CONTENT_URI, values(draft, forUpdate = false))
            ?: error("The calendar did not take the entry")
        val eventId = ContentUris.parseId(uri)
        setAlert(eventId, draft.alertMinutes)
        return eventId
    }

    /** Changes the whole entry (every time of a repeating one). */
    fun update(eventId: Long, draft: Draft) {
        resolver.update(ContentUris.withAppendedId(Events.CONTENT_URI, eventId), values(draft, forUpdate = true), null, null)
        setAlert(eventId, draft.alertMinutes)
    }

    /** Deletes the entry, every time of it. */
    fun delete(eventId: Long) {
        resolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, eventId), null, null)
    }

    /**
     * Takes out one time of a repeating entry; the others stay. It goes into the entry's EXDATE (the dates
     * it skips), which Google Calendar syncs; an exception event would need the entry's sync id, which a
     * new or local entry does not have yet.
     */
    fun cancelOne(item: Item) {
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, item.eventId)
        // The provider recomputes the times only when DTSTART is in the update, and then works out the
        // series' end from the time columns in that same update: so all of them go in, as they are.
        val columns = arrayOf(Events.EXDATE, Events.DTSTART, Events.DTEND, Events.DURATION, Events.RRULE, Events.RDATE,
            Events.EXRULE, Events.EVENT_TIMEZONE, Events.ALL_DAY)
        val values = resolver.query(uri, columns, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            ContentValues().apply {
                for (i in 1 until columns.size) when {
                    c.isNull(i) -> Unit
                    columns[i] == Events.DTSTART || columns[i] == Events.DTEND || columns[i] == Events.ALL_DAY -> put(columns[i], c.getLong(i))
                    else -> put(columns[i], c.getString(i))
                }
                put(Events.EXDATE, withExdate(c.getString(0), item.begin, item.allDay))
            }
        } ?: error("The entry is gone")
        resolver.update(uri, values, null, null)
    }

    /**
     * Ticks a reminder Done for this time, or Not done ([Done]): only its description changes (and, for a one-off,
     * its alerts go, kept in that line, and come back on Not done). Reads the entry first, so a change made
     * elsewhere is kept.
     */
    fun setDone(item: Item, done: Boolean) {
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, item.eventId)
        val (description, rrule) = resolver.query(uri, arrayOf(Events.DESCRIPTION, Events.RRULE), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) to c.getString(1) else null
        } ?: error("The entry is gone")
        val oneOff = rrule.isNullOrBlank()
        val values = ContentValues()
        if (oneOff && done) {
            val current = alerts(item.eventId)
            values.put(Events.DESCRIPTION, Done.with(description, item.begin, true, current.ifEmpty { Done.alerts(description) }))
            resolver.delete(Reminders.CONTENT_URI, "${Reminders.EVENT_ID} = ?", arrayOf(item.eventId.toString()))
            values.put(Events.HAS_ALARM, 0)
        } else if (oneOff) {
            val kept = Done.alerts(description)
            values.put(Events.DESCRIPTION, Done.with(description, item.begin, false, emptyList()))
            if (kept.isNotEmpty() && alerts(item.eventId).isEmpty()) {
                kept.forEach { minutes ->
                    resolver.insert(Reminders.CONTENT_URI, ContentValues().apply {
                        put(Reminders.EVENT_ID, item.eventId)
                        put(Reminders.MINUTES, minutes)
                        put(Reminders.METHOD, Reminders.METHOD_ALERT)
                    })
                }
                values.put(Events.HAS_ALARM, 1)
            }
        } else {
            values.put(Events.DESCRIPTION, Done.with(description, item.begin, done))
        }
        resolver.update(uri, values, null, null)
    }

    /** Writes a reminder's subgoals into its description as it is now ([Steps]). */
    fun setSteps(item: Item, steps: List<Step>) {
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, item.eventId)
        val old = resolver.query(uri, arrayOf(Events.DESCRIPTION), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0).orEmpty() else null }
            ?: error("The entry is gone")
        val next = Steps.with(old, steps, item.begin.takeIf { item.repeating })
        if (next != old) check(resolver.update(uri, ContentValues().apply { put(Events.DESCRIPTION, next) }, null, null) == 1) { "The calendar refused it" }
    }

    /** Change dates in place. Guard against a completion, deletion or edit since the row was loaded. */
    fun reschedule(original: Item, target: Item) {
        require(ReminderDates.canMove(original) && original.eventId == target.eventId)
        if (original.begin == target.begin) return
        val values = ContentValues().apply {
            put(Events.DTSTART, target.begin)
            put(Events.DTEND, target.end)
            put(Events.ALL_DAY, if (original.allDay) 1 else 0)
            put(Events.EVENT_TIMEZONE, if (original.allDay) "UTC" else original.eventZone ?: ZoneId.systemDefault().id)
        }
        val where = "${Events._ID}=? AND ${Events.CALENDAR_ID}=? AND ${Events.DTSTART}=? " +
            "AND ${Events.DTEND}=? AND ${Events.DELETED}=0 AND ${Events.ORIGINAL_ID} IS NULL " +
            "AND ${Events.RRULE} IS NULL AND ${Events.RDATE} IS NULL " +
            "AND (${Events.STATUS} IS NULL OR ${Events.STATUS}!=${Events.STATUS_CANCELED}) " +
            "AND COALESCE(${Events.DESCRIPTION},'')=?"
        val args = arrayOf(original.eventId.toString(), original.calendarId.toString(), original.begin.toString(),
            original.end.toString(), original.description)
        check(resolver.update(Events.CONTENT_URI, values, where, args) == 1) {
            "The reminder changed. Reopen it and try again."
        }
    }

    /** Asks Google Calendar to sync now (it also does by itself). */
    fun syncNow(calendars: List<Cal>) {
        val extras = Bundle().apply {
            putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)
            putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
        }
        calendars.map { Account(it.account, it.accountType) }.distinct()
            .filter { it.type != CalendarContract.ACCOUNT_TYPE_LOCAL && it.name.isNotBlank() }
            .forEach { runCatching { ContentResolver.requestSync(it, CalendarContract.AUTHORITY, extras) } }
    }

    fun setAlert(eventId: Long, minutes: Int?) {
        resolver.delete(Reminders.CONTENT_URI, "${Reminders.EVENT_ID} = ?", arrayOf(eventId.toString()))
        if (minutes == null) return
        resolver.insert(Reminders.CONTENT_URI, ContentValues().apply {
            put(Reminders.EVENT_ID, eventId)
            put(Reminders.MINUTES, minutes)
            put(Reminders.METHOD, Reminders.METHOD_ALERT)
        })
    }

    companion object {
        /** The columns of [draft]: a reminder is a moment (no length), an all-day entry sits on UTC midnights. */
        fun values(draft: Draft, forUpdate: Boolean): ContentValues = ContentValues().apply {
            put(Events.CALENDAR_ID, draft.calendarId)
            put(Events.TITLE, draft.title.trim())
            put(Events.DESCRIPTION, draft.description)
            put(Events.EVENT_LOCATION, draft.location.trim())
            put(Events.HAS_ALARM, if (draft.alertMinutes != null) 1 else 0)
            put(Events.AVAILABILITY,
                if (draft.kind == Kind.REMINDER || draft.allDay) Events.AVAILABILITY_FREE else Events.AVAILABILITY_BUSY)
            // A calendar counts the first time even when the rule skips that day: Mon–Fri starts on a weekday.
            val skip = Repeat.firstDayShift(draft.repeat, draft.start.toLocalDate())
            val startDate = draft.start.toLocalDate().plusDays(skip)
            val rule = if (draft.repeat == Repeat.OTHER) draft.keptRrule else draft.repeat.rrule(startDate)
            val start: Long
            val end: Long
            if (draft.allDay && draft.kind == Kind.EVENT) {
                val days = maxOf(1L, java.time.temporal.ChronoUnit.DAYS.between(draft.start.toLocalDate(), draft.end.toLocalDate()))
                start = utcMidnight(startDate)
                end = utcMidnight(startDate.plusDays(days))
                put(Events.ALL_DAY, 1)
                put(Events.EVENT_TIMEZONE, "UTC")
            } else {
                start = draft.start.plusDays(skip).toInstant().toEpochMilli()
                end = if (draft.kind == Kind.REMINDER) start else maxOf(start, draft.end.plusDays(skip).toInstant().toEpochMilli())
                put(Events.ALL_DAY, 0)
                put(Events.EVENT_TIMEZONE, draft.start.zone.id)
            }
            put(Events.DTSTART, start)
            if (rule == null) {
                put(Events.DTEND, end)
                if (forUpdate) { putNull(Events.RRULE); putNull(Events.DURATION) }
            } else {
                put(Events.RRULE, rule)
                put(Events.DURATION, duration(end - start, draft.allDay && draft.kind == Kind.EVENT))
                if (forUpdate) putNull(Events.DTEND)
            }
        }

        fun duration(millis: Long, allDay: Boolean): String =
            if (allDay) "P${maxOf(1L, millis / 86_400_000L)}D" else "PT${maxOf(0L, millis / 1000L)}S"

        private val EXDATE_TIME = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
        private val EXDATE_DAY = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC)

        /** [exdate] with one more skipped time: UTC "20261221T070000Z", or "20261221" for an all-day entry. */
        fun withExdate(exdate: String?, begin: Long, allDay: Boolean): String {
            val time = (if (allDay) EXDATE_DAY else EXDATE_TIME).format(Instant.ofEpochMilli(begin))
            val existing = exdate.orEmpty().split(',').map(String::trim).filter(String::isNotEmpty)
            return (existing + time).distinct().joinToString(",")
        }

        fun utcMidnight(day: LocalDate): Long = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

        fun zoned(millis: Long, zone: ZoneId): ZonedDateTime = Instant.ofEpochMilli(millis).atZone(zone)
    }
}
