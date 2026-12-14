package messaging.client

import com.google.gson.JsonParser
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.Base64
import java.util.UUID
import kotlin.test.*

internal class TestRelay : AutoCloseable {
    private val path = Files.createTempDirectory("independent-relay").toFile()
    val port = ServerSocket(0).use { it.localPort }
    val origin = "http://127.0.0.1:$port"
    private val launcher =
        ProcessBuilder(
                System.getenv("SPRIGS_GO_TEST_RELAY") ?: error("Missing test binary"),
                "-managed",
                "-registration",
                "open",
                "-listen",
                "127.0.0.1:$port",
                "-data",
                path.path,
            )
            .apply { environment()["RELAY_ADMIN"] = UUID.randomUUID().toString() }
    private var process = launcher.start()

    // Only inspect the queued ciphertext in this disposable local test relay.
    fun queuedEnvelope(): ByteArray {
        val slots = JsonParser.parseString(path.resolve("spool.json").readText()).asJsonObject
        val encoded =
            slots.entrySet().flatMap { (_, slot) ->
                val messages = slot.asJsonObject.get("Messages")
                if (messages.isJsonNull) emptyList()
                else
                    messages.asJsonArray.mapNotNull { item ->
                        item.asJsonObject.get("Bytes").takeUnless { it.isJsonNull }?.asString
                    }
            }
        return Base64.getDecoder().decode(encoded.single { it.isNotEmpty() })
    }

    fun restart() {
        check(!process.isAlive)
        process = launcher.start()
        ready()
    }

    fun ready() {
        repeat(80) {
            check(process.isAlive)
            if (runCatching { Socket("127.0.0.1", port).close() }.isSuccess) return
            Thread.sleep(50)
        }
        error("Test relay did not start")
    }

    fun stop() {
        process.destroy()
        process.waitFor()
    }

    override fun close() {
        stop()
        path.deleteRecursively()
    }
}

internal fun pair(a: Messenger, b: Messenger): Pair<String, String> {
    val x = a.invite()
    val y = b.connect(a.view().requests.single { it.id == x }.invite!!)
    repeat(3) {
        a.sync()
        b.sync()
    }
    val code = assertNotNull(a.view().requests.single { it.id == x }.fingerprint)
    assertEquals(code, b.view().requests.single { it.id == y }.fingerprint)
    a.approve(x)
    b.approve(y)
    repeat(2) {
        a.sync()
        b.sync()
    }
    assertTrue(a.view().chats.any { it.id == x })
    return x to y
}
