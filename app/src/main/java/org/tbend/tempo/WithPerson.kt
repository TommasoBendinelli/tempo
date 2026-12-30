package org.tbend.tempo

/**
 * Who an entry is shared/done with, stored as one human-readable line in the entry description so both Tempo
 * and Google Calendar show it without sending an email invite:
 * `With: Carla (carla@example.com)` or `With: carla@example.com`.
 */
data class WithPerson(
    val name: String,
    val email: String? = null,
) {
    /** Stable lowercase comparison key (prefers email when available). */
    val key: String get() = (email?.takeIf(String::isNotBlank) ?: name).trim().lowercase()

    /** Compact inline label for rows and cards: "with Carla". */
    val label: String get() = "with $name"

    fun line(): String {
        val cleanName = name.trim()
        val cleanEmail = email?.trim()?.takeIf(String::isNotEmpty)
        return if (cleanEmail != null && !cleanEmail.equals(cleanName, ignoreCase = true)) {
            "$LINE $cleanName ($cleanEmail)"
        } else {
            "$LINE ${cleanEmail ?: cleanName}"
        }
    }

    companion object {
        const val LINE = "With:"
        private val NAMED_EMAIL = Regex("^(.+?)\\s*\\(([^\\s@()]+@[^\\s@()]+\\.[^\\s@()]+)\\)$")

        fun of(description: String?): WithPerson? {
            val raw = description.orEmpty().lines()
                .firstOrNull { it.trim().startsWith(LINE, ignoreCase = true) }
                ?.trim()
                ?.drop(LINE.length)
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?: return null
            val match = NAMED_EMAIL.matchEntire(raw)
            return if (match != null) {
                WithPerson(match.groupValues[1].trim(), match.groupValues[2].trim())
            } else if (Calendars.isEmail(raw)) {
                WithPerson(raw, raw)
            } else {
                WithPerson(raw, null)
            }
        }

        /** Builds a [WithPerson] from a calendar row in [CalendarSection.PEOPLE]. */
        fun fromRow(row: CalendarRow): WithPerson {
            val email = when {
                Calendars.isEmail(row.cal.ownerAccount) -> row.cal.ownerAccount.trim()
                Calendars.isEmail(row.cal.name) -> row.cal.name.trim()
                else -> null
            }
            val name = row.title.trim().ifBlank { email.orEmpty() }
            return WithPerson(name, email)
        }

        /** Returns [description] with [person]'s `With:` line set (replacing any previous one). */
        fun with(description: String?, person: WithPerson?): String {
            val rest = description.orEmpty().lines()
                .filterNot { it.trim().startsWith(LINE, ignoreCase = true) }
                .joinToString("\n")
                .trim()
            if (person == null) return rest
            return if (rest.isEmpty()) person.line() else rest + "\n\n" + person.line()
        }

        /**
         * Finds an already-copied entry in one of the user's [mineIds] calendars that matches [source]
         * from a person's calendar ([person]).
         */
        fun findCopy(source: Item, person: WithPerson, allItems: List<Item>, mineIds: Set<Long>): Item? =
            allItems.firstOrNull { candidate ->
                candidate.calendarId in mineIds &&
                    candidate.withPerson?.key == person.key &&
                    candidate.begin == source.begin &&
                    candidate.end == source.end &&
                    candidate.allDay == source.allDay &&
                    candidate.shownTitle.trim().equals(source.shownTitle.trim(), ignoreCase = true)
            }

        /**
         * When both a person's event and the user's own `With:` copy are visible at the same time,
         * keep only the user's copy so the schedule doesn't show duplicates.
         */
        fun dedupe(items: List<Item>, rowsByCalendarId: Map<Long, CalendarRow>): List<Item> {
            val mineIds = rowsByCalendarId.values
                .filter { it.section == CalendarSection.MINE }
                .map { it.cal.id }
                .toSet()
            val mineCopies = items.asSequence()
                .filter { it.calendarId in mineIds && it.withPerson != null }
                .map { copyKey(it.withPerson!!.key, it) }
                .toSet()
            if (mineCopies.isEmpty()) return items
            return items.filterNot { item ->
                val row = rowsByCalendarId[item.calendarId] ?: return@filterNot false
                row.section == CalendarSection.PEOPLE && copyKey(fromRow(row).key, item) in mineCopies
            }
        }

        private fun copyKey(personKey: String, item: Item): String =
            "$personKey|${item.begin}|${item.end}|${item.allDay}|${item.shownTitle.trim().lowercase()}"
    }
}
