package com.example.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Velocity
import com.example.ui.theme.FerroRadius
import kotlin.coroutines.cancellation.CancellationException

/**
 * Every sheet of the app that comes up from the bottom. What scrolls inside takes [FerroSheetScope.sheetList]
 * or [FerroSheetScope.sheetScroll], never a plain `verticalScroll`: those keep it from moving the sheet.
 * [name] is what the swipe log calls it.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FerroSheet(
    name: String,
    onDismiss: () -> Unit,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    scrimColor: Color = BottomSheetDefaults.ScrimColor,
    dragHandle: @Composable () -> Unit = { BottomSheetDefaults.DragHandle() },
    content: @Composable FerroSheetScope.() -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val log = remember { SheetSwipeLog(name, sheetState::requireOffset) }
    DisposableEffect(log) { onDispose(log::gone) }
    ModalBottomSheet(
        onDismissRequest = { log.askedToClose = true; onDismiss() },
        sheetState = sheetState,
        containerColor = containerColor,
        // as the bottom bars
        shape = RoundedCornerShape(topStart = FerroRadius.Md, topEnd = FerroRadius.Md),
        scrimColor = scrimColor,
        dragHandle = { Box(log.watchHandle) { dragHandle() } }
    ) {
        // No stretch at the ends of a list: it would wait for the fling that KeepSheetOpen ends.
        CompositionLocalProvider(LocalOverscrollConfiguration provides null) {
            Column(log.watch) { remember(log) { FerroSheetScope(log) }.content() }
        }
    }
}

class FerroSheetScope internal constructor(private val log: SheetSwipeLog) {
    /** For a lazy list on the sheet, which must use the same [state]. */
    @Composable
    fun Modifier.sheetList(state: LazyListState): Modifier = keepSheetOpen(state)

    /** Instead of `verticalScroll`. While everything fits, a swipe down still closes the sheet. */
    @Composable
    fun Modifier.sheetScroll(state: ScrollState = rememberScrollState()): Modifier = keepSheetOpen(state).verticalScroll(state)

    @Composable
    private fun Modifier.keepSheetOpen(state: ScrollableState): Modifier {
        SideEffect { log.list = state }
        return nestedScroll(remember(state) { KeepSheetOpen(state) }).onGloballyPositioned { log.listAt = it }
    }
}

/**
 * Keeps the scrolling of a list away from the sheet around it. At its top a list passes the rest of the
 * swipe on and the sheet closes. After every fling the sheet settles again, and while it does it takes the
 * next touch: the list sticks, or the sheet closes from the middle of the list. The title still closes it.
 */
internal class KeepSheetOpen(private val list: ScrollableState) : NestedScrollConnection {
    private val scrolls get() = list.canScrollForward || list.canScrollBackward

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        if (scrolls) available else Offset.Zero

    // Consuming the speed is not enough, the sheet settles at speed zero too. Cancelling ends the finished fling here.
    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        if (scrolls) throw CancellationException("The sheet does not follow its lists") else Velocity.Zero
}
