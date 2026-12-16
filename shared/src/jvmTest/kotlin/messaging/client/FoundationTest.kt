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
            val hans = person("Hans", Storage())
            val joVault = Storage()
            var jo = person("Jo", joVault)
            val h = pair(owner, hans).first
            val j = pair(owner, jo).first
            val g = owner.createGroup("Gardeners", setOf(h, j), mls = true)
            owner.sync()
            for (p in listOf(hans, jo)) {
                p.sync()
                p.join(g)
                repeat(3) {
                    p.sync()
                    owner.sync()
                }
                p.sync()
                assertTrue(p.view().chats.single { it.id == g }.joined)
            }
            hans.sync()
            hans.send(g, MAIN, "Meet at seven 🍊")
            hans.sync()
            jo.sync()
            jo = Messenger(joVault, relay.port)
            fun history(p: Messenger) = p.view().chats.single { it.id == g }.topic(MAIN).posts
            assertEquals("Meet at seven 🍊", history(jo).single().text)
            assertFalse(relay.spool().contains("Meet at seven"))
            assertFails { jo.exportDevice() }
            jo.send(g, MAIN, "Yes")
            jo.sync()
            hans.sync()
            assertEquals("Yes", history(hans).last().text)
            val bytes = ByteArray(640000) { (it % 213).toByte() }
            hans.attach(g, MAIN, "sample.bin", "application/octet-stream", bytes)
            hans.sync()
            jo.sync()
            assertContentEquals(bytes, jo.download(g, MAIN, history(jo).last().id))
            owner.sync()
            hans.send(g, MAIN, "Queued under previous membership")
            owner.expel(g, j)
            owner.sync()
            jo.sync()
            hans.sync()
            assertTrue(jo.view().chats.single { it.id == g }.closed)
            assertTrue(history(hans).last().deliveryUnconfirmed)
            hans.send(g, MAIN, "New membership")
            hans.sync()
            owner.sync()
            assertEquals("New membership", history(owner).last().text)
            assertFalse(history(owner).any { it.text == "Queued under previous membership" })
            assertEquals(2, hans.view().chats.size)
            assertFalse(owner.view().canTransfer)
            owner.setPin("123456")
            owner.hide(g)
            val before = owner.view()
            hans.send(g, MAIN, "Private meeting after work")
            hans.sync()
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

    private fun exchange(program: String, argument: String) {
        TestRelay().use { relay ->
            relay.ready()
            val phone = Messenger(Storage(), relay.port).apply { profile("Pat") }
            val remote =
                ProcessBuilder(program, argument, relay.origin)
                    .redirectError(ProcessBuilder.Redirect.INHERIT)
                    .start()
            try {
                val reader = remote.inputStream.bufferedReader()
                fun waitFor(condition: () -> Boolean) {
                    repeat(200) {
                        if (condition()) return
                        check(remote.isAlive) { "Remote client exited" }
                        phone.sync()
                        Thread.sleep(200)
                    }
                    fail("Timed out waiting for the peer")
                }
                fun next(): String {
                    waitFor { reader.ready() }
                    return reader.readLine()
                }
                val hans = phone.connect(next())
                val fingerprint = next()
                phone.sync()
                assertEquals(fingerprint, phone.view().requests.single().fingerprint)
                phone.approve(hans)
                remote.outputStream.write("accept\n".encodeToByteArray())
                remote.outputStream.flush()
                assertEquals("ready", next())
                phone.sync()
                val g = phone.createGroup("Weekend", setOf(hans), mls = true, direct = true)
                fun posts() = phone.view().chats.first { it.id == g }.topic(MAIN).posts
                waitFor { posts().any { it.text == "How about Friday?" } }
                val data = ByteArray(600000) { (it % 223).toByte() }
                phone.attach(g, MAIN, "plan.bin", "application/octet-stream", data)
                waitFor { posts().any { it.text == "copy.bin" } }
                assertContentEquals(data, phone.download(g, MAIN, posts().last().id))
                phone.send(g, MAIN, "Confirmed")
                assertEquals("complete", next())
            } finally {
                remote.destroyForcibly()
            }
        }
    }
}
