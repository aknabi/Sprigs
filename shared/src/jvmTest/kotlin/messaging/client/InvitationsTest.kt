package messaging.client

import com.google.gson.JsonParser
import kotlin.test.*

class InvitationsTest {
    private class Store : Vault {
        var data: ByteArray? = null

        override fun load() = data

        override fun save(bytes: ByteArray) {
            data = bytes.copyOf()
        }

        val text
            get() = data!!.decodeToString()
    }

    @Test
    fun strictLinks() {
        val quick = "ABCD2345EFGH"
        val long = "ABCDEFGHJKLMNPQRSTUV"
        for (code in listOf(quick, long)) {
            val item = assertNotNull(parseInvitation(inviteLink("https://chat.example.org", code)))
            assertEquals(code to "https://chat.example.org", item.code to item.origin)
            assertEquals(code == long, item.reusable)
            assertEquals("", parseInvitation(prettyCode(code).lowercase())?.origin)
        }
        assertEquals("https://chat.example.org:8443", parseInvitation("https://Chat.Example.org:8443/ui/connect#$long")?.origin)
        assertEquals(quick, parseInvitation(link(quick))?.code)
        for (bad in
            listOf(
                "",
                "ABCD",
                "sprigs://relay/abc/def",
                "sprigs://connect/$long",
                "http://chat.example.org/ui/connect#$long",
                "https://chat.example.org/ui/connect",
                "https://chat.example.org/ui/connect?x=1#$long",
                "https://chat.example.org/ui/connect/#$long",
                "https://user@chat.example.org/ui/connect#$long",
                "https://chat.example.org/other#$long",
                "https://chat.example.org/ui/connect#$long/extra",
                "https://chat.example.org/ui/%63onnect#$long",
                "javascript:$long",
                "x".repeat(401),
            )) assertNull(parseInvitation(bad), bad)
    }

    // Load an inbox written before these fields existed.
    @Test
    fun existingProfileKeepsItsKeys() {
        val store = Store()
        Messenger(store).profile("Alex")
        val raw = JsonParser.parseString(store.text).asJsonObject
        for (field in listOf("invites", "pendingInvite")) raw.remove(field)
        val signing = raw.get("signing").toString()
        store.data = raw.toString().encodeToByteArray()
        val opened = Messenger(store)
        assertEquals("Alex", opened.view().name)
        assertTrue(opened.view().invites.isEmpty() && opened.view().pendingInvite == null)
        opened.setDeviceLock(true)
        assertEquals(signing, JsonParser.parseString(store.text).asJsonObject.get("signing").toString())
    }

    @Test
    fun heldInvitationChangesNothingUntilReviewed() {
        val store = Store()
        val alex = Messenger(store)
        alex.profile("Alex")
        val code = "ABCDEFGHJKLMNPQRSTUV"
        alex.holdInvitation(code, "https://other.example.org")
        val again = Messenger(store)
        val item = assertNotNull(again.view().pendingInvite)
        assertEquals(code to "https://other.example.org", item.code to item.origin)
        assertNull(again.invitationService(item))
        assertTrue(again.view().relays.none { it.origin == "https://other.example.org" })
        // Not registered there. Refuse without contacting or adding the service.
        assertFailsWith<InvalidInvitation> { again.connect(item.code, item.origin) }
        assertTrue(again.view().relays.none { it.origin == "https://other.example.org" })
        assertNotNull(again.view().pendingInvite)
        again.dropInvitation()
        assertNull(Messenger(store).view().pendingInvite)
    }
}

/** Uses the disposable Go relay. */
class InvitationJourneyTest {
    private class Store : Vault {
        var data: ByteArray? = null

        override fun load() = data

        override fun save(bytes: ByteArray) {
            data = bytes.copyOf()
        }

        val text
            get() = data!!.decodeToString()
    }

    private fun person(relay: TestRelay, name: String, store: Vault = Store()) =
        Messenger(store, relay.port, relay.origin).apply {
            profile(name)
            enroll(relay.origin, "open")
        }

    private fun approve(a: Messenger, b: Messenger): String {
        repeat(3) {
            b.sync()
            a.refreshInvitations()
            a.sync()
        }
        val x = a.view().requests.single { it.phase == Phase.VERIFY }
        val y = b.view().requests.single { it.phase == Phase.VERIFY }
        assertEquals(assertNotNull(x.fingerprint), y.fingerprint)
        a.approve(x.id)
        a.sync()
        b.sync()
        assertTrue(b.view().chats.isEmpty(), "one approval is not enough")
        b.approve(y.id)
        repeat(3) {
            b.sync()
            a.sync()
        }
        assertTrue(b.view().chats.any { it.id == y.id })
        return x.id
    }

    @Test
    fun reusableInvitation(): Unit = TestRelay().use { relay ->
        relay.ready()
        val store = Store()
        var alex = person(relay, "Alex", store)
        val hans = person(relay, "Hans")
        val lea = person(relay, "Lea")
        val late = person(relay, "Late")
        alex.createInvitation("Gardeners", 2, 3600)
        val made = alex.view().invites.single()
        assertTrue(made.open && made.code.length == REUSABLE_CODE && made.label == "Gardeners")
        val link = inviteLink(made.origin, made.code)
        assertFailsWith<InvalidInvitation> { alex.connect(link) }
        val first = hans.connect(link)
        assertEquals(first, hans.connect(link), "a repeated request makes one contact")
        lea.connect(made.code)
        assertFailsWith<InvalidInvitation> { late.connect(link) }
        assertTrue(late.view().requests.isEmpty())
        // The creator returns after a restart and finds two separate requests.
        alex = Messenger(store, relay.port, relay.origin)
        hans.sync()
        lea.sync()
        alex.refreshInvitations()
        val requests = alex.view().requests
        assertEquals(listOf<String?>("Gardeners", "Gardeners"), requests.map { it.via })
        alex.refreshInvitations()
        assertEquals(2, alex.view().requests.size)
        assertEquals("used" to 2, alex.view().invites.single().let { it.state to it.used })
        assertEquals("", alex.view().invites.single().code)
        repeat(3) {
            alex.sync()
            hans.sync()
            lea.sync()
        }
        val codes = alex.view().requests.map { assertNotNull(it.fingerprint) }
        assertEquals(2, codes.toSet().size)
        for (r in alex.view().requests) alex.approve(r.id)
        for (p in listOf(hans, lea)) p.approve(p.view().requests.single().id)
        repeat(3) {
            alex.sync()
            hans.sync()
            lea.sync()
        }
        assertEquals(setOf("Hans", "Lea"), alex.view().chats.map { it.name }.toSet())
        alex.send(alex.view().chats.first { it.name == "Hans" }.id, MAIN, "Only for Hans")
        repeat(2) {
            alex.sync()
            hans.sync()
            lea.sync()
        }
        assertEquals("Only for Hans", hans.view().chats.single().topics.single().posts.single().text)
        assertTrue(lea.view().chats.single().topics.single().posts.isEmpty())
        val spool = relay.spool()
        for (secret in listOf("Gardeners", made.code)) assertFalse(spool.contains(secret))
        // A removed contact cannot come back through the same invitation.
        hans.remove(first)
        hans.sync()
        assertFailsWith<InvalidInvitation> { hans.connect(link) }
    }

    @Test
    fun revokedInvitation(): Unit = TestRelay().use { relay ->
        relay.ready()
        val alex = person(relay, "Alex")
        val hans = person(relay, "Hans")
        val id = alex.createInvitation("", 5, 900)
        val code = alex.view().invites.single().code
        hans.connect(code)
        alex.revokeInvitation(id)
        assertEquals("revoked", alex.view().invites.single().state)
        assertFailsWith<InvalidInvitation> { person(relay, "Lea").connect(code) }
        approve(alex, hans)
        repeat(8) { alex.createInvitation("Number $it", 1, 900) }
        assertFailsWith<InviteLimit> { alex.createInvitation("Too many", 1, 900) }
        assertEquals(8, alex.view().invites.count { it.active })
        // Quick invitations still work beside them.
        pair(alex, person(relay, "Mina"))
        Unit
    }

    @Test
    fun privateNotes(): Unit = TestRelay().use { relay ->
        relay.ready()
        val store = Store()
        val alex = person(relay, "Alex", store)
        val hans = person(relay, "Hans")
        val (id, _) = pair(alex, hans)
        val note = "Met at the lake"
        alex.note(id, "  $note ")
        assertEquals(note, alex.view().chats.single().note)
        assertFailsWith<IllegalArgumentException> { alex.note(id, "x".repeat(2001)) }
        alex.send(id, MAIN, "Hello")
        // Look at the queued event before encryption could hide a leak.
        val queue = JsonParser.parseString(store.text).asJsonObject
            .getAsJsonArray("contacts").single().asJsonObject.get("queue").toString()
        assertTrue(queue.contains("Hello") && !queue.contains(note))
        alex.setPin("123456")
        alex.hide(id)
        assertTrue(alex.view().chats.isEmpty())
        assertFalse(store.text.contains(note), "hidden note stored in readable form")
        assertFailsWith<IllegalStateException> { alex.note(id, "guess") }
        assertTrue(alex.unlock("123456"))
        assertEquals(note, alex.view().chats.single().note)
        alex.note(id, "Changed while hidden")
        assertFalse(store.text.contains("Changed while hidden"))
        alex.addAlternate("654321")
        alex.lock()
        assertTrue(alex.unlock("654321"))
        assertTrue(alex.view().chats.isEmpty())
        assertFailsWith<IllegalStateException> { alex.note(id, "decoy") }
        alex.lock()
        val again = Messenger(store, relay.port, relay.origin)
        assertTrue(again.unlock("123456"))
        assertEquals("Changed while hidden", again.view().chats.single().note)
        again.hide(id)
        again.lock()
        assertEquals("Changed while hidden", again.view().chats.single().note)
    }
}
