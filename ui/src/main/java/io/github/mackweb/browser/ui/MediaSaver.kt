package io.github.mackweb.browser.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.DocumentsContract
import io.github.mackweb.browser.engine.SavePaths
import io.github.mackweb.browser.engine.SaveTarget
import java.io.File

/** Writes finished files into Android's shared storage through MediaStore, so they show up in the Files app and the Gallery. */
class MediaSaver(private val context: Context) {
    private val resolver get() = context.contentResolver

    /** Copies [src] into the public Downloads folder. Returns its content URI, or null if Android refused. */
    fun saveDownload(src: File, name: String, mime: String?): Uri? = src.inputStream().use { saveDownload(it, name, mime) }

    fun saveDownload(bytes: ByteArray, name: String, mime: String?): Uri? = bytes.inputStream().use { saveDownload(it, name, mime) }

    private fun saveDownload(input: java.io.InputStream, name: String, mime: String?): Uri? = insert(
        MediaStore.Downloads.EXTERNAL_CONTENT_URI, name, mime?.takeIf { it.isNotBlank() } ?: "application/octet-stream", Environment.DIRECTORY_DOWNLOADS, input)

    /** Where a download ended up. [fellBack]: the chosen folder could not be used, so the file went to Downloads. */
    class Published(val uri: Uri?, val fellBack: Boolean)

    fun saveDownload(src: File, name: String, mime: String?, target: SaveTarget): Published = publish({ src.inputStream() }, name, mime, target)
    fun saveDownload(bytes: ByteArray, name: String, mime: String?, target: SaveTarget): Published = publish({ bytes.inputStream() }, name, mime, target)

    private fun publish(open: () -> java.io.InputStream, name: String, mime: String?, target: SaveTarget): Published {
        val type = mime?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        val r = SavePaths.resolve(target, (target as? SaveTarget.Tree)?.let { treeUsable(it.uri) } ?: true)
        var fellBack = r.fellBack
        val chosen = r.target
        var dest = SaveTarget.Downloads("")
        if (chosen is SaveTarget.Tree) {
            open().use { createInTree(chosen.uri, name, type, it) }?.let { return Published(it, false) }
            fellBack = true   // the folder looked fine but the provider refused: keep the download, in Downloads
        } else dest = chosen as SaveTarget.Downloads
        val uri = open().use { insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, name, type, SavePaths.relativePath(dest), it) }
        return Published(uri, fellBack)
    }

    /** The picked folder still exists and the persisted permission to write into it is still ours. */
    fun treeUsable(tree: String): Boolean = try {
        val u = Uri.parse(tree)
        val held = resolver.persistedUriPermissions.any { it.uri == u && it.isWritePermission }
        held && resolver.query(DocumentsContract.buildDocumentUriUsingTree(u, DocumentsContract.getTreeDocumentId(u)), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { it.moveToFirst() } == true
    } catch (_: Exception) { false }

    /** Lets go of the persisted grant for a folder that no longer exists, so it stops counting against the system's limit. */
    fun forgetTree(tree: String) { runCatching { resolver.releasePersistableUriPermission(Uri.parse(tree), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } }

    /**
     * Releases grants this app holds for folders on the device's own storage that no longer exist (deleted in a file manager), so they stop
     * counting against the system's limit of persisted grants. Only `primary:` trees are touched: an SD card or USB drive that is merely
     * unplugged looks the same as a deleted folder, and its grant must survive. Never releases the current default folder.
     */
    fun pruneDeadPrimaryTrees(keep: String?) {
        runCatching {
            resolver.persistedUriPermissions.map { it.uri }.filter { it.toString() != keep }.forEach { u ->
                val id = runCatching { DocumentsContract.getTreeDocumentId(u) }.getOrNull() ?: return@forEach
                if (!id.startsWith("primary:") || u.authority != "com.android.externalstorage.documents") return@forEach
                val alive = try {
                    resolver.query(DocumentsContract.buildDocumentUriUsingTree(u, id), arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { it.moveToFirst() } == true
                } catch (_: Exception) { false }
                if (!alive) forgetTree(u.toString())
            }
        }
    }

    fun treeName(tree: String): String? = try {
        val u = Uri.parse(tree)
        resolver.query(DocumentsContract.buildDocumentUriUsingTree(u, DocumentsContract.getTreeDocumentId(u)), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (_: Exception) { null }

    private fun createInTree(tree: String, name: String, mime: String, input: java.io.InputStream): Uri? {
        val u = Uri.parse(tree)
        return try {
            val parent = DocumentsContract.buildDocumentUriUsingTree(u, DocumentsContract.getTreeDocumentId(u))
            val doc = DocumentsContract.createDocument(resolver, parent, mime, name) ?: return null
            try { resolver.openOutputStream(doc)?.use { out -> copy(input, out) } ?: throw java.io.IOException("no stream"); doc }
            catch (e: Exception) { runCatching { DocumentsContract.deleteDocument(resolver, doc) }; null }
        } catch (_: Exception) { null }
    }

    /** Names already in the target folder (what this app can see), for collision numbering. */
    fun existingNames(target: SaveTarget): Set<String> = try {
        when (target) {
            is SaveTarget.Downloads -> {
                val rel = SavePaths.relativePath(target) + "/"
                val out = HashSet<String>()
                resolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), "${MediaStore.MediaColumns.RELATIVE_PATH}=?", arrayOf(rel), null)?.use { while (it.moveToNext()) out += it.getString(0) }
                out
            }
            is SaveTarget.Tree -> {
                val u = Uri.parse(target.uri); val out = HashSet<String>()
                val kids = DocumentsContract.buildChildDocumentsUriUsingTree(u, DocumentsContract.getTreeDocumentId(u))
                resolver.query(kids, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { while (it.moveToNext()) out += it.getString(0) }
                out
            }
        }
    } catch (_: Exception) { emptySet() }

    /** Saves a PNG under Pictures/Mack-Web-Browser. */
    fun savePicture(bitmap: Bitmap, name: String): Uri? {
        val bytes = java.io.ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        return insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, name, "image/png", Environment.DIRECTORY_PICTURES + "/Mack-Web-Browser", bytes.inputStream())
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
    fun delete(uri: String?) {
        if (uri == null) return
        val u = Uri.parse(uri)
        if (DocumentsContract.isDocumentUri(context, u)) runCatching { DocumentsContract.deleteDocument(resolver, u) } else runCatching { resolver.delete(u, null, null) }
    }

    fun viewIntent(uri: String, mime: String?): Intent =
        Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), mime ?: mimeOf(uri) ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    fun shareIntent(uri: String, mime: String?): Intent = Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType(mime ?: mimeOf(uri) ?: "*/*").putExtra(Intent.EXTRA_STREAM, Uri.parse(uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun open(uri: String, mime: String?): Boolean = try { context.startActivity(viewIntent(uri, mime)); true } catch (_: Exception) { false }
    fun share(uri: String, mime: String?): Boolean = try { context.startActivity(shareIntent(uri, mime)); true } catch (_: Exception) { false }
}
