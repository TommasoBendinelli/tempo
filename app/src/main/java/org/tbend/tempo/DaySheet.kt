package org.tbend.tempo

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.R as M
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import java.time.LocalDate

/** The entries of the day tapped in the month, with their buttons. It stays open and up to date while they change. */
class DaySheet(
    private val activity: AppCompatActivity,
    val day: LocalDate,
    private val today: LocalDate,
    val rows: RowsAdapter,
    private val onNew: (LocalDate) -> Unit,
    private val onClosed: () -> Unit,
) {
    private val dialog = BottomSheetDialog(activity)
    private val dp = activity.resources.displayMetrics.density
    /** Where a message shows while the sheet covers the screen. */
    val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    fun show() {
        root.addView(View(activity).apply {
            background = GradientDrawable().apply {
                cornerRadius = 2 * dp
                setColor(MaterialColors.getColor(activity, M.attr.colorOutlineVariant, Color.GRAY))
            }
        }, LinearLayout.LayoutParams(px(36), px(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = px(12)
            bottomMargin = px(8)
        })
        val header = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(20), px(4), px(16), px(8))
        }
        header.addView(TextView(activity).apply {
            text = Days.heading(day, today)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(MaterialColors.getColor(this,
                if (day == today) androidx.appcompat.R.attr.colorPrimary else M.attr.colorOnSurface))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(MaterialButton(activity, null, M.attr.materialButtonTonalStyle).apply {
            text = "New"
            setIconResource(R.drawable.ic_add)
            setOnClickListener { onNew(day) }
        })
        root.addView(header)
        root.addView(RecyclerView(activity).apply {
            layoutManager = LinearLayoutManager(activity)
            adapter = rows
            clipToPadding = false
            setPadding(0, 0, 0, px(24))
            minimumHeight = px(160)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        dialog.setContentView(root)
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.setOnDismissListener { onClosed() }
        dialog.show()
    }

    fun close() = dialog.dismiss()

    private fun px(v: Int) = (v * dp).toInt()
}
