package org.tbend.tempo

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * The sheet that makes a new event or reminder, or changes one. A repeating entry is changed every
 * time it happens; it keeps its first date unless the user picks another one.
 */
class EditSheet(
    private val activity: AppCompatActivity,
    private val store: CalendarStore,
    private val prefs: TempoPrefs,
    private val calendars: List<Cal>,
    private val existing: Item?,
    day: LocalDate,
    startKind: Kind,
    private val background: (work: () -> Unit, done: (Throwable?) -> Unit) -> Unit,
    /** Asks Android for a permission; then whether it was given. */
    private val ask: (permission: String, then: (Boolean) -> Unit) -> Unit,
    /** What was done, and whether it is a reminder that waits for something ([Trigger]). */
    private val onSaved: (text: String, waits: Boolean) -> Unit,
) {
    private val zone = ZoneId.systemDefault()
    private val writable = calendars.filter(Cal::writable)
    private val today = LocalDate.now(zone)

    private var kind = existing?.kind ?: startKind
    private var date: LocalDate
    private var startTime: LocalTime
    private var endTime: LocalTime
    private var endDays = 0L
    /** An event may have only a start: a deadline, or a lunch nobody knows the end of. No hour is made up for it (user, 30 Dec 2026: "Why 1h?"). */
    private var hasEnd = existing?.let { !it.allDay && it.kind == Kind.EVENT && it.end > it.begin } ?: false
    private var allDay = existing?.allDay ?: false
    private var repeat = Repeat.of(existing?.rrule)
    private var alert: Int?
    private var calendarId: Long
    /** A reminder rings when [trigger] happens instead of at a time. */
    private var waits = existing?.trigger != null
    private var trigger: Trigger? = existing?.trigger

    private val dialog = BottomSheetDialog(activity)
    private val dp = activity.resources.displayMetrics.density
    private lateinit var titleBox: TextInputLayout
    private lateinit var titleField: TextInputEditText
    private lateinit var whereBox: TextInputLayout
    private lateinit var whereField: TextInputEditText
    private lateinit var notesField: TextInputEditText
    private lateinit var allDaySwitch: MaterialSwitch
    private lateinit var dateButton: MaterialButton
    private lateinit var startButton: MaterialButton
    private lateinit var endButton: MaterialButton
    private lateinit var dash: TextView
    private lateinit var repeatRow: TextView
    private lateinit var alertRow: TextView
    private lateinit var modeGroup: MaterialButtonToggleGroup
    private lateinit var whenRow: TextView
    private lateinit var daysRow: TextView
    private lateinit var hoursRow: TextView
    private lateinit var ringsRow: TextView
    private lateinit var calendarRow: TextView
    private lateinit var stepsView: StepsView

    init {
        if (existing != null) {
            val begin = CalendarStore.zoned(existing.begin, if (existing.allDay) ZoneOffset.UTC else zone)
            val end = CalendarStore.zoned(existing.end, if (existing.allDay) ZoneOffset.UTC else zone)
            date = begin.toLocalDate()
            startTime = begin.toLocalTime().truncatedTo(ChronoUnit.MINUTES)
            endTime = end.toLocalTime().truncatedTo(ChronoUnit.MINUTES)
            endDays = ChronoUnit.DAYS.between(begin.toLocalDate(), end.toLocalDate()).coerceAtLeast(0)
            if (existing.allDay) {
                startTime = LocalTime.of(9, 0)
                endTime = LocalTime.of(10, 0)
            }
            alert = store.alerts(existing.eventId).firstOrNull()
            if (existing.trigger != null) {
                if (existing.trigger.isBacklog) date = today
                startTime = nextHour(date)
                alert = defaultAlert(kind)
            }
            calendarId = existing.calendarId
        } else {
            date = day
            startTime = nextHour(day)
            endTime = startTime.plusHours(1)
            if (endTime.isBefore(startTime)) endTime = LocalTime.of(23, 59)
            alert = defaultAlert(kind)
            calendarId = defaultCalendar(kind)
        }
    }

    private fun nextHour(day: LocalDate): LocalTime {
        val now = LocalTime.now(zone)
        return if (day == today && now.hour < 23) now.truncatedTo(ChronoUnit.HOURS).plusHours(1) else LocalTime.of(9, 0)
    }

    private fun defaultAlert(kind: Kind): Int? = if (kind == Kind.REMINDER) 0 else 10

    private fun defaultCalendar(kind: Kind): Long {
        val reminders = store.remindersCalendar(calendars)
        if (kind == Kind.REMINDER) {
            reminders?.let { return it.id }
            writable.firstOrNull { it.id == prefs.lastReminderCalendar }?.let { return it.id }
        } else {
            writable.firstOrNull { it.id == prefs.lastEventCalendar && it.id != reminders?.id }?.let { return it.id }
        }
        return (writable.firstOrNull { it.primary && it.id != reminders?.id } ?: writable.firstOrNull { it.id != reminders?.id }
            ?: writable.firstOrNull())?.id ?: -1
    }

    fun show() {
        if (writable.isEmpty()) {
            MaterialAlertDialogBuilder(activity).setMessage("There is no calendar on this phone Tempo may add to.")
                .setPositiveButton("OK", null).show()
            return
        }
        dialog.setContentView(content())
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        refresh()
        dialog.show()
        if (existing == null) titleField.requestFocus()
    }

    private fun content(): View {
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(16), px(20), px(24))
        }
        if (existing == null) {
            val group = MaterialButtonToggleGroup(activity).apply { isSingleSelection = true; isSelectionRequired = true }
            val eventButton = toggleButton("Event")
            val reminderButton = toggleButton("Reminder")
            group.addView(eventButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            group.addView(reminderButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            group.check(if (kind == Kind.REMINDER) reminderButton.id else eventButton.id)
            group.addOnButtonCheckedListener { _, id, checked ->
                if (!checked) return@addOnButtonCheckedListener
                val newKind = if (id == reminderButton.id) Kind.REMINDER else Kind.EVENT
                if (newKind == kind) return@addOnButtonCheckedListener
                kind = newKind
                alert = defaultAlert(kind)
                calendarId = defaultCalendar(kind)
                refresh()
            }
            column.addView(group, matchWrap().apply { bottomMargin = px(12) })
        } else {
            column.addView(TextView(activity).apply {
                text = if (existing.repeating) "Change (every time it happens)" else "Change"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            }, matchWrap().apply { bottomMargin = px(12) })
        }

        titleBox = TextInputLayout(activity).apply { hint = "Title" }
        titleField = TextInputEditText(titleBox.context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setText(existing?.shownTitle.orEmpty())
        }
        titleBox.addView(titleField)
        column.addView(titleBox, matchWrap())

        modeGroup = MaterialButtonToggleGroup(activity).apply { isSingleSelection = true; isSelectionRequired = true }
        val timeButton = toggleButton("At a time")
        val whenButton = toggleButton("When…")
        modeGroup.addView(timeButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        modeGroup.addView(whenButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        modeGroup.check(if (waits) whenButton.id else timeButton.id)
        modeGroup.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            waits = id == whenButton.id
            refresh()
            if (waits && trigger == null) pickWhen()
        }
        column.addView(modeGroup, matchWrap().apply { topMargin = px(8) })
        whenRow = choiceRow { pickWhen() }
        column.addView(whenRow, matchWrap().apply { topMargin = px(4) })

        val dateRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        dateButton = outlined("") { pickDate() }
        allDaySwitch = MaterialSwitch(activity).apply {
            text = "All day"
            isChecked = allDay
            setOnCheckedChangeListener { _, checked -> allDay = checked; refresh() }
        }
        dateRow.addView(dateButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        dateRow.addView(allDaySwitch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = px(12)
        })
        column.addView(dateRow, matchWrap().apply { topMargin = px(8) })

        val timeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        startButton = outlined("") { pickTime(start = true) }
        endButton = outlined("") { pickEnd() }
        dash = TextView(activity).apply { text = "–"; setPadding(px(12), 0, px(12), 0) }
        timeRow.addView(startButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        timeRow.addView(dash)
        timeRow.addView(endButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        column.addView(timeRow, matchWrap())

        daysRow = choiceRow { pickDays() }
        hoursRow = choiceRow { pickHours() }
        ringsRow = choiceRow { pickRings() }
        column.addView(daysRow, matchWrap().apply { topMargin = px(4) })
        column.addView(hoursRow, matchWrap())
        column.addView(ringsRow, matchWrap())
        repeatRow = choiceRow { pickRepeat() }
        alertRow = choiceRow { pickAlert() }
        calendarRow = choiceRow { pickCalendar() }
        column.addView(repeatRow, matchWrap().apply { topMargin = px(4) })
        column.addView(alertRow, matchWrap())
        column.addView(calendarRow, matchWrap())

        whereBox = TextInputLayout(activity).apply { hint = "Where" }
        whereField = TextInputEditText(whereBox.context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setText(existing?.location.orEmpty())
        }
        whereBox.addView(whereField)
        column.addView(whereBox, matchWrap().apply { topMargin = px(4) })

        val notesBox = TextInputLayout(activity).apply { hint = "Notes" }
        notesField = TextInputEditText(notesBox.context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 1
            maxLines = 6
            setText(existing?.note.orEmpty())
        }
        notesBox.addView(notesField)
        column.addView(notesBox, matchWrap().apply { topMargin = px(8) })

        stepsView = StepsView(activity, existing?.steps.orEmpty(),
            MaterialColors.getColor(activity, androidx.appcompat.R.attr.colorPrimary, 0))
        column.addView(stepsView, matchWrap().apply { topMargin = px(16) })

        val save = MaterialButton(activity).apply {
            text = "Save"
            setOnClickListener { save(this) }
        }
        column.addView(save, matchWrap().apply { topMargin = px(16) })
        return ScrollView(activity).apply { addView(column) }
    }

    private fun refresh() {
        val event = kind == Kind.EVENT
        allDaySwitch.visibility = if (event) View.VISIBLE else View.GONE
        stepsView.visibility = if (event) View.GONE else View.VISIBLE
        val waiting = waiting()
        modeGroup.visibility = if (kind == Kind.REMINDER) View.VISIBLE else View.GONE
        whenRow.visibility = if (waiting) View.VISIBLE else View.GONE
        listOf(daysRow, hoursRow, ringsRow).forEach { it.visibility = if (waiting && trigger != null && trigger?.kind !in setOf(TriggerKind.MEET, TriggerKind.COMPUTER) && trigger?.isBacklog != true) View.VISIBLE else View.GONE }
        listOf(repeatRow, alertRow).forEach { it.visibility = if (waiting) View.GONE else View.VISIBLE }
        val timed = !(event && allDay) && !waiting
        startButton.visibility = if (timed) View.VISIBLE else View.GONE
        val showEnd = timed && event
        endButton.visibility = if (showEnd) View.VISIBLE else View.GONE
        dash.visibility = endButton.visibility
        (startButton.parent as View).visibility = if (timed) View.VISIBLE else View.GONE
        whereBox.visibility = if (event) View.VISIBLE else View.GONE
        dateButton.visibility = if (waiting && trigger?.isBacklog == true) View.GONE else View.VISIBLE
        dateButton.text = (if (waiting) "Starting " else "") + Days.date(date, today)
        startButton.text = (if (event) "" else "At ") + startTime.toString()
        endButton.text = if (!hasEnd) "No end" else (if (endDays > 0) Days.date(date.plusDays(endDays), today) + " " else "") + endTime.toString()
        repeatRow.text = label("Repeats", repeat.label)
        alertRow.text = label("Alert", Alerts.label(alert))
        whenRow.text = label("Remind me", trigger?.let { if (it.isBacklog) "No date: a to-do that just stays on the list" else it.whenLabel } ?: "Choose a place, a shop, a person, your computer or no date")
        daysRow.text = label("On", trigger?.daysLabel.orEmpty())
        hoursRow.text = label("Between", trigger?.hoursLabel.orEmpty())
        ringsRow.text = label("Rings", trigger?.ringsLabel.orEmpty())
        val calendar = writable.firstOrNull { it.id == calendarId }
        calendarRow.text = label("Calendar", calendar?.name ?: "Choose")
        calendarRow.setCompoundDrawablesRelative(dot(calendar?.color), null, null, null)
    }

    private fun pickDate() {
        val picker = MaterialDatePicker.Builder.datePicker()
            .setSelection(CalendarStore.utcMidnight(date))
            .build()
        picker.addOnPositiveButtonClickListener { millis ->
            date = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
            refresh()
        }
        picker.show(activity.supportFragmentManager, "date")
    }

    private fun pickEnd() {
        if (!hasEnd) { pickTime(start = false); return }
        MaterialAlertDialogBuilder(activity).setTitle("Ends").setItems(arrayOf("At another time", "No end")) { _, which ->
            if (which == 0) pickTime(start = false) else { hasEnd = false; refresh() }
        }.show()
    }

    private fun pickTime(start: Boolean) {
        val time = if (start) startTime else if (hasEnd) endTime else startTime.plusHours(1)
        val picker = MaterialTimePicker.Builder()
            .setTimeFormat(TimeFormat.CLOCK_24H)
            .setHour(time.hour)
            .setMinute(time.minute)
            .setTitleText(if (start) "Starts" else "Ends")
            .build()
        picker.addOnPositiveButtonClickListener {
            val picked = LocalTime.of(picker.hour, picker.minute)
            if (start) {
                // The end moves with the start, keeping the length.
                val length = if (hasEnd) ChronoUnit.MINUTES.between(startTime, endTime) + endDays * 24 * 60 else 0
                startTime = picked
                val end = LocalDateTime.of(date, picked).plusMinutes(length.coerceAtLeast(0))
                endTime = end.toLocalTime()
                endDays = ChronoUnit.DAYS.between(date, end.toLocalDate())
            } else {
                if (!hasEnd) endDays = 0
                endTime = picked
                if (endDays == 0L && endTime.isBefore(startTime)) endDays = 1
                hasEnd = endDays > 0 || endTime != startTime
            }
            refresh()
        }
        picker.show(activity.supportFragmentManager, "time")
    }

    private fun waiting() = kind == Kind.REMINDER && waits

    private fun choose(kind: TriggerKind, name: String, target: String) {
        trigger = trigger?.copy(kind = kind, name = name, target = target) ?: Trigger(kind, name, target)
        refresh()
    }

    private fun message(text: String) {
        MaterialAlertDialogBuilder(activity).setMessage(text).setPositiveButton("OK", null).show()
    }

    private fun pickWhen() {
        MaterialAlertDialogBuilder(activity).setTitle("Remind me")
            .setItems(arrayOf("When I arrive at a place", "When I leave a place", "When I’m at a shop", "When I get in the car (Bluetooth connects)", "When I meet someone", "When I’m at my computer", "No date: a to-do that just stays on the list")) { _, which ->
                when (which) {
                    0 -> pickPlace(TriggerKind.ARRIVE)
                    1 -> pickPlace(TriggerKind.LEAVE)
                    2 -> pickShops()
                    4 -> pickPerson()
                    5 -> { trigger = Trigger.COMPUTER; refresh() }
                    6 -> { trigger = Trigger.BACKLOG; refresh() }
                    else -> if (android.os.Build.VERSION.SDK_INT < 31) pickDevices() else ask(android.Manifest.permission.BLUETOOTH_CONNECT) { given ->
                        if (given) pickDevices() else message("Tempo can only notice the car if Android lets it see nearby devices.")
                    }
                }
            }.show()
    }

    private fun pickPlace(kind: TriggerKind) {
        var spots = emptyList<Triggers.Spot>()
        background({ spots = Triggers.lociPlaces(activity) }) {
            if (spots.isEmpty()) { pickAddress(kind); return@background }
            MaterialAlertDialogBuilder(activity).setTitle(if (kind == TriggerKind.ARRIVE) "When I arrive at" else "When I leave")
                .setItems((spots.map { it.name } + "Another address…").toTypedArray()) { _, which ->
                    val spot = spots.getOrNull(which)
                    if (spot == null) pickAddress(kind) else choose(kind, spot.name, "${spot.latitude},${spot.longitude}")
                }.show()
        }
    }

    private fun pickAddress(kind: TriggerKind) {
        val box = TextInputLayout(activity).apply { hint = "Address, or a shop and its town"; setPadding(px(24), px(8), px(24), 0) }
        val field = TextInputEditText(box.context).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS }
        box.addView(field)
        MaterialAlertDialogBuilder(activity).setTitle("Another address").setView(box).setNegativeButton("Cancel", null)
            .setPositiveButton("Search") { _, _ ->
                val text = field.text?.toString()?.trim().orEmpty()
                if (text.isEmpty()) return@setPositiveButton
                var found = emptyList<Triggers.Spot>()
                background({ found = Triggers.find(activity, text) }) { error ->
                    when {
                        error != null -> message("Couldn’t search: the phone needs a connection for it.")
                        found.isEmpty() -> message("Nothing found for “$text”.")
                        else -> MaterialAlertDialogBuilder(activity).setTitle("Which one?")
                            .setItems(found.map { it.address }.toTypedArray()) { _, which ->
                                found[which].let { choose(kind, it.name, "${it.latitude},${it.longitude}") }
                            }.show()
                    }
                }
            }.show()
    }

    private fun pickPerson() {
        val box = TextInputLayout(activity).apply {
            hint = "Name, as in your calendar"
            helperText = "Rings an hour before and at the start of a calendar entry that names them, until it’s done."
            setPadding(px(24), px(8), px(24), 0)
        }
        val field = TextInputEditText(box.context).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS }
        box.addView(field)
        MaterialAlertDialogBuilder(activity).setTitle("When I meet").setView(box).setNegativeButton("Cancel", null)
            .setPositiveButton("OK") { _, _ ->
                val name = field.text?.toString().orEmpty().replace(';', ' ').trim()
                if (Meetings.words(name).isNotEmpty()) {
                    trigger = Trigger(TriggerKind.MEET, name, name, every = true)
                    refresh()
                }
            }.show()
    }

    private fun pickShops() {
        // The usual chains, then the kinds of shop.
        val now = trigger?.takeIf { it.kind == TriggerKind.SHOP }?.terms.orEmpty()
        val terms = (listOf("supermarket", "coop", "migros", "denner", "aldi", "lidl") + Shops.KINDS.keys + now).distinct()
        var names = emptyList<String>()
        background({ val all = Shops.all(activity); names = terms.map { Shops.name(all, listOf(it)).replaceFirstChar(Char::uppercase) } }) {
            val checked = terms.map { it in now }.toBooleanArray()
            MaterialAlertDialogBuilder(activity).setTitle("When I’m at any")
                .setMultiChoiceItems(names.map { it.removePrefix("A ").removePrefix("An ").replaceFirstChar(Char::uppercase) }.toTypedArray(), checked) { _, which, on -> checked[which] = on }
                .setNegativeButton("Cancel", null)
                .setPositiveButton("OK") { _, _ ->
                    val picked = terms.indices.filter { checked[it] }
                    if (picked.isEmpty()) return@setPositiveButton
                    val name = picked.joinToString(" or ") { if (terms[it] in Shops.KINDS) Shops.KINDS.getValue(terms[it]) else names[it] }
                    trigger = trigger?.takeIf { it.kind == TriggerKind.SHOP }?.copy(name = name, target = picked.joinToString(",") { terms[it] })
                        ?: Trigger.shop(name, picked.map { terms[it] })
                    refresh()
                }.show()
        }
    }

    private fun pickDevices() {
        val devices = Triggers.devices(activity)
        if (devices.isEmpty()) { message("No paired Bluetooth devices. Is Bluetooth on?"); return }
        val chosen = trigger?.takeIf { it.kind == TriggerKind.CONNECT }?.addresses.orEmpty()
        val checked = devices.map { it.first in chosen }.toBooleanArray()
        MaterialAlertDialogBuilder(activity).setTitle("When one of these connects")
            .setMultiChoiceItems(devices.map { it.second }.toTypedArray(), checked) { _, which, on -> checked[which] = on }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("OK") { _, _ ->
                val picked = devices.filterIndexed { i, _ -> checked[i] }
                if (picked.isNotEmpty()) choose(TriggerKind.CONNECT, picked.joinToString(" or ") { it.second }, picked.joinToString(",") { it.first })
            }.show()
    }

    private fun pickDays() {
        val all = java.time.DayOfWeek.entries
        val now = trigger?.days.orEmpty()
        val checked = all.map { now.isEmpty() || it in now }.toBooleanArray()
        MaterialAlertDialogBuilder(activity).setTitle("Only on")
            .setMultiChoiceItems(all.map { it.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH) }.toTypedArray(), checked) { _, which, on ->
                checked[which] = on
            }.setNegativeButton("Cancel", null)
            .setPositiveButton("OK") { _, _ ->
                val days = all.filterIndexed { i, _ -> checked[i] }.toSet()
                trigger = trigger?.copy(days = if (days.size == 7) emptySet() else days)
                refresh()
            }.show()
    }

    private fun pickHours() {
        MaterialAlertDialogBuilder(activity).setTitle("Only between")
            .setItems(arrayOf("Any time", "Choose hours…")) { _, which ->
                if (which == 0) {
                    trigger = trigger?.copy(from = null, to = null)
                    refresh()
                } else pickHour("From", trigger?.from ?: LocalTime.of(8, 0)) { from ->
                    pickHour("Until", trigger?.to ?: LocalTime.of(20, 0)) { to ->
                        trigger = if (from == to) trigger?.copy(from = null, to = null) else trigger?.copy(from = from, to = to)
                        refresh()
                    }
                }
            }.show()
    }

    private fun pickHour(title: String, time: LocalTime, then: (LocalTime) -> Unit) {
        val picker = MaterialTimePicker.Builder().setTimeFormat(TimeFormat.CLOCK_24H).setHour(time.hour).setMinute(time.minute)
            .setTitleText(title).build()
        picker.addOnPositiveButtonClickListener { then(LocalTime.of(picker.hour, picker.minute)) }
        picker.show(activity.supportFragmentManager, "hour-$title")
    }

    private fun pickRings() {
        val now = trigger ?: return
        val choices = listOf(now.copy(every = false), now.copy(every = true))
        MaterialAlertDialogBuilder(activity).setTitle("Rings")
            .setSingleChoiceItems(choices.map { it.ringsLabel }.toTypedArray(), if (now.every) 1 else 0) { d, which ->
                trigger = choices[which]
                refresh()
                d.dismiss()
            }.show()
    }

    private fun pickRepeat() {
        val choices = Repeat.choices
        MaterialAlertDialogBuilder(activity).setTitle("Repeats")
            .setSingleChoiceItems(choices.map { it.label }.toTypedArray(), choices.indexOf(repeat)) { d, which ->
                repeat = choices[which]
                refresh()
                d.dismiss()
            }.show()
    }

    private fun pickAlert() {
        val choices = (Alerts.choices + listOfNotNull(alert)).distinct()
        MaterialAlertDialogBuilder(activity).setTitle("Alert")
            .setSingleChoiceItems(choices.map(Alerts::label).toTypedArray(), choices.indexOf(alert)) { d, which ->
                alert = choices[which]
                refresh()
                d.dismiss()
            }.show()
    }

    private fun pickCalendar() {
        MaterialAlertDialogBuilder(activity).setTitle("Calendar")
            .setSingleChoiceItems(writable.map { it.name }.toTypedArray(), writable.indexOfFirst { it.id == calendarId }) { d, which ->
                calendarId = writable[which].id
                refresh()
                d.dismiss()
            }.show()
    }

    private fun save(button: MaterialButton) {
        val title = titleField.text?.toString()?.trim().orEmpty()
        if (title.isEmpty()) {
            titleBox.error = "Give it a title"
            return
        }
        titleBox.error = null
        stepsView.finish()
        if (waiting() && trigger == null) { pickWhen(); return }
        val waits = waiting()
        val draft = draft(title)
        button.isEnabled = false
        val kindName = if (waits && trigger?.isBacklog == true) "To-do" else if (kind == Kind.REMINDER) "Reminder" else "Event"
        background({
            if (existing == null) store.insert(draft) else {
                store.update(existing.eventId, seriesDraft(draft))
                Triggers.again(activity.applicationContext, existing.eventId)
            }
        }) { error ->
            button.isEnabled = true
            if (error != null) {
                MaterialAlertDialogBuilder(activity).setTitle("Not saved")
                    .setMessage(error.message ?: error.toString()).setPositiveButton("OK", null).show()
                return@background
            }
            if (kind == Kind.REMINDER) prefs.lastReminderCalendar = calendarId else prefs.lastEventCalendar = calendarId
            dialog.dismiss()
            onSaved(if (existing == null) "$kindName added" else "$kindName changed", waits)
        }
    }

    private fun draft(title: String): Draft {
        val event = kind == Kind.EVENT
        val start = if (event && allDay || waiting()) date.atStartOfDay(zone) else date.atTime(startTime).atZone(zone)
        val end = when {
            !event -> start
            allDay -> date.plusDays(maxOf(1L, if (existing?.allDay == true) endDays else 1L)).atStartOfDay(zone)
            !hasEnd -> start
            else -> date.plusDays(endDays).atTime(endTime).atZone(zone).let { if (it.isAfter(start)) it else start }
        }
        return Draft(
            kind = kind,
            title = title,
            calendarId = calendarId,
            allDay = event && allDay,
            start = start,
            end = end,
            repeat = if (waiting()) Repeat.NEVER else repeat,
            alertMinutes = if (waiting()) null else alert,
            location = if (event) whereField.text?.toString().orEmpty() else "",
            description = description(notesField.text?.toString().orEmpty(), start),
            keptRrule = existing?.rrule,
        )
    }

    /** A repeating entry keeps its first date (not the one tapped) unless the user picked another date. */
    private fun seriesDraft(draft: Draft): Draft {
        val item = existing ?: return draft
        if (!item.repeating || draft.repeat == Repeat.NEVER) return draft
        val tapped = CalendarStore.zoned(item.begin, if (item.allDay) ZoneOffset.UTC else zone).toLocalDate()
        if (date != tapped) return draft
        val first = store.seriesStart(item.eventId) ?: return draft
        val firstDate = CalendarStore.zoned(first, if (item.allDay) ZoneOffset.UTC else zone).toLocalDate()
        val shift = ChronoUnit.DAYS.between(tapped, firstDate)
        return draft.copy(start = draft.start.plusDays(shift), end = draft.end.plusDays(shift))
    }

    /** [start]: when this time of it is, which its ticked subgoals belong to if it repeats. */
    private fun description(note: String, start: java.time.ZonedDateTime): String {
        val marker = when {
            kind != Kind.REMINDER -> null
            existing?.description?.trimStart()?.startsWith(Kinds.THOUGHTS_REMINDER) == true -> Kinds.THOUGHTS_REMINDER
            writable.firstOrNull { it.id == calendarId }?.let { Kinds.isRemindersCalendar(it.name) } == true -> null
            else -> Kinds.TEMPO_REMINDER
        }
        return listOfNotNull(
            marker,
            note.trim().ifBlank { null },
            Steps.with("", stepsView.steps, start.toInstant().toEpochMilli().takeIf { repeat != Repeat.NEVER && !waiting() })
                .takeIf { kind == Kind.REMINDER && it.isNotEmpty() },
            existing?.withPerson?.line(),
            trigger?.takeIf { waiting() }?.line(),
        ).joinToString("\n\n")
    }

    private fun toggleButton(text: String) =
        MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            id = View.generateViewId()
            this.text = text
        }

    private fun outlined(text: String, onClick: () -> Unit) =
        MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            this.text = text
            setOnClickListener { onClick() }
        }

    private fun choiceRow(onClick: () -> Unit) = TextView(activity).apply {
        setPadding(px(4), px(10), px(4), px(10))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        compoundDrawablePadding = px(12)
        background = TypedValue().let {
            activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
            activity.getDrawable(it.resourceId)
        }
        setOnClickListener { onClick() }
    }

    private fun label(name: String, value: String): CharSequence {
        val text = android.text.SpannableStringBuilder("$name\n$value")
        text.setSpan(android.text.style.ForegroundColorSpan(MaterialColors.getColor(calendarRow.takeIf { ::calendarRow.isInitialized } ?: titleBox,
            com.google.android.material.R.attr.colorOnSurfaceVariant)), 0, name.length, 0)
        text.setSpan(android.text.style.RelativeSizeSpan(0.8f), 0, name.length, 0)
        return text
    }

    private fun dot(color: Int?) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(ColorStateList.valueOf(color ?: 0))
        setBounds(0, 0, px(14), px(14))
    }

    private fun matchWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun px(value: Int) = (value * dp).toInt()
}
