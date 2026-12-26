package io.github.mackweb.browser.engine

/** What `loadHomePage` is given besides plain HTML: the marker for the bundled Material You start page, served from the app's assets. */
object HomePageTarget {
    /** The tab title of the Start Page, Classic and Material You alike (each page's own `<title>` says the same). */
    const val TITLE = "New Tab"
    const val MATERIAL_YOU = "mackdex:material-you"
    const val ORIGIN = "https://appassets.androidplatform.net"
    const val MATERIAL_YOU_URL = "$ORIGIN/assets/material-you/index.html"
}
