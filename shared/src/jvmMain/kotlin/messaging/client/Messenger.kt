package messaging.client

import messaging.relay.RelayPeer

/**
 * One serialized worker per installation. The public view never contains mailbox or device secrets.
 */
class Messenger(
    private val vault: Vault,
    private val port: Int = 8789,
    defaultRelay: String = "http://127.0.0.1:$port",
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
            r.enroll(mode, db.name, ticket.trim(), email.trim(), code.trim(), db.signing!!)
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
        requireNormal()
        check(db.name.isNotBlank())
        // Hidden history requires a second, explicit authorization.
        check(!view().hasPin)
        return Archive.seal(db)
    }

    fun exportProtectedDevice(pin: String): Transfer {
        requireNormal()
        check(db.name.isNotBlank() && unlock(pin))
        try {
            check(access == Access.HIDDEN)
            return Archive.seal(db)
        } finally {
            lock()
        }
    }

    fun restoreDevice(bytes: ByteArray, recovery: String) {
        requireNormal()
        check(db.name.isEmpty() && db.contacts.isEmpty())
        val restored = Archive.open(bytes, recovery)
        restored.deviceLock = false
        db = restored
        prepareRoutes()
        commit()
    }

    private var revision = 0L
    val revisionNumber
        get() = revision

    private var unavailable = emptySet<String>()
    private var access = Access.NORMAL

    private fun commit() {
        try {
            vault.save(json.toJson(db).encodeToByteArray())
            revision++
        } catch (e: Exception) {
            throw VaultFailure(e)
        }
    }

    private fun contact(id: String) = db.contacts.first { it.id == id }

    private fun chat(id: String) = db.chats.first { it.id == id }

    private fun now() = System.currentTimeMillis()

    private fun visible(c: Chat, t: Topic) =
        access != Access.EMPTY && (c.hidden || t.hidden) == (access == Access.HIDDEN)

    private fun allowed(c: Chat) =
        c.joined &&
            !c.closed &&
            (if (!c.group) contact(c.id).phase == Phase.CONNECTED
            else c.owner || contact(c.host).phase == Phase.CONNECTED)

    private fun requireNormal() = check(access == Access.NORMAL)

    fun view(): InboxView {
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
                        it.deliveryPaused = db.relays.any { r -> r.paused && r.origin == c.origin }
                        it.deliveryOffline = c.origin in unavailable
                        if (!c.group) {
                            val peer = contact(c.id)
                            it.safety = peer.state?.fingerprint.orEmpty()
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
                            c.invite.takeIf { it.isNotEmpty() },
                            c.expires,
                            route(c.origin).paused,
                            c.origin in unavailable,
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

    fun replyToRequest(item: FirstContact, text: String) = directory().respond(item, text)

    fun dismissRequest(item: FirstContact, block: Boolean = false) =
        directory().dismiss(item, block)

    fun acceptInvitation(item: FirstContact): String {
        val service = directory()
        val id = connect(service.code(item))
        service.dismiss(item, false)
        requestProcessed()
        return id
    }

    fun inviteFromRequest(item: FirstContact): String {
        val service = directory()
        require(item.verified && item.canInvite)
        val id = invite()
        service.respond(item, "", contact(id).invite)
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

    fun connect(code: String): String = add(cleanCode(code), false)

    private fun add(code: String, creating: Boolean): String {
        requireNormal()
        check(db.name.isNotBlank())
        val relay = route(db.primaryRelay)
        val device = relay.token(db)
        val setup =
            provision(
                relay.origin,
                device,
                code,
                relay.keys.id.take(43),
                if (creating) "invite" else "join",
            )
        if (db.contacts.any { it.setup == setup }) throw InvalidInvitation()
        val c = Contact()
        c.setup = setup
        c.origin = relay.origin
        c.state = RelayPeer(setup, port).snapshot()
        if (creating) {
            c.invite = code
            c.expires = now() + 15 * 60 * 1000
        }
        db.contacts.add(c)
        commit()
        return c.id
    }

    fun approve(id: String) {
        requireNormal()
        val c = contact(id)
        route(c.origin).requireEnabled()
        check(c.phase == Phase.VERIFY && c.state?.fingerprint != null)
        c.approving = true
        commit()
    }

    private fun withdraw(c: Contact) {
        stopLinks(c.id)
        c.removed = true
        c.queue.clear()
        c.closing = c.state?.ended == false && (c.state?.secret != null || c.invite.isNotEmpty())
        if (!c.closing) forget(c)
        db.chats.removeAll { it.id == c.id }
        for (g in db.chats.filter { it.group && !it.closed }) {
            if (g.host == c.id) g.closed = true
            if (g.owner && g.members.removeAll { it.id == c.id }) roster(g)
        }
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
            db.chats.filter { it.id == c.id || it.host == c.id }.forEach { it.closed = true }
            for (g in
                db.chats.filter { it.owner && it.members.removeAll { m -> m.id == c.id } }) roster(
                g
            )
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
        if (
            who == identity ||
                (c.identityKey.isNotEmpty() && c.identityKey != key) ||
                db.contacts.any {
                    it !== c &&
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
        c.name = label
        if (c.phase == Phase.CONNECTED) {
            val chat =
                db.chats.find { it.id == c.id } ?: Chat(c.id, label).also { db.chats.add(it) }
            chat.name = label
            chat.origin = c.origin
        }
    }

    /**
     * Persist the peer's accepted digest, application change and pending deliveries before relay
     * ACK.
     */
    fun sync() {
        for (peer in db.contacts) {
            val g = peer.grant ?: continue
            if (!permitted(peer, g)) {
                endGrant(peer)
                commit()
            }
        }
        val failed = mutableSetOf<String>()
        // Give working services a turn before retrying previously unreachable ones.
        for (c in db.contacts.sortedBy { it.origin in unavailable }) {
            if (c.state == null || c.state?.ended == true) continue
            if (c.invite.isNotEmpty() && c.state?.secret == null && now() >= c.expires) {
                withdraw(c)
                forget(c)
                commit()
                continue
            }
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
                            provision(
                                c.origin,
                                token,
                                c.invite,
                                relay.keys.id.take(43),
                                "cancel",
                            ) == "claimed"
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
                    while (c.queue.isNotEmpty()) peer.send("", json.toJson(c.queue.first()))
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
        if (unavailable != failed) {
            unavailable = failed
            revision++
        }
    }

    private fun markSent() {
        val waiting = db.contacts.flatMap { it.queue }.map { it.id }.toSet()
        for (c in db.chats) for (t in c.topics) for (m in t.posts) {
            if (m.pending && m.id !in waiting) m.pending = false
        }
    }

    // Group members communicate through the owner. Each edge has its own approved ECDH session.
    private fun distribute(c: Chat, event: Event, except: String = "") {
        if (!c.group) contact(c.id).queue.add(event)
        else if (!c.owner) contact(c.host).queue.add(event)
        else
            for (member in c.members.filter { it.active && it.id != except }) contact(member.id)
                .queue
                .add(event)
    }

    private fun roster(g: Chat) {
        val people = listOf(Member(OWNER, db.name, true)) + g.members.filter { it.active }
        distribute(g, Event("roster", g.id, members = people))
    }

    fun createGroup(name: String, recipients: Set<String>): String {
        requireNormal()
        require(name.trim().length in 1..48 && recipients.size in 1..20)
        val g = Chat(id(), name.trim(), true)
        val people = recipients.map { contact(it) }
        g.origin = people.map { it.origin }.distinct().single()
        route(g.origin).requireEnabled()
        check(people.all { it.phase == Phase.CONNECTED && !chat(it.id).hidden })
        db.chats.add(g)
        people.forEach { inviteMember(g, it) }
        commit()
        return g.id
    }

    private fun inviteMember(g: Chat, c: Contact) {
        check(
            g.owner &&
                !g.closed &&
                c.phase == Phase.CONNECTED &&
                g.members.none { it.id == c.id } &&
                g.origin == c.origin &&
                g.members.size < 20
        )
        g.members.add(Member(c.id, c.name))
        c.queue.add(Event("invite", g.id, title = g.name, author = c.id))
    }

    fun inviteMember(group: String, person: String) {
        requireNormal()
        check(!chat(group).hidden && !chat(person).hidden)
        route(chat(group).origin).requireEnabled()
        inviteMember(chat(group), contact(person))
        commit()
    }

    fun expel(group: String, person: String) {
        val g = chat(group)
        check(g.owner && !g.closed && g.members.removeAll { it.id == person })
        contact(person).queue.add(Event("close", group))
        roster(g)
        commit()
    }

    fun join(group: String) {
        val g = chat(group)
        check(g.group && !g.joined && !g.closed && !g.owner)
        route(g.origin).requireEnabled()
        contact(g.host).queue.add(Event("join", g.id))
        g.joined = true
        commit()
    }

    fun leave(group: String) {
        val g = chat(group)
        check(g.group)
        if (!g.closed) {
            if (g.owner) for (m in g.members) contact(m.id).queue.add(Event("close", group))
            else contact(g.host).queue.add(Event("leave", group))
        }
        db.chats.remove(g)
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
            if (apply(direct, e, c.id, c.name, false)) forward(direct, e, false)
            return
        }
        val g = db.chats.find { it.id == e.group }
        if (e.type == "invite") {
            if (g != null || e.title.isBlank() || e.author.isBlank() || e.author == OWNER) return
            val invitation = Chat(e.group, e.title, true)
            invitation.host = c.id
            invitation.origin = c.origin
            invitation.me = e.author
            invitation.joined = false
            invitation.hidden = direct.hidden
            invitation.members.add(Member(OWNER, c.name, true))
            db.chats.add(invitation)
            return
        }
        if (g == null || !g.group || g.closed) return
        if (g.owner) {
            val m = g.members.firstOrNull { it.id == c.id } ?: return
            when (e.type) {
                "join" ->
                    if (!m.active) {
                        m.active = true
                        roster(g)
                    }
                "leave" -> {
                    g.members.remove(m)
                    roster(g)
                }
                else ->
                    if (m.active && apply(g, e, c.id, c.name, false)) {
                        distribute(
                            g,
                            Event(
                                e.type,
                                g.id,
                                e.id,
                                e.topic,
                                e.title,
                                e.body,
                                c.id,
                                c.name,
                                replyTo = e.replyTo,
                                file = e.file,
                            ),
                            c.id,
                        )
                    }
            }
        } else if (g.host == c.id) {
            when {
                e.type == "close" -> g.closed = true
                !g.joined -> return
                e.type == "roster" -> {
                    if (e.members.none { it.id == g.me } || e.members.none { it.id == OWNER })
                        return
                    g.members.clear()
                    g.members.addAll(e.members)
                }
                e.author != g.me && g.members.any { it.id == e.author && it.active } ->
                    apply(g, e, e.author, e.writer, false)
            }
        }
    }

    private fun valid(e: Event) =
        try {
            (e.file?.valid() != false) &&
                e.type.length in 1..12 &&
                e.id.length <= 36 &&
                e.group.length in listOf(0, 36) &&
                e.replyTo.length in listOf(0, 36) &&
                e.topic.length <= 36 &&
                e.author.length <= 36 &&
                e.writer.length <= 40 &&
                e.body.encodeToByteArray().size <= 12000 &&
                e.title.length <= 64 &&
                e.members.size <= 21 &&
                e.members.all { it.id.length <= 36 && it.name.length <= 40 }
        } catch (_: Exception) {
            false
        }

    private fun apply(c: Chat, e: Event, author: String, name: String, mine: Boolean): Boolean {
        if (e.id.length != 36) return false
        val source = c.topics.firstOrNull { t -> t.posts.any { it.id == e.id } }
        if (e.type == "recall" || e.type == "move") {
            val post =
                source?.posts?.firstOrNull { it.id == e.id && it.author == author && !it.recalled }
                    ?: return false
            if (source.replying == post.id) source.replying = ""
            if (e.type == "recall") {
                post.text = ""
                post.recalled = true
                post.file = null
                post.unread = false
                return true
            }
            // A remote move must never surface a previously hidden message.
            if (!mine && source.hidden && c.topics.none { it.id == e.topic && it.hidden })
                return false
            val dest = target(c, e) ?: return false
            source.posts.remove(post)
            dest.posts.add(post)
            return true
        }
        if (e.type != "text" || source != null || e.body.isBlank()) return false
        val t = target(c, e) ?: return false
        t.posts.add(
            Post(
                e.id,
                author,
                name,
                e.body,
                now(),
                unread = !mine,
                pending = mine,
                mine = mine,
                replyTo = e.replyTo,
                file = e.file,
            )
        )
        return true
    }

    private fun target(c: Chat, e: Event): Topic? {
        c.topics
            .find { it.id == e.topic }
            ?.let {
                return it
            }
        if (e.topic.length != 36 || e.title.isBlank() || e.title.length > 64) return null
        return Topic(e.topic, e.title).also { c.topics.add(it) }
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

    fun attach(chat: String, topic: String, filename: String, type: String, data: ByteArray) {
        val c = chat(chat)
        check(allowed(c) && visible(c, c.topic(topic)))
        val relay = route(c.origin)
        val label =
            filename
                .filterNot { it.isISOControl() || it == '/' || it.code == 92 }
                .take(96)
                .ifBlank { "File" }
        val media = Attachment.upload(relay, relay.token(db), data, type)
        sendEvent(chat, topic, label, null, media)
    }

    fun download(chat: String, topic: String, id: String): ByteArray {
        val c = chat(chat)
        val t = c.topic(topic)
        check(visible(c, t))
        val relay = route(c.origin)
        return t.posts.first { it.id == id && !it.recalled }.file!!.download(relay, relay.token(db))
    }

    fun send(chat: String, topic: String, body: String, newTitle: String? = null): String =
        sendEvent(chat, topic, body, newTitle, null)

    private fun sendEvent(
        chat: String,
        topic: String,
        body: String,
        newTitle: String?,
        attachment: Attachment?,
    ): String {
        val c = chat(chat)
        check(allowed(c))
        route(c.origin).requireEnabled()
        val t = c.topic(topic)
        check(visible(c, t))
        val name = newTitle?.trim() ?: t.title
        if (newTitle != null) {
            require(
                name.length in 1..64 &&
                    !name.equals("Main", true) &&
                    !name.equals("Allgemein", true)
            )
            require(c.topics.none { visible(c, it) && it.title.equals(name, true) })
        }
        val event =
            Event(
                "text",
                if (c.group) c.id else "",
                id(),
                if (newTitle == null) t.id else id(),
                name,
                body.trim(),
                c.me,
                db.name,
                file = attachment,
                replyTo = if (newTitle == null) t.quoted(t.replying)?.id.orEmpty() else "",
            )
        require(
            valid(event) &&
                event.body.isNotBlank() &&
                json.toJson(event).encodeToByteArray().size <= 14000
        )
        check(apply(c, event, c.me, db.name, true))
        if (newTitle == null && attachment == null && !body.startsWith("sprigs://relay/")) {
            t.draft = ""
            t.edited = 0
            t.replying = ""
        }
        distribute(c, event)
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
            if (t.replying == msg.id) t.replying = ""
            t.posts.remove(msg)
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
                    author = c.me,
                    writer = db.name,
                )
            check(apply(c, e, c.me, db.name, true))
            distribute(c, e)
            forward(c, e, true)
        }
        commit()
    }

    // A linked browser is a separately approved endpoint. Never export phone keys,
    // message history, file keys, other topics or a capability to choose a recipient.
    fun linkTopic(browser: String, target: String, topic: String, code: String) {
        requireNormal()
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
                writer = db.name,
            )
        if (
            json.toJson(event).encodeToByteArray().size > 14000 ||
                !apply(c, event, c.me, db.name, true)
        )
            return
        distribute(c, event)
        forward(c, event, true)
    }

    fun mute(chat: String, topic: String) {
        val c = chat(chat)
        val t = c.topic(topic)
        check(visible(c, t))
        t.muted = !t.muted
        commit()
    }

    fun setPin(pin: String) {
        check(db.pins.primary.isEmpty())
        db.pins.primary = db.pins.digest(pin)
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
        p.attempts = 0
        p.nextTry = 0
        access = if (main) Access.HIDDEN else Access.EMPTY
        commit()
        return true
    }

    fun lock() {
        access = Access.NORMAL
        revision++
    }

    fun hide(chat: String, topic: String? = null) {
        check(db.pins.primary.isNotEmpty() && access != Access.EMPTY)
        val c = chat(chat)
        if (topic == null) {
            check(c.hidden == (access == Access.HIDDEN))
            if (!c.hidden) stopLinks(c.id)
            c.hidden = !c.hidden
        } else {
            val t = c.topic(topic)
            check(!c.hidden && t.id != MAIN && visible(c, t))
            if (!t.hidden) stopLinks(c.id, t.id)
            t.hidden = !t.hidden
        }
        commit()
    }
}
