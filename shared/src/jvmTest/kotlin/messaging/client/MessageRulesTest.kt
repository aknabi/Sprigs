package messaging.client

import kotlin.test.*

class MessageRulesTest {
    private val messages = MessageRules { 42L }

    @Test
    fun topicTitlesFollowSharedContract() {
        val examples =
            javaClass.getResourceAsStream("/titles.json")!!.bufferedReader().use {
                json.fromJson(it, com.google.gson.JsonArray::class.java)
            }
        for (row in examples) {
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
        assertNull(messages.authorize(restored, text, "alex"))
        for (type in listOf("move", "recall")) {
            val edit = Event(type, group.id, text.id, topic = id(), title = "New")
            assertNull(messages.authorize(restored, edit, "hans"))
            val change = assertNotNull(messages.authorize(restored, edit, "alex"))
            assertFalse(change.applyLocally("Alex", false))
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
        assertEquals(0L, legacy.generation)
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
}
