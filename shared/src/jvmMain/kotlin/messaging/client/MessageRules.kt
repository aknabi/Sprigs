package messaging.client

internal fun valid(e: Event) =
    try {
        (e.file?.valid() != false) &&
            e.membership in 0..9007199254740991L &&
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

internal class MessageRules(private val now: () -> Long) {
    fun delete(chat: Chat, topic: Topic, post: Post) {
        if (topic.replying == post.id) topic.replying = ""
        if (chat.owner) chat.removedAuthors[post.id] = post.author
        topic.posts.remove(post)
    }

    fun apply(c: Chat, e: Event, author: String, name: String, mine: Boolean): Boolean =
        authorize(c, e, author)?.applyLocally(name, mine) == true

    // A valid edit may have no visible target on this installation.
    fun authorize(c: Chat, e: Event, author: String): Change? {
        if (e.id.length != 36 || (e.revision ?: 0) !in 0..9007199254740991L) return null
        if (
            e.type != "recall" &&
                e.topic != MAIN &&
                (e.topic.length != 36 || topicTitle(e.title) == null)
        )
            return null
        val source = c.topics.firstOrNull { t -> t.posts.any { it.id == e.id } }
        val post = source?.posts?.first { it.id == e.id }
        val previous = post?.author ?: c.removedAuthors[e.id]
        when (e.type) {
            "text" -> if (previous != null || e.body.isBlank()) return null
            "move",
            "recall" -> {
                if (previous == null) {
                    val key = "$author/${e.id}"
                    val old = c.deferred[key]
                    if (old == null && c.deferred.size >= 256) return null
                    if (old?.type == "recall" || (e.type == "move" &&
                        (old?.revision ?: 0) > (e.revision ?: 0))) return null
                    // Hidden titles must not enter the ordinary vault. Resolve at delivery.
                    c.deferred[key] = Event(e.type, id = e.id, topic = e.topic,
                        title = if (c.hidden || c.topics.any { it.hidden }) "" else e.title,
                        revision = e.revision)
                } else if (previous != author || post?.recalled == true ||
                    (e.type == "move" && post != null && post.revision > 0 &&
                        post.revision >= (e.revision ?: 0))) return null
            }
            else -> return null
        }
        return Change(c, e, author, source, post)
    }

    inner class Change(
        private val c: Chat,
        private val e: Event,
        private val author: String,
        private val source: Topic?,
        private val post: Post?,
    ) {
        fun applyLocally(name: String, mine: Boolean): Boolean {
            if (e.type != "text") {
                if (source == null || post == null) return false
                // A remote move must never surface a previously hidden message.
                if (
                    e.type == "move" &&
                        !mine &&
                        source.hidden &&
                        c.topics.none { it.id == e.topic && it.hidden }
                )
                    return false
                if (source.replying == post.id) source.replying = ""
                if (e.type == "recall") {
                    post.text = ""
                    post.recalled = true
                    post.file = null
                    post.voice = null
                    post.sealedBody = null
                    post.unread = false
                    return true
                }
                val dest = target()
                dest.archived = false
                source.posts.remove(post)
                post.revision = e.revision ?: 0
                dest.posts.add(post)
                return true
            }
            val t = target()
            t.archived = false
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
            c.deferred.remove("$author/${e.id}")?.let { edit ->
                val resolved = if (edit.type == "move" && edit.title.isEmpty() && edit.topic != MAIN)
                    edit.copy(title = c.topics.find { it.id == edit.topic }?.title.orEmpty())
                else edit
                authorize(c, resolved, author)?.applyLocally(name, mine)
            }
            return true
        }

        private fun target(): Topic {
            c.topics
                .find { it.id == e.topic }
                ?.let {
                    return it
                }
            return Topic(e.topic, e.title.trim()).also { c.topics.add(it) }
        }
    }
}
