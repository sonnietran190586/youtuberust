package com.example

import com.example.ui.components.SheetSwipe
import com.example.ui.components.SheetSwipeLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetSwipeLogUnitTest {
    private val swipe = SheetSwipe(300, 80, 350, 1500, 1800, -100, 900, 900, true, "12.0", "9.40", true)

    @Test fun `a normal swipe carries no fault`() = assertFalse("!!" in swipe.describe())

    @Test fun `the sheet following the list and a stuck list are marked`() {
        assertTrue("SHEET MOVED" in swipe.copy(sheetTo = 1100).describe())
        assertTrue("LIST STUCK" in swipe.copy(listTo = "12.0").describe())
        // At the end of the list, on the title, or sideways on a slider nothing is wrong.
        assertFalse("!!" in swipe.copy(listTo = "12.0", listCouldMove = false).describe())
        assertFalse("!!" in swipe.copy(onList = false, sheetTo = 1100).describe())
        assertFalse("!!" in swipe.copy(listTo = "12.0", dx = 500).describe())
    }

    @Test fun `it writes how the sheet went away and only the latest swipes`() {
        val out = mutableListOf<String>()
        val log = SheetSwipeLog("EQ on stream", { 0f }, out::add)
        repeat(70) { log.add(swipe.copy(x = it)) }
        log.gone()
        assertTrue(out.single().startsWith("EQ on stream removed by the page, last 60 swipes:"))
        assertFalse("x=9 " in out.single())
        log.askedToClose = true
        log.gone()
        assertEquals(true, "closed by the sheet" in out.last())
    }
}
