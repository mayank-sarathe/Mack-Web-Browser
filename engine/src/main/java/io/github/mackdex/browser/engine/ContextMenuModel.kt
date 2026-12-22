package io.github.mackdex.browser.engine

/** What is under the pointer when the menu is asked for. Filled from WebView's hit test and a selection probe. */
data class ContextTarget(
    val linkUrl: String? = null, val linkText: String? = null, val imageUrl: String? = null,
    val selection: String? = null, val editable: Boolean = false, val privateTab: Boolean = false,
    val canGoBack: Boolean = false, val canGoForward: Boolean = false, val devToolsAvailable: Boolean = true,
    val searchEngineName: String = "",
)

enum class CtxAction {
    OPEN_LINK_TAB, OPEN_LINK_PRIVATE, OPEN_LINK_SPLIT, COPY_LINK, COPY_LINK_TEXT,
    OPEN_IMAGE_TAB, SAVE_IMAGE, COPY_IMAGE_URL,
    COPY_SELECTION, SEARCH_SELECTION, OPEN_SELECTION_URL,
    BACK, FORWARD, RELOAD, INSPECT,
}

/** One row of the menu. Rows of the same group sit together between separators. */
data class CtxItem(val action: CtxAction, val label: String, val enabled: Boolean = true)

/** Decides which actions the context menu offers. Pure, so the action sets for links, images, selections and plain pages are unit-tested. */
object ContextMenuModel {
    fun looksLikeUrl(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || t.contains(' ') || t.contains('\n')) return false
        return Regex("^(https?://|www\\.)\\S+$", RegexOption.IGNORE_CASE).matches(t) || Regex("^[a-z0-9-]+(\\.[a-z0-9-]+)+(:\\d+)?(/\\S*)?$", RegexOption.IGNORE_CASE).matches(t)
    }

    fun groups(t: ContextTarget): List<List<CtxItem>> {
        val out = ArrayList<List<CtxItem>>()
        val link = t.linkUrl?.takeIf { it.isNotBlank() && UrlPolicy.isNavigable(it) }
        if (link != null) out += listOfNotNull(
            CtxItem(CtxAction.OPEN_LINK_TAB, "Open link in new tab"),
            if (t.privateTab) null else CtxItem(CtxAction.OPEN_LINK_PRIVATE, "Open link in new private tab"),
            CtxItem(CtxAction.OPEN_LINK_SPLIT, "Open in Split View"),
            CtxItem(CtxAction.COPY_LINK, "Copy link address"),
            if (t.linkText.isNullOrBlank()) null else CtxItem(CtxAction.COPY_LINK_TEXT, "Copy link text"),
        )
        val img = t.imageUrl?.takeIf { it.isNotBlank() }
        if (img != null) out += listOfNotNull(
            CtxItem(CtxAction.OPEN_IMAGE_TAB, "Open image in new tab"),
            if (img.startsWith("http", true)) CtxItem(CtxAction.SAVE_IMAGE, "Save image") else null,
            if (img.startsWith("http", true)) CtxItem(CtxAction.COPY_IMAGE_URL, "Copy image address") else null,
        )
        val sel = t.selection?.trim().orEmpty()
        if (sel.isNotEmpty()) out += listOfNotNull(
            CtxItem(CtxAction.COPY_SELECTION, "Copy"),
            CtxItem(CtxAction.SEARCH_SELECTION, "Search ${t.searchEngineName.ifBlank { "the web" }} for \u201C${sel.take(32).replace('\n', ' ')}${if (sel.length > 32) "\u2026" else ""}\u201D"),
            if (looksLikeUrl(sel)) CtxItem(CtxAction.OPEN_SELECTION_URL, "Open as URL") else null,
        )
        out += listOfNotNull(
            CtxItem(CtxAction.BACK, "Back", t.canGoBack), CtxItem(CtxAction.FORWARD, "Forward", t.canGoForward), CtxItem(CtxAction.RELOAD, "Reload"),
            if (t.devToolsAvailable) CtxItem(CtxAction.INSPECT, "Inspect element") else null,
        )
        return out
    }

    fun actions(t: ContextTarget): List<CtxAction> = groups(t).flatten().map { it.action }
}
