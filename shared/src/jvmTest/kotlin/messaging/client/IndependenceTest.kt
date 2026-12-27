package messaging.client

import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class IndependenceTest {
    private class Store : Vault {
        private var value: ByteArray? = null

        override fun load() = value

        override fun save(bytes: ByteArray) {
            value = bytes
        }
    }

    @Test
    fun pauseIsLocalAndPersistsAcrossHostAliasesAndRestore() {
        val store = Store()
        val host = "https://relay.example.test"
        val client = Messenger(store, defaultRelay = host)
        client.profile("Ivy")
        client.pauseRelay(host, true)
        val restored = Messenger(Store())
        val archive = client.exportDevice()
        restored.restoreDevice(archive.file, archive.recovery)
        for (profile in listOf(restored, Messenger(store))) {
            assertTrue(profile.view().relays.single().paused)
            assertFailsWith<RelayPaused> { profile.relayReport("https://RELAY.example.test:443/") }
            assertFailsWith<RelayPaused> { profile.discover("https://RELAY.example.test:443/") }
            assertFailsWith<RelayPaused> { profile.enroll("https://relay.example.test.", "open") }
            assertFailsWith<RelayPaused> { profile.invite() }
            assertFailsWith<RelayPaused> { profile.selectRelay(host) }
            profile.setPin("204867")
            assertTrue(profile.unlock("204867"))
            assertTrue(profile.view().relays.isEmpty())
            assertFails { profile.pauseRelay(host, false) }
            profile.lock()
            profile.pauseRelay(host, false)
            assertFalse(profile.view().relays.single().paused)
        }
    }

    @Test
    fun comparingRelayAddressesDoesNotJoinOrProbePeers() {
        val calls = mutableListOf<String>()
        val relay = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var data =
            """{"push":["web"],"chat":"same-relay","directory":"shared","peers":["https://community.test"]}"""
        relay.createContext("/") { req ->
            calls.add(req.requestMethod + " " + req.requestURI)
            if (req.requestHeaders.containsKey("X-Device")) calls.add("unexpected device")
            val payload = data.encodeToByteArray()
            req.sendResponseHeaders(200, payload.size.toLong())
            req.responseBody.use { it.write(payload) }
        }
        relay.start()
        try {
            val service = "http://127.0.0.1:" + relay.address.port
            val client = Messenger(Store(), defaultRelay = "https://community.test")
            client.profile("Birgit")
            val report = assertNotNull(client.relayReport(service, "web"))
            assertTrue(report.lists("https://COMMUNITY.test:443"))
            assertFalse(report.lists("https://community.test.example"))
            assertEquals("https://community.test", client.view().relays.single().origin)
            assertEquals(listOf("GET /v3/capabilities"), calls)
            data = data.replace("https://community.test", "https://community.test@evil.example")
            assertFails { client.relayReport(service) }
            client.setPin("204867")
            client.unlock("204867")
            assertFails { client.relayReport(service) }
            assertEquals(2, calls.size)
        } finally {
            relay.stop(0)
        }
    }

    private fun exchange(process: Process, work: ((String) -> Unit) -> Unit) {
        val commands = process.outputStream.bufferedWriter()
        val output = process.inputStream.bufferedReader()
        try {
            work { cmd ->
                if (cmd.isNotEmpty()) {
                    commands.write(cmd + "\n")
                    commands.flush()
                }
                assertEquals(
                    "ok",
                    output.peerLine(cmd.ifEmpty { "startup" }),
                    "Native interop step " + cmd,
                )
            }
        } finally {
            runCatching { commands.close() }
            if (!process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) process.stopPeer()
        }
    }

    @Test
    fun federatedSwift() = twoHomes { left, right ->
        val alex = Messenger(Store(), left.port).apply { profile("Alex") }
        alex.claimHandle("alex", "requests")
        fun until(condition: () -> Boolean) {
            repeat(80) {
                if (condition()) return
                Thread.sleep(100)
            }
            fail("Timed out waiting for a federated message")
        }
        until {
            runCatching {
                    java.net
                        .URL(right.origin + "/directory/v1/snapshot")
                        .readText()
                        .isNotBlank()
                }
                .getOrDefault(false)
        }
        exchange(
            ProcessBuilder(System.getenv("SPRIGS_SWIFT_PEER"), "handles", right.origin)
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start()
        ) { step ->
            step("claim")
            val target = alex.findHandle("mina")
            assertTrue(target.federated && !target.sameRelay)
            step("remote-request")
            val request = alex.handleInbox().notes.single()
            assertTrue(request.canInvite)
            val id = alex.inviteFromRequest(request)
            step("invitation")
            until {
                alex.sync()
                step("sync")
                alex.view().requests.single().fingerprint != null
            }
            step("compare " + alex.view().requests.single().fingerprint)
            alex.sync()
            assertTrue(alex.view().chats.isEmpty())
            alex.approve(id)
            until {
                alex.sync()
                step("sync")
                alex.view().chats.isNotEmpty()
            }
            step("remote-ready")
            val topic = alex.send(id, MAIN, "Thursday?", "Drinks")
            alex.attach(
                id,
                topic,
                "android.bin",
                "application/octet-stream",
                "From Android".encodeToByteArray(),
            )
            alex.sync()
            step("remote-reply")
            until {
                alex.sync()
                alex.view().chats.single().topic(topic).posts.size == 3
            }
            val answer = alex.view().chats.single().topic(topic).posts.last()
            assertEquals("apple.bin", answer.text)
            assertEquals("From Apple", alex.download(id, topic, answer.id).decodeToString())
            println(
                "PASS Kotlin and Swift federation, approvals, topic and two-way encrypted attachments"
            )
        }
    }

    @Test
    fun nativeHandles() {
        TestRelay().use { service ->
            service.ready()
            val store = Store()
            var alex = Messenger(store, service.port).apply { profile("Alex") }
            val jo = Messenger(Store(), service.port).apply { profile("Jo") }
            assertFails { alex.findHandle("alice@server") }
            assertFails { normalizedHandle("@Kelvin") }
            alex.claimHandle("@Alex", "closed")
            // Isolated copies simulate local pin mismatch, never a live profile.
            for (field in listOf("network", "home", "account", "revision", "box", "owner")) {
                val restored = JsonParser.parseString(store.load()!!.decodeToString()).asJsonObject
                val directory =
                    restored.getAsJsonArray("relays")[0].asJsonObject.getAsJsonObject("directory")
                val pin = directory.getAsJsonObject("pins").getAsJsonObject("alex")
                when (field) {
                    "revision" -> pin.addProperty(field, 3)
                    "box",
                    "owner" -> pin.addProperty(field, "different")
                    else -> directory.addProperty(field, encode(random(32)))
                }
                val copy = Store().apply { save(restored.toString().encodeToByteArray()) }
                val profile = Messenger(copy, service.port)
                assertEquals(
                    412,
                    assertFailsWith<DirectoryFailure> { profile.handleInbox() }.status,
                )
            }
            assertEquals(404, assertFailsWith<DirectoryFailure> { jo.findHandle("alex") }.status)
            assertEquals(
                409,
                assertFailsWith<DirectoryFailure> { jo.claimHandle("alex", "public") }.status,
            )
            val shown = alex.handleInbox()
            alex.claimHandle("alex", "requests", shown)
            assertEquals(
                412,
                assertFailsWith<DirectoryFailure> { alex.claimHandle("alex", "public", shown) }
                    .status,
            )
            val result = jo.findHandle("@ALEX")
            assertTrue(result.sameRelay)
            assertEquals(service.origin, result.homeOrigin)
            assertFalse(result.canWrite)
            assertFails { jo.introduce(result, "Not allowed") }
            jo.introduce(result)
            alex.pollIntroductions()
            assertEquals(1, alex.view().firstContacts)
            val note = alex.handleInbox().notes.single()
            assertTrue(note.verified && note.canInvite && note.text.isEmpty())
            alex.setPin("204867")
            assertTrue(alex.unlock("204867"))
            assertEquals(0, alex.view().firstContacts)
            assertFails { alex.handleInbox() }
            assertFails { alex.inviteFromRequest(note) }
            alex.addAlternate("482961")
            alex.lock()
            assertTrue(alex.unlock("482961"))
            alex.pollIntroductions()
            assertEquals(Access.EMPTY, alex.view().access)
            assertEquals(0, alex.view().firstContacts)
            assertFails { alex.handleInbox() }
            assertFails { alex.dismissRequest(note) }
            alex.lock()
            val aid = alex.inviteFromRequest(note)
            assertEquals(0, alex.view().firstContacts)
            val invitation = jo.handleInbox().notes.single()
            assertTrue(invitation.isReply && invitation.hasInvitation)
            val jid = jo.acceptInvitation(invitation)
            repeat(3) {
                alex.sync()
                jo.sync()
            }
            assertTrue(alex.view().chats.isEmpty() && jo.view().chats.isEmpty())
            assertEquals(
                alex.view().requests.single().fingerprint,
                jo.view().requests.single().fingerprint,
            )
            alex.approve(aid)
            alex.sync()
            jo.sync()
            assertTrue(jo.view().chats.isEmpty())
            jo.approve(jid)
            repeat(3) {
                alex.sync()
                jo.sync()
            }
            assertEquals("Jo", alex.view().chats.single().name)
            alex.pauseRelay(service.origin, true)
            assertFailsWith<RelayPaused> { alex.findHandle("mina") }
            assertFailsWith<RelayPaused> { alex.handleInbox() }
            alex.pauseRelay(service.origin, false)
            alex.claimHandle("alex", "public")
            assertFailsWith<DirectoryFailure> { jo.introduce(result) }
            val target = jo.findHandle("alex")
            jo.introduce(target, "A public hello")
            val first = alex.handleInbox().notes.single()
            assertEquals("A public hello", first.text)
            alex.dismissRequest(first, block = true)
            jo.introduce(target, "Another hello")
            assertTrue(alex.handleInbox().notes.isEmpty())
            println(
                "PASS native handle claims, consent, hidden and paused isolation, invitations, stale policy and block"
            )
            System.getenv("SPRIGS_SWIFT_PEER")?.let { swift ->
                exchange(
                    ProcessBuilder(swift, "handles", service.origin)
                        .redirectError(ProcessBuilder.Redirect.INHERIT)
                        .start()
                ) { step ->
                    step("claim")
                    val mina = alex.findHandle("mina")
                    alex.introduce(mina, "See you at seven?")
                    alex = Messenger(store, service.port)
                    step("reload")
                    step("reply")
                    val reply = alex.handleInbox().notes.single()
                    assertEquals("@mina", reply.name)
                    assertEquals("Bis später 👋", reply.text)
                    alex.dismissRequest(reply)
                    step("send")
                    val q = alex.handleInbox().notes.single()
                    assertEquals("Which café?", q.text)
                    alex.replyToRequest(q, "Café Central")
                    step("reload")
                    step("check")
                    step("send")
                    val request = alex.handleInbox().notes.single()
                    val connection = alex.inviteFromRequest(request)
                    step("reload")
                    step("invitation")
                    repeat(3) {
                        alex.sync()
                        step("sync")
                    }
                    val comparison = alex.view().requests.single { it.id == connection }
                    step("compare " + assertNotNull(comparison.fingerprint))
                    alex.sync()
                    assertFalse(alex.view().chats.any { it.id == connection })
                    alex.approve(connection)
                    alex.sync()
                    step("ready")
                    assertEquals("Mina", alex.view().chats.single { it.id == connection }.name)
                    println(
                        "PASS Kotlin invitation to Swift, independent safety code and both approvals"
                    )
                    alex.introduce(mina, "This request will be dismissed")
                    step("stale")
                    assertTrue(alex.handleInbox().notes.isEmpty())
                    alex.introduce(mina, "A final greeting")
                    step("block")
                    step("reload")
                    alex.introduce(mina, "Blocked")
                    step("empty")
                    step("close")
                    assertFailsWith<DirectoryFailure> { alex.findHandle("mina") }
                    println(
                        "PASS Swift and Kotlin handle requests, encrypted replies both ways, restart, block and close"
                    )
                }
            }
            System.getenv("SPRIGS_HANDLE_BROWSER")?.let { script ->
                exchange(
                    ProcessBuilder("node", script, service.origin)
                        .redirectError(ProcessBuilder.Redirect.INHERIT)
                        .start()
                ) { step ->
                    step("")
                    alex.introduce(alex.findHandle("taylor"), "Meet on Thursday?")
                    step("reply")
                    val received = alex.handleInbox().notes.single()
                    assertEquals("Thursday works", received.text)
                    alex.dismissRequest(received)
                    step("send")
                    assertEquals("See you Thursday", alex.handleInbox().notes.single().text)
                    println(
                        "PASS connected web and Kotlin encrypted introductions with independently generated keys"
                    )
                }
            }
        }
    }

    @Test
    fun radioPayloadEstimate() {
        // Size model only. No radio, physical channel or link-layer authentication here.
        TestRelay().use { service ->
            service.ready()
            val alex = Messenger(Store(), service.port).apply { profile("Alex") }
            val mina = Messenger(Store(), service.port).apply { profile("Mina") }
            val (chat, _) = pair(alex, mina)
            for (title in listOf(null, "Picnic")) {
                val text = "Meet at two?"
                val topic = alex.send(chat, MAIN, text, title)
                alex.sync()
                val packet = service.queuedEnvelope()
                assertEquals(2, packet.first().toInt())
                // Model a 192-byte raw LoRa payload with 40 bytes reserved per fragment.
                val pieces = packet.asList().chunked(152)
                assertTrue(pieces.size in 2..4)
                val received = sortedMapOf<Int, List<Byte>>()
                // Omit one fragment, duplicate the last and deliver out of order.
                for (i in pieces.lastIndex downTo 1) received[i] = pieces[i]
                received[pieces.lastIndex] = pieces.last()
                assertEquals(listOf(0), pieces.indices.filterNot { it in received })
                received[0] = pieces.first()
                assertContentEquals(packet, received.values.flatten().toByteArray())
                println(
                    "LoRa model ${title ?: MAIN}: ${packet.size} sealed bytes, ${pieces.size} frames"
                )
                // Delivery still takes the existing HTTP path.
                mina.sync()
                assertEquals(text, mina.view().chats.single().topic(topic).posts.single().text)
            }
        }
    }

    @Test
    fun communitySurvivesShutdown() {
        TestRelay().use { original ->
            original.ready()
            TestRelay().use { community ->
                community.ready()
                val store = Store()
                var alex = Messenger(store, original.port)
                alex.profile("Alex")
                val identity = alex.identity
                val petra = Messenger(Store(), original.port).apply { profile("Petra") }
                val (old, remote) = pair(alex, petra)
                alex.send(old, MAIN, "Keep on this device")
                alex.sync()
                petra.sync()
                alex.enroll(community.origin, "open")
                alex.selectRelay(community.origin)
                val mina = Messenger(Store(), community.port).apply { profile("Mina") }
                val (live, other) = pair(alex, mina)
                alex.selectRelay(original.origin)
                original.stop()
                alex.send(old, MAIN, "Awaiting the old service")
                val topic = alex.send(live, MAIN, "Meet at two?", "Picnic")
                alex.sync()
                assertTrue(alex.view().chats.single { it.id == old }.deliveryOffline)
                assertFalse(alex.view().chats.single { it.id == live }.deliveryOffline)
                mina.sync()
                assertEquals(
                    "Meet at two?",
                    mina.view().chats.single().topic(topic).posts.single().text,
                )

                // Pause without a working network. Replace the old listener with an
                // unrelated service. Observe whether it ever receives an HTTP request.
                alex.pauseRelay(original.origin, true)
                val hits = AtomicInteger()
                val stranger = HttpServer.create(InetSocketAddress("127.0.0.1", original.port), 0)
                stranger.createContext("/") { exchange ->
                    hits.incrementAndGet()
                    exchange.sendResponseHeaders(403, -1)
                    exchange.close()
                }
                stranger.start()
                try {
                    alex = Messenger(store, original.port)
                    assertEquals(identity, alex.identity)
                    val history = alex.view().chats.single { it.id == old }
                    assertTrue(history.deliveryPaused)
                    assertEquals("Keep on this device", history.topic(MAIN).posts.first().text)
                    assertTrue(history.topic(MAIN).posts.last().pending)
                    assertFailsWith<RelayPaused> { alex.send(old, MAIN, "Do not send") }
                    assertFailsWith<RelayPaused> { alex.invite() }
                    assertFailsWith<RelayPaused> { alex.discover(original.origin) }
                    assertFailsWith<RelayPaused> { alex.enroll(original.origin, "open") }
                    alex.selectRelay(community.origin)
                    mina.send(other, topic, "See you there")
                    mina.sync()
                    alex.sync()
                    assertFalse(alex.view().offline)
                    assertEquals(
                        "See you there",
                        alex.view().chats.single { it.id == live }.topic(topic).posts.last().text,
                    )

                    // A fresh install with a defunct build default can still join.
                    val sam = Messenger(Store(), original.port)
                    sam.profile("Sam")
                    sam.enroll(community.origin, "open")
                    sam.selectRelay(community.origin)
                    val friend = pair(alex, sam).first
                    val group = alex.createGroup("Friends", setOf(live, friend), mls = false)
                    alex.sync()
                    sam.sync()
                    mina.sync()
                    sam.join(group)
                    mina.join(group)
                    repeat(3) {
                        sam.sync()
                        mina.sync()
                        alex.sync()
                    }
                    val file = random(1024)
                    sam.attach(group, MAIN, "trip.bin", "application/octet-stream", file)
                    sam.sync()
                    alex.sync()
                    assertEquals(
                        "trip.bin",
                        alex.view().chats.single { it.id == group }.topic(MAIN).posts.single().text,
                    )
                    // The owner may poll Mina before reading Sam's message.
                    alex.sync()
                    mina.sync()
                    val post =
                        mina.view().chats.single { it.id == group }.topic(MAIN).posts.single()
                    assertContentEquals(file, mina.download(group, MAIN, post.id))
                    assertEquals(1, mina.view().chats.count { !it.group })
                    assertEquals(0, hits.get())
                    // Positive control. Only a separate, unpaused test client calls this listener.
                    assertFails { Messenger(Store(), original.port).discover(original.origin) }
                    assertEquals(1, hits.get())
                    println(
                        "PASS original relay offline, restart, new profile, direct topic, group and file with zero requests to paused address"
                    )
                } finally {
                    stranger.stop(0)
                }
                // Restore the same service with its own registration and queue files.
                original.restart()
                alex.pauseRelay(original.origin, false)
                alex.sync()
                // Petra also needs a fresh service session after the restart.
                petra.enroll(original.origin, "resume")
                petra.sync()
                val restored = petra.view().chats.single { it.id == remote }
                assertEquals(
                    1,
                    restored.topic(MAIN).posts.count { it.text == "Awaiting the old service" },
                )
                assertTrue(alex.view().relays.single { it.origin == community.origin }.selected)
            }
        }
    }
}
