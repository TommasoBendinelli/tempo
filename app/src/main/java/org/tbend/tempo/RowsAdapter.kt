package org.tbend.tempo

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.widget.AppCompatButton
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import java.time.ZoneId

/** Day headings and entries: a colour bar (event), a bell (reminder) or a box (to-do), the time, and row actions. */
class RowsAdapter(
    private val onOpen: (Item) -> Unit,
    private val onReschedule: (Item) -> Unit,
    private val onHide: (Item) -> Unit,
    /** A reminder's button: Done, or Not done once it is (instead of Hide). */
    private val onDone: (Item, Boolean) -> Unit = { _, _ -> },
    private val onOpenBacklog: (BacklogItem) -> Unit = {},
    private val onNote: () -> Unit = {},
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    var rows: List<Row> = emptyList()
        set(value) { field = value; notifyDataSetChanged() }
    var now: Long = System.currentTimeMillis()
    var zone: ZoneId = ZoneId.systemDefault()
    /** When the reminders that wait for something last rang, by event. */
    var rang: Map<Long, Long> = emptyMap()
    /** The subgoals of the dated to-dos, by their id in Thoughts. */
    var todoSteps: Map<String, List<Step>> = emptyMap()

    override fun getItemCount() = rows.size

    override fun getItemViewType(position: Int) = when (rows[position]) {
        is Row.Header -> 0
        is Row.Entry, is Row.Backlog -> 1
        is Row.Note -> 2
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        when (viewType) {
            1 -> EntryHolder(parent)
            else -> object : RecyclerView.ViewHolder(TextView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                val dp = resources.displayMetrics.density
                if (viewType == 0) {
                    setPadding((16 * dp).toInt(), (18 * dp).toInt(), (16 * dp).toInt(), (4 * dp).toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = Typeface.DEFAULT_BOLD
                } else {
                    setPadding((16 * dp).toInt(), (12 * dp).toInt(), (16 * dp).toInt(), (4 * dp).toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                }
            }) {}
        }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is Row.Header -> (holder.itemView as TextView).apply {
                text = row.text
                setTextColor(MaterialColors.getColor(this,
                    if (row.today) androidx.appcompat.R.attr.colorPrimary else com.google.android.material.R.attr.colorOnSurfaceVariant))
            }
            is Row.Note -> (holder.itemView as TextView).apply {
                text = row.text
                setTextColor(MaterialColors.getColor(this, if (row.action) androidx.appcompat.R.attr.colorPrimary
                    else com.google.android.material.R.attr.colorOnSurfaceVariant))
                minHeight = if (row.action) (48 * resources.displayMetrics.density).toInt() else 0
                setOnClickListener { if (row.action) onNote() }
                isClickable = row.action
            }
            is Row.Entry -> (holder as EntryHolder).bind(row)
            is Row.Backlog -> (holder as EntryHolder).bindBacklog(row)
        }
    }

    private inner class EntryHolder(parent: ViewGroup) : RecyclerView.ViewHolder(LinearLayout(parent.context)) {
        private val root = itemView as LinearLayout
        private val dp = parent.resources.displayMetrics.density
        private val bar = View(parent.context)
        private val icon = ImageView(parent.context)
        private val title = TextView(parent.context)
        private val sub = TextView(parent.context)
        private val reschedule = ImageButton(parent.context)
        private val done = ImageButton(parent.context)
        private val hide = AppCompatButton(parent.context, null, androidx.appcompat.R.attr.borderlessButtonStyle)

        init {
            root.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            root.orientation = LinearLayout.HORIZONTAL
            root.gravity = Gravity.CENTER_VERTICAL
            root.minimumHeight = (60 * dp).toInt()
            root.setPadding((16 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt(), (4 * dp).toInt())
            root.background = TypedValue().let {
                parent.context.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
                parent.context.getDrawable(it.resourceId)
            }
            val marker = FrameLayout(parent.context)
            marker.addView(bar, FrameLayout.LayoutParams((5 * dp).toInt(), (34 * dp).toInt(), Gravity.CENTER))
            marker.addView(icon, FrameLayout.LayoutParams((22 * dp).toInt(), (22 * dp).toInt(), Gravity.CENTER))
            root.addView(marker, LinearLayout.LayoutParams((24 * dp).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT))
            val texts = LinearLayout(parent.context).apply { orientation = LinearLayout.VERTICAL }
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            title.maxLines = 2
            title.setTextColor(MaterialColors.getColor(title, com.google.android.material.R.attr.colorOnSurface))
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            sub.maxLines = 3
            sub.setTextColor(MaterialColors.getColor(sub, com.google.android.material.R.attr.colorOnSurfaceVariant))
            texts.addView(title)
            texts.addView(sub)
            root.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (14 * dp).toInt()
                marginEnd = (4 * dp).toInt()
            })
            val borderlessRipple = {
                TypedValue().let {
                    parent.context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true)
                    parent.context.getDrawable(it.resourceId)
                }
            }
            reschedule.setImageResource(R.drawable.ic_reschedule)
            reschedule.scaleType = ImageView.ScaleType.CENTER
            reschedule.setPadding(0, 0, 0, 0)
            reschedule.background = borderlessRipple()
            reschedule.imageTintList = ColorStateList.valueOf(MaterialColors.getColor(reschedule, com.google.android.material.R.attr.colorOnSurfaceVariant))
            root.addView(reschedule, LinearLayout.LayoutParams((40 * dp).toInt(), (48 * dp).toInt()))
            done.scaleType = ImageView.ScaleType.CENTER
            done.setPadding(0, 0, 0, 0)
            done.background = borderlessRipple()
            root.addView(done, LinearLayout.LayoutParams((40 * dp).toInt(), (48 * dp).toInt()))
            hide.text = "Hide"
            hide.isAllCaps = false
            hide.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            hide.setTextColor(MaterialColors.getColor(hide, androidx.appcompat.R.attr.colorPrimary))
            hide.setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
            hide.minWidth = (56 * dp).toInt()
            hide.minimumHeight = (48 * dp).toInt()
            root.addView(hide, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        fun bind(row: Row.Entry) {
            val item = row.item
            when (item.kind) {
                Kind.EVENT -> {
                    bar.visibility = View.VISIBLE
                    icon.visibility = View.GONE
                    bar.background = GradientDrawable().apply { cornerRadius = 3 * dp; setColor(item.color) }
                }
                Kind.REMINDER, Kind.TODO -> {
                    bar.visibility = View.GONE
                    icon.visibility = View.VISIBLE
                    icon.setImageResource(when {
                        item.done -> R.drawable.ic_done
                        item.kind == Kind.REMINDER && item.trigger?.isBacklog != true -> R.drawable.ic_bell
                        else -> R.drawable.ic_checkbox
                    })
                    icon.imageTintList = ColorStateList.valueOf(item.color)
                }
            }
            title.text = item.shownTitle
            val repeatLabel = when (val repeat = Repeat.of(item.rrule)) {
                Repeat.NEVER -> ""
                Repeat.OTHER -> "Repeats"
                else -> repeat.label
            }
            val calendarLabel = item.calendarName.takeUnless { it.trim().equals("local account", ignoreCase = true) }.orEmpty()
            sub.visibility = View.VISIBLE
            sub.text = listOf(
                item.trigger?.let { if (it.isBacklog) "" else waits(it, item) } ?: Days.timeLabel(item, row.day, zone),
                repeatLabel,
                item.withPerson?.label.orEmpty(),
                item.location,
                calendarLabel,
            ).filter(String::isNotBlank).joinToString(" · ") + if (item.done) "" else
                Steps.label(item.todoId?.let(todoSteps::get) ?: item.steps)?.let { "\n$it" }.orEmpty()
            if (sub.text.isEmpty()) sub.visibility = View.GONE
            root.alpha = if (item.done || item.end.coerceAtLeast(item.begin) < now && item.kind == Kind.EVENT) 0.55f else 1f
            title.paintFlags = if (item.done) title.paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
                else title.paintFlags and android.graphics.Paint.STRIKE_THRU_TEXT_FLAG.inv()
            root.setOnClickListener { onOpen(item) }
            reschedule.visibility = if (ReminderDates.canMove(item)) View.VISIBLE else View.GONE
            reschedule.contentDescription = "Reschedule " + item.shownTitle
            reschedule.setOnClickListener { onReschedule(item) }
            if (item.kind == Kind.REMINDER) {
                // A reminder is done, not hidden (24 Dec 2026).
                hide.visibility = View.GONE
                done.visibility = View.VISIBLE
                done.setImageResource(if (item.done) R.drawable.ic_undo else R.drawable.ic_done_action)
                done.imageTintList = ColorStateList.valueOf(MaterialColors.getColor(done,
                    if (item.done) com.google.android.material.R.attr.colorOnSurfaceVariant
                    else androidx.appcompat.R.attr.colorPrimary))
                done.contentDescription = (if (item.done) "Not done: " else "Done: ") + item.shownTitle
                done.setOnClickListener { onDone(item, !item.done) }
            } else {
                done.visibility = View.GONE
                hide.visibility = View.VISIBLE
                hide.text = "Hide"
                hide.contentDescription = "Hide ${item.shownTitle}"
                hide.setOnClickListener { onHide(item) }
            }
            root.contentDescription = item.shownTitle + ", " + sub.text
        }

        /** "When I arrive at Home · from Fri 1 Jan · rang Today · Sun 27 Dec, 18:02" */
        private fun waits(trigger: Trigger, item: Item): String {
            val today = java.time.LocalDate.now(zone)
            val first = Days.firstDay(item, zone)
            val rangAt = rang[item.eventId]?.takeUnless { item.done }
            return listOfNotNull(trigger.label, ("from " + Days.date(first, today)).takeIf { first > today },
                rangAt?.let { at -> "rang " + Days.date(java.time.Instant.ofEpochMilli(at).atZone(zone).toLocalDate(), today) + ", " + Days.time(at, zone) },
            ).joinToString(" · ")
        }

        fun bindBacklog(row: Row.Backlog) {
            val item = row.item
            bar.visibility = View.GONE
            icon.visibility = View.VISIBLE
            icon.setImageResource(R.drawable.ic_checkbox)
            icon.imageTintList = ColorStateList.valueOf(
                MaterialColors.getColor(icon, com.google.android.material.R.attr.colorOnSurfaceVariant),
            )
            title.text = item.title
            title.paintFlags = title.paintFlags and android.graphics.Paint.STRIKE_THRU_TEXT_FLAG.inv()
            val under = listOfNotNull(item.subtitle.takeIf(String::isNotBlank), Steps.label(item.steps)).joinToString("\n")
            sub.text = under
            sub.visibility = if (under.isEmpty()) View.GONE else View.VISIBLE
            root.alpha = 1f
            reschedule.visibility = View.GONE
            done.visibility = View.GONE
            hide.visibility = View.GONE
            root.setOnClickListener { onOpenBacklog(item) }
            root.contentDescription = if (under.isEmpty()) item.title else "${item.title}, $under"
        }
    }
}
