package dev.tvremotr.receiver

import android.accessibilityservice.AccessibilityService
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import dev.tvremotr.protocol.KeyDirection
import dev.tvremotr.protocol.TvKey

/**
 * Carries out what the phone asks for. No ordinary app may press keys for other apps, so this
 * picks between the two system-approved ways: the accessibility service for system actions, and
 * being the active keyboard for sending real key events. Runs on the main thread.
 */
class InputRouter(private val context: Context) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager

    private val handler = Handler(Looper.getMainLooper())

    private var windowWithKeys = NO_WINDOW
    private var windowWithoutKeys = NO_WINDOW

    private val accessibility get() = RemoteAccessibilityService.instance
    private val keyboard get() = RemoteKeyboardService.instance

    fun onKey(code: Int, direction: KeyDirection) {
        when (direction) {
            KeyDirection.Press -> press(code)
            KeyDirection.HoldStart -> hold(code)
            KeyDirection.HoldEnd -> keyboard?.releaseHeld()
        }
    }

    fun type(text: String) {
        if (keyboard?.type(text) != true) accessibility?.type(text)
    }

    fun launch(link: String) {
        val packageName = link.substringAfter("market://launch?id=", "")
        val intent = if (packageName.isNotEmpty()) {
            context.packageManager.run {
                getLeanbackLaunchIntentForPackage(packageName) ?: getLaunchIntentForPackage(packageName)
            }
        } else {
            Intent(Intent.ACTION_VIEW, Uri.parse(link))
        }
        intent?.let(::open)
    }

    private fun press(code: Int) {
        val key = TvKey.fromCode(code)
        if (!power.isInteractive && key !in KeysThatWorkInTheDark) {
            // Like a real remote, the first press only wakes the screen.
            wake()
            return
        }
        when (key) {
            TvKey.Home -> global(AccessibilityService.GLOBAL_ACTION_HOME) ||
                open(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
            TvKey.Back -> global(AccessibilityService.GLOBAL_ACTION_BACK) || sendKey(code)
            TvKey.AppSwitch -> global(AccessibilityService.GLOBAL_ACTION_RECENTS)
            TvKey.Settings -> open(Intent(Settings.ACTION_SETTINGS))
            TvKey.Search -> open(Intent(Intent.ACTION_ASSIST)) || sendKey(code)
            TvKey.Power, TvKey.Sleep -> sleep()
            TvKey.Wake -> Unit // Already awake, or handled above.
            TvKey.VolumeUp -> changeVolume(AudioManager.ADJUST_RAISE)
            TvKey.VolumeDown -> changeVolume(AudioManager.ADJUST_LOWER)
            TvKey.Mute -> toggleMute()
            TvKey.Up, TvKey.Down, TvKey.Left, TvKey.Right, TvKey.Center -> navigate(key)
            TvKey.Delete -> sendKey(code) || accessibility?.deleteLast() == true
            TvKey.Enter -> if (keyboard?.inTextField() == true) sendKey(code) else submit()
            else -> if (code in MediaKeys) mediaKey(code) else sendKey(code)
        }
    }

    private fun submit() {
        if (accessibility?.submit() != true) navigate(TvKey.Center)
    }

    private fun hold(code: Int) {
        when (TvKey.fromCode(code)) {
            TvKey.Power -> global(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
            TvKey.Home -> global(AccessibilityService.GLOBAL_ACTION_RECENTS)
            TvKey.Center -> longClick()
            else -> if (keyboard?.hold(code) != true) press(code)
        }
    }

    /**
     * Real key events work in every app but don't reach simple dialogs, which Android never
     * connects to a keyboard. So if nothing on screen reacts to a key, move the focus through the
     * accessibility service instead, and remember what works in that window.
     */
    private fun navigate(key: TvKey) {
        val service = accessibility
        if (service == null) {
            sendKey(key.code)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && global(DpadActions.getValue(key))) return
        val window = service.activeWindow
        if (window == windowWithoutKeys || !sendKey(key.code)) {
            moveFocus(service, key)
            return
        }
        if (window == windowWithKeys) return
        val sent = SystemClock.uptimeMillis()
        handler.postDelayed({
            if (service.lastReaction >= sent) {
                windowWithKeys = window
            } else if (service.activeWindow == window && moveFocus(service, key)) {
                windowWithoutKeys = window
            }
        }, REACTION_MS)
    }

    private fun moveFocus(service: RemoteAccessibilityService, key: TvKey) =
        if (key == TvKey.Center) service.click(long = false) else service.moveFocus(key)

    private fun longClick(): Boolean {
        val service = accessibility
        if (service != null && service.activeWindow == windowWithoutKeys) return service.click(long = true)
        return keyboard?.hold(TvKey.Center.code) == true || service?.click(long = true) == true
    }

    private fun sendKey(code: Int) = keyboard?.press(code) == true

    private fun global(action: Int) = accessibility?.performGlobalAction(action) == true

    private fun open(intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private fun changeVolume(direction: Int) {
        // Devices with a fixed volume, or none, refuse this.
        runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI) }
    }

    private fun toggleMute() {
        if (Build.VERSION.SDK_INT >= 23) {
            changeVolume(AudioManager.ADJUST_TOGGLE_MUTE)
        } else {
            sendKey(KeyEvent.KEYCODE_VOLUME_MUTE)
        }
    }

    private fun mediaKey(code: Int) {
        val now = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
    }

    private fun sleep() {
        val asleep = Build.VERSION.SDK_INT >= 28 && global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
        if (!asleep) global(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
    }

    @Suppress("DEPRECATION") // The replacement needs an activity of our own in front.
    private fun wake() {
        power.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "tvremotr:wake",
        ).acquire(3_000)
    }

    private companion object {
        const val NO_WINDOW = Int.MIN_VALUE

        /** Long enough for a slow box to respond, short enough not to feel stuck. */
        const val REACTION_MS = 300L

        /** Shouldn't light up the screen while listening to music. */
        val KeysThatWorkInTheDark = setOf(
            TvKey.VolumeUp, TvKey.VolumeDown, TvKey.Mute, TvKey.PlayPause, TvKey.Stop, TvKey.Next,
            TvKey.Previous, TvKey.Rewind, TvKey.FastForward, TvKey.Sleep,
        )

        val DpadActions = mapOf(
            TvKey.Up to 16, // AccessibilityService.GLOBAL_ACTION_DPAD_UP and so on, since API 33.
            TvKey.Down to 17,
            TvKey.Left to 18,
            TvKey.Right to 19,
            TvKey.Center to 20,
        )

        val MediaKeys = setOf(
            TvKey.PlayPause.code, TvKey.Stop.code, TvKey.Next.code, TvKey.Previous.code,
            TvKey.Rewind.code, TvKey.FastForward.code, TvKey.Record.code,
        )
    }
}
