package io.github.mackdex.browser.ui

import android.content.Context

/** The built-in Meetings start page. It follows the chrome theme (not just the system one) through a class on the root element. */
class HomePage(private val context: Context, private val theme: ChromeTheme, private val materialYou: () -> Boolean = { false }) {
    private val raw: String = context.resources.openRawResource(R.raw.home).bufferedReader().use { it.readText() }
    /** Meeting tiles carry their official icon as an inline image: `{{mark:meet}}` in the template. */
    private val withMarks: String = Regex("\\{\\{mark:([a-z]+)\\}\\}").replace(raw) { m -> BrandIcons.dataUrl(context, m.groupValues[1])?.let { "<img alt=\"\" src=\"$it\">" }.orEmpty() }
    /** The Classic page as HTML, or the marker that makes the tab load the bundled Material You page when that choice is on. */
    fun html(): String = if (materialYou()) io.github.mackdex.browser.engine.HomePageTarget.MATERIAL_YOU else if (theme.dark) withMarks.replaceFirst("<html", "<html class=\"dk\"") else withMarks
}
