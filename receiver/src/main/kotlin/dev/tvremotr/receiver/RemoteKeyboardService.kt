package dev.tvremotr.receiver

import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.text.InputType
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputMethodManager

/**
 * A keyboard without keys. Being the active keyboard is what allows sending real key events and
 * text to the app in front. Its only visible part says where to type.
 */
class RemoteKeyboardService : InputMethodService() {
    private var held: KeyEvent? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onCreateInputView(): View = keyboardBar(this) {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
    }

    override fun onEvaluateFullscreenMode() = false

    /** Devices with a hardware remote count as having a keyboard, which would hide the hint. */
    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return true
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (restarting) return
        val value = if (info.isPassword()) "" else {
            currentInputConnection?.getExtractedText(ExtractedTextRequest(), 0)?.text?.toString().orEmpty()
        }
        receiver.onTextFieldFocused(value, (info.label ?: info.hintText)?.toString().orEmpty())
    }

    fun type(text: String): Boolean {
        if (!inTextField()) return false
        return currentInputConnection?.commitText(text, 1) == true
    }

    /** Presses a key, in the app in front even when it has no text field. */
    fun press(code: Int): Boolean {
        // In a text field, Enter means "search" or "next"; elsewhere it's just a key.
        if (code == KeyEvent.KEYCODE_ENTER && inTextField() && sendDefaultEditorAction(true)) return true
        val now = SystemClock.uptimeMillis()
        return send(event(now, KeyEvent.ACTION_DOWN, code)) && send(event(now, KeyEvent.ACTION_UP, code))
    }

    /** Holds a key until [releaseHeld]; the repeat is what tells apps it's a long press. */
    fun hold(code: Int): Boolean {
        releaseHeld()
        val down = event(SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, code)
        if (!send(down)) return false
        held = down
        return send(KeyEvent.changeTimeRepeat(down, SystemClock.uptimeMillis(), 1, down.flags or KeyEvent.FLAG_LONG_PRESS))
    }

    fun releaseHeld() {
        val down = held ?: return
        held = null
        send(event(down.downTime, KeyEvent.ACTION_UP, down.keyCode))
    }

    fun inTextField() = (currentInputEditorInfo?.inputType ?: InputType.TYPE_NULL) != InputType.TYPE_NULL

    private fun send(event: KeyEvent) = currentInputConnection?.sendKeyEvent(event) == true

    private fun event(downTime: Long, action: Int, code: Int) = KeyEvent(
        downTime, SystemClock.uptimeMillis(), action, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
        KeyEvent.FLAG_SOFT_KEYBOARD,
    )

    private fun EditorInfo.isPassword(): Boolean {
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    companion object {
        /** The running service, or null while another keyboard is active. */
        var instance: RemoteKeyboardService? = null
            private set
    }
}
