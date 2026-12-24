package messaging.client

import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL

internal fun displayOrigin(raw: String): String {
    require(raw.length <= 512 && raw.all { ch -> ch.code in 33..126 })
    return relayOrigin(raw)
}

// Never turn an advertised peer into a network request. Peer origins are
// display hints from the selected service, not a trust or routing decision.
class RelayReport
internal constructor(
    val directory: String,
    val peers: List<String>,
    val push: Set<String>,
    val federated: Boolean,
    val registered: String? = null,
    val contacts: Boolean = false,
) {
    fun lists(origin: String) = peers.any { endpoint(it) == endpoint(origin) }

    internal fun withRegistration(provider: String?) =
        RelayReport(directory, peers, push, federated, provider?.takeIf { it in push }, contacts)

    internal companion object {
        fun read(origin: String): RelayReport? {
            val obj = readInfo(origin) ?: return null
            val directory = obj.get("directory").asString
            require(directory in setOf("local", "shared", "stale", "off"))
            val chat = obj.get("chat").asString
            require(chat == "same-relay" || chat == "federated" && directory == "shared")
            val peers = obj.getAsJsonArray("peers").map { displayOrigin(it.asString) }
            require(peers.size <= 63 && (directory == "shared" || peers.isEmpty()))
            return RelayReport(
                directory,
                peers,
                obj.getAsJsonArray("push").map { it.asString }.toSet(),
                chat == "federated",
                contacts = obj.get("contacts")?.asBoolean == true,
            )
        }
    }
}

internal fun readInfo(origin: String, credential: String? = null): com.google.gson.JsonObject? {
    val path = if (credential == null) "/v3/capabilities" else "/v3/push"
    val conn = URL(relayOrigin(origin) + path).openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try {
        conn.instanceFollowRedirects = false
        conn.useCaches = false
        conn.connectTimeout = 3000
        conn.readTimeout = 4000
        if (credential != null) conn.setRequestProperty("X-Device", credential)
        // Managed relays predating capability discovery reject unknown GET routes with 400.
        if (conn.responseCode == 404 || credential == null && conn.responseCode == 400) return null
        check(conn.responseCode == 200)
        return JsonParser.parseString(conn.inputStream.use { it.bounded(65536).decodeToString() })
            .asJsonObject
    } finally {
        conn.disconnect()
    }
}
