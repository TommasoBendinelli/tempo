package org.tbend.tempo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StepsTest {
    private val glue = listOf(Step("Buy glue", true), Step("Glue the leg"))
    private fun item(description: String, begin: Long = 100L, rrule: String? = null) =
        Item(1, 1, "Bed", begin, begin, false, 0, Kind.REMINDER, rrule, "", description, "local", true)

    @Test fun theyAreLinesOfTheText() {
        val text = Steps.with("Reminder from Tempo\n\nAsk Marco", glue)
        assertEquals("Reminder from Tempo\n\nAsk Marco\n☑ Buy glue\n☐ Glue the leg", text)
        assertEquals(glue, Steps.of(text))
        assertEquals("Ask Marco", item(text).note)
        assertEquals("Reminder from Tempo\n\nAsk Marco", Steps.with(text, emptyList()))
    }

    @Test fun theyStayWhereTheyWereAndTheOtherLinesToo() {
        val text = "Before\n- [x] Buy glue\n* [ ] Glue the leg\nAfter\nDone in Tempo: 5"
        assertEquals(glue, Steps.of(text))
        assertEquals("Before\n☐ Saw\nAfter\nDone in Tempo: 5", Steps.with(text, listOf(Step("Saw"))))
    }

    @Test fun aRepeatingReminderStartsAfreshEachTime() {
        val text = Steps.with("", glue, begin = 100L)
        assertEquals(glue, item(text, 100L, "FREQ=DAILY").steps)
        assertEquals(listOf(false, false), item(text, 200L, "FREQ=DAILY").steps.map(Step::done))
        assertEquals("", item(text).note)
        val next = Steps.with(text, listOf(Step("Buy glue"), Step("Glue the leg", true)), begin = 200L)
        assertEquals(listOf(false, false), Steps.of(next, 100L).map(Step::done))
        assertFalse(Steps.with(next, listOf(Step("Buy glue")), 200L).contains(Steps.FOR))
    }

    @Test fun doneAndSubgoalsLeaveEachOtherAlone() {
        val done = Done.with(Steps.with("Reminder from Thoughts\nx", glue), 100L, true, listOf(10))
        assertEquals(glue, item(done).steps)
        assertTrue(item(Steps.with(done, emptyList())).done)
    }

    @Test fun theTitleOfATodoIsNotASubgoal() {
        assertEquals(emptyList<Step>(), Steps.ofTodo("☐ Riparare letto"))
        val text = Steps.withTodo("Riparare letto", glue)
        assertEquals("Riparare letto\n☑ Buy glue\n☐ Glue the leg", text)
        assertEquals(glue, Steps.ofTodo(text))
        assertEquals("Riparare letto", Steps.withTodo(text, emptyList()))
        val long = Steps.withTodo("Bed\n\nIn the attic", glue)
        assertEquals("Bed\n\nIn the attic\n☑ Buy glue\n☐ Glue the leg", long)
        assertEquals("In the attic", Steps.noteOfTodo(long))
    }

    @Test fun labelsAndClean() {
        assertNull(Steps.label(emptyList()))
        assertEquals("1 of 2 · next: Glue the leg", Steps.label(glue))
        assertEquals("All 2 subgoals done", Steps.label(glue.map { it.copy(done = true) }))
        assertEquals("a b", Steps.clean(" ☐ a\n b "))
        assertNull(Steps.clean(" ☐ "))
    }

    @Test fun newNotesFromAnAgentKeepThem() {
        val text = Steps.with("Reminder from Tempo\n\nold", glue)
        val changed = AgentCommands.withNotes(text, "new")
        assertEquals(glue, Steps.of(changed))
        assertEquals("new", item(changed).note)
        assertTrue(changed.contains("☑ Buy glue\n☐ Glue the leg"))
    }

    @Test fun aListInTheNotesOfAnEventIsJustNotes() {
        val event = item("Bring:\n☐ Skis").copy(kind = Kind.EVENT)
        assertEquals("Bring:\n☐ Skis", event.note)
        assertEquals(emptyList<Step>(), event.steps)
        assertEquals("Bring:\n☐ Skis", event.copy(rrule = "FREQ=DAILY").ownDescription)
        assertEquals("new", AgentCommands.withNotes(event.description, "new", Kind.EVENT))
    }

    @Test fun oneTimeTakenOutOfASeriesHasItsOwnTicks() {
        val text = Steps.with("", glue, begin = 100L)
        assertEquals(glue, Steps.of(item(text, 100L, "FREQ=DAILY").ownDescription))
        assertEquals(listOf(false, false), Steps.of(item(text, 200L, "FREQ=DAILY").ownDescription).map(Step::done))
    }
}
