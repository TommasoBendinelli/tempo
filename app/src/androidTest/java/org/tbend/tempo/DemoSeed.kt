package org.tbend.tempo

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Not a test: fills the emulator with sample calendars for screenshots (by hand: -e class org.tbend.tempo.DemoSeed -e seed 1, and -e clear 1 to take it away). */
@RunWith(AndroidJUnit4::class)
class DemoSeed {
    @Test
    fun seed() {
        val args = InstrumentationRegistry.getArguments()
        if (args.getString("seed") == null && args.getString("clear") == null) return
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val a = InstrumentationRegistry.getInstrumentation().uiAutomation
        a.grantRuntimePermission(context.packageName, Manifest.permission.READ_CALENDAR)
        a.grantRuntimePermission(context.packageName, Manifest.permission.WRITE_CALENDAR)
        val r = context.contentResolver
        val account = "demo"
        fun sa(uri: Uri) = uri.buildUpon().appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(Calendars.ACCOUNT_NAME, account).appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL).build()
        r.delete(sa(Calendars.CONTENT_URI), "${Calendars.ACCOUNT_NAME} = ?", arrayOf(account))
        if (InstrumentationRegistry.getArguments().getString("clear") != null) return
        fun cal(name: String, color: Int, primary: Boolean) = ContentUris.parseId(r.insert(sa(Calendars.CONTENT_URI), ContentValues().apply {
            put(Calendars.ACCOUNT_NAME, account); put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(Calendars.NAME, name); put(Calendars.CALENDAR_DISPLAY_NAME, name); put(Calendars.CALENDAR_COLOR, color)
            put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER); put(Calendars.OWNER_ACCOUNT, account)
            put(Calendars.SYNC_EVENTS, 1); put(Calendars.VISIBLE, 1); if (primary) put(Calendars.IS_PRIMARY, 1)
        })!!)
        val personal = cal("Personal", 0xFF039BE5.toInt(), true)
        val work = cal("Work", 0xFFE67C73.toInt(), false)
        val reminders = cal("Reminders", 0xFF33B679.toInt(), false)
        val store = CalendarStore(context)
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        fun at(day: Long, h: Int, m: Int = 0) = today.plusDays(day).atTime(LocalTime.of(h, m)).atZone(zone)
        store.insert(Draft(Kind.EVENT, "Team meeting", work, false, at(0, 10), at(0, 11), Repeat.WEEKDAYS, 10, "Room 3", ""))
        store.insert(Draft(Kind.EVENT, "Lunch with Giulia", personal, false, at(0, 12, 30), at(0, 13, 30), Repeat.NEVER, 10, "Mensa", ""))
        store.insert(Draft(Kind.REMINDER, "Take the pills", reminders, false, at(0, 20), at(0, 20), Repeat.DAILY, 0, "", ""))
        store.insert(Draft(Kind.EVENT, "Christmas", personal, true, today.withMonth(12).withDayOfMonth(25).atStartOfDay(zone),
            today.withMonth(12).withDayOfMonth(26).atStartOfDay(zone), Repeat.YEARLY, null, "", ""))
        store.insert(Draft(Kind.EVENT, "Trip to Rome", personal, false, at(3, 18), at(5, 20), Repeat.NEVER, 60, "Roma", ""))
        store.insert(Draft(Kind.REMINDER, "Call the bank", reminders, false, at(1, 9), at(1, 9), Repeat.NEVER, 0, "", ""))
        store.insert(Draft(Kind.EVENT, "☐ Finish the review", reminders, true, today.plusDays(2).atStartOfDay(zone),
            today.plusDays(3).atStartOfDay(zone), Repeat.NEVER, null, "", "To-do from Thoughts: finish or change it there, and this entry follows.\n\nthoughts-todo:1"))
        store.insert(Draft(Kind.EVENT, "☐ Send the slides", reminders, true, today.minusDays(2).atStartOfDay(zone),
            today.minusDays(1).atStartOfDay(zone), Repeat.NEVER, null, "", "To-do from Thoughts\n\nthoughts-todo:2"))
        store.insert(Draft(Kind.EVENT, "Dentist", personal, false, at(6, 15), at(6, 16), Repeat.NEVER, 30, "Bern", ""))
        // For the month: bars over several days and across weeks, a day with more than fits, an invitation not answered.
        fun days(title: String, cal: Long, from: Long, to: Long) = store.insert(Draft(Kind.EVENT, title, cal, true,
            today.plusDays(from).atStartOfDay(zone), today.plusDays(to + 1).atStartOfDay(zone), Repeat.NEVER, null, "", ""))
        days("Holidays in the mountains", personal, -6, 4)
        days("Conference Milan", work, 9, 10)
        days("Skiing with Marco", personal, 20, 21)
        days("Anna staying over", personal, -10, -9)
        for (h in 8..15) store.insert(Draft(Kind.EVENT, "Interview $h", if (h % 2 == 0) work else personal, false, at(-4, h), at(-4, h, 45), Repeat.NEVER, null, "", ""))
        store.insert(Draft(Kind.EVENT, "Pilates", personal, false, at(-60, 18), at(-60, 19), Repeat.WEEKLY, null, "", ""))
        val invited = store.insert(Draft(Kind.EVENT, "Christmas brunch", personal, false, at(-7, 11), at(-7, 13), Repeat.NEVER, null, "", ""))
        r.insert(CalendarContract.Attendees.CONTENT_URI, ContentValues().apply {
            put(CalendarContract.Attendees.EVENT_ID, invited)
            put(CalendarContract.Attendees.ATTENDEE_EMAIL, account)
            put(CalendarContract.Attendees.ATTENDEE_STATUS, CalendarContract.Attendees.ATTENDEE_STATUS_INVITED)
        })
    }
}
