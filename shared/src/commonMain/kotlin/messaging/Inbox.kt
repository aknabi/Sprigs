package messaging

data class Person(val id: String, val name: String)
data class Entry(val id: String, val author: String, val body: String, val stamp: String, val recalled: Boolean, val localOrder: Int)
data class Timeline(val id: String, val title: String, val entries: List<Entry>, val draft: String,
                    val muted: Boolean, val unread: Int, val latestUnread: Entry?, val draftOrder: Int)
data class Conversation(val id: String, val name: String, val members: List<String>,
                        val branches: List<Timeline>, val frozen: Boolean, val owner: String?) {
    // Only visible branches make it into this actor's view. Mute affects alerts, not navigation.
    val unread = branches.sumOf { it.unread }
    val badgeUnread = branches.filterNot { it.muted }.sumOf { it.unread }
    val draftBranchId = branches.filter { it.draftOrder > 0 }.maxByOrNull { it.draftOrder }?.id
    private val newest = branches.filter { it.latestUnread != null }.maxByOrNull { it.latestUnread!!.localOrder }
    val unreadBranchId = newest?.id
    val unreadEntryId = newest?.latestUnread?.id
    val preferredBranchId = draftBranchId ?: unreadBranchId ?: "main"
}
data class Invitation(val from: String, val to: String)

private data class Draft(val text: String, val order: Int)

private class Branch(val id: String, val title: String) {
    val entries = mutableListOf<Entry>()
    val drafts = mutableMapOf<String, Draft>()
    val muted = mutableSetOf<String>()
    val hidden = mutableSetOf<String>()
}
data class GroupInvite(val id: String, val name: String, val owner: String, val roster: List<String>)

private sealed class Chat(val id: String) {
    abstract val members: Set<String>
    private val main = Branch("main", "Main")
    val topics = mutableListOf<Branch>()
    val branches get() = listOf(main) + topics
    val seen = mutableMapOf<String, MutableSet<String>>()
    val deleted = mutableMapOf<String, MutableSet<String>>()
    val suppressed = mutableMapOf<String, MutableSet<String>>()
    var frozen = false

    fun branch(id: String) = if (id == main.id) main
        else requireNotNull(topics.find { it.id == id }) { "Unknown topic" }
    open fun joinedAfter(actor: String) = 0
}

private class DirectChat(id: String, a: String, b: String) : Chat(id) {
    override val members = setOf(a, b)
    fun peer(actor: String) = members.single { it != actor }
}

private class GroupChat(id: String, val title: String, val owner: String) : Chat(id) {
    override val members = mutableSetOf(owner)
    val invited = mutableSetOf<String>()
    private val joinedAt = mutableMapOf<String, Int>()
    override fun joinedAfter(actor: String) = joinedAt[actor] ?: 0

    fun answer(actor: String, join: Boolean, order: Int) {
        require(!frozen && actor in invited)
        if (join) {
            require(members.size < 32 && actor !in members)
            joinedAt[actor] = order
            members.add(actor)
        }
        invited.remove(actor)
    }
}

/**
 * A deterministic single-process simulation. Each instance models exactly one inbox provider.
 * Actors and timestamps are supplied by a local demo harness, never by a network client.
 * Replace the harness with verified peers and a transactional event store before real delivery.
 */
class Inbox(val profile: String, val people: List<Person>) {
    private val chats = mutableListOf<Chat>()
    private val groups get() = chats.filterIsInstance<GroupChat>()
    private val pending = mutableSetOf<Invitation>()
    private val blocked = mutableSetOf<Invitation>()
    private var nextId = 0
    // Editing a local draft must never advance a shared event ID.
    private var draftOrder = 0
    private var commandId: String? = null
    private var commandIndex = 0

    // A replayed demo action can arrive after unrelated local activity. Carry
    // stable IDs across replicas while keeping display order a local concern.
    internal fun <T> withCommand(key: String?, action: () -> T): T {
        require(key == null || key.matches(Regex("[a-f0-9-]{36}")))
        commandId = key
        commandIndex = 0
        return try { action() } finally { commandId = null }
    }
    private fun id(): String {
        nextId++
        return commandId?.let { "$profile-$it-${++commandIndex}" } ?: "$profile-$nextId"
    }
    fun name(person: String) = requireNotNull(people.find { it.id == person }) { "Unknown person" }.name
    // Only an accepted direct connection allows private messages.
    fun directChat(actor: String, peer: String): String? = chats.firstOrNull {
        it is DirectChat && !it.frozen && actor in it.members && it.peer(actor) == peer
    }?.id

    fun canRequest(actor: String, peer: String): Boolean {
        name(actor); name(peer)
        val pair = listOf(Invitation(actor,peer), Invitation(peer,actor))
        return actor != peer && directChat(actor,peer) == null && pair.none { it in pending || it in blocked }
    }
    fun request(actor: String, peer: String) {
        require(canRequest(actor,peer)) { "Request unavailable" }
        pending.add(Invitation(actor,peer))
    }
    fun invitations(actor: String) = pending.filter { it.to == actor || it.from == actor }
    fun closeRequest(actor: String, peer: String) {
        pending.remove(Invitation(actor,peer))
        pending.remove(Invitation(peer,actor))
    }
    fun accept(actor: String, sender: String): String {
        require(pending.remove(Invitation(sender,actor))) { "No pending request" }
        return DirectChat(id(), actor, sender).also { chats.add(it) }.id
    }
    fun block(actor: String, peer: String) {
        name(actor); name(peer)
        require(actor != peer)
        closeRequest(actor,peer)
        blocked.add(Invitation(actor,peer))
        chats.filter { actor in it.members && peer in it.members }.forEach {
            it.frozen = true
            if (it is GroupChat) it.invited.clear()
        }
        groups.forEach {
            when (it.owner) {
                actor -> it.invited.remove(peer)
                peer -> it.invited.remove(actor)
            }
        }
    }
    fun createGroup(actor: String, title: String): String {
        name(actor)
        require(title.trim().length in 1..64)
        return GroupChat(id(), title.trim(), actor).also { chats.add(it) }.id
    }
    fun candidates(actor: String, chatId: String): List<String> {
        val group = chat(actor, chatId) as? GroupChat ?: return emptyList()
        if (group.owner != actor || group.frozen || group.members.size + group.invited.size >= 32) return emptyList()
        return people.map { it.id }.filter {
            it !in group.members && it !in group.invited && directChat(actor, it) != null
        }
    }
    fun invite(actor: String, groupId: String, peer: String) {
        val group = chat(actor, groupId)
        require(group is GroupChat && peer in candidates(actor, groupId))
        group.invited.add(peer)
    }
    fun groupInvites(actor: String): List<GroupInvite> = groups.filter {
        actor in it.invited && !it.frozen
    }.map { GroupInvite(it.id, it.title, it.owner, it.members.toList()) }
    fun answer(actor: String, groupId: String, join: Boolean) {
        val group = requireNotNull(groups.find { it.id == groupId })
        require(directChat(group.owner, actor) != null)
        group.answer(actor, join, nextId)
    }

    private fun chat(actor: String, chatId: String): Chat =
        requireNotNull(chats.find { it.id == chatId && actor in it.members }) { "Conversation unavailable" }
    private fun writable(actor: String, chatId: String) =
        chat(actor,chatId).also { require(!it.frozen) { "Connection closed" } }
    private fun visible(actor: String, chatId: String, branchId: String) =
        chat(actor,chatId).branch(branchId).also { require(actor !in it.hidden) }
    private fun body(text: String): String {
        require(text.isNotBlank() && text.encodeToByteArray().size <= 16384) { "Enter 1–16384 bytes" }
        return text.trim()
    }
    fun startTopic(actor: String, chatId: String, title: String, text: String, stamp: String): String {
        val r = writable(actor,chatId)
        val clean = title.trim()
        require(clean.length in 1..64 && !clean.equals("Main", ignoreCase = true)) { "Choose another title" }
        val first = body(text)
        val t = Branch(id(),clean)
        t.entries.add(Entry(id(),actor,first,stamp,false,nextId))
        r.topics.add(t)
        return t.id
    }
    fun draft(actor: String, chatId: String, branchId: String, text: String) {
        writable(actor,chatId)
        val drafts = visible(actor,chatId,branchId).drafts
        if (text.isEmpty()) drafts.remove(actor)
        else if (drafts[actor]?.text != text) drafts[actor] = Draft(text, ++draftOrder)
    }
    fun send(actor: String, chatId: String, branchId: String, text: String, stamp: String): String {
        writable(actor,chatId)
        val t = visible(actor,chatId,branchId)
        val message = Entry(id(),actor,body(text),stamp,false,nextId)
        t.entries.add(message)
        t.drafts.remove(actor)
        return message.id
    }
    fun read(actor: String, chatId: String, branchId: String) {
        val r = chat(actor,chatId)
        val t = visible(actor,chatId,branchId)
        val seen = r.seen.getOrPut(actor) { mutableSetOf() }
        t.entries.filterNot { it.id in r.suppressed[actor].orEmpty() }.forEach { seen.add(it.id) }
    }
    fun toggleMute(actor: String, chatId: String, branchId: String) {
        val muted = visible(actor,chatId,branchId).muted
        if (!muted.remove(actor)) muted.add(actor)
    }
    // Only exercised by policy tests. No UI unlock path until a protected store exists.
    internal fun hide(actor: String, chatId: String, branchId: String) {
        require(branchId != "main")
        chat(actor,chatId).branch(branchId).hidden.add(actor)
    }
    fun changeMessage(actor: String, chatId: String, branchId: String, entryId: String, action: String, target: String = "") {
        val r = chat(actor,chatId)
        val t = visible(actor,chatId,branchId)
        val index = t.entries.indexOfFirst { it.id == entryId }
        require(index >= 0 && t.entries[index].localOrder > r.joinedAfter(actor) && entryId !in r.suppressed[actor].orEmpty() && entryId !in r.deleted[actor].orEmpty())
        val e = t.entries[index]
        if (action == "delete") {
            r.deleted.getOrPut(actor) { mutableSetOf() }.add(e.id)
            return
        }
        require(!r.frozen && e.author == actor && !e.recalled)
        when (action) {
            "recall" -> t.entries[index] = e.copy(body = "", recalled = true)
            "move" -> {
                require(target != branchId)
                val to = visible(actor,chatId,target)
                t.hidden.forEach { r.suppressed.getOrPut(it) { mutableSetOf() }.add(e.id) }
                t.entries.removeAt(index)
                to.entries.add(e)
                to.entries.sortBy { it.localOrder }
            }
            else -> error("Unknown operation")
        }
    }
    fun conversations(actor: String): List<Conversation> = chats.filter { actor in it.members }.map { r ->
        val title = when (r) {
            is DirectChat -> name(r.peer(actor))
            is GroupChat -> r.title
        }
        val branches = r.branches.filterNot { actor in it.hidden }.map { t ->
            val entries = t.entries.filterNot {
                it.localOrder <= r.joinedAfter(actor) || it.id in r.deleted[actor].orEmpty() || it.id in r.suppressed[actor].orEmpty()
            }
            val unread = entries.filter {
                !r.frozen && it.author != actor && !it.recalled && it.id !in r.seen[actor].orEmpty()
            }
            val draft = t.drafts[actor]?.takeUnless { r.frozen }
            Timeline(t.id, t.title, entries, draft?.text.orEmpty(), actor in t.muted, unread.size,
                unread.maxByOrNull { it.localOrder }, draft?.takeIf { it.text.isNotBlank() }?.order ?: 0)
        }
        Conversation(r.id,title,r.members.toList(),branches,r.frozen,(r as? GroupChat)?.owner)
    }
}
