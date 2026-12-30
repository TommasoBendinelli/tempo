package org.tbend.tempo

import android.content.Context
import org.json.JSONArray
import java.time.LocalDate

/** What Tempo keeps on the phone: the calendars it shows, its hide rules, the last tab. */
class TempoPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("tempo", Context.MODE_PRIVATE)

    /**
     * The calendars to show: all but the ones the user unticked (until they choose, the ones Google Calendar
     * hides). Unticked ones are kept, not ticked ones, so a calendar made later (such as "Reminders") shows.
     */
    fun shownCalendars(calendars: List<Cal>): Set<Long> {
        val hidden = prefs.getStringSet(KEY_HIDDEN_CALENDARS, null)?.mapNotNull(String::toLongOrNull)?.toSet()
            ?: calendars.filter { !it.visible && !Kinds.isRemindersCalendar(it.name) }.map(Cal::id).toSet()
        return calendars.map(Cal::id).toSet() - hidden
    }

    fun setShownCalendars(ids: Set<Long>, calendars: List<Cal>) {
        val hidden = calendars.map(Cal::id).toSet() - ids
        prefs.edit().putStringSet(KEY_HIDDEN_CALENDARS, hidden.map(Long::toString).toSet()).apply()
    }

    fun hideRules(): List<HideRule> {
        val saved = prefs.getStringSet(KEY_RULES, emptySet()).orEmpty().mapNotNull { raw ->
            runCatching {
                val parts = JSONArray(raw)
                HideRule(HideScope.valueOf(parts.getString(0)), parts.getLong(1), parts.getString(2), parts.getString(3))
            }.getOrNull()
        }
        // Releases through 0.3 stored only eventId:begin@end. Keep these entries hidden after updating.
        val legacy = prefs.getStringSet(KEY_HIDDEN, emptySet()).orEmpty().mapNotNull { raw ->
            val key = raw.substringBefore('@')
            if (key.substringAfter(':').toLongOrNull() == null) null
            else HideRule(HideScope.ONCE, -1, key, "Previously hidden event")
        }
        return saved + legacy
    }

    fun hide(rule: HideRule) {
        val other = hideRules().filterNot {
            it.scope == rule.scope && it.calendarId == rule.calendarId && it.value == rule.value
        }
        saveRules(other + rule)
    }

    fun restore(selected: Set<HideRule>) = saveRules(hideRules().filterNot { it in selected })

    /** Shows one occurrence ("eventId:begin") hidden with Just this event again: Undo in Thoughts ([DayProvider]). */
    fun restoreOnce(key: String) = saveRules(hideRules().filterNot { it.scope == HideScope.ONCE && it.value == key })

    private fun saveRules(rules: List<HideRule>) {
        val encoded = rules.mapTo(mutableSetOf()) {
            JSONArray().put(it.scope.name).put(it.calendarId).put(it.value).put(it.label).toString()
        }
        prefs.edit().putStringSet(KEY_RULES, encoded).remove(KEY_HIDDEN).apply()
    }

    /** Reminders and to-dos in the Month too; off, they are only in Reminders. */
    var monthReminders: Boolean
        get() = prefs.getBoolean("month_reminders", false)
        set(value) = prefs.edit().putBoolean("month_reminders", value).apply()

    var carryReminders: Boolean
        get() = prefs.getBoolean("carry_reminders", true)
        set(value) {
            prefs.edit().putBoolean("carry_reminders", value)
                .putLong("carry_from", LocalDate.now().toEpochDay()).apply()
        }

    var carryFrom: LocalDate
        get() = LocalDate.ofEpochDay(prefs.getLong("carry_from", ReminderDates.firstDay.toEpochDay()))
            .coerceAtLeast(ReminderDates.firstDay)
        set(value) = prefs.edit().putLong("carry_from", value.toEpochDay()).apply()

    var tab: Int
        get() = prefs.getInt(KEY_TAB, 0)
        set(value) = prefs.edit().putInt(KEY_TAB, value).apply()

    var tabName: String?
        get() = prefs.getString(KEY_TAB_NAME, null)
        set(value) = prefs.edit().putString(KEY_TAB_NAME, value).apply()

    var lastEventCalendar: Long
        get() = prefs.getLong(KEY_EVENT_CALENDAR, -1)
        set(value) = prefs.edit().putLong(KEY_EVENT_CALENDAR, value).apply()

    var lastReminderCalendar: Long
        get() = prefs.getLong(KEY_REMINDER_CALENDAR, -1)
        set(value) = prefs.edit().putLong(KEY_REMINDER_CALENDAR, value).apply()

    private companion object {
        const val KEY_HIDDEN_CALENDARS = "hidden_calendars"
        const val KEY_HIDDEN = "hidden"
        const val KEY_TAB = "tab"
        const val KEY_TAB_NAME = "tab_name"
        const val KEY_EVENT_CALENDAR = "event_calendar"
        const val KEY_REMINDER_CALENDAR = "reminder_calendar"
        const val KEY_RULES = "hide_rules"
    }
}
