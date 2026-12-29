package io.github.mackweb.browser.ui

import android.view.MotionEvent
import kotlin.math.abs

/** How far a strip tab's sound and close buttons reach past what was their own room, on the start and end side. Nothing they draw moves. */
data class ChipReach(val audioStart: Int, val audioEnd: Int, val closeStart: Int, val closeEnd: Int)

/** Which of the optional parts of a tab have room beside its icon and its close button. */
data class ChipShows(val sound: Boolean, val dot: Boolean)

/**
 * Makes a strip tab's sound and close buttons [min] wide where the tab has the room. All sizes are in pixels. The tab keeps [min] of
 * its start for selecting it, the close button comes first, and the sound button is never left narrower than it was.
 */
object TabChipTargets {
    /**
     * The close button is always wholly on the tab. On a narrow one the title gives way first, then the sound button, and the
     * workspace dot last. [room] is what the tab has beside its paddings, icon and close button; [audio] and [dot] are 0 when absent.
     */
    fun shows(room: Int, audio: Int, dot: Int) = ChipShows(sound = audio > 0 && room >= audio + dot, dot = dot > 0 && room >= dot)

    /**
     * [width] is the tab's, [uncovered] how much of it the next tab does not lie over, [endPad] its end padding. [audio] is 0 for a
     * silent tab; [dot] is the room of the workspace dot between the two buttons, 0 without one.
     */
    fun of(width: Int, uncovered: Int, endPad: Int, close: Int, audio: Int, dot: Int, min: Int): ChipReach {
        val closeRight = width - endPad
        val closeLeft = closeRight - close
        val want = (min - close).coerceAtLeast(0)
        val closeEnd = (uncovered - closeRight).coerceIn(0, want) // the empty end of the tab first
        val audioRoom = if (audio == 0) 0 else (closeLeft - dot - audio - min).coerceAtLeast(0)
        val free = if (audio == 0) (closeLeft - min).coerceAtLeast(0) else dot + audioRoom
        val closeStart = minOf(want - closeEnd, free)
        if (audio == 0) return ChipReach(0, 0, closeStart, closeEnd)
        val overlap = (closeStart - dot).coerceAtLeast(0) // given back to the sound button on its other side
        val audioWant = (min - audio).coerceAtLeast(0)
        val audioEnd = minOf(audioWant, (dot - closeStart).coerceAtLeast(0))
        return ChipReach(minOf(audioWant - audioEnd + overlap, audioRoom), audioEnd, closeStart, closeEnd)
    }
}

/**
 * A resize handle drawn thinner than 48 dp still takes a finger that starts to drag within that reach of it. Only a drag along the
 * handle's direction is taken, so a tap, a scroll the other way and a long press stay with whatever lies there.
 */
class HandleDrag(private val slop: Int, private val longPressMs: Long) {
    /** A press within reach is being watched: the view must then keep receiving the gesture. */
    var watching = false
        private set
    var dragging = false
        private set
    var downX = 0f
        private set
    var downY = 0f
        private set
    private var downAt = 0L

    fun down(x: Float, y: Float, at: Long, inReach: Boolean) { watching = inReach; dragging = false; downX = x; downY = y; downAt = at }

    /** True once the finger is dragging the handle; [horizontal] is the way the handle moves. */
    fun move(x: Float, y: Float, at: Long, horizontal: Boolean): Boolean {
        if (dragging || !watching) return dragging
        val along = abs(if (horizontal) x - downX else y - downY)
        val across = abs(if (horizontal) y - downY else x - downX)
        if (at - downAt >= longPressMs || (across > slop && across >= along)) watching = false
        else if (along > slop && along > across) dragging = true
        return dragging
    }

    fun cancel() { watching = false; dragging = false }

    /**
     * Follows one touch event, in screen coordinates, and says whether the handle is being dragged by it. A mouse is left alone: it
     * can point at the thin handle itself.
     */
    fun follow(e: MotionEvent, horizontal: Boolean, inReach: () -> Boolean): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> down(e.rawX, e.rawY, e.eventTime, e.getToolType(0) != MotionEvent.TOOL_TYPE_MOUSE && inReach())
            MotionEvent.ACTION_MOVE -> return move(e.rawX, e.rawY, e.eventTime, horizontal)
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> cancel()
        }
        return false
    }
}
