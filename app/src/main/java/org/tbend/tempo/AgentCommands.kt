package org.tbend.tempo

import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract.Events
import org.json.JSONArray
import org.json.JSONObject
import org.tbend.agent.Agent
import org.tbend.agent.AgentCommand
import org.tbend.agent.AgentError
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * The calendar for the Tempo chat in Tide (user, 27 Dec 2026: "like an agent for my calendar"), over the agent API the
 * apps share. Unlike the other apps' commands these change data, because that is what the chat is for: only in the
 * user's own calendars, never guests or invitations. The chat asks before it deletes (gate/tempo_tools.py in Tide).
 * Tempo on the Mac (mac/) uses them too; it asks for "look", which adds what it draws with.
 * Times are the phone's local ones: "2026-12-28T19:00", or "2026-12-28" for a whole day.
 */
object AgentCommands {
    private const val MAX_DAYS = 400L
    private val RRULE = Regex("FREQ=(DAILY|WEEKLY|MONTHLY|YEARLY)(;[A-Z]+=[A-Z0-9,+-]+)*")
    private val zone: ZoneId get() = ZoneId.systemDefault()

    fun register() = Agent.register(
        AgentCommand("status", "look? (true: colours too)", "Now, the time zone, and the calendars: whose they are and whether Tempo may change them.",
            mainThread = false) { c, arg -> status(c, arg.optBoolean("look")) },
        AgentCommand("list_entries", "from, to (dates, both included), query? (words of title, place, notes or guests), kind? (event|reminder|todo), limit? (150), look? (true: colour, calendar_id and can_change too)",
            "Events, reminders and to-dos in all calendars, also other people's, in order of time.", mainThread = false) { c, arg -> list(c, arg) },
        AgentCommand("list_waiting", "look?", "Reminders without a time: they wait for a place, the car or a person, or for nothing (backlog: a to-do under \"No date\").", mainThread = false) { c, arg ->
            val store = readable(c)
            val all = store.calendars()
            JSONObject().put("items", JSONArray(store.conditional(all).filterNot(Item::done).map { json(it, all, look = arg.optBoolean("look")) }))
                .apply { problem(c)?.let { put("problem", it) } }
        },
        AgentCommand("find_meetings", "person", "The next entries (60 days) that name this person, as \"when I meet\" reminders see them.",
            mainThread = false) { c, arg ->
            readable(c)
            val all = CalendarStore(c).calendars()
            JSONObject().put("items", JSONArray(Triggers.meetings(c, text(arg, "person")).filter { it.end >= System.currentTimeMillis() }.map { json(it, all) }))
        },
        AgentCommand("get_entry", "id, look?", "One entry with its whole notes, guests and alerts.", mainThread = false) { c, arg ->
            val store = readable(c)
            val item = find(store, arg)
            json(item, store.calendars(), full = true, look = arg.optBoolean("look")).put("alerts_minutes_before", JSONArray(store.alerts(item.eventId)))
                .put("guests", JSONArray(guests(store, item)))
        },
        AgentCommand("create_entry", "kind (event|reminder), title, start (or for a reminder one of when_meeting: a name; when_at_shop: chains or kinds of shop, \"coop, migros\"; when_arriving, when_leaving: a place; or when_at_computer: true; or no_time: true, a to-do under \"No date\"), every_time? (true: whenever they arrive or leave, until done), days? (MO,TU,…) and hours? (07:00-22:00) for a place or shop, end? (none: it has only a start), calendar? (id), " +
            "rrule?, alert_minutes? (-1: none), location?, notes?, with?, subgoals? (texts, for a reminder)", "Adds an entry to one of the user's own calendars.", mainThread = false) { c, arg -> create(c, arg) },
        AgentCommand("update_entry", "id, scope? (one|all, for a repeating one), title?, start?, end? (the same as start: no end), location?, notes?, alert_minutes? (-1: none), rrule? (\"\": once)",
            "Changes only what is given.", mainThread = false) { c, arg -> update(c, arg) },
        AgentCommand("delete_entry", "id, scope? (one|all, for a repeating one)", "Deletes an entry.", mainThread = false) { c, arg ->
            val store = writable(c)
            val item = own(store, find(store, arg))
            if (one(item, arg)) store.cancelOne(item) else store.delete(item.eventId)
            done(c, JSONObject().put("deleted", json(item, store.calendars())))
        },
        AgentCommand("set_done", "id, done? (true)", "Ticks a reminder done, or not done.", mainThread = false) { c, arg ->
            val store = writable(c)
            val item = own(store, find(store, arg))
            if (item.kind != Kind.REMINDER) throw AgentError("only a reminder can be done; a to-do is ticked in Thoughts")
            store.setDone(item, arg.optBoolean("done", true))
            if (item.trigger != null) Triggers.again(c, item.eventId)
            done(c, JSONObject().put("id", item.key).put("title", item.shownTitle).put("done", arg.optBoolean("done", true)))
        },
        AgentCommand("set_subgoals", "id, subgoals (all of them, in order: [{text, done?}] or texts; [] for none)",
            "Replaces a reminder's subgoals. Of a repeating one every time has the same list, ticked for this time only.", mainThread = false) { c, arg ->
            val store = writable(c)
            val item = own(store, find(store, arg))
            if (item.kind != Kind.REMINDER) throw AgentError("only a reminder has subgoals here")
            store.setSteps(item, steps(arg) ?: throw AgentError("give subgoals"))
            done(c, json(find(store, arg), store.calendars()))
        },
    )

    private fun shop(c: Context, text: String): Trigger {
        val all = Shops.all(c)
        val terms = text.split(',').map(Shops::term).filter(String::isNotEmpty).distinct()
        val unknown = terms.filter { Shops.matching(all, it).isEmpty() }
        if (terms.isEmpty() || unknown.isNotEmpty())
            throw AgentError("no shop “${unknown.joinToString()}” in Switzerland's list; give a chain, or one of ${Shops.KINDS.keys.joinToString()}")
        return Trigger.shop(Shops.name(all, terms), terms)
    }

    /** A place named in Loci, or what the address lookup finds when that is only one. */
    private fun place(c: Context, text: String, kind: TriggerKind): Trigger {
        val words = Agent.fold(text).split(Regex("\\s+")).filter(String::isNotEmpty)
        val named = Triggers.lociPlaces(c)
        val spot = named.firstOrNull { Agent.fold(it.name) == Agent.fold(text) }
            ?: named.filter { place -> Agent.fold(place.name).let { n -> words.all { it in n } } }.singleOrNull()
            ?: runCatching { Triggers.find(c, text) }.getOrElse { throw AgentError("could not look up “$text”: the phone needs a connection for it") }.let { found ->
                when (found.size) {
                    0 -> throw AgentError("no place “$text” found; ask for the address. Named places: ${named.joinToString { it.name }}")
                    1 -> found[0].copy(name = found[0].address)
                    else -> throw AgentError("several places are called that; ask which, then give its address: ${found.joinToString("; ") { it.address }}")
                }
            }
        return Trigger(kind, spot.name, "${spot.latitude},${spot.longitude}")
    }

    private fun limits(trigger: Trigger, arg: JSONObject): Trigger {
        var out = trigger
        arg.optString("days").takeIf(String::isNotBlank)?.let { text ->
            out = out.copy(days = text.split(',').map { d ->
                java.time.DayOfWeek.entries.firstOrNull { d.trim().length >= 2 && it.name.startsWith(d.trim().uppercase()) } ?: throw AgentError("days are like MO,TU,SA")
            }.toSet().takeIf { it.size < 7 }.orEmpty())
        }
        arg.optString("hours").takeIf(String::isNotBlank)?.let { text ->
            val (from, to) = runCatching { text.split('-').map { LocalTime.parse(it.trim()) }.also { check(it.size == 2) } }.getOrElse { throw AgentError("hours are like 07:00-22:00") }
            out = if (from == to) out.copy(from = null, to = null) else out.copy(from = from, to = to)
        }
        return out
    }

    /** null: not given. */
    private fun steps(arg: JSONObject): List<Step>? {
        if (!arg.has("subgoals")) return null
        val list = arg.optJSONArray("subgoals") ?: throw AgentError("subgoals is a list")
        return (0 until list.length()).mapNotNull { i ->
            val one = list.optJSONObject(i)
            Steps.clean(one?.optString("text") ?: list.optString(i))?.let { Step(it, one?.optBoolean("done") == true) }
        }
    }

    private fun readable(c: Context) = CalendarStore(c).also { if (!it.canRead()) throw AgentError("Tempo may not read the calendar: allow it in Tempo") }
    private fun writable(c: Context) = readable(c).also { if (!it.canWrite()) throw AgentError("Tempo may not change the calendar: allow it in Tempo") }
    private fun text(arg: JSONObject, name: String) = arg.optString(name).trim().ifEmpty { throw AgentError("give $name") }

    private fun done(c: Context, result: JSONObject): JSONObject {
        Triggers.sync(c)
        CalendarStore(c).let { it.syncNow(it.calendars()) }
        return result
    }

    private fun status(c: Context, look: Boolean): JSONObject {
        val store = readable(c)
        val all = store.calendars()
        val shown = TempoPrefs(c).shownCalendars(all)
        return JSONObject().put("now", LocalDateTime.now(zone).truncatedTo(ChronoUnit.MINUTES).toString()).put("time_zone", zone.id)
            .put("calendars", JSONArray(Calendars.classify(all).map {
                JSONObject().put("id", it.cal.id).put("name", it.title).put("about", it.subtitle).put("whose", whose(it))
                    .put("can_change", it.cal.writable && it.section == CalendarSection.MINE).put("shown_in_tempo", it.cal.id in shown)
                    .apply { if (look) put("color", hex(it.cal.color)) }
            }))
    }

    private fun whose(row: CalendarRow?) = when (row?.section) {
        CalendarSection.MINE -> "user"
        CalendarSection.PEOPLE -> row.title
        else -> "general"
    }

    private fun list(c: Context, arg: JSONObject): JSONObject {
        val store = readable(c)
        val from = day(text(arg, "from"))
        val to = day(arg.optString("to").ifBlank { from.toString() })
        if (to < from || ChronoUnit.DAYS.between(from, to) > MAX_DAYS) throw AgentError("to must be after from, at most $MAX_DAYS days")
        val all = store.calendars()
        val hidden = HiddenEvents(TempoPrefs(c).hideRules())
        val kind = arg.optString("kind").takeIf { it.isNotBlank() }?.let { k -> Kind.entries.firstOrNull { it.name.equals(k, true) } ?: throw AgentError("kind is event, reminder or todo") }
        val found = store.items(from.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), to.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli(),
            all.map(Cal::id).toSet(), all)
            .filter { !hidden.matches(it) && it.trigger == null && (kind == null || it.kind == kind) && Days.lastDay(it, zone) >= from && Days.firstDay(it, zone) <= to }
        val query = Agent.fold(arg.optString("query")).split(Regex("\\s+")).filter(String::isNotEmpty)
        val guests = if (query.isEmpty()) emptyMap() else store.guests(found.map(Item::eventId).toSet())
        val items = WithPerson.dedupe(found, Calendars.classify(all).associateBy { it.cal.id })
            .filter { item -> Agent.fold("${item.title} ${item.location} ${item.note} ${item.withPerson?.name.orEmpty()} ${guests[item.eventId].orEmpty()}").let { t -> query.all { it in t } } }
            .sortedWith(compareBy<Item> { Days.firstDay(it, zone) }.then(Days.order()))
        val limit = arg.optInt("limit", 150).coerceIn(1, 400)
        return JSONObject().put("items", JSONArray(items.take(limit).map { json(it, all, look = arg.optBoolean("look")) })).put("not_shown", (items.size - limit).coerceAtLeast(0))
    }

    private fun hex(color: Int) = String.format("#%06x", color and 0xFFFFFF)

    private fun json(item: Item, calendars: List<Cal>, full: Boolean = false, look: Boolean = false): JSONObject {
        val row = Calendars.classify(calendars).firstOrNull { it.cal.id == item.calendarId }
        val out = JSONObject().put("id", item.key).put("kind", item.kind.name.lowercase()).put("title", item.shownTitle)
        val trigger = item.trigger
        when {
            trigger != null -> { out.put("waits", trigger.label); if (trigger.isBacklog) out.put("backlog", true); if (trigger.kind == TriggerKind.COMPUTER) out.put("at_computer", true) }
            item.allDay -> out.put("start", Days.firstDay(item, zone).toString()).put("last_day", Days.lastDay(item, zone).toString())
            else -> {
                out.put("start", local(item.begin))
                if (item.end > item.begin) out.put("end", local(item.end))
            }
        }
        out.put("calendar", row?.title ?: item.calendarName).put("whose", whose(row))
        if (item.location.isNotBlank()) out.put("location", item.location)
        if (item.note.isNotBlank()) out.put("notes", if (full) item.note.take(6000) else item.note.take(160))
        item.withPerson?.let { out.put("with", it.name) }
        if (item.repeating) out.put("rrule", item.rrule)
        if (item.done) out.put("done", true)
        if (item.steps.isNotEmpty()) out.put("subgoals", JSONArray(item.steps.map { JSONObject().put("text", it.text).put("done", it.done) }))
        if (item.pending) out.put("invitation_not_answered", true)
        if (look) out.put("color", hex(item.color)).put("calendar_id", item.calendarId)
            .put("can_change", item.writable && item.kind != Kind.TODO && row?.section == CalendarSection.MINE)
        return out
    }

    private fun local(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).toLocalDateTime().truncatedTo(ChronoUnit.MINUTES).toString()

    /** Everyone but the user. */
    private fun guests(store: CalendarStore, item: Item): List<String> {
        val own = store.calendars().map { it.account.lowercase() }.toSet()
        return store.guests(setOf(item.eventId))[item.eventId].orEmpty().lines().filter { line -> line.isNotBlank() && line.lowercase().split(' ').none { it in own } }
    }

    private fun day(text: String): LocalDate = runCatching { LocalDate.parse(text.take(10)) }.getOrElse { throw AgentError("'$text' is not a date like 2026-12-28") }

    /** null time: the whole day. */
    private fun moment(text: String): Pair<LocalDate, ZonedDateTime?> =
        if (text.length == 10) day(text) to null
        else runCatching { LocalDateTime.parse(text.take(16)).atZone(zone) }.getOrElse { throw AgentError("'$text' is not a time like 2026-12-28T19:00") }.let { it.toLocalDate() to it }

    private fun find(store: CalendarStore, arg: JSONObject): Item {
        val id = text(arg, "id")
        val begin = id.substringAfter(':', "").toLongOrNull() ?: throw AgentError("the id is the one list_entries gives")
        val all = store.calendars()
        return (store.items(begin - 1, begin + 1, all.map(Cal::id).toSet(), all) + store.conditional(all)).firstOrNull { it.key == id }
            ?: throw AgentError("no entry $id any more; list them again")
    }

    private fun own(store: CalendarStore, item: Item): Item {
        val row = Calendars.classify(store.calendars()).firstOrNull { it.cal.id == item.calendarId }
        if (item.kind == Kind.TODO) throw AgentError("this to-do comes from Thoughts: change it there")
        if (row?.section != CalendarSection.MINE || !item.writable) throw AgentError("“${item.shownTitle}” is in ${row?.title ?: item.calendarName}, which Tempo only reads")
        return item
    }

    private fun one(item: Item, arg: JSONObject): Boolean {
        if (item.seriesId == null) return false
        return when (arg.optString("scope")) {
            "one" -> if (item.repeating) true else throw AgentError("this time was changed in Google Calendar: open it there")
            "all" -> if (item.repeating) false else throw AgentError("this time was changed on its own: give the id of another time of the series")
            else -> throw AgentError("it repeats: give scope one (only this time) or all")
        }
    }

    private fun rrule(arg: JSONObject): String? = arg.optString("rrule").trim().removePrefix("RRULE:").uppercase().ifEmpty { null }
        ?.also { if (!RRULE.matches(it)) throw AgentError("'$it' is not an RRULE like FREQ=WEEKLY;BYDAY=MO") }

    private fun create(c: Context, arg: JSONObject): JSONObject {
        val store = writable(c)
        val prefs = TempoPrefs(c)
        val kind = when (arg.optString("kind")) { "event" -> Kind.EVENT; "reminder" -> Kind.REMINDER; else -> throw AgentError("kind is event or reminder") }
        val title = text(arg, "title")
        val person = arg.optString("when_meeting").replace(';', ' ').trim()
        val given = listOf("when_meeting", "when_at_shop", "when_arriving", "when_leaving").filter { arg.optString(it).isNotBlank() } +
            listOf("no_time", "when_at_computer").filter { arg.optBoolean(it) }
        if ("no_time" in given && arg.optString("start").isNotBlank()) throw AgentError("give start or no_time, not both")
        if (given.size > 1) throw AgentError("give only one of ${given.joinToString()}")
        if (given.isNotEmpty() && kind != Kind.REMINDER) throw AgentError("only a reminder can wait for something")
        val trigger = when (given.firstOrNull()) {
            null -> null
            "when_meeting" -> {
                if (Meetings.words(person).isEmpty()) throw AgentError("a reminder waits for a person by name")
                Trigger(TriggerKind.MEET, person, person, every = true)
            }
            "no_time" -> Trigger.BACKLOG
            "when_at_computer" -> Trigger.COMPUTER
            "when_at_shop" -> limits(shop(c, arg.optString("when_at_shop")), arg)
            else -> limits(place(c, arg.optString(given[0]).trim(), if (given[0] == "when_arriving") TriggerKind.ARRIVE else TriggerKind.LEAVE), arg)
                .copy(every = arg.optBoolean("every_time"))
        }
        val all = store.calendars()
        val rows = Calendars.classify(all)
        val reminders = store.remindersCalendar(all)?.id
        val calendar = arg.optLong("calendar", -1).takeIf { it >= 0 }?.let { id ->
            rows.firstOrNull { it.cal.id == id && it.cal.writable && it.section == CalendarSection.MINE }?.cal ?: throw AgentError("Tempo can't add to calendar $id; status lists those with can_change")
        } ?: Calendars.defaultTarget(all, kind, if (kind == Kind.REMINDER) prefs.lastReminderCalendar else prefs.lastEventCalendar, reminders)
            ?: throw AgentError("there is no calendar Tempo may add to")
        val (date, time) = if (trigger != null) LocalDate.now(zone).let { it to it.atStartOfDay(zone) } else moment(text(arg, "start"))
        if (kind == Kind.REMINDER && time == null) throw AgentError("a reminder needs a time, like 2026-12-28T09:00")
        val steps = steps(arg).orEmpty()
        if (steps.isNotEmpty() && kind != Kind.REMINDER) throw AgentError("only a reminder has subgoals")
        val end = if (kind == Kind.REMINDER) time!! else end(arg, date, time) ?: time ?: date.plusDays(1).atStartOfDay(zone)
        val rule = if (trigger == null) rrule(arg) else null
        val marker = Kinds.TEMPO_REMINDER.takeIf { kind == Kind.REMINDER && !Kinds.isRemindersCalendar(calendar.name) }
        val with = arg.optString("with").trim().takeIf(String::isNotEmpty)?.let { WithPerson(it, it.takeIf(Calendars::isEmail)) }
        val start = time ?: date.atStartOfDay(zone)
        val id = store.insert(Draft(kind = kind, title = title, calendarId = calendar.id, allDay = time == null, start = start, end = end,
            repeat = if (rule == null) Repeat.NEVER else Repeat.OTHER,
            alertMinutes = if (trigger != null) null else alert(arg, if (kind == Kind.REMINDER) 0 else if (time == null) null else 10),
            location = arg.optString("location"),
            description = listOfNotNull(marker, WithPerson.with(notes(arg.optString("notes")), with).ifBlank { null },
                Steps.with("", steps.map { it.copy(done = false) }).ifEmpty { null }, trigger?.line()).joinToString("\n\n"),
            keptRrule = rule))
        val begin = if (time == null) CalendarStore.utcMidnight(date) else start.toInstant().toEpochMilli()
        val out = JSONObject().put("id", "$id:$begin").put("title", title).put("calendar", rows.first { it.cal.id == calendar.id }.title)
        if (trigger == null) out.put("start", time?.let { local(begin) } ?: date.toString()) else {
            out.put("waits", trigger.label)
            if (trigger.kind == TriggerKind.MEET) {
                val next = Triggers.meetings(c, person).firstOrNull { it.end >= System.currentTimeMillis() }
                out.put("next_meeting", next?.let { json(it, all) } ?: "none in the calendar yet; it rings once an entry names $person")
            } else if (trigger.isBacklog) out.put("backlog", true)
            else if (trigger.kind == TriggerKind.SHOP) out.put("rings", "after about a minute at any of them, in all of Switzerland (beside home: on coming back), until it is done")
            else if (trigger.kind == TriggerKind.COMPUTER) out.put("rings", "while they use their Mac, once a day until it is done")
            else out.put("rings", trigger.ringsLabel)
            if (!trigger.isBacklog) problem(c)?.let { out.put("problem", it) }
        }
        return done(c, out)
    }

    /** Why the reminders that wait for a place or a person cannot ring now; null when they can. */
    private fun problem(c: Context): String? = when (Triggers.missing(c)) {
        Triggers.Need.LOCATE, Triggers.Need.LOCATE_ALWAYS -> "The phone's position is not allowed all the time yet, so nobody notices when the user gets to the place and " +
            "no message comes: the user must open Tempo → Reminders, tap the line about the position and choose Allow all the time"
        else -> null
    }

    private fun alert(arg: JSONObject, otherwise: Int?): Int? =
        if (!arg.has("alert_minutes") || arg.isNull("alert_minutes")) otherwise else arg.getInt("alert_minutes").takeIf { it in 0..40320 }

    /** The end as stored: for whole days the day after the last one. */
    private fun end(arg: JSONObject, date: LocalDate, time: ZonedDateTime?): ZonedDateTime? {
        val text = arg.optString("end").trim().ifEmpty { return null }
        val (day, at) = moment(text)
        if ((time == null) != (at == null)) throw AgentError("start and end are both times or both dates")
        val end = at ?: day.plusDays(1).atStartOfDay(zone)
        if (end < (time ?: date.atStartOfDay(zone))) throw AgentError("the end is before the start")
        return end
    }

    /** Lines Tempo reads as commands in a description must not come in through the notes. */
    private fun notes(text: String) = Item(0, 0, "", 0, 0, false, 0, Kind.EVENT, null, "", text, "", false).note

    private fun update(c: Context, arg: JSONObject): JSONObject {
        val store = writable(c)
        val item = own(store, find(store, arg))
        val before = json(item, store.calendars(), full = true)
        val single = one(item, arg)
        val values = ContentValues()
        if (arg.has("title")) values.put(Events.TITLE, text(arg, "title"))
        if (arg.has("location")) values.put(Events.EVENT_LOCATION, arg.optString("location").trim())
        if (arg.has("notes")) values.put(Events.DESCRIPTION, withNotes(if (single) item.ownDescription else item.description, notes(arg.optString("notes")), item.kind))
        val timed = arg.has("start") || arg.has("end") || arg.has("rrule")
        val planned = item.trigger?.isBacklog == true && arg.has("start")  // a to-do of the Backlog gets its time
        if (planned) values.put(Events.DESCRIPTION, (values.getAsString(Events.DESCRIPTION) ?: item.description).lines()
            .filterNot { it.trim().startsWith(Trigger.LINE) }.joinToString("\n").trim())
        if (timed && item.trigger != null && !planned) throw AgentError("it waits for something and has no time: delete it and add a new one")
        if (timed) times(store, item, arg, single, values)
        if (values.size() == 0 && !arg.has("alert_minutes")) throw AgentError("nothing to change was given")
        var id = item.eventId
        if (single) {
            // Only this time: it leaves the series and becomes an entry of its own.
            val zoneId = if (item.allDay) "UTC" else item.eventZone ?: zone.id
            val alerts = store.alerts(item.eventId)
            val copy = ContentValues().apply {
                put(Events.CALENDAR_ID, item.calendarId); put(Events.TITLE, item.title); put(Events.DESCRIPTION, item.ownDescription)
                put(Events.EVENT_LOCATION, item.location); put(Events.DTSTART, item.begin); put(Events.DTEND, item.end)
                put(Events.ALL_DAY, if (item.allDay) 1 else 0); put(Events.EVENT_TIMEZONE, zoneId)
                putAll(values)
            }
            id = store.insertRaw(copy)
            store.setAlert(id, alert(arg, alerts.firstOrNull()))
            store.cancelOne(item)
        } else {
            if (values.size() > 0) store.change(item.eventId, values)
            if (arg.has("alert_minutes") || planned) store.setAlert(item.eventId, alert(arg, if (planned) 0 else null))
        }
        val begin = values.getAsLong(Events.DTSTART)?.takeIf { single || !item.repeating } ?: item.begin
        return done(c, JSONObject().put("changed", "$id:$begin").put("before", before)
            .put("after", runCatching { json(find(store, JSONObject().put("id", "$id:$begin")), store.calendars(), full = true) }
                .getOrElse { "saved; list the entries again for its new times" }))
    }

    /** The new time columns: of this one time or a one-off as they are, of a series moved by as much as this time is. */
    private fun times(store: CalendarStore, item: Item, arg: JSONObject, single: Boolean, values: ContentValues) {
        val own = if (item.allDay) ZoneOffset.UTC else zone
        val (date, time) = if (arg.has("start")) moment(text(arg, "start")) else {
            val at = CalendarStore.zoned(item.begin, own)
            at.toLocalDate() to if (item.allDay) null else at
        }
        if (item.kind == Kind.REMINDER && time == null) throw AgentError("a reminder needs a time")
        val allDay = time == null
        val start = if (allDay) CalendarStore.utcMidnight(date) else time!!.toInstant().toEpochMilli()
        val end = when {
            item.kind == Kind.REMINDER -> start
            arg.has("end") -> end(arg, date, time)!!.let { if (allDay) CalendarStore.utcMidnight(it.toLocalDate()) else it.toInstant().toEpochMilli() }
            allDay == item.allDay -> start + (item.end - item.begin)
            allDay -> start + 86_400_000L
            else -> start
        }
        values.put(Events.ALL_DAY, if (allDay) 1 else 0)
        values.put(Events.EVENT_TIMEZONE, if (allDay) "UTC" else item.eventZone?.takeUnless { item.allDay } ?: zone.id)
        val asked = if (arg.has("rrule")) rrule(arg) else item.rrule
        if (single || asked == null) {
            values.put(Events.DTSTART, start)
            values.put(Events.DTEND, end)
            if (!single) { values.putNull(Events.RRULE); values.putNull(Events.DURATION) }
            return
        }
        val was = CalendarStore.zoned(item.begin, own).toLocalDate()
        val moved = ChronoUnit.DAYS.between(was, date)
        if (moved != 0L && !arg.has("rrule") && item.repeating) throw AgentError("moving every time to another day needs the new rrule too (now ${item.rrule})")
        val first = if (!item.repeating) date else
            CalendarStore.zoned(store.seriesStart(item.eventId) ?: item.begin, own).toLocalDate().plusDays(moved)
        values.put(Events.DTSTART, if (allDay) CalendarStore.utcMidnight(first) else first.atTime(time!!.toLocalTime()).atZone(zone).toInstant().toEpochMilli())
        values.putNull(Events.DTEND)
        values.put(Events.DURATION, CalendarStore.duration(end - start, allDay))
        values.put(Events.RRULE, asked)
        if (!item.repeating) return
        // The skipped times are kept by their exact moment: they move along, or they would come back.
        val (skipped, changedAlone) = store.exceptions(item.eventId)
        if (changedAlone) throw AgentError("some times of this series were changed on their own; change the whole series in Google Calendar")
        if (skipped.isNotEmpty()) values.put(Events.EXDATE, movedExdates(skipped, item.allDay, allDay, moved, time?.toLocalTime(), zone)
            ?: throw AgentError("this series skips times in a way Tempo can't move; change it in Google Calendar"))
    }

    /** null when one of them is written in a way Tempo does not know. */
    internal fun movedExdates(exdates: String, wasAllDay: Boolean, allDay: Boolean, days: Long, time: LocalTime?, zone: ZoneId): String? = runCatching {
        exdates.split(',').map(String::trim).filter(String::isNotEmpty).fold("") { all, text ->
            val day = when {
                text.length == 8 -> LocalDate.parse(text, DateTimeFormatter.BASIC_ISO_DATE)
                else -> LocalDateTime.parse(text, EXDATE).atZone(ZoneOffset.UTC).withZoneSameInstant(if (wasAllDay) ZoneOffset.UTC else zone).toLocalDate()
            }.plusDays(days)
            CalendarStore.withExdate(all, if (allDay) CalendarStore.utcMidnight(day) else day.atTime(time!!).atZone(zone).toInstant().toEpochMilli(), allDay)
        }
    }.getOrNull()

    private val EXDATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")

    /** [notes] in place of the old ones; the lines Tempo and Thoughts keep in the description stay. */
    internal fun withNotes(description: String, notes: String, kind: Kind = Kind.REMINDER): String {
        val old = Item(0, 0, "", 0, 0, false, 0, kind, null, "", description, "", false).note.lines().map(String::trim).toSet()
        val (steps, rest) = description.lines().map(String::trim).filter { it.isNotEmpty() && it !in old }.partition(Steps::isLine)
        val (head, tail) = rest.partition { it.startsWith(Kinds.THOUGHTS_REMINDER) || it.startsWith(Kinds.TEMPO_REMINDER) }
        return (head + listOf(notes.trim(), steps.joinToString("\n")).filter(String::isNotEmpty) + tail).joinToString("\n\n")
    }
}
