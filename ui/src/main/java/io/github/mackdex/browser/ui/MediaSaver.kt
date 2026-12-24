package io.github.mackdex.browser.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/** Writes finished files into Android's shared storage through MediaStore, so they show up in the Files app and the Gallery. */
class MediaSaver(private val context: Context) {
    private val resolver get() = context.contentResolver

    /** Copies [src] into the public Downloads folder. Returns its content URI, or null if Android refused. */
    fun saveDownload(src: File, name: String, mime: String?): Uri? = src.inputStream().use { saveDownload(it, name, mime) }

    fun saveDownload(bytes: ByteArray, name: String, mime: String?): Uri? = bytes.inputStream().use { saveDownload(it, name, mime) }

    private fun saveDownload(input: java.io.InputStream, name: String, mime: String?): Uri? = insert(
        MediaStore.Downloads.EXTERNAL_CONTENT_URI, name, mime?.takeIf { it.isNotBlank() } ?: "application/octet-stream", Environment.DIRECTORY_DOWNLOADS, input)

    /** Saves a PNG under Pictures/MackDex-Browser. */
    fun savePicture(bitmap: Bitmap, name: String): Uri? {
        val bytes = java.io.ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        return insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, name, "image/png", Environment.DIRECTORY_PICTURES + "/MackDex-Browser", bytes.inputStream())
    }

    private fun insert(collection: Uri, name: String, mime: String, folder: String, input: java.io.InputStream): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder); put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out -> copy(input, out) } ?: throw java.io.IOException("no stream")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            uri
        } catch (e: Exception) { runCatching { resolver.delete(uri, null, null) }; null }
    }

    /** File to file goes through the kernel (sendfile) instead of a 64 KiB user-space loop, which matters for multi-GB downloads. */
    private fun copy(input: java.io.InputStream, out: java.io.OutputStream) {
        if (input is java.io.FileInputStream && out is java.io.FileOutputStream) {
            val src = input.channel; val dst = out.channel; val size = src.size(); var pos = 0L
            while (pos < size) { val n = src.transferTo(pos, size - pos, dst); if (n <= 0) break; pos += n }
            if (pos >= size) return
            src.position(pos)
        }
        input.copyTo(out, 256 * 1024)
    }

    fun exists(uri: String?): Boolean = uri != null && try { resolver.openFileDescriptor(Uri.parse(uri), "r")?.use { true } ?: false } catch (_: Exception) { false }
    fun mimeOf(uri: String): String? = resolver.getType(Uri.parse(uri))
    fun delete(uri: String?) { if (uri != null) runCatching { resolver.delete(Uri.parse(uri), null, null) } }

    fun viewIntent(uri: String, mime: String?): Intent =
        Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), mime ?: mimeOf(uri) ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    fun shareIntent(uri: String, mime: String?): Intent = Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType(mime ?: mimeOf(uri) ?: "*/*").putExtra(Intent.EXTRA_STREAM, Uri.parse(uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun open(uri: String, mime: String?): Boolean = try { context.startActivity(viewIntent(uri, mime)); true } catch (_: Exception) { false }
    fun share(uri: String, mime: String?): Boolean = try { context.startActivity(shareIntent(uri, mime)); true } catch (_: Exception) { false }
}
