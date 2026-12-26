package messaging.client

import com.google.gson.JsonObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.nio.ByteBuffer
import java.util.UUID
import messaging.foundation.Engine

private fun obj(vararg values: Pair<String, Any?>) = json.toJsonTree(mapOf(*values)).asJsonObject

private fun JsonObject.string(key: String) = get(key).asString

private fun engine(command: JsonObject): JsonObject {
    check(Engine.available)
    val result = json.fromJson(Engine.transition(json.toJson(command)), JsonObject::class.java)
    require(!result.has("error")) { "MLS transition rejected" }
    return result
}

private fun wireId(value: String): String {
    if (value == MAIN || value.isEmpty()) return value
    val uuid = UUID.fromString(value)
    return encode(
        ByteBuffer.allocate(16)
            .putLong(uuid.mostSignificantBits)
            .putLong(uuid.leastSignificantBits)
            .array()
    )
}

private fun localId(value: String): String {
    if (value == MAIN || value.isEmpty()) return value
    val buf = ByteBuffer.wrap(decode(value))
    return UUID(buf.long, buf.long).toString()
}

internal class MlsIdentity(
    val person: JsonObject,
    val device: JsonObject,
    val listing: JsonObject,
) {
    companion object {
        fun generate(): MlsIdentity {
            val person = engine(obj("op" to "key"))
            val device = engine(obj("op" to "key"))
            val listing =
                obj(
                    "person" to person.string("public"),
                    "devices" to listOf(device.string("public")),
                    "routes" to emptyList<String>(),
                    "revision" to 1,
                    "signature" to "",
                )
            val signed =
                engine(
                    obj(
                        "op" to "authorize",
                        "listing" to listing,
                        "private" to person.string("private"),
                    )
                )
            return MlsIdentity(person, device, signed)
        }
    }
}

internal class MlsCard(val name: String, val listing: JsonObject) {
    val person
        get() = listing.string("person")

    val device
        get() = listing.getAsJsonArray("devices").single().asString

    fun verify(): MlsCard {
        require(name.length in 1..40 && device.length == 43)
        engine(obj("op" to "verify", "listing" to listing, "person" to person, "after" to 0))
        return this
    }
}

internal class MlsGuest(val device: String, val person: String, val target: String)

internal class MlsConversation(val route: String, val owner: String, val direct: Boolean) {
    val target = encode(random(32))
    val members = mutableMapOf<String, MlsGuest>()
    var roster = mutableListOf<MlsCard>()
    var checkpoint: JsonObject? = null
    val pending = mutableListOf<JsonObject>()
    var offer: String? = null
    var confirmed = false
    var ack: String? = null
    var upload: PendingFile? = null
}

/** Identity keys and protocol state stay inside the vault, never the UI's detached chat. */
internal class MlsDelivery(private val db: Account, private val messages: MessageRules) {
    private val identity
        get() = db.mls ?: MlsIdentity.generate().also { db.mls = it }

    private fun card(g: Chat) = MlsCard(db.nameIn(g), identity.listing)

    private val own
        get() = MlsCard("", identity.listing)

    private fun contact(id: String) = db.contacts.first { it.id == id }

    private fun step(
        m: MlsConversation,
        op: String,
        vararg fields: Pair<String, Any?>,
    ): JsonObject {
        val command =
            obj(
                "op" to op,
                "private" to identity.device.string("private"),
                "person" to own.person,
                "group" to m.route,
                "owner" to m.owner,
                "direct" to m.direct,
                "roster" to m.roster.map { it.listing },
                "state" to m.checkpoint,
                *fields,
            )
        return engine(command)
    }

    private fun queue(
        m: MlsConversation,
        action: String,
        result: JsonObject,
        target: String? = null,
    ) {
        m.checkpoint = result.getAsJsonObject("state")
        m.pending.add(
            obj(
                "action" to action,
                "id" to id().replace("-", ""),
                "target" to target,
                "epoch" to result["epoch"],
                "wire" to result["wire"],
                "welcome" to result["welcome"],
            )
        )
    }

    private fun control(peer: Contact, chat: Chat, type: String, fields: JsonObject) {
        require(
            peer.phase == Phase.CONNECTED &&
                peer.origin == chat.origin &&
                !peer.setup.startsWith("sprf.")
        )
        val event = Event(type, chat.id, foundation = fields)
        require(json.toJson(event).encodeToByteArray().size <= 14000)
        peer.queue.add(event)
    }

    fun create(chat: Chat, direct: Boolean) {
        val m = MlsConversation(encode(random(32)), own.device, direct)
        m.roster.add(card(chat))
        m.checkpoint = step(m, "create").getAsJsonObject("state")
        m.pending.add(obj("action" to "create", "target" to m.target))
        chat.mls = m
    }

    fun invite(g: Chat, peer: Contact) {
        val m = checkNotNull(g.mls)
        check(
            g.owner &&
                !g.closed &&
                g.members.none { it.id == peer.id } &&
                g.members.size < (if (m.direct) 1 else 20)
        )
        control(
            peer,
            g,
            "mlsInvite",
            obj("name" to g.name, "route" to m.route, "card" to card(g), "direct" to m.direct),
        )
        g.members.add(Member(peer.id, peer.name))
    }

    fun join(g: Chat) {
        val m = checkNotNull(g.mls)
        check(!g.owner && !g.joined && m.checkpoint == null)
        m.roster.add(card(g))
        val offer = step(m, "offer")
        m.checkpoint = offer.getAsJsonObject("state")
        m.pending.add(obj("action" to "offer", "target" to m.target))
        m.offer = offer.string("wire")
    }

    private fun announce(g: Chat) {
        val roster = obj("roster" to g.mls!!.roster)
        for (member in g.members.filter { it.active }) control(
            contact(member.id),
            g,
            "mlsRoster",
            roster,
        )
    }

    fun remove(g: Chat, id: String, notify: Boolean) {
        val m = checkNotNull(g.mls)
        check(g.owner && !g.closed)
        m.members[id]?.let { guest ->
            queue(m, "remove", step(m, "remove", "device" to guest.device), guest.target)
            m.roster.removeAll { it.person == guest.person }
            m.members.remove(id)
        }
        g.members.removeAll { it.id == id }
        if (notify) control(contact(id), g, "mlsClose", obj())
        announce(g)
    }

    fun leave(g: Chat, relay: Relay) {
        val m = checkNotNull(g.mls)
        if (!g.closed) {
            if (g.owner) request(relay, m, obj("action" to "close"))
            else control(contact(g.host), g, "mlsLeave", obj())
        }
        db.chats.remove(g)
    }

    fun receive(peer: Contact, e: Event, hidden: Boolean) {
        val fields = e.foundation ?: return
        val g = db.chats.find { it.id == e.group }
        if (e.type == "mlsInvite" && g == null) {
            val owner = json.fromJson(fields["card"], MlsCard::class.java).verify()
            val name = fields.string("name")
            val route = fields.string("route")
            require(
                (peer.mlsPerson == null || peer.mlsPerson == owner.person) &&
                    name.length in 1..64 &&
                    decode(route).size == 32 &&
                    db.chats.none { it.mls?.route == route }
            )
            val m = MlsConversation(route, owner.device, fields["direct"].asBoolean)
            m.roster.add(owner)
            db.chats.add(
                Chat(e.group, name, true).apply {
                    origin = peer.origin
                    host = peer.id
                    joined = false
                    this.hidden = hidden
                    mls = m
                }
            )
            return
        }
        val m = g?.mls ?: return
        if (g.closed) return
        if (g.host == peer.id) {
            when (e.type) {
                "mlsClose" -> {
                    g.closed = true
                    m.checkpoint = null
                    m.pending.clear()
                }
                "mlsRoster" -> {
                    val list = fields.getAsJsonArray("roster")
                    require(m.checkpoint != null && list.size() in 2..(if (m.direct) 2 else 21))
                    val people = list.map { json.fromJson(it, MlsCard::class.java).verify() }
                    require(
                        people.first().device == m.owner && people.any { it.device == own.device }
                    )
                    m.roster = people.toMutableList()
                    m.confirmed = true
                    g.members.clear()
                    g.members.addAll(people.map { Member(it.person, it.name, true) })
                }
            }
        } else if (g.owner) {
            val member = g.members.find { it.id == peer.id } ?: return
            if (e.type == "mlsLeave") {
                remove(g, peer.id, false)
                return
            }
            if (e.type != "mlsOffer" || member.active) return
            val guest = json.fromJson(fields["card"], MlsCard::class.java).verify()
            val target = fields.string("target")
            require(
                decode(target).size == 32 &&
                    (peer.mlsPerson == null || peer.mlsPerson == guest.person)
            )
            val added =
                step(
                    m,
                    "add",
                    "wire" to fields.string("wire"),
                    "accept" to guest.device,
                    "roster" to (m.roster + guest).map { it.listing },
                )
            queue(m, "add", added, target)
            peer.mlsPerson = guest.person
            member.active = true
            m.roster.add(guest)
            m.members[peer.id] = MlsGuest(guest.device, guest.person, target)
            announce(g)
        }
    }

    fun post(g: Chat, e: Event) {
        val m = checkNotNull(g.mls)
        val action =
            when (e.type) {
                "text" -> 1
                "move" -> 2
                "recall" -> 3
                else -> error("operation")
            }
        val event =
            obj(
                "version" to 4,
                "event_id" to wireId(id()),
                "message_id" to wireId(e.id),
                "action" to action,
                "revision" to (e.revision ?: 0),
                "body" to e.body,
                "topic" to if (action == 3) "" else wireId(e.topic),
                "title" to if (action == 3) "" else e.title,
                "reply_to" to wireId(e.replyTo),
                "attachment" to (e.file?.let { json.toJson(it) } ?: ""),
            )
        queue(m, "send", step(m, "send", "event" to event))
        m.pending.last().addProperty("localMessage", e.id)
    }

    private fun project(g: Chat, result: JsonObject) {
        val change = result.getAsJsonObject("change") ?: return
        val author = result.string("author")
        val writer = g.mls!!.roster.find { it.person == author }?.name ?: return
        val key = localId(change.string("key").substringAfter('/'))
        if (change["recalled"].asBoolean) {
            messages.apply(g, Event("recall", id = key), author, writer, false)
            return
        }
        if (change["post"].isJsonNull) return
        val post = change.getAsJsonObject("post")
        val kind =
            when (post["action"].asInt) {
                1 -> "text"
                2 -> "move"
                else -> return
            }
        val file =
            post
                .string("attachment")
                .takeIf { it.isNotBlank() }
                ?.let {
                    runCatching { json.fromJson(it, Attachment::class.java) }
                        .getOrNull()
                        ?.takeIf { it.valid() }
                }
        val event =
            Event(
                kind,
                g.id,
                key,
                localId(post.string("topic")),
                post.string("title"),
                post.string("body"),
                replyTo = localId(post.string("reply_to")),
                file = file,
                revision = post["revision"].asLong,
            )
        if (valid(event)) messages.apply(g, event, author, writer, false)
    }

    fun sync(g: Chat, relay: Relay, commit: () -> Unit) {
        val m = checkNotNull(g.mls)
        if (m.checkpoint == null || g.closed) return
        fun acknowledge() {
            if (m.ack == null) return
            request(relay, m, obj("action" to "ack", "id" to m.ack))
            m.ack = null
            commit()
        }
        acknowledge()
        if (m.pending.isNotEmpty()) commit()
        while (m.pending.isNotEmpty()) {
            val item = m.pending.first()
            val messageId = item.get("localMessage")?.asString
            val command = item.deepCopy().apply { remove("localMessage") }
            val uncertain =
                try {
                    request(relay, m, command)
                    false
                } catch (conflict: DeliveryConflict) {
                    // A failed send must not strand the membership commit behind it.
                    // Never re-encrypt old content for an expanded recipient list.
                    if (messageId == null) throw conflict
                    true
                }
            if (messageId != null) {
                g.topics
                    .firstNotNullOfOrNull { t -> t.posts.find { it.id == messageId && it.mine } }
                    ?.let {
                        it.pending = false
                        if (uncertain) it.deliveryUnconfirmed = true
                    }
            }
            m.pending.removeAt(0)
            m.offer?.let { wire ->
                val host = contact(g.host)
                control(
                    host,
                    g,
                    "mlsOffer",
                    obj("card" to card(g), "wire" to wire, "target" to m.target),
                )
                host.mlsPerson = m.roster.first().person
                m.offer = null
            }
            commit()
        }
        if (!g.joined && !m.confirmed) return
        repeat(32) {
            val packet = request(relay, m, obj("action" to "read")) ?: return
            val result =
                step(m, if (g.joined) "receive" else "join", "wire" to packet.string("wire"))
            project(g, result)
            g.joined = true
            m.checkpoint = result.getAsJsonObject("state")
            m.ack = packet.string("id")
            commit()
            acknowledge()
        }
    }

    private class DeliveryConflict : java.io.IOException()

    private fun request(relay: Relay, m: MlsConversation, fields: JsonObject): JsonObject? {
        val token = relay.token(db)
        val conn =
            URL(relayOrigin(relay.origin) + "/v4/group").openConnection(Proxy.NO_PROXY)
                as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.readTimeout = 16000
            conn.connectTimeout = 5000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("X-Device", token)
            val body = fields.deepCopy().apply { addProperty("group", m.route) }
            conn.outputStream.use { it.write(json.toJson(body).encodeToByteArray()) }
            return when (conn.responseCode) {
                200 ->
                    json.fromJson(
                        conn.inputStream.use { it.bounded(100000) }.decodeToString(),
                        JsonObject::class.java,
                    )
                204,
                201 -> null
                409 -> throw DeliveryConflict()
                else -> throw java.io.IOException("MLS delivery unavailable")
            }
        } finally {
            conn.disconnect()
        }
    }
}
