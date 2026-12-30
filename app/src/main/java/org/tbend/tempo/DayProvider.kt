package org.tbend.tempo

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import java.time.LocalDate
import java.time.ZoneId

/**
 * What Tempo shows on a day, for Thoughts' Today card (user, 24 Dec 2026: "what is shown in Thoughts is
 * actually Tempo"): the calendars ticked in Tempo, without what Tempo hides, declined and cancelled
 * entries left out, in Tempo's order.
 *
 * `content://org.tbend.tempo.day/day/2026-12-24` (or `/day/today`); reading needs READ_CALENDAR, as reading
 * the calendar itself does. `call("bin" | "unbin", "eventId:begin")` hides one occurrence in Tempo (as Hide → Just
 * this event) or shows it again, and needs WRITE_CALENDAR.
 */
class DayProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?,
                       sortOrder: String?): Cursor {
        val context = context ?: error("No context")
        val segments = uri.pathSegments
        require(segments.size == 2 && segments[0] == "day") { "Unknown uri $uri" }
        val zone = ZoneId.systemDefault()
        val day = if (segments[1] == "today") LocalDate.now(zone) else LocalDate.parse(segments[1])
        val cursor = MatrixCursor(COLUMNS)
        val store = CalendarStore(context)
        if (!store.canRead()) return cursor
        val prefs = TempoPrefs(context)
        val all = store.calendars()
        val hidden = HiddenEvents(prefs.hideRules())
        store.items(
            day.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
            day.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli(),
            prefs.shownCalendars(all), all,
        ).asSequence()
            // One that waits for a place or the car is on no day.
            .filter { it.trigger == null && hidden.isVisible(it) && Days.covers(it, day, zone) }
            .distinctBy(Item::key)
            .sortedWith(Days.order())
            .forEach { item ->
                cursor.addRow(arrayOf<Any?>(item.eventId, item.title, item.begin, item.end, if (item.allDay) 1 else 0,
                    item.kind.name, item.calendarId, item.color, item.key))
            }
        return cursor
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val context = context ?: return null
        if (context.checkCallingOrSelfPermission(Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("Needs ${Manifest.permission.WRITE_CALENDAR}")
        }
        val key = arg?.takeIf { it.matches(KEY) } ?: throw IllegalArgumentException("Key eventId:begin expected")
        val prefs = TempoPrefs(context)
        when (method) {
            // As Tempo's "Hide → Just this event"; it shows in Tempo's Hidden events and can be restored there.
            METHOD_BIN -> prefs.hide(HideRule(HideScope.ONCE, extras?.getLong(EXTRA_CALENDAR, -1L) ?: -1L, key,
                extras?.getString(EXTRA_TITLE)?.takeIf(String::isNotBlank)?.let { "$it (hidden in Thoughts)" } ?: "Hidden in Thoughts"))
            METHOD_UNBIN -> prefs.restoreOnce(key)
            else -> throw IllegalArgumentException("Unknown method $method")
        }
        context.contentResolver.notifyChange(Uri.parse("content://$AUTHORITY/day"), null)
        return Bundle.EMPTY
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.dir/vnd.org.tbend.tempo.entry"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()

    companion object {
        const val AUTHORITY = "org.tbend.tempo.day"
        const val METHOD_BIN = "bin"
        const val METHOD_UNBIN = "unbin"
        const val EXTRA_TITLE = "title"
        const val EXTRA_CALENDAR = "calendar_id"
        private val KEY = Regex("-?\\d+:-?\\d+")
        val COLUMNS = arrayOf("event_id", "title", "begin", "end", "all_day", "kind", "calendar_id", "color", "key")
    }
}
