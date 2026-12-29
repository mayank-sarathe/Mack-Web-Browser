package io.github.mackweb.browser.ui

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import io.github.mackweb.browser.engine.AskWhere
import io.github.mackweb.browser.engine.FileNames
import io.github.mackweb.browser.engine.SavePaths
import io.github.mackweb.browser.engine.SaveTarget

/**
 * "Choose where to download": a centred dialog with the file name (editable), its size, the folder and a "Don't show again" box that
 * is the same switch as Settings > Downloads > Ask where to save files. [show] returns at once; the size can arrive later through [probe].
 */
class DownloadPrompt(
    private val context: Context, private val theme: ChromeTheme, private val host: BrowserHost,
    private val prefs: DownloadPrefs, private val saver: MediaSaver,
) {
    private val kit get() = theme.kit
    private val open = HashSet<Dialog>()
    /** Questions held back while one is on screen: a new box on top would take the tap that was meant for the one under it. */
    private val waiting = ArrayDeque<Pair<() -> Unit, () -> Unit>>() // show it, or give it up

    /** Takes away every question, shown or waiting, for the private lock: a dialog would sit above the lock screen with the file's name. */
    fun dismiss() {
        val held = waiting.toList(); waiting.clear()
        held.forEach { it.second() }
        open.toList().forEach { it.dismiss() }
    }

    fun label(t: SaveTarget): String {
        val folder = (t as? SaveTarget.Tree)?.let { saver.treeName(it.uri) }
        val label = SavePaths.label(t, folder)
        // A folder the user named keeps its name: only the browser's own words are translated.
        return if (folder.isNullOrBlank()) context.said(label) else label
    }

    @android.annotation.SuppressLint("MissingPermission") // HIDE_OVERLAY_WINDOWS is declared by the app module
    /**
     * [probe] is given a callback for the real size once a quick HEAD request knows it. [go] gets the cleaned name and the folder.
     * [from] names the site when the download is being asked about for that reason; [closed] runs when the dialog goes away.
     */
    fun show(name: String, size: Long, probe: (((Long) -> Unit) -> Unit)?, from: String? = null, closed: () -> Unit = {}, go: (String, SaveTarget) -> Unit) {
        if (open.isNotEmpty()) { waiting.addLast({ show(name, size, probe, from, closed, go) } to closed); return }
        var shownAt = 0L
        var target = prefs.target
        if (target is SaveTarget.Tree && !saver.treeUsable(target.uri)) target = SaveTarget.DEFAULT
        val narrow = context.resources.displayMetrics.widthPixels < kit.dp(420)
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(22), kit.dp(22), kit.dp(22), kit.dp(16)); background = kit.popover() }
        // Header: download tile, title, size pill.
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val tile = android.widget.FrameLayout(context).apply { background = kit.shape(kit.accentSoft, kit.dp(12)) }
        tile.addView(kit.icon("download", kit.accent, 22), android.widget.FrameLayout.LayoutParams(kit.dp(24), kit.dp(24), Gravity.CENTER))
        head.addView(tile, LinearLayout.LayoutParams(kit.dp(44), kit.dp(44)).apply { marginEnd = kit.dp(14) })
        val titles = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(kit.text(context.getString(R.string.choose_where), 19f, kit.ink, true))
        if (!from.isNullOrEmpty()) titles.addView(kit.text(context.getString(R.string.site_wants_download, from), 13f, kit.mute, false, 2))
        val sizePill = kit.badge(context.sizeLabel(size), kit.mute, kit.surfacePill)
        titles.addView(sizePill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(6) })
        head.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(head)
        // File name: outlined, accent ring while focused.
        box.addView(kit.text(context.getString(R.string.file_name), 12f, kit.mute, true).apply { setPaddingRelative(kit.dp(2), kit.dp(18), 0, kit.dp(6)) })
        val edit = EditText(context).apply {
            setText(name); setSingleLine(true); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setTextColor(kit.ink); textSize = 16f; contentDescription = context.getString(R.string.file_name)
            background = kit.shape(Color.TRANSPARENT, kit.radius, kit.line); setPadding(kit.dp(14), kit.dp(11), kit.dp(14), kit.dp(11))
            setOnFocusChangeListener { v, f -> v.background = if (f) kit.shape(Color.TRANSPARENT, kit.radius, kit.accent, kit.dp(2)) else kit.shape(Color.TRANSPARENT, kit.radius, kit.line) }
            val dot = name.lastIndexOf('.'); setSelection(0, if (dot > 0) dot else name.length)
        }
        box.addView(edit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val warn = kit.text("", 12.5f, kit.warn).apply { setPaddingRelative(kit.dp(2), kit.dp(6), 0, 0); visibility = android.view.View.GONE }
        box.addView(warn)
        fun checkName() {
            val n = edit.text.toString()
            val msg = when {
                FileNames.isRisky(n) -> context.getString(R.string.risky_file)
                FileNames.extensionChanged(name, n) && n.isNotBlank() -> context.getString(R.string.extension_changed)
                else -> ""
            }
            warn.text = msg; warn.visibility = if (msg.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
        }
        edit.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) = checkName()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        checkName()
        // Save folder: tapping it opens Android's folder picker directly.
        box.addView(kit.text(context.getString(R.string.save_to), 12f, kit.mute, true).apply { setPaddingRelative(kit.dp(2), kit.dp(16), 0, kit.dp(6)) })
        val folderValue = kit.text(label(target), 15f, kit.ink, false, 1).apply { ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }
        val folderRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; isClickable = true; isFocusable = true; contentDescription = context.getString(R.string.save_folder)
            background = kit.ripple(kit.shape(Color.TRANSPARENT, kit.radius, kit.line), kit.radius); setPaddingRelative(kit.dp(14), kit.dp(11), kit.dp(10), kit.dp(11))
        }
        folderRow.addView(kit.icon("folder", kit.mute, 20), LinearLayout.LayoutParams(kit.dp(22), kit.dp(22)).apply { marginEnd = kit.dp(12) })
        folderRow.addView(folderValue, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        folderRow.addView(kit.icon("chevron", kit.faint, 16), LinearLayout.LayoutParams(kit.dp(18), kit.dp(18)))
        box.addView(folderRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // Footer.
        val dont = StyledDialog.check(context, kit, context.getString(R.string.dont_show_again)).apply { textSize = 13.5f }
        val dialog = Dialog(context).apply { requestWindowFeature(android.view.Window.FEATURE_NO_TITLE) }
        val cancel = kit.smallButton(context.getString(R.string.cancel)) { dialog.dismiss() }
        val ok = kit.smallButton(context.getString(R.string.download), primary = true) {
            if (android.os.SystemClock.uptimeMillis() - shownAt < GUARD_MS) return@smallButton // tapped before the box could be read
            val clean = FileNames.sanitize(edit.text.toString(), FileNames.sanitize(name))
            prefs.askWhere = AskWhere.afterDialog(prefs.askWhere, dont.isChecked)
            prefs.target = target
            dialog.dismiss(); go(clean, target)
        }
        val footer = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        if (narrow) box.addView(dont, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(8); marginStart = -kit.dp(2) })
        else footer.addView(dont, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (narrow) footer.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        footer.addView(cancel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        footer.addView(ok, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = kit.dp(10) })
        box.addView(footer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(16) })
        folderRow.setOnClickListener { pickTree { t -> target = t; folderValue.text = label(t) } }
        box.isFocusableInTouchMode = true; box.requestFocus()   // the name field is not focused on open, so the keyboard stays down until it is tapped
        dialog.setContentView(box)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(minOf(context.resources.displayMetrics.widthPixels - kit.dp(32), kit.dp(460)), WindowManager.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        }
        dialog.setOnDismissListener { open.remove(dialog); closed(); waiting.removeFirstOrNull()?.first?.invoke() }
        // A question for an Activity that is already gone is left unasked: showing it would crash.
        if (GoogleProfileAuth.activityOf(context)?.isDestroyed == true) return
        dialog.show()
        // Another app's window must not cover a box that saves a file. Only on the device's own screen, as in StyledDialog.
        if (android.os.Build.VERSION.SDK_INT >= 31 && context.display?.displayId == android.view.Display.DEFAULT_DISPLAY) dialog.window?.setHideOverlayWindows(true)
        shownAt = android.os.SystemClock.uptimeMillis()
        open.add(dialog)
        probe?.invoke { total -> if (total > 0 && dialog.isShowing) sizePill.text = context.sizeLabel(total) }
    }

    /** Straight to Android's folder picker: no menu of our own in between. A cancelled picker leaves the folder as it was. */
    private fun pickTree(picked: (SaveTarget) -> Unit) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
        host.startForResult(intent) { code, data ->
            val uri: Uri = data?.data ?: return@startForResult
            if (code != android.app.Activity.RESULT_OK) return@startForResult
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                picked(SaveTarget.Tree(uri.toString()))
            } catch (e: Exception) { android.widget.Toast.makeText(context, context.getString(R.string.folder_unusable), android.widget.Toast.LENGTH_LONG).show() }
        }
    }

    private companion object { const val GUARD_MS = 500L }
}
