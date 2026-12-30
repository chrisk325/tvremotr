package dev.tvremotr.app.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import dev.tvremotr.protocol.MediaKind
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Receives one screenshot or recording. */
interface MediaSink {
    fun write(data: ByteArray)

    /** Makes the file visible in the gallery. */
    fun finish(): Uri
    fun discard()
}

/** Saves what the TV sends to the phone's gallery, under Pictures or Movies. */
class MediaSaver(private val context: Context) {
    fun open(kind: MediaKind): MediaSink {
        val time = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date())
        val isImage = kind == MediaKind.Image
        val name = if (isImage) "TV screenshot $time.png" else "TV recording $time.mp4"
        val mimeType = if (isImage) "image/png" else "video/mp4"
        val folder = if (isImage) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_MOVIES
        val collection = if (isImage) {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/$ALBUM")
            values.put(MediaStore.MediaColumns.IS_PENDING, 1)
            val uri = insert(collection, values)
            return Sink(open(uri)) { keep ->
                if (keep) {
                    val published = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                    context.contentResolver.update(uri, published, null, null)
                } else {
                    context.contentResolver.delete(uri, null, null)
                }
                uri
            }
        }
        @Suppress("DEPRECATION") // Scoped storage doesn't exist yet on these versions.
        val directory = File(Environment.getExternalStoragePublicDirectory(folder), ALBUM)
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("No access to storage")
        val file = File(directory, name)
        return Sink(file.outputStream()) { keep ->
            if (keep) {
                @Suppress("DEPRECATION")
                values.put(MediaStore.MediaColumns.DATA, file.path)
                insert(collection, values)
            } else {
                file.delete()
                Uri.EMPTY
            }
        }
    }

    private fun insert(collection: Uri, values: ContentValues): Uri =
        context.contentResolver.insert(collection, values) ?: throw IOException("The gallery refused the file")

    private fun open(uri: Uri): OutputStream =
        context.contentResolver.openOutputStream(uri) ?: throw IOException("Can't write to the gallery")

    private class Sink(private val out: OutputStream, private val close: (keep: Boolean) -> Uri) : MediaSink {
        override fun write(data: ByteArray) = out.write(data)

        override fun finish(): Uri {
            out.close()
            return close(true)
        }

        override fun discard() {
            runCatching { out.close() }
            runCatching { close(false) }
        }
    }

    private companion object {
        const val ALBUM = "TV Remotr"
    }
}
