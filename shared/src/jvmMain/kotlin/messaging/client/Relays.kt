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

class RelayView(
    val origin: String,
    val name: String,
    val status: String,
    val device: String,
    val selected: Boolean,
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
    @Transient var session: String? = null
    @Transient var expires = 0L

    fun request(path: String, data: Any): Enrollment {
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
        label: String,
        ticket: String,
        email: String,
        code: String,
        identity: SigningKey,
    ): Enrollment {
        val info = start()
        val request =
            mutableMapOf(
                "key" to keys.pub,
                "name" to label,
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
        if (expires <= System.currentTimeMillis() || session == null) {
            val response =
                enroll(
                    if (status == "new") "open" else "resume",
                    "Personal device",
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
