package com.example

import com.example.core.FerroDownloadService
import com.example.data.model.StreamSource
import com.example.data.model.StreamSourceClassifier
import org.junit.Assert.assertEquals
import org.junit.Test

class UntrustedInputUnitTest {
    @Test fun `the name before an at sign is not the site`() {
        assertEquals(StreamSource.OTHER, StreamSourceClassifier.classify("https://youtube.com@other.example/watch?v=1"))
        assertEquals(StreamSource.OTHER, StreamSourceClassifier.classify("https://www.facebook.com:x@other.example/v"))
        assertEquals(StreamSource.YOUTUBE, StreamSourceClassifier.classify("https://www.youtube.com:443/@name/videos"))
    }

    @Test fun `an extension cannot lead out of the folder`() {
        assertEquals("webm", FerroDownloadService.safeExtension("webm", "mp4"))
        for (bad in listOf("", "../../databases/x", "mp4/..", "a".repeat(9))) assertEquals("mp4", FerroDownloadService.safeExtension(bad, "mp4"))
    }
}
