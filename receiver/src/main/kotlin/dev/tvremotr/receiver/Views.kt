package dev.tvremotr.receiver

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

internal const val SURFACE = 0xFF1F1F27.toInt()
internal const val TEXT = 0xFFE4E1EC.toInt()
internal const val MUTED = 0xFFABA9B8.toInt()
internal const val PRIMARY = 0xFFBCC7FD.toInt()
internal const val ON_PRIMARY = 0xFF27325F.toInt()

internal fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

internal fun rounded(context: Context, color: Int, radius: Int = 28) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = context.dp(radius).toFloat()
}

internal fun label(context: Context, text: String, size: Float, color: Int = TEXT, bold: Boolean = false) =
    TextView(context).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

/** A button whose focused state is obvious from the sofa. */
internal fun pill(context: Context, text: String, onClick: () -> Unit) = Button(context).apply {
    this.text = text
    isAllCaps = false
    textSize = 16f
    stateListAnimator = null
    setPadding(context.dp(24), context.dp(12), context.dp(24), context.dp(12))
    val active = intArrayOf(android.R.attr.state_focused)
    val pressed = intArrayOf(android.R.attr.state_pressed)
    background = StateListDrawable().apply {
        addState(active, rounded(context, PRIMARY))
        addState(pressed, rounded(context, PRIMARY))
        addState(intArrayOf(), rounded(context, 0xFF3A3D4F.toInt()))
    }
    setTextColor(ColorStateList(arrayOf(active, pressed, intArrayOf()), intArrayOf(ON_PRIMARY, ON_PRIMARY, TEXT)))
    setOnClickListener { onClick() }
}

internal fun codeCard(context: Context, state: ReceiverState): View = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    gravity = Gravity.CENTER_HORIZONTAL
    background = rounded(context, PRIMARY)
    setPadding(context.dp(40), context.dp(24), context.dp(40), context.dp(24))
    val who = state.phoneName.ifEmpty { "a phone" }
    addView(label(context, "Enter this code on $who", 18f, ON_PRIMARY))
    addView(
        label(context, state.code.orEmpty(), 44f, ON_PRIMARY, bold = true).apply {
            letterSpacing = 0.15f
            maxLines = 1
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        },
    )
}

/** Shown in place of an on-screen keyboard. */
internal fun keyboardBar(context: Context, onSwitch: () -> Unit): View = LinearLayout(context).apply {
    gravity = Gravity.CENTER_VERTICAL
    setBackgroundColor(SURFACE)
    setPadding(context.dp(24), context.dp(8), context.dp(24), context.dp(8))
    addView(
        label(context, "Type on your phone with TV Remotr", 16f),
        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
    )
    addView(pill(context, "Use another keyboard", onSwitch), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
}
