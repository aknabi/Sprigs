package messaging.client

import kotlin.test.*

class JourneyTest {
    private class Store : Vault {
        private var value: ByteArray? = null
        var beforeSave: ((Account) -> Unit)? = null

        override fun load() = value

        override fun save(bytes: ByteArray) {
            beforeSave?.invoke(json.fromJson(bytes.decodeToString(), Account::class.java))
            value = bytes
        }
    }

    private class People(val server: TestRelay) {
        val store = Store()

        fun person(name: String, vault: Vault = Store()) =
            Messenger(vault, server.port).apply { profile(name) }

        var clock = System.currentTimeMillis()
        var owner = Messenger(store, server.port, now = { clock }).apply { profile("Pat") }
        val alex = person("Alex")
        val petra = person("Petra")

        fun reopen() {
            owner = Messenger(store, server.port, now = { clock })
        }

        fun syncAll() {
            repeat(3) {
                alex.sync()
                owner.sync()
                petra.sync()
            }
        }

        fun group(): Pair<String, String> {
            val a = pair(owner, alex).first
            val h = pair(owner, petra).first
            val id = owner.createGroup("Picnic", setOf(a, h), mls = false)
            syncAll()
            alex.join(id)
            petra.join(id)
            syncAll()
            assertTrue(owner.view().chats.single { it.id == id }.members.all { it.active })
            return id to h
        }
    }

    private fun scenario(block: People.() -> Unit) =
        TestRelay().use {
            it.ready()
            People(it).block()
        }

    @Test
    fun temporaryAlertsRemainLocalAndNeverContributeToTheBadge() = scenario {
        val (local, remote) = pair(owner, petra)
        val topic = petra.send(remote, MAIN, "Planning", "Meet up")
        syncAll()
        owner.setPin("123456")
        owner.unlock("123456")
        owner.addAlternate("654321")
        owner.lock()
        owner.hide(local, topic)
        assertFails { owner.temporaryAlerts(local, topic, 1) }
        fun deliver(): DeliveryDecision {
            petra.send(remote, topic, "At the station")
            petra.sync()
            return owner.syncForAlerts()
        }
        assertEquals(0L, deliver().temporaryMillis())
        assertTrue(owner.unlock("123456"))
        assertFails { owner.temporaryAlerts(local, null, 1) }
        assertFails { owner.temporaryAlerts(local, topic, 2) }
        owner.temporaryAlerts(local, topic, 1)
        owner.lock()
        assertTrue(owner.view().chats.single().topics.none { it.id == topic })
        val result = deliver()
        assertEquals(0, result.ordinaryCount)
        assertTrue(result.temporaryMillis() > 0)
        assertEquals(0L, owner.syncForAlerts().temporaryMillis())
        val transfer = owner.exportProtectedDevice("123456")
        val restored = Messenger(Store(), server.port)
        restored.restoreDevice(transfer.file, transfer.recovery)
        assertTrue(restored.unlock("123456"))
        assertEquals(0L, restored.view().chats.single().topic(topic).alertUntil)
        assertTrue(owner.unlock("654321"))
        assertTrue(owner.view().chats.isEmpty())
        assertEquals(0L, result.temporaryMillis())
        owner.lock()
        assertEquals(0L, deliver().temporaryMillis())
        assertTrue(owner.unlock("123456"))
        owner.temporaryAlerts(local, topic, 1)
        owner.lock()
        clock += 3600000
        assertEquals(0L, deliver().temporaryMillis())
        petra.send(remote, MAIN, "Hello")
        petra.sync()
        assertEquals(1, owner.syncForAlerts().ordinaryCount)
    }

    @Test
    fun quietTimeWinsOverEveryAlertAndIsFollowedByOne() = scenario {
        val chat = group().first
        val other = owner.view().chats.single { it.id == chat }.id
        val sender = hans.view().chats.single { !it.group }.id
        val direct = owner.view().chats.single { !it.group && it.name == "Hans" }.id
        fun deliver(text: String): DeliveryDecision {
            hans.send(sender, MAIN, text)
            hans.sync()
            return owner.syncForAlerts()
        }
        assertEquals(1, deliver("before").ordinaryCount)
        owner.mute(direct, MAIN)
        owner.temporaryAlerts(direct, MAIN, 4)
        assertTrue(deliver("with a temporary alert").temporaryMillis() > 0)
        val before = deliver("just before")
        owner.setQuiet(Quiet().start(1, clock))
        // Even an alert that was already decided asks again before it is shown.
        assertEquals(0, before.temporaryMillis())
        deliver("muted and quiet").let { assertEquals(0 to 0L, it.ordinaryCount to it.temporaryMillis()) }
        owner.mute(direct, MAIN)
        assertEquals(0, deliver("unmuted and quiet").ordinaryCount)
        reopen()
        assertEquals(0, owner.syncForAlerts().ordinaryCount)
        clock += 3_600_000
        assertEquals(5, owner.syncForAlerts().ordinaryCount, "one alert afterwards")
        assertEquals(0, owner.syncForAlerts().ordinaryCount, "and only one")
        // Read or seen meanwhile, so none is needed.
        owner.setQuiet(Quiet().start(1, clock))
        deliver("seen in the inbox")
        owner.seen()
        clock += 3_600_000
        assertEquals(0, owner.syncForAlerts().ordinaryCount)
        owner.setQuiet(Quiet().start(1, clock))
        deliver("read in time")
        owner.read(direct, MAIN)
        clock += 3_600_000
        assertEquals(0, owner.syncForAlerts().ordinaryCount)
        assertTrue(owner.view().chats.any { it.id == other })
        // The hidden inbox neither shows nor changes it.
        owner.setPin("123456")
        assertTrue(owner.unlock("123456"))
        assertEquals(Quiet(), owner.view().quiet)
        assertFailsWith<IllegalStateException> { owner.setQuiet(Quiet()) }
    }

    @Test
    fun expiryRebootAndEmergencyStopWinOverPendingDelivery() = scenario {
        val windows = Store()
        var elapsed = 30L
        var boot = 5
        var epoch = 1L
        fun open() =
            Messenger(
                store,
                server.port,
                now = { clock },
                alerts = AlertWindows(windows, { epoch }, { clock }, { elapsed }, { boot }),
            )
        owner = open()
        val (id, remote) = pair(owner, petra)
        fun incoming(): DeliveryDecision {
            petra.send(remote, MAIN, "Incoming")
            petra.sync()
            return owner.syncForAlerts()
        }
        assertFails { owner.temporaryAlerts(id, MAIN, 1) }
        owner.mute(id, MAIN)
        for (h in listOf(1, 4, 12, 24)) {
            owner.temporaryAlerts(id, MAIN, h)
            owner = open()
            val decision = incoming()
            assertEquals(0, decision.ordinaryCount)
            assertEquals(h * 3600000L, decision.temporaryMillis())
            elapsed += h * 3600000L
            assertEquals(0L, decision.temporaryMillis())
        }
        owner.temporaryAlerts(id, MAIN, 12)
        val pending = incoming()
        epoch++
        assertEquals(0L, pending.temporaryMillis())
        owner.temporaryAlerts(id, MAIN, 1, epoch - 1)
        assertEquals(0L, incoming().temporaryMillis())
        owner.temporaryAlerts(id, MAIN, 24)
        boot++
        owner = open()
        assertEquals(0L, incoming().temporaryMillis())
        owner.temporaryAlerts(id, MAIN, 1)
        owner.setPin("123456")
        owner.hide(id)
        assertEquals(0L, incoming().temporaryMillis())
        owner.unlock("123456")
        owner.temporaryAlerts(id, null, 1)
        owner.lock()
        assertTrue(incoming().temporaryMillis() > 0)
        owner.endTemporaryAlerts()
        assertEquals(0L, incoming().temporaryMillis())
    }

    @Test
    fun signedAndroidRegistrationAndRenewalSurviveRelayRestart() {
        TestRelay(simulatePush = true).use { server ->
            server.ready()
            val people = People(server)
            with(people) {
                val (_, remote) = pair(owner, petra)
                assertEquals(setOf(server.origin), owner.pushOrigins)
                val before = assertNotNull(owner.relayReport(server.origin))
                assertEquals("local", before.directory)
                assertEquals(setOf("simulated"), before.push)
                assertNull(before.registered)
                assertFalse(owner.registerPush("simulated", "bad"))
                assertTrue(owner.registerPush("simulated", encode(random(32))))
                assertEquals("simulated", owner.relayReport(server.origin, "simulated")?.registered)
                owner.pauseRelay(server.origin, true)
                assertTrue(owner.pushOrigins.isEmpty())
                owner.pauseRelay(server.origin, false)
                assertEquals(setOf(server.origin), owner.pushOrigins)
                assertNull(petra.relayReport(server.origin, "simulated")?.registered)
                server.stop()
                server.restart()
                // Sessions expire with the process. A failed operation must not weaken
                // authentication.
                owner.sync()
                petra.sync()
                assertTrue(owner.registerPush("simulated", encode(random(32))))
                petra.send(remote, MAIN, "Still connected")
                petra.sync()
                assertEquals(1, owner.syncForAlerts().ordinaryCount)
                // Switching to an unsupported provider still withdraws the previous endpoint.
                assertTrue(owner.registerPush("fcm", "not-a-token", replacing = true))
                assertNull(owner.relayReport(server.origin, "simulated")?.registered)
                assertTrue(owner.registerPush(null))
                assertNull(owner.relayReport(server.origin, "simulated")?.registered)
            }
        }
    }

    private fun Messenger.groupView(id: String) = view().chats.single { it.id == id }

    private fun Messenger.posts(id: String) = groupView(id).topic(MAIN).posts

    @Test
    fun deletingOnOwnerDoesNotSuppressAnAuthorsRecall() = scenario {
        val (id, _) = group()
        alex.send(id, MAIN, "Meet by the lake")
        syncAll()
        val message = petra.posts(id).single().id
        owner.manage(id, MAIN, message, "delete")
        reopen()
        alex.manage(id, MAIN, message, "recall")
        syncAll()
        assertTrue(petra.posts(id).single().recalled)
        assertTrue(owner.posts(id).isEmpty())
    }

    @Test
    fun reinvitationNeedsFreshAcceptanceAndSkipsTheGap() = scenario {
        val (id, member) = group()
        owner.send(id, MAIN, "Before")
        syncAll()
        owner.expel(id, member)
        syncAll()
        assertTrue(petra.groupView(id).closed)
        reopen()
        owner.send(id, MAIN, "Absent")
        owner.inviteMember(id, member)
        syncAll()
        val invitation = petra.groupView(id)
        assertFalse(invitation.closed)
        assertFalse(invitation.joined)
        assertFails { petra.send(id, MAIN, "Early") }
        owner.send(id, MAIN, "Still waiting")
        syncAll()
        petra.join(id)
        syncAll()
        owner.send(id, MAIN, "After")
        syncAll()
        assertEquals(listOf("Before", "After"), petra.posts(id).map { it.text })
    }

    @Test
    fun claimedBeforeDeadlineSurvivesCreatorsLateReturn() = scenario {
        val id = owner.invite()
        val code = owner.view().requests.single().invite!!
        owner.sync()
        val joined = petra.connect(code)
        petra.sync()
        clock += 16 * 60_000
        reopen()
        assertNull(owner.view().requests.single().invite)
        syncAll()
        val safety = assertNotNull(owner.view().requests.single { it.id == id }.fingerprint)
        assertEquals(safety, petra.view().requests.single { it.id == joined }.fingerprint)
        assertTrue(owner.view().chats.isEmpty())
        owner.approve(id)
        petra.approve(joined)
        syncAll()
        assertEquals("Petra", owner.groupView(id).name)
    }

    @Test
    fun expiredDisplayDoesNotCancelOnPausedOrFastClock() = scenario {
        val id = owner.invite()
        val code = owner.view().requests.single().invite!!
        owner.pauseRelay(server.origin, true)
        clock += 16 * 60_000
        owner.sync()
        assertTrue(owner.view().requests.single().deliveryPaused)
        owner.pauseRelay(server.origin, false)
        owner.sync()
        assertNull(owner.view().requests.single().invite)
        petra.connect(code)
        syncAll()
        assertNotNull(owner.view().requests.single { it.id == id }.fingerprint)
    }

    @Test
    fun invalidTopicsKeepTheDraftAndDoNotSend() = scenario {
        val (id, remote) = pair(owner, alex)
        owner.draft(id, MAIN, "unsent")
        for (title in listOf(" ", "Main", "Allgemein", "x".repeat(65), "👋".repeat(33))) {
            assertFails { owner.send(id, MAIN, "bad", title) }
        }
        assertEquals("unsent", owner.groupView(id).topic(MAIN).draft)
        assertTrue(owner.posts(id).isEmpty())
        owner.send(id, MAIN, "sent")
        syncAll()
        assertEquals(listOf("sent"), alex.posts(remote).map { it.text })
    }

    @Test
    fun staleHandleRequestCreatesNoInvitation() = scenario {
        owner.claimHandle("pat", "requests")
        alex.introduce(alex.findHandle("pat"))
        val note = owner.handleInbox().notes.single()
        owner.dismissRequest(note)
        assertFails { owner.inviteFromRequest(note) }
        reopen()
        assertTrue(owner.view().requests.isEmpty())
    }

    @Test
    fun changedPolicyNeedsANewLookupAndExplicitSend() = scenario {
        owner.claimHandle("pat", "requests")
        val old = alex.findHandle("pat")
        owner.claimHandle("pat", "public")
        assertEquals(403, assertFailsWith<DirectoryFailure> { alex.introduce(old) }.status)
        val current = alex.findHandle("pat")
        assertTrue(current.canWrite)
        assertTrue(owner.handleInbox().notes.isEmpty())
        alex.introduce(current, "After review")
        assertEquals("After review", owner.handleInbox().notes.single().text)
    }

    @Test
    fun lostReplyReceiptReusesExactInvitationAfterRestart() = scenario {
        owner.claimHandle("pat", "requests")
        alex.introduce(alex.findHandle("pat"))
        val item = owner.handleInbox().notes.single()
        store.beforeSave = { account ->
            if (
                account.relays.single().directory?.replies?.get(item.id)?.stage ==
                    ReplyStage.CLEANUP
            )
                error("App closed after delivery")
        }
        assertFailsWith<VaultFailure> { owner.inviteFromRequest(item) }
        val delivered = alex.handleInbox().notes.single()
        store.beforeSave = null
        reopen()
        val retry = owner.handleInbox().notes.single()
        assertEquals(ReplyStage.DELIVERY, retry.pending)
        assertFailsWith<ReplyPending> { owner.replyToRequest(retry, "different reply") }
        val id = owner.retryResponse(retry)
        assertEquals(id, owner.view().requests.single().id)
        assertTrue(owner.handleInbox().notes.isEmpty())
        assertEquals(delivered.id, alex.handleInbox().notes.single().id)
        alex.acceptInvitation(delivered)
        syncAll()
        assertNotNull(owner.view().requests.single().fingerprint)
    }

    @Test
    fun sentReplyOnlyRetriesDismissal() = scenario {
        owner.claimHandle("pat", "requests")
        alex.introduce(alex.findHandle("pat"))
        val item = owner.handleInbox().notes.single()
        store.beforeSave = { account ->
            if (
                account.relays.single().directory?.replies?.get(item.id)?.stage ==
                    ReplyStage.CLEANUP
            )
                server.stop()
        }
        assertEquals(
            ReplyStage.CLEANUP,
            assertFailsWith<ReplyPending> { owner.replyToRequest(item, "Hello") }.stage,
        )
        store.beforeSave = null
        server.restart()
        reopen()
        val answer = alex.handleInbox().notes.single()
        assertEquals("Hello", answer.text)
        alex.dismissRequest(answer)
        val pending = owner.handleInbox().notes.single()
        assertEquals(ReplyStage.CLEANUP, pending.pending)
        owner.retryResponse(pending)
        assertTrue(owner.handleInbox().notes.isEmpty())
        assertTrue(alex.handleInbox().notes.isEmpty())
    }

    @Test
    fun refusedAfterProvisioningCancelsUnclaimedCode() = scenario {
        owner.claimHandle("pat", "requests")
        alex.introduce(alex.findHandle("pat"))
        val item = owner.handleInbox().notes.single()
        var invitation = ""
        store.beforeSave = { account ->
            val saved = account.relays.single().directory?.replies?.get(item.id)
            if (saved != null && saved.setup.isNotEmpty()) {
                store.beforeSave = null
                invitation = saved.code
                Messenger(store, server.port).dismissRequest(item)
            }
        }
        assertEquals(
            403,
            assertFailsWith<DirectoryFailure> { owner.inviteFromRequest(item) }.status,
        )
        reopen()
        assertTrue(owner.view().requests.isEmpty())
        assertTrue(validCode(invitation))
        assertFailsWith<InvalidInvitation> { alex.connect(invitation) }
    }

    @Test
    fun sealedInboxCanReceiveRecallAndRestoreWhileLocked() = scenario {
        val (id, remote) = pair(owner, petra)
        val topic = petra.send(remote, MAIN, "first-secret", "sealed-branch")
        syncAll()
        owner.renameTopic(id, topic, "private-alias")
        owner.draft(id, topic, "unsent-secret")
        owner.setPin("389901")
        owner.hide(id, topic)
        assertTrue(owner.unlock("389901"))
        owner.addAlternate("577197")
        owner.lock()
        reopen()
        val before = owner.view()
        petra.send(remote, topic, "second-secret")
        syncAll()
        assertNull(owner.view().newAlertSince(before, "", ""))
        fun sealed() {
            val raw = store.load()!!.decodeToString()
            for (token in
                listOf(
                    "sealed-branch",
                    "first-secret",
                    "second-secret",
                    "unsent-secret",
                    "private-alias",
                )) assertFalse(raw.contains(token), token)
        }
        sealed()
        assertTrue(owner.unlock("577197"))
        assertTrue(owner.view().chats.isEmpty())
        owner.addAlternate("577197")
        owner.lock()
        val message = petra.groupView(remote).topic(topic).posts.first().id
        petra.manage(remote, topic, message, "recall")
        syncAll()
        val transfer = owner.exportProtectedDevice("389901")
        sealed()
        val restored = Messenger(Store(), server.port)
        restored.restoreDevice(transfer.file, transfer.recovery)
        for (device in listOf(owner, restored)) {
            assertTrue(device.unlock("389901"))
            val t = device.groupView(id).topic(topic)
            assertEquals("private-alias", t.title)
            assertEquals("unsent-secret", t.draft)
            assertTrue(t.posts.first().recalled)
            assertEquals("", t.posts.first().text)
            assertEquals("second-secret", t.posts.last().text)
            device.lock()
        }
        val tampered = json.fromJson(store.load()!!.decodeToString(), Account::class.java)
        val target = tampered.chats.single().topic(topic)
        target.posts.last().sealedBody = target.sealedTitle
        store.save(json.toJson(tampered).encodeToByteArray())
        reopen()
        assertFails { owner.unlock("389901") }
        assertEquals(Access.NORMAL, owner.view().access)
    }

    @Test
    fun topicSettingsStayLocalAndIncomingPostsRestoreTheBranch() = scenario {
        val (a, h) = pair(owner, petra)
        val t = owner.send(a, MAIN, "Hello", "Travel")
        owner.renameTopic(a, t, "My local name")
        assertFails { owner.clearTopic(a, t) }
        syncAll()
        owner.send(a, t, "Hi")
        syncAll()
        assertEquals("Travel", petra.groupView(h).topic(t).title)
        owner.clearTopic(a, t)
        owner.archiveTopic(a, t, true)
        reopen()
        assertTrue(owner.groupView(a).topic(t).archived)
        petra.send(h, t, "Bye")
        syncAll()
        val latest = owner.groupView(a).topic(t)
        assertFalse(latest.archived)
        assertEquals("My local name", latest.title)
        assertEquals("Bye", latest.posts.single().text)
        assertFails { owner.archiveTopic(a, t, true) }
        assertFails { owner.archiveTopic(a, MAIN, true) }
    }

    @Test
    fun replaceSessionAfterShutdownPreservesHistoryAndRejectsADifferentKey() = scenario {
        val (a, h) = pair(owner, petra)
        val oldSafety = owner.groupView(a).safety
        val topic = owner.send(a, MAIN, "History", "Travel")
        syncAll()
        owner.attach(a, topic, "prior.bin", "application/octet-stream", random(16))
        syncAll()
        val file = owner.groupView(a).topic(topic).posts.last().id
        owner.draft(a, topic, "Continue here")
        owner.setPin("803293")
        owner.hide(a, topic)
        TestRelay().use { next ->
            next.ready()
            server.stop()
            for (client in listOf(owner, petra, alex)) {
                client.pauseRelay(server.origin, true)
                client.enroll(next.origin, "open")
                client.selectRelay(next.origin)
            }
            owner.reconnect(a)
            alex.connect(owner.view().requests.single().invite!!)
            syncAll()
            assertTrue(owner.view().requests.isEmpty())
            assertFalse(owner.groupView(a).replacing)
            assertEquals(oldSafety, owner.groupView(a).safety)
            val x = owner.reconnect(a)
            val y = petra.reconnect(h, owner.view().requests.single().invite!!)
            syncAll()
            assertEquals(
                owner.view().requests.single().fingerprint,
                petra.view().requests.single().fingerprint,
            )
            assertTrue(owner.groupView(a).replacing)
            assertFails { owner.send(a, MAIN, "Too early") }
            owner.approve(x)
            syncAll()
            assertEquals(server.origin, owner.groupView(a).origin)
            reopen()
            petra.approve(y)
            syncAll()
            assertNotEquals(oldSafety, owner.groupView(a).safety)
            assertEquals(next.origin, owner.groupView(a).origin)
            assertEquals(owner.groupView(a).safety, petra.groupView(h).safety)
            petra.send(h, topic, "We are back")
            syncAll()
            assertEquals(0, owner.groupView(a).unread)
            assertTrue(owner.unlock("803293"))
            val t = owner.groupView(a).topic(topic)
            assertEquals("Continue here", t.draft)
            assertEquals(listOf("History", "prior.bin", "We are back"), t.posts.map { it.text })
            assertFailsWith<RelayPaused> { owner.download(a, topic, file) }
            owner.lock()
            assertFalse(next.spool().contains("History"))
        }
    }

    @Test
    fun sameServiceRenewalChangesTheSessionWithoutReplacingThePerson() = scenario {
        val (a, h) = pair(owner, petra)
        val old = owner.groupView(a).safety
        owner.send(a, MAIN, "Queued")
        assertFails { owner.reconnect(a) }
        syncAll()
        val x = owner.reconnect(a)
        val y = petra.reconnect(h, owner.view().requests.single().invite!!)
        syncAll()
        owner.approve(x)
        petra.approve(y)
        syncAll()
        assertNotEquals(old, owner.groupView(a).safety)
        assertEquals("Queued", petra.posts(h).single().text)
        owner.send(a, MAIN, "Fresh")
        syncAll()
        assertEquals("Fresh", petra.posts(h).last().text)
    }
}
