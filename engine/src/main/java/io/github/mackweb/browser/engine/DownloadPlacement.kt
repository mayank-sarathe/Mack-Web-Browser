package io.github.mackweb.browser.engine

/** File names typed in the "Choose where to download" dialog. Pure, so every rule is unit-tested. */
object FileNames {
    /** A name that is safe to create: no path separators, no `..`, no control characters or NUL, never empty, at most 120 characters. */
    fun sanitize(raw: String, fallback: String = "download"): String {
        var s = DownloadNames.sanitize(raw).replace("..", "_")
        s = s.trim().trimEnd('.', ' ')
        return s.ifBlank { fallback }
    }

    /** [name], or `name (1).ext`, `name (2).ext` ... when the folder already has it (case-insensitive). */
    fun unique(name: String, taken: Collection<String>): String {
        val used = taken.mapTo(HashSet()) { it.lowercase() }
        if (name.lowercase() !in used) return name
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val stem = name.substring(0, dot); val ext = name.substring(dot)
        var n = 1
        while ("$stem ($n)$ext".lowercase() in used) n++
        return "$stem ($n)$ext"
    }

    private val RISKY = setOf("apk", "exe", "msi", "bat", "cmd", "com", "scr", "sh", "jar", "vbs", "js", "ps1", "dmg", "pkg", "deb", "rpm", "appimage")

    fun extension(name: String) = name.substringAfterLast('.', "").lowercase().takeIf { '.' in name.trimStart('.') }.orEmpty()

    /** Installable or runnable file types: the dialog shows a one-line warning under the name. */
    fun isRisky(name: String) = extension(name) in RISKY

    /** The extension was edited away or changed: the file may no longer open with the app that matches its type. */
    fun extensionChanged(original: String, edited: String) = extension(original) != extension(edited)
}

/** Where a finished download goes: a folder under the public Downloads, or a folder the user picked through the Android document picker. */
sealed class SaveTarget {
    /** [sub] is a sanitised relative path under Downloads ("" is Downloads itself, "Mack" is Downloads/Mack). */
    data class Downloads(val sub: String = "") : SaveTarget()
    data class Tree(val uri: String) : SaveTarget()

    fun encode(): String = when (this) { is Downloads -> "dl:$sub"; is Tree -> "tree:$uri" }

    companion object {
        val DEFAULT: SaveTarget = Downloads("")
        fun decode(s: String?): SaveTarget = when {
            s == null -> DEFAULT
            s.startsWith("dl:") -> Downloads(SavePaths.cleanSubfolder(s.removePrefix("dl:")))
            s.startsWith("tree:") && s.length > 5 -> Tree(s.removePrefix("tree:"))
            else -> DEFAULT
        }
    }
}

object SavePaths {
    /** `a/b` stays, but separators at the ends, `..`, `.`, backslashes, NUL and control characters go. Empty means Downloads itself. */
    fun cleanSubfolder(raw: String): String = raw.replace('\\', '/').split('/')
        .map { it.replace(Regex("[\\u0000-\\u001f:*?\"<>|]"), "").trim() }.filter { it.isNotEmpty() && it != "." && it != ".." }
        .joinToString("/") { it.take(60) }

    /** The MediaStore RELATIVE_PATH for a Downloads target. */
    fun relativePath(t: SaveTarget.Downloads): String = if (t.sub.isEmpty()) "Download" else "Download/${t.sub}"

    /** Short text for the folder row. [treeName] is the picked folder's display name when it is known. */
    fun label(t: SaveTarget, treeName: String? = null): String = when (t) {
        is SaveTarget.Downloads -> if (t.sub.isEmpty()) "Downloads" else "Downloads/${t.sub}"
        is SaveTarget.Tree -> treeName?.takeIf { it.isNotBlank() } ?: "Chosen folder"
    }

    class Resolved(val target: SaveTarget, val fellBack: Boolean)

    /** A picked folder that was deleted or whose permission was revoked is no longer usable: the file goes to Downloads instead, and the user is told. */
    fun resolve(target: SaveTarget, treeUsable: Boolean): Resolved =
        if (target is SaveTarget.Tree && !treeUsable) Resolved(SaveTarget.DEFAULT, true) else Resolved(target, false)
}

/** "Ask where to save files": on by default; ticking "Don't show again" in the dialog turns the same setting off. */
object AskWhere {
    fun afterDialog(currentlyAsking: Boolean, dontShowAgain: Boolean) = if (dontShowAgain) false else currentlyAsking
    /** Decimal units with two decimals, as the dialog shows it: 104,857,600 bytes is "104.86 MB". */
    fun sizeLabel(bytes: Long): String {
        if (bytes <= 0) return "Size unknown"
        if (bytes < 1000) return "$bytes B"
        val units = arrayOf("kB", "MB", "GB", "TB"); var v = bytes / 1000.0; var i = 0
        while (v >= 1000 && i < units.lastIndex) { v /= 1000; i++ }
        return "%.2f %s".format(java.util.Locale.US, v, units[i])
    }
}
