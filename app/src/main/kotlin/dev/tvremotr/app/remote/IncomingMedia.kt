package dev.tvremotr.app.remote

import android.net.Uri
import dev.tvremotr.app.data.MediaSink
import dev.tvremotr.protocol.MediaKind
import dev.tvremotr.protocol.TvMessage
import java.io.IOException

/**
 * Writes files from the TV straight to storage on the connection's own thread. Reading only as
 * fast as they can be written keeps long recordings out of memory.
 */
class IncomingMedia(
    private val open: (MediaKind) -> MediaSink,
    private val onProgress: (Float) -> Unit,
    /** Called with null when the file couldn't be saved. */
    private val onDone: (MediaKind, Uri?) -> Unit,
) {
    private var kind = MediaKind.Image
    private var sink: MediaSink? = null
    private var size = 0
    private var received = 0L
    private var percent = -1

    /** Returns false for messages that aren't about files. */
    fun handle(message: TvMessage): Boolean {
        when (message) {
            is TvMessage.MediaStart -> {
                abort()
                kind = message.kind
                size = message.size
                received = 0
                percent = -1
                sink = attempt { open(kind) }
            }
            is TvMessage.MediaChunk -> {
                sink?.let { if (attempt { it.write(message.data) } == null) abort() }
                received += message.data.size
                reportProgress()
            }
            is TvMessage.MediaEnd -> {
                val uri = sink?.takeIf { received == size.toLong() }?.let { attempt { it.finish() } }
                if (uri == null) abort()
                sink = null
                onDone(kind, uri)
            }
            else -> return false
        }
        return true
    }

    /** Throws away a half-received file. */
    fun abort() {
        sink?.discard()
        sink = null
    }

    private fun reportProgress() {
        if (size <= 0) return
        val now = (received * 100 / size).toInt()
        if (now == percent) return
        percent = now
        onProgress(now / 100f)
    }

    /** Storage can fail in many ways (full, no permission, removed card); none may end the connection. */
    private fun <T : Any> attempt(block: () -> T): T? = try {
        block()
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }
}
