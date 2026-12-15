package messaging.client

import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL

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
