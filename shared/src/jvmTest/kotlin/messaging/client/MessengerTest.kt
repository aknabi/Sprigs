package messaging.client

import kotlin.test.*

class MessengerTest {
    private class Memory : Vault {
        var data: ByteArray? = null
        var fail = false

        override fun load() = data

        override fun save(bytes: ByteArray) {
            check(!fail)
            data = bytes
        }
    }

    @Test
    fun configuredRelayOnlySeedsNewProfiles() {
        val vault = Memory()
        val first = Messenger(vault, defaultRelay = "https://relay.example.test/")
        first.profile("Alex")
        val saved = first.view().relays.single()
        assertTrue(saved.selected)
        assertEquals("https://relay.example.test", saved.origin)
        val next = Messenger(vault, defaultRelay = "https://second.example.test")
        assertEquals(saved.origin, next.view().relays.single().origin)
        assertEquals(saved.device, next.view().relays.single().device)
        assertFails { Messenger(Memory(), defaultRelay = "http://insecure.example.test") }
    }

    @Test
    fun approvalUsesTheSavedDeviceCodeWithoutGivingAwayTheChatName() {
        TestRelay("manual").use { server ->
            server.ready()
            val vault = Memory()
            val client = Messenger(vault, defaultRelay = server.origin)
            client.profile("HiddenDisplayName")
            assertEquals("pending", client.enroll(server.origin, "manual").status)
            val device = client.view().relays.single().device
            assertTrue(device.matches(Regex("[a-f0-9]{64}")))
            val status = server.admin("""{"action":"status"}""")
            assertContains(status, device)
            assertFalse(status.contains("HiddenDisplayName"))
            val reopened = Messenger(vault)
            assertEquals("pending", reopened.enroll(server.origin, "resume").status)
            assertEquals(device, reopened.view().relays.single().device)
            server.admin("""{"action":"approve","id":"$device","previousLabel":"","label":"Tablet"}""")
            assertEquals("active", reopened.enroll(server.origin, "resume").status)
            assertEquals("HiddenDisplayName", reopened.view().name)
            assertContains(server.admin("""{"action":"status"}"""), "Tablet")
        }
    }

    @Test
    fun signedIdentityAndRecovery() {
        val key = SigningKey.generate()
        val card = key.card("a", "slot", "Petra")
        assertEquals(key.pub to "Petra", checkCard(card, "a", "slot"))
        assertFails { checkCard(card, "b", "slot") }
        assertFails { checkCard(card, "a", "wrong") }
        assertFails {
            checkCard(
                card.substringBeforeLast(".") + "." + encode("Jo".encodeToByteArray()),
                "a",
                "slot",
            )
        }
        val original = Messenger(Memory())
        original.profile("Petra")
        val backup = original.exportDevice()
        val fresh = Messenger(Memory())
        assertFails { fresh.restoreDevice(backup.file, encode(random(32))) }
        assertFails {
            fresh.restoreDevice(backup.file.apply { this[lastIndex]++ }, backup.recovery)
        }
        backup.file[backup.file.lastIndex]--
        fresh.restoreDevice(backup.file, backup.recovery)
        assertEquals(original.identity, fresh.identity)
        assertFails { fresh.restoreDevice(backup.file, backup.recovery) }
        original.setPin("123456")
        assertFails { original.exportDevice() }
        assertFails { original.exportProtectedDevice("456781") }
    }

    @Test
    fun profilePinsAndReopen() {
        val store = Memory()
        val account = Messenger(store)
        assertTrue(account.view().chats.isEmpty())
        assertFails { account.profile("   ") }
        account.profile("Alex")
        account.setPin("123456")
        assertFalse(account.unlock("123457"))
        assertTrue(account.unlock("123456"))
        account.addAlternate("345678")
        account.addAlternate("345678")
        account.addAlternate("654321")
        val next = Messenger(store)
        assertEquals("Alex", next.view().name)
        assertEquals(Access.NORMAL, next.view().access)
        assertTrue(next.unlock("654321"))
        assertEquals(Access.EMPTY, next.view().access)
        assertTrue(next.view().chats.isEmpty())
        next.addAlternate("123453")
        next.lock()
        assertTrue(next.unlock("123453"))
        assertEquals(Access.EMPTY, next.view().access)
        next.lock()
        assertTrue(next.unlock("345678"))
    }

    @Test
    fun appleConnectedModel() {
        fun runModel(method: String, command: String, success: String) {
            val executable = checkNotNull(System.getenv("SPRIGS_SWIFT_PEER"))
            TestRelay(method).use { server ->
                server.ready()
                val test =
                    ProcessBuilder(executable, command, server.origin)
                        .redirectErrorStream(true)
                        .start()
                try {
                    // Read along, so a journey that stands still tells how far it came.
                    val begun = System.nanoTime()
                    val said = StringBuffer()
                    val reading =
                        kotlin.concurrent.thread {
                            runCatching {
                                test.inputStream.bufferedReader().forEachLine {
                                    val at = (System.nanoTime() - begun) / 1_000_000_000
                                    said.append(at).append(" s ").append(it).append('\n')
                                }
                            }
                        }
                    val ended = test.waitFor(150, java.util.concurrent.TimeUnit.SECONDS)
                    if (ended) reading.join(5000)
                    val output = said.toString()
                    assertTrue(ended, output)
                    assertEquals(0, test.exitValue(), output)
                    assertTrue(output.contains(success), output)
                    println(output.trim())
                } finally {
                    test.stopPeer()
                }
            }
        }
        runModel("open", "journey", "PASS Swift connected model")
        runModel("manual", "pending", "PASS Swift registration preserves pending key")
    }

    @Test
    fun managedSwift() {
        val executable = checkNotNull(System.getenv("SPRIGS_SWIFT_PEER"))
        TestRelay().use { server ->
            server.ready()
            val port = server.port
            val peer = ProcessBuilder(executable, "managed", "http://127.0.0.1:$port").start()
            try {
                val read = peer.inputStream.bufferedReader()
                val write = peer.outputStream.bufferedWriter()
                fun step(action: String): List<String> {
                    write.write(action)
                    write.newLine()
                    write.flush()
                    return read.peerLine(action).also { check(it != "failed") }.split("|")
                }
                val mobile = Messenger(Memory(), port)
                mobile.profile("Mina")
                val request = mobile.connect(read.peerLine("invitation"))
                mobile.sync()
                val apple = step("sync")
                mobile.sync()
                assertEquals("Mina", apple[1])
                assertEquals(mobile.view().requests.single().fingerprint, apple[0])
                mobile.approve(request)
                step("approve")
                mobile.sync()
                assertEquals("yes", step("sync")[2])
                assertEquals("0", step("invalid-topics")[3])
                step("send")
                mobile.sync()
                val topic = mobile.view().chats.single().preferred()
                assertEquals("Drinks", topic.title)
                assertEquals("Thursday at seven?", topic.posts.single().text)
                step("restart")
                mobile.send(request, topic.id, "Yes, Thursday 🍹")
                mobile.sync()
                val response = step("sync")
                assertEquals("2", response[3])
                assertEquals("Yes, Thursday 🍹", response.last())
                assertEquals(response, step("restart"))
                mobile.attach(
                    request,
                    topic.id,
                    "android.bin",
                    "application/octet-stream",
                    "From Android".encodeToByteArray(),
                )
                mobile.sync()
                assertEquals("android.bin", step("sync").last())
                assertEquals("android.bin", step("restart").last())
                assertEquals("apple.bin", step("media").last())
                mobile.sync()
                val posts = mobile.view().chats.single().topic(topic.id).posts
                assertEquals(posts[2].id, posts.last().replyTo)
                assertEquals(
                    "From Apple",
                    mobile.download(request, topic.id, posts.last().id).decodeToString(),
                )
                mobile.manage(request, topic.id, posts[2].id, "recall")
                mobile.sync()
                step("sync")
                val picnic = mobile.createGroup("Picnic", setOf(request), mls = false)
                mobile.sync()
                step("sync")
                step("join-group")
                mobile.sync()
                val food = mobile.send(picnic, MAIN, "See you on Sunday?", "Food")
                mobile.sync()
                step("sync")
                step("group-reply")
                mobile.sync()
                val discussion = mobile.view().chats.single { it.id == picnic }.topic(food).posts
                assertEquals("Yes!", discussion.last().text)
                assertEquals(discussion.first().id, discussion.last().replyTo)
                println(
                    "PASS Swift to Kotlin managed relay, signed identity, safety code, encrypted topic, reply and two restarts"
                )
            } finally {
                peer.stopPeer()
            }
        }
    }

    @Test
    fun threeInstallations() {
        TestRelay("open,trusted").use { server ->
            server.ready()
            val port = server.port
            val asave = Memory()
            val bsave = Memory()
            var a = Messenger(asave, port)
            var b = Messenger(bsave, port)
            val csave = Memory()
            var c = Messenger(csave, port)
            a.profile("Alex")
            b.profile("Petra")
            c.profile("Mina")
            val cancelled = a.invite()
            val oldCode = a.view().requests.single().invite!!
            a.remove(cancelled)
            a.sync()
            assertFailsWith<InvalidInvitation> { b.connect(oldCode) }
            fun pair(other: Messenger): Pair<String, String> {
                val x = a.invite()
                val code = a.view().requests.first { it.id == x }.invite!!
                assertFails { a.connect(code) }
                val y = other.connect(link(code))
                assertFails { other.connect(code) }
                assertFails { a.approve(x) }
                repeat(3) {
                    a.sync()
                    other.sync()
                }
                val aReq = a.view().requests.first { it.id == x }
                val bReq = other.view().requests.first { it.id == y }
                assertNotNull(aReq.fingerprint)
                assertEquals(aReq.fingerprint, bReq.fingerprint)
                a.approve(x)
                a.sync()
                other.sync()
                assertFalse(other.view().chats.any { it.id == y })
                assertFails { other.send(y, MAIN, "Unauthorized") }
                other.approve(y)
                other.sync()
                a.sync()
                assertTrue(a.view().chats.any { it.id == x })
                return x to y
            }
            val (petra, alex) = pair(b)
            val home = server.origin
            TestRelay("open,trusted").use { second ->
                second.ready()
                val secondOrigin = second.origin
                assertEquals("active", a.enroll(secondOrigin, "open").status)
                a.sponsor(petra, secondOrigin)
                a.sync()
                b.sync()
                val ticket =
                    b.view().chats.single().topic(MAIN).posts.last().text.substringAfterLast('/')
                assertFails { c.enroll(secondOrigin, "trusted", ticket) }
                assertEquals("active", b.enroll(secondOrigin, "trusted", ticket).status)
                assertEquals(2, b.view().relays.map { it.device }.distinct().size)
                b.selectRelay(secondOrigin)
                b.read(alex, MAIN)
                a.selectRelay(secondOrigin)
                val invited = a.invite()
                val privateCode = a.view().requests.single().invite!!
                c.selectRelay(home)
                assertFails { c.connect(privateCode) }
                a.remove(invited)
                a.sync()
            }
            // Stopping the new default does not interrupt an existing connection on the original
            // relay.
            a.selectRelay(home)
            b.selectRelay(home)
            a.draft(petra, MAIN, "An unfinished reply")
            val t = a.send(petra, MAIN, "Meet by the canal?", "Next week")
            a = Messenger(asave, port)
            assertEquals("An unfinished reply", a.view().chats.single().preferred().draft)
            a.sync()
            bsave.fail = true
            assertFailsWith<VaultFailure> { b.sync() }
            bsave.fail = false
            b = Messenger(bsave, port)
            b.sync()
            b.sync()
            assertEquals(1, b.view().chats.single().unread)
            assertEquals(
                "Meet by the canal?",
                b.view().chats.single().preferred().posts.single().text,
            )
            val original = b.view().chats.single().topic(t).posts.single().id
            b.read(alex, t, "missing")
            assertEquals(1, b.view().chats.single().unread)
            b.read(alex, t, original)
            assertEquals(0, b.view().chats.single().unread)
            b.reply(alex, t, original)
            b.send(alex, t, "Thursday 🥤")
            val before = a.view()
            b.sync()
            a.sync()
            assertEquals(petra to t, a.view().newAlertSince(before, petra, MAIN))
            a.mute(petra, t)
            assertNull(a.view().newAlertSince(before, petra, MAIN))
            a.mute(petra, t)
            val discussion = a.view().chats.single().topic(t)
            assertEquals(original, discussion.quoted(discussion.posts.last().replyTo)?.id)
            val post = discussion.posts.first()
            a.manage(petra, t, post.id, "move", MAIN)
            a.sync()
            b.sync()
            assertNull(b.view().chats.single().topic(t).quoted(original))
            assertEquals(post.id, b.view().chats.single().topic(MAIN).posts.last().id)
            a.manage(petra, MAIN, post.id, "recall")
            a.sync()
            b.sync()
            assertTrue(b.view().chats.single().topic(MAIN).posts.last().recalled)
            a.setPin("123456")
            a.hide(petra, t)
            val visible = a.view()
            b.send(alex, t, "Invisible")
            b.sync()
            a.sync()
            assertNull(a.view().newAlertSince(visible, petra, MAIN))
            assertEquals(0, a.view().chats.single().unread)
            assertFalse(a.view().chats.single().topics.any { it.id == t })
            assertTrue(a.unlock("123456"))
            assertEquals("Invisible", a.view().chats.single().topic(t).posts.last().text)
            a.addAlternate("459612")
            a = Messenger(asave, port)
            assertTrue(a.unlock("459612"))
            assertTrue(a.view().chats.isEmpty())
            a.lock()
            assertTrue(a.unlock("123456"))
            assertEquals("Invisible", a.view().chats.single().topic(t).posts.last().text)
            a.hide(petra, t)
            a.lock()
            val (mina, phone) = pair(c)
            // Treat the third installation as a browser and speak the real wire events.
            fun fromBrowser(event: Event) {
                val data = json.fromJson(csave.data!!.decodeToString(), Account::class.java)
                data.contacts.first { it.id == phone }.queue.add(event)
                csave.save(json.toJson(data).encodeToByteArray())
                c = Messenger(csave, port)
                c.sync()
                a.sync()
            }
            fun queued() =
                json
                    .fromJson(asave.data!!.decodeToString(), Account::class.java)
                    .contacts
                    .first { it.id == mina }
                    .queue
            val code = "ABCD2345EFGJ"
            fromBrowser(Event("linkOffer", body = code))
            assertTrue(a.view().chats.first { it.id == mina }.canLink)
            assertFails { a.linkTopic(mina, petra, t, "ABCD2345EFGK") }
            a.linkTopic(mina, petra, t, code)
            val start = queued().single()
            assertEquals("linkStart", start.type)
            assertEquals("Next week", start.body)
            val scope = start.topic
            a = Messenger(asave, port)
            assertFalse(a.view().chats.first { it.id == mina }.canLink)
            assertTrue(a.view().chats.first { it.id == mina }.linkedLabel.contains("Petra"))
            a.send(petra, MAIN, "Private main")
            assertEquals(1, queued().size)
            a.send(petra, t, "Future only")
            assertEquals("Future only", queued().last().body)
            a.sync()
            c.sync()
            fromBrowser(Event("linkSend", topic = id(), id = id(), body = "Wrong scope"))
            assertTrue(
                a.view()
                    .chats
                    .first { it.id == petra }
                    .topic(t)
                    .posts
                    .none { it.text == "Wrong scope" }
            )
            val linked = Event("linkSend", topic = scope, id = id(), body = "Browser reply")
            fromBrowser(linked)
            fromBrowser(linked)
            a.sync()
            b.sync()
            assertEquals(
                1,
                b.view()
                    .chats
                    .first { it.id == alex }
                    .topic(t)
                    .posts
                    .count { it.text == "Browser reply" },
            )
            a.send(petra, t, "Pending before hide")
            a.hide(petra, t)
            assertEquals("linkEnd", queued().single().type)
            fromBrowser(Event("linkSend", topic = scope, id = id(), body = "After revoke"))
            assertTrue(a.unlock("123456"))
            assertTrue(
                a.view()
                    .chats
                    .first { it.id == petra }
                    .topic(t)
                    .posts
                    .none { it.text == "After revoke" }
            )
            a.hide(petra, t)
            a.lock()
            println(
                "PASS explicit browser link, scope restriction, repeated send, hiding and revocation"
            )
            System.getenv("SPRIGS_LINK_TEST")?.let { script ->
                val web =
                    ProcessBuilder("node", script, home)
                        .redirectError(ProcessBuilder.Redirect.INHERIT)
                        .start()
                try {
                    val read = web.inputStream.bufferedReader()
                    fun next(): String {
                        repeat(150) {
                            if (read.ready()) return read.peerLine("linked browser")
                            check(web.isAlive) { "Browser stopped" }
                            a.sync()
                            Thread.sleep(200)
                        }
                        error("Browser timeout")
                    }
                    val laptop = a.connect(next())
                    val fingerprint = next()
                    a.sync()
                    assertEquals(
                        fingerprint,
                        a.view().requests.first { it.id == laptop }.fingerprint,
                    )
                    a.approve(laptop)
                    web.outputStream.write("accept\n".encodeToByteArray())
                    web.outputStream.flush()
                    val offer = next()
                    a.sync()
                    a.linkTopic(laptop, petra, t, offer)
                    a.sync()
                    b.send(alex, t, "Which day?")
                    b.sync()
                    assertEquals("replied", next())
                    a.sync()
                    b.sync()
                    assertEquals(
                        "Friday works",
                        b.view().chats.first { it.id == alex }.topic(t).posts.last().text,
                    )
                    a.hide(petra, t)
                    b.send(alex, t, "Private after hiding")
                    b.sync()
                    a.sync()
                    assertEquals("ended", next())
                    a.remove(laptop)
                    println(
                        "PASS Chromium linked one authorized topic, replied through Android and stopped on hide"
                    )
                } finally {
                    web.stopPeer()
                }
            }
            val bytes = random(160000)
            a.attach(petra, MAIN, "notes.pdf", "application/pdf", bytes)
            a.sync()
            b.sync()
            val received = b.view().chats.first { it.id == alex }.topic(MAIN).posts.last()
            assertContentEquals(bytes, b.download(alex, MAIN, received.id))
            val group = a.createGroup("Friends", setOf(petra, mina), mls = false)
            a.sync()
            b.sync()
            c.sync()
            assertFails { b.send(group, MAIN, "Too soon") }
            b.join(group)
            c.join(group)
            repeat(3) {
                b.sync()
                c.sync()
                a.sync()
            }
            assertEquals(1, b.view().chats.count { !it.group })
            assertFails { b.inviteMember(group, alex) }
            b.send(group, MAIN, "A group message")
            b.sync()
            a.sync()
            c.sync()
            assertEquals(
                "Petra",
                c.view().chats.single { it.group }.topic(MAIN).posts.single().writer,
            )
            assertEquals(1, c.view().chats.count { !it.group })
            a.expel(group, mina)
            a.sync()
            c.sync()
            assertFails { c.send(group, MAIN, "No longer a member") }
            a.remove(petra, true)
            a.sync()
            b.sync()
            assertTrue(b.view().chats.first { it.id == alex }.closed)
            assertFails { b.send(alex, MAIN, "Blocked") }
            assertEquals(Phase.BLOCKED, a.view().requests.single { it.id == petra }.phase)
            val repeatInvite = b.invite()
            val repeatCode = b.view().requests.single { it.id == repeatInvite }.invite!!
            val rejected = a.connect(repeatCode)
            repeat(4) {
                a.sync()
                b.sync()
            }
            assertTrue(a.view().chats.none { it.id == rejected })
            assertTrue(a.view().requests.none { it.id == rejected })
            assertFails { a.approve(rejected) }
            a.unblock(petra)
            assertTrue(a.view().requests.none { it.id == petra })
            val spool = server.spool()
            for (text in listOf("Petra", "Invisible", "A group message", "Next week")) assertFalse(
                spool.contains(text)
            )
            println(
                "PASS three installations, consent, restart, failed commit, topics, groups, hidden messages and block"
            )
        }
    }
}
