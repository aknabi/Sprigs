package messaging.client

import kotlin.test.*

class MessageRulesTest {
    private val messages = MessageRules { 42L }

    private fun examples(name: String) =
        javaClass.getResourceAsStream("/$name.json")!!.bufferedReader().use {
            json.fromJson(it, com.google.gson.JsonArray::class.java)
        }

    @Test
    fun topicTitlesFollowSharedContract() {
        for (row in examples("titles")) {
            val item = row.asJsonObject
            val input = item["input"].asString
            assertEquals(item["expected"].asString, topicTitle(input).orEmpty(), input)
        }
    }

    @Test
    fun deletionRetainsOnlyAuthorityForSubsequentEdits() {
        val group = Chat(id(), "Picnic", true)
        val text = Event("text", group.id, id(), MAIN, body = "Secret")
        assertTrue(messages.apply(group, text, "alex", "Alex", false))
        val topic = group.topic(MAIN)
        messages.delete(group, topic, topic.posts.single())
        val disk = json.toJson(group)
        assertFalse(disk.contains("Secret"))
        val restored = json.fromJson(disk, Chat::class.java)
        for (row in examples("deleted-group-post")) {
            val item = row.asJsonObject
            val edit = text.copy(type = item["type"].asString, topic = id(), title = "New")
            val change = messages.authorize(restored, edit, item["sender"].asString)
            assertEquals(item["forward"].asBoolean, change != null, item.toString())
            if (change != null) assertFalse(change.applyLocally("Alex", false))
            assertTrue(restored.topics.single().posts.isEmpty())
        }
    }

    @Test
    fun legacyMembershipCannotAffectANewInvitation() {
        val db = Account()
        val host = Contact()
        db.contacts.add(host)
        val groups = GroupDelivery(db, messages)
        val group = id()
        val legacy =
            json.fromJson(
                """{"type":"invite","group":"$group","author":"${id()}","title":"Picnic"}""",
                Event::class.java,
            )
        assertEquals(0L, legacy.membership)
        assertFalse(json.toJson(legacy).contains("generation"))
        groups.receive(host, legacy, false)
        groups.leave(db.chats.single())
        groups.receive(host, legacy, false)
        assertTrue(db.chats.isEmpty())
        val fresh = legacy.copy(generation = 1)
        groups.receive(host, fresh, true)
        val chat = db.chats.single()
        assertTrue(chat.hidden)
        assertFalse(chat.joined)
        chat.joined = true
        groups.receive(host, fresh, false)
        groups.receive(host, legacy.copy(type = "close"), false)
        groups.receive(Contact(), fresh.copy(generation = 2), false)
        assertTrue(chat.joined && !chat.closed && chat.hidden)
    }

    @Test
    fun delayedJoinsCannotActivateARenewedInvitation() {
        val db = Account()
        val group = Chat(id(), "Picnic", true)
        val sender = Contact()
        group.members.add(Member(sender.id, "Hans"))
        group.generations[sender.id] = 1
        db.contacts.add(sender)
        db.chats.add(group)
        val groups = GroupDelivery(db, messages)
        val join = Event("join", group.id)
        groups.receive(sender, join, false)
        assertFalse(group.members.single().active)
        groups.receive(sender, join.copy(generation = 1), false)
        assertTrue(group.members.single().active)
        groups.receive(sender, join.copy(type = "leave"), false)
        assertTrue(group.members.single().active)
        assertEquals(1L, sender.queue.single().generation)
    }

    @Test
    fun aPartialLineCannotHoldThePeerHarnessOpen() {
        val reader = java.io.PipedReader()
        java.io.PipedWriter(reader).use { writer ->
            writer.write("unterminated")
            val error =
                assertFailsWith<IllegalStateException> {
                    reader.buffered().peerLine("partial response", 100)
                }
            assertTrue(error.message!!.contains("partial response"))
        }
    }
}
