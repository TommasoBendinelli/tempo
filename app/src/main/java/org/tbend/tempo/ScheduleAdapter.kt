package org.tbend.tempo

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.R as M
import com.google.android.material.color.MaterialColors
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The Schedule's lines (see [Slot]): month pictures, week headings, entry cards with the date on the left, and now. */
class ScheduleAdapter(
    private val onOpen: (Item) -> Unit,
    private val onHide: (Item) -> Unit,
    /** A long press on a reminder ticks it Done (or Not done) instead of hiding it. */
    private val onDone: (Item, Boolean) -> Unit = { _, _ -> },
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    var slots: List<Slot> = emptyList()
        set(value) { field = value; notifyDataSetChanged() }
    var now: Long = System.currentTimeMillis()
    var today: LocalDate = LocalDate.now()
    var zone: ZoneId = ZoneId.systemDefault()

    override fun getItemCount() = slots.size

    override fun getItemViewType(position: Int) = when (slots[position]) {
        is Slot.Month -> TYPE_MONTH
        is Slot.Week -> TYPE_WEEK
        is Slot.Card -> TYPE_CARD
        is Slot.Now -> TYPE_NOW
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder = when (viewType) {
        TYPE_MONTH -> MonthHolder(parent.context)
        TYPE_WEEK -> WeekHolder(parent.context)
        TYPE_NOW -> NowHolder(parent.context)
        else -> CardHolder(parent.context)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val slot = slots[position]) {
            is Slot.Month -> (holder as MonthHolder).bind(slot)
            is Slot.Week -> (holder as WeekHolder).bind(slot)
            is Slot.Card -> (holder as CardHolder).bind(slot)
            is Slot.Now -> (holder as NowHolder).bind(slot)
        }
    }

    private fun Context.dp(v: Float) = v * resources.displayMetrics.density
    private fun Context.px(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(view: View, radius: Float) {
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) = outline.setRoundRect(0, 0, v.width, v.height, radius)
        }
        view.clipToOutline = true
    }

    /** The date on the left of a day's first line: "Mon" over "21", today's in a filled circle. */
    private inner class DateColumn(context: Context) : LinearLayout(context) {
        val weekday = TextView(context)
        val number = TextView(context)

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            weekday.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            weekday.gravity = Gravity.CENTER
            number.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            number.gravity = Gravity.CENTER
            addView(weekday, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(number, LayoutParams(context.px(40), context.px(40)))
        }

        fun bind(day: LocalDate?) {
            // Without a date the column keeps its width but no height, so short cards stay close together.
            weekday.visibility = if (day == null) GONE else VISIBLE
            number.visibility = weekday.visibility
            if (day == null) { contentDescription = null; return }
            val isToday = day == today
            val primary = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary)
            weekday.text = WEEKDAY.format(day)
            weekday.setTextColor(if (isToday) primary else MaterialColors.getColor(this, M.attr.colorOnSurfaceVariant))
            weekday.typeface = if (isToday) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            number.text = day.dayOfMonth.toString()
            number.setTextColor(if (isToday) MaterialColors.getColor(this, M.attr.colorOnPrimary)
                else MaterialColors.getColor(this, M.attr.colorOnSurface))
            number.background = if (isToday) GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(primary) } else null
            contentDescription = FULL_DATE.format(day)
        }
    }

    private inner class CardHolder(context: Context) : RecyclerView.ViewHolder(LinearLayout(context)) {
        private val date = DateColumn(context)
        private val card = FrameLayout(context)
        private val picture = View(context)
        private val texts = LinearLayout(context)
        private val title = TextView(context)
        private val time = TextView(context)
        private val place = TextView(context)

        init {
            (itemView as LinearLayout).apply {
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                orientation = LinearLayout.HORIZONTAL
                setPadding(context.px(4), context.px(4), context.px(16), context.px(4))
                addView(date, LinearLayout.LayoutParams(context.px(64), ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            texts.orientation = LinearLayout.VERTICAL
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            title.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            title.maxLines = 1
            title.ellipsize = TextUtils.TruncateAt.END
            title.compoundDrawablePadding = context.px(6)
            for (t in listOf(time, place)) {
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                t.maxLines = 1
                t.ellipsize = TextUtils.TruncateAt.END
            }
            texts.addView(title); texts.addView(time); texts.addView(place)
            card.addView(picture, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            card.addView(texts, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            rounded(card, context.dp(12f))
            card.foreground = TypedValue().let {
                context.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
                context.getDrawable(it.resourceId)
            }
            (itemView as LinearLayout).addView(card, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }

        fun bind(slot: Slot.Card) {
            val item = slot.item
            val context = itemView.context
            date.bind(if (slot.firstOfDay) slot.day else null)
            title.text = item.shownTitle + (slot.part?.let { " ($it)" } ?: "")
            val timeText = if (item.allDay) "" else Days.timeLabel(item, slot.day, zone)
            time.text = timeText
            time.visibility = if (timeText.isEmpty()) View.GONE else View.VISIBLE
            val metaText = listOfNotNull(
                item.withPerson?.label,
                item.location.takeIf { it.isNotBlank() && !(item.allDay && slot.scene == null) },
            ).joinToString(" · ")
            place.text = metaText
            place.visibility = if (metaText.isEmpty()) View.GONE else View.VISIBLE
            val scene = slot.scene
            val textColor: Int
            if (scene != null) {
                picture.visibility = View.VISIBLE
                picture.background = SceneDrawable(scene)
                card.background = null
                card.minimumHeight = context.px(128)
                (texts.layoutParams as FrameLayout.LayoutParams).gravity = Gravity.BOTTOM or Gravity.START
                texts.setPadding(context.px(16), context.px(12), context.px(16), context.px(14))
                textColor = Color.WHITE
                for (t in listOf(title, time, place)) t.setShadowLayer(context.dp(3f), 0f, context.dp(1f), 0x99000000.toInt())
            } else {
                picture.visibility = View.GONE
                picture.background = null
                if (item.kind == Kind.EVENT) {
                    card.background = GradientDrawable().apply { setColor(item.color) }
                } else {
                    // A reminder or to-do is a moment, not a block of time: a light card with an outline, not a filled one.
                    card.background = GradientDrawable().apply {
                        cornerRadius = context.dp(12f)
                        setColor(ColorUtils.setAlphaComponent(item.color, 0x26))
                        setStroke(context.dp(1.5f).toInt().coerceAtLeast(1), item.color)
                    }
                }
                card.minimumHeight = 0
                (texts.layoutParams as FrameLayout.LayoutParams).gravity = Gravity.CENTER_VERTICAL or Gravity.START
                val tall = !item.allDay
                texts.setPadding(context.px(16), context.px(if (tall) 10 else 11), context.px(16), context.px(if (tall) 10 else 11))
                textColor = when {
                    item.kind != Kind.EVENT -> MaterialColors.getColor(card, M.attr.colorOnSurface)
                    ColorUtils.calculateLuminance(item.color) > 0.5 -> 0xFF202124.toInt()
                    else -> Color.WHITE
                }
                for (t in listOf(title, time, place)) t.setShadowLayer(0f, 0f, 0f, 0)
            }
            texts.requestLayout()
            for (t in listOf(title, time, place)) t.setTextColor(textColor)
            val icon = when (item.kind) {
                Kind.REMINDER -> if (item.done) R.drawable.ic_done else R.drawable.ic_bell
                Kind.TODO -> R.drawable.ic_checkbox
                Kind.EVENT -> 0
            }
            title.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            // On a light reminder card the bell is in the calendar's colour; on a filled card or a picture, the text's.
            title.compoundDrawableTintList = ColorStateList.valueOf(
                if (item.kind != Kind.EVENT && scene == null) item.color else textColor)
            val past = item.end.coerceAtLeast(item.begin) < now && item.kind == Kind.EVENT
            card.alpha = if (past || item.done) 0.6f else 1f
            title.paintFlags = if (item.done) title.paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
                else title.paintFlags and android.graphics.Paint.STRIKE_THRU_TEXT_FLAG.inv()
            card.setOnClickListener { onOpen(item) }
            val reminder = item.kind == Kind.REMINDER
            card.setOnLongClickListener { if (reminder) onDone(item, !item.done) else onHide(item); true }
            androidx.core.view.ViewCompat.replaceAccessibilityAction(
                card, androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                if (!reminder) "Hide" else if (item.done) "Not done" else "Done"
            ) { view, _ -> view.performLongClick() }
            card.contentDescription = listOf(item.shownTitle, slot.part.orEmpty(), timeText, item.location).filter(String::isNotBlank).joinToString(", ")
        }
    }

    private inner class NowHolder(context: Context) : RecyclerView.ViewHolder(LinearLayout(context)) {
        private val date = DateColumn(context)
        private val dot = View(context)
        private val line = View(context)

        init {
            (itemView as LinearLayout).apply {
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(context.px(4), context.px(2), context.px(16), context.px(2))
                addView(date, LinearLayout.LayoutParams(context.px(64), ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(dot, LinearLayout.LayoutParams(context.px(12), context.px(12)))
                addView(line, LinearLayout.LayoutParams(0, context.px(2), 1f))
            }
            itemView.contentDescription = "Now"
        }

        fun bind(slot: Slot.Now) {
            date.bind(if (slot.firstOfDay) slot.day else null)
            val c = MaterialColors.getColor(itemView, M.attr.colorOnSurface)
            dot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c) }
            line.setBackgroundColor(c)
            // Alone on its day (nothing else today), it sits next to the date.
            (itemView as LinearLayout).gravity = if (slot.firstOfDay) Gravity.TOP else Gravity.CENTER_VERTICAL
            (dot.layoutParams as LinearLayout.LayoutParams).topMargin = if (slot.firstOfDay) itemView.context.px(34) else 0
            (line.layoutParams as LinearLayout.LayoutParams).topMargin = if (slot.firstOfDay) itemView.context.px(39) else 0
        }
    }

    private inner class WeekHolder(context: Context) : RecyclerView.ViewHolder(TextView(context)) {
        init {
            (itemView as TextView).apply {
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setPadding(context.px(68), context.px(14), context.px(16), context.px(4))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            }
        }

        fun bind(slot: Slot.Week) = (itemView as TextView).apply {
            text = Schedule.weekLabel(slot.first, slot.last)
            setTextColor(MaterialColors.getColor(this, M.attr.colorOnSurfaceVariant))
        }
    }

    private inner class MonthHolder(context: Context) : RecyclerView.ViewHolder(FrameLayout(context)) {
        private val picture = View(context)
        private val name = TextView(context)

        init {
            val frame = itemView as FrameLayout
            frame.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.px(112)).apply {
                setMargins(context.px(12), context.px(12), context.px(16), context.px(4))
            }
            rounded(frame, context.dp(16f))
            frame.addView(picture, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            name.typeface = Typeface.DEFAULT_BOLD
            name.setTextColor(Color.WHITE)
            name.setShadowLayer(context.dp(3f), 0f, context.dp(1f), 0x99000000.toInt())
            name.setPadding(context.px(18), 0, context.px(18), context.px(12))
            frame.addView(name, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START))
        }

        fun bind(slot: Slot.Month) {
            picture.background = SceneDrawable(Scene.season(slot.month))
            name.text = (if (slot.month.year == today.year) MONTH else MONTH_YEAR).format(slot.month)
        }
    }

    companion object {
        private const val TYPE_MONTH = 10
        private const val TYPE_WEEK = 11
        private const val TYPE_CARD = 12
        private const val TYPE_NOW = 13
        private val WEEKDAY = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)
        private val FULL_DATE = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
        private val MONTH = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)
        private val MONTH_YEAR = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
    }
}
