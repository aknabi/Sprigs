package messaging.client

import com.google.gson.Gson
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import messaging.relay.Checkpoint

internal val json = Gson()

internal fun id() = UUID.randomUUID().toString()

private val rng = SecureRandom()

internal fun random(n: Int) = ByteArray(n).also { rng.nextBytes(it) }

internal fun encode(bytes: ByteArray) =
    Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

internal const val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

internal fun inviteCode(length: Int = 12) =
    (1..length).map { alphabet[rng.nextInt(alphabet.length)] }.joinToString("")

/** Undo grouping only. Links go through [parseInvitation], which checks their whole shape. */
fun cleanCode(input: String) =
    input.trim().filterNot { it.isWhitespace() || it == '-' }.uppercase()

fun validCode(code: String) = code.length == 12 && code.all { it in alphabet }

fun prettyCode(code: String) = code.chunked(4).joinToString(" ")

fun link(code: String) = "sprigs://connect/$code"

interface Vault {
    fun load(): ByteArray?

    fun save(bytes: ByteArray)
}

class VaultFailure(cause: Throwable) : Exception("Device storage unavailable", cause)

class InvalidInvitation : Exception()

internal fun provision(
    origin: String,
    device: String,
    code: String,
    claimant: String,
    action: String,
    introduction: String? = null,
): String {
    if (!validCode(code)) throw InvalidInvitation()
    require(action in setOf("invite", "join", "cancel", "invitation-status"))
    val route =
        if (introduction == null) action
        else {
            require(
                action in setOf("invite", "join") && introduction.matches(Regex("[a-f0-9]{32}"))
            )
            "federated-$action"
        }
    val conn =
        URL(relayOrigin(origin) + "/v2/$route").openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try {
        conn.instanceFollowRedirects = false
        conn.useCaches = false
        conn.readTimeout = 5000
        conn.connectTimeout = 3500
        conn.requestMethod = "POST"
        conn.setRequestProperty("Authorization", "Bearer $claimant")
        conn.setRequestProperty("X-Invitation", code)
        if (introduction != null) conn.setRequestProperty("X-Introduction", introduction)
        conn.setRequestProperty("X-Device", device)
        val status = conn.responseCode
        if (action == "cancel")
            return when (status) {
                204,
                404 -> "cancelled"
                409 -> "claimed"
                else -> throw java.io.IOException("Cancellation unavailable")
            }
        when (status) {
            200 ->
                return conn.inputStream.bufferedReader().use {
                    it.readLine().also { line ->
                        require(line.length < 200)
                        if (introduction != null) require(line.startsWith("sprf."))
                    }
                }
            400,
            404,
            409 -> throw InvalidInvitation()
            else -> throw java.io.IOException("Invitation unavailable")
        }
    } finally {
        conn.disconnect()
    }
}

internal class Pins {
    val salt = random(16)
    var primary = ""
    val alternatives = mutableListOf<String>()
    var attempts = 0
    var nextTry = 0L

    fun digest(pin: String): String {
        require(pin.matches(Regex("[0-9]{6,12}")))
        val spec = PBEKeySpec(pin.toCharArray(), salt, 120000, 256)
        return try {
            encode(
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            )
        } finally {
            spec.clearPassword()
        }
    }

    fun match(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
}

enum class Access {
    NORMAL,
    HIDDEN,
    EMPTY,
}

enum class Phase {
    INVITED,
    VERIFY,
    WAITING,
    CONNECTED,
    CLOSED,
    BLOCKED,
}

const val MAIN = "main"
internal const val OWNER = "owner"

class Post(
    val id: String = "",
    val author: String = "",
    val writer: String = "",
    var text: String = "",
    val time: Long = 0,
    var unread: Boolean = false,
    var recalled: Boolean = false,
    var pending: Boolean = false,
    val mine: Boolean = false,
    val replyTo: String = "",
    var file: Attachment? = null,
    internal var sealedBody: String? = null,
    internal var originalRelay: String? = null,
    internal var revision: Long = 0,
    var deliveryUnconfirmed: Boolean = false,
    /** Local only. See [VoiceNote]. */
    var voice: VoiceNote? = null,
)

class Topic(val id: String = MAIN, var title: String = "") {
    @Transient var alertUntil = 0L
    internal var sealedTitle: String? = null
    internal var alias = ""
    var archived = false
    var draft = ""
    var replying = ""

    fun quoted(id: String) = if (id.isEmpty()) null else posts.find { it.id == id && !it.recalled }

    var edited = 0L
    var muted = false
    var hidden = false
    val posts = mutableListOf<Post>()
    val unread
        get() = posts.count { it.unread }

    // A move can append an older post. For equal timestamps prefer the last arrival.
    val latestUnread: Post?
        get() = posts.asReversed().asSequence().filter { it.unread }.maxByOrNull { it.time }

    val latestPost: Post?
        get() = posts.asReversed().maxByOrNull { it.time }

    val recent
        get() = maxOf(edited, latestPost?.time ?: 0L)
}

class Member(val id: String = "", val name: String = "", var active: Boolean = false)

class Chat(val id: String = "", var name: String = "", val group: Boolean = false) {
    var hidden = false

    /** Written by and for this profile only. No event or card is ever built from it. */
    var note = ""

    /** This reader's own name for a contact. Sealed with the note of a hidden one. */
    var nick = ""

    /** The photo of an accepted card, and what an accepted card changed before. */
    var photo = ""
    internal val past = mutableListOf<NameChange>()

    /** Only this contact’s accepted changes. Never look them up by a shared display name. */
    @Transient var acceptedHistory: List<NameChange> = emptyList()
        internal set

    /** A card this reader hasn't answered yet. Sealed by itself, because it can arrive locked. */
    var offered: Card? = null
    internal var sealedCard: String? = null
    @Transient var told: Told? = null

    /** The name of this profile that this contact or group knows, and that messages carry. */
    @Transient var knows = ""

    /** This profile's name in a group, once its own has changed. */
    internal var shownAs = ""
    internal var sealedNote: String? = null
    /** This inbox is the chat's own, so notes and origins are shown and may be changed here. */
    @Transient var local = true
    @Transient var source = Source.UNKNOWN
    @Transient var via: String? = null
    @Transient var inviteId: String? = null
    /** When the contact was added and when this reader accepted its code. 0 if not recorded. */
    @Transient var added = 0L
    @Transient var approvedAt = 0L
    @Transient var alertUntil = 0L
    @Transient var deliveryPaused = false
    @Transient var deliveryOffline = false
    @Transient var safety = ""
    @Transient var canLink = false
    @Transient var replacing = false
    @Transient var renewalDue = false
    @Transient var linkedLabel = ""
    var joined = true
    var closed = false
    var host = ""
    var origin = ""
    var me = OWNER
    internal var generation = 0L
    internal var mls: MlsConversation? = null
    @Transient var isMls = false
    @Transient var mlsDirect = false
    @Transient var federated = false
    @Transient var awaitingWelcome = false
    internal val generations = mutableMapOf<String, Long>()
    internal val deferred = mutableMapOf<String, Event>()
    internal val removedAuthors = mutableMapOf<String, String>()
    val members = mutableListOf<Member>()
    val topics = mutableListOf(Topic())
    val owner
        get() = group && host.isEmpty()

    val unread
        get() = topics.sumOf { it.unread }

    val newest
        get() = topics.maxOfOrNull { it.recent } ?: 0L

    fun topic(id: String) = topics.first { it.id == id }

    fun preferred(unreadOnly: Boolean = false): Topic {
        if (!unreadOnly)
            topics
                .filter { it.draft.isNotBlank() }
                .maxByOrNull { it.edited }
                ?.let {
                    return it
                }
        return topics
            .mapNotNull { t -> t.latestUnread?.let { t to it.time } }
            .maxByOrNull { it.second }
            ?.first ?: topics.first()
    }
}

class Request(
    val id: String,
    val name: String,
    val phase: Phase,
    val fingerprint: String?,
    val invite: String?,
    val expires: Long,
    val deliveryPaused: Boolean = false,
    val deliveryOffline: Boolean = false,
    val replaces: String? = null,
    val route: String = "",
    val via: String? = null,
    /** Its one-time code is this profile's own, also after it expired. */
    val mine: Boolean = invite != null,
    val added: Long = 0,
    /** The other person's key has arrived. Their name follows. */
    val answered: Boolean = false,
)

/** What the chats of one inbox take on this device. Another inbox is not mentioned. */
class Storage(
    val total: Int = 0,
    val chats: List<Item> = emptyList(),
    val kept: Int = 0,
    val keptBytes: Long = 0,
    val written: Int = 0,
) {
    class Item(val id: String, val bytes: Int, val messages: Int)
}

class InboxView(
    val name: String,
    val chats: List<Chat>,
    val requests: List<Request>,
    val hasPin: Boolean,
    val deviceLock: Boolean,
    val access: Access,
    val offline: Boolean,
    val revision: Long,
    val relays: List<RelayView> = emptyList(),
    val identity: String = "",
    val firstContacts: Int = 0,
    val canTransfer: Boolean = true,
    val invites: List<InviteView> = emptyList(),
    val pendingInvites: List<Invitation> = emptyList(),
    val quiet: Quiet = Quiet(),
    val voiceDays: Int = 0,
    val photo: String = "",
    /** Changes of names and photos, newest first. Hidden contacts keep theirs to themselves. */
    val history: List<Pair<String?, NameChange>> = emptyList(),
) {
    /**
     * Codes that could still reach this profile, one-time codes included. An unconfirmed one
     * counts, because the service may already have it.
     */
    fun activeInvites(now: Long = System.currentTimeMillis()) =
        requests.count { it.invite != null && it.expires > now } +
            invites.count { it.active && it.until > now }
}

internal data class Event(
    val type: String = "",
    val group: String = "",
    val id: String = "",
    val topic: String = "",
    val title: String = "",
    val body: String = "",
    val author: String = "",
    val writer: String = "",
    val members: List<Member> = emptyList(),
    val replyTo: String = "",
    var file: Attachment? = null,
    val linkUntil: Long? = null,
    val foundation: com.google.gson.JsonObject? = null,
    val generation: Long? = null,
    val revision: Long? = null,
) {
    // Older frames, including ordinary direct messages, omit this field.
    val membership
        get() = generation ?: 0L
}

internal class TopicGrant(val scope: String, val chat: String, val topic: String, val until: Long)

internal class Contact {
    var mlsPerson: String? = null
    var offer = ""
    var offerUntil = 0L
    var grant: TopicGrant? = null
    var replaces: String? = null
    var id = id()
    var setup = ""
    var origin = ""
    var state: Checkpoint? = null
    var invite = ""
    var expires = 0L
    var via: String? = null
    var inviteId: String? = null
    var source = ""
    var created = 0L
    var approvedAt = 0L
    var told: Told? = null

    /** How this contact knows this profile, once its name has changed. */
    var shownAs = ""

    /** The signed name of this connection, as last received. */
    var introduced = ""
    var identityKey = ""
    var person = ""
    var name = ""
    var approving = false
    var closing = false
    var blocked = false
    var removed = false
    val queue = mutableListOf<Event>()
    val phase
        get() =
            when {
                blocked -> Phase.BLOCKED
                state?.ended == true || closing || removed -> Phase.CLOSED
                state?.approved == true && state?.confirmed == true && person.isNotEmpty() ->
                    Phase.CONNECTED
                approving || state?.approved == true -> Phase.WAITING
                person.isNotEmpty() -> Phase.VERIFY
                else -> Phase.INVITED
            }
}

internal class Membership(val host: String, val generation: Long)

internal class PendingInvite(val code: String = "", val origin: String = "", val since: Long = 0)

internal class Account {
    val invites = mutableListOf<ContactInvite>()
    val pendingInvites = mutableListOf<PendingInvite>()
    var mls: MlsIdentity? = null
    val departed = mutableMapOf<String, Membership>()
    val version = 1
    val uid = id()
    var signing: SigningKey? = null
    var primaryRelay = ""
    val relays = mutableListOf<Relay>()
    val claimant = encode(random(32))
    var name = ""
    var deviceLock = false
    var quiet: Quiet? = null

    /** Something arrived in quiet time. One alert follows if it is still unread then. */
    var missed = false

    /** One of [VOICE_DAYS], or 0 while cleanup is off. */
    var voiceDays = 0

    /** Chosen for sharing. It goes to nobody until it is sent. */
    var photo = ""
    val history = mutableListOf<NameChange>()

    /**
     * Every message, roster and group card names its sender. It names them the way that chat knows
     * them, so a new name reaches nobody it wasn't sent to.
     */
    fun nameIn(c: Chat): String =
        if (!c.group) nameFor(c.id)
        else c.shownAs.ifEmpty { if (c.owner) name else nameFor(c.host) }

    fun nameFor(id: String): String =
        contacts.firstOrNull { it.id == id }?.let { it.told?.name ?: it.shownAs }.orEmpty()
            .ifEmpty { name }

    /** In a new group: the name all of its members know, or the present one. */
    fun nameFor(ids: Collection<String>) = ids.map(::nameFor).distinct().singleOrNull() ?: name

    fun keepNames() {
        for (c in chats) if (c.group && c.shownAs.isEmpty()) c.shownAs = nameIn(c)
        for (c in contacts)
            if (c.shownAs.isEmpty() && c.state?.sentName != null) c.shownAs = name
    }
    var protection: HiddenHistory? = null
    val pins = Pins()
    val contacts = mutableListOf<Contact>()
    val chats = mutableListOf<Chat>()
}
