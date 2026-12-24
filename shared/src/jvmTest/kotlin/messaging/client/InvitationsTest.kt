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

    /** The same examples as in the browser and Swift tests. */
    @Test
    fun linksAreReadAsWritten() {
        val examples = checkNotNull(javaClass.getResource("/invitation-links.json")).readText()
        for (row in com.google.gson.JsonParser.parseString(examples).asJsonArray) {
            val (text, code, origin) =
                listOf("text", "code", "origin").map { row.asJsonObject.get(it).asString }
            val found = parseInvitation(text)
            assertEquals(code, found?.code.orEmpty(), text)
            assertEquals(origin, found?.origin.orEmpty().removeSuffix(":443"), text)
        }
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
        for (field in listOf("invites", "pendingInvites")) raw.remove(field)
        val signing = raw.get("signing").toString()
        store.data = raw.toString().encodeToByteArray()
        val opened = Messenger(store)
        assertEquals("Alex", opened.view().name)
        assertTrue(opened.view().invites.isEmpty() && opened.view().pendingInvites.isEmpty())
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
        alex.holdInvitation("ABCD2345EFGH", "")
        alex.holdInvitation(code, "https://other.example.org")
        val again = Messenger(store)
        assertEquals(listOf(code, "ABCD2345EFGH"), again.view().pendingInvites.map { it.code })
        val item = again.view().pendingInvites.first()
        assertEquals(code to "https://other.example.org", item.code to item.origin)
        assertNull(again.invitationService(item))
        assertTrue(again.view().relays.none { it.origin == "https://other.example.org" })
        // Not registered there. Refuse without contacting or adding the service.
        assertFailsWith<InvalidInvitation> { again.connect(item.code, item.origin) }
        assertTrue(again.view().relays.none { it.origin == "https://other.example.org" })
        assertEquals(2, again.view().pendingInvites.size)
        again.dropInvitation(code, item.origin)
        assertEquals("ABCD2345EFGH", Messenger(store).view().pendingInvites.single().code)
        for (n in 2..8) again.holdInvitation("ABCD2345EFG$n", "")
        assertFailsWith<InviteLimit> { again.holdInvitation("ABCD2345EFGZ", "") }
        assertEquals(8, again.view().pendingInvites.size)
        // An opened link can arrive before the profile has a name.
        val fresh = Store()
        Messenger(fresh).holdInvitation(code, "")
        val named = Messenger(fresh)
        named.profile("Lea")
        assertEquals(code, named.view().pendingInvites.single().code)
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

    /** Two Kotlin people meet one other client. Each side creates one invitation and uses one. */
    private fun across(program: List<String>) = TestRelay().use { relay ->
        relay.ready()
        val alex = person(relay, "Alex")
        val lea = person(relay, "Lea")
        val people = listOf(alex, lea)
        val process =
            ProcessBuilder(program + relay.origin)
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start()
        try {
            val read = process.inputStream.bufferedReader()
            val write = process.outputStream.bufferedWriter()
            fun say(line: String) {
                write.write(line)
                write.newLine()
                write.flush()
            }
            fun until(step: String, done: () -> Boolean) {
                repeat(150) {
                    if (done()) return
                    alex.refreshInvitations()
                    people.forEach { it.sync() }
                    Thread.sleep(100)
                }
                error("Timed out: $step")
            }
            val theirs = read.peerLine("invitation")
            assertTrue(assertNotNull(parseInvitation(theirs)).reusable)
            lea.connect(theirs)
            alex.createInvitation("Never leaves Kotlin", 2, 3600)
            say(alex.view().invites.single().let { inviteLink(it.origin, it.code) })
            assertEquals("asked", read.peerLine("request"))
            until("codes") { people.all { p -> p.view().requests.any { it.phase == Phase.VERIFY } } }
            val requests = people.map { it.view().requests.single() }
            assertEquals(setOf("Hans"), requests.map { it.name }.toSet())
            assertEquals(
                requests.map { it.fingerprint!! }.sorted().joinToString("|"),
                read.peerLine("codes"),
            )
            say("accept")
            for (p in people) p.approve(p.view().requests.single().id)
            until("ready") { people.all { it.view().chats.size == 1 } }
            assertEquals("sent", read.peerLine("sent"))
            for (p in people) {
                val id = p.view().chats.single().id
                p.note(id, "Never leaves Kotlin")
                p.send(id, MAIN, "From Kotlin")
                // The other message may already be here, so the wait below might not sync at all.
                p.sync()
            }
            until("messages") {
                people.all { p -> p.view().chats.single().topics.single().posts.any { !it.mine } }
            }
            assertEquals("complete", read.peerLine("complete"))
            assertFalse(relay.spool().contains("Never leaves"))
        } finally {
            process.stopPeer()
        }
    }

    @Test
    fun invitationsWithApple() =
        across(listOf(checkNotNull(System.getenv("SPRIGS_SWIFT_PEER")), "contacts"))

    @Test
    fun invitationsWithBrowser() {
        val scripts = java.io.File(checkNotNull(System.getenv("SPRIGS_HANDLE_BROWSER"))).parentFile
        across(listOf("node", scripts.resolve("native-invites.cjs").path))
    }

    /** The last path segment of a refused link must never reach the default service. */
    @Test
    fun onlyStrictInvitationsConnect(): Unit = TestRelay().use { relay ->
        relay.ready()
        val store = Store()
        val alex = person(relay, "Alex")
        val hans = person(relay, "Hans", store)
        alex.createInvitation("", 5, 900)
        val long = alex.view().invites.single().code
        val quick = alex.invite().let { x -> alex.view().requests.single { it.id == x }.invite!! }
        val other = "https://other.example.org"
        for (code in listOf(quick, long)) {
            for (bad in
                listOf(
                    "$other/ui/connect#$code",
                    "$other/ui/connect/$code",
                    "${relay.origin}/ui/connect/$code",
                    "${relay.origin}/ui/connect?next=/$code",
                    "${relay.origin}/ui/#$code",
                    "https://evil.example/$code",
                    "sprigs://relay/$code",
                    "sprigs://relay/${encode(relay.origin.encodeToByteArray())}/$code",
                    "sprigs://other/$code",
                    "sprigs://connect/extra/$code",
                    "/$code",
                )) assertFailsWith<InvalidInvitation>(bad) { hans.connect(bad) }
            assertFailsWith<InvalidInvitation> {
                hans.connect(inviteLink(relay.origin, code), other)
            }
            assertFailsWith<InvalidInvitation> { hans.connect(code, other) }
        }
        // An enrollment ticket is 43 characters and belongs to another step.
        assertFailsWith<InvalidInvitation> { hans.connect(encode(random(32))) }
        assertTrue(hans.view().requests.isEmpty() && hans.view().relays.size == 1)
        assertEquals(0, alex.apply { refreshInvitations() }.view().invites.single().used)
        // The same characters may be waiting for two services.
        hans.holdInvitation(long, other)
        hans.holdInvitation(long, relay.origin)
        assertEquals(2, hans.view().pendingInvites.size)
        hans.connect(inviteLink(relay.origin, long))
        assertEquals(listOf(other), hans.view().pendingInvites.map { it.origin })
        val pending = hans.view().requests.single().id
        hans.remove(pending)
        hans.connect("sprigs://connect/${prettyCode(quick)}")
        assertEquals(1, hans.view().requests.size)
        assertEquals(other, Messenger(store, relay.port, relay.origin).view().pendingInvites.single().origin)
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
        // Erasing a profile first withdraws both kinds, or says what is left.
        val quick = alex.invite().let { x -> alex.view().requests.single { it.id == x }.invite!! }
        val open = alex.view().invites.first { it.open }.code
        relay.stop()
        assertEquals(9, alex.withdrawInvitations().size)
        // An older release answers 404 here. Its next update would accept the codes again.
        val older = com.sun.net.httpserver.HttpServer.create(
            java.net.InetSocketAddress("127.0.0.1", relay.port), 0
        )
        older.createContext("/") {
            it.sendResponseHeaders(404, -1)
            it.close()
        }
        older.start()
        try {
            assertTrue(alex.withdrawInvitations().size >= 8)
        } finally {
            older.stop(0)
        }
        relay.restart()
        assertTrue(alex.withdrawInvitations().isEmpty())
        val guest = person(relay, "Guest")
        for (used in listOf(quick, open)) assertFailsWith<InvalidInvitation> { guest.connect(used) }
        Unit
    }

    @Test
    fun onlyAnUntouchedSetupIsVacant(): Unit = TestRelay().use { relay ->
        relay.ready()
        val store = Store()
        fun open() = Messenger(store, relay.port)
        assertTrue(open().vacant)
        open().holdInvitation("ABCDEFGHJKLMNPQRSTUV", "")
        assertFalse(open().vacant)
        open().dropInvitation("ABCDEFGHJKLMNPQRSTUV", "")
        assertTrue(open().vacant)
        open().profile("Alex")
        assertFalse(open().vacant)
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
