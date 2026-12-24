package io.github.mackdex.browser.ui

import android.app.AlertDialog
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
import io.github.mackdex.browser.engine.AskWhere
import io.github.mackdex.browser.engine.FileNames
import io.github.mackdex.browser.engine.SavePaths
import io.github.mackdex.browser.engine.SaveTarget

/**
 * "Choose where to download": a centred dialog with the file name (editable), its size, the folder and a "Don't show again" box that
 * is the same switch as Settings > Downloads > Ask where to save files. [show] returns at once; the size can arrive later through [probe].
 */
class DownloadPrompt(
    private val context: Context, private val theme: ChromeTheme, private val host: BrowserHost,
    private val prefs: DownloadPrefs, private val saver: MediaSaver,
) {
    private val kit get() = theme.kit

    fun label(t: SaveTarget): String = SavePaths.label(t, (t as? SaveTarget.Tree)?.let { saver.treeName(it.uri) })

    /** [probe] is given a callback for the real size once a quick HEAD request knows it. [go] gets the cleaned name and the folder. */
    fun show(name: String, size: Long, probe: (((Long) -> Unit) -> Unit)?, go: (String, SaveTarget) -> Unit) {
        var target = prefs.target
        if (target is SaveTarget.Tree && !saver.treeUsable(target.uri)) target = SaveTarget.DEFAULT
        val dp = kit.dp(1).coerceAtLeast(1)
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(24), kit.dp(22), kit.dp(24), kit.dp(16)); background = kit.popover() }
        box.addView(kit.text("Choose where to download", 20f, kit.ink, true))
        val sizeText = kit.text(AskWhere.sizeLabel(size), 14f, kit.mute).apply { setPadding(0, kit.dp(4), 0, kit.dp(14)) }
        box.addView(sizeText)
        val edit = EditText(context).apply {
            setText(name); setSingleLine(true); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setTextColor(kit.ink); textSize = 16f; contentDescription = "File name"
            background = kit.shape(Color.TRANSPARENT, kit.radius, kit.line); setPadding(kit.dp(14), kit.dp(10), kit.dp(14), kit.dp(10))
            val dot = name.lastIndexOf('.'); setSelection(0, if (dot > 0) dot else name.length)
        }
        box.addView(edit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val warn = kit.text("", 12.5f, kit.warn).apply { setPadding(0, kit.dp(6), 0, 0); visibility = android.view.View.GONE }
        box.addView(warn)
        fun checkName() {
            val n = edit.text.toString()
            val msg = when {
                FileNames.isRisky(n) -> "This type of file can install or run code. Keep it only if you trust the site."
                FileNames.extensionChanged(name, n) && n.isNotBlank() -> "The file extension changed, so it may not open with the same app."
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
        val chevron = kit.icon("chevron", kit.faint, 16)
        val folderRow = kit.row(kit.icon("download", kit.mute), "Folder", label(target), chevron)
        val folderSub = (folderRow.getChildAt(1) as? LinearLayout)?.getChildAt(1) as? TextView
        folderRow.setPadding(0, kit.dp(10), 0, kit.dp(2))
        box.addView(folderRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(6) })
        val dont = CheckBox(context).apply { text = "Don't show again"; setTextColor(kit.ink); textSize = 14f; buttonTintList = android.content.res.ColorStateList.valueOf(kit.accent) }
        box.addView(dont, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(6) })
        val dialog = Dialog(context).apply { requestWindowFeature(android.view.Window.FEATURE_NO_TITLE) }
        val buttons = LinearLayout(context).apply { gravity = Gravity.END }
        buttons.addView(kit.smallButton("Cancel") { dialog.dismiss() })
        buttons.addView(kit.smallButton("Download", primary = true) {
            val clean = FileNames.sanitize(edit.text.toString(), FileNames.sanitize(name))
            prefs.askWhere = AskWhere.afterDialog(prefs.askWhere, dont.isChecked)
            prefs.target = target
            dialog.dismiss(); go(clean, target)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(34)).apply { marginStart = kit.dp(10) })
        box.addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(12) })
        folderRow.setOnClickListener { chooseFolder(target) { t -> target = t; folderSub?.text = label(t) } }
        box.isFocusableInTouchMode = true; box.requestFocus()   // the name field is not focused on open, so the keyboard stays down until it is tapped
        dialog.setContentView(box)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(minOf(context.resources.displayMetrics.widthPixels - kit.dp(32), kit.dp(460)), WindowManager.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        }
        dialog.show()
        probe?.invoke { total -> if (total > 0 && dialog.isShowing) sizeText.text = AskWhere.sizeLabel(total) }
    }

    private fun chooseFolder(current: SaveTarget, picked: (SaveTarget) -> Unit) {
        val items = ArrayList<Pair<String, () -> Unit>>()
        items += "Downloads" to { picked(SaveTarget.Downloads("")) }
        items += "Downloads/Mack" to { picked(SaveTarget.Downloads("Mack")) }
        if (current is SaveTarget.Tree) items += "${label(current)} (last chosen)" to { picked(current) }
        items += "New folder in Downloads\u2026" to { newSubfolder(picked) }
        items += "Choose another folder\u2026" to { pickTree(picked) }
        AlertDialog.Builder(context).setTitle("Save to").setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }.setNegativeButton("Cancel", null).show()
    }

    private fun newSubfolder(picked: (SaveTarget) -> Unit) {
        val et = EditText(context).apply { setSingleLine(true); hint = "Folder name"; setPadding(kit.dp(24), kit.dp(12), kit.dp(24), kit.dp(12)) }
        AlertDialog.Builder(context).setTitle("New folder in Downloads").setView(et).setNegativeButton("Cancel", null)
            .setPositiveButton("Use") { _, _ -> picked(SaveTarget.Downloads(SavePaths.cleanSubfolder(et.text.toString()))) }.show()
    }

    private fun pickTree(picked: (SaveTarget) -> Unit) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
        host.startForResult(intent) { code, data ->
            val uri: Uri = data?.data ?: return@startForResult
            if (code != android.app.Activity.RESULT_OK) return@startForResult
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                picked(SaveTarget.Tree(uri.toString()))
            } catch (e: Exception) { android.widget.Toast.makeText(context, "That folder cannot be used for downloads", android.widget.Toast.LENGTH_LONG).show() }
        }
    }
}
