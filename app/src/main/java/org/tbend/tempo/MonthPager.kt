package org.tbend.tempo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.util.AttributeSet
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.R as M
import com.google.android.material.color.MaterialColors
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * The months side by side, as in Google Calendar: a page follows the finger, the weekday names stay, and the
 * entries are chips in the days. Tap a day for its list.
 */
class MonthPager @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {
    var onDay: (LocalDate) -> Unit = {}
    /** The month a swipe (or [show]) goes to, told as soon as it is decided, before the page has stopped. */
    var onMonth: (YearMonth) -> Unit = {}
    /** The day whose list is open: outlined. */
    var picked: LocalDate? = null
        set(value) { field = value; redraw() }

    private var grids: Map<YearMonth, MonthGrid> = emptyMap()
    private var today: LocalDate = LocalDate.now()
    private val firstDay = WeekFields.of(Locale.getDefault()).firstDayOfWeek
    private val dp = resources.displayMetrics.density
    private val pages = mutableListOf<Page>()
    private val pager = ViewPager2(context)

    private val onSurface = MaterialColors.getColor(this, M.attr.colorOnSurface)
    private val muted = MaterialColors.getColor(this, M.attr.colorOnSurfaceVariant)
    private val primary = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary)
    private val onPrimary = MaterialColors.getColor(this, M.attr.colorOnPrimary)
    private val cellColor = MaterialColors.getColor(this, M.attr.colorSurface)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    private val weekdays = (0L until 7L).map { column ->
        TextView(context).apply {
            val day = firstDay.plus(column)
            text = day.getDisplayName(TextStyle.SHORT, Locale.getDefault())
            contentDescription = day.getDisplayName(TextStyle.FULL, Locale.getDefault())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = medium
            gravity = Gravity.CENTER
            maxLines = 1
        }
    }

    val month: YearMonth get() = monthAt(pager.currentItem)

    init {
        orientation = VERTICAL
        val header = LinearLayout(context).apply { setPadding((MARGIN * dp).toInt(), 0, (MARGIN * dp).toInt(), 0) }
        weekdays.forEach { header.addView(it, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)) }
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = (8 * dp).toInt()
            bottomMargin = (6 * dp).toInt()
        })
        // The activity remembers the month; the pager's own copy could disagree with it.
        pager.isSaveEnabled = false
        pager.adapter = Months()
        pager.setCurrentItem(positionOf(YearMonth.now()), false)
        // Both neighbours are drawn before the finger moves.
        pager.offscreenPageLimit = 1
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                colorWeekdays()
                onMonth(monthAt(position))
            }
        })
        addView(pager, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        colorWeekdays()
    }

    fun show(month: YearMonth, smooth: Boolean) {
        val position = positionOf(month)
        if (position != pager.currentItem) pager.setCurrentItem(position, smooth)
    }

    fun set(grids: Map<YearMonth, MonthGrid>, today: LocalDate) {
        this.grids = grids
        this.today = today
        colorWeekdays()
        redraw()
    }

    private fun redraw() = pages.forEach(Page::changed)

    private fun colorWeekdays() = weekdays.forEachIndexed { column, view ->
        val isToday = month == YearMonth.from(today) && firstDay.plus(column.toLong()) == today.dayOfWeek
        view.setTextColor(if (isToday) primary else muted)
    }

    private inner class Months : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = positionOf(LAST) + 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val page = Page(parent.context)
            page.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            pages += page
            return object : RecyclerView.ViewHolder(page) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            (holder.itemView as Page).show(monthAt(position))
        }
    }

    /** One month. It is drawn once and then only moved, so a swipe costs nothing but the move. */
    private inner class Page(context: Context) : View(context) {
        private var month: YearMonth = YearMonth.now()
        private val start: LocalDate get() = MonthGrid.start(month, firstDay)
        private val fontScale = resources.configuration.fontScale.coerceIn(1f, 1.3f)

        private val gap = 3 * dp
        private val numberHeight = 23 * dp * fontScale
        private val corners = Path()
        private val rect = RectF()
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val number = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 13.5f * dp * fontScale
            typeface = Typeface.DEFAULT_BOLD
        }
        private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10.5f * dp * fontScale; typeface = medium }
        private val touch = DayNodes(this)

        init { ViewCompat.setAccessibilityDelegate(this, touch) }

        private val cellWidth get() = (width - 2 * MARGIN * dp - 6 * gap) / 7f
        private val cellHeight get() = (height - MARGIN * dp - (MonthGrid.WEEKS - 1) * gap) / MonthGrid.WEEKS
        private fun left(column: Int) = MARGIN * dp + column * (cellWidth + gap)
        private fun top(week: Int) = week * (cellHeight + gap)

        fun show(month: YearMonth) {
            this.month = month
            contentDescription = TITLE.format(month)
            changed()
        }

        fun changed() {
            invalidate()
            touch.invalidateRoot()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            // Only the four outer cells need a path: plain rounded rectangles are far cheaper to draw on every frame.
            corners.reset()
            val small = 4 * dp
            val big = 16 * dp
            for ((index, cell) in CORNERS.withIndex()) {
                setCell(cell / 7, cell % 7)
                val radii = FloatArray(8) { if (it / 2 == index) big else small }
                corners.addRoundRect(rect, radii, Path.Direction.CW)
            }
        }

        private fun setCell(week: Int, column: Int) =
            rect.set(left(column), top(week), left(column) + cellWidth, top(week) + cellHeight)

        override fun onDraw(canvas: Canvas) {
            if (cellHeight <= 0) return
            fill.color = cellColor
            canvas.drawPath(corners, fill)
            for (cell in 0 until MonthGrid.WEEKS * 7) if (cell !in CORNERS) {
                setCell(cell / 7, cell % 7)
                canvas.drawRoundRect(rect, 4 * dp, 4 * dp, fill)
            }
            // As many rows as fit, spread over the height, but not taller than a chip needs.
            val room = cellHeight - numberHeight - 2 * dp
            val lanes = (room / (14 * dp * fontScale)).toInt().coerceAtLeast(1)
            val pitch = minOf(room / lanes, 16 * dp * fontScale)
            val grid = grids[month]
            var day = start
            for (week in 0 until MonthGrid.WEEKS) {
                for (column in 0..6) {
                    drawNumber(canvas, day, left(column) + cellWidth / 2, top(week))
                    if (day == picked) {
                        stroke.color = primary
                        stroke.strokeWidth = 1.5f * dp
                        val inset = stroke.strokeWidth / 2
                        rect.set(left(column) + inset, top(week) + inset, left(column) + cellWidth - inset, top(week) + cellHeight - inset)
                        canvas.drawRoundRect(rect, 4 * dp, 4 * dp, stroke)
                    }
                    day = day.plusDays(1)
                }
                val (chips, more) = grid?.weeks?.get(week)?.fit(lanes) ?: continue
                val first = top(week) + numberHeight
                for (chip in chips) drawChip(canvas, chip, first + chip.lane * pitch, pitch - 1 * dp)
                fill.color = muted
                for (column in more) for (dot in 0..2) {
                    canvas.drawCircle(left(column) + (6 + dot * 5) * dp, first + (lanes - 0.5f) * pitch, 1.5f * dp, fill)
                }
            }
        }

        private fun drawNumber(canvas: Canvas, day: LocalDate, cx: Float, top: Float) {
            val cy = top + numberHeight / 2
            if (day == today) {
                fill.color = primary
                val half = 9 * dp * fontScale
                rect.set(cx - 16 * dp, cy - half, cx + 16 * dp, cy + half)
                canvas.drawRoundRect(rect, half, half, fill)
            }
            number.color = when {
                day == today -> onPrimary
                YearMonth.from(day) == month -> onSurface
                else -> ColorUtils.setAlphaComponent(muted, 0x99)
            }
            canvas.drawText(day.dayOfMonth.toString(), cx, cy - (number.ascent() + number.descent()) / 2, number)
        }

        /** An event is filled, an invitation not answered yet only outlined, a reminder or to-do light with a ring or box. */
        private fun drawChip(canvas: Canvas, chip: MonthGrid.Chip, top: Float, height: Float) {
            val item = chip.item
            val event = item.kind == Kind.EVENT
            val radius = 4 * dp
            rect.set(left(chip.first), top, left(chip.last) + cellWidth, top + height)
            if (event && !item.pending) {
                fill.color = item.color
                canvas.drawRoundRect(rect, radius, radius, fill)
            } else {
                if (!event) {
                    fill.color = ColorUtils.setAlphaComponent(item.color, 0x38)
                    canvas.drawRoundRect(rect, radius, radius, fill)
                } else {
                    stroke.color = item.color
                    stroke.strokeWidth = 1 * dp
                    rect.inset(0.5f * dp, 0.5f * dp)
                    canvas.drawRoundRect(rect, radius, radius, stroke)
                }
            }
            label.color = when {
                !event || item.pending -> onSurface
                ColorUtils.calculateLuminance(item.color) > 0.5 -> 0xFF202124.toInt()
                else -> Color.WHITE
            }
            label.isStrikeThruText = item.done
            label.alpha = if (item.done) 0x99 else 0xFF
            var x = rect.left + 3 * dp
            if (!event) {
                val r = 2.8f * dp
                val cy = rect.centerY()
                stroke.color = item.color
                stroke.strokeWidth = 1.4f * dp
                if (item.kind == Kind.TODO) canvas.drawRoundRect(x, cy - r, x + 2 * r, cy + r, dp, dp, stroke)
                else canvas.drawCircle(x + r, cy, r, stroke)
                x += 2 * r + 2.5f * dp
            }
            canvas.save()
            canvas.clipRect(x, rect.top, rect.right - 1 * dp, rect.bottom)
            canvas.drawText(item.shownTitle.take(80), x, rect.centerY() - (label.ascent() + label.descent()) / 2, label)
            canvas.restore()
        }

        private fun cellAt(x: Float, y: Float): Int {
            val column = ((x - MARGIN * dp) / (cellWidth + gap)).toInt().coerceIn(0, 6)
            val week = (y / (cellHeight + gap)).toInt().coerceIn(0, MonthGrid.WEEKS - 1)
            return week * 7 + column
        }

        private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                performClick()
                onDay(start.plusDays(cellAt(e.x, e.y).toLong()))
                return true
            }
        }).apply { setIsLongpressEnabled(false) }

        @Suppress("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean = gestures.onTouchEvent(event) || super.onTouchEvent(event)
        override fun performClick(): Boolean = super.performClick()
        override fun dispatchHoverEvent(event: MotionEvent) = touch.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)
        override fun dispatchKeyEvent(event: KeyEvent) = touch.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)

        /** Each day as something a screen reader can read and tap. */
        private inner class DayNodes(host: View) : ExploreByTouchHelper(host) {
            override fun getVirtualViewAt(x: Float, y: Float) = cellAt(x, y)
            override fun getVisibleVirtualViews(ids: MutableList<Int>) { ids += 0 until MonthGrid.WEEKS * 7 }

            @Suppress("DEPRECATION")
            override fun onPopulateNodeForVirtualView(id: Int, node: AccessibilityNodeInfoCompat) {
                val column = id % 7
                val titles = grids[month]?.weeks?.get(id / 7)?.chips.orEmpty()
                    .filter { column in it.first..it.last }.map { it.item.shownTitle }
                node.contentDescription = (listOf(DAY.format(start.plusDays(id.toLong()))) + titles).joinToString(", ")
                node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
                node.isClickable = true
                val left = left(column).toInt()
                val top = top(id / 7).toInt()
                node.setBoundsInParent(Rect(left, top, left + cellWidth.toInt().coerceAtLeast(1), top + cellHeight.toInt().coerceAtLeast(1)))
            }

            override fun onPerformActionForVirtualView(id: Int, action: Int, arguments: Bundle?): Boolean {
                if (action != AccessibilityNodeInfoCompat.ACTION_CLICK) return false
                onDay(start.plusDays(id.toLong()))
                return true
            }
        }
    }

    companion object {
        /** Beside and below the days, in dp. */
        private const val MARGIN = 4
        /** The outer cells, clockwise from the top left. */
        private val CORNERS = listOf(0, 6, MonthGrid.WEEKS * 7 - 1, MonthGrid.WEEKS * 7 - 7)
        private val FIRST: YearMonth = YearMonth.of(1970, 1)
        private val LAST: YearMonth = YearMonth.of(2100, 12)
        private val TITLE = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
        private val DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)

        private fun positionOf(month: YearMonth): Int = ChronoUnit.MONTHS.between(FIRST, month.coerceIn(FIRST, LAST)).toInt()
        private fun monthAt(position: Int): YearMonth = FIRST.plusMonths(position.toLong())
    }
}
