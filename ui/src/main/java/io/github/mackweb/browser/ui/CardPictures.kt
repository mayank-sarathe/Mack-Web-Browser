package io.github.mackweb.browser.ui

import android.graphics.Bitmap
import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ScrollView
import io.github.mackweb.browser.engine.EngineTab

/**
 * A scrolling grid of tab cards. A card is built when it first comes near the screen, and only the cards on screen, and a screen
 * above and below, hold a picture, so a hundred tabs open as fast and cost what a few screenfuls do. [load] hands over a tab's
 * picture on the main thread.
 */
class CardPictures(private val scroll: ScrollView, private val load: (EngineTab, (Bitmap) -> Unit) -> Unit) {
    private class Card(val view: ImageView, val tab: EngineTab) { var wanted = false }
    private val cards = ArrayList<Card>()
    private class Waiting(val cell: View, val build: () -> Unit)
    private val waiting = ArrayList<Waiting>()
    private var cellHeight = 0

    init {
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> update() }
        // The cards have their places, or the grid is shown. After that frame, so what is built shows before more cards are made.
        val later = Runnable { update() }
        scroll.viewTreeObserver.addOnGlobalLayoutListener { scroll.removeCallbacks(later); scroll.post(later) }
    }

    fun add(view: ImageView, tab: EngineTab) { cards += Card(view, tab) }

    /**
     * The place of one card in the grid. [build] makes the card at once when [now], else when the place nears the screen. A place
     * still empty is as high as the first card built, so nothing moves as cards arrive.
     */
    fun cell(context: Context, cardW: Int, now: Boolean, build: () -> View): View {
        val cell = FrameLayout(context).apply { clipChildren = false; clipToPadding = false } // a card's shadow and swipe go past it
        val fill = { build().also { cell.addView(it, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)) } }
        if (now || cellHeight == 0) {
            val card = fill()
            if (cellHeight == 0) {
                card.measure(View.MeasureSpec.makeMeasureSpec(cardW, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                cellHeight = card.measuredHeight
            }
        } else waiting += Waiting(cell) { fill() }
        cell.minimumHeight = cellHeight
        return cell
    }

    /** The cards are gone or out of sight. */
    fun clear() {
        cards.forEach { it.wanted = false; it.view.setImageDrawable(null) }
        cards.clear()
        waiting.clear()
        cellHeight = 0
    }

    private fun update() {
        val height = scroll.height
        if (height <= 0 || !scroll.isShown) return
        // Built first: a new card asks for its picture, which is read once it has its place.
        val due = waiting.filter { isNear(it.cell, height) == true }
        if (due.isNotEmpty()) { waiting.removeAll(due.toSet()); due.forEach { it.build() } }
        for (card in cards) {
            val near = isNear(card.view, height) ?: continue
            if (near == card.wanted) continue
            card.wanted = near
            if (near) load(card.tab) { if (card.wanted) card.view.setImageBitmap(it) } else card.view.setImageDrawable(null)
        }
    }

    /** Whether [view] is within a screen of what shows, or null while it has no place in the grid. */
    private fun isNear(view: View, height: Int): Boolean? {
        if (view.height <= 0) return null // not laid out yet
        var top = 0
        var v: View = view
        while (v !== scroll) { top += v.top; v = v.parent as? View ?: break }
        if (v !== scroll) return null // taken off the grid
        return near(top, top + view.height, scroll.scrollY, height)
    }

    companion object {
        /** True for a card between [top] and [bottom] of the content that is within one screen of what shows. */
        fun near(top: Int, bottom: Int, scrollY: Int, height: Int) = bottom >= scrollY - height && top <= scrollY + 2 * height
    }
}
