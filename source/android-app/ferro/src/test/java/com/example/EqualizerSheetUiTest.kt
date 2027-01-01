package com.example

import com.example.ui.components.FerroSheet
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.example.data.model.ActiveEqualizer
import com.example.data.model.EqualizerConfig
import com.example.ui.components.EqualizerSheet
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import com.example.ui.components.KeepSheetOpen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xhdpi")
class EqualizerSheetUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var closed = 0

    private fun openEffects() {
        composeRule.setContent {
            EqualizerSheet(
                visible = true,
                equalizer = ActiveEqualizer(EqualizerConfig(), isOwn = false),
                active = true,
                onDismiss = { closed++ },
                onConfigChange = {},
                onForgetOwn = {},
                onUseForAll = {}
            )
        }
        composeRule.onNodeWithTag("eq_tab_1").performClick()
    }

    @Test
    fun `swiping the effects back to the top does not close the sheet, the title still does`() {
        openEffects()
        val list = composeRule.onNodeWithTag("eq_effects")
        list.performScrollToNode(hasText("Vang"))
        repeat(3) {
            list.performTouchInput { swipe(Offset(centerX, top + 5f), Offset(centerX, bottom - 5f), durationMillis = 100) }
            composeRule.waitForIdle()
        }
        assertEquals(0, closed)
        list.assertIsDisplayed()

        composeRule.onNodeWithText("Bộ chỉnh âm (EQ)").performTouchInput { swipeDown(startY = centerY, endY = centerY + 1200f, durationMillis = 100) }
        composeRule.waitForIdle()
        assertEquals(1, closed)
    }

    /**
     * The sheet takes the next touch for itself while it settles, and it settles after every fling it hears of.
     * On the phone that closed it about once in seventeen fast swipes, so the test checks what the sheet hears.
     */
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Test
    fun `the sheet never hears of a fling in its lists`() {
        var flings = 0
        var pulledDown = 0f
        val sheet = object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                pulledDown += available.y.coerceAtLeast(0f)
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                flings++
                return Velocity.Zero
            }
        }
        lateinit var state: LazyListState
        composeRule.setContent {
            state = rememberLazyListState()
            Box(Modifier.nestedScroll(sheet)) {
                CompositionLocalProvider(LocalOverscrollConfiguration provides null) {
                    LazyColumn(Modifier.fillMaxWidth().height(300.dp).nestedScroll(remember { KeepSheetOpen(state) }).testTag("list"), state) {
                        items(40) { Text("row $it", Modifier.height(48.dp)) }
                    }
                }
            }
        }
        val list = composeRule.onNodeWithTag("list")
        list.performTouchInput { swipeUp(durationMillis = 60) }
        composeRule.waitForIdle()
        assertTrue(state.firstVisibleItemIndex > 5)
        repeat(4) { list.performTouchInput { swipeUp(durationMillis = 60) }; composeRule.waitForIdle() }
        assertFalse(state.canScrollForward)
        repeat(6) { list.performTouchInput { swipeDown(durationMillis = 60) }; composeRule.waitForIdle() }
        assertFalse(state.canScrollBackward)
        assertEquals(0, flings)
        assertEquals(0f, pulledDown)
    }

    @Test
    fun `a sheet whose text fits still closes by a swipe down`() {
        composeRule.setContent {
            FerroSheet("test", { closed++ }) { Column(Modifier.testTag("short").fillMaxWidth().sheetScroll()) { Text("one", Modifier.height(300.dp)) } }
        }
        composeRule.onNodeWithTag("short").performTouchInput { swipe(Offset(centerX, top + 10f), Offset(centerX, bottom - 5f), durationMillis = 80) }
        composeRule.waitForIdle()
        assertEquals(1, closed)
    }

    /** One place for the scrolling of sheets: a sheet built past it brings the sticking back. */
    @Test
    fun `every sheet of the app is a FerroSheet`() {
        val own = java.io.File("src/main/java").walk().filter { it.extension == "kt" && "ModalBottomSheet(" in it.readText() }.map { it.name }.toList()
        assertEquals(listOf("FerroSheet.kt"), own)
    }
}
