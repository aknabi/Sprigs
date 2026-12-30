package messaging.client

// This is an installation setting. Neither Account nor its backups contain a window.
// Android supplies a boot counter, elapsedRealtime and a separate Keystore vault.
class AlertWindows(
    private val vault: Vault? = null,
    private val epoch: () -> Long = { 0L },
    private val wall: () -> Long = System::currentTimeMillis,
    private val elapsed: () -> Long = { System.nanoTime() / 1_000_000L },
    private val boot: () -> Int = { 0 },
    private val clearPosted: () -> Unit = {},
    private val cancelEverywhere: (() -> Unit)? = null,
) {
    private data class Window(
        val chat: String,
        val topic: String?,
        val epoch: Long,
        val boot: Int,
        val wall: Long,
        val elapsed: Long,
        val duration: Long,
    )

    private var entries =
        runCatching {
                vault?.load()?.let {
                    json.fromJson(it.decodeToString(), Array<Window>::class.java).toList()
                }
            }
            .getOrNull()
            .orEmpty()

    private fun remaining(w: Window): Long {
        if (w.boot < 0 || w.boot != boot() || w.epoch != epoch()) return 0
        val dt = elapsed() - w.elapsed
        val age = wall() - w.wall
        if (dt < 0 || age < 0) return 0
        return (w.duration - maxOf(dt, age)).coerceAtLeast(0)
    }

    private fun live(): List<Window> {
        entries = entries.filter { remaining(it) > 0 }
        return entries
    }

    private fun store(next: List<Window>) {
        vault?.save(json.toJson(next).encodeToByteArray())
        entries = next
    }

    internal fun change(chat: String, topic: String?, hours: Int, expectedEpoch: Long = epoch()) {
        require(hours in listOf(0, 1, 4, 12, 24))
        val keep = live().filterNot { it.chat == chat && (topic == null || it.topic == topic) }
        if (hours == 0) {
            store(keep)
            clearPosted()
            return
        }
        val generation = boot()
        require(generation >= 0)
        store(
            keep +
                Window(chat, topic, expectedEpoch, generation, wall(), elapsed(), hours * 3600000L)
        )
    }

    internal fun forget(chat: String) {
        if (live().any { it.chat == chat }) change(chat, null, 0)
    }

    internal fun cancel() {
        cancelEverywhere?.invoke()
        entries = emptyList()
        clearPosted()
        store(emptyList())
    }

    internal fun until(chat: String, topic: String?): Long {
        val window = live().firstOrNull { it.chat == chat && it.topic == topic } ?: return 0
        return wall() + remaining(window)
    }

    internal fun active(chat: Chat, topic: Topic): Long {
        if (!chat.hidden && !topic.hidden && !topic.muted) return 0
        return live()
            .filter {
                it.chat == chat.id && (it.topic == topic.id || it.topic == null && chat.hidden)
            }
            .maxOfOrNull { remaining(it) } ?: 0
    }

    internal fun generation() = epoch()
}

// No sender, topic, body or hidden count can escape the background policy.
class DeliveryDecision(val ordinaryCount: Int, private val temporary: () -> Long) {
    fun temporaryMillis() = temporary()
}

// A topic is a mutable location. Compare IDs across the entire chat so moving a post
// never creates an arrival, even when a recall changes the unread total in the same poll.
internal class Arrivals(previous: List<Chat>) {
    private val known = previous.associate { c ->
        val ids = mutableSetOf<String>()
        for (topic in c.topics) topic.posts.mapTo(ids) { it.id }
        c.id to ids
    }

    private fun fresh(chat: Chat, post: Post) =
        post.unread && !post.mine && !post.recalled && known[chat.id]?.contains(post.id) != true

    fun newest(chats: List<Chat>, openChat: String, openTopic: String): Pair<String, String>? {
        var newest: Post? = null
        var destination: Pair<String, String>? = null
        for (c in chats) {
            if (c.hidden || c.closed || !c.joined || c.deliveryPaused || c.replacing) continue
            for (t in c.topics) {
                if (t.hidden || t.muted || (c.id == openChat && t.id == openTopic)) continue
                for (post in t.posts) {
                    if (fresh(c, post) && (newest == null || post.time > newest.time)) {
                        newest = post
                        destination = c.id to t.id
                    }
                }
            }
        }
        return destination
    }

    private fun ordinary(c: Chat, t: Topic) = !c.hidden && !t.hidden && !t.muted

    fun unread(chats: List<Chat>) =
        chats.sumOf { c -> c.topics.filter { ordinary(c, it) }.sumOf { it.unread } }

    fun delivery(chats: List<Chat>, alerts: AlertWindows, epoch: Long): DeliveryDecision {
        var count = 0
        var ordinary = false
        val temporary = mutableListOf<Pair<Chat, Topic>>()
        for (c in chats) {
            for (t in c.topics) {
                val regular = ordinary(c, t)
                if (regular) count += t.unread
                if (t.posts.none { fresh(c, it) }) continue
                if (regular) ordinary = true else if (alerts.active(c, t) > 0) temporary.add(c to t)
            }
        }
        // Check expiry and emergency cancellation again at the point of display.
        return DeliveryDecision(if (ordinary) count else 0) {
            if (epoch != alerts.generation()) 0L
            else temporary.map { (c, t) -> alerts.active(c, t) }.filter { it > 0 }.minOrNull() ?: 0L
        }
    }
}

fun InboxView.newAlertSince(before: InboxView, chat: String, topic: String): Pair<String, String>? {
    if (access != Access.NORMAL || before.access != Access.NORMAL) return null
    return Arrivals(before.chats).newest(chats, chat, topic)
}
