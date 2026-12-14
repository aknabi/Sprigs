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
        val hans = person("Hans")

        fun reopen() {
            owner = Messenger(store, server.port, now = { clock })
        }

        fun syncAll() {
            repeat(3) {
                alex.sync()
                owner.sync()
                hans.sync()
            }
        }

        fun group(): Pair<String, String> {
            val a = pair(owner, alex).first
            val h = pair(owner, hans).first
            val id = owner.createGroup("Picnic", setOf(a, h))
            syncAll()
            alex.join(id)
            hans.join(id)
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

    private fun Messenger.groupView(id: String) = view().chats.single { it.id == id }

    private fun Messenger.posts(id: String) = groupView(id).topic(MAIN).posts

    @Test
    fun deletingOnOwnerDoesNotSuppressAnAuthorsRecall() = scenario {
        val (id, _) = group()
        alex.send(id, MAIN, "Meet by the lake")
        syncAll()
        val message = hans.posts(id).single().id
        owner.manage(id, MAIN, message, "delete")
        reopen()
        alex.manage(id, MAIN, message, "recall")
        syncAll()
        assertTrue(hans.posts(id).single().recalled)
        assertTrue(owner.posts(id).isEmpty())
    }

    @Test
    fun reinvitationNeedsFreshAcceptanceAndSkipsTheGap() = scenario {
        val (id, member) = group()
        owner.send(id, MAIN, "Before")
        syncAll()
        owner.expel(id, member)
        syncAll()
        assertTrue(hans.groupView(id).closed)
        reopen()
        owner.send(id, MAIN, "Absent")
        owner.inviteMember(id, member)
        syncAll()
        val invitation = hans.groupView(id)
        assertFalse(invitation.closed)
        assertFalse(invitation.joined)
        assertFails { hans.send(id, MAIN, "Early") }
        owner.send(id, MAIN, "Still waiting")
        syncAll()
        hans.join(id)
        syncAll()
        owner.send(id, MAIN, "After")
        syncAll()
        assertEquals(listOf("Before", "After"), hans.posts(id).map { it.text })
    }

    @Test
    fun claimedBeforeDeadlineSurvivesCreatorsLateReturn() = scenario {
        val id = owner.invite()
        val code = owner.view().requests.single().invite!!
        owner.sync()
        val joined = hans.connect(code)
        hans.sync()
        clock += 16 * 60_000
        reopen()
        assertNull(owner.view().requests.single().invite)
        syncAll()
        val safety = assertNotNull(owner.view().requests.single { it.id == id }.fingerprint)
        assertEquals(safety, hans.view().requests.single { it.id == joined }.fingerprint)
        assertTrue(owner.view().chats.isEmpty())
        owner.approve(id)
        hans.approve(joined)
        syncAll()
        assertEquals("Hans", owner.groupView(id).name)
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
        hans.connect(code)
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
}
