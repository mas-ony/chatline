package app.chatline

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import android.widget.Toast
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.Executors

/** Puts what the page saves into the phone's Downloads, piece by piece, so that a long video does not have to fit in memory. */
class Downloads(private val app: Context, private val notifier: Notifier) {
    private class File(val uri: Uri, val name: String, val mime: String, val out: OutputStream)

    private val thread = Executors.newSingleThreadExecutor()
    private var file: File? = null

    /** The [name] was chosen by whoever sent the file. */
    fun begin(name: String, mime: String, done: (Boolean) -> Unit) = step(done) {
        drop() // The page was reloaded in the middle of another one.
        val safe = name.substringAfterLast('/').filterNot(Char::isISOControl).trim().ifEmpty { "file" }
        val entry = ContentValues().apply {
            put(MediaColumns.DISPLAY_NAME, safe)
            put(MediaColumns.MIME_TYPE, mime.substringBefore(';').ifEmpty { "application/octet-stream" })
            put(MediaColumns.IS_PENDING, 1)
        }
        val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, entry) ?: throw IOException("no place for $safe")
        file = File(uri, safe, entry.getAsString(MediaColumns.MIME_TYPE), app.contentResolver.openOutputStream(uri) ?: throw IOException("cannot write $uri"))
    }

    fun add(bytes: ByteArray, done: (Boolean) -> Unit) = step(done) { checkNotNull(file).out.write(bytes) }

    fun end(done: (Boolean) -> Unit) = step(done) {
        val saved = checkNotNull(file)
        saved.out.close()
        app.contentResolver.update(saved.uri, ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }, null, null)
        file = null
        notifier.saved(saved.name, saved.uri, saved.mime)
        toast(R.string.saved)
    }

    private fun step(done: (Boolean) -> Unit, work: () -> Unit) = thread.execute {
        try {
            work()
            done(true)
        } catch (_: Exception) { // A full phone, a name or type that Android refuses, or a step of a file that was given up.
            toast(R.string.not_saved)
            drop()
            done(false)
        }
    }

    /** Leaves no half file behind. */
    private fun drop() {
        val half = file ?: return
        file = null
        runCatching { half.out.close() }
        app.contentResolver.delete(half.uri, null, null)
    }

    private fun toast(text: Int) = Handler(Looper.getMainLooper()).post { Toast.makeText(app, text, Toast.LENGTH_SHORT).show() }
}
