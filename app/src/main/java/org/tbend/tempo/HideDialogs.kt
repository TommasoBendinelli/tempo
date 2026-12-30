package org.tbend.tempo

import android.content.DialogInterface
import android.text.InputType
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executor

class HideDialogs(
    private val activity: AppCompatActivity,
    private val prefs: TempoPrefs,
    private val store: CalendarStore,
    private val executor: Executor,
    private val reload: () -> Unit,
) {
    private val zone = ZoneId.systemDefault()
    private val date = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private fun px(dp: Int) = (dp * activity.resources.displayMetrics.density).toInt()

    private fun apply(rule: HideRule) {
        prefs.hide(rule)
        reload()
    }

    fun choose(item: Item) {
        val options = buildList<Pair<String, () -> Unit>> {
            add("Just this event" to {
                val day = date.format(Days.firstDay(item, zone))
                val whenText = if (item.allDay) day else "$day · ${Days.time(item.begin, zone)}"
                apply(HideRule.once(item, "${item.shownTitle} · $whenText"))
            })
            if (item.seriesId != null) add("Entire series" to { apply(HideRule.series(item)) })
            add("All events with this title" to { apply(HideRule.title(item)) })
            if (suggestedWords(item.shownTitle).isNotEmpty()) {
                add("Similar titles…" to { similar(item) })
            }
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("Hide in Tempo\n${item.calendarName}")
            .setItems(options.map { it.first }.toTypedArray()) { _, which -> options[which].second() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun similar(item: Item) {
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(24), px(12), px(24), 0)
        }
        body.addView(TextView(activity).apply {
            text = "Hide current and future events in ${item.calendarName} whose titles contain all these words, in any order."
        })
        val inputLayout = TextInputLayout(activity).apply {
            hint = "Words in the title"
            setPadding(0, px(14), 0, px(12))
        }
        val input = TextInputEditText(inputLayout.context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine()
            setText(suggestedWords(item.shownTitle))
            setSelection(text?.length ?: 0)
        }
        inputLayout.addView(input)
        body.addView(inputLayout)
        val preview = TextView(activity).apply { setLineSpacing(px(3).toFloat(), 1f) }
        body.addView(preview)
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("Hide similar titles")
            .setView(ScrollView(activity).apply { addView(body) })
            .setPositiveButton("Hide matches") { _, _ ->
                HideRule.words(item, input.text.toString())?.let(::apply)
            }
            .setNegativeButton("Cancel", null).show()
        var sample: List<Item>? = null
        var failed = false
        fun update() {
            val rule = HideRule.words(item, input.text.toString())
            val matcher = rule?.let { HiddenEvents(listOf(it)) }
            val valid = matcher?.matches(item) == true
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled = valid && sample != null
            val entries = sample
            preview.text = when {
                rule == null -> "Enter at least one word."
                !valid -> "Use words from “${item.shownTitle}” to include this event."
                failed -> "Preview unavailable. Try opening this event again."
                entries == null -> "Checking titles…"
                else -> {
                    val matches = entries.filter(requireNotNull(matcher)::matches)
                    val names = matches.map { it.shownTitle }.distinct()
                    buildString {
                        append("Preview · ${matches.size} ${if (matches.size == 1) "event" else "events"}")
                        append("\nPast 3 months and next 12 months\n")
                        names.take(4).forEach { append("\n• $it") }
                        if (names.size > 4) append("\n+ ${names.size - 4} more titles")
                    }
                }
            }
        }
        input.doAfterTextChanged { update() }
        update()
        executor.execute {
            val result = runCatching {
                val today = LocalDate.now(zone)
                store.items(today.minusMonths(3).atStartOfDay(zone).toInstant().toEpochMilli(),
                    today.plusMonths(12).atStartOfDay(zone).toInstant().toEpochMilli(),
                    setOf(item.calendarId), store.calendars())
            }
            activity.runOnUiThread {
                if (!dialog.isShowing || activity.isDestroyed) return@runOnUiThread
                sample = result.getOrNull()
                failed = result.isFailure
                update()
            }
        }
    }

    fun manage(calendars: List<Cal>) {
        val rules = prefs.hideRules().sortedWith(compareBy({ it.scope }, { it.label.lowercase() }))
        val builder = MaterialAlertDialogBuilder(activity).setTitle("Hidden events")
        if (rules.isEmpty()) {
            builder.setMessage("Nothing is hidden in Tempo.").setPositiveButton("OK", null).show()
            return
        }
        val labels = rules.map { rule ->
            val calendar = calendars.find { it.id == rule.calendarId }?.name
            val scope = when (rule.scope) {
                HideScope.ONCE -> if (rule.calendarId == -1L) {
                    val time = Instant.ofEpochMilli(rule.value.substringAfter(':').toLong()).atZone(zone)
                    date.format(time)
                } else "One event"
                HideScope.SERIES -> "Entire series"
                HideScope.TITLE -> "Same title"
                HideScope.WORDS -> "All words"
            }
            rule.label + "\n" + listOfNotNull(scope, calendar).joinToString(" · ")
        }
        val selected = mutableSetOf<HideRule>()
        val dialog = builder.setMultiChoiceItems(labels.toTypedArray(), BooleanArray(rules.size)) { dlg, i, checked ->
            if (checked) selected += rules[i] else selected -= rules[i]
            (dlg as androidx.appcompat.app.AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).isEnabled = selected.isNotEmpty()
        }.setPositiveButton("Show selected") { _, _ -> prefs.restore(selected); reload() }
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Show all") { _, _ -> prefs.restore(rules.toSet()); reload() }.show()
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled = false
    }
}
