package org.tbend.tempo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarsTest {
    private fun cal(
        id: Long,
        name: String,
        account: String,
        accountType: String = "com.google",
        ownerAccount: String = account,
        writable: Boolean = false,
        primary: Boolean = false,
    ) = Cal(
        id = id,
        name = name,
        color = 0xFF039BE5.toInt(),
        account = account,
        accountType = accountType,
        writable = writable,
        primary = primary,
        visible = true,
        ownerAccount = ownerAccount,
    )

    @Test
    fun groupsScreenshotCalendarsIntoMineAndPeople() {
        val all = listOf(
            cal(1, "local account", "local account", accountType = "LOCAL", writable = true),
            cal(2, "University Calendar", "Tide", accountType = "org.tbend.tide", ownerAccount = "uni"),
            cal(3, "me@example.com", "me@example.com", writable = true, primary = true),
            cal(4, "carla@example.com", "me@example.com", ownerAccount = "carla@example.com"),
            cal(5, "Office Calendar", "me@example.com", ownerAccount = "abc123@import.calendar.google.com"),
            cal(6, "Reminders", "me@example.com", ownerAccount = "xyz@group.calendar.google.com", writable = true),
            cal(7, "Holidays in Switzerland", "me@example.com", ownerAccount = "en.swiss#holiday@group.v.calendar.google.com"),
        )

        val groups = Calendars.groups(all)
        assertEquals(listOf(CalendarSection.MINE, CalendarSection.PEOPLE, CalendarSection.OTHER), groups.map { it.section })

        val mine = groups[0].rows
        assertEquals(listOf("My calendar", "Reminders", "Office Calendar", "University Calendar", "Local calendar"), mine.map { it.title })
        assertEquals("me@example.com", mine[0].subtitle)
        assertFalse(mine[0].titleIsEmail)
        assertTrue(mine[1].isReminders)
        assertEquals("Reminders · me@example.com", mine[1].subtitle)
        assertEquals("Tide", mine[3].subtitle)
        assertTrue(mine[4].isLocal)
        assertEquals("On this phone", mine[4].subtitle)

        val people = groups[1].rows
        assertEquals(listOf("carla@example.com"), people.map { it.title })
        assertEquals("Shared calendar", people[0].subtitle)
        assertTrue(people[0].titleIsEmail)
        assertEquals("C", people[0].initial)

        val other = groups[2].rows
        assertEquals(listOf("Holidays in Switzerland"), other.map { it.title })
        assertEquals("Holiday calendar", other[0].subtitle)
    }

    @Test
    fun detectsRenamedSharedPersonViaOwnerAccount() {
        val all = listOf(
            cal(1, "me@example.com", "me@example.com", writable = true, primary = true),
            cal(2, "Carla", "me@example.com", ownerAccount = "carla@example.com", writable = true),
        )
        val people = Calendars.groups(all).first { it.section == CalendarSection.PEOPLE }.rows
        assertEquals(1, people.size)
        assertEquals("Carla", people[0].title)
        assertEquals("carla@example.com", people[0].subtitle)
        assertEquals("C", people[0].initial)
        assertFalse(people[0].titleIsEmail)
    }

    @Test
    fun keepsSecondOwnedPrimaryAccountInMine() {
        val all = listOf(
            cal(1, "alice@gmail.com", "alice@gmail.com", writable = true, primary = true),
            cal(2, "alice@work.ch", "alice@work.ch", writable = true, primary = true),
            cal(3, "bob@example.com", "alice@gmail.com", ownerAccount = "bob@example.com"),
        )
        val groups = Calendars.groups(all)
        val mine = groups[0].rows
        assertEquals(listOf("alice@gmail.com", "alice@work.ch"), mine.map { it.title })
        assertEquals(listOf("Main calendar", "Main calendar"), mine.map { it.subtitle })
        val people = groups[1].rows
        assertEquals(listOf("bob@example.com"), people.map { it.title })
        assertEquals("Shared · alice@gmail.com", people[0].subtitle)
    }

    @Test
    fun detectsWritableSharedCalendarWithoutEmailName() {
        val all = listOf(
            cal(1, "me@gmail.com", "me@gmail.com", writable = true, primary = true),
            cal(2, "partner@gmail.com", "me@gmail.com", ownerAccount = "partner@gmail.com", writable = true),
        )
        val person = Calendars.groups(all).first { it.section == CalendarSection.PEOPLE }.rows.single()
        assertEquals("Shared · Can edit", person.subtitle)
    }

    @Test
    fun contactsCalendarGoesToOther() {
        val all = listOf(
            cal(1, "me@gmail.com", "me@gmail.com", writable = true, primary = true),
            cal(2, "Birthdays", "me@gmail.com", ownerAccount = "addressbook#contacts@group.v.calendar.google.com"),
        )
        val other = Calendars.groups(all).first { it.section == CalendarSection.OTHER }.rows.single()
        assertEquals("Birthdays & contacts", other.subtitle)
    }

    @Test
    fun omitsEmptySections() {
        val all = listOf(cal(1, "me@gmail.com", "me@gmail.com", writable = true, primary = true))
        val groups = Calendars.groups(all)
        assertEquals(listOf(CalendarSection.MINE), groups.map { it.section })
    }
}
