package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.i18n.LocalPageStrings
import com.example.ui.theme.FerroSpace

/** The tabs of the page that is open, for the bottom bar to show in place of the main pages. The page keeps which one is on. */
class ChildBar {
    var tabs by mutableStateOf<List<PillTab<*>>>(emptyList())
        private set
    var selected by mutableStateOf<Any?>(null)
        private set
    private var owner: Any? = null
    private var onSelect: (Any?) -> Unit = {}

    fun select(tab: PillTab<*>) = onSelect(tab.value)

    internal fun show(owner: Any, tabs: List<PillTab<*>>, selected: Any?, onSelect: (Any?) -> Unit) {
        this.owner = owner
        this.tabs = tabs
        this.selected = selected
        this.onSelect = onSelect
    }

    internal fun leave(owner: Any) {
        if (this.owner === owner) show(owner, emptyList(), null) {}
    }
}

/** Null where there is no bottom bar (a wide screen): there a page draws its tabs itself. */
val LocalChildBar = staticCompositionLocalOf<ChildBar?> { null }

/** Hands a page's tabs to the bottom bar, if there is one. */
@Composable
fun <T> TabsInBar(tabs: List<PillTab<T>>, selected: T, onSelect: (T) -> Unit) {
    val bar = LocalChildBar.current ?: return
    val owner = remember { Any() }
    SideEffect {
        @Suppress("UNCHECKED_CAST")
        bar.show(owner, tabs, selected) { onSelect(it as T) }
    }
    DisposableEffect(bar) { onDispose { bar.leave(owner) } }
}

/** A page's tabs as the editor's own bar lays out its tools: a boxed back button, then large icons with small names. */
@Composable
internal fun ChildBarRow(bar: ChildBar, onBack: () -> Unit, modifier: Modifier = Modifier) =
    ChildTabsRow(bar.tabs, bar.selected, bar::select, onBack, modifier)

@Composable
internal fun ChildTabsRow(tabs: List<PillTab<*>>, selected: Any?, onSelect: (PillTab<*>) -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .padding(start = FerroSpace.Sm, end = FerroSpace.Xs)
                .size(40.dp, 56.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
                .clickable(role = Role.Button, onClick = onBack)
                .testTag("child_bar_back"),
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Rounded.ChevronLeft, LocalPageStrings.current.back, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(26.dp)) }
        val spread = tabs.size <= 5
        Row(
            Modifier.weight(1f).fillMaxHeight().then(if (spread) Modifier else Modifier.horizontalScroll(rememberScrollState())),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEach { tab ->
                val on = tab.value == selected
                val tint = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                Column(
                    (if (spread) Modifier.weight(1f) else Modifier.width(76.dp))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(12.dp))
                        .semantics { this.selected = on }
                        .clickable(role = Role.Tab) { onSelect(tab) }
                        .testTag(tab.testTag),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(FerroSpace.Xs, Alignment.CenterVertically)
                ) {
                    if (tab.image != null) tab.image.invoke(Modifier.size(24.dp))
                    else if (tab.icon != null) Icon(tab.icon, null, tint = tint, modifier = Modifier.size(28.dp))
                    Text(
                        tab.label, style = MaterialTheme.typography.labelSmall, color = tint,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
