@file:OptIn(ExperimentalJsExport::class)
import messaging.PRODUCT_NAME
import messaging.Prototype

/** Local preview adapter. No sockets, credentials, native key material or persistence. */
@JsExport
class Session {
    private val app = Prototype()
    val brand = PRODUCT_NAME
    fun view(profile: String, actor: String): dynamic {
        val box = app.inbox(profile)
        val state = js("({})")
        state.people = box.people.map { person ->
            val p = js("({})")
            p.id = person.id
            p.name = person.name
            p.canRequest = box.canRequest(actor,person.id)
            p
        }.toTypedArray()
        state.invites = box.invitations(actor).map {
            val request = js("({})")
            request.peer = if (actor == it.from) it.to else it.from
            request.incoming = actor == it.to
            request
        }.toTypedArray()
        state.groups = box.groupInvites(actor).map {
            val invite=js("({})")
            invite.room=it.id
            invite.name=it.name
            invite.owner=it.owner
            invite.roster=it.roster.toTypedArray()
            invite
        }.toTypedArray()
        state.rooms = box.conversations(actor).map { room ->
            val r = js("({})")
            r.id = room.id
            r.name = room.name
            r.owner = room.owner
            r.candidates = box.candidates(actor,room.id).toTypedArray()
            r.members = room.members.toTypedArray()
            r.unread = room.unread
            r.frozen = room.frozen
            r.topics = room.topics.map { topic ->
                val t = js("({})")
                t.id = topic.id
                t.title = topic.title
                t.muted = topic.muted
                t.unread = topic.unread
                t.draft = topic.draft
                t.entries = topic.entries.map { entry ->
                    val e = js("({})")
                    e.id = entry.id
                    e.order = entry.localOrder
                    e.body = entry.body
                    e.from = entry.author
                    e.stamp = entry.stamp
                    e.recalled = entry.recalled
                    e
                }.toTypedArray()
                t
            }.toTypedArray()
            r
        }.toTypedArray()
        return state
    }

    fun act(profile: String, actor: String, action: String, room: String, topic: String,
            value: String, other: String, time: String, command: String?): String {
        val box = app.inbox(profile)
        return box.withCommand(command) {
            when (action) {
                "group" -> return@withCommand box.createGroup(actor,value)
                "invite" -> box.invite(actor,room,value)
                "join","decline" -> box.answer(actor,value,action=="join")
                "send" -> return@withCommand box.send(actor,room,topic,value,time)
                "start" -> return@withCommand box.startTopic(actor,room,value,other,time)
                "draft" -> box.draft(actor,room,topic,value)
                "read" -> box.read(actor,room,topic)
                "mute" -> box.toggleMute(actor,room,topic)
                "request" -> box.request(actor,value)
                "accept" -> return@withCommand box.accept(actor,value)
                "close" -> box.closeRequest(actor,value)
                "block" -> box.block(actor,value)
                "delete","move","recall" -> box.changeMessage(actor,room,topic,value,action,other)
                else -> error("Unsupported command")
            }
            ""
        }
    }
}
