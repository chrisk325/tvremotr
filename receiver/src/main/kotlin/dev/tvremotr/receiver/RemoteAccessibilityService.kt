package dev.tvremotr.receiver

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import dev.tvremotr.protocol.TvKey

/** Presses system buttons, moves the focus and types where the keyboard service isn't in use. */
class RemoteAccessibilityService : AccessibilityService() {
    private var overlay: View? = null

    /** When the screen last visibly reacted to input, in uptime milliseconds. */
    var lastReaction = 0L
        private set

    val activeWindow: Int get() = rootInActiveWindow?.windowId ?: -1

    private val showCode: (ReceiverState) -> Unit = { state ->
        removeOverlay()
        if (state.code != null && !SetupActivity.isVisible) addOverlay(state)
    }

    override fun onServiceConnected() {
        instance = this
        receiver.observe(showCode)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        lastReaction = SystemClock.uptimeMillis()
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ->
                event.packageName?.toString()?.takeIf { it != "com.android.systemui" }?.let(receiver::onAppInFront)
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> {
                // The keyboard service reports fields itself, and more reliably.
                val field = event.source?.takeIf { it.isEditable } ?: return
                if (RemoteKeyboardService.instance == null) {
                    receiver.onTextFieldFocused(if (field.isPassword) "" else field.typedText(), field.hint())
                }
            }
        }
    }

    /** Moves the focus like an arrow key would. */
    fun moveFocus(key: TvKey): Boolean {
        val root = rootInActiveWindow ?: return false
        val current = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: return root.firstOrNull { it.isFocusable && it.isVisibleToUser }
                ?.performAction(AccessibilityNodeInfo.ACTION_FOCUS) == true
        val direction = when (key) {
            TvKey.Up -> View.FOCUS_UP
            TvKey.Down -> View.FOCUS_DOWN
            TvKey.Left -> View.FOCUS_LEFT
            else -> View.FOCUS_RIGHT
        }
        if (current.focusSearch(direction)?.performAction(AccessibilityNodeInfo.ACTION_FOCUS) == true) return true
        val scroll = when (key) {
            TvKey.Down, TvKey.Right -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            else -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        return current.firstParent { it.isScrollable }?.performAction(scroll) == true
    }

    fun click(long: Boolean): Boolean {
        val focused = focusedNode() ?: return false
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        return focused.firstParent { if (long) it.isLongClickable else it.isClickable }?.performAction(action) == true
    }

    fun type(text: String): Boolean = editField { it + text }

    fun deleteLast(): Boolean = editField { it.dropLast(if (it.lastOrNull()?.isLowSurrogate() == true) 2 else 1) }

    /** Presses the "search" or "next" of the focused text field, if there is one. */
    fun submit(): Boolean = Build.VERSION.SDK_INT >= 30 && focusedNode()?.takeIf { it.isEditable }
        ?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) == true

    private fun editField(change: (String) -> String): Boolean {
        val field = focusedNode()?.takeIf { it.isEditable } ?: return false
        val arguments = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, change(field.typedText()),
            )
        }
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
    }

    private fun focusedNode() = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)

    /** The field's text without the grey hint, which some versions report as text. */
    private fun AccessibilityNodeInfo.typedText(): String =
        if (Build.VERSION.SDK_INT >= 26 && isShowingHintText) "" else text?.toString().orEmpty()

    private fun AccessibilityNodeInfo.hint(): String =
        (if (Build.VERSION.SDK_INT >= 26) hintText?.toString() else null).orEmpty()

    private fun AccessibilityNodeInfo.firstParent(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? =
        generateSequence(this) { it.parent }.take(MAX_DEPTH).firstOrNull(matches)

    private fun AccessibilityNodeInfo.firstOrNull(
        depth: Int = 0,
        matches: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        if (matches(this)) return this
        if (depth > MAX_DEPTH) return null
        for (i in 0 until childCount) getChild(i)?.firstOrNull(depth + 1, matches)?.let { return it }
        return null
    }

    /** Shows the pairing code over whatever is playing. */
    private fun addOverlay(state: ReceiverState) {
        if (Build.VERSION.SDK_INT < 22) return
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.CENTER }
        val card = codeCard(this, state)
        (getSystemService(WINDOW_SERVICE) as WindowManager).addView(card, params)
        overlay = card
    }

    private fun removeOverlay() {
        overlay?.let { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) }
        overlay = null
    }

    private fun disconnect() {
        if (instance !== this) return
        instance = null
        receiver.stopObserving(showCode)
        removeOverlay()
    }

    companion object {
        /** The running service, or null while the user hasn't enabled it. */
        var instance: RemoteAccessibilityService? = null
            private set

        private const val MAX_DEPTH = 40
    }
}
