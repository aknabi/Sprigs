package messaging.client

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// Only these projections leave the serialized vault worker.
class HandleInbox(
    val shared: Boolean,
    val live: Boolean,
    val mine: String?,
    val mode: String,
    val notes: List<FirstContact>,
    internal val scope: String = "",
)

class HandleResult
internal constructor(
    internal val binding: Binding,
    val sameRelay: Boolean,
    val homeOrigin: String?,
    val federated: Boolean,
) {
    val name
        get() = binding.name

    val canWrite
        get() = binding.mode == "public"
}

class FirstContact
internal constructor(
    val id: String,
    val name: String,
    val text: String,
    val isReply: Boolean,
    val canInvite: Boolean,
    val hasInvitation: Boolean,
    val verified: Boolean,
    internal val proof: String,
    val pending: ReplyStage? = null,
)

class DirectoryFailure(val status: Int) : IOException("Directory request failed")

internal sealed interface Answer {
    data class Message(val text: String) : Answer

    data object Invite : Answer

    data object Retry : Answer
}

enum class ReplyStage {
    DELIVERY,
    CLEANUP,
}

class ReplyPending(val stage: ReplyStage) : IOException()

// The sealed profile holds the exact signed envelope. A retry never generates
// a second invitation or turns an uncertain send into a different answer.
internal class SavedReply(
    val proof: String,
    val envelope: Introduction,
    val code: String,
    val expires: Long,
    var setup: String = "",
    var stage: ReplyStage = ReplyStage.DELIVERY,
    var contact: String? = null,
)

internal class DirectoryKeys(
    val network: String,
    val home: String,
    val account: String,
    val signing: SigningKey = SigningKey.generate(),
    val receiving: SigningKey = SigningKey.generate(),
    val pins: MutableMap<String, Binding> = mutableMapOf(),
    val sent: MutableMap<String, SentIntro> = mutableMapOf(),
    var active: Boolean = false,
    var replies: MutableMap<String, SavedReply>? = null,
)

internal class SentIntro(
    val name: String,
    val owner: String,
    val home: String,
    val account: String,
    val until: Long,
)

internal class Binding(
    val network: String,
    val name: String,
    val home: String,
    val account: String,
    val owner: String,
    val box: String,
    val mode: String,
    val revision: Long,
    var proof: String = "",
) {
    fun message() =
        listOf("Sprigs/handle/v1", network, name, home, account, owner, box, mode, revision)
            .joinToString("/")

    fun verify() {
        require(
            validHandle(name) &&
                mode in setOf("closed", "requests", "public") &&
                revision in 1..9007199254740991L
        )
        require(listOf(network, home, account).all { it.token() } && owner.token(91))
        point(box)
        require(SigningKey.verify(owner, message(), proof))
    }
}

internal class Introduction(
    val network: String,
    val id: String,
    val kind: String,
    val from: String,
    val account: String,
    val to: String,
    val recipient: String,
    val target: String,
    val revision: Long,
    val sender: String,
    val key: String,
    val returnKey: String,
    val until: Long,
    var content: String = "",
    var proof: String = "",
) {
    fun header() =
        listOf(
                "Sprigs/introduction/v1",
                network,
                id,
                kind,
                from,
                account,
                to,
                recipient,
                target,
                revision,
                sender,
                key,
                returnKey,
                until,
            )
            .joinToString("/")
}

private class IntroBody(val name: String, val text: String, val invitation: String)

private class Status(
    val network: String,
    val home: String,
    val account: String,
    val shared: Boolean,
    val live: Boolean,
    val federation: Boolean,
    val mine: Binding?,
    val notes: List<Introduction>,
) {
    // Bind explicit consent to the audience and policy shown on screen.
    fun scope() = listOf(network, home, account, shared, mine?.message()).joinToString("/")
}

private fun seconds() = System.currentTimeMillis() / 1000

private fun String.token(n: Int = 32) =
    runCatching {
            val b = decode(this)
            b.size == n && encode(b) == this
        }
        .getOrDefault(false)

private val handlePattern = Regex("[a-z][a-z0-9_]{2,23}")

fun validHandle(value: String) = handlePattern.matches(value)

fun normalizedHandle(raw: String): String {
    val value = raw.trim().removePrefix("@")
    require(Regex("[a-zA-Z][a-zA-Z0-9_]{2,23}").matches(value))
    return value.lowercase()
}

// The wire protocol uses uncompressed X9.63 points for agreement and
// DER SubjectPublicKeyInfo for signatures. Check the named curve explicitly.
private val p256 =
    byteArrayOf(
        48,
        89,
        48,
        19,
        6,
        7,
        42,
        -122,
        72,
        -50,
        61,
        2,
        1,
        6,
        8,
        42,
        -122,
        72,
        -50,
        61,
        3,
        1,
        7,
        3,
        66,
        0,
    )

private fun point(encoded: String): java.security.PublicKey {
    require(encoded.token(65))
    val b = decode(encoded)
    require(b[0] == 4.toByte())
    return KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(p256 + b))
}

private fun SigningKey.raw(): String {
    val b = decode(pub)
    require(b.size == 91 && b.copyOfRange(0, 26).contentEquals(p256))
    return encode(b.copyOfRange(26, 91))
}

private fun introCipher(
    local: SigningKey,
    remote: String,
    header: String,
    iv: ByteArray,
    mode: Int,
): Cipher {
    val factory = KeyFactory.getInstance("EC")
    val secret =
        KeyAgreement.getInstance("ECDH").run {
            init(factory.generatePrivate(PKCS8EncodedKeySpec(decode(local.secret))))
            doPhase(point(remote), true)
            generateSecret()
        }
    fun hmac(key: ByteArray, input: ByteArray) =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(input)
        }
    val aad = header.encodeToByteArray()
    val prk = hmac(MessageDigest.getInstance("SHA-256").digest(aad), secret)
    secret.fill(0)
    val aes = hmac(prk, "Sprigs/public-inbox/v1".encodeToByteArray() + byteArrayOf(1))
    prk.fill(0)
    return try {
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(aes, "AES"), GCMParameterSpec(128, iv))
            updateAAD(aad)
        }
    } finally {
        aes.fill(0)
    }
}

internal class HandleClient(
    private val relay: Relay,
    private val profile: Account,
    private val save: () -> Unit,
) {
    private fun call(action: String, fields: Map<String, Any> = emptyMap()): String {
        relay.requireEnabled()
        try {
            return request(action, fields, relay.token(profile))
        } catch (e: DirectoryFailure) {
            if (e.status != 401) throw e
            // A restarted service forgets sessions. Authentication precedes every mutation.
            relay.expires = 0
            return request(action, fields, relay.token(profile))
        }
    }

    private fun request(action: String, fields: Map<String, Any>, session: String): String {
        val conn =
            URL(relayOrigin(relay.origin) + "/v3/names").openConnection(Proxy.NO_PROXY)
                as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.connectTimeout = 4000
            conn.readTimeout = 10000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("X-Device", session)
            val payload = json.toJson(fields + ("action" to action)).encodeToByteArray()
            require(payload.size <= 8192)
            conn.setFixedLengthStreamingMode(payload.size)
            conn.outputStream.use { it.write(payload) }
            if (conn.responseCode != 200) {
                if (conn.responseCode == 401) relay.expires = 0
                throw DirectoryFailure(conn.responseCode)
            }
            val limit = if (action == "status") 262144 else 4096
            val out = ByteArrayOutputStream()
            conn.inputStream.use { stream ->
                val buf = ByteArray(4096)
                while (true) {
                    val n = stream.read(buf)
                    if (n < 0) break
                    require(out.size() + n <= limit)
                    out.write(buf, 0, n)
                }
            }
            return out.toByteArray().decodeToString(throwOnInvalidSequence = true)
        } finally {
            conn.disconnect()
        }
    }

    private fun status(): Status {
        val s = json.fromJson(call("status"), Status::class.java)
        require(listOf(s.network, s.home, s.account).all { it.token() } && s.notes.size <= 40)
        require(
            s.notes.all { it.id.matches(Regex("[0-9a-f]{32}")) } &&
                s.notes.map { it.id }.distinct().size == s.notes.size
        )
        val k = relay.directory
        if (k != null && (s.network != k.network || s.home != k.home || s.account != k.account))
            throw DirectoryFailure(412)
        s.mine?.let { c ->
            try {
                c.verify()
            } catch (_: Exception) {
                throw DirectoryFailure(412)
            }
            if (
                k == null ||
                    c.network != s.network ||
                    c.account != s.account ||
                    c.home != s.home ||
                    c.owner != k.signing.pub ||
                    c.box != k.receiving.raw()
            )
                throw DirectoryFailure(412)
            val old = k.pins[c.name]
            if (old != null && !consistent(old, c)) throw DirectoryFailure(412)
            if (old?.revision != c.revision || !k.active) {
                k.active = true
                k.pins[c.name] = c
                save()
            }
        }
        if (k != null && s.mine == null && k.pins.values.any { it.owner == k.signing.pub })
            throw DirectoryFailure(412)
        return s
    }

    private fun keys(s: Status): DirectoryKeys {
        if (!s.live) throw DirectoryFailure(503)
        return relay.directory
            ?: DirectoryKeys(s.network, s.home, s.account).also {
                relay.directory = it
                save()
            }
    }

    private fun consistent(old: Binding, c: Binding) =
        old.owner == c.owner &&
            old.box == c.box &&
            old.account == c.account &&
            old.home == c.home &&
            (c.revision > old.revision ||
                c.revision == old.revision && old.message() == c.message())

    fun claim(raw: String, mode: String, expected: HandleInbox?) {
        val name = normalizedHandle(raw)
        val s = status()
        if (expected != null && expected.scope != s.scope()) throw DirectoryFailure(412)
        val k = keys(s)
        val previous = s.mine
        require(previous == null || previous.name == name)
        val c =
            Binding(
                s.network,
                name,
                s.home,
                s.account,
                k.signing.pub,
                k.receiving.raw(),
                mode,
                (previous?.revision ?: 0) + 1,
            )
        c.proof = k.signing.sign(c.message())
        c.verify()
        call("claim", mapOf("card" to c))
        k.pins[name] = c
        k.active = true
        save()
    }

    fun lookup(raw: String): HandleResult {
        val name = normalizedHandle(raw)
        val s = status()
        val k = keys(s)
        val reply =
            com.google.gson.JsonParser.parseString(call("lookup", mapOf("name" to name)))
                .asJsonObject
        val c = json.fromJson(reply, Binding::class.java)
        try {
            c.verify()
        } catch (_: Exception) {
            throw DirectoryFailure(412)
        }
        require(
            c.network == s.network && c.name == name && c.mode != "closed" && c.account != s.account
        )
        val old = k.pins[name]
        if (old != null && !consistent(old, c)) throw DirectoryFailure(412)
        k.pins[name] = c
        save()
        val local = c.home == s.home
        val origin =
            if (local) relay.origin
            else runCatching { displayOrigin(reply.get("homeOrigin").asString) }.getOrNull()
        return HandleResult(c, local, origin, !local && s.federation)
    }

    fun send(result: HandleResult, text: String) {
        val c = result.binding
        val s = status()
        val k = keys(s)
        if (c.network != s.network || k.pins[c.name]?.message() != c.message())
            throw DirectoryFailure(412)
        require(if (result.canWrite) text.isNotBlank() else text.isEmpty())
        val note = seal(s, k, c, null, text, "")
        call("send", mapOf("note" to note))
    }

    private fun seal(
        s: Status,
        k: DirectoryKeys,
        c: Binding?,
        n: Introduction?,
        text: String,
        invitation: String,
    ): Introduction {
        require(
            text.length <= 360 && text.encodeToByteArray(throwOnInvalidSequence = true).size <= 1200
        )
        val ephemeral = SigningKey.generate()
        val kind = if (n != null) "reply" else if (c!!.mode == "public") "message" else "request"
        val x =
            Introduction(
                s.network,
                random(16).joinToString("") { "%02x".format(it) },
                kind,
                s.home,
                s.account,
                n?.from ?: c!!.home,
                n?.account ?: c!!.account,
                n?.id ?: c!!.name,
                c?.revision ?: 0,
                k.signing.pub,
                ephemeral.raw(),
                k.receiving.raw(),
                seconds() + 86400,
            )
        val body = json.toJson(IntroBody(profile.name, text, invitation)).encodeToByteArray()
        require(body.size <= 1508)
        val iv = random(12)
        x.content =
            encode(
                iv +
                    introCipher(
                            ephemeral,
                            n?.returnKey ?: c!!.box,
                            x.header(),
                            iv,
                            Cipher.ENCRYPT_MODE,
                        )
                        .doFinal(body)
            )
        x.proof = k.signing.sign(x.header() + "/" + x.content)
        if (c != null) {
            // A reply accepted right before the original expiry has its own 24-hour lifetime.
            k.sent.entries.removeAll { it.value.until + 86460 <= seconds() }
            k.sent[x.id] = SentIntro(c.name, c.owner, c.home, c.account, x.until)
            k.active = true
            save()
        }
        return x
    }

    private fun open(s: Status, n: Introduction): IntroBody {
        val k = checkNotNull(relay.directory)
        require(
            n.network == s.network &&
                n.recipient == s.account &&
                n.to == s.home &&
                n.until in (seconds() + 1)..(seconds() + 86460)
        )
        require(
            n.from.token() &&
                n.account.token() &&
                n.sender.token(91) &&
                n.id.matches(Regex("[0-9a-f]{32}"))
        )
        val sent = if (n.kind == "reply") checkNotNull(k.sent[n.target]) else null
        if (sent != null) {
            require(
                n.revision == 0L &&
                    n.until <= sent.until + 86460 &&
                    sent.owner == n.sender &&
                    sent.home == n.from &&
                    sent.account == n.account
            )
        } else {
            require(
                n.kind in setOf("message", "request") &&
                    s.mine != null &&
                    s.mine.name == n.target &&
                    n.revision in 1..s.mine.revision
            )
            if (n.revision == s.mine.revision)
                require(s.mine.mode == "public" || s.mine.mode == "requests" && n.kind == "request")
        }
        require(SigningKey.verify(n.sender, n.header() + "/" + n.content, n.proof))
        point(n.returnKey)
        val sealed = decode(n.content)
        require(sealed.size in 29..1536)
        val raw =
            introCipher(
                    k.receiving,
                    n.key,
                    n.header(),
                    sealed.copyOfRange(0, 12),
                    Cipher.DECRYPT_MODE,
                )
                .doFinal(sealed, 12, sealed.size - 12)
        val body =
            json.fromJson(raw.decodeToString(throwOnInvalidSequence = true), IntroBody::class.java)
        require(
            body.name.isNotBlank() &&
                body.name.length <= 40 &&
                body.name.none { it.isISOControl() || it.category == CharCategory.FORMAT } &&
                body.text.length <= 360
        )
        require(
            body.invitation.isEmpty() ||
                sent != null && (s.home == n.from || s.federation) && validCode(body.invitation)
        )
        return IntroBody(
            sent?.let { "@" + it.name } ?: body.name,
            if (n.kind == "request") "" else body.text,
            body.invitation,
        )
    }

    fun list(): HandleInbox {
        val s = status()
        // Dismissal may have reached the service just before the response was lost.
        if (
            relay.directory?.replies?.entries?.removeAll { (id, r) ->
                s.notes.none { it.id == id && it.proof == r.proof }
            } == true
        )
            save()
        val items =
            s.notes
                .filter { it.until > seconds() }
                .map { n ->
                    try {
                        val body = open(s, n)
                        FirstContact(
                            n.id,
                            body.name,
                            body.text,
                            n.kind == "reply",
                            n.kind != "reply" && (n.from == s.home || s.federation),
                            body.invitation.isNotEmpty(),
                            true,
                            n.proof,
                            relay.directory
                                ?.replies
                                ?.get(n.id)
                                ?.takeIf { it.proof == n.proof }
                                ?.stage,
                        )
                    } catch (_: Exception) {
                        FirstContact(n.id, "", "", false, false, false, false, "")
                    }
                }
        return HandleInbox(
            s.shared,
            s.live,
            s.mine?.name,
            s.mine?.mode ?: "closed",
            items,
            s.scope(),
        )
    }

    fun count() = status().notes.count { it.until > seconds() }

    fun respond(item: FirstContact, choice: Answer, install: (SavedReply) -> String): String? {
        val reply = prepareReply(item, choice)
        try {
            if (reply.stage == ReplyStage.DELIVERY) {
                deliver(reply)
                if (reply.setup.isNotEmpty()) reply.contact = install(reply)
                reply.stage = ReplyStage.CLEANUP
                save()
            }
            finish(item)
            return reply.contact
        } catch (e: IOException) {
            if (relay.directory?.replies?.get(item.id) == null) throw e
            throw ReplyPending(reply.stage)
        }
    }

    private fun prepareReply(item: FirstContact, choice: Answer): SavedReply {
        val s = status()
        val original = original(s, item)
        open(s, original)
        require(item.verified && original.kind != "reply")
        val keys = keys(s)
        val replies = keys.replies ?: mutableMapOf<String, SavedReply>().also { keys.replies = it }
        replies[item.id]?.let { saved ->
            require(saved.proof == item.proof)
            if (choice != Answer.Retry) throw ReplyPending(saved.stage)
            return saved
        }
        val (text, code) =
            when (choice) {
                Answer.Retry -> throw DirectoryFailure(404)
                Answer.Invite -> {
                    require(item.canInvite && (original.from == s.home || s.federation))
                    "" to inviteCode()
                }
                is Answer.Message -> {
                    require(choice.text.isNotBlank())
                    choice.text to ""
                }
            }
        val note = seal(s, keys, null, original, text, code)
        return SavedReply(original.proof, note, code, seconds() + 900).also {
            replies[item.id] = it
            save()
        }
    }

    private fun deliver(reply: SavedReply) {
        if (reply.code.isNotEmpty()) {
            if (
                reply.expires <= seconds() &&
                    (reply.setup.isEmpty() ||
                        relay.invitationStatus(profile, reply.code) == "expired")
            ) {
                clearReply(reply.envelope.target)
                throw InvalidInvitation()
            }
            if (reply.setup.isEmpty()) {
                val introduction =
                    reply.envelope.target.takeIf { reply.envelope.from != reply.envelope.to }
                reply.setup = relay.pair(profile, reply.code, "invite", introduction)
                save()
            }
        }
        try {
            call("send", mapOf("note" to reply.envelope))
        } catch (issue: DirectoryFailure) {
            if (issue.status !in listOf(400, 403, 404, 409)) throw issue
            if (reply.setup.isNotEmpty() && relay.pair(profile, reply.code, "cancel") == "claimed")
                throw ReplyPending(ReplyStage.DELIVERY)
            clearReply(reply.envelope.target)
            throw issue
        }
    }

    private fun finish(item: FirstContact) {
        try {
            dismiss(item, false)
        } catch (e: DirectoryFailure) {
            if (e.status != 404) throw e
            clearReply(item.id)
        }
    }

    private fun clearReply(id: String) {
        if (relay.directory?.replies?.remove(id) != null) save()
    }

    private fun original(s: Status, item: FirstContact): Introduction {
        val n =
            s.notes.singleOrNull {
                it.id == item.id && it.proof == item.proof && it.until > seconds()
            } ?: throw DirectoryFailure(404)
        return n
    }

    fun join(item: FirstContact): String {
        val s = status()
        val n = original(s, item)
        val code = open(s, n).invitation.also { require(validCode(it)) }
        return relay.pair(profile, code, "join", n.id.takeIf { n.from != s.home })
    }

    fun dismiss(item: FirstContact, block: Boolean) {
        require(item.id.matches(Regex("[0-9a-f]{32}")))
        call(if (block) "block" else "dismiss", mapOf("id" to item.id))
        clearReply(item.id)
    }
}
