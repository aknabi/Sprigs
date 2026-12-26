package messaging.client

/** Mutate the roster and per-contact outboxes in the caller's receive checkpoint. */
internal class GroupDelivery(private val db: Account, private val messages: MessageRules) {
    private fun contact(id: String) = db.contacts.first { it.id == id }

    private fun enqueue(group: Chat, recipient: String, event: Event) {
        val generation = if (group.owner) group.generations[recipient] ?: 0L else group.generation
        contact(recipient)
            .queue
            .add(if (generation == 0L) event else event.copy(generation = generation))
    }

    fun distribute(group: Chat, event: Event, except: String = "") {
        if (!group.owner) {
            enqueue(group, group.host, event)
            return
        }
        for (member in group.members) if (member.active && member.id != except)
            enqueue(group, member.id, event)
    }

    private fun roster(group: Chat) {
        val people = listOf(Member(OWNER, db.nameIn(group), true)) + group.members.filter { it.active }
        distribute(group, Event("roster", group.id, members = people))
    }

    fun invite(group: Chat, person: Contact) {
        check(
            group.owner &&
                !group.closed &&
                person.phase == Phase.CONNECTED &&
                group.members.none { it.id == person.id } &&
                group.origin == person.origin &&
                group.members.size < 20
        )
        group.members.add(Member(person.id, person.name))
        enqueue(group, person.id, Event("invite", group.id, title = group.name, author = person.id))
    }

    fun remove(group: Chat, person: String, notify: Boolean = false) {
        check(group.owner && !group.closed && group.members.removeAll { it.id == person })
        if (notify) enqueue(group, person, Event("close", group.id))
        group.generations[person] = (group.generations[person] ?: 0L) + 1
        roster(group)
    }

    fun detach(person: String) {
        for (group in db.chats.filter { it.group && !it.closed }) {
            if (group.host == person) group.closed = true
            if (group.owner && group.members.any { it.id == person }) {
                if (group.mls != null) MlsDelivery(db, messages).remove(group, person, false)
                else remove(group, person)
            }
        }
    }

    fun leave(group: Chat) {
        check(group.group)
        if (!group.owner) {
            db.departed[group.id] = Membership(group.host, group.generation)
            if (!group.closed) distribute(group, Event("leave", group.id))
        } else if (!group.closed) {
            for (member in group.members) enqueue(group, member.id, Event("close", group.id))
        }
        db.chats.remove(group)
    }

    fun receive(sender: Contact, e: Event, hidden: Boolean) {
        val group = db.chats.find { it.id == e.group }
        if (e.type == "invite") {
            invitation(group, sender, e, hidden)
            return
        }
        if (group == null || !group.group || group.closed) return
        if (group.owner) fromMember(group, sender, e)
        else if (group.host == sender.id && group.generation == e.membership) fromOwner(group, e)
    }

    private fun invitation(previous: Chat?, sender: Contact, e: Event, hidden: Boolean) {
        if (e.title.isBlank() || e.author.length != 36) return
        if (
            previous != null &&
                (!previous.group ||
                    previous.host != sender.id ||
                    previous.me != e.author ||
                    e.membership <= previous.generation)
        )
            return
        val last = db.departed[e.group]
        if (last != null && (last.host != sender.id || e.membership <= last.generation)) return

        val group = previous ?: Chat(e.group, e.title, true).also { db.chats.add(it) }
        db.departed.remove(e.group)
        group.host = sender.id
        group.origin = sender.origin
        group.me = e.author
        group.generation = e.membership
        group.joined = false
        group.closed = false
        group.hidden = group.hidden || hidden
        group.members.clear()
        group.members.add(Member(OWNER, sender.name, true))
    }

    private fun fromMember(group: Chat, sender: Contact, e: Event) {
        val member = group.members.firstOrNull { it.id == sender.id } ?: return
        if (e.membership != (group.generations[sender.id] ?: 0L)) return
        when (e.type) {
            "join" ->
                if (!member.active) {
                    member.active = true
                    roster(group)
                }
            "leave" -> remove(group, sender.id)
            else -> {
                if (!member.active) return
                val change = messages.authorize(group, e, sender.id) ?: return
                // Local visibility, including Delete for me, cannot veto an authorized edit.
                change.applyLocally(sender.name, false)
                val outbound =
                    Event(
                        e.type,
                        group.id,
                        e.id,
                        e.topic,
                        e.title,
                        if (e.type == "text") e.body else "",
                        sender.id,
                        sender.name,
                        revision = e.revision,
                        replyTo = e.replyTo,
                        file = if (e.type == "text") e.file else null,
                    )
                distribute(group, outbound, sender.id)
            }
        }
    }

    private fun fromOwner(group: Chat, e: Event) {
        when {
            e.type == "close" -> group.closed = true
            !group.joined -> return
            e.type == "roster" -> {
                if (
                    e.members.none { it.id == group.me } ||
                        e.members.none { it.id == OWNER } ||
                        e.members.any { !it.active }
                )
                    return
                group.members.clear()
                group.members.addAll(e.members)
            }
            e.author != group.me -> {
                val author = group.members.find { it.active && it.id == e.author } ?: return
                messages.apply(group, e, author.id, author.name, false)
            }
        }
    }
}
