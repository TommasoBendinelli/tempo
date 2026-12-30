package org.tbend.tempo

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Tempo's reads and writes on two local calendars, "Main <run>" and "Reminders". */
@RunWith(AndroidJUnit4::class)
class CalendarStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val account = "tempo-test"
    private val zone = ZoneId.systemDefault()
    private lateinit var store: CalendarStore
    private var main = -1L
    private var reminders = -1L

    private fun asSyncAdapter(uri: Uri) = uri.buildUpon()
        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(Calendars.ACCOUNT_NAME, account)
        .appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL).build()

    private fun calendar(name: String): Long = ContentUris.parseId(context.contentResolver.insert(asSyncAdapter(Calendars.CONTENT_URI),
        ContentValues().apply {
            put(Calendars.ACCOUNT_NAME, account)
            put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(Calendars.NAME, name)
            put(Calendars.CALENDAR_DISPLAY_NAME, name)
            put(Calendars.CALENDAR_COLOR, 0xFF0B6E66.toInt())
            put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
            put(Calendars.OWNER_ACCOUNT, account)
            put(Calendars.SYNC_EVENTS, 1)
            put(Calendars.VISIBLE, 1)
        })!!)

    @Before
    fun setUp() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.grantRuntimePermission(context.packageName, Manifest.permission.READ_CALENDAR)
        automation.grantRuntimePermission(context.packageName, Manifest.permission.WRITE_CALENDAR)
        store = CalendarStore(context)
        context.getSharedPreferences("tempo", Context.MODE_PRIVATE).edit().clear().commit()
        cleanUp()
        main = calendar("Main ${System.currentTimeMillis()}")
        reminders = calendar("Reminders")
    }

    @After
    fun cleanUp() {
        context.getSharedPreferences("tempo", Context.MODE_PRIVATE).edit().clear().commit()
        context.contentResolver.delete(asSyncAdapter(Calendars.CONTENT_URI), "${Calendars.ACCOUNT_NAME} = ?", arrayOf(account))
    }

    private fun day(offset: Long) = LocalDate.now(zone).plusDays(offset)

    private fun load(): List<Item> {
        val calendars = store.calendars().filter { it.account == account }
        return store.items(day(-2).atStartOfDay(zone).toInstant().toEpochMilli(),
            day(30).atStartOfDay(zone).toInstant().toEpochMilli(), calendars.map(Cal::id).toSet(), calendars)
    }

    @Test
    fun movingReminderPreservesAlertsAndRejectsStaleUpdates() {
        val at = day(-1).atTime(12, 0).atZone(zone)
        val id = store.insert(Draft(Kind.REMINDER, "Test carry", reminders, false, at, at, Repeat.NEVER, 10, "", "Notes"))
        val before = load().single { it.eventId == id }
        val moved = ReminderDates.move(before, day(0), zone)
        store.reschedule(before, moved)
        val after = load().single { it.eventId == id }
        assertEquals(moved.begin, after.begin)
        assertEquals(before.description, after.description)
        assertEquals(listOf(10), store.alerts(id))
        assertTrue(runCatching { store.reschedule(before, moved) }.isFailure)
        store.setDone(after, true)
        assertTrue(runCatching { store.reschedule(after, ReminderDates.move(after, day(1), zone)) }.isFailure)
        assertTrue(load().single { it.eventId == id }.done)
    }

    @Test
    fun eventsRemindersAndToDosAreTold() {
        val calendars = store.calendars().filter { it.account == account }
        assertEquals(reminders, store.remindersCalendar(calendars)?.id)
        val start = day(1).atTime(LocalTime.of(9, 0)).atZone(zone)
        store.insert(Draft(Kind.EVENT, "Dentist", main, false, start, start.plusHours(1), Repeat.NEVER, 10, "Bern", ""))
        val bell = store.insert(Draft(Kind.REMINDER, "Pills", reminders, false, start.plusHours(3), start.plusHours(3),
            Repeat.DAILY, 0, "", ""))
        store.insert(Draft(Kind.EVENT, "☐ Call Anna", main, true, day(2).atStartOfDay(zone), day(3).atStartOfDay(zone),
            Repeat.NEVER, null, "", "To-do from Thoughts: finish or change it there.\n\nthoughts-todo:7"))

        val items = load()
        val dentist = items.single { it.title == "Dentist" }
        assertEquals(Kind.EVENT, dentist.kind)
        assertEquals("Bern", dentist.location)
        assertEquals(Kind.REMINDER, items.first { it.title == "Pills" }.kind)
        assertTrue("a daily reminder shows on many days", items.count { it.title == "Pills" } >= 25)
        val todo = items.single { it.title == "☐ Call Anna" }
        assertEquals(Kind.TODO, todo.kind)
        assertEquals(day(2), Days.firstDay(todo, zone))
        assertEquals(day(2), Days.lastDay(todo, zone))
        assertEquals(listOf(0), store.alerts(bell))
        assertEquals(listOf(10), store.alerts(dentist.eventId))
    }

    @Test
    fun oneTimeOfARepeatingReminderCanGo() {
        val start = day(1).atTime(LocalTime.of(8, 0)).atZone(zone)
        store.insert(Draft(Kind.REMINDER, "Stretch", reminders, false, start, start, Repeat.DAILY, 0, "", ""))
        val before = load().filter { it.title == "Stretch" }
        val second = before.sortedBy { it.begin }[1]
        store.cancelOne(second)
        val after = load().filter { it.title == "Stretch" }
        assertEquals(before.size - 1, after.size)
        assertTrue(after.none { it.begin == second.begin })
        assertTrue(after.any { it.begin == before.sortedBy { it.begin }[0].begin })
    }

    @Test
    fun oneTimeOfAWeeklyAllDayEventCanGo() {
        val id = store.insert(Draft(Kind.EVENT, "Market", main, true, day(1).atStartOfDay(zone), day(2).atStartOfDay(zone),
            Repeat.WEEKLY, null, "", ""))
        val before = load().filter { it.eventId == id }.sortedBy { it.begin }
        assertTrue(before.size >= 4)
        store.cancelOne(before[1])
        store.cancelOne(before[2])
        val after = load().filter { it.eventId == id }.map { it.begin }
        assertEquals(listOf(before[0].begin) + before.drop(3).map { it.begin }, after.sorted())
    }

    @Test
    fun changingARepeatingEntryKeepsItsFirstDay() {
        val start = day(1).atTime(LocalTime.of(8, 0)).atZone(zone)
        val id = store.insert(Draft(Kind.REMINDER, "Water plants", reminders, false, start, start, Repeat.DAILY, 0, "", ""))
        // As the editor does for the time tapped on day 5: the series moves back to its first day.
        val tapped = day(5).atTime(LocalTime.of(18, 30)).atZone(zone)
        val first = CalendarStore.zoned(store.seriesStart(id)!!, zone).toLocalDate()
        val shift = java.time.temporal.ChronoUnit.DAYS.between(day(5), first)
        store.update(id, Draft(Kind.REMINDER, "Water the plants", reminders, false, tapped.plusDays(shift), tapped.plusDays(shift),
            Repeat.DAILY, 30, "", ""))
        val items = load().filter { it.eventId == id }.sortedBy { it.begin }
        assertTrue("still every day", items.size >= 25)
        assertEquals("Water the plants", items.first().title)
        assertEquals(day(1), Days.firstDay(items.first(), zone))
        assertEquals("18:30", Days.time(items.first().begin, zone))
        assertEquals(listOf(30), store.alerts(id))
    }

    @Test
    fun anEntryCanBeDeletedAndMoved() {
        val start = day(1).atTime(LocalTime.of(12, 0)).atZone(zone)
        val id = store.insert(Draft(Kind.EVENT, "Lunch", main, false, start, start.plusHours(1), Repeat.NEVER, null, "", ""))
        store.update(id, Draft(Kind.EVENT, "Lunch", reminders, false, start, start.plusHours(2), Repeat.NEVER, null, "", ""))
        val moved = load().single { it.eventId == id }
        assertEquals(reminders, moved.calendarId)
        assertEquals(2 * 3_600_000L, moved.end - moved.begin)
        store.delete(id)
        assertTrue(load().none { it.eventId == id })
    }

    @Test
    fun aCalendarMadeAfterTheChoiceIsShown() {
        val prefs = TempoPrefs(context)
        val calendars = store.calendars().filter { it.account == account }
        prefs.setShownCalendars(setOf(main), calendars.filter { it.id == main })
        val shown = prefs.shownCalendars(calendars)
        assertEquals(setOf(main, reminders), shown)
        prefs.setShownCalendars(setOf(main), calendars)
        assertEquals(setOf(main), prefs.shownCalendars(calendars))
        assertNotNull(store.remindersCalendar(calendars))
    }
}
