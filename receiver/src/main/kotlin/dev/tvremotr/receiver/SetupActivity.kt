package dev.tvremotr.receiver

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import java.net.Inet4Address
import java.net.NetworkInterface

/** Walks through the two switches Android wants the user to flip, and shows pairing codes. */
class SetupActivity : Activity() {
    private lateinit var content: LinearLayout
    private val onState: (ReceiverState) -> Unit = { render() }
    private var shownAddress: String? = null

    /** The network often comes up after a TV box has booted into this screen. */
    private val checkAddress = object : Runnable {
        override fun run() {
            if (address() != shownAddress) render()
            content.postDelayed(this, 3_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(32), dp(32), dp(32), dp(32))
        }
        setContentView(
            ScrollView(this).apply {
                fitsSystemWindows = true
                addView(content, MATCH_PARENT, WRAP_CONTENT)
            },
        )
    }

    override fun onResume() {
        super.onResume()
        isVisible = true
        if (receiver.state.status == ServerStatus.Failed) receiver.startServer()
        receiver.observe(onState)
        content.postDelayed(checkAddress, 3_000)
    }

    override fun onPause() {
        isVisible = false
        content.removeCallbacks(checkAddress)
        receiver.stopObserving(onState)
        super.onPause()
    }

    /** The keyboard picker is a dialog, so closing it only returns the window focus. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) render()
    }

    private fun render() {
        val state = receiver.state
        shownAddress = address()
        val focusedStep = content.focusedChild?.let(content::indexOfChild) ?: -1
        content.removeAllViews()
        add(label(this, "TV Remotr Receiver", 30f, bold = true))

        if (state.code != null) add(codeCard(this, state), top = 20)

        when (state.status) {
            ServerStatus.Starting -> add(label(this, "Starting…", 18f, MUTED))
            ServerStatus.Failed -> {
                add(label(this, "Another app is using the network ports this app needs. Restart the TV and try again.", 18f, MUTED))
                return
            }
            ServerStatus.BesideGoogle -> add(
                label(
                    this,
                    "This TV also has Google's remote service, which works without this app. For screenshots, screen " +
                        "recordings and the full app list, choose “${receiver.receiverName}” in TV Remotr on your phone.",
                    18f, MUTED,
                ),
            )
            ServerStatus.Running -> add(
                label(
                    this,
                    "On your phone, open TV Remotr and choose “${receiver.deviceName}”." +
                        (shownAddress?.let { "\nNot listed? Enter the IP address $it." } ?: "\nConnect this device to your network first."),
                    18f, MUTED,
                ),
            )
        }

        step(
            done = RemoteAccessibilityService.instance != null,
            title = "1. Allow button presses",
            detail = "Turn on “TV Remotr Receiver” under Accessibility. If Android says it's a restricted setting, " +
                "open this app's info page, choose “Allow restricted settings” and try again.",
            "Open accessibility settings" to { open(Settings.ACTION_ACCESSIBILITY_SETTINGS) },
        )
        step(
            done = RemoteKeyboardService.instance != null,
            title = "2. Use the phone's keyboard",
            detail = "Enable “TV Remotr keyboard”, then select it. This is needed for typing, and for the arrow keys " +
                "to work in every app on Android 12 and older.",
            "Enable" to { open(Settings.ACTION_INPUT_METHOD_SETTINGS) },
            "Select" to { (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker() },
        )
        if (Build.VERSION.SDK_INT >= 29) {
            step(
                done = canRecordSound(this),
                title = "3. Record sound (optional)",
                detail = "Adds sound to screen recordings. Android calls this permission “record audio”, but only " +
                    "the sound of apps is recorded, not the microphone.",
                "Allow" to { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) },
            )
        } else {
            add(label(this, "Screen recordings have no sound here, because that needs Android 10 or newer.", 16f, MUTED), top = 16)
        }
        step(
            done = receiver.nowPlaying.hasAccess,
            title = "4. Show what's playing (optional)",
            detail = "Lets your phone show the title, picture and progress of what's playing here. Android calls this " +
                "“notification access”, but notifications are never read. Without it, your phone only shows the app's name.",
            "Allow" to { open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) },
        )
        if (state.phones > 0) {
            val phones = if (state.phones == 1) "1 phone is paired" else "${state.phones} phones are paired"
            step(done = true, title = phones, detail = null, "Forget all" to { receiver.forgetPhones() })
        }
        // Rebuilding the screen must not throw a remote's focus back to the top.
        if (focusedStep >= 0) content.getChildAt(focusedStep)?.requestFocus()
    }

    private fun step(done: Boolean, title: String, detail: String?, vararg actions: Pair<String, () -> Unit>) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(this@SetupActivity, SURFACE)
            setPadding(dp(24), dp(20), dp(24), dp(20))
            addView(label(this@SetupActivity, if (done) "✓  $title" else title, 20f, if (done) PRIMARY else TEXT, bold = true))
            if (!done && detail != null) {
                addView(label(this@SetupActivity, detail, 16f, MUTED).apply { setPadding(0, dp(6), 0, dp(12)) })
            }
            val row = LinearLayout(this@SetupActivity)
            actions.forEach { (text, action) ->
                row.addView(
                    pill(this@SetupActivity, text, action),
                    LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = dp(12) },
                )
            }
            if (!done || detail == null) addView(row)
        }
        add(card, top = 16)
    }

    private fun add(view: View, top: Int = 8) {
        content.addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) })
    }

    private fun open(settingsScreen: String) {
        try {
            startActivity(Intent(settingsScreen))
        } catch (_: ActivityNotFoundException) {
            // Some boxes leave these screens out of their settings app.
            runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
            Toast.makeText(this, "This device hides that screen. Look for it in Settings.", Toast.LENGTH_LONG).show()
        }
    }

    private fun address(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("eth")) 0 else 1 }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()

    companion object {
        fun canRecordSound(context: Context) = Build.VERSION.SDK_INT >= 29 &&
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        var isVisible = false
            private set
    }
}
