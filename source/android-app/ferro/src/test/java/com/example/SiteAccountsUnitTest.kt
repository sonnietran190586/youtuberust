package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.core.SiteAccount
import com.example.core.SiteAccounts
import com.example.core.SiteCookies
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SiteAccountsUnitTest {
    private val session = mapOf("xs" to "1", "c_user" to "2")

    @Before fun open() = SiteAccounts.init(ApplicationProvider.getApplicationContext<Application>())
    @After fun close() = SiteAccount.entries.forEach(SiteAccounts::signOut)

    @Test fun `only a site's own links use its account`() {
        assertEquals(SiteAccount.YOUTUBE, SiteAccount.forLink("https://youtu.be/_t31DQd5Xcs?si=x"))
        assertEquals(SiteAccount.FACEBOOK, SiteAccount.forLink("https://m.facebook.com/watch"))
        listOf("https://youtube.com.evil.com/", "https://evilyoutube.com/", "https://youtube.com@evil.com/", "not a link")
            .forEach { assertNull(it, SiteAccount.forLink(it)) }
    }

    @Test fun `the sign-in page stays on the site and on who signs its users in`() {
        listOf("https://accounts.google.com/x", "https://accounts.google.com.vn/x", "https://m.youtube.com/").forEach { assertTrue(it, SiteAccount.YOUTUBE.mayOpen(it)) }
        listOf("http://www.youtube.com/", "intent://youtube.com/", "https://accounts.google.evil.com/", "https://www.facebook.com/")
            .forEach { assertFalse(it, SiteAccount.YOUTUBE.mayOpen(it)) }
    }

    @Test fun `half a sign-in is not saved`() {
        assertFalse(SiteAccounts.save(SiteAccount.FACEBOOK, session - "xs"))
        assertFalse(SiteAccount.FACEBOOK in SiteAccounts.signedIn.value)
        assertTrue(SiteAccounts.save(SiteAccount.FACEBOOK, session))
        assertTrue(SiteAccount.FACEBOOK in SiteAccounts.signedIn.value)
    }

    @Test fun `yt-dlp gets the cookies and may renew them, but not lose them`() {
        SiteAccounts.save(SiteAccount.FACEBOOK, session)
        fun read() = SiteAccounts.withCookies(SiteAccount.FACEBOOK) { SiteCookies.fromFile(it.readText()) }
        assertEquals(session, read())
        SiteAccounts.withCookies(SiteAccount.FACEBOOK) { it.writeText(it.readText().replace("xs\t1", "xs\t9")) }
        assertEquals("9", read()!!["xs"])
        SiteAccounts.withCookies(SiteAccount.FACEBOOK) { it.writeText("") }
        assertEquals("9", read()!!["xs"])
    }

    @Test fun `signing out while yt-dlp runs stays signed out`() {
        SiteAccounts.save(SiteAccount.FACEBOOK, session)
        SiteAccounts.withCookies(SiteAccount.FACEBOOK) { SiteAccounts.signOut(SiteAccount.FACEBOOK) }
        assertNull(SiteAccounts.withCookies(SiteAccount.FACEBOOK) { it })
    }

    @Test fun `a cookie cannot add a line of its own to the file`() {
        assertEquals(mapOf("a" to "1=2"), SiteCookies.parse("a=1=2; b=x\ty; =z"))
    }

    @Test fun `only a refusal of visitors asks for the account`() {
        assertTrue(SiteCookies.asksForSignIn("ERROR: [youtube] _t31DQd5Xcs: Sign in to confirm you\u2019re not a bot. Use --cookies-from-browser or --cookies"))
        assertFalse(SiteCookies.asksForSignIn("ERROR: [youtube] x: Requested format is not available"))
        assertFalse(SiteCookies.asksForSignIn("ERROR: unable to download video data: HTTP Error 403"))
    }
}
