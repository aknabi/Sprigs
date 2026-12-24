package messaging.client

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.net.URL

const val REUSABLE_CODE = 20
const val MAX_INVITE_USES = 20
val inviteUses = listOf(1, 2, 3, 5, 10, MAX_INVITE_USES)
val inviteSeconds = listOf(900L, 3600L, 86400L, 604800L, 2592000L)

/** An opened, scanned or pasted invitation. Holding one has no effect on any service. */
class Invitation(val code: String, val origin: String) {
    val reusable
        get() = code.length == REUSABLE_CODE
}

private const val invitePath = "/ui/connect"

fun inviteLink(origin: String, code: String) = relayOrigin(origin) + invitePath + "#" + code

fun validInvitation(code: String) =
    validCode(code) || code.length == REUSABLE_CODE && code.all { it in alphabet }

/** One strict parser for every source. Anything but the exact shape is refused. */
fun parseInvitation(raw: String): Invitation? {
    val value = raw.trim()
    if (value.isEmpty() || value.length > 400) return null
    if (value.startsWith("sprigs://", true)) {
        if (!value.startsWith("sprigs://connect/", true)) return null
        val code = cleanCode(value.substring(17))
        return if (validCode(code)) Invitation(code, "") else null
    }
    if (value.startsWith("https://", true) || value.startsWith("http://", true)) {
        return runCatching {
                val uri = URI(value)
                require(uri.rawPath == invitePath && uri.rawQuery == null && uri.userInfo == null)
                val code = cleanCode(checkNotNull(uri.rawFragment))
                require(validInvitation(code))
                val port = if (uri.port == -1) "" else ":" + uri.port
                Invitation(code, relayOrigin(uri.scheme.lowercase() + "://" + uri.host.lowercase() + port))
            }
            .getOrNull()
    }
    val code = cleanCode(value)
    return if (validInvitation(code)) Invitation(code, "") else null
}

class InvitesUnsupported : IOException("Reusable invitations unavailable")

class InviteLimit : IOException("Too many invitations or attempts")

/** The code and label stay in the encrypted profile. The service gets a digest and limits. */
internal class ContactInvite(
    val id: String = "",
    var code: String = "",
    val label: String = "",
    var uses: Int = 1,
    val seconds: Long = 0,
    val origin: String = "",
    val created: Long = 0,
) {
    var until = 0L
    var used = 0
    var state = "creating"
}

class InviteView(
    val id: String,
    val code: String,
    val label: String,
    val used: Int,
    val uses: Int,
    val until: Long,
    val state: String,
    val origin: String,
) {
    val open
        get() = state == "open"

    val active
        get() = open || state == "creating"
}

private val inviteStates = setOf("open", "used", "expired", "revoked")

internal class InviteClient(private val relay: Relay, private val db: Account) {
    private fun call(vararg fields: Pair<String, Any>): JsonObject? {
        val credential = relay.token(db)
        val conn =
            URL(relayOrigin(relay.origin) + "/v4/contacts").openConnection(Proxy.NO_PROXY)
                as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.connectTimeout = 3500
            conn.readTimeout = 5000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("X-Device", credential)
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(json.toJson(mapOf(*fields)).encodeToByteArray()) }
            return when (conn.responseCode) {
                204 -> null
                200,
                201 ->
                    JsonParser.parseString(
                            conn.inputStream.use { it.bounded(1048576).decodeToString() }
                        )
                        .asJsonObject
                400,
                404,
                409,
                410 -> throw InvalidInvitation()
                401 -> {
                    relay.expires = 0
                    throw IOException("Session ended")
                }
                429 -> throw InviteLimit()
                else -> throw IOException("Invitation service unavailable")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun update(item: ContactInvite, report: JsonObject): Boolean {
        val state = report.get("state").asString
        val uses = report.get("uses").asInt
        val used = report.get("used").asInt
        require(
            report.get("id").asString == item.id &&
                state in inviteStates &&
                uses in 1..MAX_INVITE_USES &&
                used in 0..uses
        )
        val until = report.get("until").asLong * 1000
        val changed =
            item.state != state || item.used != used || item.uses != uses || item.until != until
        item.state = state
        item.used = used
        item.uses = uses
        item.until = until
        if (state != "open") item.code = ""
        return changed
    }

    fun register(item: ContactInvite) {
        val digest = digest(("Sprigs/contact-invite/v1/" + item.code).encodeToByteArray())
        update(
            item,
            checkNotNull(
                call(
                    "action" to "create",
                    "id" to item.id,
                    "digest" to digest,
                    "uses" to item.uses,
                    "seconds" to item.seconds,
                )
            ),
        )
    }

    fun revoke(item: ContactInvite) {
        if (item.state == "creating") register(item)
        update(item, checkNotNull(call("action" to "revoke", "id" to item.id)))
    }

    /**
     * A service without this feature also answers 404, and keeps the invitation until it is
     * updated again. Only its own list can confirm that nothing is left.
     */
    fun gone(item: ContactInvite): Boolean =
        checkNotNull(call("action" to "list")).getAsJsonArray("invites").none {
            it.asJsonObject.get("id").asString == item.id
        }

    fun claim(code: String): String =
        checkNotNull(call("action" to "claim", "code" to code)).get("setup").asString

    /**
     * Turns every new claim into its own request. [accept] must save fresh keys before this
     * settles the claim, so an interruption repeats the same mailbox and never loses a guest.
     */
    fun sync(items: MutableList<ContactInvite>, accept: (String, ContactInvite) -> Unit): Boolean {
        var changed = false
        val mine = items.filter { it.origin == relay.origin }
        for (item in mine.filter { it.state == "creating" }) {
            try {
                register(item)
            } catch (_: InvalidInvitation) {
                items.remove(item)
            } catch (_: InviteLimit) {
                items.remove(item)
            }
            changed = true
        }
        val reports =
            checkNotNull(call("action" to "list")).getAsJsonArray("invites").map { it.asJsonObject }
        // Matches the largest list a permitted relay policy can produce.
        require(reports.size <= 600)
        for (item in mine) {
            if (item !in items) continue
            val report = reports.firstOrNull { it.get("id").asString == item.id }
            if (report == null) {
                items.remove(item)
                changed = true
                continue
            }
            if (update(item, report)) changed = true
            val claims = report.getAsJsonArray("claims").map { it.asJsonObject }
            require(claims.size <= MAX_INVITE_USES)
            for (claim in claims) {
                if (claim.get("state").asString != "waiting") continue
                val key = claim.get("id").asString
                require(key.matches(Regex("[a-f0-9]{32}")))
                val setup =
                    try {
                        checkNotNull(call("action" to "collect", "id" to item.id, "claim" to key))
                            .get("setup")
                            .asString
                    } catch (_: InvalidInvitation) {
                        null // The guest left. Settle so later guests are not held up.
                    }
                if (setup != null) accept(setup, item)
                call("action" to "settle", "id" to item.id, "claim" to key)
                changed = true
            }
        }
        return changed
    }
}
