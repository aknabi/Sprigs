package messaging.client

import kotlin.test.*

class FoundationTest {
    private class Storage : Vault {
        private var value: ByteArray? = null

        override fun save(bytes: ByteArray) {
            value = bytes
        }

        override fun load() = value
    }

    @Test
    fun offlineOwnerRestartAndRemoval() {
        assertTrue(messaging.foundation.Engine.available)
        TestRelay().use { relay ->
            relay.ready()
            fun person(name: String, store: Storage) =
                Messenger(store, relay.port).apply { profile(name) }
            val ownerStore = Storage()
            val owner = person("Owner", ownerStore)
            val petra = person("Petra", Storage())
            val joVault = Storage()
            var jo = person("Jo", joVault)
            val h = pair(owner, petra).first
            val j = pair(owner, jo).first
            val g = owner.createGroup("Gardeners", setOf(h, j))
            assertTrue(owner.view().chats.single { it.id == g }.isMls)
            owner.sync()
            for (p in listOf(petra, jo)) {
                p.sync()
                p.join(g)
                repeat(3) {
                    p.sync()
                    owner.sync()
                }
                p.sync()
                assertTrue(p.view().chats.single { it.id == g }.joined)
            }
            petra.sync()
            petra.send(g, MAIN, "Meet at seven 🍊")
            petra.sync()
            jo.sync()
            jo = Messenger(joVault, relay.port)
            fun history(p: Messenger) = p.view().chats.single { it.id == g }.topic(MAIN).posts
            assertEquals("Meet at seven 🍊", history(jo).single().text)
            assertFalse(relay.spool().contains("Meet at seven"))
            assertFails { jo.exportDevice() }
            jo.send(g, MAIN, "Yes")
            jo.sync()
            petra.sync()
            assertEquals("Yes", history(petra).last().text)
            val bytes = ByteArray(640000) { (it % 213).toByte() }
            petra.attach(g, MAIN, "sample.bin", "application/octet-stream", bytes)
            petra.sync()
            jo.sync()
            assertContentEquals(bytes, jo.download(g, MAIN, history(jo).last().id))
            owner.sync()
            petra.send(g, MAIN, "Queued under previous membership")
            owner.expel(g, j)
            owner.sync()
            jo.sync()
            petra.sync()
            assertTrue(jo.view().chats.single { it.id == g }.closed)
            assertTrue(history(petra).last().deliveryUnconfirmed)
            petra.send(g, MAIN, "New membership")
            petra.sync()
            owner.sync()
            assertEquals("New membership", history(owner).last().text)
            assertFalse(history(owner).any { it.text == "Queued under previous membership" })
            assertEquals(2, petra.view().chats.size)
            assertFalse(owner.view().canTransfer)
            owner.setPin("123456")
            owner.hide(g)
            val before = owner.view()
            petra.send(g, MAIN, "Private meeting after work")
            petra.sync()
            owner.sync()
            assertNull(owner.view().newAlertSince(before, h, MAIN))
            assertTrue(owner.view().chats.none { it.id == g })
            assertFalse(ownerStore.load()!!.decodeToString().contains("Private meeting after work"))
            assertTrue(owner.unlock("123456"))
            owner.addAlternate("459612")
            val reopened = Messenger(ownerStore, relay.port)
            assertTrue(reopened.unlock("459612"))
            assertTrue(reopened.view().chats.isEmpty())
            reopened.lock()
            assertTrue(reopened.unlock("123456"))
            assertEquals("Private meeting after work", history(reopened).last().text)
        }
    }

    @Test
    fun directWithChromium() {
        exchange("node", checkNotNull(System.getenv("SPRIGS_MLS_BROWSER")))
    }

    @Test
    fun directWithAppleModel() {
        exchange(checkNotNull(System.getenv("SPRIGS_SWIFT_PEER")), "mls-peer")
    }

    private class Remote(vararg command: String) : AutoCloseable {
        private val process =
            ProcessBuilder(*command).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        private val reader = process.inputStream.bufferedReader()

        fun waitFor(phone: Messenger, condition: () -> Boolean) {
            repeat(200) {
                if (condition()) return
                check(process.isAlive) { "Remote client exited" }
                phone.sync()
                Thread.sleep(200)
            }
            fail("Timed out waiting for the peer")
        }

        fun next(phone: Messenger): String {
            waitFor(phone) { reader.ready() }
            return reader.peerLine("client response")
        }

        fun pairWith(phone: Messenger): String {
            val id = phone.connect(next(phone))
            val fingerprint = next(phone)
            phone.sync()
            assertEquals(fingerprint, phone.view().requests.single { it.id == id }.fingerprint)
            phone.approve(id)
            process.outputStream.write("accept\n".encodeToByteArray())
            process.outputStream.flush()
            assertEquals("ready", next(phone))
            phone.sync()
            return id
        }

        fun whileOwnerOffline() = reader.peerLine("offline delivery", 60000)

        override fun close() = process.stopPeer()
    }

    @Test
    fun mixedGroup() {
        TestRelay().use { relay ->
            relay.ready()
            val store = Storage()
            val phone = Messenger(store, relay.port).apply { profile("Pat") }
            val swift = checkNotNull(System.getenv("SPRIGS_SWIFT_PEER"))
            val web = checkNotNull(System.getenv("SPRIGS_MLS_BROWSER"))
            Remote(swift, "mls-group", relay.origin).use { apple ->
                val petra = apple.pairWith(phone)
                val group = phone.createGroup("Weekend", setOf(petra))
                val chat = phone.view().chats.single { it.id == group }
                assertTrue(chat.isMls && !chat.mlsDirect)
                assertEquals("joined", apple.next(phone))
                Remote("node", web, relay.origin, "group").use { browser ->
                    val jo = browser.pairWith(phone)
                    phone.inviteMember(group, jo)
                    assertEquals("joined", browser.next(phone))
                    phone.send(group, MAIN, "Park at ten?")
                    phone.sync()
                    // No Kotlin poll until the two guests have exchanged messages.
                    assertEquals("exchanged", apple.whileOwnerOffline())
                    val resumed = Messenger(store, relay.port)
                    resumed.sync()
                    val posts = resumed.view().chats.single { it.id == group }.topic(MAIN).posts
                    assertEquals(
                        listOf("Park at ten?", "Yes, by the fountain.", "See you there 🍊"),
                        posts.map { it.text },
                    )
                    assertEquals(listOf("Petra", "Jo"), posts.drop(1).map { it.writer })
                    assertEquals(posts.first().id, posts[1].replyTo)
                    resumed.send(group, MAIN, "All set")
                    assertEquals("complete", browser.next(resumed))
                    assertEquals("complete", apple.next(resumed))
                    println("PASS Kotlin, Swift and Chromium in one default MLS group, late join, offline owner, reply and restart")
                }
            }
        }
    }

    private fun exchange(program: String, argument: String) {
        TestRelay().use { relay ->
            relay.ready()
            val phone = Messenger(Storage(), relay.port).apply { profile("Pat") }
            Remote(program, argument, relay.origin).use { remote ->
                val petra = remote.pairWith(phone)
                val g = phone.createGroup("Weekend", setOf(petra), mls = true, direct = true)
                fun posts() = phone.view().chats.first { it.id == g }.topic(MAIN).posts
                remote.waitFor(phone) { posts().any { it.text == "How about Friday?" } }
                val data = ByteArray(600000) { (it % 223).toByte() }
                phone.attach(g, MAIN, "plan.bin", "application/octet-stream", data)
                remote.waitFor(phone) { posts().any { it.text == "copy.bin" } }
                assertContentEquals(data, phone.download(g, MAIN, posts().last().id))
                phone.send(g, MAIN, "Confirmed")
                assertEquals("complete", remote.next(phone))
            }
        }
    }
}
