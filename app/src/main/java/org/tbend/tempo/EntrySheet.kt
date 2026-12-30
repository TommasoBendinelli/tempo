package org.tbend.tempo

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import com.google.android.material.R as M
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import java.time.LocalDate
import java.time.ZoneId

/**
 * Clean Material 3 bottom sheet for viewing a calendar entry, replacing the old plain-text AlertDialog.
 * On another person's calendar, offers "Add to my calendar" which copies the entry into the user's own
 * calendar tagged with `With: <person>`.
 */
class EntrySheet(
    private val activity: AppCompatActivity,
    private var item: Item,
    private val calendarRow: CalendarRow?,
    private val targetRow: CalendarRow?,
    private val person: WithPerson?,
    private val myCopy: Item?,
    private val zone: ZoneId,
    /** The subgoals, of the reminder or of the to-do in Thoughts; null: it has none to show. */
    private val steps: List<Step>?,
    private val onSteps: (Item, List<Step>) -> Unit,
    private val onEdit: (Item) -> Unit,
    private val onDelete: (Item) -> Unit,
    private val onDone: (Item, Boolean) -> Unit,
    private val onReschedule: (Item) -> Unit,
    private val onAddToMine: (Item, Cal, WithPerson?) -> Unit,
    private val onOpenCopy: (Item) -> Unit,
    private val onOpenThoughts: () -> Unit,
    private val onOpenGoogle: (Item) -> Unit,
) {
    private val dialog = BottomSheetDialog(activity)
    private val dp = activity.resources.displayMetrics.density
    private val today = LocalDate.now(zone)
    private var stepsView: StepsView? = null

    fun show() {
        dialog.setContentView(content())
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        dialog.show()
    }

    private fun content(): View {
        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        // Drag handle
        val handle = View(activity).apply {
            background = GradientDrawable().apply {
                cornerRadius = 2 * dp
                setColor(MaterialColors.getColor(activity, M.attr.colorOutlineVariant, Color.GRAY))
            }
        }
        root.addView(handle, LinearLayout.LayoutParams(px(36), px(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = px(12)
            bottomMargin = px(8)
        })

        // Scrollable header + details
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(6), px(20), px(12))
        }
        body.addView(header())
        body.addView(divider(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
            topMargin = px(16)
            bottomMargin = px(10)
        })

        // When
        val (whenMain, whenSub) = whenText()
        body.addView(infoRow("When", whenMain, whenSub))

        // Subgoals
        if (steps != null) {
            val canChange = item.kind == Kind.TODO || item.writable
            if (canChange || steps.isNotEmpty()) {
                val view = StepsView(activity, steps, item.color, canChange) { next ->
                    val before = item
                    // Change, Done and Reschedule on this sheet go on from here.
                    if (item.kind == Kind.REMINDER) item = item.copy(description = Steps.with(item.description, next, item.begin.takeIf { item.repeating }))
                    onSteps(before, next)
                }
                dialog.setOnDismissListener { view.finish() }
                stepsView = view
                body.addView(view, matchWrap().apply { topMargin = px(8); bottomMargin = px(8) })
            }
        }

        // Where
        if (item.location.isNotBlank()) {
            body.addView(infoRow("Where", item.location))
        }

        // Calendar
        val calName = calendarRow?.title ?: item.calendarName.ifBlank { "Calendar" }
        val calSub = calendarRow?.subtitle?.takeIf(String::isNotBlank)
        body.addView(infoRow("Calendar", calName, calSub, dotColor = item.color))

        // With person (on your own copied entry)
        item.withPerson?.let { who ->
            val sub = who.email?.takeIf { !it.equals(who.name, ignoreCase = true) }
            body.addView(infoRow("With", who.name, sub, initial = Calendars.initial(who.name), dotColor = item.color))
        }

        // Status banner when already copied from this person's calendar
        if (person != null && myCopy != null) {
            val statusColor = MaterialColors.getColor(activity, androidx.appcompat.R.attr.colorPrimary, item.color)
            val statusText = TextView(activity).apply {
                text = "Already in ${targetRow?.title ?: "your calendar"} · ${person.label}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(statusColor)
                setPadding(px(14), px(10), px(14), px(10))
                background = GradientDrawable().apply {
                    cornerRadius = 12 * dp
                    setColor(ColorUtils.setAlphaComponent(statusColor, 0x1A))
                }
            }
            body.addView(statusText, matchWrap().apply { topMargin = px(10) })
        }

        // Notes
        if (item.note.isNotBlank()) {
            val noteBox = TextView(activity).apply {
                text = item.note
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setLineSpacing(2 * dp, 1f)
                setTextColor(MaterialColors.getColor(this, M.attr.colorOnSurface))
                setPadding(px(14), px(12), px(14), px(12))
                background = GradientDrawable().apply {
                    cornerRadius = 12 * dp
                    setColor(ColorUtils.setAlphaComponent(
                        MaterialColors.getColor(activity, M.attr.colorOnSurface, Color.WHITE), 0x0F,
                    ))
                }
            }
            body.addView(noteLabel("Notes"), matchWrap().apply { topMargin = px(12); bottomMargin = px(4) })
            body.addView(noteBox, matchWrap())
        }

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(body)
        }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        root.addView(divider())
        root.addView(actions())
        return root
    }

    private fun header(): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }

        val badge = FrameLayout(activity)
        val color = item.color
        if (person != null) {
            badge.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
            }
            badge.addView(TextView(activity).apply {
                text = Calendars.initial(person.name)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(contrastOn(color))
                gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        } else if (item.kind == Kind.REMINDER || item.kind == Kind.TODO) {
            badge.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ColorUtils.setAlphaComponent(color, 0x26))
            }
            badge.addView(ImageView(activity).apply {
                setImageResource(when {
                    item.done -> R.drawable.ic_done
                    item.kind == Kind.REMINDER && item.trigger?.isBacklog != true -> R.drawable.ic_bell
                    else -> R.drawable.ic_checkbox
                })
                imageTintList = ColorStateList.valueOf(color)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }, FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER))
        } else {
            badge.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ColorUtils.setAlphaComponent(color, 0x26))
            }
            badge.addView(View(activity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                }
            }, FrameLayout.LayoutParams(px(14), px(14), Gravity.CENTER))
        }
        row.addView(badge, LinearLayout.LayoutParams(px(42), px(42)).apply { topMargin = px(2) })

        val titleCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(activity).apply {
            text = item.shownTitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(MaterialColors.getColor(this, M.attr.colorOnSurface))
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            if (item.done) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        })

        val chips = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val kindPill = when (item.kind) {
            Kind.TODO -> "To-do from Thoughts"
            Kind.REMINDER -> (if (item.trigger?.isBacklog == true) "To-do" else "Reminder") + if (item.done) " · Done" else ""
            Kind.EVENT -> null
        }
        kindPill?.let { chips.addView(pill(it, color)) }
        item.withPerson?.let { who ->
            chips.addView(pill(who.label, color), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { if (chips.childCount > 0) marginStart = px(6) })
        }
        if (person != null) {
            chips.addView(pill("Shared", color), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { if (chips.childCount > 0) marginStart = px(6) })
        }
        if (chips.childCount > 0) {
            titleCol.addView(chips, matchWrap().apply { topMargin = px(6) })
        }

        row.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = px(14)
        })
        return row
    }

    private fun pill(text: String, color: Int): TextView = TextView(activity).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(MaterialColors.getColor(activity, M.attr.colorOnSurface, Color.WHITE))
        setPadding(px(9), px(3), px(9), px(3))
        background = GradientDrawable().apply {
            cornerRadius = 99 * dp
            setColor(ColorUtils.setAlphaComponent(color, 0x26))
        }
    }

    private fun infoRow(
        label: String,
        value: String,
        secondary: String? = null,
        dotColor: Int? = null,
        initial: String? = null,
    ): View {
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, px(6), 0, px(6))
        }
        col.addView(noteLabel(label))
        val valueRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (initial != null && dotColor != null) {
            valueRow.addView(TextView(activity).apply {
                text = initial
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(contrastOn(dotColor))
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(dotColor)
                }
            }, LinearLayout.LayoutParams(px(20), px(20)).apply { marginEnd = px(8) })
        } else if (dotColor != null) {
            valueRow.addView(View(activity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(dotColor)
                }
            }, LinearLayout.LayoutParams(px(10), px(10)).apply { marginEnd = px(10) })
        }
        val textCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        textCol.addView(TextView(activity).apply {
            text = value
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTextColor(MaterialColors.getColor(this, M.attr.colorOnSurface))
            maxLines = 2
            ellipsize = if (Calendars.isEmail(value)) TextUtils.TruncateAt.MIDDLE else TextUtils.TruncateAt.END
        })
        if (!secondary.isNullOrBlank()) {
            textCol.addView(TextView(activity).apply {
                text = secondary
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(MaterialColors.getColor(this, M.attr.colorOnSurfaceVariant))
                maxLines = 2
                ellipsize = if (Calendars.isEmail(secondary)) TextUtils.TruncateAt.MIDDLE else TextUtils.TruncateAt.END
            }, matchWrap().apply { topMargin = px(1) })
        }
        valueRow.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(valueRow, matchWrap().apply { topMargin = px(2) })
        return col
    }

    private fun noteLabel(text: String): TextView = TextView(activity).apply {
        this.text = text.uppercase()
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        letterSpacing = 0.08f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(MaterialColors.getColor(this, M.attr.colorOnSurfaceVariant))
    }

    private fun whenText(): Pair<String, String?> {
        val main = item.trigger?.let { it.label } ?: buildString {
            val first = Days.firstDay(item, zone)
            val last = Days.lastDay(item, zone)
            append(Days.date(first, today))
            if (item.allDay) {
                if (last != first) append(" – ").append(Days.date(last, today))
                append(" · All day")
            } else {
                append(" · ").append(Days.time(item.begin, zone))
                if (item.kind == Kind.EVENT && item.end > item.begin) {
                    append(" – ")
                    if (last != first) append(Days.date(last, today)).append(", ")
                    append(Days.time(item.end, zone))
                }
            }
        }
        val sub = when {
            item.trigger?.isBacklog == true -> "Stays on the list until it’s done"
            item.trigger != null -> "Starting " + Days.date(Days.firstDay(item, zone), today)
            else -> Repeat.of(item.rrule).takeIf { it != Repeat.NEVER }?.label
        }
        return main to sub
    }

    private fun actions(): View {
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(12), px(20), px(18))
        }
        val errorColor = MaterialColors.getColor(activity, androidx.appcompat.R.attr.colorError, 0xFFE53935.toInt())

        when {
            item.kind == Kind.TODO -> {
                col.addView(filledButton("Open Thoughts") { dialog.dismiss(); onOpenThoughts() }, matchWrap())
            }

            person != null -> {
                if (myCopy != null) {
                    col.addView(tonalButton("Open my copy") { dialog.dismiss(); onOpenCopy(myCopy) }, matchWrap())
                } else if (targetRow != null) {
                    col.addView(filledButton("Add to my calendar") {
                        dialog.dismiss()
                        onAddToMine(item, targetRow.cal, person)
                    }, matchWrap())
                    col.addView(TextView(activity).apply {
                        text = "Adds to ${targetRow.title} · ${person.label}"
                        gravity = Gravity.CENTER
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTextColor(MaterialColors.getColor(this, M.attr.colorOnSurfaceVariant))
                    }, matchWrap().apply { topMargin = px(6) })
                } else {
                    col.addView(filledButton("Close") { dialog.dismiss() }, matchWrap())
                }
            }

            item.writable -> {
                if (item.kind == Kind.REMINDER) {
                    val topRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    topRow.addView(
                        filledButton(if (item.done) "Mark not done" else "Done") {
                            dialog.dismiss()
                            onDone(item, !item.done)
                        },
                        LinearLayout.LayoutParams(0, px(46), 1f),
                    )
                    if (ReminderDates.canMove(item)) {
                        topRow.addView(
                            tonalButton("Reschedule") {
                                dialog.dismiss()
                                onReschedule(item)
                            },
                            LinearLayout.LayoutParams(0, px(46), 1f).apply { marginStart = px(10) },
                        )
                    }
                    col.addView(topRow, matchWrap())

                    val secondRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    secondRow.addView(
                        outlinedButton("Change") { dialog.dismiss(); onEdit(item) },
                        LinearLayout.LayoutParams(0, px(44), 1f),
                    )
                    secondRow.addView(
                        outlinedButton("Delete", textColor = errorColor) { dialog.dismiss(); onDelete(item) },
                        LinearLayout.LayoutParams(0, px(44), 1f).apply { marginStart = px(10) },
                    )
                    col.addView(secondRow, matchWrap().apply { topMargin = px(8) })
                } else {
                    val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    row.addView(
                        filledButton("Change") { dialog.dismiss(); onEdit(item) },
                        LinearLayout.LayoutParams(0, px(46), 1f),
                    )
                    row.addView(
                        outlinedButton("Delete", textColor = errorColor) { dialog.dismiss(); onDelete(item) },
                        LinearLayout.LayoutParams(0, px(46), 1f).apply { marginStart = px(10) },
                    )
                    col.addView(row, matchWrap())
                }
                if (item.repeating) {
                    col.addView(TextView(activity).apply {
                        text = "Change edits every occurrence · Delete can remove just this one"
                        gravity = Gravity.CENTER
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTextColor(MaterialColors.getColor(this, M.attr.colorOnSurfaceVariant))
                    }, matchWrap().apply { topMargin = px(8) })
                }
            }

            targetRow != null -> {
                col.addView(filledButton("Add to my calendar") {
                    dialog.dismiss()
                    onAddToMine(item, targetRow.cal, null)
                }, matchWrap())
            }

            else -> {
                col.addView(filledButton("Close") { dialog.dismiss() }, matchWrap())
            }
        }

        // Subtle secondary Google Calendar link at the bottom
        val google = MaterialButton(activity, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
            text = "Open in Google Calendar"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(MaterialColors.getColor(this, M.attr.colorOnSurfaceVariant))
            minHeight = px(36)
            minimumHeight = px(36)
            insetTop = 0
            insetBottom = 0
            setOnClickListener { dialog.dismiss(); onOpenGoogle(item) }
        }
        col.addView(google, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = px(6)
        })
        return col
    }

    private fun filledButton(text: String, onClick: () -> Unit) = MaterialButton(activity).apply {
        this.text = text
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
        insetTop = 0
        insetBottom = 0
        setOnClickListener { stepsView?.finish(); onClick() }
    }

    private fun tonalButton(text: String, onClick: () -> Unit) =
        MaterialButton(activity, null, M.attr.materialButtonTonalStyle).apply {
            this.text = text
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            insetTop = 0
            insetBottom = 0
            setOnClickListener { stepsView?.finish(); onClick() }
        }

    private fun outlinedButton(text: String, textColor: Int? = null, onClick: () -> Unit) =
        MaterialButton(activity, null, M.attr.materialButtonOutlinedStyle).apply {
            this.text = text
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            insetTop = 0
            insetBottom = 0
            textColor?.let {
                setTextColor(it)
                strokeColor = ColorStateList.valueOf(ColorUtils.setAlphaComponent(it, 0x66))
            }
            setOnClickListener { stepsView?.finish(); onClick() }
        }

    private fun divider() = View(activity).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
        setBackgroundColor(ColorUtils.setAlphaComponent(
            MaterialColors.getColor(activity, M.attr.colorOutlineVariant, Color.GRAY), 0x66,
        ))
    }

    private fun matchWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    private fun px(value: Int) = (value * dp).toInt()

    companion object {
        private fun contrastOn(color: Int): Int =
            if (ColorUtils.calculateLuminance(color) > 0.5) 0xFF202124.toInt() else Color.WHITE
    }
}
