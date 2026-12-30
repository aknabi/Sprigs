package messaging.client

import kotlin.test.*

/** What docs/CONNECTED.md promises for a send without a connection. */
class OfflineTest {
    private class Store : Vault {
        var value: ByteArray? = null

        override fun load() = value

        override fun save(bytes: ByteArray) {
            value = bytes
        }
    }

    @Test
    fun textsWaitAndFilesDoNot() = TestRelay().use { server ->
        server.ready()
        val ann = Messenger(Store(), server.port).apply { profile("Ann") }
        val store = Store()
        val ben = Messenger(store, server.port).apply { profile("Ben") }
        val chat = pair(ann, ben).second
        fun texts(who: Messenger) =
            who.view().chats.single().topics.flatMap { it.posts }.map { it.text }
        server.stop()
        val all = (1..3).map { "Offline $it" }
        for (text in all) ben.send(chat, MAIN, text)
        assertFails { ben.attach(chat, MAIN, "Voice.m4a", "audio/mp4", ByteArray(500)) }
        // The app was closed meanwhile.
        val again = Messenger(store, server.port)
        assertEquals(all, texts(again))
        server.restart()
        repeat(20) {
            if (texts(ann).size == all.size) return@repeat
            runCatching { again.sync() }
            runCatching { ann.sync() }
            Thread.sleep(200)
        }
        repeat(2) {
            again.sync()
            ann.sync()
        }
        assertEquals(all, texts(ann))
    }
}
