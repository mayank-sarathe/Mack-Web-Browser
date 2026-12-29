package io.github.mackweb.browser.ui

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import io.github.mackweb.browser.engine.CaptureKind
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.UploadFiles
import io.github.mackweb.browser.engine.UploadFlow
import io.github.mackweb.browser.engine.UploadOption
import io.github.mackweb.browser.engine.UploadPlan
import io.github.mackweb.browser.engine.UploadPorts
import java.io.File

/** Mack's own [FileProvider] (a class of its own, so no library's provider can collide with it in the manifest). */
class MackFileProvider : FileProvider() {
    companion object {
        /** A content URI for [file], which must lie in a folder `file_paths.xml` names. */
        fun uriFor(context: Context, file: File) = getUriForFile(context, context.packageName + ".files", file)
    }
}

/**
 * A page's file field: the camera, a sheet with the ways to fill it, or the file picker. [UploadPlan] decides which and [UploadFlow]
 * makes sure the page is answered once; this class is their Android side. The camera writes to a file in Mack's cache that only it
 * is let into, and that goes again when nothing was taken, when its tab is closed, when browsing data is cleared, with the private
 * session and at the next start. What a private tab's camera made while the lock took the tab away is kept and handed over at unlock.
 */
class FileUpload(
    private val context: Context, private val theme: ChromeTheme, private val host: BrowserHost, private val model: TabsModel,
    private val signals: UiSignals, private val hidden: (EngineTab) -> Boolean,
) {
    private val files = UploadFiles(File(context.cacheDir, "uploads")).also { it.clear() }
    private val flow = UploadFlow()
    private var sheet: Dialog? = null
    /** The file waiting for [tab] to be unlocked. One at most: a locked tab cannot open the camera. */
    private class Kept(val tab: EngineTab, val give: () -> Unit) {
        /** The view that asked. A page unloaded and loaded again has a new one, and its file field is gone. */
        val page = tab.view
    }
    private var kept: Kept? = null

    init {
        // With the window gone no page is left to read them.
        (context as? LifecycleOwner)?.lifecycle?.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) = files.clear()
        })
    }

    fun choose(tab: EngineTab, acceptTypes: List<String>, capture: Boolean, multiple: Boolean, result: (List<String>?) -> Unit) {
        dismissSheet()
        files.dropClosed(model.tabs.mapTo(HashSet()) { it.id }, includePrivate = tab.isPrivate)
        val plan = UploadPlan.of(acceptTypes, capture, multiple) { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
        flow.start(plan, Ports(tab), result)
    }

    /** True when the sheet was open. Its file field is then answered with nothing. */
    fun dismissSheet(): Boolean {
        val open = sheet?.isShowing == true
        sheet?.dismiss(); sheet = null
        return open
    }

    fun tabClosed(tab: EngineTab) = files.dropTab(tab.id)

    /** Browsing data is being cleared: every captured file goes, also one that still waits. */
    fun clear() { kept = null; files.clear() }

    fun privateSessionEnded() { kept = null; files.clearPrivate() }

    /** The private tabs are back: a waiting file goes to its page. A page lost meanwhile is said, never passed over. */
    fun privateUnlocked() {
        val k = kept?.takeUnless { hidden(it.tab) } ?: return
        kept = null
        if (k.tab in model.tabs && !k.tab.isSleeping && k.tab.view === k.page) k.give() else signals.toast(context.said(UploadFlow.LOST))
    }

    private inner class Ports(private val tab: EngineTab) : UploadPorts {
        /** Only the tab on screen may raise the camera or be given its picture. */
        override fun stillWanted() = (tab === model.current || tab === model.split) && !hidden(tab)

        override fun hasCamera() = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

        // The manifest declares CAMERA, so Android refuses the camera app to Mack until the permission is held.
        override fun askCamera(done: (Boolean) -> Unit) =
            if (host.hasPermission(Manifest.permission.CAMERA)) done(true) else host.requestPermissions(arrayOf(Manifest.permission.CAMERA), done)

        override fun capture(kind: CaptureKind, done: (String?) -> Boolean): Boolean {
            var file: File? = null
            var open = true
            return try {
                val target = files.create(tab.id, tab.isPrivate, kind, System.currentTimeMillis()).also { file = it }
                val uri = MackFileProvider.uriFor(context, target)
                val ask = Intent(if (kind == CaptureKind.PHOTO) MediaStore.ACTION_IMAGE_CAPTURE else MediaStore.ACTION_VIDEO_CAPTURE)
                    .putExtra(MediaStore.EXTRA_OUTPUT, uri).addFlags(GRANT)
                ask.clipData = ClipData.newRawUri("", uri) // carries the grant to the camera app
                host.startForResult(ask) { code, _ ->
                    if (!open) return@startForResult
                    context.revokeUriPermission(uri, GRANT)
                    val taken = code == Activity.RESULT_OK && target.length() > 0
                    if (code == Activity.RESULT_OK && !taken) note(context.getString(R.string.camera_no_file))
                    if (!done(if (taken) uri.toString() else null)) files.discard(target)
                }
                true
            } catch (_: Exception) { // no camera app, or Android refused it
                open = false
                file?.let(files::discard)
                false
            }
        }

        override fun pick(mimes: List<String>, multiple: Boolean, done: (List<String>?) -> Unit) = host.pickFiles(mimes, multiple, done)

        override fun showOptions(options: List<UploadOption>, onPick: (UploadOption) -> Unit, onDismiss: () -> Unit) {
            var picked = false
            val buttons = options.mapIndexed { i, o ->
                StyledDialog.Btn(o.words(context), if (i == 0) StyledDialog.Btn.Kind.PRIMARY else StyledDialog.Btn.Kind.PLAIN) { picked = true; onPick(o) }
            } + StyledDialog.Btn(context.getString(R.string.cancel))
            val dialog = StyledDialog.choices(context, theme.kit, context.getString(R.string.add_file), buttons = buttons)
            if (!dialog.isShowing) return onDismiss()
            sheet = dialog
            dialog.setTitle(context.getString(R.string.add_file)) // what TalkBack announces
            // Posted, so that a button's own action has run whatever order Android reports the two in.
            dialog.setOnDismissListener { signals.ui.post { if (!picked) onDismiss() } }
        }

        override fun keepUntilUnlocked(give: () -> Unit): Boolean {
            if (!hidden(tab)) return false
            // The lock unloads a page it cannot silence: there is nothing left to hand the file to.
            if (tab.isSleeping) { note(UploadFlow.LOST); return false }
            kept = Kept(tab, give)
            return true
        }

        override fun note(text: String) = signals.toast(context.said(text))
    }

    private companion object {
        const val GRANT = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
