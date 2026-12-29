package io.github.mackweb.browser.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.location.Location
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import io.github.mackweb.browser.engine.Coord
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.MapCoords
import io.github.mackweb.browser.engine.MapPages
import org.json.JSONObject
import org.json.JSONTokener

/** What the coordinate tool needs from the browser. */
interface CoordHost {
    val currentTab: EngineTab?
    fun hasLocationPermission(): Boolean
    fun requestLocationPermission(done: (Boolean) -> Unit)
    fun openUrl(url: String)
}

/**
 * One-tap "copy precise lat/long". Order of trust: the exact pin in the URL (`!3d..!4d..`), what the map page itself shows for the selected
 * place, the map centre (`@lat,lng`), then the device's GPS. Values are kept as text, so no digit is rounded away.
 */
class CoordTool(private val context: Context, private var kit: Kit, private val host: CoordHost) {
    private val main = Handler(Looper.getMainLooper())
    val pill = TextView(context).apply { visibility = View.GONE; setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.CENTER; setPadding(kit.dp(16), kit.dp(10), kit.dp(16), kit.dp(10)); fontFeatureSettings = "tnum" }
    private var popup: PopupWindow? = null
    private var hideJob: Runnable? = null
    var format = 0 // 0 decimal, 1 DMS, 2 JSON, 3 maps link

    fun restyle(k: Kit) { kit = k }

    /** The toolbar pin shows only on map services or when the address carries coordinates; never on Home or browser pages. */
    fun visibleFor(url: String?) = MapPages.showsPin(url)

    /** The exact pin is already in the address (shows the accent dot on the button). */
    fun hasExactPin(url: String?) = MapCoords.pin(url) != null

    fun text(c: Coord) = when (format) { 1 -> c.dms; 2 -> c.json; 3 -> c.mapsLink; else -> c.decimal }

    fun copy(c: Coord, asFormat: Boolean = true) {
        val value = if (asFormat) text(c) else c.decimal
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Coordinates", value))
        showPill(context.getString(R.string.coord_copied, value))
    }

    fun showPill(msg: String) {
        pill.text = msg; pill.background = kit.shape(Color.parseColor("#E61F2430"), kit.dp(24)); pill.visibility = View.VISIBLE; pill.alpha = 0f
        pill.animate().alpha(1f).setDuration(140).start()
        hideJob?.let { main.removeCallbacks(it) }
        hideJob = Runnable { pill.animate().alpha(0f).setDuration(200).withEndAction { pill.visibility = View.GONE }.start() }.also { main.postDelayed(it, 2800) }
    }

    /**
     * Page probe (read-only). On map pages it reads the places where the map shows the exact pin: right-click / context menu items, the place
     * card's coordinate button and `aria-label`s, which carry 14 to 15 decimals even when the address only has 7. Elsewhere it also reads
     * canonical / image metadata and visible text.
     */
    private fun probeJs(map: Boolean) = """(function(){try{var o={m:[],t:[],d:[]};var R=/-?\d{1,3}\.\d{4,}\s*,\s*-?\d{1,3}\.\d{4,}/;
var els=document.querySelectorAll('[role=menuitem],[role=menu] *,[data-item-id],[data-tooltip],[aria-label],button,.fontBodyMedium,.fontTitleSmall');
for(var i=0;i<els.length&&i<4000&&o.d.length<24;i++){var e=els[i];var a=e.getAttribute('aria-label')||'';var s=e.getAttribute('data-tooltip')||'';var t=e.children.length==0?(e.textContent||''):'';
[a,s,t].forEach(function(x){if(x&&x.length<120&&R.test(x))o.d.push(x)})}
if(!$map){['link[rel=canonical]','meta[property="og:image"]','meta[itemprop=image]','meta[property="og:url"]'].forEach(function(q){var e=document.querySelector(q);if(e)o.m.push(e.content||e.href)});
var tx=document.body?document.body.innerText.slice(0,200000):'';var m=tx.match(/-?\d{1,2}\.\d{4,}\s*,\s*-?\d{1,3}\.\d{4,}/g);if(m)o.t=m.slice(0,5)}
return JSON.stringify(o)}catch(e){return '{}'}})()"""

    /** The most precise coordinate the open page shows for itself, or null. */
    fun probe(done: (Coord?) -> Unit) {
        val tab = host.currentTab ?: return done(null)
        val map = MapPages.isMapUrl(tab.url)
        tab.evaluate(probeJs(map)) { raw ->
            val c = try {
                val s = (JSONTokener(raw ?: "").nextValue() as? String) ?: ""
                val o = JSONObject(s)
                fun list(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
                MapCoords.mostPrecise(list("d"))
                    ?: list("m").firstNotNullOfOrNull { MapCoords.parse(it) }?.copy(source = Coord.Source.PAGE)
                    ?: MapCoords.fromText(list("t").joinToString("\n"))
            } catch (_: Exception) { null }
            main.post { done(c) }
        }
    }

    @SuppressLint("MissingPermission")
    fun gps(done: (Coord?, Float?) -> Unit) {
        if (!host.hasLocationPermission()) { done(null, null); return }
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        fun fin(l: Location?) = done(l?.let { Coord.of(it.latitude, it.longitude, Coord.Source.GPS) }, l?.accuracy)
        try {
            val provider = listOf(LocationManager.GPS_PROVIDER, LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER).firstOrNull { lm.isProviderEnabled(it) }
            if (provider == null) { fin(null); return }
            val last = lm.getLastKnownLocation(provider)
            lm.getCurrentLocation(provider, null, context.mainExecutor) { l -> fin(l ?: last) }
        } catch (_: Exception) { fin(null) }
    }

    /**
     * Single tap: the best coordinate onto the clipboard, every digit kept. The page's own pin (map menu / place card) is read first because it
     * has more decimals than the address; the address pin, the map centre and live GPS follow.
     */
    fun quickCopy() {
        val url = host.currentTab?.url
        val urlPin = MapCoords.pin(url)
        if (urlPin == null) showPill(context.getString(R.string.coord_looking))
        probe { page ->
            val best = listOfNotNull(page, urlPin).maxWithOrNull(compareBy<Coord> { MapCoords.precision(it) }.thenBy { if (it === page) 1 else 0 })
            if (best != null) { copy(best); return@probe }
            MapCoords.view(url)?.let { copy(it); return@probe }
            gps { g, _ ->
                if (g != null) copy(g)
                else showPill(context.getString(if (host.hasLocationPermission()) R.string.coord_none else R.string.coord_none_allow))
            }
        }
    }

    /** Long press: Page pin, Map centre and live GPS side by side, each with a copy button and format tabs. */
    fun showPopover(host2: View, anchor: View) {
        popup?.dismiss()
        val url = host.currentTab?.url
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(16), kit.dp(14), kit.dp(16), kit.dp(14)) }
        col.addView(kit.text(context.getString(R.string.coord_title), 17f, kit.ink, true))
        col.addView(kit.text(context.getString(R.string.coord_note), 12f, kit.mute).apply { setPadding(0, kit.dp(2), 0, kit.dp(if (MapPages.isMapUrl(url)) 6 else 10)) })
        if (MapPages.isMapUrl(url)) col.addView(kit.text(context.getString(R.string.coord_drop_pin), 12f, kit.ink).apply {
            setPadding(kit.dp(10), kit.dp(8), kit.dp(10), kit.dp(8)); background = kit.shape(kit.accentSoft, kit.dp(10)); (layoutParams as? LinearLayout.LayoutParams)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = kit.dp(10) })
        val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val values = HashMap<String, Coord?>()
        fun render() {
            rows.removeAllViews()
            val card = kit.card()
            listOf(R.string.coord_page_pin to "pin", R.string.coord_map_centre to "view", R.string.coord_live_gps to "gps").forEachIndexed { i, (label, key) ->
                if (i > 0) card.addView(kit.hairline(12))
                val c = values[key]
                val sub = when {
                    c != null -> text(c) + if (key == "gps") "" else ""
                    key == "gps" && !host.hasLocationPermission() -> context.getString(R.string.coord_allow)
                    values.containsKey(key) -> context.getString(R.string.coord_unavailable)
                    else -> context.getString(R.string.coord_loading)
                }
                val btn = kit.smallButton(context.getString(R.string.coord_copy), primary = c != null) { c?.let { copy(it); popup?.dismiss() } }.apply { isEnabled = c != null; alpha = if (c != null) 1f else .45f }
                val r = kit.row(kit.icon(if (key == "gps") "pin" else "layout", kit.accent, 20), context.getString(label), sub, btn) {
                    if (key == "gps" && c == null && !host.hasLocationPermission()) host.requestLocationPermission { ok -> if (ok) gps { g, _ -> values["gps"] = g; render() } }
                }
                (r.getChildAt(1) as LinearLayout).let { col2 -> (col2.getChildAt(1) as? TextView)?.let { kit.tnum(it).maxLines = 2 } }
                card.addView(r)
            }
            rows.addView(card)
        }
        col.addView(kit.segmented(listOf(context.getString(R.string.coord_decimal), "DMS", "JSON", context.getString(R.string.coord_maps_link)), format) { format = it; render() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = kit.dp(10) })
        col.addView(rows)
        col.addView(kit.row(kit.icon("external", kit.mute, 20), context.getString(R.string.coord_open_maps), context.getString(R.string.coord_open_maps_note), null) {
            (values["pin"] ?: values["view"] ?: values["gps"])?.let { popup?.dismiss(); host.openUrl(it.mapsLink) }
        }.apply { setPadding(kit.dp(4), kit.dp(8), kit.dp(4), 0) })
        values["pin"] = MapCoords.pin(url); values["view"] = MapCoords.view(url)
        render()
        probe { page -> val cur = values["pin"]; if (page != null && (cur == null || MapCoords.precision(page) > MapCoords.precision(cur))) { values["pin"] = page; render() } }
        gps { g, _ -> values["gps"] = g; render() }
        val card = CappedScroll(context).apply { addView(col); maxHeightPx = (host2.height * .85f).toInt(); background = kit.popover(); clipToOutline = true; outlineProvider = android.view.ViewOutlineProvider.BACKGROUND }
        val pw = PopupWindow(card, minOf(kit.dp(380), (host2.width * .94f).toInt()), ViewGroup.LayoutParams.WRAP_CONTENT, true)
        pw.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)); pw.elevation = kit.dp(16).toFloat(); pw.isOutsideTouchable = true
        popup = pw
        pw.showAsDropDown(anchor, 0, kit.dp(4), Gravity.END)
        kit.animateIn(card)
    }
}
