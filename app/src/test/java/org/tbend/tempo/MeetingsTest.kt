package org.tbend.tempo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class MeetingsTest {
    private val zone = ZoneId.of("Europe/Zurich")
    private val mine = setOf(1L)
    private val me = setOf("alex", "meier")
    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()
    private fun event(title: String, calendar: Long = 1, description: String = "", kind: Kind = Kind.EVENT) =
        Item(5, calendar, title, at("2026-12-28T19:00"), at("2026-12-28T21:00"), false, 0, kind, null, "", description, "c", true)
    private fun names(e: Item, person: String = "Elio", guests: String = "") = Meetings.names(e, person, guests, mine, me)

    @Test fun aNameInTheTitleTheWithLineOrTheGuestsCounts() {
        assertTrue(names(event("Elio Alex Pranzo")))
        assertTrue(names(event("Cena da ELIO!")))
        assertTrue(names(event("Cena", description = "With: Elio Rossi (e@x.ch)")))
        assertTrue(names(event("Sync"), guests = "Anna a@x.ch\nElio Rossi e@x.ch"))
        assertTrue(names(event("Caffè con André"), "andre"))
        assertFalse(names(event("Lineare Algebra")))          // no part of a word
        assertFalse(names(event("Sync"), "Elio Rossi", "Elio Bianchi e@x.ch\nLuca Rossi l@x.ch"))  // one guest has both words
        assertFalse(names(event("Dare olio ad Elio", kind = Kind.REMINDER)))
    }

    @Test fun someoneElsesMeetingCountsOnlyWithTheUser() {
        assertTrue(names(event("Elio dinner with Alex", calendar = 2)))
        assertFalse(names(event("Lunch with Elio", calendar = 2)))
    }

    @Test fun ringsAnHourBeforeAndAtTheStart() {
        val e = listOf(event("Elio"))
        fun left(now: String) = Meetings.rings(e, at(now), zone).map { it.before }
        assertEquals(listOf(true, false), left("2026-12-28T10:00"))
        assertEquals(listOf(true, false), left("2026-12-28T18:40"))
        assertEquals(listOf(false), left("2026-12-28T19:10"))
        assertEquals(emptyList<Boolean>(), left("2026-12-28T19:31"))
        assertEquals(at("2026-12-28T18:00"), Meetings.rings(e, at("2026-12-28T10:00"), zone).first().at)
    }

    @Test fun theTriggerIsKeptInItsLine() {
        val t = Trigger(TriggerKind.MEET, "Elio", "Elio", every = true)
        assertEquals(t, Trigger.of("Reminder from Tempo\n\n" + t.line()))
        assertEquals("When I meet Elio", t.label)
        assertFalse(t.isPlace)
    }

    @Test fun skippedTimesMoveWithTheSeries() {
        assertEquals("20261228T050000Z,20270704T040000Z", AgentCommands.movedExdates("20261228T060000Z,20270704T050000Z", false, false, 0, java.time.LocalTime.of(6, 0), zone))
        assertEquals("20261229", AgentCommands.movedExdates("20261228", true, true, 1, null, zone))
        assertEquals(null, AgentCommands.movedExdates("TZID=X;20261228", false, false, 0, java.time.LocalTime.NOON, zone))
    }

    @Test fun newNotesKeepTempoLines() {
        val old = "Reminder from Tempo\n\nold note\n\nWith: Anna\n\nWhen in Tempo: meet; Elio; Elio; every"
        assertEquals("Reminder from Tempo\n\nnew\n\nWith: Anna\n\nWhen in Tempo: meet; Elio; Elio; every", AgentCommands.withNotes(old, "new"))
        assertEquals("new", AgentCommands.withNotes("a\nb", "new"))
    }
}
