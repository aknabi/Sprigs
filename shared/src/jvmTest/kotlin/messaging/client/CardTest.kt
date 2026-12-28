package messaging.client

import com.google.gson.JsonParser
import kotlin.test.*

class CardTest {
    private val photo by lazy {
        JsonParser.parseString(checkNotNull(javaClass.getResource("/cards.json")).readText())
            .asJsonObject
            .getAsJsonArray("cases")
            .first { it.asJsonObject.get("note").asString == "a small photo" }
            .asJsonObject
            .let { checkNotNull(Card.read(it.get("body").asString, 1)).photo }
    }

    private class Store : Vault {
        var value: ByteArray? = null

        override fun load() = value

        override fun save(bytes: ByteArray) {
            value = bytes
        }
    }

    /** The same cards as in the browser and Swift tests. */
    @Test
    fun onlySmallAndCompleteCardsAreRead() {
        val file =
            JsonParser.parseString(
                    checkNotNull(javaClass.getResource("/cards.json")).readText()
                )
                .asJsonObject
        for (item in file.getAsJsonArray("cases").map { it.asJsonObject })
            assertEquals(
                item.get("ok").asBoolean,
                Card.read(item.get("body").asString, 1) != null,
                item.get("note").asString,
            )
        for (item in file.getAsJsonArray("same").map { it.asJsonArray })
            assertEquals(
                item[2].asBoolean,
                Card.same(item[0].asString, item[1].asString),
                item.toString(),
            )
    }

    @Test
    fun aCardGoesOnlyToChosenPeopleAndShowsAfterTheyAgree() = TestRelay().use { server ->
        server.ready()
        val store = Store()
        fun person(name: String) = Messenger(Store(), server.port).apply { profile(name) }
        val ann = person("Ann")
        val ben = Messenger(store, server.port).apply { profile("Ben") }
        val cy = person("Cy")
        fun syncAll() = repeat(3) { ann.sync(); ben.sync(); cy.sync() }
        val (toBen, fromAnn) = pair(ann, ben)
        val (toCy, _) = pair(ann, cy)
        fun Messenger.chat(id: String) = view().chats.single { it.id == id }
        val key = ben.chat(fromAnn).safety
        fun card() = ann.view().let { Card(it.name, it.photo) }
        fun set(name: String, photo: String) = assertTrue(ann.setIdentity(name, photo, card()))
        fun share() = assertTrue(ann.shareCard(setOf(toBen), card()))

        set("Annika", photo)
        syncAll()
        assertNull(ben.chat(fromAnn).offered, "saving tells nobody")
        assertFalse(ann.shareCard(emptySet(), card()))
        assertFalse(ann.shareCard(setOf(toBen, "someone else"), card()))
        assertFalse(ann.shareCard(setOf(toBen), Card("Ann")), "not what was shown")
        assertFalse(ann.setIdentity("Older", "", Card("Ann")), "an editor from before")
        assertEquals("Annika", ann.view().name)
        assertNull(ann.chat(toBen).told)
        share()
        assertTrue(ann.chat(toBen).told!!.waits)
        syncAll()
        assertFalse(ann.chat(toBen).told!!.waits)
        assertNull(cy.view().chats.single().offered)
        assertEquals("Annika", ann.chat(toBen).told?.name)
        assertNull(ann.chat(toCy).told)

        val card = checkNotNull(ben.chat(fromAnn).offered)
        assertEquals("Ann", ben.chat(fromAnn).name)
        assertEquals(1, ben.view().pending().cards.size)
        // A newer one arrives while the older one is still on the screen.
        set("Anni", photo)
        share()
        syncAll()
        for (use in listOf(true, false)) assertFalse(ben.answerCard(fromAnn, card, use))
        assertEquals("Ann", ben.chat(fromAnn).name, "only the card that was seen can be answered")
        assertEquals("Anni", ben.chat(fromAnn).offered?.name)
        assertTrue(ben.answerCard(fromAnn, ben.chat(fromAnn).offered!!, true))
        ben.chat(fromAnn).let {
            assertEquals("Anni" to photo, it.name to it.photo)
            assertNull(it.offered)
        }
        assertEquals(key, ben.chat(fromAnn).safety)
        assertEquals(
            listOf(NameChange.CONTACT_PHOTO, NameChange.CONTACT),
            ben.view().history.map { it.second.kind },
        )
        assertEquals(
            listOf(NameChange.CONTACT_PHOTO, NameChange.CONTACT),
            ben.chat(fromAnn).acceptedHistory.map { it.kind },
        )
        ben.clearNames()
        assertTrue(ben.view().history.isEmpty())
        assertTrue(ben.chat(fromAnn).acceptedHistory.isEmpty())
        // Going back ends an offer that waits.
        set("Someone", "")
        share()
        syncAll()
        assertNotNull(ben.chat(fromAnn).offered)
        set("Anni", photo)
        share()
        syncAll()
        assertNull(ben.chat(fromAnn).offered)

        // A hidden contact. Its photo, history and new cards are sealed, also when they come late.
        ben.setPin("389901")
        ben.hide(fromAnn, null)
        assertTrue(ben.unlock("389901"))
        ben.lock()
        set("Second-Name", "")
        share()
        syncAll()
        val raw = store.value!!.decodeToString()
        for (word in listOf(photo, "Second-Name")) assertFalse(raw.contains(word))
        assertEquals(0, ben.view().pending().todo)
        assertTrue(ben.view().chats.isEmpty() && ben.view().history.isEmpty())
        assertFalse(ben.answerCard(fromAnn, Card(), true))
        assertTrue(ben.unlock("389901"))
        val hidden = ben.chat(fromAnn)
        assertEquals(photo, hidden.photo)
        assertTrue(ben.answerCard(fromAnn, hidden.offered!!, true))
        assertEquals("Second-Name", ben.chat(fromAnn).name)
        assertTrue(ben.chat(fromAnn).acceptedHistory.isEmpty())
        ben.lock()
        assertTrue(ben.view().history.isEmpty(), "a hidden contact's change stays in its inbox")
        // Sent again unchanged while locked. Its reader isn't asked about nothing.
        share()
        syncAll()
        assertTrue(ben.unlock("389901"))
        assertNull(ben.chat(fromAnn).offered)
    }

    /** Earlier releases sign and send a changed name to every contact, also to hidden ones. */
    @Test
    fun aSignedNameIsSaidOnceAndALaterOneWaits() = TestRelay().use { server ->
        server.ready()
        val store = Store()
        val ann = Messenger(store, server.port).apply { profile("Ann") }
        val ben = Messenger(Store(), server.port).apply { profile("Ben") }
        val (toBen, fromAnn) = pair(ann, ben)
        fun syncAll() = repeat(3) { ann.sync(); ben.sync() }
        fun chat() = ben.view().chats.single { it.id == fromAnn }
        assertTrue(ann.setIdentity("Annika", "", Card("Ann")))
        syncAll()
        assertNull(chat().offered, "nobody was chosen")
        // As an earlier release would leave it: nothing said yet, so the present name is signed.
        val saved = json.fromJson(store.value!!.decodeToString(), Account::class.java)
        saved.contacts.single { it.id == toBen }.let { it.state = it.state!!.copy(sentName = null) }
        val older = Messenger(Store().apply { save(json.toJson(saved).encodeToByteArray()) }, server.port)
        repeat(3) { older.sync(); ben.sync() }
        assertEquals("Ann", chat().name)
        val card = checkNotNull(chat().offered)
        assertTrue(card.nameOnly && card.name == "Annika")
        ben.sync()
        assertEquals(card.id, chat().offered?.id, "the same name is asked about once")
        assertTrue(ben.answerCard(fromAnn, card, true))
        ben.sync()
        assertEquals("Annika", chat().name)
        assertNull(chat().offered)
    }

    @Test
    fun aNewNameReachesNobodyItWasNotSentTo() = TestRelay().use { server ->
        server.ready()
        val store = Store()
        val ann = Messenger(store, server.port).apply { profile("Ann") }
        val ben = Messenger(Store(), server.port).apply { profile("Ben") }
        val cy = Messenger(Store(), server.port).apply { profile("Cy") }
        val (toBen, _) = pair(ann, ben)
        val (toCy, _) = pair(ann, cy)
        fun syncAll() = repeat(3) { ann.sync(); ben.sync(); cy.sync() }
        val group = ann.createGroup("Old group", setOf(toBen, toCy), mls = false)
        syncAll()
        ben.join(group)
        cy.join(group)
        syncAll()
        assertTrue(ann.setIdentity("Annika", "", Card("Ann")))
        assertTrue(ann.shareCard(setOf(toBen), Card("Annika")))
        assertTrue(ann.setIdentity("Secret-name", "", Card("Annika")))
        ann.send(toBen, MAIN, "Hi")
        ann.send(toCy, MAIN, "Hi")
        ann.send(group, MAIN, "Hi all")
        ann.expel(group, toBen)
        val next = ann.createGroup("One", setOf(toCy), mls = false)
        val saved = json.fromJson(store.value!!.decodeToString(), Account::class.java)
        val queues = saved.contacts.associate { it.id to json.toJson(it.queue) }
        assertTrue(queues.values.none { it.contains("Secret-name") })
        assertTrue(queues[toBen]!!.contains("Annika") && !queues[toCy]!!.contains("Annika"))
        assertEquals("Ann", saved.nameIn(saved.chats.single { it.id == next }))
        assertEquals("Secret-name", ann.nameFor(setOf(toBen, toCy)))
        // What the screen says is what goes out, in every chat.
        val shown = ann.view().chats.associate { it.id to it.knows }
        assertEquals(mapOf(toBen to "Annika", toCy to "Ann", group to "Ann", next to "Ann"), shown)
        syncAll()
        assertTrue(cy.view().chats.none { json.toJson(it).contains("Secret-name") })
        val late = Messenger(Store(), server.port).apply { profile("Dee") }
        val (_, fromAnn) = pair(ann, late)
        assertEquals("Secret-name", late.view().chats.single { it.id == fromAnn }.name)
    }

    @Test
    fun storageAndClearingStayInsideOneInbox() = TestRelay().use { server ->
        server.ready()
        val store = Store()
        val ann = Messenger(store, server.port).apply { profile("Ann") }
        val ben = Messenger(Store(), server.port).apply { profile("Ben") }
        val (toBen, fromAnn) = pair(ann, ben)
        fun syncAll() = repeat(2) { ben.sync(); ann.sync() }
        fun posts() = ann.view().chats.single().topics.flatMap { it.posts }.map { it.id }.toSet()
        val branch = ben.send(fromAnn, MAIN, "Secret words", "Secret branch")
        ben.send(fromAnn, MAIN, "Open words")
        syncAll()
        ann.setPin("389901")
        ann.hide(toBen, branch)
        val seen = posts()
        assertEquals(1, ann.storage().chats.single().messages)
        ben.send(fromAnn, MAIN, "Newer")
        syncAll()
        assertFalse(ann.clearChat(toBen, seen), "it would delete one that nobody saw")
        assertEquals(2, posts().size)
        assertTrue(ann.clearChat(toBen, posts()))
        assertTrue(posts().isEmpty())
        assertFalse(store.value!!.decodeToString().contains("Open words"))
        // The hidden topic is neither deleted nor mentioned.
        assertEquals(0, ann.storage().chats.single().messages)
        assertTrue(ann.unlock("389901"))
        assertEquals(listOf("Secret words"), ann.view().chats.single().topics.flatMap { it.posts }.map { it.text })
        ann.lock()
        ben.send(fromAnn, MAIN, "Still connected")
        syncAll()
        assertEquals(1, posts().size)
    }
}
