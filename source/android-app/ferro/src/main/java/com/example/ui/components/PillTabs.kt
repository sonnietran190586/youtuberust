package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import com.example.ui.theme.themed
import com.example.ui.theme.FerroSpace

data class PillTab<T>(val value: T, val label: String, val icon: ImageVector?, val testTag: String, val image: (@Composable (Modifier) -> Unit)? = null)

/** Place of the tabs in every page's list: right after the title. */
private const val TABS_INDEX = 1

/**
 * A page whose tabs stay on top as glass. The [list] draws the row itself as its second item; once that has scrolled away a
 * copy lies over the list, because only something outside the list can blur it. Null [tabs] are in the bottom bar.
 */
@Composable
fun GlassTabsPage(
    listState: LazyListState,
    tabs: (@Composable (glass: HazeState?) -> Unit)?,
    list: @Composable () -> Unit,
    overlay: @Composable BoxScope.() -> Unit = {}
) {
    val glass = remember { HazeState() }
    val isPinned by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex > TABS_INDEX || (listState.firstVisibleItemIndex == TABS_INDEX && listState.firstVisibleItemScrollOffset > 0)
        }
    }
    Box(Modifier.fillMaxSize().statusBarsPadding()) {
        Box(Modifier.fillMaxSize().hazeSource(glass)) { list() }
        if (isPinned) tabs?.invoke(glass)
        overlay()
    }
}

/** The band across the screen: glass once it lies over the list. */
@Composable
internal fun Modifier.tabBand(glass: HazeState?): Modifier =
    fillMaxWidth().then(if (glass != null) Modifier.ferroGlass(glass) else Modifier.background(glassTint()))

/** The tabs of the Stream, Video and Music pages on one band across the screen. Long rows scroll sideways. */
@Composable
fun <T> PillTabs(
    tabs: List<PillTab<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    scroll: ScrollState = rememberScrollState(),
    glass: HazeState? = null
) {
    Row(
        modifier
            .tabBand(glass)
            .horizontalScroll(scroll)
            .padding(horizontal = FerroSpace.ScreenHorizontal, vertical = FerroSpace.Sm),
        horizontalArrangement = Arrangement.spacedBy(FerroSpace.Sm)
    ) {
        tabs.forEach { tab ->
            val isSelected = tab.value == selected
            val content = if (isSelected) themed(Color(0xFF1E140D), Color(0xFF0F0F0F)) else MaterialTheme.colorScheme.onSurfaceVariant
            Surface(
                shape = CircleShape,
                color = if (isSelected) Color.White else Color.Transparent,
                modifier = Modifier
                    .clip(CircleShape)
                    .semantics { this.selected = isSelected }
                    .clickable(role = Role.Tab) { onSelect(tab.value) }
                    .testTag(tab.testTag)
            ) {
                Row(
                    Modifier.padding(horizontal = FerroSpace.Lg, vertical = FerroSpace.Sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(FerroSpace.Sm)
                ) {
                    if (tab.icon != null) Icon(tab.icon, null, tint = content, modifier = Modifier.size(18.dp))
                    Text(tab.label, style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1)
                }
            }
        }
    }
}

/** The list around the row keeps a margin at both sides; the row takes it back, or its pills would be cut off before the edge. */
fun Modifier.intoSideMargins(by: Dp = FerroSpace.ScreenHorizontal) = layout { measurable, constraints ->
    val margin = by.roundToPx()
    val row = measurable.measure(constraints.offset(horizontal = 2 * margin))
    layout(row.width - 2 * margin, row.height) { row.place(-margin, 0) }
}
