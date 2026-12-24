package io.github.mackweb.browser.engine

/** What `loadHomePage` is given besides plain HTML: the marker for the bundled Material You start page, served from the app's assets. */
object HomePageTarget {
    const val MATERIAL_YOU = "mackdex:material-you"
    const val ORIGIN = "https://appassets.androidplatform.net"
    const val MATERIAL_YOU_URL = "$ORIGIN/assets/material-you/index.html"
}
