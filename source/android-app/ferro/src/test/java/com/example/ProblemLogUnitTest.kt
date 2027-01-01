package com.example

import android.app.ApplicationExitInfo
import com.example.core.ProblemLog
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProblemLogUnitTest {
    @Test
    fun `a long log keeps its end, a short one all of it`() {
        val file = File.createTempFile("log", ".txt").apply { deleteOnExit() }
        file.writeText("old lines\nnew")
        assertEquals("new", ProblemLog.tail(file, 3))
        assertEquals("old lines\nnew", ProblemLog.tail(file, 500))
    }

    @Test
    fun `closing the app is not a problem, a native crash is`() {
        assertNull(ProblemLog.problemName(ApplicationExitInfo.REASON_USER_REQUESTED))
        assertEquals("native crash", ProblemLog.problemName(ApplicationExitInfo.REASON_CRASH_NATIVE))
    }
}
