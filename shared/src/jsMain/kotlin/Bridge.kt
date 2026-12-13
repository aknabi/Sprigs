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
            invite.groupId=it.id
            invite.name=it.name
            invite.owner=it.owner
            invite.roster=it.roster.toTypedArray()
            invite
        }.toTypedArray()
        state.chats = box.conversations(actor).map { chat ->
            val r = js("({})")
            r.id = chat.id
            r.name = chat.name
            r.owner = chat.owner
            r.candidates = box.candidates(actor,chat.id).toTypedArray()
            r.members = chat.members.toTypedArray()
            r.unread = chat.unread
            r.draftBranch = chat.draftBranchId
            r.unreadBranch = chat.unreadBranchId
            r.unreadEntry = chat.unreadEntryId
            r.preferredBranch = chat.preferredBranchId
            r.frozen = chat.frozen
            r.branches = chat.branches.map { branch ->
                val t = js("({})")
                t.id = branch.id
                t.title = branch.title
                t.muted = branch.muted
                t.unread = branch.unread
                t.draft = branch.draft
                t.entries = branch.entries.map { entry ->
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

    fun act(profile: String, actor: String, action: String, chat: String, branch: String,
            value: String, other: String, time: String, command: String?): String {
        val box = app.inbox(profile)
        return box.withCommand(command) {
            when (action) {
                "group" -> return@withCommand box.createGroup(actor,value)
                "invite" -> box.invite(actor,chat,value)
                "join","decline" -> box.answer(actor,value,action=="join")
                "send" -> return@withCommand box.send(actor,chat,branch,value,time)
                "start" -> return@withCommand box.startTopic(actor,chat,value,other,time)
                "draft" -> box.draft(actor,chat,branch,value)
                "read" -> box.read(actor,chat,branch)
                "mute" -> box.toggleMute(actor,chat,branch)
                "request" -> box.request(actor,value)
                "accept" -> return@withCommand box.accept(actor,value)
                "close" -> box.closeRequest(actor,value)
                "block" -> box.block(actor,value)
                "delete","move","recall" -> box.changeMessage(actor,chat,branch,value,action,other)
                else -> error("Unsupported command")
            }
            ""
        }
    }
}
