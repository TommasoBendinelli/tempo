package org.tbend.tempo

import org.junit.Assert.*
import org.junit.Test

class HiddenEventsTest {
    private val event = Item(12, 2, "TL:.HOLIDAYS", 100, 200, true, 0, Kind.EVENT,
        null, "", "", "Work", false)

    @Test fun completionHidesOnlyThatOccurrenceUntilReopened() {
        val hidden = HiddenEvents(emptyList())
        val done = event.copy(kind = Kind.REMINDER, rrule = "FREQ=DAILY",
            description = Done.with("", event.begin, true))
        val next = done.copy(begin = 300L, end = 400L)
        val items = listOf(done, next, event, event.copy(kind = Kind.TODO))
        assertEquals(items.drop(1), items.filter { hidden.isVisible(it) })
        assertEquals(items, items.filter { hidden.isVisible(it, showCompleted = true) })
        assertTrue(hidden.isVisible(done.copy(description = Done.with(done.description, done.begin, false))))
    }

    @Test fun reviewingCompletedRemindersDoesNotRevealManuallyHiddenEntries() {
        val done = event.copy(kind = Kind.REMINDER, description = Done.with("", event.begin, true))
        val hidden = HiddenEvents(listOf(HideRule.once(done, "today")))
        assertFalse(hidden.isVisible(done, showCompleted = true))
        assertFalse(hidden.isVisible(event, showCompleted = true))
    }

    @Test fun oneOccurrenceAndLegacyKeys() {
        for (rule in listOf(HideRule.once(event, "today"), HideRule(HideScope.ONCE, -1, "12:100", "old"))) {
            val hidden = HiddenEvents(listOf(rule))
            assertTrue(hidden.matches(event))
            assertFalse(hidden.matches(event.copy(begin = 300)))
            assertFalse(hidden.matches(event.copy(eventId = 13)))
        }
    }

    @Test fun seriesIncludesRenamedExceptionsButNotUnrelatedEvents() {
        val weekly = event.copy(rrule = "FREQ=WEEKLY", seriesId = 12)
        val moved = event.copy(eventId = 85, seriesId = 12, title = "Moved", begin = 300)
        val hidden = HiddenEvents(listOf(HideRule.series(moved)))
        assertTrue(hidden.matches(weekly))
        assertTrue(hidden.matches(moved))
        assertFalse(hidden.matches(weekly.copy(seriesId = 13)))
        assertFalse(hidden.matches(weekly.copy(calendarId = 3)))
    }

    @Test fun titleIsScopedAndDistinguishesExtraWords() {
        val hidden = HiddenEvents(listOf(HideRule.title(event)))
        assertTrue(hidden.matches(event.copy(title = " tl:.Holidays ", eventId = 42)))
        assertFalse(hidden.matches(event.copy(title = "TL:.Other HOLIDAYS")))
        assertFalse(hidden.matches(event.copy(calendarId = 1)))
    }

    @Test fun holidayVariantsIncludeFutureEntriesWithinOneCalendar() {
        val input = suggestedWords(event.title)
        assertEquals("TL HOLIDAYS", input)
        val hidden = HiddenEvents(listOf(requireNotNull(HideRule.words(event, input))))
        assertTrue(hidden.matches(event))
        assertTrue(hidden.matches(event.copy(title = "TL:.Winter HOLIDAYS", eventId = 55)))
        assertTrue(hidden.matches(event.copy(title = "Holidays — TL (2027)", begin = 5000)))
        assertFalse(hidden.matches(event.copy(title = "ATL:.HOLIDAYS")))
        assertFalse(hidden.matches(event.copy(title = "TL:.Planning")))
        assertFalse(hidden.matches(event.copy(calendarId = 5)))
    }

    @Test fun editingWordsAndRestoringOneRule() {
        val one = HideRule.once(event, "one")
        val all = requireNotNull(HideRule.words(event, "HOLIDAYS"))
        val other = event.copy(title = "Company holidays", eventId = 2)
        assertTrue(HiddenEvents(listOf(one, all)).matches(other))
        assertFalse(HiddenEvents(listOf(one)).matches(other))
        assertTrue(HiddenEvents(listOf(one)).matches(event))
        assertFalse(HiddenEvents(emptyList()).matches(event))
    }

    @Test fun ignoreBlankMatchesAndNormaliseUnicodeAndNumbers() {
        assertNull(HideRule.words(event, " . - "))
        assertEquals("Zürich Meetup", suggestedWords("Zürich Meetup #12"))
        val hidden = HiddenEvents(listOf(requireNotNull(HideRule.words(event, "Zürich Meetup"))))
        assertTrue(hidden.matches(event.copy(title = "ZU\u0308RICH Meetup #13")))
    }
}
