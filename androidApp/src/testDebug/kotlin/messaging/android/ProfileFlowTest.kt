package messaging.android

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.runBlocking
import messaging.client.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

private const val CODE = "ABCDEFGHJKLMNPQRSTUV"
private const val SERVICE = "https://chat.example.org"
private const val GROUP = "7d1f6a52-3f0e-4a86-9c55-0d5b1c0f9a11"

/** Several real profiles on one device. Only the Keystore is replaced, by memory. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-w390dp-h844dp-port")
class ProfileFlowTest {
    @get:Rule val ui = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val captures = File(app.cacheDir, "camera")
    private val stored = ConcurrentHashMap<String, ByteArray>()
    private val broken = ConcurrentHashMap.newKeySet<String>()
    private val unreadable = ConcurrentHashMap.newKeySet<String>()
    private val models = mutableListOf<ClientModel>()

    private inner class MemoryVault(private val name: String) : ProfileVault {
        override fun load(): ByteArray? {
            check(name !in unreadable)
            return stored[name]?.copyOf()
        }

        override fun save(bytes: ByteArray) {
            check(name !in broken)
            stored[name] = bytes.copyOf()
        }

        override fun erase() {
            stored.remove(name)
        }
    }

    @Before
    fun prepare() {
        Delivery.prefs(app).edit().clear().commit()
        captures.deleteRecursively()
        onWorker { Delivery.vault = { _, profile, purpose -> MemoryVault(purpose + profile) } }
    }

    @After
    fun clean() {
        models.forEach { it.stop() }
        quiet()
        onWorker {
            Delivery.vault = ::DeviceVault
            Delivery.withdraw = Messenger::withdrawInvitations
        }
        Delivery.foreground = false
        Delivery.prefs(app).edit().clear().commit()
        captures.deleteRecursively()
    }

    private fun <T> onWorker(block: () -> T): T = runBlocking(Delivery.worker) { block() }

    /** Holds the worker, so whatever is queued next waits. Run the result to let it go on. */
    private fun block(): () -> Unit {
        val latch = CountDownLatch(1)
        Delivery.worker.dispatch(EmptyCoroutineContext, Runnable { latch.await() })
        return {
            latch.countDown()
            onWorker {}
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Lets every queued step on the worker and the main thread finish. */
    private fun quiet() = repeat(6) {
        shadowOf(Looper.getMainLooper()).idle()
        onWorker {}
        Thread.sleep(5)
    }

    private fun eventually(what: String, test: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000
        while (!test()) {
            check(System.nanoTime() < end) { "Timed out: $what" }
            quiet()
        }
    }

    private fun profile(id: String, name: String, lock: Boolean = false, held: Int = 0) {
        onWorker {
            Delivery.get(app, id).apply {
                profile(name)
                repeat(held) { holdInvitation(CODE.dropLast(1) + "23456789"[it], SERVICE) }
                if (lock) setDeviceLock(true)
            }
        }
        Profiles.select(app, id)
    }

    private fun held(id: String) =
        onWorker { Delivery.get(app, id).view().pendingInvites.map { it.code } }

    private fun open(handle: SavedStateHandle = SavedStateHandle()) =
        ClientModel(app, handle).also { models.add(it) }

    private fun loaded(handle: SavedStateHandle = SavedStateHandle()) =
        open(handle).also { eventually("the inbox") { it.state != null } }

    private fun writeCode(file: File, text: String = inviteLink(SERVICE, CODE)) {
        val size = 420
        val code = MultiFormatWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        val pixels = IntArray(size * size) { if (code[it % size, it / size]) -0x1000000 else -1 }
        val image = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
        file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // Alerts and links

    @Test
    fun onlyThisAppCanStartTheAlertRoute() {
        val alias = Profiles.alert(app, "work").component!!
        assertEquals(app.packageName, alias.packageName)
        val route = app.packageManager.getActivityInfo(alias, 0)
        assertFalse(route.exported)
        assertEquals(MainActivity::class.java.name, route.targetActivity)
        val inbox = ComponentName(app, MainActivity::class.java)
        // A second inbox above the camera could show another profile at the same time.
        assertEquals(
            ActivityInfo.LAUNCH_SINGLE_TASK,
            app.packageManager.getActivityInfo(inbox, 0).launchMode,
        )
    }

    @Test
    fun anotherAppCannotChooseTheProfile() {
        profile("work", "Alex at work")
        profile("account", "Alex")
        val forged = { Intent(app, MainActivity::class.java).putExtra(Profiles.EXTRA, "work") }
        val linked = {
            forged().setAction(Intent.ACTION_VIEW).setData(Uri.parse(inviteLink(SERVICE, CODE)))
        }
        // Cold: before the stored profile has loaded.
        val model = open()
        model.incoming(forged())
        eventually("the inbox") { model.state != null }
        quiet()
        assertEquals("account", model.profile)
        // Warm. A link may wait for a review here, and still can't choose where.
        model.incoming(forged())
        model.incoming(linked())
        eventually("the review") { model.page == Page.REVIEW }
        assertEquals("account", model.profile)
        assertEquals("account", Profiles.current(app))
        assertEquals(emptyList<String>(), held("work"))
        // Reopening the app from the recent list repeats nothing.
        model.home()
        model.incoming(Profiles.alert(app, "work").addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
        quiet()
        assertEquals("account", model.profile)
    }

    @Test
    fun lockCompletingAfterStopStillErasesTheReport() {
        profile("account", "Alex")
        val model = loaded()
        model.navigation.setRecording(true)
        model.record(NavigationEvent.INBOX)
        val release = block()
        try {
            model.perform { setDeviceLock(true) }
            model.stop()
            assertTrue(model.navigation.preview().contains("INBOX"))
        } finally {
            release()
        }
        eventually("the late lock") { model.locked }
        assertFalse(model.navigation.enabled)
        assertEquals("", model.navigation.preview())
    }

    @Test
    fun arrivingLinkCannotSwapTheInvitationUnderReview() {
        profile("account", "Alex")
        val model = loaded()
        fun receive(code: String) =
            model.incoming(Intent(Intent.ACTION_VIEW, Uri.parse(inviteLink(SERVICE, code))))
        receive(CODE)
        eventually("the first review") { model.page == Page.REVIEW }
        val newer = CODE.dropLast(1) + "2"
        receive(newer)
        eventually("both links") { model.state?.pendingInvites?.size == 2 }
        assertEquals(newer, model.state!!.pendingInvites.first().code)
        assertEquals(CODE, model.reviewing?.code)
        assertEquals(SERVICE, model.reviewing?.origin)
        model.home()
        assertEquals(null, model.reviewing)
    }

    @Test
    fun anAlertOpensItsProfileColdAndWarm() {
        profile("work", "Alex at work")
        profile("account", "Alex")
        val model = open()
        model.incoming(Profiles.alert(app, "work"))
        eventually("the cold start") { model.profile == "work" && !model.busy }
        assertEquals("Alex at work", model.state!!.name)
        model.incoming(Profiles.alert(app, "account"))
        eventually("the open inbox") { model.profile == "account" && !model.busy }
        model.incoming(Profiles.alert(app, "0123456789abcdef"))
        quiet()
        assertEquals("account", model.profile)
        assertEquals(listOf("work", "account"), Profiles.list(app).sortedDescending())
    }

    @Test
    fun aLockedProfileStaysClosedUntilItsReaderUnlocksIt() {
        val guarded = "0123456789abcdef"
        profile(guarded, "Sam", lock = true)
        profile("work", "Alex at work")
        profile("account", "Alex", lock = true)
        val model = loaded()
        assertTrue(model.locked)
        model.incoming(Profiles.alert(app, "work"))
        quiet()
        assertTrue(model.locked)
        assertEquals("account", model.profile)
        // Neither do links reach a locked profile.
        model.incoming(Intent(Intent.ACTION_VIEW, Uri.parse("sprigs://connect/$CODE")))
        quiet()
        assertEquals(emptyList<String>(), held("account"))
        model.unlocked()
        eventually("the alert after unlocking") { model.profile == "work" && !model.busy }
        assertFalse(model.locked)
        // Between two locked profiles the other lock is shown at once.
        model.switchTo("account")
        eventually("the lock") { model.profile == "account" && !model.busy }
        assertTrue(model.locked)
        model.incoming(Profiles.alert(app, guarded))
        eventually("the other lock") { model.profile == guarded && !model.busy }
        assertTrue(model.locked)
        assertEquals(Page.HOME, model.page)
    }

    @Test
    fun anAlertDuringARemovalNeverRedirectsIt() {
        val third = "0123456789abcdef"
        profile(third, "Sam")
        profile("work", "Alex at work")
        profile("account", "Alex")
        repeat(2) {
            val gone = Profiles.current(app)
            val model = loaded()
            val others = Profiles.list(app) - gone
            val target = others.last()
            val before = others.associateWith { stored[it]!!.toList() }
            model.removeProfile(false)
            model.incoming(Profiles.alert(app, target))
            eventually("the removal") { !model.busy && model.profile == target }
            assertEquals(others, Profiles.list(app))
            assertNull(stored[gone])
            for ((id, bytes) in before) assertEquals(bytes, stored[id]!!.toList())
        }
    }

    @Test
    fun nothingArrivesInAProfileThatIsBeingErased() {
        profile("work", "Alex at work")
        profile("account", "Alex")
        val model = loaded()
        val release = block()
        model.removeProfile(false)
        release()
        // The withdrawal is done. Queue the erasure behind a worker that is still busy.
        val erase = block()
        idle()
        assertTrue(model.obscured)
        // A scan of this profile, and a link that names none.
        model.review(Invitation(CODE, "https://scan.example.org"))
        model.incoming(Intent(Intent.ACTION_VIEW, Uri.parse(inviteLink(SERVICE, CODE))))
        idle()
        erase()
        eventually("the removal") { model.profile == "work" && !model.busy }
        eventually("the link") { model.page == Page.REVIEW }
        assertNull("the erased store stays erased", stored["account"])
        assertEquals(listOf("work"), Profiles.list(app))
        assertEquals(
            listOf(CODE to SERVICE),
            onWorker { Delivery.get(app, "work").view().pendingInvites.map { it.code to it.origin } },
        )
    }

    @Test
    fun anErasedClientCannotWriteAgain() {
        profile("work", "Alex at work")
        profile("account", "Alex")
        onWorker {
            val old = Delivery.get(app, "work")
            Delivery.erase(app, "work")
            assertThrows(VaultFailure::class.java) { old.profile("Back again") }
            assertThrows(VaultFailure::class.java) { old.holdInvitation(CODE, SERVICE) }
            assertNull(stored["work"])
            // The same name starts empty, with storage of its own.
            assertTrue(Delivery.get(app, "work").vacant)
        }
    }

    @Test
    fun aScanBetweenTwoProfilesStaysWithItsOwn() {
        profile("work", "Alex at work")
        profile("account", "Alex")
        val model = loaded()
        val prepare = block()
        model.switchTo("work")
        prepare()
        val swap = block()
        idle()
        swap()
        // The worker has the other profile open. The screen has not heard of it yet.
        assertEquals("work" to "account", Profiles.current(app) to model.profile)
        model.review(Invitation(CODE, SERVICE))
        eventually("the switch") { model.profile == "work" && !model.busy }
        quiet()
        assertEquals(emptyList<String>(), held("work"))
        assertEquals(emptyList<String>(), held("account"))
        model.switchTo("account")
        eventually("the review") { model.profile == "account" && model.page == Page.REVIEW }
        assertEquals(listOf(CODE), held("account"))
        assertEquals(emptyList<String>(), held("work"))
    }

    @Test
    fun aRefusedRemovalFollowsTheAlertAndForgetsItsOverride() {
        profile("work", "Alex at work")
        profile("account", "Alex")
        val until = System.currentTimeMillis() + 600000
        onWorker { Delivery.withdraw = { listOf(until) } }
        val model = loaded()
        fun refuse() {
            model.removeProfile(false)
            eventually("the refusal") { !model.busy }
        }
        // An alert that came during the withdrawal opens now, not after some later action.
        val release = block()
        model.removeProfile(false)
        model.incoming(Profiles.alert(app, "work"))
        assertEquals("account", model.profile)
        release()
        eventually("the alert") { model.profile == "work" && !model.busy }
        assertEquals(emptyList<Long>(), model.unrevoked)
        // The other profile's answer is worth nothing here, nor there after coming back.
        model.removeProfile(true)
        quiet()
        model.switchTo("account")
        eventually("the way back") { model.profile == "account" && !model.busy }
        assertEquals(emptyList<Long>(), model.unrevoked)
        model.removeProfile(true)
        quiet()
        assertEquals(setOf("account", "work"), Profiles.list(app).toSet())
        assertNotNull(stored["account"])
        // Leaving the page forgets it too. Only a direct answer erases.
        refuse()
        assertEquals(listOf(until), model.unrevoked)
        model.home()
        model.removeProfile(true)
        quiet()
        assertNotNull(stored["account"])
        refuse()
        model.removeProfile(true)
        eventually("the removal") { model.profile == "work" && !model.busy }
        assertNull(stored["account"])
        assertEquals(listOf("work"), Profiles.list(app))
    }

    @Test
    fun anOldAlertDoesNotOpenAfterALaterUnlock() {
        profile("work", "Alex at work")
        profile("account", "Alex", lock = true)
        val model = loaded()
        model.incoming(Profiles.alert(app, "work"))
        quiet()
        ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(3))
        model.unlocked()
        quiet()
        assertEquals("account", model.profile)
        assertFalse(model.locked)
    }

    @Test
    fun lockingDuringAnActionUncoversTheInboxAgain() {
        profile("account", "Alex", lock = true)
        val model = loaded()
        model.unlocked()
        val release = block()
        model.runAction({ profile("Alex B") })
        model.stop()
        assertTrue(model.obscured)
        release()
        eventually("the lock screen") { !model.busy && !model.obscured }
        assertTrue(model.locked)
    }

    // Moving an invitation

    @Test
    fun aRefusedMoveChangesNothingHere() {
        profile("work", "Alex at work", held = 8)
        profile("account", "Alex")
        val model = loaded()
        model.resume()
        val item = Invitation(CODE, SERVICE)
        model.review(item)
        eventually("the review") { model.page == Page.REVIEW }
        val there = held("work")
        model.switchTo("work", item)
        eventually("the refusal") { !model.busy }
        assertEquals(R.string.invites_full_there, model.error)
        assertTrue("messages still arrive", model.syncing)
        assertEquals("account" to Page.REVIEW, model.profile to model.page)
        assertEquals("account", Profiles.current(app))
        assertEquals(listOf(CODE), held("account"))
        assertEquals(there, held("work"))
        assertFalse(model.failed)
        // A profile whose storage fails is no reason to give up this one either.
        onWorker { Delivery.get(app, "work").dropInvitation(there.first(), SERVICE) }
        broken.add("work")
        model.switchTo("work", item)
        eventually("the storage failure") { !model.busy }
        assertEquals(R.string.profile_closed, model.error)
        assertTrue(model.syncing)
        assertFalse(model.failed)
        assertEquals(listOf(CODE), held("account"))
        // With room and storage the same move succeeds, and exactly one profile has it.
        assertEquals(there.drop(1), held("work"))
        broken.clear()
        model.switchTo("work", item)
        eventually("the move") { model.profile == "work" && model.page == Page.REVIEW }
        assertEquals(CODE, held("work").first())
        assertEquals(emptyList<String>(), held("account"))
    }

    // Scanning

    @Test
    fun aPhotographWaitsForTheLock() {
        profile("account", "Alex", lock = true)
        val model = loaded()
        model.unlocked()
        model.resume()
        model.page(Page.ENTER)
        val file = model.startScan(true)!!
        writeCode(file)
        // Opening the camera stops the inbox, which locks it.
        model.stop()
        eventually("the lock") { model.locked && !model.obscured }
        model.photographed(true)
        eventually("the cleanup") { !file.exists() }
        quiet()
        assertEquals(Page.HOME, model.page)
        assertEquals(emptyList<String>(), held("account"))
        model.resume()
        model.unlocked()
        eventually("the review") { model.page == Page.REVIEW }
        assertEquals(listOf(CODE), model.state!!.pendingInvites.map { it.code })
    }

    @Test
    fun aPhotographBelongsToTheProfileThatTookIt() {
        profile("work", "Alex at work")
        profile("account", "Alex")
        val model = loaded()
        val file = model.startScan(true)!!
        writeCode(file)
        model.incoming(Profiles.alert(app, "work"))
        eventually("the alert") { model.profile == "work" && !model.busy }
        model.photographed(true)
        eventually("the cleanup") { !file.exists() }
        quiet()
        assertEquals(Page.HOME, model.page)
        assertEquals(emptyList<String>(), held("work"))
        model.switchTo("account")
        eventually("the review") { model.profile == "account" && model.page == Page.REVIEW }
        assertEquals(listOf(CODE), held("account"))
        assertEquals(emptyList<String>(), held("work"))
    }

    @Test
    fun aPhotographSurvivesALostProcess() {
        profile("account", "Alex")
        captures.mkdirs()
        val expected = File(captures, "code-1.jpg").also { writeCode(it) }
        val stale = File(captures, "photo-2.jpg").also { it.writeText("left behind") }
        val saved = mapOf("scanProfile" to "account", "scanFile" to expected.name)
        val model = open(SavedStateHandle(saved))
        // The result can come before the profile has loaded.
        model.photographed(true)
        eventually("the review") { model.page == Page.REVIEW }
        assertEquals(listOf(CODE), held("account"))
        assertFalse(expected.exists() || stale.exists())
    }

    @Test
    fun cancelledAndUnreadablePicturesLeaveNothing() {
        profile("account", "Alex", lock = true)
        val model = loaded()
        model.unlocked()
        model.page(Page.ENTER)
        val cancelled = model.startScan(true)!!
        model.photographed(false)
        assertFalse(cancelled.exists())
        val replaced = model.startScan(true)!!
        assertNull(model.startScan(false))
        assertFalse(replaced.exists())
        model.picked(null)
        assertEquals(0, model.scanProblem)
        val menu = model.startScan(true)!!
        writeCode(menu, "https://example.org/menu")
        model.stop()
        model.photographed(true)
        eventually("the cleanup") { !menu.exists() && !model.obscured }
        quiet()
        assertEquals(Page.HOME, model.page)
        // What went wrong is still said after unlocking, on the page the scan came from.
        model.unlocked()
        assertEquals(Page.ENTER to R.string.not_invite, model.page to model.scanProblem)
        assertEquals(emptyList<String>(), held("account"))
        assertEquals(0, captures.listFiles().orEmpty().size)
    }

    @Test
    fun resultsOfTheCameraAndPickerSurviveRotation() {
        profile("account", "Alex")
        returned(R.string.scan_camera) {
            writeCode(captures.listFiles()!!.single())
            Intent()
        }
        assertEquals(0, captures.listFiles().orEmpty().size)
        onWorker { Delivery.get(app, "account").dropInvitation(CODE, SERVICE) }
        returned(R.string.scan_picture) {
            val picture = File(app.cacheDir, "chosen.png").also { writeCode(it) }
            val uri = Uri.parse("content://pictures/1")
            shadowOf(app.contentResolver).registerInputStream(uri, picture.inputStream())
            Intent().setData(uri)
        }
    }

    /** Leaves through [option], loses the activity to a rotation, and comes back with a result. */
    private fun returned(option: Int, result: () -> Intent) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun <T> model(block: (ClientModel) -> T): T {
                var result: T? = null
                scenario.onActivity {
                    result = block(ViewModelProvider(it)[ClientModel::class.java])
                }
                @Suppress("UNCHECKED_CAST")
                return result as T
            }
            eventually("the inbox") { model { it.state != null } }
            model { it.page(Page.ENTER) }
            ui.waitForIdle()
            ui.onNodeWithText(app.getString(option)).performScrollTo().performClick()
            ui.waitForIdle()
            var request = -1
            scenario.onActivity {
                request = shadowOf(it).nextStartedActivityForResult.requestCode
            }
            val data = result()
            scenario.recreate()
            scenario.onActivity {
                assertTrue(
                    it.activityResultRegistry.dispatchResult(request, Activity.RESULT_OK, data)
                )
            }
            eventually("the review") { model { it.page == Page.REVIEW } }
            assertEquals(listOf(CODE), held("account"))
        }
    }

    // Looks and single codes

    private fun picture(name: String, uri: Uri) {
        val file = File(app.cacheDir, name)
        val image = Bitmap.createBitmap(900, 500, Bitmap.Config.ARGB_8888)
        image.eraseColor(0xFF22AA66.toInt())
        file.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        shadowOf(app.contentResolver).registerInputStream(uri, file.inputStream())
    }

    @Test
    fun countsAreOptInForOneIdentityAndNeverShowForALockedProfile() {
        profile("work", "Sam", lock = true, held = 1)
        profile("account", "Sam", held = 2)
        val model = loaded()
        val me = model.state!!.identity
        onWorker {
            val other = Delivery.get(app, "work").identity
            Delivery.saveLook(app, "work", Look().with(countsFor = other))
        }
        model.loadProfiles()
        eventually("the cards") { model.profiles.size == 2 }
        assertTrue(model.profiles.all { it.pendingCount == null })
        model.decorate("account", me) { it.with(countsFor = me) }
        eventually("own counts") { model.profiles.any { it.pendingCount == 2 } }
        assertNull(model.profiles.single { it.id == "work" }.pendingCount)
        val reopened = onWorker { Delivery.look(app, "account") }.with("Clinic").without()
        assertTrue(reopened.showsCounts(me))
        assertFalse(reopened.showsCounts("replacement"))
        assertFalse(reopened.showsCounts(""))
        model.decorate("account", me) { it.with(countsFor = "") }
        eventually("counts removed") { model.profiles.all { it.pendingCount == null } }
    }

    @Test
    fun aLookStaysBesideItsProfileAndGoesWithIt() {
        profile("work", "Alex at work", lock = true)
        profile("account", "Alex")
        onWorker { Delivery.saveLook(app, "work", Look("Clinic")) }
        val model = loaded()
        val before = stored["account"]!!.toList()
        val me = model.state!!.identity
        assertTrue(me.isNotEmpty())
        model.decorate("account", me) { it.with("Night shift", Accent.TEAL, Symbol.WORK) }
        eventually("the look") { !model.busy && model.look.label == "Night shift" }
        assertEquals("the profile itself is untouched", before, stored["account"]!!.toList())
        model.loadProfiles()
        eventually("the cards") { model.profiles.any { it.look.label == "Night shift" } }
        // A locked profile shows nothing of itself.
        val shut = model.profiles.first { it.id == "work" }
        assertEquals(listOf("", "", true), listOf(shut.name, shut.look.label, shut.locked))
        assertEquals(null to 0, shut.invites to shut.unread)
        // Another process reads the same look. A damaged one falls back.
        assertEquals(Symbol.WORK, loaded().look.symbol)
        assertEquals("", Look.decode("{".encodeToByteArray()).label)
        assertEquals(Accent.ORANGE, Look.decode("""{"accent":"RED","photo":"!"}""".encodeToByteArray()).accent)
        // Erasing removes it. A late edit brings nothing back.
        onWorker { Delivery.withdraw = { emptyList() } }
        model.removeProfile(false)
        eventually("the removal") { model.profile == "work" && !model.busy }
        assertNull(stored["look.account"])
        assertEquals("Clinic", model.look.label)
        model.unlocked()
        model.decorate("account", me) { it.with("Back again") }
        eventually("the refusal") { !model.busy }
        assertEquals(R.string.profile_changed, model.error)
        assertNull(stored["look.account"])
        assertNull(stored["account"])
    }

    @Test
    fun aPhotoGoesToTheProfileThatAskedForIt() {
        profile("work", "Alex at work")
        profile("account", "Alex", lock = true)
        val model = loaded()
        model.unlocked()
        model.startPhoto("account", model.state!!.identity)
        model.stop()
        eventually("the lock") { model.locked && !model.obscured }
        model.incoming(Profiles.alert(app, "work"))
        val uri = Uri.parse("content://pictures/me")
        picture("me.jpg", uri)
        model.portrait(uri)
        eventually("the photo") { stored["look.account"] != null }
        assertNull(stored["look.work"])
        val photo = onWorker { Delivery.look(app, "account") }.photo!!
        assertTrue(photo.size < Look.PHOTO)
        val size = android.graphics.BitmapFactory.decodeByteArray(photo, 0, photo.size)
        assertEquals(192 to 192, size.width to size.height)
        assertNull(shrinkPhoto(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun aProfileThatCannotBeReadSaysNothing() {
        profile("work", "Alex at work", lock = true)
        profile("account", "Alex")
        val identity = onWorker {
            Delivery.saveLook(app, "work", Look("private-failed", photo = byteArrayOf(1)))
            Delivery.get(app, "work").identity.also {
                // Its look is a separate file that still opens. Its lock is unknown.
                Delivery.reload("work")
                unreadable.add("work")
            }
        }
        val model = loaded()
        model.loadProfiles()
        eventually("the cards") { model.profiles.size == 2 }
        val row = model.profiles.first { it.id == "work" }
        assertTrue(row.unavailable)
        assertFalse(row.locked)
        assertEquals(listOf("", "", null, 0), listOf(row.name, row.look.label, row.invites, row.unread))
        assertNull(row.look.photo)
        val before = stored["look.work"]!!.toList()
        for (seen in listOf(row.identity, identity)) {
            model.decorate("work", seen) { it.with("Changed") }
            eventually("the refusal") { !model.busy }
            assertNotEquals(0, model.error)
        }
        assertEquals(before, stored["look.work"]!!.toList())
        model.share("work", row.identity)
        eventually("the refusal") { !model.busy }
        assertEquals("account", model.profile)
        assertFalse(model.failed)
        // Readable again, and still locked.
        unreadable.clear()
        model.loadProfiles()
        eventually("the lock") { model.profiles.first { it.id == "work" }.locked }
        assertEquals("", model.profiles.first { it.id == "work" }.look.label)
    }

    @Test
    fun cardsOfAnUnlockedProfileLeaveWithIt() {
        val guarded = "0123456789abcdef"
        profile("account", "Alex")
        profile(guarded, "Sam", lock = true)
        onWorker { Delivery.saveLook(app, guarded, Look("Clinic")) }
        val model = loaded()
        model.unlocked()
        fun revealed() = model.profiles.any { it.name == "Sam" || it.look.label == "Clinic" }
        model.loadProfiles()
        eventually("its own card") { revealed() }
        model.switchTo("account")
        // Checked at every step, so also in the first frame of the other profile.
        eventually("the switch") {
            if (model.profile == "account") assertFalse(revealed())
            model.profile == "account" && !model.busy
        }
        val release = block()
        model.page(Page.PROFILES)
        model.loadProfiles()
        idle()
        assertTrue(model.profiles.isEmpty())
        assertFalse(model.canAdd)
        release()
        eventually("the cards") { model.profiles.size == 2 }
        assertFalse(revealed())
        assertTrue(model.profiles.first { it.id == guarded }.locked)
        // An answer that was under way when the inbox locked comes too late.
        model.switchTo(guarded)
        eventually("the lock") { model.profile == guarded && !model.busy }
        model.unlocked()
        val late = block()
        model.loadProfiles()
        model.stop()
        assertTrue(model.locked)
        late()
        quiet()
        assertTrue(model.profiles.isEmpty())
    }

    @Test
    fun aLabelNeverEndsInHalfACharacter() {
        val family = "👨‍👩‍👧‍👦"
        val flag = "🇳🇱"
        assertEquals(family + flag, initials("$family $flag"))
        assertEquals("E\u0301A", initials("e\u0301mile alba"))
        assertEquals("", initials("  "))
        val label = Look("x".repeat(20) + family).label
        assertEquals("x".repeat(20), label)
        assertEquals("x".repeat(20) + flag, Look("x".repeat(20) + flag + "y").label)
    }

    @Test
    fun theLastPhotoChoiceWins() {
        profile("account", "Alex")
        val model = loaded()
        val me = model.state!!.identity
        val uri = Uri.parse("content://pictures/late")
        picture("late.jpg", uri)
        // Still being read when its owner removes it.
        val release = block()
        model.startPhoto("account", me)
        model.portrait(uri)
        model.removePhoto("account", me)
        release()
        eventually("the removal") { !model.busy && stored["look.account"] != null }
        quiet()
        assertNull(onWorker { Delivery.look(app, "account") }.photo)
        // Words saved meanwhile stay, and so does the photo that was asked for.
        picture("late.jpg", uri)
        model.startPhoto("account", me)
        model.portrait(uri)
        model.decorate("account", me) { it.with("Night shift") }
        eventually("both") {
            onWorker { Delivery.look(app, "account") }.run { photo != null && label == "Night shift" }
        }
    }

    @Test
    fun anErasedProfilesPlaceIsNotItsIdentity() {
        profile("work", "Alex at work")
        profile("account", "Alex")
        val model = loaded()
        model.switchTo("work")
        eventually("the other profile") { model.profile == "work" && !model.busy }
        model.loadProfiles()
        eventually("the cards") { model.profiles.size == 2 }
        val row = model.profiles.first { it.id == "account" }
        assertTrue(row.identity.isNotEmpty())
        // Erased, and replaced by another person with the same name.
        onWorker { Delivery.erase(app, "account") }
        profile("account", "Alex")
        Profiles.select(app, "work")
        val uri = Uri.parse("content://pictures/old")
        picture("old.jpg", uri)
        model.startPhoto(row.id, row.identity)
        model.portrait(uri)
        eventually("the photo") { model.photoFailed == "account" }
        val attempts =
            listOf<() -> Unit>(
                { model.decorate(row.id, row.identity) { it.with("LABEL_A") } },
                { model.share(row.id, row.identity) },
                { model.switchTo(row.id, Invitation(CODE, SERVICE), row.identity) },
            )
        for (attempt in attempts) {
            attempt()
            eventually("the refusal") { !model.busy }
            assertEquals(R.string.profile_changed, model.error)
            assertEquals("work", model.profile)
            quiet()
        }
        assertNull(stored["look.account"])
        assertEquals(emptyList<String>(), held("account"))
        // The list was read again, so the same action now means the new one.
        eventually("the new card") { model.profiles.first { it.id == "account" }.identity != row.identity }
        model.share("account", model.profiles.first { it.id == "account" }.identity)
        eventually("its invitations") { model.profile == "account" && model.page == Page.SHARE }
        // Nor can an old code be presented here.
        val item = Presented("account", row.identity, "x", CODE, "", 1, Long.MAX_VALUE)
        assertFalse(model.valid(item))
    }

    @Test
    fun aCodeIsPresentedForTheChosenProfileOnly() {
        val guarded = "0123456789abcdef"
        profile(guarded, "Sam", lock = true)
        profile("work", "Alex at work")
        profile("account", "Alex")
        val model = loaded()
        val seen = { id: String -> onWorker { Delivery.get(app, id).identity } }
        model.share("work", seen("work"))
        eventually("the chosen profile") { model.profile == "work" && model.page == Page.SHARE }
        assertTrue("nothing is created by looking", model.state!!.requests.isEmpty())
        // A locked profile asks first, and then shows its own invitations.
        model.share(guarded, seen(guarded))
        eventually("the lock") { model.profile == guarded && !model.busy }
        assertTrue(model.locked)
        assertEquals(Page.HOME, model.page)
        model.unlocked()
        assertEquals(Page.SHARE, model.page)
        // Only an invitation this profile still has can be presented.
        model.present("gone", "ABCD2345EFGH", SERVICE, 1, System.currentTimeMillis() + 60000)
        assertNull(model.presented)
        // The screen shows nothing else, so nothing behind it counts as read.
        model.resume()
        model.page = Page.CHAT
        assertTrue(model.reading)
        model.presented = Presented(guarded, "", "gone", CODE, inviteLink(SERVICE, CODE), 1, 0)
        assertFalse(model.reading)
        // It leaves with the lock.
        model.stop()
        assertNull(model.presented)
    }

    @Test
    fun aPresentedCodeReplacesTheWholeInbox() {
        profile("work", "Second person")
        profile("account", "Alex")
        onWorker { Delivery.saveLook(app, "account", Look("Night shift")) }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun model(block: (ClientModel) -> Unit) =
                scenario.onActivity { block(ViewModelProvider(it)[ClientModel::class.java]) }
            var ready = false
            eventually("the inbox") {
                model { ready = it.state != null }
                ready
            }
            ui.waitForIdle()
            ui.onNodeWithContentDescription("Profiles. Open now: Alex · Night shift").assertExists()
            model { it.presented = Presented("account", "", "x", CODE, inviteLink(SERVICE, CODE), 1, 0) }
            ui.waitForIdle()
            val words = mutableListOf<String>()
            fun read(node: androidx.compose.ui.semantics.SemanticsNode) {
                for (key in listOf(androidx.compose.ui.semantics.SemanticsProperties.Text))
                    node.config.getOrNull(key)?.forEach { words.add(it.text) }
                node.config
                    .getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)
                    ?.let(words::addAll)
                node.children.forEach(::read)
            }
            read(ui.onRoot(useUnmergedTree = true).fetchSemanticsNode())
            assertEquals(listOf("Alex", "This invitation can’t be used anymore.", "Done"), words)
            ui.onNodeWithText("Done").performClick()
            ui.waitForIdle()
            ui.onNodeWithContentDescription("Profiles. Open now: Alex · Night shift").assertExists()
        }
    }

    // Unfinished setups

    @Test
    fun anAbandonedSetupIsUsedAgain() {
        profile("account", "Alex")
        val model = loaded()
        fun add(): String {
            model.switchTo(null)
            eventually("a setup") { model.profile != "account" && !model.busy }
            assertEquals("", model.state!!.name)
            return model.profile
        }
        fun back() {
            model.switchTo("account")
            eventually("the way back") { model.profile == "account" && !model.busy }
        }
        val first = add()
        back()
        repeat(10) {
            assertEquals(first, add())
            back()
        }
        assertEquals(listOf("account", first), Profiles.list(app))
        // One with an invitation waiting is not empty. Nothing replaces it.
        val setups = mutableListOf<String>()
        repeat(Profiles.LIMIT - 1) {
            val id = add()
            assertFalse(id in setups)
            setups.add(id)
            model.review(Invitation(CODE, SERVICE))
            eventually("the invitation") { model.state!!.pendingInvites.isNotEmpty() }
            back()
        }
        val before = setups.associateWith { stored[it]!!.toList() }
        model.loadProfiles()
        eventually("the list") { model.profiles.size == Profiles.LIMIT }
        assertFalse(model.canAdd)
        model.switchTo(null)
        eventually("the limit") { !model.busy }
        assertEquals(R.string.profiles_full, model.error)
        assertEquals("account", model.profile)
        assertEquals(before, setups.associateWith { stored[it]!!.toList() })
        // Discarding one on purpose removes only that one, and makes room.
        model.switchTo(setups[2])
        eventually("the setup") { model.profile == setups[2] && !model.busy }
        model.removeProfile(false)
        eventually("the removal") { !model.busy && model.profile == "account" }
        assertNull(stored[setups[2]])
        for (id in setups - setups[2]) assertEquals(before[id], stored[id]!!.toList())
        assertEquals(Profiles.LIMIT - 1, Profiles.list(app).size)
        assertFalse(add() in setups)
    }

    // Quiet time, shared name and photo

    @Test
    fun aSharedPhotoComesBackToTheEditorThatAskedForItAfterTheLock() {
        profile("work", "Alex at work")
        profile("account", "Alex", lock = true)
        val model = loaded()
        model.unlocked()
        model.page(Page.IDENTITY)
        model.editCard()
        val draft = model.card!!
        draft.name = "Alexandra"
        model.startCardPhoto("account", model.state!!.identity)
        model.stop()
        eventually("the lock") { model.locked && !model.obscured }
        val uri = Uri.parse("content://pictures/shared")
        picture("shared.jpg", uri)
        model.portrait(uri)
        eventually("the photo") { draft.photo.isNotEmpty() }
        assertNull("nothing is stored before Save", stored["look.account"])
        assertEquals(Page.HOME, model.page)
        model.unlocked()
        assertEquals(Page.IDENTITY, model.page)
        assertSame(draft, model.card)
        assertTrue(messaging.client.Card.validPhoto(draft.photo))
        model.saveCard(draft)
        eventually("the list of contacts") { model.page == Page.SEND_CARD }
        assertEquals("Alexandra" to draft.photo, model.state!!.run { name to photo })
        // An editor that started earlier changes nothing now.
        model.page(Page.IDENTITY)
        model.editCard()
        val late = model.card!!
        onWorker {
            val now = Delivery.get(app, "account").view()
            assertTrue(Delivery.get(app, "account").setIdentity("Alexa", "", now.card))
        }
        late.name = "Older"
        model.saveCard(late)
        eventually("the refusal") { model.card?.changed == true }
        assertEquals("Alexa", model.state!!.name)
        assertEquals("Alexa", model.card!!.name)
        // Saving in the background locks this profile again.
        model.unlocked()
        // Leaving drops what wasn't saved, and a photo still being read.
        model.card!!.name = "Dropped"
        model.startCardPhoto("account", model.state!!.identity)
        model.switchTo("work")
        eventually("the switch") { model.profile == "work" && !model.busy }
        assertNull(model.card)
        picture("late.jpg", uri)
        model.portrait(uri)
        quiet()
        assertNull(stored["look.work"])
        assertEquals("", onWorker { Delivery.get(app, "work").view().photo })
        assertEquals("Alexa", onWorker { Delivery.get(app, "account").view().name })
    }

    @Test
    fun quietTimeIsKeptForEachProfile() {
        profile("work", "Alex at work")
        profile("account", "Alex")
        val model = loaded()
        val plan = QuietPlan(listOf(0, 1), 1350, 375)
        model.runAction({ changeQuiet { it.start(1, System.currentTimeMillis()).with(listOf(plan)) } })
        eventually("the change") { !model.busy }
        assertNotNull(app.quietText(model.state!!.quiet))
        assertEquals(listOf(plan), model.state!!.quiet.schedule)
        assertNull(app.quietText(onWorker { Delivery.get(app, "work").view().quiet }))
        // Another process reads the same.
        onWorker { Delivery.reload("account") }
        assertEquals(listOf(plan), loaded().state!!.quiet.schedule)
        model.loadProfiles()
        eventually("the cards") { model.profiles.size == 2 }
        assertEquals(listOf(plan), model.profiles.first { it.id == "account" }.quiet.schedule)
    }

    // Voice messages

    @Test
    fun cleanupIsKeptForEachProfile() {
        profile("work", "Alex at work")
        profile("account", "Alex")
        val model = loaded()
        assertEquals(0, model.state!!.voiceDays)
        assertEquals(0, runBlocking { model.dueVoices(30) })
        model.runAction({ setVoiceDays(30) })
        eventually("the change") { !model.busy }
        assertEquals(30, model.state!!.voiceDays)
        assertEquals(0, onWorker { Delivery.get(app, "work").view().voiceDays })
        onWorker { Delivery.reload("account") }
        assertEquals(30, loaded().state!!.voiceDays)
    }

    @Test
    fun aRecordingWaitsWhereItWasMadeAndGoesWithTheLock() {
        profile("work", "Alex at work")
        profile("account", "Alex", lock = true)
        val model = loaded()
        model.unlocked()
        val voices = model.voices
        val here = Place("account", "chat", "topic")
        fun temporary() = app.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("voice-") }
        fun record() {
            voices.drafts[here] = VoiceDraft(byteArrayOf(1), "f".repeat(VOICE_BARS), 1.0)
        }
        record()
        // Leaving the topic takes the question back. A late answer opens no microphone.
        voices.ask(here)
        assertTrue(voices.waiting && voices.place == here)
        voices.leave()
        voices.answered(here, true)
        assertNull(voices.place)
        assertEquals(emptyList<File>(), temporary())
        assertTrue(here in voices.drafts)
        // So does a refusal, which says why.
        voices.ask(here)
        voices.answered(here, false)
        assertEquals(R.string.voice_unavailable, voices.problem)
        assertNull(voices.place)
        // A lock leaves nothing of it, and neither does another profile.
        model.stop()
        assertTrue(voices.drafts.isEmpty())
        eventually("the lock") { model.locked && !model.obscured }
        model.unlocked()
        record()
        model.switchTo("work")
        eventually("the switch") { model.profile == "work" && !model.busy }
        assertTrue(voices.drafts.isEmpty())
        // A draft of another profile is never sent from here.
        model.sendVoice(here, VoiceDraft(byteArrayOf(1), "", 1.0))
        assertFalse(model.busy)
    }

    /** A group of this profile with one old voice message that was read. */
    private fun oldRecording() {
        val first = org.json.JSONObject(stored.getValue("account").decodeToString())
        val service = first.getJSONArray("relays").getJSONObject(0).getString("origin")
        // Nobody listens there, so nothing here reaches a real service.
        val origin = "http://127.0.0.1:9"
        val account =
            org.json.JSONObject(first.toString().replace("\\/", "/").replace(service, origin))
        val post =
            """{"id":"old","text":"Voice.m4a","time":1000,"mine":true,"file":{"type":"audio/mp4","hash":"h","key":"k","size":9}}"""
        val chat =
            """{"id":"$GROUP","name":"Rowing","group":true,"joined":true,"me":"owner","origin":"$origin","topics":[{"id":"main","title":"","posts":[$post]}]}"""
        account.getJSONArray("chats").put(org.json.JSONObject(chat))
        stored["account"] = account.toString().encodeToByteArray()
        onWorker { Delivery.reload("account") }
    }

    @Test
    fun cleanupOfARealProfileStartsOnlyWhenConfirmed() {
        profile("work", "Alex at work")
        profile("account", "Alex")
        oldRecording()
        fun days() = org.json.JSONObject(stored.getValue("account").decodeToString()).optInt("voiceDays")
        fun shown(text: String) = ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun <T> model(block: (ClientModel) -> T): T {
                var result: T? = null
                scenario.onActivity { result = block(ViewModelProvider(it)[ClientModel::class.java]) }
                @Suppress("UNCHECKED_CAST")
                return result as T
            }
            eventually("the inbox") { model { it.state?.chats?.isNotEmpty() == true } }
            model { it.page(Page.PRIVACY) }
            ui.waitForIdle()
            ui.onNodeWithText("Never").performScrollTo().assertIsSelected()
            // Asked, and thought better of it.
            ui.onNodeWithText("After 30 days").performScrollTo().performClick()
            eventually("the question") { shown("Now that old: 1") }
            ui.onNodeWithText("Cancel").performClick()
            ui.waitForIdle()
            assertEquals(0, days())
            ui.onNodeWithText("Never").assertIsSelected()
            // Asked and confirmed.
            ui.onNodeWithText("After 30 days").performScrollTo().performClick()
            eventually("the question") { shown("Remove 1 now and turn on") }
            assertEquals("asking stores nothing", 0, days())
            ui.onNodeWithText("Remove 1 now and turn on").performClick()
            eventually("the choice") { days() == 30 && model { it.state!!.voiceDays == 30 && !it.busy } }
            ui.waitForIdle()
            ui.onNodeWithText("After 30 days").performScrollTo().assertIsSelected()
            // No service has said what time it is, so nothing is gone yet.
            assertTrue(onWorker { Delivery.get(app, "account").view().chats.single().topic(MAIN).posts.single().isVoice })
            assertEquals(0, onWorker { Delivery.get(app, "work").view().voiceDays })
        }
        onWorker { Delivery.reload("account") }
        val again = loaded()
        assertEquals(30, again.state!!.voiceDays)
        // Turning it off asks nothing.
        again.runAction({ setVoiceDays(0) })
        eventually("off") { days() == 0 }
    }

    @Test
    fun aRecordingThatWasNotStoredStaysAndNothingOfItLeaves() {
        profile("account", "Alex")
        oldRecording()
        val model = loaded()
        val here = Place("account", GROUP, MAIN)
        val recording = VoiceDraft(ByteArray(2000) { 1 }, "f".repeat(VOICE_BARS), 2.0)
        model.voices.drafts[here] = recording
        // There is no such service, so its file can't even be uploaded.
        model.sendVoice(here, recording)
        // An impatient second press finds the first one under way.
        model.sendVoice(here, recording)
        eventually("the refusal") { !model.busy }
        assertNotEquals(0, model.error)
        assertSame(recording, model.voices.drafts[here])
        assertEquals(1, onWorker { Delivery.get(app, "account").view().chats.single().topic(MAIN).posts.size })
        // Refused storage ends this session. What starts next begins from what is stored.
        broken.add("account")
        model.runAction({ draft(GROUP, MAIN, "Not stored") })
        eventually("the refusal") { model.failed }
        assertTrue(onWorker { !Delivery.get(app, "account").refused })
        broken.clear()
        assertEquals("", onWorker { Delivery.get(app, "account").view().chats.single().topic(MAIN).draft })
    }

    @Test
    fun aDoubleTapOnSendOpensNoMicrophone() {
        profile("account", "Alex")
        oldRecording()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun <T> model(block: (ClientModel) -> T): T {
                var result: T? = null
                scenario.onActivity { result = block(ViewModelProvider(it)[ClientModel::class.java]) }
                @Suppress("UNCHECKED_CAST")
                return result as T
            }
            eventually("the inbox") { model { it.state?.chats?.isNotEmpty() == true } }
            model {
                it.open(it.state!!.chats.single())
                it.sendNow("Hi all")
            }
            eventually("the message") { model { it.sentAt > 0 && !it.busy } }
            assertEquals("", model { it.draft })
            ui.waitForIdle()
            ui.onNodeWithContentDescription("Record voice message").performClick()
            assertNull(model { it.voices.place })
            ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(500))
            ui.onNodeWithContentDescription("Record voice message").performClick()
            assertNotNull(model { it.voices.place })
            model { it.voices.forget() }
        }
    }
}
