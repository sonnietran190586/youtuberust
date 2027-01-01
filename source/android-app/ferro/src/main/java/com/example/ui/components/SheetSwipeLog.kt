package com.example.ui.components

import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.example.core.StreamLog
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.roundToInt

/** One finger movement on a sheet. Heights are pixels on the screen, less the sheet's own title bar; [sheetFrom] and [sheetTo] the sheet's own offset. */
data class SheetSwipe(
    val sinceLastMs: Long,
    val lastsMs: Long,
    val x: Int,
    val fromY: Int,
    val toY: Int,
    val dx: Int,
    val sheetFrom: Int,
    val sheetTo: Int,
    val onList: Boolean,
    val listFrom: String,
    val listTo: String,
    val listCouldMove: Boolean
) {
    fun describe(): String {
        val dy = toY - fromY
        val vertical = abs(dy) > MIN_SWIPE_PX && abs(dy) > abs(dx)
        val fault = when {
            !onList || !vertical -> ""
            sheetTo > sheetFrom -> " !! SHEET MOVED WITH THE LIST"
            listCouldMove && listFrom == listTo -> " !! LIST STUCK"
            else -> ""
        }
        return "+${sinceLastMs}ms ${if (onList) "list" else "title"} x=$x y=$fromY>$toY dx=$dx ${lastsMs}ms, " +
            "sheet $sheetFrom>$sheetTo, list $listFrom>$listTo$fault"
    }

    private companion object { const val MIN_SWIPE_PX = 60 }
}

/** Remembers the last swipes on a sheet and writes them down when it goes away, so a wrong close can be explained later. */
class SheetSwipeLog(private val name: String, private val sheetOffset: () -> Float, private val write: (String) -> Unit = StreamLog::addSheet) {
    var list: ScrollableState? = null
    var listAt: LayoutCoordinates? = null
    private var contentAt: LayoutCoordinates? = null
    /** Set when the sheet asks to close. Without it the page around the sheet took it away. */
    var askedToClose = false
    private val swipes = ArrayDeque<String>()
    private var lastEnd = 0L

    private fun offset() = runCatching { sheetOffset().roundToInt() }.getOrDefault(-1)
    private fun position() = when (val list = list) {
        is LazyListState -> "${list.firstVisibleItemIndex}.${list.firstVisibleItemScrollOffset}"
        is ScrollState -> "${list.value}"
        else -> "-"
    }

    private fun isOnList(y: Float): Boolean {
        val content = contentAt?.takeIf { it.isAttached } ?: return false
        val list = listAt?.takeIf { it.isAttached } ?: return false
        return y >= content.localPositionOf(list, Offset.Zero).y
    }

    fun add(swipe: SheetSwipe) {
        if (swipes.size == KEPT) swipes.removeFirst()
        swipes.addLast(swipe.describe())
    }

    fun gone() {
        val how = if (askedToClose) "closed by the sheet" else "removed by the page"
        // Much later than the last swipe means a tap outside or the back gesture, which the sheet does not get to see.
        val after = if (lastEnd == 0L) "" else " ${SystemClock.uptimeMillis() - lastEnd}ms after the last touch"
        write("$name $how$after, last ${swipes.size} swipes:\n" + swipes.joinToString("\n"))
    }

    /** Goes around everything on the sheet below its handle. */
    val watch: Modifier = Modifier.onGloballyPositioned { contentAt = it }.then(watchTouches(isHandle = false))

    val watchHandle: Modifier = watchTouches(isHandle = true)

    /** Only watches: nothing is consumed. */
    private fun watchTouches(isHandle: Boolean): Modifier = Modifier.pointerInput(this) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val sheetFrom = offset()
            val listFrom = position()
            val startedOnList = !isHandle && isOnList(down.position.y)
            val up = list?.canScrollForward == true
            val back = list?.canScrollBackward == true
            var last = down
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id } ?: break
                last = change
                if (!change.pressed) break
            }
            val sheetTo = offset()
            val fromY = down.position.y.roundToInt() + sheetFrom
            val toY = last.position.y.roundToInt() + sheetTo
            add(
                SheetSwipe(
                    sinceLastMs = if (lastEnd == 0L) 0L else down.uptimeMillis - lastEnd,
                    lastsMs = last.uptimeMillis - down.uptimeMillis,
                    x = down.position.x.roundToInt(), fromY = fromY, toY = toY,
                    dx = (last.position.x - down.position.x).roundToInt(),
                    sheetFrom = sheetFrom, sheetTo = sheetTo,
                    onList = startedOnList, listFrom = listFrom, listTo = position(),
                    listCouldMove = if (toY < fromY) up else back
                )
            )
            lastEnd = last.uptimeMillis
        }
    }

    private companion object { const val KEPT = 60 }
}
