package org.tbend.tempo

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.R as M
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/** The subgoals on a sheet: tick them, add one after the other, change, move or remove them ([Steps]). */
class StepsView(
    private val activity: AppCompatActivity,
    steps: List<Step>,
    private val color: Int,
    private val canChange: Boolean = true,
    private val onChange: (List<Step>) -> Unit = {},
) : LinearLayout(activity) {
    var steps: List<Step> = steps
        private set
    private val dp = resources.displayMetrics.density
    private val heading = TextView(activity)
    private val rows = LinearLayout(activity).apply { orientation = VERTICAL }
    private val field = EditText(activity)

    init {
        orientation = VERTICAL
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        heading.letterSpacing = 0.08f
        heading.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        heading.setTextColor(attr(M.attr.colorOnSurfaceVariant))
        addView(heading)
        addView(rows, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(2) })
        if (canChange) addView(adding())
        draw()
    }

    /** What is typed but not added yet counts too, when the sheet is saved or closed. */
    fun finish() = add()

    private fun set(next: List<Step>) {
        steps = next
        draw()
        onChange(next)
    }

    private fun draw() {
        heading.text = "SUBGOALS" + if (steps.isEmpty()) "" else " · ${steps.count(Step::done)} OF ${steps.size}"
        rows.removeAllViews()
        steps.forEachIndexed { i, step -> rows.addView(row(i, step)) }
    }

    private fun row(index: Int, step: Step): View {
        val line = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(42)
        }
        line.addView(ImageView(activity).apply {
            setImageResource(if (step.done) R.drawable.ic_checkbox_on else R.drawable.ic_checkbox)
            imageTintList = ColorStateList.valueOf(if (step.done || canChange) color else attr(M.attr.colorOnSurfaceVariant))
        }, LayoutParams(px(22), px(22)))
        line.addView(TextView(activity).apply {
            text = step.text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTextColor(attr(if (step.done) M.attr.colorOnSurfaceVariant else M.attr.colorOnSurface))
            if (step.done) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            setPadding(0, px(6), 0, px(6))
        }, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = px(12) })
        line.contentDescription = step.text + if (step.done) ", done" else ", not done"
        if (!canChange) return line
        line.background = ripple(android.R.attr.selectableItemBackground)
        line.setOnClickListener { set(steps.mapIndexed { i, s -> if (i == index) s.copy(done = !s.done) else s }) }
        line.addView(ImageButton(activity).apply {
            setImageResource(R.drawable.ic_more)
            imageTintList = ColorStateList.valueOf(attr(M.attr.colorOnSurfaceVariant))
            scaleType = ImageView.ScaleType.CENTER
            background = ripple(android.R.attr.selectableItemBackgroundBorderless)
            contentDescription = "Change ${step.text}"
            setOnClickListener { menu(this, index, step) }
        }, LayoutParams(px(40), px(42)))
        return line
    }

    private fun menu(anchor: View, index: Int, step: Step) = PopupMenu(activity, anchor, Gravity.END).apply {
        menu.add("Change")
        if (index > 0) menu.add("Move up")
        if (index < steps.lastIndex) menu.add("Move down")
        menu.add("Remove")
        setOnMenuItemClickListener {
            when (it.title) {
                "Change" -> rename(index, step)
                "Move up" -> move(index, index - 1)
                "Move down" -> move(index, index + 1)
                else -> set(steps.filterIndexed { i, _ -> i != index })
            }
            true
        }
    }.show()

    private fun move(from: Int, to: Int) = set(steps.toMutableList().apply { add(to, removeAt(from)) })

    private fun rename(index: Int, step: Step) {
        val box = TextInputLayout(activity).apply { setPadding(px(24), px(8), px(24), 0) }
        val text = TextInputEditText(box.context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setText(step.text)
            setSelection(step.text.length)
        }
        box.addView(text)
        MaterialAlertDialogBuilder(activity).setTitle("Subgoal").setView(box).setNegativeButton("Cancel", null)
            .setPositiveButton("OK") { _, _ ->
                val next = Steps.clean(text.text?.toString().orEmpty()) ?: return@setPositiveButton
                set(steps.mapIndexed { i, s -> if (i == index) s.copy(text = next) else s })
            }.show()
        text.requestFocus()
    }

    private fun adding(): View {
        val line = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        line.addView(ImageView(activity).apply {
            setImageResource(R.drawable.ic_add)
            imageTintList = ColorStateList.valueOf(attr(M.attr.colorOnSurfaceVariant))
        }, LayoutParams(px(22), px(22)))
        field.apply {
            hint = "Add a subgoal"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTextColor(attr(M.attr.colorOnSurface))
            setHintTextColor(attr(M.attr.colorOnSurfaceVariant))
            background = null
            minHeight = px(44)
            setPadding(0, 0, 0, 0)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_DONE
            // The keyboard's key adds it and stays for the next one.
            setOnEditorActionListener { _, _, event -> if (event == null || event.action == android.view.KeyEvent.ACTION_DOWN) add(); true }
        }
        line.addView(field, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = px(12) })
        return line
    }

    private fun add() {
        val text = Steps.clean(field.text?.toString().orEmpty()) ?: return
        field.setText("")
        set(steps + Step(text))
    }

    private fun attr(id: Int) = MaterialColors.getColor(activity, id, Color.GRAY)
    private fun ripple(id: Int) = TypedValue().let { activity.theme.resolveAttribute(id, it, true); activity.getDrawable(it.resourceId) }
    private fun px(value: Int) = (value * dp).toInt()
}
