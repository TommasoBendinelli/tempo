package org.tbend.tempo

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.R as M
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors

/** A Backlog to-do that is still a note of Thoughts, with its subgoals. Everything else about it is changed in Thoughts. */
class TodoSheet(
    private val activity: AppCompatActivity,
    private val item: BacklogItem,
    private val onSteps: (List<Step>) -> Unit,
    private val onOpenThoughts: () -> Unit,
) {
    private val dialog = BottomSheetDialog(activity)
    private val dp = activity.resources.displayMetrics.density

    fun show() {
        val primary = MaterialColors.getColor(activity, androidx.appcompat.R.attr.colorPrimary, Color.GRAY)
        val steps = StepsView(activity, item.steps, primary, onChange = onSteps)
        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        root.addView(View(activity).apply {
            background = GradientDrawable().apply {
                cornerRadius = 2 * dp
                setColor(MaterialColors.getColor(activity, M.attr.colorOutlineVariant, Color.GRAY))
            }
        }, LinearLayout.LayoutParams(px(36), px(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = px(12); bottomMargin = px(8) })
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(px(20), px(6), px(20), px(8)) }
        body.addView(text(item.title, 21f, M.attr.colorOnSurface).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) })
        body.addView(text(listOf("To-do from Thoughts", item.subtitle).filter(String::isNotBlank).joinToString(" · "), 13f, M.attr.colorOnSurfaceVariant),
            wide().apply { topMargin = px(4) })
        if (item.note.isNotEmpty()) body.addView(text(item.note, 14f, M.attr.colorOnSurface), wide().apply { topMargin = px(12) })
        body.addView(steps, wide().apply { topMargin = px(18) })
        root.addView(ScrollView(activity).apply { isVerticalScrollBarEnabled = false; addView(body) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(MaterialButton(activity, null, M.attr.materialButtonTonalStyle).apply {
            text = "Open Thoughts"
            isAllCaps = false
            setOnClickListener { dialog.dismiss(); onOpenThoughts() }
        }, wide().apply { setMargins(px(20), px(8), px(20), px(18)) })
        dialog.setContentView(root)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        dialog.setOnDismissListener { steps.finish() }
        dialog.show()
    }

    private fun text(value: String, size: Float, color: Int) = TextView(activity).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(MaterialColors.getColor(this, color))
    }
    private fun wide() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    private fun px(value: Int) = (value * dp).toInt()
}
