package messaging.client

import com.google.gson.JsonParser
import java.io.File
import kotlin.test.*

class VoiceTest {
    private class Store : Vault {
        var value: ByteArray? = null
        var refuse = false

        override fun load() = value

        override fun save(bytes: ByteArray) {
            check(!refuse)
            value = bytes
        }
    }

    private val folder = File.createTempFile("parts", "").apply { delete() }

    @AfterTest fun tidy() = folder.deleteRecursively().let {}

    /** The same bars as in the browser and Swift tests. */
    @Test
    fun barsAreTheSameEverywhere() {
        val file = checkNotNull(javaClass.getResource("/voice-peaks.json")).readText()
        for (case in JsonParser.parseString(file).asJsonObject.getAsJsonArray("cases").map { it.asJsonObject }) {
            val samples = case.getAsJsonArray("samples").map { it.asFloat }
            assertEquals(
                case.get("wave").asString,
                voiceWave(case.get("bars").asInt, samples.size) { samples[it] },
                case.get("note").asString,
            )
        }
    }

    private class Two(val server: TestRelay, folder: File) {
        val store = Store()
        val parts = FolderParts(folder)
        var clock = System.currentTimeMillis()
        val ann = Messenger(Store(), server.port).apply { profile("Ann") }
        var ben = open().apply { profile("Ben") }
        val link = pair(ann, ben)
        val audio = ByteArray(5000) { it.toByte() }

        fun open() = Messenger(store, server.port, now = { clock }, kept = parts)

        fun syncAll() = repeat(2) { ann.sync(); ben.sync() }

        fun send(topic: String = MAIN, name: String = "Voice.m4a", type: String = "audio/mp4"): Post {
            ann.attach(link.first, topic, name, type, audio)
            syncAll()
            return posts().last()
        }

        fun posts() = ben.view().chats.single().topics.flatMap { it.posts }

        fun post(id: String) = posts().single { it.id == id }
    }

    @Test
    fun photoTransferChecksThePostAndUsesTheVerifiedMediaPath() = TestRelay().use { server ->
        server.ready()
        with(Two(server, folder)) {
            val chat = link.second
            val photo = send(name = "photo.jpg", type = "image/jpeg")
            val file = checkNotNull(photo.file)
            val transfer = ben.preparePhoto(chat, MAIN, photo.id, file)
            assertContentEquals(audio, transfer())
            val other = send(name = "other.jpg", type = "image/jpeg")
            assertFails { ben.preparePhoto(chat, MAIN, other.id, file) }
            val vector = send(name = "file.jpg", type = "image/svg+xml")
            assertFails { ben.preparePhoto(chat, MAIN, vector.id, vector.file!!) }
            ben.setPin("389901")
            ben.hide(chat)
            assertFails { ben.preparePhoto(chat, MAIN, photo.id, file) }
            assertTrue(parts.list().isEmpty())
        }
    }

    @Test
    fun aKeptMessagePlaysWithoutTheServiceAndGoesWithItsMessage() = TestRelay().use { server ->
        server.ready()
        with(Two(server, folder)) {
            val chat = link.second
            val first = send()
            assertTrue(first.isVoice)
            assertTrue(ben.noteVoice(chat, MAIN, first.id) { it.with("f".repeat(VOICE_BARS), 2.5) })
            assertTrue(ben.keepVoice(chat, MAIN, first.id, true))
            assertEquals(1, parts.list().size)
            assertEquals(5028, ben.storage().keptBytes)
            // Neither the service nor its session is needed any more.
            ben.pauseRelay(ben.view().relays.single().origin, true)
            assertContentEquals(audio, ben.download(chat, MAIN, first.id))
            ben.pauseRelay(ben.view().relays.single().origin, false)
            ben = open()
            assertEquals(2.5, post(first.id).voice?.seconds)
            // Words are found, and only here.
            assertTrue(ben.noteVoice(chat, MAIN, first.id) { it.with(words = "Meet at the boathouse") })
            assertEquals(Found.VOICE, ben.view().chats.single().find("BOATHOUSE", "Main"))
            assertEquals(first.id, ben.view().chats.single().spoken("boathouse")?.second?.id)
            assertEquals(1, ben.storage().written)
            ben.send(chat, MAIN, "Not a word about it")
            syncAll()
            assertFalse(json.toJson(ann.view()).contains("boathouse"))
            // A recall takes the words and the parts.
            ann.manage(link.first, MAIN, first.id, "recall")
            syncAll()
            assertNull(post(first.id).voice)
            assertTrue(parts.list().isEmpty())
            assertFalse(store.value!!.decodeToString().contains("boathouse"))
            assertFalse(ben.noteVoice(chat, MAIN, first.id) { it.with(words = "Too late") })
            // So do letting go and deleting.
            val second = send()
            ben.keepVoice(chat, MAIN, second.id, true)
            ben.keepVoice(chat, MAIN, second.id, false)
            assertTrue(parts.list().isEmpty())
            ben.keepVoice(chat, MAIN, second.id, true)
            ben.manage(chat, MAIN, second.id, "delete")
            assertTrue(parts.list().isEmpty())
            val photo = send(name = "a.jpg", type = "image/jpeg")
            assertFalse(ben.keepVoice(chat, MAIN, photo.id, true))
        }
    }

    @Test
    fun cleanupIsOffSparesWhatIsKeptAndNeedsAClockTheServiceConfirms() = TestRelay().use { server ->
        server.ready()
        with(Two(server, folder)) {
            val chat = link.second
            val (old, kept, unread) = List(3) { send() }
            ben.keepVoice(chat, MAIN, kept.id, true)
            ben.read(chat, MAIN, kept.id)
            clock += 31 * 86400000L
            val young = send()
            ben.read(chat, MAIN, young.id)
            // Reading marks everything up to there, so one arrives unread afterwards.
            val fresh = send()
            assertTrue(fresh.unread)
            syncAll()
            assertTrue(posts().all { it.isVoice }, "nothing goes while it is off")
            assertEquals(2, ben.dueVoices(30))
            assertFailsWith<IllegalArgumentException> { ben.setVoiceDays(1) }
            for (skew in listOf(null, 86400000L, -86400000L)) assertEquals(0, ben.cleanVoices(skew))
            ben.setVoiceDays(30)
            for (id in listOf(old.id, unread.id)) post(id).let {
                assertTrue(it.voice!!.cleaned && it.file == null)
                assertFails { ben.download(chat, MAIN, id) }
            }
            assertTrue(post(kept.id).isVoice && post(young.id).isVoice && post(fresh.id).isVoice)
            assertContentEquals(audio, ben.download(chat, MAIN, kept.id))
            // A doubtful clock removes nothing, however old it says they are.
            clock += 40 * 86400000L
            assertEquals(1, ben.dueVoices())
            assertEquals(0, ben.cleanVoices(86400000L))
            assertTrue(post(young.id).isVoice)
            ben.sync()
            assertFalse(post(young.id).isVoice)
            assertTrue(post(fresh.id).isVoice, "unread ones wait for their reader")
            assertEquals(30, open().view().voiceDays)
        }
    }

    @Test
    fun aHiddenVoiceMessageStaysSealedWithItsWordsAndIsNotMentioned() = TestRelay().use { server ->
        server.ready()
        with(Two(server, folder)) {
            val chat = link.second
            val voice = send()
            ben.read(chat, MAIN, voice.id)
            ben.noteVoice(chat, MAIN, voice.id) { it.with("a".repeat(VOICE_BARS), 3.0, "secret-words") }
            ben.keepVoice(chat, MAIN, voice.id, true)
            ben.setPin("389901")
            ben.hide(chat)
            val raw = store.value!!.decodeToString()
            for (word in listOf("secret-words", "a".repeat(VOICE_BARS))) assertFalse(raw.contains(word))
            assertEquals(listOf(0, 0, 0), ben.storage().run { listOf(chats.size, kept, written) })
            clock += 100 * 86400000L
            ben.setVoiceDays(7)
            assertEquals(0, ben.dueVoices())
            assertFalse(ben.noteVoice(chat, MAIN, voice.id) { it })
            // Its parts can't be told from forgotten ones while it is sealed, so they stay.
            ben.sync()
            assertEquals(1, parts.list().size)
            assertTrue(ben.unlock("389901"))
            assertEquals("secret-words", post(voice.id).voice?.words)
            assertContentEquals(audio, ben.download(chat, MAIN, voice.id))
            assertTrue(ben.keepVoice(chat, MAIN, voice.id, false))
            ben.sync()
            assertTrue(post(voice.id).voice!!.cleaned, "cleanup follows once its inbox is open")
            ben.lock()
            ben = open()
            assertTrue(ben.unlock("389901"))
            assertTrue(post(voice.id).voice!!.cleaned)
        }
    }

    /** Stored for sending with its note in one step, or nothing of it, and never twice. */
    @Test
    fun aRecordingIsQueuedOnceWithItsNoteOrNotAtAll() = TestRelay().use { server ->
        server.ready()
        with(Two(server, folder)) {
            val chat = link.second
            val note = VoiceNote("a".repeat(VOICE_BARS), 3.5)
            val id = java.util.UUID.randomUUID().toString()
            fun send() = ben.attach(chat, MAIN, "Voice.m4a", "audio/mp4", audio, id, note)
            fun arrived() =
                ann.view().chats.single().topics.flatMap { it.posts }.count { it.isVoice }
            store.refuse = true
            assertFailsWith<VaultFailure> { send() }
            // Whatever is left in memory goes nowhere, also once storage works again.
            store.refuse = false
            assertTrue(ben.refused)
            assertFailsWith<VaultFailure> { ben.sync() }
            assertFailsWith<VaultFailure> { ben.send(chat, MAIN, "Hi") }
            assertFalse(store.value!!.decodeToString().contains(id))
            ann.sync()
            assertEquals(0, arrived())
            ben = open()
            assertEquals(0, posts().size)
            // The same message again, by someone impatient, and after a restart in between.
            assertEquals(id, send())
            assertEquals(id, send())
            ben = open()
            assertEquals(id, send())
            syncAll()
            syncAll()
            assertEquals(1, arrived())
            assertEquals(1, posts().size)
            val sent = post(id)
            assertEquals(note.wave to note.seconds, sent.voice!!.wave to sent.voice!!.seconds)
            // The bars and length stay here.
            assertNull(ann.view().chats.single().topics.flatMap { it.posts }.single().voice)
        }
    }
}
