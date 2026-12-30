package org.tbend.tempo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WithPersonTest {
    private fun item(
        id: Long,
        calId: Long,
        title: String,
        begin: Long = 1000L,
        end: Long = 2000L,
        description: String = "",
    ) = Item(
        eventId = id,
        calendarId = calId,
        title = title,
        begin = begin,
        end = end,
        allDay = false,
        color = 0xFF039BE5.toInt(),
        kind = Kind.EVENT,
        rrule = null,
        location = "",
        description = description,
        calendarName = "",
        writable = calId == 1L,
    )

    @Test
    fun formatsAndParsesEmailOnly() {
        val person = WithPerson("carla@example.com", "carla@example.com")
        val line = person.line()
        assertEquals("With: carla@example.com", line)
        assertEquals(person, WithPerson.of(line))
        assertEquals("with carla@example.com", person.label)
    }

    @Test
    fun formatsAndParsesNamedPersonWithEmail() {
        val person = WithPerson("Carla", "carla@example.com")
        val text = WithPerson.with("Bring wine", person)
        assertEquals("Bring wine\n\nWith: Carla (carla@example.com)", text)
        assertEquals(person, WithPerson.of(text))
        assertEquals("Bring wine", item(1, 1, "Dinner", description = text).note)
    }

    @Test
    fun replacesExistingWithLineAndAllowsClearing() {
        val first = WithPerson.with("Notes\n\nWith: Alice", WithPerson("Carla", "b@example.com"))
        assertEquals("Notes\n\nWith: Carla (b@example.com)", first)
        assertEquals("Notes", WithPerson.with(first, null))
        assertNull(WithPerson.of("Notes"))
    }

    @Test
    fun findsCopyAndDedupesWhenBothCalendarsAreShown() {
        val mine = Cal(1, "me@gmail.com", 0xFF0B6E66.toInt(), "me@gmail.com", "com.google", writable = true, primary = true, visible = true, ownerAccount = "me@gmail.com")
        val carla = Cal(2, "Carla", 0xFFD81B60.toInt(), "me@gmail.com", "com.google", writable = false, primary = false, visible = true, ownerAccount = "carla@example.com")
        val rows = Calendars.classify(listOf(mine, carla)).associateBy { it.cal.id }

        val source = item(10, 2, "Dinner", begin = 5000L, end = 9000L)
        val copy = item(20, 1, "Dinner", begin = 5000L, end = 9000L, description = "With: Carla (carla@example.com)")
        val unrelated = item(30, 2, "Dentist", begin = 10000L, end = 12000L)

        val person = WithPerson.fromRow(rows.getValue(2))
        assertEquals(copy, WithPerson.findCopy(source, person, listOf(source, copy, unrelated), setOf(1L)))
        assertEquals(listOf(copy, unrelated), WithPerson.dedupe(listOf(source, copy, unrelated), rows))
    }
}
