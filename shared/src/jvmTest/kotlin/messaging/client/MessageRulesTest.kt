package messaging.client

import kotlin.test.*

class MessageRulesTest {
    @Test
    fun earlyChangesSurviveRestartAndAreScopedToTheAuthor() {
        val chat = Chat(id())
        val text = Event("text", id = id(), topic = MAIN, body = "Secret")
        val recall = text.copy(type = "recall")
        messages.apply(chat, recall, "petra", "Petra", false)
        val disk = json.toJson(chat)
        assertFalse(disk.contains("Secret"))
        val restored = json.fromJson(disk, Chat::class.java)
        messages.apply(restored, text, "petra", "Petra", false)
        assertEquals(0, restored.unread)
        assertTrue(restored.topic(MAIN).posts.single().recalled)
        val next = text.copy(id = id())
        val move = next.copy(type = "move", topic = id(), title = "Drinks", revision = 2)
        messages.apply(restored, move, "petra", "Petra", false)
        messages.apply(restored, move.copy(topic = MAIN, revision = 1), "petra", "Petra", false)
        messages.apply(restored, next.copy(type = "recall"), "other", "Other", false)
        messages.apply(restored, next, "petra", "Petra", false)
        assertEquals(next.id, restored.topic(move.topic).posts.single().id)
        assertEquals(1, restored.unread)
    }

    private val messages = MessageRules { 42L }

    private fun examples(name: String) =
        javaClass.getResourceAsStream("/$name.json")!!.bufferedReader().use {
            json.fromJson(it, com.google.gson.JsonArray::class.java)
        }

    private fun inbox(vararg chats: Chat) =
        InboxView("Pat", chats.toList(), emptyList(), false, false, Access.NORMAL, false, 1)

    @Test
    fun foregroundAlertsCompareMessagesAcrossAllTopicsOfOneChat() {
        fun chat(topic: String, message: String) = Chat("petra").apply {
            if (topic != MAIN) topics.add(Topic(topic))
            this.topic(topic).posts.add(Post(message, unread = true))
        }
        val before = inbox(chat(MAIN, "old"))
        val moved = chat("jobs", "old")
        assertNull(inbox(moved).newAlertSince(before, "", ""))
        val replacement = chat(MAIN, "new")
        assertEquals("petra" to MAIN, inbox(replacement).newAlertSince(before, "", ""))
        assertNull(inbox(replacement).newAlertSince(before, "petra", MAIN))
        assertNull(inbox(replacement.apply { deliveryPaused = true }).newAlertSince(before, "", ""))
        val other = Chat("alex").apply { topic(MAIN).posts.add(Post("old", unread = true)) }
        assertEquals("alex" to MAIN, inbox(other).newAlertSince(before, "", ""))
    }

    @Test
    fun newestUnreadIsIndependentOfWhereAnOlderPostWasMoved() {
        val chat = Chat("petra")
        val main = chat.topic(MAIN)
        main.posts.add(Post("latest", time = 30, unread = true))
        main.posts.add(Post("moved", time = 10, unread = true))
        val jobs = Topic("jobs")
        jobs.posts.add(Post("other", time = 20, unread = true))
        chat.topics.add(jobs)
        assertSame(main, chat.preferred())
        assertEquals(30L, chat.newest)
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
        group.members.add(Member(sender.id, "Petra"))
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
