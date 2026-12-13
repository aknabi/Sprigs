package messaging

data class Person(val id: String, val name: String)
data class Entry(val id: String, val author: String, val body: String, val stamp: String, val recalled: Boolean)
data class Timeline(val id: String, val title: String, val entries: List<Entry>, val draft: String,
                    val muted: Boolean, val unread: Int)
data class Conversation(val id: String, val name: String, val members: List<String>,
                        val topics: List<Timeline>, val frozen: Boolean) {
    val unread: Int get() = topics.filterNot { it.muted }.sumOf { it.unread }
}
data class Invitation(val from: String, val to: String)

private class Topic(val id: String, val title: String) {
    val entries = mutableListOf<Entry>()
    val drafts = mutableMapOf<String, String>()
    val muted = mutableSetOf<String>()
    val hidden = mutableSetOf<String>()
}
private class Room(val id: String, val members: Set<String>, val group: String?) {
    val topics = mutableListOf(Topic("main", "Main"))
    val seen = mutableMapOf<String, MutableSet<String>>()
    val deleted = mutableMapOf<String, MutableSet<String>>()
    val suppressed = mutableMapOf<String, MutableSet<String>>()
    var frozen = false
    fun topic(id: String) = requireNotNull(topics.find { it.id == id }) { "Unknown topic" }
}

/**
 * A deterministic single-process simulation. Each instance models exactly one inbox provider.
 * Actors and timestamps are supplied by a local demo harness, never by a network client.
 * Replace the harness with verified peers and a transactional event store before real delivery.
 */
class Inbox(val profile: String, val people: List<Person>) {
    private val rooms = mutableListOf<Room>()
    private val pending = mutableSetOf<Invitation>()
    private val blocked = mutableSetOf<Invitation>()
    private var nextId = 0
    private fun id() = "$profile-${++nextId}"
    fun name(person: String) = requireNotNull(people.find { it.id == person }) { "Unknown person" }.name
    private fun related(a: String, b: String) =
        rooms.any { !it.frozen && it.group == null && it.members == setOf(a,b) }

    fun canRequest(actor: String, peer: String): Boolean {
        name(actor); name(peer)
        val pair = listOf(Invitation(actor,peer), Invitation(peer,actor))
        return actor != peer && !related(actor,peer) && pair.none { it in pending || it in blocked }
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
        return addRoom(setOf(actor,sender), null)
    }
    fun block(actor: String, peer: String) {
        name(actor); name(peer)
        require(actor != peer)
        closeRequest(actor,peer)
        blocked.add(Invitation(actor,peer))
        rooms.filter { actor in it.members && peer in it.members }.forEach { it.frozen = true }
    }
    private fun addRoom(roster: Set<String>, title: String?): String {
        val room = Room(id(), roster, title)
        rooms.add(room)
        return room.id
    }
    // A fake authorization boundary for fixtures. Real groups require signed roster consent.
    internal fun confirmedGroup(title: String, roster: Set<String>, approved: Set<String>): String {
        require(title.isNotBlank() && roster.size in 3..32 && approved == roster)
        require(roster.all { a -> roster.all { b -> a == b || related(a,b) } })
        return addRoom(roster.toSet(),title.trim())
    }
    private fun room(actor: String, roomId: String): Room =
        requireNotNull(rooms.find { it.id == roomId && actor in it.members }) { "Conversation unavailable" }
    private fun writable(actor: String, roomId: String) =
        room(actor,roomId).also { require(!it.frozen) { "Connection closed" } }
    private fun visible(actor: String, roomId: String, topicId: String) =
        room(actor,roomId).topic(topicId).also { require(actor !in it.hidden) }
    private fun body(text: String): String {
        require(text.isNotBlank() && text.encodeToByteArray().size <= 16384) { "Enter 1–16384 bytes" }
        return text.trim()
    }
    fun startTopic(actor: String, roomId: String, title: String, text: String, stamp: String): String {
        val r = writable(actor,roomId)
        val clean = title.trim()
        require(clean.length in 1..64 && !clean.equals("Main", ignoreCase = true)) { "Choose another title" }
        val first = body(text)
        val t = Topic(id(),clean)
        t.entries.add(Entry(id(),actor,first,stamp,false))
        r.topics.add(t)
        return t.id
    }
    fun draft(actor: String, roomId: String, topicId: String, text: String) {
        writable(actor,roomId)
        visible(actor,roomId,topicId).drafts[actor] = text
    }
    fun send(actor: String, roomId: String, topicId: String, text: String, stamp: String): String {
        writable(actor,roomId)
        val t = visible(actor,roomId,topicId)
        val message = Entry(id(),actor,body(text),stamp,false)
        t.entries.add(message)
        t.drafts.remove(actor)
        return message.id
    }
    fun read(actor: String, roomId: String, topicId: String) {
        val r = room(actor,roomId)
        val t = visible(actor,roomId,topicId)
        val seen = r.seen.getOrPut(actor) { mutableSetOf() }
        t.entries.filterNot { it.id in r.suppressed[actor].orEmpty() }.forEach { seen.add(it.id) }
    }
    fun toggleMute(actor: String, roomId: String, topicId: String) {
        val muted = visible(actor,roomId,topicId).muted
        if (!muted.remove(actor)) muted.add(actor)
    }
    // Only exercised by policy tests. No UI unlock path until a protected store exists.
    internal fun hide(actor: String, roomId: String, topicId: String) {
        require(topicId != "main")
        room(actor,roomId).topic(topicId).hidden.add(actor)
    }
    fun changeMessage(actor: String, roomId: String, topicId: String, entryId: String, action: String, target: String = "") {
        val r = room(actor,roomId)
        val t = visible(actor,roomId,topicId)
        val index = t.entries.indexOfFirst { it.id == entryId }
        require(index >= 0 && entryId !in r.suppressed[actor].orEmpty() && entryId !in r.deleted[actor].orEmpty())
        val e = t.entries[index]
        if (action == "delete") {
            r.deleted.getOrPut(actor) { mutableSetOf() }.add(e.id)
            return
        }
        require(!r.frozen && e.author == actor && !e.recalled)
        when (action) {
            "recall" -> t.entries[index] = e.copy(body = "", recalled = true)
            "move" -> {
                require(target != topicId)
                val to = visible(actor,roomId,target)
                t.hidden.forEach { r.suppressed.getOrPut(it) { mutableSetOf() }.add(e.id) }
                t.entries.removeAt(index)
                to.entries.add(e)
                to.entries.sortBy { it.id.substringAfterLast('-').toInt() }
            }
            else -> error("Unknown operation")
        }
    }
    fun conversations(actor: String): List<Conversation> = rooms.filter { actor in it.members }.map { r ->
        val title = r.group ?: name(r.members.first { it != actor })
        val topics = r.topics.filterNot { actor in it.hidden }.map { t ->
            val entries = t.entries.filterNot {
                it.id in r.deleted[actor].orEmpty() || it.id in r.suppressed[actor].orEmpty()
            }
            val unread = entries.count {
                !r.frozen && it.author != actor && !it.recalled && it.id !in r.seen[actor].orEmpty()
            }
            Timeline(t.id,t.title,entries,t.drafts[actor].orEmpty(),actor in t.muted,unread)
        }
        Conversation(r.id,title,r.members.toList(),topics,r.frozen)
    }
}
