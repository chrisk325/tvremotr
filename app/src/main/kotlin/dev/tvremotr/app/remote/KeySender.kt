package dev.tvremotr.app.remote

import dev.tvremotr.app.protocol.TvKey

/** Where buttons send their keys. */
interface KeySender {
    fun press(key: TvKey)
    fun holdStart(key: TvKey)
    fun holdEnd(key: TvKey)
}
