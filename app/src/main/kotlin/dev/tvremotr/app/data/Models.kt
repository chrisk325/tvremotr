package dev.tvremotr.app.data

import dev.tvremotr.protocol.REMOTE_PORT

/** A TV this phone has paired with. [id] is its network service name, or its address if unknown. */
data class SavedTv(
    val id: String,
    val name: String,
    val host: String,
    /** Fingerprint of the TV's key, remembered on the first connection after pairing. */
    val fingerprint: String? = null,
    val port: Int = REMOTE_PORT,
)

/** A TV seen on the network right now. */
data class DiscoveredTv(val id: String, val name: String, val host: String, val port: Int = REMOTE_PORT)

/** Something to open on the TV: a deep link or an app's package name. */
data class AppShortcut(val name: String, val link: String)

enum class ThemeMode { System, Light, Dark }

/** How typed characters reach the TV. */
enum class TypingMode { Text, KeyPresses }

data class Settings(
    val theme: ThemeMode = ThemeMode.System,
    val wallpaperColors: Boolean = true,
    val haptics: Boolean = true,
    val volumeKeys: Boolean = true,
    val keepScreenOn: Boolean = false,
    val autoKeyboard: Boolean = true,
    val typingMode: TypingMode = TypingMode.Text,
)

val DefaultApps = listOf(
    AppShortcut("YouTube", "https://www.youtube.com"),
    AppShortcut("Netflix", "https://www.netflix.com/title"),
    AppShortcut("Prime Video", "https://app.primevideo.com"),
    AppShortcut("Disney+", "https://www.disneyplus.com"),
    AppShortcut("Spotify", "com.spotify.tv.android"),
    AppShortcut("Plex", "com.plexapp.android"),
    AppShortcut("Play Store", "com.android.vending"),
)
