package io.github.lumiagg.gestureevo.settings.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.widget.ListPopupWindow
import androidx.core.view.ViewCompat
import com.google.android.material.color.MaterialColors
import io.github.lumiagg.gestureevo.R
import com.google.android.material.R as MaterialR

class SettingsChoiceRow @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : SettingsNavRow(context, attrs, defStyleAttr) {

    private val valueView = TextView(context)
    private var options = emptyList<String>()
    private var onChoice: ((Int) -> Unit)? = null
    private var selectedIndex = -1
    private var popup: ListPopupWindow? = null

    init {
        setTrailingIcon(R.drawable.ic_chevron_down_24)
        addView(valueView)
        // Share the width with the title and let both wrap at larger font sizes.
        valueView.layoutParams = (valueView.layoutParams as LayoutParams).apply {
            width = 0
            weight = 1f
        }
        valueView.maxLines = Int.MAX_VALUE
        valueView.ellipsize = null
        ViewCompat.setScreenReaderFocusable(this, true)
        isEnabled = false
        setOnClickListener { showOptions() }
    }

    fun setOptions(labels: List<String>) {
        popup?.dismiss()
        options = labels
        isEnabled = labels.isNotEmpty()
    }

    fun setOnChoiceListener(listener: (Int) -> Unit) {
        onChoice = listener
    }

    fun setSelection(index: Int) {
        selectedIndex = index
        valueView.text = options[index]
    }

    fun setStatus(text: CharSequence) {
        selectedIndex = -1
        valueView.text = text
    }

    private fun showOptions() {
        if (popup != null || options.isEmpty()) return
        val menu = ListPopupWindow(context).apply {
            anchorView = this@SettingsChoiceRow
            width = this@SettingsChoiceRow.width
            isModal = true
            inputMethodMode = ListPopupWindow.INPUT_METHOD_NOT_NEEDED
            setBackgroundDrawable(GradientDrawable().apply {
                cornerRadius = resources.getDimension(R.dimen.settings_row_corner_radius)
                setColor(MaterialColors.getColor(this@SettingsChoiceRow, MaterialR.attr.colorSurfaceContainerHigh))
            })
            setListSelector(GradientDrawable().apply {
                cornerRadius = resources.getDimension(R.dimen.settings_row_corner_radius)
                setColor(MaterialColors.getColor(this@SettingsChoiceRow, MaterialR.attr.colorSurfaceContainerHighest))
            })
            setAdapter(ArrayAdapter(context, R.layout.item_settings_choice, options))
            setOnDismissListener { popup = null }
            setOnItemClickListener { _, _, position, _ ->
                this@SettingsChoiceRow.setSelection(position)
                dismiss()
                onChoice?.invoke(position)
            }
        }
        popup = menu
        menu.show()
        menu.listView?.apply {
            choiceMode = ListView.CHOICE_MODE_SINGLE
            divider = null
        }
        if (selectedIndex >= 0) menu.setSelection(selectedIndex)
    }

    override fun onDetachedFromWindow() {
        popup?.dismiss()
        super.onDetachedFromWindow()
    }
}
