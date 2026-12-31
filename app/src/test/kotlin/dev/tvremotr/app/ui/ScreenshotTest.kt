package dev.tvremotr.app.ui

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.github.takahirom.roborazzi.captureRoboImage
import dev.tvremotr.app.data.DefaultApps
import dev.tvremotr.app.data.DiscoveredTv
import dev.tvremotr.app.data.SavedTv
import dev.tvremotr.app.data.Settings
import dev.tvremotr.app.data.ThemeMode
import dev.tvremotr.protocol.TvKey
import dev.tvremotr.app.remote.KeySender
import dev.tvremotr.app.remote.LinkStatus
import dev.tvremotr.app.remote.RemoteState
import dev.tvremotr.app.remote.TvVolume
import dev.tvremotr.app.ui.components.LocalKeySender
import dev.tvremotr.app.ui.screens.AppChoices
import dev.tvremotr.app.ui.screens.DevicesScreen
import dev.tvremotr.app.ui.screens.MoreContent
import dev.tvremotr.app.ui.screens.PadMode
import dev.tvremotr.app.ui.screens.PairingScreen
import dev.tvremotr.app.ui.screens.RemoteActions
import dev.tvremotr.app.ui.screens.RemoteScreen
import dev.tvremotr.app.ui.screens.SettingsScreen
import dev.tvremotr.app.ui.theme.TvRemoteTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val PHONE = "w411dp-h891dp-420dpi"

/** Renders every screen (images land in app/build/screenshots) and exercises the buttons. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE, application = android.app.Application::class)
class ScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val sent = mutableListOf<String>()
    private val sender = object : KeySender {
        override fun press(key: TvKey) { sent += "press $key" }
        override fun holdStart(key: TvKey) { sent += "hold $key" }
        override fun holdEnd(key: TvKey) { sent += "release $key" }
    }

    private val livingRoom = SavedTv("a", "Living Room TV", "192.168.1.20")
    private val connected = RemoteState(livingRoom, LinkStatus.Connected, volume = TvVolume(18, 100, false))

    @Test
    fun remoteLight() = shoot("remote-light") { RemoteScreen(connected, DefaultApps, RemoteActions()) }

    @Test
    fun remoteDark() = shoot("remote-dark", ThemeMode.Dark) { RemoteScreen(connected, DefaultApps, RemoteActions()) }

    @Test
    fun touchpad() = shoot("touchpad") { RemoteScreen(connected, DefaultApps, RemoteActions(), PadMode.Touch) }

    @Test
    fun numbers() = shoot("numbers", ThemeMode.Dark) { RemoteScreen(connected, DefaultApps, RemoteActions(), PadMode.Numbers) }

    @Test
    fun unreachable() = shoot("unreachable") {
        RemoteScreen(connected.copy(status = LinkStatus.Unreachable), DefaultApps, RemoteActions())
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-320dpi")
    fun smallPhone() = shoot("remote-small") { RemoteScreen(connected, DefaultApps, RemoteActions()) }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land-420dpi")
    fun landscape() = shoot("remote-landscape") { RemoteScreen(connected, DefaultApps, RemoteActions()) }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-240dpi")
    fun tablet() = shoot("remote-tablet") { RemoteScreen(connected, DefaultApps, RemoteActions()) }

    @Test
    fun more() = shoot("more") { MoreContent(DefaultApps, AppChoices(emptyList(), complete = false, loading = false), {}, false, {}, false, {}, {}, {}, {}) }

    @Test
    fun devices() = shoot("devices") {
        DevicesScreen(
            listOf(livingRoom, SavedTv("b", "Bedroom", "192.168.1.31")), "a",
            listOf(DiscoveredTv("c", "Kitchen Chromecast", "192.168.1.40")), true, {}, {}, {}, { _, _ -> }, {},
        )
    }

    @Test
    fun firstRun() = shoot("first-run") {
        DevicesScreen(emptyList(), null, emptyList(), true, null, {}, {}, { _, _ -> }, {})
    }

    @Test
    fun pairing() = shoot("pairing") { PairingScreen("Living Room TV", PairingState.EnterCode(), {}, {}, {}) }

    @Test
    fun settings() = shoot("settings") { SettingsScreen(Settings(), {}, {}) }

    @Test
    fun `tapping, holding and repeating`() {
        show { RemoteScreen(connected, DefaultApps, RemoteActions()) }

        touch("Home") { down(center); up() }
        assertEquals(listOf("press Home"), take())

        touch("Back") { down(center) }
        compose.mainClock.advanceTimeBy(600)
        touch("Back") { up() }
        assertEquals("holding is a long press", listOf("hold Back", "release Back"), take())

        touch("Volume up") { down(center) }
        assertEquals("volume reacts at once", listOf("press VolumeUp"), take())
        compose.mainClock.advanceTimeBy(700)
        touch("Volume up") { up() }
        assertEquals("then repeats", true, take().size in 3..5)

        touch("OK") { down(center); up() }
        assertEquals("the pad handles its centre", listOf("press Center"), take())
        touch("Left") { down(center); up() }
        assertEquals(listOf("press Left"), take())
    }

    @Test
    fun `swiping the touchpad moves, tapping selects`() {
        show { RemoteScreen(connected, DefaultApps, RemoteActions(), PadMode.Touch) }
        val pad = "Touchpad. Tap to select, swipe to move."
        touch(pad) { down(center); up() }
        assertEquals(listOf("press Center"), take())
        touch(pad) {
            down(center)
            repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(10 * density, 0f)) }
            up()
        }
        assertEquals(listOf("press Right", "press Right"), take())
    }

    @Test
    fun `screen readers can press keys`() {
        show { RemoteScreen(connected, DefaultApps, RemoteActions()) }
        compose.onNodeWithContentDescription("Mute").performClick()
        assertEquals(listOf("press Mute"), take())
    }

    private fun take() = sent.toList().also { sent.clear() }

    private fun touch(label: String, block: androidx.compose.ui.test.TouchInjectionScope.() -> Unit) {
        compose.onNodeWithContentDescription(label).performTouchInput(block)
    }

    private fun show(theme: ThemeMode = ThemeMode.Light, content: @Composable () -> Unit) {
        // Loading indicators never settle, so time only moves when a test says so.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalKeySender provides sender) {
                TvRemoteTheme(theme, wallpaperColors = false) { Surface { content() } }
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
    }

    private fun shoot(name: String, theme: ThemeMode = ThemeMode.Light, content: @Composable () -> Unit) {
        show(theme, content)
        compose.onRoot().captureRoboImage("build/screenshots/$name.png")
    }
}
