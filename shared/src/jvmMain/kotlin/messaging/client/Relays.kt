package messaging.client

import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.net.URL

fun relayOrigin(raw: String): String {
    val uri = URI(raw.trim().trimEnd('/'))
    require(
        uri.host != null &&
            uri.userInfo == null &&
            uri.query == null &&
            uri.fragment == null &&
            uri.path.isEmpty()
    )
    require(uri.scheme == "https" || (uri.scheme == "http" && uri.host == "127.0.0.1"))
    require(uri.port == -1 || uri.port in 1..65535)
    return uri.toASCIIString()
}

// Keep saved origins unchanged. Pause all spellings of the same network endpoint.
internal fun endpoint(origin: String): Triple<String, String, Int> {
    val uri = URI(relayOrigin(origin))
    val port = if (uri.port != -1) uri.port else if (uri.scheme == "https") 443 else 80
    return Triple(uri.scheme, uri.host.lowercase().trimEnd('.'), port)
}

fun sameService(a: String, b: String) =
    runCatching { endpoint(a) == endpoint(b) }.getOrDefault(false)

class RelayPaused : IOException("Delivery service paused")

class RelayView(
    val origin: String,
    val name: String,
    val status: String,
    val device: String,
    val selected: Boolean,
    val paused: Boolean = false,
)

class Enrollment(
    val status: String = "",
    val url: String = "",
    val session: String = "",
    val ticket: String = "",
    val methods: List<String>? = null,
    val ticketMethods: List<String>? = null,
    val name: String = "",
    val nonce: String = "",
)

internal class Relay(val origin: String, val keys: SigningKey = SigningKey.generate()) {
    var name = origin
    var status = "new"
    var directory: DirectoryKeys? = null
    @Transient var introCount = 0
    @Transient var lastIntroPoll = 0L
    @Transient var lastInvitePoll = 0L
    var paused = false
    @Transient var session: String? = null
    @Transient var expires = 0L

    /** How far this device's clock is from the service's, if it answered since the start. */
    @Transient var skew: Long? = null
    @Transient private var retryAt = 0L
    @Transient private var failures = 0

    fun pair(profile: Account, code: String, action: String, introduction: String? = null) =
        provision(origin, token(profile), code, keys.id.take(43), action, introduction)

    fun invitationStatus(profile: Account, code: String) =
        try {
            pair(profile, code, "invitation-status")
        } catch (_: InvalidInvitation) {
            // Legacy relays lack the endpoint. Keep polling for the handshake.
            "unknown"
        }

    fun requireEnabled() {
        if (paused) throw RelayPaused()
    }

    fun setDeliveryPaused(value: Boolean) {
        paused = value
        introCount = 0
        lastIntroPoll = 0L
        session = null
        expires = 0
        reached()
    }

    // Only transport or session failures affect an entire service. A rejected
    // individual mailbox must not starve other peers on the same relay.
    fun deferSync() {
        val delay = minOf(60, 5 shl failures)
        retryAt = System.nanoTime() + delay * 1_000_000_000L
        failures = minOf(4, failures + 1)
    }

    fun deferred() = failures != 0 && System.nanoTime() - retryAt < 0

    fun reached() {
        failures = 0
        retryAt = 0
    }

    fun request(path: String, data: Any): Enrollment {
        requireEnabled()
        val conn =
            URL(relayOrigin(origin) + "/v3/" + path).openConnection(Proxy.NO_PROXY)
                as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.readTimeout = 8000
            conn.connectTimeout = 4000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            if (path == "sponsor") conn.setRequestProperty("X-Device", session!!)
            conn.outputStream.use { it.write(json.toJson(data).encodeToByteArray()) }
            if (conn.responseCode !in 200..202) throw IOException("Enrollment refused")
            if (conn.date > 0) skew = conn.date - System.currentTimeMillis()
            val line = conn.inputStream.bufferedReader().use { it.readLine() }
            require(line.length < 4096)
            return json.fromJson(line, Enrollment::class.java)
        } finally {
            conn.disconnect()
        }
    }

    fun start(): Enrollment {
        val info = request("nonce", mapOf<String, String>())
        require(info.name.length in 1..80 && info.nonce.matches(Regex("[A-Za-z0-9_-]{43}")))
        name = info.name
        return info
    }

    fun enroll(
        mode: String,
        ticket: String,
        email: String,
        code: String,
        identity: SigningKey,
    ): Enrollment {
        val info = start()
        val request =
            mutableMapOf(
                "key" to keys.pub,
                // Chat names are shared with contacts, not used as proof of identity.
                "name" to "Personal device",
                "mode" to mode,
                "ticket" to ticket,
                "email" to email,
                "code" to code,
                "nonce" to info.nonce,
                "signature" to keys.sign("Sprigs/access/v1/" + info.nonce),
            )
        if (mode == "trusted") {
            require(ticket.matches(Regex("[A-Za-z0-9_-]{43}")))
            request["identity"] = identity.pub
            request["proof"] = identity.sign("Sprigs/sponsor/v1/" + ticket + "/" + keys.pub)
        }
        val response = request("session", request)
        if (response.status == "signin")
            require(
                response.url.startsWith(origin + "/v3/signin?start=") &&
                    origin.startsWith("https://")
            )
        if (response.status == "active") {
            require(response.session.length == 43)
            session = response.session
            expires = System.currentTimeMillis() + 840000
        }
        status = response.status
        return response
    }

    fun token(profile: Account): String {
        requireEnabled()
        if (expires <= System.currentTimeMillis() || session == null) {
            val response =
                enroll(
                    if (status == "new") "open" else "resume",
                    "",
                    "",
                    "",
                    profile.signing!!,
                )
            if (response.status != "active") throw IOException("Enrollment pending")
        }
        return session!!
    }
}

internal fun Relay.push(profile: Account, provider: String?, target: String) {
    val credential = token(profile)
    val conn =
        URL(relayOrigin(origin) + "/v3/push").openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try {
        conn.instanceFollowRedirects = false
        conn.useCaches = false
        conn.connectTimeout = 3500
        conn.readTimeout = 5000
        conn.requestMethod = if (provider == null) "DELETE" else "POST"
        conn.setRequestProperty("X-Device", credential)
        if (provider != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use {
                it.write(
                    json
                        .toJson(mapOf("provider" to provider, "token" to target))
                        .encodeToByteArray()
                )
            }
        }
        check(conn.responseCode == 204 || provider == null && conn.responseCode == 404)
    } finally {
        conn.disconnect()
    }
}
