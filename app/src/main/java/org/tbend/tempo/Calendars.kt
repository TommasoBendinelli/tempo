package org.tbend.tempo

/** How calendars are grouped in Tempo's calendar picker. */
enum class CalendarSection(val title: String) {
    MINE("My calendars"),
    PEOPLE("People"),
    OTHER("Other calendars"),
}

/** One calendar ready to display in the picker sheet. */
data class CalendarRow(
    val cal: Cal,
    val section: CalendarSection,
    val title: String,
    val subtitle: String,
    val titleIsEmail: Boolean,
    val isReminders: Boolean,
    val isLocal: Boolean,
    val initial: String,
)

/** A non-empty section of calendars in display order. */
data class CalendarGroup(
    val section: CalendarSection,
    val rows: List<CalendarRow>,
)

/** Classifies and formats device calendars so "my calendars" and "other people" are clearly separated. */
object Calendars {
    private const val LOCAL_ACCOUNT_TYPE = "LOCAL"
    private val EMAIL = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")

    fun isEmail(value: String): Boolean = EMAIL.matches(value.trim())

    fun isLocal(cal: Cal): Boolean =
        cal.accountType.equals(LOCAL_ACCOUNT_TYPE, ignoreCase = true) ||
            cal.account.trim().equals("local account", ignoreCase = true) ||
            cal.name.trim().equals("local account", ignoreCase = true)

    fun isSynthetic(cal: Cal): Boolean {
        val owner = cal.ownerAccount.trim().lowercase()
        return owner.endsWith("@group.v.calendar.google.com") ||
            owner.endsWith("@holiday.calendar.google.com")
    }

    private fun isGoogleCalendarDomain(email: String): Boolean {
        val lower = email.trim().lowercase()
        return lower.endsWith(".calendar.google.com") || lower.endsWith("@calendar.google.com")
    }

    fun isPerson(cal: Cal, ownAccounts: Set<String>): Boolean {
        if (cal.primary || isLocal(cal) || isSynthetic(cal)) return false
        val account = cal.account.trim().lowercase()
        val owner = cal.ownerAccount.trim().lowercase()
        val name = cal.name.trim().lowercase()
        val ownerIsOther = owner.isNotEmpty() && isEmail(owner) && !isGoogleCalendarDomain(owner) &&
            owner != account && owner !in ownAccounts
        val nameIsOther = name.isNotEmpty() && isEmail(name) && !isGoogleCalendarDomain(name) &&
            name != account && name !in ownAccounts
        return ownerIsOther || nameIsOther
    }

    fun initial(label: String): String {
        val first = label.trim().firstOrNull { it.isLetterOrDigit() } ?: '?'
        return first.uppercase()
    }

    fun groups(calendars: List<Cal>): List<CalendarGroup> {
        val rows = classify(calendars)
        return CalendarSection.entries.mapNotNull { section ->
            val items = rows.filter { it.section == section }
            if (items.isEmpty()) null else CalendarGroup(section, items)
        }
    }

    /** Chooses the user's own calendar to copy another person's or read-only entry into. */
    fun defaultTarget(calendars: List<Cal>, kind: Kind, preferredId: Long, remindersId: Long?): Cal? {
        val rows = classify(calendars)
        val mineWritable = rows.filter { it.section == CalendarSection.MINE && it.cal.writable }
        val pool = mineWritable.ifEmpty { rows.filter { it.cal.writable } }
        if (pool.isEmpty()) return null
        if (kind == Kind.REMINDER) {
            pool.firstOrNull { it.cal.id == remindersId }?.let { return it.cal }
            pool.firstOrNull { it.cal.id == preferredId }?.let { return it.cal }
        } else {
            pool.firstOrNull { it.cal.id == preferredId && it.cal.id != remindersId && !it.isLocal }?.let { return it.cal }
            pool.firstOrNull { it.cal.primary && it.cal.id != remindersId && !it.isLocal }?.let { return it.cal }
            pool.firstOrNull { it.cal.id != remindersId && !it.isLocal }?.let { return it.cal }
        }
        return pool.firstOrNull { it.cal.id != remindersId }?.cal ?: pool.first().cal
    }

    fun classify(calendars: List<Cal>): List<CalendarRow> {
        if (calendars.isEmpty()) return emptyList()
        val ownAccounts = buildSet {
            for (cal in calendars) {
                val account = cal.account.trim().lowercase()
                if (account.isNotEmpty() && isEmail(account)) add(account)
                if (cal.primary) {
                    val owner = cal.ownerAccount.trim().lowercase()
                    if (owner.isNotEmpty() && isEmail(owner) && !isGoogleCalendarDomain(owner)) add(owner)
                }
            }
        }
        val ownEmailAccountCount = ownAccounts.size
        val primaryCount = calendars.count { it.primary && !isLocal(it) }

        return calendars.map { cal ->
            val local = isLocal(cal)
            val reminders = Kinds.isRemindersCalendar(cal.name)
            val section = when {
                isSynthetic(cal) -> CalendarSection.OTHER
                isPerson(cal, ownAccounts) -> CalendarSection.PEOPLE
                else -> CalendarSection.MINE
            }
            val (title, subtitle) = labels(cal, section, local, reminders, primaryCount, ownEmailAccountCount)
            CalendarRow(
                cal = cal,
                section = section,
                title = title,
                subtitle = subtitle,
                titleIsEmail = isEmail(title),
                isReminders = reminders,
                isLocal = local,
                initial = initial(title),
            )
        }.sortedWith(
            compareBy<CalendarRow>(
                { it.section.ordinal },
                { !it.cal.primary },
                { !it.isReminders },
                { it.isLocal },
                { it.title.lowercase() },
                { it.subtitle.lowercase() },
            ),
        )
    }

    private fun labels(
        cal: Cal,
        section: CalendarSection,
        local: Boolean,
        reminders: Boolean,
        primaryCount: Int,
        ownEmailAccountCount: Int,
    ): Pair<String, String> {
        val rawName = cal.name.trim()
        val rawAccount = cal.account.trim()
        val rawOwner = cal.ownerAccount.trim()

        if (local) {
            val title = if (rawName.isBlank() ||
                rawName.equals("local account", ignoreCase = true) ||
                rawName.equals("local", ignoreCase = true)
            ) {
                "Local calendar"
            } else {
                rawName
            }
            return title to "On this phone"
        }

        return when (section) {
            CalendarSection.PEOPLE -> {
                val title = rawName.ifBlank { rawOwner }
                val ownerSubtitle = rawOwner.takeIf {
                    it.isNotEmpty() && !it.equals(title, ignoreCase = true) && isEmail(it) && !isGoogleCalendarDomain(it)
                }
                val subtitle = when {
                    ownerSubtitle != null -> ownerSubtitle
                    cal.writable -> "Shared · Can edit"
                    ownEmailAccountCount > 1 && rawAccount.isNotBlank() -> "Shared · $rawAccount"
                    else -> "Shared calendar"
                }
                title to subtitle
            }

            CalendarSection.OTHER -> {
                val title = rawName.ifBlank { "Calendar" }
                val owner = rawOwner.lowercase()
                val subtitle = when {
                    owner.contains("#holiday@") || owner.endsWith("@holiday.calendar.google.com") -> "Holiday calendar"
                    owner.contains("#contacts@") -> "Birthdays & contacts"
                    rawAccount.isNotBlank() && !rawAccount.equals(title, ignoreCase = true) -> rawAccount
                    else -> ""
                }
                title to subtitle
            }

            CalendarSection.MINE -> {
                if (cal.primary && (rawName.isBlank() || rawName.equals(rawAccount, ignoreCase = true))) {
                    if (primaryCount == 1) "My calendar" to rawAccount
                    else rawAccount.ifBlank { "My calendar" } to "Main calendar"
                } else {
                    val title = rawName.ifBlank { rawAccount.ifBlank { "Calendar" } }
                    val subtitle = when {
                        reminders && rawAccount.isNotBlank() -> "Reminders · $rawAccount"
                        reminders -> "Reminders & to-dos"
                        rawAccount.isNotBlank() && !rawAccount.equals(title, ignoreCase = true) -> rawAccount
                        else -> ""
                    }
                    title to subtitle
                }
            }
        }
    }
}
