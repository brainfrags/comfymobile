package sh.hnet.comfychair.ui.components.gallery

import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import sh.hnet.comfychair.gallery.GalleryItem

/** A visible grid cell and where it is laid out, in grid coordinates. */
internal class GridCell(val key: String, val isHeader: Boolean, val rect: Rect)

/**
 * Move mode: an image that is held is lifted and follows the finger (drawn above the grid),
 * while the others make room where it would land. Nothing is saved until it is dropped.
 *
 * @param cells The visible cells at their final place, so a running animation can't be hit
 * @param keepScroll Keeps the scroll position when the first visible cell moves
 */
@Stable
internal class GalleryReorderState(
    private val cells: () -> List<GridCell>,
    private val keepScroll: () -> Unit
) {
    /** The lifted image, until it has landed */
    var item by mutableStateOf<GalleryItem?>(null)
        private set

    /** The finger is still down */
    var isDragging by mutableStateOf(false)
        private set

    /** The order to show instead of the saved one: while dragging, and until the drop is saved */
    var groups by mutableStateOf<List<DateGroup>?>(null)
        private set

    /** Where the lifted image is drawn */
    var topLeft by mutableStateOf(Offset.Zero)
        private set

    /** Width of the lifted image in px */
    var width by mutableFloatStateOf(0f)
        private set

    /** Non-zero while the finger is near the top/bottom edge */
    var autoScrollSpeed by mutableFloatStateOf(0f)

    private var finger = Offset.Zero
    private var grab = Offset.Zero
    private var origin: Pair<Int, Int>? = null
    // The cell last under the finger: it gives way once, and again only after the finger left
    // it. Otherwise a cell bigger than the lifted one would jump back and forth.
    private var lastHit: String? = null

    fun lift(key: String, pos: Offset, shown: List<DateGroup>): Boolean {
        if (item != null) return false
        val rect = cells().firstOrNull { it.key == key }?.rect ?: return false
        val place = shown.find(key) ?: return false
        item = shown[place.first].items[place.second]
        groups = shown
        origin = place
        width = rect.width
        grab = pos - rect.topLeft
        finger = pos
        topLeft = rect.topLeft
        lastHit = key
        isDragging = true
        return true
    }

    /** Follow the finger. Returns true if the others made room at another place. */
    fun dragTo(pos: Offset): Boolean {
        val key = item?.key ?: return false
        val shown = groups ?: return false
        if (!isDragging) return false
        finger = pos
        topLeft = pos - grab

        val from = shown.find(key) ?: return false
        val to = placeAt(pos, key, from, shown) ?: return false
        if (to == from) return false
        keepScroll()
        val lifted = shown[from.first].items[from.second]
        val lists = shown.map { it.items.toMutableList() }
        lists[from.first].removeAt(from.second)
        lists[to.first].add(to.second, lifted)
        // The day it came from keeps its header even when empty, so the grid doesn't jump
        groups = shown.mapIndexed { i, g ->
            if (i == from.first || i == to.first) DateGroup(g.day, lists[i], g.key) else g
        }
        return true
    }

    /** The grid scrolled under the finger. */
    fun onAutoScrolled(): Boolean = dragTo(finger)

    /** Group and index the lifted image goes to for a finger at [pos], or null to stay. */
    private fun placeAt(pos: Offset, key: String, from: Pair<Int, Int>, shown: List<DateGroup>): Pair<Int, Int>? {
        val visible = cells()
        val hit = visible.firstOrNull { it.rect.contains(pos) }
        if (hit != null) {
            if (hit.key == lastHit) return null
            lastHit = hit.key
            if (hit.key == key) return null
            if (hit.isHeader) {
                // Back to a day that was left empty
                val group = shown.indexOfFirst { it.key == hit.key }
                return if (group >= 0 && shown[group].items.isEmpty()) group to 0 else null
            }
            // Takes the place of the image under the finger
            return shown.find(hit.key)?.takeIf { shown[it.first].takesDrops }
        }
        lastHit = null
        // Right of the last image of a row: after it
        val last = visible.filter { !it.isHeader && pos.y >= it.rect.top && pos.y < it.rect.bottom }
            .maxByOrNull { it.rect.right } ?: return null
        if (last.key == key || pos.x < last.rect.right) return null
        val (group, index) = shown.find(last.key)?.takeIf { shown[it.first].takesDrops } ?: return null
        return group to if (group == from.first && from.second < index) index else index + 1
    }

    /**
     * Let go: [save] the new place (next to an image of the same day; returns false if nothing
     * changed), then glide into it.
     */
    suspend fun drop(save: (key: String, anchorKey: String, after: Boolean) -> Boolean) {
        val key = item?.key ?: return
        isDragging = false
        autoScrollSpeed = 0f
        val place = groups?.find(key)
        val siblings = place?.let { groups?.get(it.first)?.items }.orEmpty()
        val saved = place != null && place != origin && when {
            place.second > 0 -> save(key, siblings[place.second - 1].key, true)
            siblings.size > 1 -> save(key, siblings[1].key, false)
            else -> false
        }
        // Saved: keep showing this order until the gallery delivers it (see [onItemsChanged])
        if (!saved) groups = null
        try {
            // Two frames: the grid may still have to lay out the final order
            repeat(2) { withFrameNanos { } }
            cells().firstOrNull { it.key == key }?.let { cell ->
                animate(Offset.VectorConverter, topLeft, cell.rect.topLeft) { value, _ -> topLeft = value }
            }
        } finally {
            item = null
        }
    }

    /** Interrupted: back to where it was. */
    fun cancel() {
        isDragging = false
        autoScrollSpeed = 0f
        groups = null
        item = null
    }

    /** The gallery delivered new items: a dropped image is in its saved place now. */
    fun onItemsChanged() {
        if (!isDragging) groups = null
    }

    private fun List<DateGroup>.find(key: String): Pair<Int, Int>? {
        forEachIndexed { g, group ->
            val i = group.items.indexOfFirst { it.key == key }
            if (i >= 0) return g to i
        }
        return null
    }

    /** Images can't be put next to ones without a date: the place is saved as a date. */
    private val DateGroup.takesDrops: Boolean
        get() = day != UNKNOWN_DAY
}

/** How long to hold an image to lift it (shorter than a long press: move mode is only for this) */
private const val LIFT_HOLD_MS = 250L

/** Speed to scroll at while dragging near the top or bottom edge ([threshold] px), else 0. */
internal fun edgeScrollSpeed(y: Float, height: Int, threshold: Float): Float = when {
    y > height - threshold -> y - (height - threshold)
    y < threshold -> -(threshold - y)
    else -> 0f
}

/**
 * Move mode gestures: hold an image briefly and drag it; a plain swipe still scrolls.
 *
 * @param onLift The image under the finger is held; returns false if there is none
 */
internal fun Modifier.galleryReorderGestures(
    onLift: (Offset) -> Boolean,
    onDrag: (position: Offset, height: Int) -> Unit,
    onDrop: () -> Unit,
    onCancel: () -> Unit
): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        // Let go or scrolled before the hold was over
        val ended = withTimeoutOrNull(LIFT_HOLD_MS) {
            waitForUpOrCancellation()
            true
        }
        if (ended == true || !onLift(down.position)) return@awaitEachGesture

        var dropped = false
        // Consume in the Initial pass so the grid does not scroll by itself
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                change.consume()
                if (!change.pressed) {
                    dropped = true
                    break
                }
                onDrag(change.position, size.height)
            }
        } finally {
            if (dropped) onDrop() else onCancel()
        }
    }
}
