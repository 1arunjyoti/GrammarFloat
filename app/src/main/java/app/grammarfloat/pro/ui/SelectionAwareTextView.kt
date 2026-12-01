package app.grammarfloat.pro.ui

import android.content.Context
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatTextView

/**
 * A TextView that reports selection changes.
 *
 * The overlay panel cannot use the platform selection toolbar (a
 * WindowManager.addView window has no Window.Callback, so
 * ViewRootImpl.startActionModeForChild returns null). Instead the panel shows
 * its own Copy / Select all row, which must be visible only while text is
 * actually selected. TextView has no public selection listener, so this
 * subclass exposes [onSelectionChangedListener] via the protected
 * [onSelectionChanged] callback.
 */
class SelectionAwareTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AppCompatTextView(context, attrs, defStyleAttr) {

    /** Invoked with true when a non-empty selection exists, false when cleared. */
    var onSelectionChangedListener: ((hasSelection: Boolean) -> Unit)? = null

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        onSelectionChangedListener?.invoke(selStart != selEnd)
    }
}
