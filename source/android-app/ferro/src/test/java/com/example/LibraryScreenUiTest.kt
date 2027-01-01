package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppDestination
import com.example.core.FerroViewModel
import com.example.core.HqHost
import com.example.core.LibraryItem
import com.example.core.VideoLibrary
import com.example.core.WatchedItem
import com.example.ui.components.SiteIcons
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp-xxhdpi")
class LibraryScreenUiTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private class FakeLibrary : VideoLibrary {
        val history = mutableListOf(
            LibraryItem("fb", "https://www.facebook.com/reel/1", "Cá voi lưng gù", "Biển xanh", site = "Facebook", durationMs = 90_000, positionMs = 30_000),
            LibraryItem("yt", "https://m.youtube.com/watch?v=aqz-KE-bpKQ", "Big Buck Bunny", "Blender", durationMs = 600_000)
        )
        val kept = mutableListOf(LibraryItem("s1", "https://m.youtube.com/watch?v=aaaaaaaaaaa", "Chụp chân dung", "Nhiếp ảnh"))
        val names = mutableListOf("Chụp ảnh")
        val of = mutableMapOf("s1" to "Chụp ảnh")
        override fun watched() = history.toList()
        override fun saved() = kept.toList()
        override fun listNames() = names.toList()
        override fun listOfEach() = of.toMap()
        override fun removeWatched(id: String) { history.removeAll { it.id == id } }
        override fun clearWatched() = history.clear()
        override fun save(item: LibraryItem, list: String) {
            if (kept.none { it.id == item.id }) kept += item
            if (list.isEmpty()) of.remove(item.id) else of[item.id] = list
        }
        override fun unsave(id: String) { kept.removeAll { it.id == id } }
        val titles = mutableListOf<String>()
        override fun edit(url: String, title: String, author: String, thumbnailUrl: String) { titles += title }
        override fun createList(name: String) { names += name }
        override fun renameList(from: String, to: String) = to
        override fun deleteList(name: String) { names -= name }
    }

    private val fake = FakeLibrary()
    private val opened = mutableListOf<String?>()
    private val before = HqHost.app
    private lateinit var controller: ActivityController<HqActivity>

    @Before
    fun open() {
        // No pictures from the network: the logos must not depend on it
        coil.Coil.setImageLoader(
            coil.ImageLoader.Builder(ApplicationProvider.getApplicationContext())
                .components { add(coil.intercept.Interceptor { coil.request.ErrorResult(null, it.request, java.io.IOException("offline")) }) }
                .build()
        )
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        HqHost.app = object : HqHost.App {
            override val library = fake
            override fun pauseWebVideo() = Unit
            override fun youTubeCookies() = emptyMap<String, String>()
            override fun onWatched(item: WatchedItem) = Unit
            override fun onSaved(item: WatchedItem, saved: Boolean, list: String?) = Unit
            override fun savedLists() = fake.names.toList()
            override fun savedListOf(url: String) = ""
            override fun lastPositionMs(url: String): Long? = null
            override fun openWebPage(context: Context, url: String?): Boolean = (url == null || "youtube.com" in url).also { if (it) opened += url }
            override fun openWebSheet(context: Context, sheet: String) = Unit
        }
        val intent = Intent(ApplicationProvider.getApplicationContext(), HqActivity::class.java)
            .setAction(HqActivity.ACTION_LIBRARY).putExtra(HqActivity.EXTRA_URL, "history")
        controller = Robolectric.buildActivity(HqActivity::class.java, intent).setup()
        waitFor("library_video_fb")
    }

    @After
    fun close() {
        HqHost.app = before
        coil.Coil.reset()
        ViewModelProvider(controller.get())[FerroViewModel::class.java].playerEngine.closePlayer()
        shadowOf(Looper.getMainLooper()).idle()
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun has(tag: String) = composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun waitUntil(condition: () -> Boolean) = composeRule.waitUntil(5_000) { shadowOf(Looper.getMainLooper()).idle(); condition() }
    private fun waitFor(tag: String) = waitUntil { has(tag) }
    private fun tap(tag: String) { waitFor(tag); composeRule.onNodeWithTag(tag).performClick() }
    @Test
    fun `The history shows only the sites it holds, and filters by them`() {
        // Opened from the menu, the bar is at the sites already
        waitFor("library_site_Facebook")
        assertTrue(has("library_site_YouTube"))
        assertFalse(has("library_site_Instagram"))
        tap("library_site_Facebook")
        waitUntil { !has("library_video_yt") }
        // Its last video goes: all sites are back
        tap("library_video_fb")
        tap("library_remove")
        waitFor("library_video_yt")
        assertEquals(listOf("yt"), fake.history.map { it.id })
        waitUntil { !has("library_site_Facebook") }
    }

    @Test
    fun `A video opens by its play button only, YouTube on the web page`() {
        tap("library_video_yt")
        waitFor("library_edit")
        assertTrue(opened.isEmpty())
        tap("library_play_yt")
        waitUntil { opened.isNotEmpty() }
        assertEquals("https://m.youtube.com/watch?v=aqz-KE-bpKQ", opened.first())
        assertTrue(controller.get().isFinishing)
    }

    @Test
    fun `A video of another site plays here and Back leads to the history`() {
        val vm = ViewModelProvider(controller.get())[FerroViewModel::class.java]
        tap("library_play_fb")
        waitUntil { vm.uiState.value.destination == AppDestination.PLAYER }
        assertTrue(opened.isEmpty())
        vm.navigateBack()
        waitFor("library_video_fb")
        assertEquals(AppDestination.HISTORY, vm.uiState.value.destination)
        assertFalse(controller.get().isFinishing)
    }

    @Test
    fun `A title is written on its own page and saved from the sheet`() {
        tap("library_video_fb")
        tap("library_edit")
        tap("player_meta_title_input")
        waitFor("writing_field")
        composeRule.onNodeWithTag("writing_field").performTextReplacement("Tên mới\nrất dài")
        tap("writing_done")
        waitUntil { !has("writing_field") }
        assertTrue(fake.titles.isEmpty())
        composeRule.onNodeWithTag("player_meta_save_button").performScrollTo().performClick()
        waitUntil { fake.titles.isNotEmpty() }
        assertEquals(listOf("Tên mới rất dài"), fake.titles)
    }

    @Test
    fun `Adding a watched video to a list saves it`() {
        tap("library_video_fb")
        tap("library_add")
        waitUntil { composeRule.onAllNodesWithText("Chụp ảnh").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Chụp ảnh").performClick()
        tap("library_list_save")
        waitUntil { fake.of["fb"] == "Chụp ảnh" }
        assertEquals(listOf("s1", "fb"), fake.kept.map { it.id })
    }

    @Test
    fun `In a list a video is taken out of it and stays saved`() {
        tap("child_bar_back")
        tap("library_saved")
        waitFor("library_folder_Chụp ảnh")
        tap("library_lists")
        tap("library_folder_Chụp ảnh")
        tap("library_video_s1")
        waitFor("library_remove")
        composeRule.onNodeWithText("Xóa khỏi danh sách").assertIsDisplayed()
        tap("library_remove")
        waitUntil { fake.of.isEmpty() }
        assertEquals(listOf("s1"), fake.kept.map { it.id })
    }

    @Test
    fun `The downloads share the bar`() {
        tap("child_bar_back")
        tap("library_downloaded")
        waitFor("downloads_list")
        composeRule.onNodeWithTag("library_bar").assertIsDisplayed()
        // It has no tabs of its own, and Back leaves at once
        assertTrue(has("library_history"))
        controller.get().onBackPressedDispatcher.onBackPressed()
        waitUntil { controller.get().isFinishing }
    }

    @Test
    fun `A logo is asked for by the site's address alone`() {
        assertEquals("facebook.com", SiteIcons.hostOf(LibraryItem("a", "https://fb.watch/x?secret=1", "", site = "Facebook")))
        assertEquals("vimeo.com", SiteIcons.hostOf(LibraryItem("b", "https://www.vimeo.com/12?h=secret", "", site = "vimeo.com")))
    }
}
