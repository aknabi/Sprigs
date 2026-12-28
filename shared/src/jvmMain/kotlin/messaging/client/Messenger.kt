package messaging.client

import messaging.relay.RelayPeer

/**
 * One serialized worker per installation. The public view never contains mailbox or device secrets.
 */
class Messenger(
    private val vault: Vault,
    private val port: Int = 8789,
    defaultRelay: String = "http://127.0.0.1:$port",
    private val now: () -> Long = System::currentTimeMillis,
    private val alerts: AlertWindows = AlertWindows(wall = now),
    private val kept: Parts = NoParts,
) {
    private var db =
        try {
            vault.load()?.let {
                json.fromJson(it.decodeToString(), Account::class.java).also { x ->
                    check(x.version == 1)
                }
            } ?: Account()
        } catch (e: Exception) {
            throw VaultFailure(e)
        }
    private val initialOrigin = relayOrigin(defaultRelay)

    init {
        prepareRoutes()

        if (db.name.isNotEmpty() && db.signing == null) {
            db.signing = SigningKey.generate()
            commit()
        }
    }

    private fun prepareRoutes() {
        // A build-time default only seeds a new profile. Never migrate legacy mailboxes
        // to an unrelated service when installing an update or restoring a backup.
        val legacy = "http://127.0.0.1:$port"
        if (db.primaryRelay.isEmpty())
            db.primaryRelay =
                if (db.contacts.isEmpty() && db.name.isEmpty()) initialOrigin else legacy
        db.contacts.filter { it.origin.isEmpty() }.forEach { it.origin = legacy }
        for (origin in db.contacts.map { it.origin }.toSet() + db.primaryRelay) {
            if (db.relays.none { it.origin == origin }) db.relays.add(Relay(relayOrigin(origin)))
        }
    }

    private fun route(origin: String) = db.relays.first { it.origin == origin }

    private fun checkedOrigin(raw: String): String {
        val origin = relayOrigin(raw)
        val address = endpoint(origin)
        if (db.relays.any { it.paused && endpoint(it.origin) == address }) throw RelayPaused()
        return origin
    }

    /** Local only. Never ask an old domain for permission to stop using it. */
    fun pauseRelay(origin: String, paused: Boolean) {
        requireNormal()
        val address = endpoint(route(origin).origin)
        val affected = db.relays.filter { endpoint(it.origin) == address }
        val origins = affected.map { it.origin }.toSet()
        affected.forEach { it.setDeliveryPaused(paused) }
        unavailable = unavailable - origins
        if (paused) {
            for (p in db.contacts.filter { it.origin in origins }) {
                p.offer = ""
                p.offerUntil = 0L
                endGrant(p)
            }
        }
        commit()
    }

    fun relayReport(raw: String, provider: String = ""): RelayReport? {
        requireNormal()
        val origin = checkedOrigin(raw)
        val info = RelayReport.read(origin) ?: return null
        val relay = db.relays.find { it.origin == origin && it.status == "active" }
        if (relay == null || provider !in info.push) return info
        val registered =
            runCatching { readInfo(origin, relay.token(db))?.get("registered")?.asString }
                .getOrNull()
        return info.withRegistration(registered)
    }

    fun discover(raw: String): Enrollment {
        requireNormal()
        return Relay(checkedOrigin(raw)).start()
    }

    fun enroll(
        raw: String,
        mode: String,
        ticket: String = "",
        email: String = "",
        code: String = "",
    ): Enrollment {
        requireNormal()
        val origin = checkedOrigin(raw)
        val r =
            db.relays.find { it.origin == origin }
                ?: Relay(origin).also {
                    db.relays.add(it)
                    commit()
                }
        val response =
            r.enroll(mode, ticket.trim(), email.trim(), code.trim(), db.signing!!)
        if (response.status == "active") r.reached()
        commit()
        return response
    }

    fun selectRelay(origin: String) {
        requireNormal()
        val relay = route(origin)
        relay.requireEnabled()
        check(relay.status == "active" || origin == initialOrigin)
        db.primaryRelay = origin
        commit()
    }

    fun sponsor(id: String, origin: String) {
        requireNormal()
        val c = contact(id)
        check(c.identityKey.isNotEmpty() && c.phase == Phase.CONNECTED && !chat(id).hidden)
        route(c.origin).requireEnabled()
        val r = route(origin)
        r.token(db)
        val ticket = r.request("sponsor", mapOf("identity" to c.identityKey)).ticket
        require(ticket.length == 43)
        send(id, MAIN, "sprigs://relay/" + encode(origin.encodeToByteArray()) + "/" + ticket)
    }

    val identity
        get() = db.signing?.id.orEmpty()

    fun exportDevice(): Transfer {
        check(db.mls == null)
        requireNormal()
        check(db.name.isNotBlank())
        // Hidden history requires a second, explicit authorization.
        check(!view().hasPin)
        return Archive.seal(snapshot())
    }

    fun exportProtectedDevice(pin: String): Transfer {
        check(db.mls == null)
        requireNormal()
        check(db.name.isNotBlank() && unlock(pin))
        try {
            check(access == Access.HIDDEN)
            return Archive.seal(snapshot())
        } finally {
            lock()
        }
    }

    fun restoreDevice(bytes: ByteArray, recovery: String) {
        requireNormal()
        check(db.name.isEmpty() && db.contacts.isEmpty())
        val restored = Archive.open(bytes, recovery)
        check(restored.mls == null)
        restored.deviceLock = false
        endTemporaryAlerts()
        db = restored
        prepareRoutes()
        commit()
    }

    private var revision = 0L
    private var lastAlertEpoch = alerts.generation()
    val revisionNumber
        get() = if (lastAlertEpoch != alerts.generation()) -1L else revision

    private var unavailable = emptySet<String>()
    private var access = Access.NORMAL

    private fun copyAccount() = json.fromJson(json.toJson(db), Account::class.java)

    private fun snapshot(): Account {
        val target = if (access == Access.HIDDEN) copyAccount() else db
        target.protection?.seal(target)
        return target
    }

    /**
     * Storage refused a change. What is in memory may hold a message that a restart won't know, so
     * nothing leaves here and nothing more is stored. A new one starts from what is stored.
     */
    var refused = false
        private set

    private fun commit() {
        if (refused) throw VaultFailure(IllegalStateException("refused before"))
        try {
            vault.save(json.toJson(snapshot()).encodeToByteArray())
            revision++
        } catch (e: Exception) {
            refused = true
            throw VaultFailure(e)
        }
    }

    private fun contact(id: String) = db.contacts.first { it.id == id }

    private fun chat(id: String) = db.chats.first { it.id == id }

    private val messages = MessageRules(now)

    private fun visible(c: Chat, t: Topic) =
        access != Access.EMPTY && (c.hidden || t.hidden) == (access == Access.HIDDEN)

    private fun allowed(c: Chat) =
        c.joined &&
            !c.closed &&
            (if (!c.group) contact(c.id).phase == Phase.CONNECTED
            else c.owner || contact(c.host).phase == Phase.CONNECTED) &&
            (c.group || replacement(c.id) == null)

    // A code to hand to anyone. One made as an answer to a message request is for that person.
    private fun own(c: Contact) =
        c.invite.isNotEmpty() && !c.setup.startsWith("sprf.") && c.source != Source.HANDLE.name

    private fun requireNormal() = check(access == Access.NORMAL)

    fun view(): InboxView {
        lastAlertEpoch = alerts.generation()
        val chats =
            db.chats
                .mapNotNull { c ->
                    val rows = c.topics.filter { visible(c, it) }
                    if (rows.isEmpty()) return@mapNotNull null
                    val result = Chat(c.id, c.name, c.group)
                    result.joined = c.joined
                    result.closed = c.closed
                    result.me = c.me
                    result.hidden = c.hidden
                    result.host = c.host
                    result.origin = c.origin
                    result.members.addAll(c.members)
                    result.topics.clear()
                    result.topics.addAll(rows)
                    // Detach UI state from the writer even when a background poll arrives.
                    json.fromJson(json.toJson(result), Chat::class.java).also {
                        it.isMls = c.mls != null
                        it.mlsDirect = c.mls?.direct == true
                        it.awaitingWelcome = !c.joined && c.mls?.checkpoint != null
                        // A hidden topic also shows its visible chat in the hidden inbox. What this
                        // profile knows about the person stays in the inbox the chat belongs to.
                        // Only the nickname comes along. Without it, two people of the same name
                        // would look alike there, and a message could go to the wrong one.
                        val home = c.hidden == (access == Access.HIDDEN)
                        it.local = home
                        it.nick = c.nick
                        if (home) {
                            it.note = c.note
                            it.offered = c.offered
                        }
                        it.photo = c.photo
                        it.knows = db.nameIn(c)
                        if (c.hidden) it.alertUntil = alerts.until(c.id, null)
                        it.topics.forEach { topic ->
                            if (c.hidden || topic.hidden || topic.muted)
                                topic.alertUntil = alerts.until(c.id, topic.id)
                            if (topic.alias.isNotBlank()) topic.title = topic.alias
                        }
                        it.deliveryPaused = db.relays.any { r -> r.paused && r.origin == c.origin }
                        it.deliveryOffline = c.origin in unavailable
                        if (!c.group) {
                            val peer = contact(c.id)
                            it.federated = peer.setup.startsWith("sprf.")
                            it.safety = peer.state?.fingerprint.orEmpty()
                            if (home) {
                                it.source =
                                    Source.entries.firstOrNull { s -> s.name == peer.source }
                                        ?: if (peer.via != null) Source.INVITE else Source.UNKNOWN
                                it.via = peer.via
                                it.inviteId = peer.inviteId
                                it.added = peer.created
                                it.approvedAt = peer.approvedAt
                                if (access == Access.NORMAL) it.acceptedHistory = c.past.toList()
                                it.told =
                                    peer.told?.let { t ->
                                        Told(
                                            t.name,
                                            t.photo,
                                            t.at,
                                            waits = peer.queue.any { e -> e.id == t.event },
                                        )
                                    }
                            }
                            it.replacing = replacement(c.id) != null
                            it.renewalDue = (peer.state?.accepted?.size ?: 0) >= 15000
                            if (access == Access.NORMAL && !c.closed) {
                                it.canLink = peer.offerUntil > now() && peer.offer.isNotBlank()
                                val grant = peer.grant
                                if (grant != null && permitted(peer, grant)) {
                                    val source = chat(grant.chat)
                                    it.linkedLabel =
                                        source.name +
                                            " · " +
                                            source.topic(grant.topic).title.ifBlank { "Main" }
                                }
                            }
                        }
                    }
                }
                .sortedByDescending { it.newest }
        val requests =
            if (access != Access.NORMAL) emptyList()
            else
                db.contacts
                    .filter { c ->
                        c.blocked ||
                            (!c.removed &&
                                !c.closing &&
                                c.phase != Phase.CONNECTED &&
                                db.chats.none { it.id == c.id })
                    }
                    .map { c ->
                        Request(
                            c.id,
                            c.name,
                            c.phase,
                            c.state?.fingerprint,
                            c.invite.takeIf {
                                own(c) && c.state?.secret == null && now() < c.expires
                            },
                            c.expires,
                            route(c.origin).paused,
                            c.origin in unavailable,
                            c.replaces,
                            c.origin,
                            c.via,
                            own(c),
                            c.created,
                            c.state?.secret != null,
                        )
                    }
        return InboxView(
            db.name,
            chats,
            requests,
            db.pins.primary.isNotEmpty(),
            db.deviceLock,
            access,
            chats.any { it.deliveryOffline } ||
                requests.any { it.phase != Phase.BLOCKED && it.deliveryOffline },
            revision,
            if (access == Access.NORMAL)
                db.relays.map {
                    RelayView(
                        it.origin,
                        it.name,
                        it.status,
                        it.keys.id,
                        it.origin == db.primaryRelay,
                        it.paused,
                    )
                }
            else emptyList(),
            identity,
            if (access == Access.NORMAL) route(db.primaryRelay).introCount else 0,
            canTransfer = db.mls == null,
            invites =
                if (access != Access.NORMAL) emptyList()
                else
                    db.invites
                        .sortedByDescending { it.created }
                        .map {
                            InviteView(
                                it.id,
                                it.code,
                                it.label,
                                it.used,
                                it.uses,
                                if (it.until > 0) it.until else it.created + it.seconds * 1000,
                                it.state,
                                it.origin,
                            )
                        },
            pendingInvites =
                if (access != Access.NORMAL) emptyList()
                else waiting().map { Invitation(it.code, it.origin) },
            quiet = if (access == Access.NORMAL) db.quiet ?: Quiet() else Quiet(),
            voiceDays = if (access == Access.NORMAL) db.voiceDays else 0,
            photo = if (access == Access.NORMAL) db.photo else "",
            history = if (access == Access.NORMAL) names() else emptyList(),
        )
    }

    private fun directory(): HandleClient {
        requireNormal()
        check(db.name.isNotBlank())
        val relay = route(db.primaryRelay)
        relay.requireEnabled()
        return HandleClient(relay, db, ::commit)
    }

    fun handleInbox() = directory().list().also { updateIntroCount(it.notes.size) }

    fun claimHandle(name: String, mode: String, expected: HandleInbox? = null) =
        directory().claim(name, mode, expected)

    fun findHandle(name: String) = directory().lookup(name)

    fun introduce(result: HandleResult, text: String = "") = directory().send(result, text)

    fun replyToRequest(item: FirstContact, text: String) {
        answer(item, Answer.Message(text))
    }

    fun retryResponse(item: FirstContact) = answer(item, Answer.Retry)

    fun dismissRequest(item: FirstContact, block: Boolean = false) =
        directory().dismiss(item, block)

    fun acceptInvitation(item: FirstContact): String {
        val service = directory()
        val setup = service.join(item)
        val id =
            db.contacts.firstOrNull { it.setup == setup && !it.removed }?.id
                ?: install(setup, "", 0, source = Source.HANDLE)
        commit()
        service.dismiss(item, false)
        requestProcessed()
        return id
    }

    fun inviteFromRequest(item: FirstContact): String = checkNotNull(answer(item, Answer.Invite))

    private fun answer(item: FirstContact, choice: Answer): String? {
        val id =
            directory().respond(item, choice) { reply ->
                install(reply.setup, reply.code, reply.expires * 1000, source = Source.HANDLE)
            }
        requestProcessed()
        return id
    }

    private fun requestProcessed() {
        val relay = route(db.primaryRelay)
        relay.lastIntroPoll = 0L
        updateIntroCount((relay.introCount - 1).coerceAtLeast(0))
    }

    private fun updateIntroCount(count: Int) {
        val relay = route(db.primaryRelay)
        if (relay.introCount != count) {
            relay.introCount = count
            revision++
        }
    }

    // Only poll an opted-in directory while the normal inbox is active.
    // Request counts are separate from unread messages and system notifications.
    fun pollIntroductions() {
        if (access != Access.NORMAL) return
        val relay = route(db.primaryRelay)
        val now = System.nanoTime()
        if (
            relay.directory?.active != true ||
                relay.paused ||
                relay.deferred() ||
                (relay.lastIntroPoll != 0L && now - relay.lastIntroPoll < 15_000_000_000L)
        )
            return
        relay.lastIntroPoll = now
        try {
            updateIntroCount(directory().count())
        } catch (e: VaultFailure) {
            throw e
        } catch (_: Exception) {
            /* A directory outage must not interrupt private messages. */
        }
    }

    fun profile(name: String) {
        requireNormal()
        val label = name.trim()
        require(
            label.length in 1..40 &&
                label.none { it.isISOControl() } &&
                label.encodeToByteArray().size <= 120
        )
        if (db.name.isNotEmpty() && db.name != label) {
            // A rename tells nobody either.
            setIdentity(label, db.photo, Card(db.name, db.photo))
            return
        }
        if (db.signing == null) db.signing = SigningKey.generate()
        db.name = label
        commit()
    }

    fun setDeviceLock(value: Boolean) {
        requireNormal()
        db.deviceLock = value
        commit()
    }

    fun invite(): String = add(inviteCode(), true)

    /**
     * Accepts exactly what [parseInvitation] accepts. A link names its service, so use that one
     * without changing the default, and refuse an [origin] that says otherwise.
     */
    fun connect(code: String, origin: String = ""): String {
        val item = parseInvitation(code) ?: throw InvalidInvitation()
        val named = item.origin.ifEmpty { origin }
        if (origin.isNotEmpty() && endpoint(origin) != endpoint(named)) throw InvalidInvitation()
        val relay =
            if (named.isEmpty()) route(db.primaryRelay)
            else registered(named) ?: throw InvalidInvitation()
        val id =
            if (item.reusable) claim(relay, item.code) else add(item.code, false, relay = relay)
        // The same characters on another service are a different invitation.
        if (db.pendingInvites.removeAll { it.code == item.code && service(it) == endpoint(relay.origin) })
            commit()
        return id
    }

    private fun service(item: PendingInvite) = endpoint(item.origin.ifEmpty { db.primaryRelay })

    private fun same(item: PendingInvite, code: String, origin: String) =
        item.code == code &&
            service(item) == endpoint(origin.ifEmpty { db.primaryRelay })

    private fun registered(origin: String): Relay? {
        val address = endpoint(origin)
        return db.relays.firstOrNull { it.status == "active" && endpoint(it.origin) == address }
    }

    private fun claim(relay: Relay, code: String): String {
        requireNormal()
        check(db.name.isNotBlank())
        relay.requireEnabled()
        val setup = InviteClient(relay, db).claim(code)
        // The relay repeats a claim for the same device. Never revive a removed contact.
        db.contacts.firstOrNull { it.setup == setup }?.let {
            if (it.removed) throw InvalidInvitation()
            return it.id
        }
        val id = install(setup, "", 0, relay.origin, Source.JOINED)
        commit()
        return id
    }

    private fun waiting() = db.pendingInvites.filter { now() - it.since < 2592000000L }

    /**
     * True for a setup that was opened and left. It has no name, no signing key, no contact and no
     * invitation waiting for review, so using it again loses nothing.
     */
    val vacant
        get() =
            access == Access.NORMAL &&
                db.name.isEmpty() &&
                db.signing == null &&
                db.mls == null &&
                db.contacts.isEmpty() &&
                db.chats.isEmpty() &&
                db.invites.isEmpty() &&
                db.relays.all { it.status == "new" } &&
                waiting().isEmpty()

    /**
     * Hold opened invitations in this profile until its owner reviews them, newest first. This also
     * works before the profile has a name. A new one never pushes out another.
     */
    fun holdInvitation(code: String, origin: String) {
        requireNormal()
        require(validInvitation(code))
        val service = if (origin.isEmpty()) "" else relayOrigin(origin)
        val others = waiting().filterNot { same(it, code, service) }
        if (others.size >= 8) throw InviteLimit()
        db.pendingInvites.clear()
        db.pendingInvites.add(PendingInvite(code, service, now()))
        db.pendingInvites.addAll(others)
        commit()
    }

    fun dropInvitation(code: String, origin: String) {
        requireNormal()
        if (db.pendingInvites.removeAll { same(it, code, origin) }) commit()
    }

    /**
     * Withdraw every code that could still reach this profile. Returns when each one the service
     * did not confirm will end by itself. A code that was just used is a request, not an
     * invitation.
     */
    fun withdrawInvitations(): List<Long> {
        requireNormal()
        val left = mutableListOf<Long>()
        for (item in db.invites.filter { it.state == "open" || it.state == "creating" }) {
            try {
                val client = InviteClient(route(item.origin), db)
                try {
                    client.revoke(item)
                } catch (e: InvalidInvitation) {
                    if (!client.gone(item)) throw e
                }
            } catch (e: VaultFailure) {
                throw e
            } catch (_: Exception) {
                route(item.origin).expires = 0
                left.add(if (item.until > 0) item.until else item.created + item.seconds * 1000)
            }
        }
        for (c in db.contacts) {
            if (c.invite.isEmpty() || c.state?.secret != null || c.closing || now() >= c.expires)
                continue
            try {
                route(c.origin).pair(db, c.invite, "cancel")
                c.removed = true
                forget(c)
            } catch (e: VaultFailure) {
                throw e
            } catch (_: Exception) {
                route(c.origin).expires = 0
                left.add(c.expires)
            }
        }
        commit()
        return left
    }

    /** Which already registered service an invitation would use. Local only. */
    fun invitationService(item: Invitation): String? {
        requireNormal()
        if (item.origin.isEmpty()) return db.primaryRelay
        return registered(item.origin)?.origin
    }

    fun createInvitation(label: String, uses: Int, seconds: Long): String {
        requireNormal()
        check(db.name.isNotBlank())
        val text = label.trim()
        require(
            text.length <= 40 &&
                text.none { it.isISOControl() } &&
                uses in 1..MAX_INVITE_USES &&
                seconds in inviteSeconds.first()..inviteSeconds.last()
        )
        val relay = route(db.primaryRelay)
        relay.requireEnabled()
        if (RelayReport.read(relay.origin)?.contacts != true) throw InvitesUnsupported()
        val item =
            ContactInvite(
                java.util.UUID.randomUUID().toString().replace("-", ""),
                inviteCode(REUSABLE_CODE),
                text,
                uses,
                seconds,
                relay.origin,
                now(),
            )
        // Save first. A lost response is repeated with the same ID and code.
        db.invites.add(item)
        commit()
        try {
            InviteClient(relay, db).register(item)
        } catch (e: InvalidInvitation) {
            db.invites.remove(item)
            commit()
            throw e
        } catch (e: InviteLimit) {
            db.invites.remove(item)
            commit()
            throw e
        }
        commit()
        return item.id
    }

    fun revokeInvitation(id: String) {
        requireNormal()
        val item = db.invites.first { it.id == id }
        InviteClient(route(item.origin), db).revoke(item)
        commit()
    }

    fun refreshInvitations() {
        requireNormal()
        for (relay in db.relays) relay.lastInvitePoll = 0
        syncInvitations()
    }

    // Runs beside mailbox sync. A failure here never delays a private chat.
    private fun syncInvitations() {
        val clock = System.nanoTime()
        for (relay in db.relays) {
            if (db.invites.none { it.origin == relay.origin } || relay.paused || relay.deferred())
                continue
            if (relay.lastInvitePoll != 0L && clock - relay.lastInvitePoll < 8_000_000_000L)
                continue
            relay.lastInvitePoll = clock
            try {
                val changed =
                    InviteClient(relay, db).sync(db.invites) { setup, item ->
                        if (db.contacts.none { it.setup == setup }) {
                            contact(install(setup, "", 0, relay.origin, Source.INVITE)).run {
                                via = item.label
                                inviteId = item.id
                            }
                            commit()
                        }
                    }
                if (changed) commit()
            } catch (e: VaultFailure) {
                throw e
            } catch (_: Exception) {
                /* The next poll repeats the same requests. */
            }
        }
    }

    /** Local only. Never read by messages, cards, linked browsers or the relay client. */
    fun note(chat: String, text: String) {
        val c = chat(chat)
        val value = text.trim()
        check(!c.group && access != Access.EMPTY && c.hidden == (access == Access.HIDDEN))
        require(value.length <= 2000)
        if (c.note == value) return
        c.note = value
        commit()
    }

    /** Local only, like [note]. Blank brings the person's own name back. */
    fun nickname(chat: String, text: String) {
        val c = chat(chat)
        val value = text.trim().let { if (it == c.name) "" else it }
        check(!c.group && access != Access.EMPTY && c.hidden == (access == Access.HIDDEN))
        require(value.length <= MAX_NICKNAME && value.none { it.isISOControl() })
        if (c.nick == value) return
        c.nick = value
        commit()
    }

    private fun names() =
        (db.history.map { null to it } +
                db.chats
                    .filter { !it.group && !it.hidden }
                    .flatMap { c -> c.past.map { c.called to it } })
            .sortedByDescending { it.second.at }

    /**
     * Local only. Contacts keep what they know until [shareCard]. [was] is what the editor started
     * from. False means that another choice was saved since, and that one stands.
     */
    fun setIdentity(name: String, photo: String, was: Card): Boolean {
        requireNormal()
        val label = name.trim()
        require(Card.validName(label) && Card.validPhoto(photo))
        if (db.name != was.name || db.photo != was.photo) return false
        val t = now()
        if (label != db.name) db.history.log(NameChange(t, NameChange.NAME, db.name, label))
        if (photo != db.photo)
            db.history.log(NameChange(t, NameChange.PHOTO, photo = photo.isNotEmpty()))
        if (label != db.name) db.keepNames()
        db.name = label
        db.photo = photo
        commit()
        return true
    }

    /**
     * Exactly these visible contacts get exactly the [shown] name and photo. False means that one of
     * them changed since, and nobody got anything.
     */
    fun shareCard(ids: Set<String>, shown: Card): Boolean {
        requireNormal()
        val chats = db.chats.filter { it.id in ids && !it.group && !it.hidden && allowed(it) }
        if (ids.isEmpty() || chats.size != ids.size) return false
        if (db.name != shown.name || db.photo != shown.photo) return false
        require(Card.validName(db.name))
        val body = Card(db.name, db.photo).body()
        check(body.encodeToByteArray().size <= 12000)
        for (c in chats) {
            val event = Event("card", id = id(), body = body)
            // One that hasn't left yet is replaced, so only the newest choice goes out.
            contact(c.id).queue.removeAll { it.type == "card" }
            distribute(c, event)
            contact(c.id).told = Told(db.name, db.photo.isNotEmpty(), now(), event.id)
        }
        db.history.log(
            NameChange(
                now(),
                NameChange.SENT,
                to = db.name,
                photo = db.photo.isNotEmpty(),
                count = chats.size,
            )
        )
        commit()
        return true
    }

    /** The name members of a new group with these contacts would see. */
    fun nameFor(ids: Set<String>) = db.nameFor(ids)

    fun clearNames() {
        requireNormal()
        db.history.clear()
        db.chats.filter { !it.group && !it.hidden }.forEach { it.past.clear() }
        commit()
    }

    // The newest one waits for its reader. One that changes nothing ends it.
    private fun offer(c: Chat, body: String) {
        val card = Card.read(body, now()) ?: return
        // A hidden chat may be sealed now, so its present photo is unknown. Keep the card then.
        if (!c.hidden && card.name == c.name && card.photo == c.photo) c.offered = null
        else c.offered = card
    }

    /** False if this very card no longer waits here. A newer one must be looked at first. */
    fun answerCard(chat: String, shown: Card, use: Boolean): Boolean {
        val c = db.chats.firstOrNull { it.id == chat && !it.group } ?: return false
        if (access == Access.EMPTY || c.hidden != (access == Access.HIDDEN) || !allowed(c)) return false
        val card = c.offered
        if (card == null || card.id != shown.id) return false
        if (use) {
            val t = now()
            if (card.name != c.name)
                c.past.log(NameChange(t, NameChange.CONTACT, c.name, card.name))
            val photo = if (card.nameOnly) c.photo else card.photo
            if (photo != c.photo)
                c.past.log(NameChange(t, NameChange.CONTACT_PHOTO, photo = photo.isNotEmpty()))
            c.name = card.name
            contact(c.id).name = card.name
            c.photo = photo
        }
        c.offered = null
        commit()
        return true
    }

    private fun replacement(id: String) =
        db.contacts.firstOrNull { !it.removed && it.replaces == id && it.phase != Phase.CLOSED }

    private fun canReplace(old: Contact): Boolean {
        if (
            old.phase != Phase.CONNECTED ||
                old.identityKey.isBlank() ||
                old.state?.pending != null ||
                old.queue.isNotEmpty()
        )
            return false
        if (db.chats.none { it.id == old.id && !it.hidden && !it.closed }) return false
        if (db.contacts.any { it.grant?.chat == old.id || (it.id == old.id && it.grant != null) })
            return false
        return db.chats.none {
            it.group && !it.closed && (it.host == old.id || it.members.any { m -> m.id == old.id })
        }
    }

    /** Explicitly replace one direct session. The old service need not respond or even exist. */
    fun reconnect(id: String, code: String? = null): String {
        requireNormal()
        check(canReplace(contact(id)) && replacement(id) == null)
        val invitation = if (code == null) inviteCode() else quickCode(code)
        return add(invitation, code == null, id)
    }

    // A replacement always runs on the default service with a one-time code.
    private fun quickCode(raw: String): String {
        val item = parseInvitation(raw)
        if (
            item == null ||
                item.reusable ||
                item.origin.isNotEmpty() && endpoint(item.origin) != endpoint(db.primaryRelay)
        )
            throw InvalidInvitation()
        return item.code
    }

    private fun activateReplacement(fresh: Contact, old: Contact) {
        val history = chat(old.id)
        if (old.origin != fresh.origin) {
            // A historical attachment must never send a hash or a device credential to a new host.
            for (topic in history.topics) for (post in topic.posts) {
                if (post.originalRelay == null) post.originalRelay = old.origin
            }
        }
        val stagedId = fresh.id
        fresh.id = old.id
        fresh.replaces = null
        // The person was added when the first connection was made.
        fresh.source = old.source
        fresh.via = old.via
        fresh.inviteId = old.inviteId
        fresh.created = old.created
        old.id = stagedId
        old.removed = true
        forget(old)
        old.setup = ""
        old.person = ""
        old.identityKey = ""
    }

    private fun add(
        code: String,
        creating: Boolean,
        replaces: String? = null,
        relay: Relay = route(db.primaryRelay),
    ): String {
        requireNormal()
        check(db.name.isNotBlank())
        val setup = relay.pair(db, code, if (creating) "invite" else "join")
        val id =
            install(
                setup,
                if (creating) code else "",
                now() + 15 * 60 * 1000,
                relay.origin,
                if (creating) Source.CODE else Source.JOINED,
            )
        contact(id).replaces = replaces
        commit()
        return id
    }

    private fun install(
        setup: String,
        code: String,
        expires: Long,
        origin: String = db.primaryRelay,
        source: Source,
    ): String {
        if (db.contacts.any { it.setup == setup }) throw InvalidInvitation()
        val c = Contact()
        c.setup = setup
        c.origin = origin
        c.source = source.name
        c.created = now()
        c.state = RelayPeer(setup, port).snapshot()
        if (code.isNotEmpty()) {
            c.invite = code
            c.expires = expires
        }
        db.contacts.add(c)
        return c.id
    }

    fun approve(id: String) {
        requireNormal()
        val c = contact(id)
        route(c.origin).requireEnabled()
        check(c.phase == Phase.VERIFY && c.state?.fingerprint != null)
        c.replaces?.let { target ->
            val old = contact(target)
            check(canReplace(old) && old.identityKey == c.identityKey)
        }
        c.approving = true
        c.approvedAt = now()
        commit()
    }

    private fun withdraw(c: Contact) {
        replacement(c.id)?.let { withdraw(it) }
        stopLinks(c.id)
        c.removed = true
        c.queue.clear()
        c.closing = c.state?.ended == false && (c.state?.secret != null || c.invite.isNotEmpty())
        if (!c.closing) forget(c)
        db.chats.removeAll { it.id == c.id }
        groups.detach(c.id)
    }

    private fun forget(c: Contact) {
        c.closing = false
        c.state = null
        c.invite = ""
        c.queue.clear()
    }

    fun remove(id: String, block: Boolean = false) {
        requireNormal()
        val c = contact(id)
        check(db.chats.none { it.id == id && it.hidden })
        alerts.forget(id)
        c.blocked = block
        withdraw(c)
        commit()
    }

    fun unblock(id: String) {
        requireNormal()
        val c = contact(id)
        check(c.blocked)
        c.blocked = false
        commit()
    }

    private fun reconcile(c: Contact) {
        val state = c.state ?: return
        if (state.ended) {
            stopLinks(c.id)
            db.chats.find { it.id == c.id }?.closed = true
            groups.detach(c.id)
            c.queue.clear()
            return
        }
        if (c.removed) return
        val card = state.theirName ?: return
        if (!card.startsWith("sp2.")) {
            // Previous releases never proved ownership of the display card.
            // Retain already-approved histories, never admit an unsigned new peer.
            if (c.identityKey.isNotEmpty() || c.person.isEmpty()) withdraw(c)
            return
        }
        val checked =
            runCatching { checkCard(card, state.fingerprint!!, c.setup.split('.')[3]) }.getOrNull()
        if (checked == null) {
            withdraw(c)
            return
        }
        val (key, label) = checked
        val who = digest(decode(key))
        val old = c.replaces?.let { target -> contact(target) }
        if (old != null && (!canReplace(old) || old.identityKey != key)) {
            withdraw(c)
            return
        }
        if (
            who == identity ||
                (c.identityKey.isNotEmpty() && c.identityKey != key) ||
                db.contacts.any {
                    it !== c &&
                        it !== old &&
                        it.replaces != c.id &&
                        it.person == who &&
                        (it.blocked || (!it.removed && it.phase != Phase.CLOSED))
                }
        ) {
            withdraw(c)
            return
        }
        c.invite = ""
        c.identityKey = key
        c.person = who
        if (c.phase != Phase.CONNECTED) {
            c.name = label
            c.introduced = label
        } else {
            if (old != null) activateReplacement(c, old)
            val chat =
                db.chats.find { it.id == c.id } ?: Chat(c.id, label).also { db.chats.add(it) }
            // Earlier releases sign and send a changed name to everyone. It waits like a card, and
            // says nothing about the photo.
            if (label == chat.name) {
                if (label != c.introduced && chat.offered?.nameOnly == true) chat.offered = null
            } else if (label != c.introduced && (c.introduced.isNotEmpty() || old != null))
                if (Card.validName(label))
                    chat.offered = Card(label, at = now(), id = id(), nameOnly = true)
            c.introduced = label
            c.name = chat.name
            chat.origin = c.origin
        }
    }

    /**
     * Persist the peer's accepted digest, application change and pending deliveries before relay
     * ACK.
     */
    fun sync() {
        if (refused) throw VaultFailure(IllegalStateException("refused before"))
        for (peer in db.contacts) {
            val g = peer.grant ?: continue
            if (!permitted(peer, g)) {
                endGrant(peer)
                commit()
            }
        }
        syncInvitations()
        val failed = mutableSetOf<String>()
        // Give working services a turn before retrying previously unreachable ones.
        for (c in db.contacts.sortedBy { it.origin in unavailable }) {
            if (c.state == null || c.state?.ended == true || replacement(c.id) != null) continue
            val relay = route(c.origin)
            if (relay.paused) continue
            if (relay.deferred()) {
                failed.add(c.origin)
                continue
            }
            var authenticated = false
            try {
                val token = relay.token(db)
                authenticated = true
                if (
                    !c.closing &&
                        c.invite.isNotEmpty() &&
                        c.state?.secret == null &&
                        now() >= c.expires
                ) {
                    // Local time hides the code. Only an explicit relay answer can retire the keys.
                    if (relay.invitationStatus(db, c.invite) == "expired") {
                        withdraw(c)
                        forget(c)
                        commit()
                        continue
                    }
                }
                val peer =
                    RelayPeer(
                        c.setup,
                        port,
                        c.state,
                        origin = relayOrigin(c.origin),
                        device = token,
                        checkpoint = { state ->
                            c.state = state
                            reconcile(c)
                            commit()
                        },
                        receiveText = { packet -> receive(c, packet.body) },
                        sentText = {
                            if (c.queue.isNotEmpty()) c.queue.removeAt(0)
                            markSent()
                        },
                    )
                if (c.closing) {
                    if (
                        c.state?.secret == null &&
                            c.invite.isNotEmpty() &&
                            relay.pair(db, c.invite, "cancel") == "claimed"
                    ) {
                        // A claim raced with cancellation. Wait for the hello so we can
                        // decline without ever sharing a name or an approval.
                        peer.sync()
                        if (c.state?.secret == null) continue
                    }
                    peer.disconnect()
                    relay.reached()
                    forget(c)
                    commit()
                    continue
                }
                peer.sync(db.name) { session, sender ->
                    db.signing!!.card(session, sender, db.name)
                }
                relay.reached()
                if (c.removed || c.state?.ended == true) continue
                if (c.approving && c.state?.approved == false) peer.approve()
                if (c.phase == Phase.CONNECTED) {
                    while (c.queue.isNotEmpty()) {
                        val event = c.queue.first()
                        peer.send("", json.toJson(event), event.file?.hash)
                    }
                }
            } catch (e: VaultFailure) {
                throw e
            } catch (e: Exception) {
                relay.expires = 0
                if (
                    !authenticated ||
                        e is java.net.UnknownHostException ||
                        e is java.net.SocketException ||
                        e is java.net.SocketTimeoutException ||
                        e is javax.net.ssl.SSLException
                )
                    relay.deferSync()
                failed.add(c.origin)
            }
        }
        for (chat in db.chats.filter { it.mls != null && !it.closed }) {
            val service = route(chat.origin)
            if (service.paused || service.deferred()) continue
            try {
                secure.sync(chat, service, ::commit)
            } catch (e: VaultFailure) {
                throw e
            } catch (_: Exception) {
                service.expires = 0
                failed.add(chat.origin)
            }
        }
        if (unavailable != failed) {
            unavailable = failed
            revision++
        }
        cleanVoices()
        sweepParts()
    }

    private fun markSent() {
        val waiting = db.contacts.flatMap { it.queue }.map { it.id }.toSet()
        for (c in db.chats) for (t in c.topics) for (m in t.posts) {
            if (c.mls == null && m.pending && m.id !in waiting) m.pending = false
        }
    }

    private val secure
        get() = MlsDelivery(db, messages)

    private val groups
        get() = GroupDelivery(db, messages)

    private fun distribute(c: Chat, event: Event) {
        if (c.mls != null) secure.post(c, event)
        else if (c.group) groups.distribute(c, event) else contact(c.id).queue.add(event)
    }

    fun createGroup(
        name: String,
        recipients: Set<String>,
        mls: Boolean = messaging.foundation.Engine.available,
        direct: Boolean = false,
    ): String {
        requireNormal()
        require(name.trim().length in 1..48 && recipients.size in 1..20)
        val g = Chat(id(), name.trim(), true)
        val people = recipients.map { contact(it) }
        g.shownAs = db.nameFor(recipients)
        g.origin = people.map { it.origin }.distinct().single()
        route(g.origin).requireEnabled()
        check(
            people.all {
                it.phase == Phase.CONNECTED && !chat(it.id).hidden && replacement(it.id) == null
            }
        )
        require(!direct || (mls && people.size == 1))
        if (mls) {
            require(people.none { it.setup.startsWith("sprf.") })
            secure.create(g, direct)
            people.forEach { secure.invite(g, it) }
        } else people.forEach { groups.invite(g, it) }
        db.chats.add(g)
        commit()
        return g.id
    }

    fun inviteMember(group: String, person: String) {
        requireNormal()
        check(!chat(group).hidden && !chat(person).hidden)
        route(chat(group).origin).requireEnabled()
        check(replacement(person) == null)
        if (chat(group).mls != null) secure.invite(chat(group), contact(person))
        else groups.invite(chat(group), contact(person))
        commit()
    }

    fun expel(group: String, person: String) {
        val g = chat(group)
        if (g.mls != null) secure.remove(g, person, true)
        else groups.remove(g, person, notify = true)
        commit()
    }

    fun join(group: String) {
        val g = chat(group)
        check(g.group && !g.joined && !g.closed && !g.owner)
        route(g.origin).requireEnabled()
        if (g.mls != null) secure.join(g)
        else {
            groups.distribute(g, Event("join", g.id))
            g.joined = true
        }
        commit()
    }

    fun leave(group: String) {
        val g = chat(group)
        if (g.mls != null) secure.leave(g, route(g.origin)) else groups.leave(g)
        commit()
    }

    private fun receive(c: Contact, body: String) {
        if (c.phase != Phase.CONNECTED) return
        // Reject malformed or unauthorized application events without freezing the rest of the
        // mailbox.
        val e =
            try {
                json.fromJson(body, Event::class.java)
            } catch (_: Exception) {
                return
            }
        if (e == null || !valid(e)) return
        val direct = chat(c.id)
        if (e.group.isEmpty()) {
            if (e.type.startsWith("link")) {
                receiveLinked(c, e)
                return
            }
            if (e.type == "card") {
                offer(direct, e.body)
                return
            }
            if (messages.apply(direct, e, c.id, c.name, false)) {
                if (
                    e.type != "text" ||
                        direct.topics.any { topic ->
                            topic.id == e.topic && topic.posts.any { it.id == e.id && !it.recalled }
                        }
                )
                    forward(direct, e, false)
            }
            return
        }
        if (e.type.startsWith("mls")) {
            if (messaging.foundation.Engine.available && !c.setup.startsWith("sprf.")) {
                // Invalid controls cannot change an existing chat to a weaker transport.
                runCatching { secure.receive(c, e, direct.hidden) }
            }
        } else if (db.chats.none { it.id == e.group && it.mls != null }) {
            groups.receive(c, e, direct.hidden)
        }
    }

    fun read(chat: String, topic: String, through: String? = null) {
        val c = chat(chat)
        val t = c.topic(topic)
        if (!visible(c, t) || t.unread == 0) return
        // A queued UI action must not read messages that arrived after its snapshot.
        val last =
            if (through == null) t.posts.lastIndex else t.posts.indexOfFirst { it.id == through }
        if (last < 0) return
        val shown = t.posts.subList(0, last + 1)
        if (shown.none { it.unread }) return
        shown.forEach { it.unread = false }
        commit()
    }

    fun draft(chat: String, topic: String, value: String) {
        val c = chat(chat)
        val t = c.topic(topic)
        if (!visible(c, t) || t.draft == value || !allowed(c)) return
        t.draft = value
        t.edited = if (value.isBlank()) 0L else now()
        commit()
    }

    // Reference the original only inside the same topic. Never copy text into the
    // reply, so local deletion, moves and recall also remove the quoted preview.
    fun reply(chat: String, topic: String, post: String) {
        val c = chat(chat)
        val t = c.topic(topic)
        check(visible(c, t) && allowed(c) && (post.isEmpty() || t.quoted(post) != null))
        t.replying = post
        commit()
    }

    /**
     * Returns once the message is stored for sending, together with its [voice] note. Asked again
     * for the same [post] it changes nothing.
     */
    fun attach(
        chat: String,
        topic: String,
        filename: String,
        type: String,
        data: ByteArray,
        post: String = id(),
        voice: VoiceNote? = null,
    ): String {
        val c = chat(chat)
        check(allowed(c) && visible(c, c.topic(topic)))
        if (c.topics.any { t -> t.posts.any { it.id == post && it.mine } }) return post
        val relay = route(c.origin)
        val label =
            filename
                .filterNot { it.isISOControl() || it == '/' || it.code == 92 }
                .take(96)
                .ifBlank { "File" }
        val media =
            c.mls?.let {
                if (c.hidden || c.topic(topic).hidden) {
                    // A resumable upload record includes a file key. Keep it out of the
                    // ordinary profile when the content is protected by the hidden PIN.
                    val temporary = MlsConversation(it.route, it.owner, it.direct)
                    Attachment.uploadParts(relay, relay.token(db), data, type, temporary) {}
                } else Attachment.uploadParts(relay, relay.token(db), data, type, it, ::commit)
            } ?: Attachment.upload(relay, relay.token(db), data, type)
        sendEvent(chat, topic, label, null, media, post, voice)
        return post
    }

    /**
     * Resolve access on the client worker. Only immutable attachment data and the current
     * credential cross to the IO dispatcher, so slow photo transfers never queue up ahead
     * of reads, sends or sync. The UI can only ask for a post still in the ordinary inbox.
     */
    fun preparePhoto(chat: String, topic: String, id: String, expected: Attachment): () -> ByteArray {
        requireNormal()
        val c = chat(chat)
        val t = c.topic(topic)
        check(visible(c, t) && c.joined)
        val post = t.posts.first { it.id == id && !it.recalled && !it.isVoice }
        val file = checkNotNull(post.file)
        check(file.photoKey != null && file.photoKey == expected.photoKey)
        val relay = route(post.originalRelay ?: c.origin)
        val origin = relay.origin
        val credential = relay.token(db)
        return { file.download(origin, { credential }, NoParts, false) }
    }

    fun download(chat: String, topic: String, id: String): ByteArray {
        val c = chat(chat)
        val t = c.topic(topic)
        check(visible(c, t))
        val post = t.posts.first { it.id == id && !it.recalled }
        return fetch(c, post, false)
    }

    private fun fetch(c: Chat, post: Post, keep: Boolean): ByteArray {
        val relay = route(post.originalRelay ?: c.origin)
        // A kept file needs no service, not even an active one.
        val token = {
            relay.requireEnabled()
            relay.token(db)
        }
        return post.file!!.download(relay.origin, token, kept, keep)
    }

    // Voice messages

    private fun voicePost(chat: String, topic: String, id: String): Post? {
        val c = db.chats.firstOrNull { it.id == chat } ?: return null
        val t = c.topics.firstOrNull { it.id == topic && visible(c, it) } ?: return null
        return t.posts.firstOrNull { it.id == id && it.isVoice }
    }

    /** Changes what this device knows about one voice message, if it is still there. */
    fun noteVoice(
        chat: String,
        topic: String,
        id: String,
        change: (VoiceNote) -> VoiceNote,
    ): Boolean {
        val post = voicePost(chat, topic, id) ?: return false
        post.voice = change(post.voice ?: VoiceNote())
        commit()
        return true
    }

    /** Fetches what is missing before it says that the message stays. */
    fun keepVoice(chat: String, topic: String, id: String, on: Boolean): Boolean {
        val post = voicePost(chat, topic, id) ?: return false
        if (on) fetch(chat(chat), post, true)
        post.voice = (post.voice ?: VoiceNote()).with(keep = on)
        commit()
        if (!on) release(listOf(post))
        return true
    }

    private fun release(posts: List<Post>) {
        for (post in posts) post.file?.parts?.forEach { runCatching { kept.remove(it) } }
    }

    /** Removes kept parts that no message needs. A sealed message can't say, so it waits then. */
    private fun sweepParts() {
        val posts = db.chats.flatMap { c -> c.topics.flatMap { it.posts } }
        if (posts.any { it.sealedBody != null }) return
        val needed = posts.filter { it.voice?.keep == true }.flatMap { it.file?.parts.orEmpty() }.toSet()
        for (hash in kept.list()) if (hash !in needed) runCatching { kept.remove(hash) }
    }

    /** Voice messages of this inbox that cleanup after [days] would remove now. */
    fun dueVoices(days: Int = db.voiceDays): Int = due(days).size

    private fun due(days: Int): List<Post> {
        if (days !in VOICE_DAYS || access == Access.EMPTY) return emptyList()
        val before = now() - days * 86400000L
        return db.chats.flatMap { c ->
            c.topics
                .filter { visible(c, it) }
                .flatMap { it.posts }
                .filter { it.isVoice && !it.unread && it.voice?.keep != true && it.time <= before }
        }
    }

    fun setVoiceDays(days: Int) {
        requireNormal()
        require(days == 0 || days in VOICE_DAYS)
        db.voiceDays = days
        commit()
        cleanVoices()
    }

    /**
     * Takes the keys of old voice messages, so nobody here can open them again. Does nothing while
     * this device's clock is a day or more away from the service's, or if no service said so yet.
     */
    fun cleanVoices() =
        cleanVoices(db.relays.firstOrNull { it.origin == db.primaryRelay }?.skew)

    internal fun cleanVoices(skew: Long?): Int {
        if (skew == null || skew !in -86399999L..86399999L) return 0
        val posts = due(db.voiceDays)
        if (posts.isEmpty()) return 0
        for (post in posts) {
            post.voice = VoiceNote(cleaned = true)
            post.file = null
        }
        commit()
        return posts.size
    }

    /** Deletes everything written out in this inbox. The messages stay. */
    fun forgetWords() {
        check(access != Access.EMPTY)
        for (c in db.chats) for (t in c.topics) if (visible(c, t))
            for (post in t.posts) post.voice = post.voice?.with(words = "")
        commit()
    }

    fun send(chat: String, topic: String, body: String, newTitle: String? = null): String =
        sendEvent(chat, topic, body, newTitle, null)

    private fun sendEvent(
        chat: String,
        topic: String,
        body: String,
        newTitle: String?,
        attachment: Attachment?,
        post: String = id(),
        voice: VoiceNote? = null,
    ): String {
        val c = chat(chat)
        check(allowed(c))
        route(c.origin).requireEnabled()
        val t = c.topic(topic)
        check(visible(c, t))
        val name = if (newTitle == null) t.title else requireNotNull(topicTitle(newTitle))
        if (newTitle != null) {
            check(access == Access.NORMAL || c.hidden)
            require(
                c.topics.none {
                    visible(c, it) && (it.title.equals(name, true) || it.alias.equals(name, true))
                }
            )
        }
        val event =
            Event(
                "text",
                if (c.group) c.id else "",
                post,
                if (newTitle == null) t.id else id(),
                name,
                body.trim(),
                c.me,
                db.nameIn(c),
                file = attachment,
                replyTo = if (newTitle == null) t.quoted(t.replying)?.id.orEmpty() else "",
            )
        require(
            valid(event) &&
                event.body.isNotBlank() &&
                json.toJson(event).encodeToByteArray().size <= 14000
        )
        if (c.mls != null) distribute(c, event)
        check(messages.apply(c, event, c.me, db.nameIn(c), true))
        if (voice != null) c.topic(event.topic).posts.first { it.id == post }.voice = voice
        if (newTitle == null && attachment == null && !body.startsWith("sprigs://relay/")) {
            t.draft = ""
            t.edited = 0
            t.replying = ""
        }
        if (c.mls == null) distribute(c, event)
        forward(c, event, true)
        markSent()
        commit()
        return event.topic
    }

    fun manage(chat: String, topic: String, post: String, action: String, to: String = topic) {
        val c = chat(chat)
        val t = c.topic(topic)
        check(visible(c, t))
        val msg = t.posts.first { it.id == post }
        if (action == "delete") {
            messages.delete(c, t, msg)
            release(listOf(msg))
        } else {
            route(c.origin).requireEnabled()
            check(msg.mine && !msg.recalled && allowed(c) && action in listOf("recall", "move"))
            val dest = c.topic(to)
            check(visible(c, dest))
            val e =
                Event(
                    action,
                    if (c.group) c.id else "",
                    post,
                    to,
                    dest.title,
                    revision = msg.revision + 1,
                    author = c.me,
                    writer = db.nameIn(c),
                )
            if (c.mls != null) distribute(c, e)
            check(messages.apply(c, e, c.me, db.nameIn(c), true))
            if (c.mls == null) distribute(c, e)
            forward(c, e, true)
        }
        commit()
    }

    // A linked browser is a separately approved endpoint. Never export phone keys,
    // message history, file keys, other topics or a capability to choose a recipient.
    fun linkTopic(browser: String, target: String, topic: String, code: String) {
        requireNormal()
        check(replacement(browser) == null && replacement(target) == null)
        val p = contact(browser)
        route(p.origin).requireEnabled()
        check(p.offerUntil > now() && validCode(code) && p.offer == code && p.grant == null)
        val g = TopicGrant(id(), target, topic, now() + 86400000L)
        check(permitted(p, g))
        val c = chat(target)
        p.offer = ""
        p.offerUntil = 0
        p.grant = g
        p.queue.add(
            Event(
                "linkStart",
                topic = g.scope,
                title = c.name,
                body = c.topic(topic).title,
                linkUntil = g.until,
            )
        )
        commit()
    }

    private fun permitted(p: Contact, g: TopicGrant): Boolean {
        val dest = db.chats.find { it.id == g.chat } ?: return false
        return p.id != dest.id &&
            g.until > now() &&
            !dest.group &&
            !dest.hidden &&
            allowed(dest) &&
            p.phase == Phase.CONNECTED &&
            db.chats.any { it.id == p.id && !it.hidden } &&
            p.origin == dest.origin &&
            dest.topics.any { it.id == g.topic && !it.hidden }
    }

    fun unlink(browser: String) {
        requireNormal()
        val p = contact(browser)
        check(!chat(browser).hidden)
        endGrant(p)
        commit()
    }

    private fun stopLinks(id: String, topic: String? = null) {
        for (p in db.contacts) {
            val g = p.grant ?: continue
            if (
                (p.id == id && topic == null) ||
                    (g.chat == id && (topic == null || g.topic == topic))
            )
                endGrant(p)
        }
    }

    private fun endGrant(p: Contact) {
        val g = p.grant ?: return
        p.grant = null
        val pending = p.state?.pending?.text
        // Discard any undelivered link frames, including a failed staged PUT.
        if (
            pending != null &&
                p.queue.firstOrNull()?.let { it.type.startsWith("link") && it.topic == g.scope } ==
                    true
        )
            p.state = p.state?.copy(pending = null)
        p.queue.removeAll { it.type.startsWith("link") && it.topic == g.scope }
        if (p.phase == Phase.CONNECTED) p.queue.add(Event("linkEnd", topic = g.scope))
    }

    private fun forward(c: Chat, e: Event, mine: Boolean) {
        if (
            c.group ||
                c.hidden ||
                e.file != null ||
                e.body.startsWith("sprigs://") ||
                e.type !in listOf("recall", "text", "move")
        )
            return
        for (p in db.contacts) {
            val g = p.grant ?: continue
            if (g.chat != c.id || !permitted(p, g)) continue
            if (e.type == "text" && e.topic == g.topic) {
                p.queue.add(
                    Event(
                        "linkPost",
                        id = e.id,
                        topic = g.scope,
                        body = e.body,
                        author = if (mine) "self" else "peer",
                    )
                )
            } else if (e.type == "recall" && e.topic == g.topic) {
                p.queue.add(Event("linkRecall", id = e.id, topic = g.scope))
            }
        }
    }

    private fun receiveLinked(p: Contact, e: Event) {
        if (chat(p.id).hidden) return
        if (e.type == "linkOffer" && validCode(e.body) && p.grant == null) {
            p.offer = e.body
            p.offerUntil = now() + 300000L
            return
        }
        val g = p.grant ?: return
        if (g.scope != e.topic || !permitted(p, g)) return
        if (e.type == "linkEnd") {
            endGrant(p)
            return
        }
        if (
            e.type != "linkSend" ||
                e.body.isBlank() ||
                e.body.startsWith("sprigs://") ||
                e.id.length != 36
        )
            return
        val c = chat(g.chat)
        val event =
            Event(
                "text",
                id = e.id,
                topic = g.topic,
                title = c.topic(g.topic).title,
                body = e.body.trim(),
                author = c.me,
                writer = db.nameIn(c),
            )
        if (
            json.toJson(event).encodeToByteArray().size > 14000 ||
                !messages.apply(c, event, c.me, db.nameIn(c), true)
        )
            return
        distribute(c, event)
        forward(c, event, true)
    }

    private fun editableTopic(chat: String, topic: String): Topic {
        val c = chat(chat)
        return c.topic(topic).also { check(it.id != MAIN && visible(c, it)) }
    }

    fun renameTopic(chat: String, topic: String, title: String) {
        val t = editableTopic(chat, topic)
        val label = if (title.isBlank()) t.title else requireNotNull(topicTitle(title))
        val c = chat(chat)
        require(
            c.topics.none {
                it != t && visible(c, it) && it.alias.ifBlank { it.title }.equals(label, true)
            }
        )
        t.alias = if (label == t.title) "" else label
        commit()
    }

    fun archiveTopic(chat: String, topic: String, value: Boolean) {
        val t = editableTopic(chat, topic)
        check(!value || (t.draft.isBlank() && t.unread == 0))
        t.archived = value
        commit()
    }

    fun clearTopic(chat: String, topic: String) {
        val c = chat(chat)
        val t = c.topic(topic)
        check(visible(c, t) && t.posts.none { it.pending })
        val gone = t.posts.toList()
        gone.forEach { messages.delete(c, t, it) }
        t.draft = ""
        t.replying = ""
        t.edited = 0
        commit()
        release(gone)
    }

    fun temporaryAlerts(
        chat: String,
        topic: String?,
        hours: Int,
        expectedEpoch: Long = alerts.generation(),
    ) {
        if (hours > 0 && expectedEpoch != alerts.generation()) return
        val c = chat(chat)
        check(allowed(c))
        if (topic == null) check(c.hidden && access == Access.HIDDEN)
        else {
            val t = c.topic(topic)
            check(visible(c, t) && (t.muted || c.hidden || t.hidden))
            check(!c.hidden || alerts.until(chat, null) == 0L)
        }
        alerts.change(chat, topic, hours, expectedEpoch)
        revision++
    }

    fun endTemporaryAlerts() {
        alerts.cancel()
        revision++
    }

    fun syncForAlerts(): DeliveryDecision {
        requireNormal()
        val arrivals = Arrivals(db.chats)
        val epoch = alerts.generation()
        sync()
        val eligible = db.chats.filter { allowed(it) && !route(it.origin).paused }
        val decision = arrivals.delivery(eligible, alerts, epoch)
        val quiet = { (db.quiet?.until(now()) ?: 0) > 0 }
        if (quiet()) {
            if (decision.ordinaryCount > 0 && !db.missed) {
                db.missed = true
                commit()
            }
            return DeliveryDecision(0) { 0 }
        }
        var count = decision.ordinaryCount
        if (db.missed) {
            db.missed = false
            commit()
            count = arrivals.unread(eligible)
        }
        // Quiet time can begin between this check and the moment of display.
        return DeliveryDecision(count) { if (quiet()) 0 else decision.temporaryMillis() }
    }

    fun setQuiet(next: Quiet) {
        requireNormal()
        db.quiet = next
        commit()
    }

    /** [next] gets the quiet time of this moment, not one drawn earlier. Null changes nothing. */
    fun changeQuiet(next: (Quiet) -> Quiet?): Boolean {
        requireNormal()
        val value = next(db.quiet ?: Quiet()) ?: return false
        setQuiet(value)
        return true
    }

    /** When to look again for the one alert after quiet time, or null if none is due. */
    fun followUp(): Long? =
        if (!db.missed) null
        else (db.quiet?.until(now()) ?: 0).takeIf { it in 1 until Long.MAX_VALUE }

    fun storage(): Storage {
        if (access == Access.EMPTY) return Storage()
        val chats =
            db.chats.mapNotNull { c ->
                val topics = c.topics.filter { visible(c, it) }
                if (topics.isEmpty()) null
                else
                    Storage.Item(
                        c.id,
                        json.toJson(topics).encodeToByteArray().size,
                        topics.sumOf { it.posts.size },
                    )
            }
        val posts =
            db.chats.flatMap { c -> c.topics.filter { visible(c, it) }.flatMap { it.posts } }
        val keeping = posts.filter { it.voice?.keep == true }
        return Storage(
            chats.sumOf { it.bytes },
            chats.sortedByDescending { it.bytes },
            keeping.size,
            keeping.sumOf { p -> p.file?.parts.orEmpty().sumOf { kept.size(it) } },
            posts.count { !it.voice?.words.isNullOrEmpty() },
        )
    }

    /**
     * Deletes the messages and drafts of one chat that this inbox shows, for good. False if
     * anything but the messages it [seen] is there now, or one still waits to be sent. Nothing is
     * deleted then.
     */
    fun clearChat(chat: String, seen: Set<String>): Boolean {
        val c = db.chats.firstOrNull { it.id == chat } ?: return false
        val topics = c.topics.filter { visible(c, it) }
        val posts = topics.flatMap { it.posts }.toList()
        if (posts.map { it.id }.toSet() != seen || posts.any { it.pending }) return false
        for (t in topics) {
            t.posts.toList().forEach { messages.delete(c, t, it) }
            t.draft = ""
            t.replying = ""
            t.edited = 0
        }
        commit()
        release(posts)
        return true
    }

    /** Its reader looked at the inbox, so nothing that came before needs an alert any more. */
    fun seen() {
        if (access != Access.NORMAL || !db.missed) return
        db.missed = false
        commit()
    }

    private fun pushRoutes() = db.relays.filter { !it.paused && it.status == "active" }

    val pushOrigins: Set<String>
        get() = if (access == Access.NORMAL) pushRoutes().map { it.origin }.toSet() else emptySet()

    /** True when all eligible routes are synchronized. A skipped route has no push coverage. */
    fun registerPush(provider: String?, target: String = "", replacing: Boolean = false): Boolean {
        requireNormal()
        var ok = true
        val active = pushRoutes()
        if (provider != null && active.isEmpty()) return false
        for (r in active) {
            val result = runCatching {
                // Older deployments can support push without the discovery endpoint.
                val supported =
                    provider == null ||
                        RelayReport.read(r.origin)?.push?.contains(provider) != false
                if (supported) r.push(db, provider, target) else if (replacing) r.push(db, null, "")
            }
            if (result.isFailure) ok = false
        }
        return ok
    }

    fun mute(chat: String, topic: String) {
        val c = chat(chat)
        val t = c.topic(topic)
        check(visible(c, t))
        if (t.muted && !t.hidden && !c.hidden) alerts.change(chat, topic, 0)
        t.muted = !t.muted
        commit()
    }

    fun setPin(pin: String) {
        check(db.pins.primary.isEmpty())
        val hash = db.pins.digest(pin)
        db.protection = HiddenHistory.create(db, pin)
        db.pins.primary = hash
        commit()
    }

    fun addAlternate(pin: String) {
        check(access != Access.NORMAL)
        val p = db.pins
        val hash = p.digest(pin)
        // Never expose whether a proposed PIN is already in use.
        if (!p.match(p.primary, hash) && hash !in p.alternatives) p.alternatives.add(hash)
        commit()
    }

    fun unlock(pin: String): Boolean {
        requireNormal()
        val p = db.pins
        if (p.nextTry > now()) return false
        val hash = p.digest(pin)
        val main = p.match(p.primary, hash)
        val alt = p.alternatives.fold(false) { found, value -> p.match(value, hash) or found }
        if (!main && !alt) {
            p.attempts++
            if (p.attempts >= 5) p.nextTry = now() + 30000
            commit()
            return false
        }
        if (main) {
            val protection = db.protection
            if (protection == null) {
                // Older profiles are migrated only with the real PIN.
                db.protection = HiddenHistory.create(db, pin)
            } else {
                val opened = copyAccount()
                protection.open(opened, pin)
                db = opened
            }
        }
        db.pins.attempts = 0
        db.pins.nextTry = 0
        if (!main) endTemporaryAlerts()
        access = if (main) Access.HIDDEN else Access.EMPTY
        try {
            commit()
        } catch (e: Exception) {
            lock()
            throw e
        }
        return true
    }

    fun lock() {
        if (access == Access.HIDDEN) db.protection?.seal(db)
        access = Access.NORMAL
        revision++
    }

    fun hide(chat: String, topic: String? = null) {
        check(db.pins.primary.isNotEmpty() && access != Access.EMPTY)
        val c = chat(chat)
        if (topic == null) {
            check(c.hidden == (access == Access.HIDDEN))
            if (!c.hidden) {
                replacement(c.id)?.let { withdraw(it) }
                stopLinks(c.id)
            }
            alerts.forget(chat)
            c.hidden = !c.hidden
        } else {
            val t = c.topic(topic)
            check(!c.hidden && t.id != MAIN && visible(c, t))
            if (!t.hidden) stopLinks(c.id, t.id)
            alerts.change(chat, topic, 0)
            t.hidden = !t.hidden
        }
        c.mls?.upload = null
        commit()
    }
}
