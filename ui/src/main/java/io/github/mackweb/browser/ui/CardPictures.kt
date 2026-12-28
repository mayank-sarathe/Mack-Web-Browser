package io.github.mackweb.browser.ui

import android.graphics.Bitmap
import android.view.View
import android.widget.ImageView
import android.widget.ScrollView
import io.github.mackweb.browser.engine.EngineTab

/**
 * The pictures of a scrolling grid of tab cards. Only the cards on screen, and a screen above and below, hold one, so a hundred
 * tabs cost what a few screenfuls do. [load] hands over a tab's picture on the main thread.
 */
class CardPictures(private val scroll: ScrollView, private val load: (EngineTab, (Bitmap) -> Unit) -> Unit) {
    private class Card(val view: ImageView, val tab: EngineTab) { var wanted = false }
    private val cards = ArrayList<Card>()

    init {
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> update() }
        scroll.viewTreeObserver.addOnGlobalLayoutListener { update() } // the cards have their places, or the grid is shown
    }

    fun add(view: ImageView, tab: EngineTab) { cards += Card(view, tab) }

    /** The cards are gone or out of sight. */
    fun clear() {
        cards.forEach { it.wanted = false; it.view.setImageDrawable(null) }
        cards.clear()
    }

    private fun update() {
        val height = scroll.height
        if (cards.isEmpty() || height <= 0 || !scroll.isShown) return
        for (card in cards) {
            if (card.view.height <= 0) continue // not laid out yet
            var top = 0
            var v: View = card.view
            while (v !== scroll) { top += v.top; v = v.parent as? View ?: break }
            if (v !== scroll) continue // taken off the grid
            val near = near(top, top + card.view.height, scroll.scrollY, height)
            if (near == card.wanted) continue
            card.wanted = near
            if (near) load(card.tab) { if (card.wanted) card.view.setImageBitmap(it) } else card.view.setImageDrawable(null)
        }
    }

    companion object {
        /** True for a card between [top] and [bottom] of the content that is within one screen of what shows. */
        fun near(top: Int, bottom: Int, scrollY: Int, height: Int) = bottom >= scrollY - height && top <= scrollY + 2 * height
    }
}
