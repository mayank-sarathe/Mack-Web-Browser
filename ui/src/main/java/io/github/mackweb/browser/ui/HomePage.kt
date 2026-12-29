package io.github.mackweb.browser.ui

import android.content.Context

/** The built-in Meetings start page. It follows the chrome theme (not just the system one) through a class on the root element. */
@android.annotation.SuppressLint("ResourceType") // the drawables read here are image files, so their bytes can be read
class HomePage(private val context: Context, private val theme: ChromeTheme, private val materialYou: () -> Boolean = { false }) {
    private val raw: String = context.resources.openRawResource(R.raw.home).bufferedReader().use { it.readText() }
    /** Meeting tiles carry their official icon as an inline image: `{{mark:meet}}` in the template. */
    private val withMarks: String = Regex("\\{\\{mark:([a-z]+)\\}\\}").replace(raw) { m -> BrandIcons.dataUrl(context, m.groupValues[1])?.let { "<img alt=\"\" src=\"$it\">" }.orEmpty() }
    /**
     * `{{devphoto}}` in the developer strip: the developer's photo from the project README (docs/author.jpg, bundled as dev_photo.webp),
     * inlined so the page still loads nothing from the network.
     */
    private val withPhoto: String = withMarks.replace("{{devphoto}}", try {
        val b = context.resources.openRawResource(R.drawable.dev_photo).use { it.readBytes() }
        "<img class=\"face\" alt=\"Mayank Sarathe\" src=\"data:image/webp;base64," + android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP) + "\">"
    } catch (_: Exception) { "" })
    /**
     * `{{logo}}`: the real Mack logo on a transparent background (brand_logo_clear.webp), as a data URL. The page uses it wherever an "M" or
     * "Mack" mark appears, on dark, light and wallpaper surfaces alike; it never draws or letters one itself.
     */
    private val withLogo: String = withPhoto.replace("{{logo}}", try {
        val b = context.resources.openRawResource(R.drawable.brand_logo_clear).use { it.readBytes() }
        "data:image/webp;base64," + android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)
    } catch (_: Exception) { "" })
    /**
     * `{{apps}}`: the Apps panel's list, written from the one the Material You page bundles ([GoogleApps]), so both pages show the same
     * apps. If that list cannot be read the panel stays empty and the page hides its Apps button.
     */
    private val withApps: String = withLogo.replace("{{apps}}", try {
        fun asset(name: String) = context.assets.open(name).bufferedReader().use { it.readText() }
        GoogleApps.html(GoogleApps.parse(asset(GoogleApps.INDEX), asset(GoogleApps.STYLE))) { path -> assetDataUrl("material-you/$path", "image/webp") }
    } catch (_: Exception) { "" })
    /** `{{tododue}}`: the deadline rules and picker the Material You page also loads, so both pages read a deadline the same way. */
    private val withDue: String = withApps.replace("{{tododue}}", try {
        context.assets.open("material-you/scripts/todo-due.js").bufferedReader().use { it.readText() }
    } catch (_: Exception) { "" })
    /** mack-words.js: the page's own words in the app's language. Written into the Classic page and the private tab's page. */
    private val wordsJs: String = try { context.assets.open("material-you/scripts/mack-words.js").bufferedReader().use { it.readText() } } catch (_: Exception) { "" }
    /** `{{clockfont}}`: the bundled Poppins (SIL OFL 1.1) for the clock beside the logo, inlined: no font is ever fetched. */
    private val withFont: String = withDue.replace("{{wordsjs}}", wordsJs).replace("{{clockfont}}", assetDataUrl("material-you/fonts/Poppins-Regular.ttf", "font/ttf").orEmpty())
    /** A private tab's own page whichever Start Page is chosen; otherwise the Classic page as HTML, or the marker that makes the tab load the bundled Material You page when that choice is on. */
    fun html(private: Boolean = false): String = when {
        private -> PrivateHome.html(PrivateUi(context, theme.kit), StartWords.block(context), wordsJs)
        materialYou() -> io.github.mackweb.browser.engine.HomePageTarget.MATERIAL_YOU
        // `{{words}}` is filled on every load: the app's language may have changed since the last one.
        else -> (if (theme.dark) withFont.replaceFirst("<html", "<html class=\"dk\"") else withFont).replaceFirst("{{words}}", StartWords.block(context))
    }

    private fun assetDataUrl(path: String, mime: String): String? = try {
        "data:$mime;base64," + android.util.Base64.encodeToString(context.assets.open(path).use { it.readBytes() }, android.util.Base64.NO_WRAP)
    } catch (_: Exception) { null }
}
