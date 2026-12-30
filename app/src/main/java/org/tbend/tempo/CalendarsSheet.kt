package org.tbend.tempo

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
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
import androidx.core.view.ViewCompat
import com.google.android.material.R as M
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors

/**
 * Clean bottom sheet for choosing which calendars to display, grouped into
 * My calendars, People (shared calendars), and Other calendars.
 */
class CalendarsSheet(
    private val activity: AppCompatActivity,
    private val all: List<Cal>,
    private val prefs: TempoPrefs,
    private val onChanged: () -> Unit,
) {
    private val dialog = BottomSheetDialog(activity)
    private val dp = activity.resources.displayMetrics.density
    private val groups = Calendars.groups(all)
    private val shown = prefs.shownCalendars(all).toMutableSet()
    private val rowViews = mutableListOf<RowHolder>()
    private val sectionActions = mutableMapOf<CalendarSection, TextView>()
    private lateinit var summary: TextView
    private lateinit var showAllButton: MaterialButton
    private var onlyMineButton: MaterialButton? = null

    fun show() {
        dialog.setContentView(content())
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        refresh()
        dialog.show()
    }

    private fun content(): View {
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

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

        // Header
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(20), px(4), px(16), px(12))
        }
        val titleColumn = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        titleColumn.addView(TextView(activity).apply {
            text = "Calendars"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(MaterialColors.getColor(this, M.attr.colorOnSurface))
        })
        summary = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(MaterialColors.getColor(this, M.attr.colorOnSurfaceVariant))
        }
        titleColumn.addView(summary, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = px(2) })
        header.addView(titleColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val hasOthers = groups.any { it.section != CalendarSection.MINE }
        if (hasOthers) {
            onlyMineButton = MaterialButton(activity, null, M.attr.materialButtonTonalStyle).apply {
                text = "Only mine"
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                insetTop = 0
                insetBottom = 0
                minHeight = px(36)
                minimumHeight = px(36)
                setPadding(px(14), 0, px(14), 0)
                setOnClickListener { selectOnlyMine() }
            }
            header.addView(onlyMineButton, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = px(8) })
        }
        root.addView(header)

        // Subtle divider below header
        root.addView(divider())

        // Scrollable groups
        val list = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, px(6), 0, px(10))
        }
        groups.forEachIndexed { index, group ->
            if (index > 0) {
                list.addView(divider(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
                    marginStart = px(20)
                    marginEnd = px(20)
                    topMargin = px(8)
                    bottomMargin = px(4)
                })
            }
            list.addView(sectionHeader(group))
            for (row in group.rows) {
                val holder = RowHolder(row)
                rowViews += holder
                list.addView(holder.view)
            }
        }
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(list)
        }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // Subtle divider above footer
        root.addView(divider())

        // Footer
        val footer = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(12), px(10), px(20), px(18))
        }
        showAllButton = MaterialButton(activity, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
            text = "Show all"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setOnClickListener {
                shown.clear()
                all.forEach { shown += it.id }
                commit()
            }
        }
        val doneButton = MaterialButton(activity).apply {
            text = "Done"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            minWidth = px(112)
            setOnClickListener { dialog.dismiss() }
        }
        footer.addView(showAllButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        footer.addView(View(activity), LinearLayout.LayoutParams(0, 0, 1f))
        footer.addView(doneButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, px(44),
        ))
        root.addView(footer)

        return root
    }

    private fun sectionHeader(group: CalendarGroup): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(20), px(12), px(14), px(4))
        }
        row.addView(TextView(activity).apply {
            text = group.section.title.uppercase()
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            letterSpacing = 0.08f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(MaterialColors.getColor(this, M.attr.colorOnSurfaceVariant))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        if (group.rows.size > 1) {
            val action = TextView(activity).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
                setPadding(px(10), px(6), px(10), px(6))
                background = selectableBorderless()
                setOnClickListener {
                    val ids = group.rows.map { it.cal.id }
                    val allShown = ids.all { it in shown }
                    if (allShown) shown.removeAll(ids.toSet()) else shown.addAll(ids)
                    commit()
                }
            }
            sectionActions[group.section] = action
            row.addView(action)
        }
        return row
    }

    private fun selectOnlyMine() {
        val mineIds = groups.firstOrNull { it.section == CalendarSection.MINE }
            ?.rows?.map { it.cal.id }?.toSet().orEmpty()
        if (mineIds.isEmpty()) return
        shown.clear()
        shown.addAll(mineIds)
        commit()
    }

    private fun commit() {
        prefs.setShownCalendars(shown, all)
        refresh()
        onChanged()
    }

    private fun refresh() {
        val total = all.size
        val count = all.count { it.id in shown }
        summary.text = when (count) {
            0 -> "None shown"
            total -> if (total == 1) "1 calendar shown" else "All $total shown"
            else -> "$count of $total shown"
        }
        showAllButton.isEnabled = count < total
        showAllButton.alpha = if (count < total) 1f else 0.4f

        val mineIds = groups.firstOrNull { it.section == CalendarSection.MINE }
            ?.rows?.map { it.cal.id }?.toSet().orEmpty()
        val isOnlyMine = mineIds.isNotEmpty() && shown == mineIds
        onlyMineButton?.let { btn ->
            btn.isEnabled = !isOnlyMine
            btn.alpha = if (isOnlyMine) 0.5f else 1f
            btn.text = if (isOnlyMine) "Only mine ✓" else "Only mine"
        }

        for (group in groups) {
            val action = sectionActions[group.section] ?: continue
            val allInSectionShown = group.rows.all { it.cal.id in shown }
            action.text = if (allInSectionShown) "Hide all" else "Show all"
        }
        rowViews.forEach { it.bind(it.row.cal.id in shown) }
    }

    private inner class RowHolder(val row: CalendarRow) {
        val view: LinearLayout = LinearLayout(activity)
        private val badge: FrameLayout = FrameLayout(activity)
        private val check: ColorCheckbox = ColorCheckbox(activity, row.cal.color)

        init {
            view.orientation = LinearLayout.HORIZONTAL
            view.gravity = Gravity.CENTER_VERTICAL
            view.minimumHeight = px(60)
            view.setPadding(px(20), px(8), px(16), px(8))
            view.background = selectableBackground()
            view.setOnClickListener {
                val id = row.cal.id
                if (id in shown) shown -= id else shown += id
                commit()
            }

            // Leading badge: initials avatar for people, soft tinted icon/dot for calendars
            val color = row.cal.color
            if (row.section == CalendarSection.PEOPLE) {
                badge.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                }
                badge.addView(TextView(activity).apply {
                    text = row.initial
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(contrastOn(color))
                    gravity = Gravity.CENTER
                }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            } else if (row.isReminders) {
                badge.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ColorUtils.setAlphaComponent(color, 0x28))
                }
                badge.addView(ImageView(activity).apply {
                    setImageResource(R.drawable.ic_bell)
                    imageTintList = ColorStateList.valueOf(color)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                }, FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER))
            } else {
                badge.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ColorUtils.setAlphaComponent(color, 0x28))
                }
                badge.addView(View(activity).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(color)
                    }
                }, FrameLayout.LayoutParams(px(12), px(12), Gravity.CENTER))
            }
            view.addView(badge, LinearLayout.LayoutParams(px(36), px(36)))

            // Title & subtitle (always single line, never awkward mid-domain wrapping)
            val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(activity).apply {
                text = row.title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(MaterialColors.getColor(this, M.attr.colorOnSurface))
                maxLines = 1
                ellipsize = if (row.titleIsEmail) TextUtils.TruncateAt.MIDDLE else TextUtils.TruncateAt.END
            })
            if (row.subtitle.isNotBlank()) {
                texts.addView(TextView(activity).apply {
                    text = row.subtitle
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(MaterialColors.getColor(this, M.attr.colorOnSurfaceVariant))
                    maxLines = 1
                    ellipsize = if (Calendars.isEmail(row.subtitle)) TextUtils.TruncateAt.MIDDLE else TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = px(1) })
            }
            view.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = px(14)
                marginEnd = px(12)
            })

            view.addView(check, LinearLayout.LayoutParams(px(28), px(28)))
        }

        fun bind(checked: Boolean) {
            check.isChecked = checked
            badge.alpha = if (checked) 1f else 0.48f
            val description = listOf(row.title, row.subtitle).filter(String::isNotBlank).joinToString(", ")
            view.contentDescription = description
            ViewCompat.setStateDescription(view, if (checked) "Shown" else "Hidden")
        }
    }

    /** Crisp 22dp rounded-square checkbox filled with the calendar's colour when checked. */
    private class ColorCheckbox(context: Context, private val fillColor: Int) : View(context) {
        private val dp = context.resources.displayMetrics.density
        private val outlineColor = MaterialColors.getColor(context, M.attr.colorOutline, Color.GRAY)
        private val checkColor = contrastOn(fillColor)
        private val rect = RectF()
        private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = checkColor
            style = Paint.Style.STROKE
            strokeWidth = 2.2f * dp
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val checkPath = Path()

        var isChecked: Boolean = false
            set(value) {
                if (field == value) return
                field = value
                invalidate()
            }

        override fun onDraw(canvas: Canvas) {
            val size = 22f * dp
            val left = (width - size) / 2f
            val top = (height - size) / 2f
            val radius = 6f * dp
            if (isChecked) {
                rect.set(left, top, left + size, top + size)
                boxPaint.style = Paint.Style.FILL
                boxPaint.color = fillColor
                canvas.drawRoundRect(rect, radius, radius, boxPaint)

                checkPath.reset()
                checkPath.moveTo(left + size * 0.25f, top + size * 0.52f)
                checkPath.lineTo(left + size * 0.43f, top + size * 0.70f)
                checkPath.lineTo(left + size * 0.76f, top + size * 0.34f)
                canvas.drawPath(checkPath, checkPaint)
            } else {
                val stroke = 1.75f * dp
                val half = stroke / 2f
                rect.set(left + half, top + half, left + size - half, top + size - half)
                boxPaint.style = Paint.Style.STROKE
                boxPaint.strokeWidth = stroke
                boxPaint.color = outlineColor
                canvas.drawRoundRect(rect, radius, radius, boxPaint)
            }
        }
    }

    private fun divider() = View(activity).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
        setBackgroundColor(ColorUtils.setAlphaComponent(
            MaterialColors.getColor(activity, M.attr.colorOutlineVariant, Color.GRAY), 0x66,
        ))
    }

    private fun selectableBackground() = TypedValue().let {
        activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
        activity.getDrawable(it.resourceId)
    }

    private fun selectableBorderless() = TypedValue().let {
        activity.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true)
        activity.getDrawable(it.resourceId)
    }

    private fun px(value: Int) = (value * dp).toInt()

    companion object {
        private fun contrastOn(color: Int): Int =
            if (ColorUtils.calculateLuminance(color) > 0.5) 0xFF202124.toInt() else Color.WHITE
    }
}
