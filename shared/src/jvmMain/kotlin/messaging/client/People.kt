package messaging.client

/** How a contact came to this profile. Local only, like nicknames and notes. */
enum class Source {
    UNKNOWN,
    CODE,
    JOINED,
    INVITE,
    HANDLE,
}

const val MAX_NICKNAME = 40

/** For this reader's eyes. Groups and cards use the name a person chose. */
val Chat.called
    get() = nick.ifBlank { name }

/** Where a search found someone, so the inbox can say why. */
enum class Found {
    NAME,
    TOPIC,
    INVITE,
    NOTE,
    VOICE,
}

/** [main] is the localized name of the first topic. */
fun Chat.find(query: String, main: String): Found? {
    fun String?.has() = this != null && contains(query, true)
    return when {
        nick.has() || name.has() -> Found.NAME
        topics.any { (if (it.id == MAIN) main else it.title).has() } -> Found.TOPIC
        via.has() -> Found.INVITE
        note.has() -> Found.NOTE
        spoken(query) != null -> Found.VOICE
        else -> null
    }
}

/** The newest voice message whose words were written out here, with its topic. */
fun Chat.spoken(query: String): Pair<Topic, Post>? =
    if (query.isBlank()) null
    else
        topics
            .filter { !it.archived }
            .flatMap { t -> t.posts.map { t to it } }
            .lastOrNull { (_, p) -> p.voice?.words?.contains(query, true) == true }

/**
 * Came through this invitation. A label can be used twice or left blank, so only the ID proves
 * anything. Older contacts kept no ID. Searching finds them by the words of the label.
 */
fun Chat.through(id: String?) = id != null && inviteId == id

/** Everything of the open profile that isn't a chat yet. Only [todo] needs its reader. */
class Pending(
    val review: List<Invitation>,
    val messages: Int,
    val checks: List<Request>,
    val groups: List<Chat>,
    /** Contacts who want to change their name or photo. */
    val cards: List<Chat>,
    val waiting: List<Request>,
    val waitingGroups: List<Chat>,
    val codes: List<Request>,
    val invites: List<InviteView>,
    /** Past their time here. Each goes by itself once its service confirms that nobody used it. */
    val expired: List<Request>,
    val ended: List<InviteView>,
) {
    val todo
        get() = review.size + messages + checks.size + groups.size + cards.size

    val empty
        get() =
            todo + waiting.size + waitingGroups.size + codes.size + invites.size + expired.size +
                ended.size == 0
}

/**
 * Nothing at all in a hidden inbox. There, not even the number of open requests may show, because
 * an empty hidden inbox must look the same.
 */
fun InboxView.pending(now: Long = System.currentTimeMillis()): Pending {
    if (access != Access.NORMAL)
        return Pending(
            emptyList(), 0, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
            emptyList(), emptyList(), emptyList(),
        )
    val open = requests.filter { it.phase != Phase.BLOCKED && it.phase != Phase.CLOSED }
    val (own, theirs) = open.partition { it.phase == Phase.INVITED && it.mine && !it.answered }
    val (live, over) = invites.partition { it.active && it.until > now }
    val joining = chats.filter { !it.joined && !it.closed }
    return Pending(
        pendingInvites,
        firstContacts,
        theirs.filter { it.phase == Phase.VERIFY },
        joining.filter { !it.awaitingWelcome },
        chats.filter { it.offered != null && !it.closed },
        theirs.filter { it.phase != Phase.VERIFY },
        joining.filter { it.awaitingWelcome },
        own.filter { it.expires > now },
        live,
        own.filter { it.expires <= now } + requests.filter { it.phase == Phase.CLOSED },
        over,
    )
}

/**
 * The first letter, number or emoji of the first two words that have one. [characters] splits a word
 * into what a reader sees as one character. All clients read protocol/fixtures/initials.json.
 */
fun initials(name: String, characters: (String) -> List<String>): String =
    name.trim()
        .split(Regex("\\s+"))
        .mapNotNull { word ->
            characters(word).find { c ->
                c.codePoints().anyMatch {
                    Character.isLetter(it) ||
                        Character.getType(it).toByte() in
                            listOf(
                                Character.DECIMAL_DIGIT_NUMBER,
                                Character.LETTER_NUMBER,
                                Character.OTHER_NUMBER,
                                Character.OTHER_SYMBOL,
                            )
                }
            }
        }
        .take(2)
        .joinToString("")
        .uppercase()
