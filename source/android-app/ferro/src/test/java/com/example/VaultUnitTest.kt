package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.core.vault.MoveInGate
import com.example.core.vault.HiddenTasks
import com.example.core.vault.LockoutPolicy
import com.example.core.vault.PasscodeRules
import com.example.core.vault.VaultItem
import com.example.core.vault.VaultLock
import com.example.core.vault.VaultOrigin
import com.example.core.vault.VaultPaths
import com.example.core.vault.VaultState
import com.example.core.vault.VaultStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import com.example.core.AppDestination
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VaultUnitTest {
    @get:Rule val temp = TemporaryFolder()
    private val bytes = ByteArray(700_000) { (it * 31).toByte() }
    private lateinit var original: File
    private lateinit var dir: File

    @Before fun setUp() {
        original = temp.newFile("phim.mp4").apply { writeBytes(bytes) }
        dir = File(temp.root, "vault")
    }

    private fun origin() = VaultOrigin("content://x/1", original.path, "phim.mp4", "Phim \"hay\"", "video/mp4", 5000L, 9L, null, listOf(3L))
    private fun VaultStore.add(): VaultItem = copyIn(origin()) { original.inputStream() }

    /** A new store on the same folder, the way the app sees it after being killed. */
    private fun restart(returned: File? = null) = VaultStore(dir).apply {
        recover({ item -> original.exists() && matches(item, original.inputStream()) }, { item -> returned != null && matches(item, returned.inputStream()) })
    }

    @Test fun `a video that left just before the app was stopped is reported, so its title can show again`() {
        val store = VaultStore(dir)
        store.mark(store.add(), VaultState.RETURNED, "content://x/2")
        val left = mutableListOf<String>()
        val yes = { _: VaultItem -> true }
        VaultStore(dir).recover({ false }, yes) { left += it.origin.title }
        assertEquals(listOf("Phim \"hay\""), left)
        assertTrue(VaultStore(dir).items().isEmpty())
        // A copy that did not match stays in the Vault and stays hidden
        store.mark(store.add(), VaultState.RETURNED, "content://x/3")
        VaultStore(dir).recover({ false }, { false }) { left += "wrong" }
        assertEquals(1, left.size)
    }

    @Test fun `a held video survives a restart with everything needed to go back`() {
        val store = VaultStore(dir)
        store.mark(store.add(), VaultState.HELD)
        original.delete()
        val item = restart().items().single()
        assertEquals(origin(), item.origin)
        assertArrayEquals(bytes, ByteArrayOutputStream().also { restart().copyOut(item, it) }.toByteArray())
    }

    @Test fun `killed after the copy but before the original was deleted leaves only the original`() {
        VaultStore(dir).add()
        assertTrue(restart().items().isEmpty())
        assertTrue(original.exists())
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test fun `killed right after the original was deleted keeps the vault copy`() {
        VaultStore(dir).add()
        original.delete()
        assertEquals(VaultState.HELD, restart().items().single().state)
    }

    @Test fun `a changed or unreadable original never makes the vault copy go away`() {
        VaultStore(dir).add()
        original.writeBytes(bytes.copyOf(bytes.size - 1))
        assertEquals(1, restart().items().size)
    }

    @Test fun `killed before the last rename still finds the finished copy`() {
        val item = VaultStore(dir).add()
        item.file.renameTo(File(dir, item.id + ".part"))
        original.delete()
        assertArrayEquals(bytes, restart().items().single().file.readBytes())
    }

    @Test fun `killed while copying leaves no rubbish`() {
        VaultStore(dir)
        File(dir, "abc.part").writeBytes(bytes)
        restart()
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test fun `killed while returning keeps the vault copy until the returned one is complete`() {
        val store = VaultStore(dir)
        val item = store.mark(store.add(), VaultState.HELD)
        original.delete()
        store.mark(item, VaultState.RETURNED, "content://x/2")
        val half = temp.newFile("half.mp4").apply { writeBytes(bytes.copyOf(1000)) }
        assertEquals(VaultState.HELD, restart(half).items().single().state)
        store.mark(item, VaultState.RETURNED, "content://x/2")
        val whole = temp.newFile("whole.mp4").apply { writeBytes(bytes) }
        assertTrue(restart(whole).items().isEmpty())
        store.mark(item, VaultState.RETURNED, "content://x/2") // Killed between deleting the video and its description
        restart(whole)
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test fun `a failed copy leaves nothing behind`() {
        val store = VaultStore(dir)
        val broken = object : InputStream() { override fun read(): Int = throw IOException("gone") }
        assertThrows(IOException::class.java) { store.copyIn(origin()) { broken } }
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test fun `a damaged vault file is reported instead of being returned as good`() {
        val store = VaultStore(dir)
        val item = store.add()
        item.file.writeBytes(bytes.copyOf().also { it[5] = 0x55 })
        assertThrows(IOException::class.java) { store.copyOut(item, ByteArrayOutputStream()) }
    }

    @Test fun `only the right passcode or recovery code opens`() {
        val lock = VaultLock(ApplicationProvider.getApplicationContext<Application>())
        assertFalse(lock.isSet)
        val recovery = lock.set("135790")
        assertTrue(lock.isSet)
        assertFalse(lock.tryPasscode("135791"))
        assertTrue(lock.tryPasscode("135790"))
        assertTrue(lock.tryRecovery(recovery.lowercase().replace("-", " ")))
        val newer = lock.set("246802")
        assertFalse(lock.tryPasscode("135790"))
        assertFalse(lock.tryRecovery(recovery))
        assertTrue(lock.tryRecovery(newer))
    }

    @Test fun `five wrong tries wait thirty seconds, even for the right code and after a restart`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        var now = 1_000_000L
        val lock = VaultLock(app) { now }
        lock.set("135790")
        repeat(5) { assertFalse(lock.tryPasscode("000000")) }
        val restarted = VaultLock(app) { now }
        assertEquals(30_000L, restarted.waitMs())
        assertFalse(restarted.tryPasscode("135790"))
        now += 30_000L
        assertEquals(0L, restarted.waitMs())
        assertTrue(restarted.tryPasscode("135790"))
        assertEquals(60_000L, LockoutPolicy.remainingMs(10, now, now - 999_999L))
    }

    @Test fun `each further set of wrong tries waits longer, up to an hour`() {
        val waits = listOf(5, 10, 15, 20, 25, 30, 500).map { LockoutPolicy.remainingMs(it, 0L, 0L) / 1000 }
        assertEquals(listOf(30L, 60L, 300L, 900L, 3600L, 3600L, 3600L), waits)
        assertEquals(0L, LockoutPolicy.remainingMs(11, 0L, 0L))
    }

    @Test fun `a hidden download stays hidden after a restart, until it is taken out`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        HiddenTasks(app).add(listOf(4L, 7L))
        val restored = HiddenTasks(app)
        assertEquals(setOf(4L, 7L), restored.ids.value)
        restored.remove(listOf(4L))
        assertEquals(setOf(7L), HiddenTasks(app).ids.value)
    }

    @Test fun `restarting the phone starts the wait again instead of ending or stretching it`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        var now = 900_000_000L
        var boot = 7
        val lock = VaultLock(app, { boot }) { now }
        lock.set("135790")
        repeat(5) { assertFalse(lock.tryPasscode("000000")) }
        boot = 8
        now = 5_000L
        assertEquals(30_000L, lock.waitMs())
        now += 10_000L
        assertEquals(20_000L, lock.waitMs())
        now += 20_000L
        assertTrue(lock.tryPasscode("135790"))
    }

    @Test fun `removing the passcode is remembered and a new one can be set`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val lock = VaultLock(app)
        assertFalse(lock.isRemoved)
        val recovery = lock.set("135790")
        lock.useBiometrics = true
        lock.remove()
        val restarted = VaultLock(app)
        assertTrue(restarted.isRemoved)
        assertFalse(restarted.isSet)
        assertFalse(restarted.useBiometrics)
        assertFalse(restarted.tryPasscode("135790"))
        assertFalse(restarted.tryRecovery(recovery))
        restarted.set("222222")
        assertFalse(VaultLock(app).isRemoved)
        assertTrue(VaultLock(app).tryPasscode("222222"))
    }

    @Test fun `a second move waits until the first one is answered`() {
        val gate = MoveInGate()
        assertTrue(gate.enter())
        assertFalse(gate.enter())
        gate.leave()
        assertTrue(gate.enter())
    }

    @Test fun `passcodes and folders`() {
        assertTrue(PasscodeRules.isPasscode("012345"))
        assertFalse(PasscodeRules.isPasscode("12345"))
        assertFalse(PasscodeRules.isPasscode("12345a"))
        assertTrue(Regex("[2-9A-Z]{4}-[2-9A-Z]{4}-[2-9A-Z]{4}").matches(PasscodeRules.newRecoveryCode()))
        assertEquals("DCIM/Camera/", VaultPaths.relativeFolder("/storage/emulated/0/DCIM/Camera/a.mp4"))
        assertNull(VaultPaths.relativeFolder("/storage/emulated/0/a.mp4"))
        assertNull(VaultPaths.relativeFolder("/storage/1234-ABCD/DCIM/a.mp4"))
    }

    @Test
    fun `the Vault locks as soon as something else is on screen`() {
        val lock = com.example.core.vault.VaultLeavePolicy::mustLock
        AppDestination.entries.filter { it != AppDestination.LIBRARY && it != AppDestination.PLAYER }
            .forEach { assertTrue(lock(it, true, false)) }
        assertTrue(lock(AppDestination.PLAYER, false, true))
        // Watching a Vault video and coming back does not ask again, unless the player moved on
        assertFalse(lock(AppDestination.PLAYER, true, false))
        assertFalse(lock(AppDestination.LIBRARY, true, false))
        assertTrue(lock(AppDestination.LIBRARY, true, true))
    }
}
