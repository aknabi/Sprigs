package messaging.client

import java.io.BufferedReader
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.test.*

internal class TestRelay(
    registration: String = "open",
    simulatePush: Boolean = false,
    val port: Int = ServerSocket(0).use { it.localPort },
    directory: List<String> = emptyList(),
) : AutoCloseable {
    private val path = Files.createTempDirectory("independent-relay").toFile()
    val origin = "http://127.0.0.1:$port"
    private val launcher =
        ProcessBuilder(
                System.getenv("SPRIGS_GO_TEST_RELAY") ?: error("Missing test binary"),
                "-managed",
                "-registration",
                registration,
                "-listen",
                "127.0.0.1:$port",
                "-data",
                path.path,
            )
            .apply {
                environment()["RELAY_ADMIN"] = UUID.randomUUID().toString()
                command().addAll(directory)
                if (simulatePush) {
                    val config = Files.createTempFile(path.toPath(), "push", ".json")
                    Files.writeString(config, """{"simulated":true}""")
                    command().addAll(listOf("-push-config", config.toString()))
                }
            }
    private var process = launcher.start()

    fun admin(command: String): String {
        val connection = java.net.URI("$origin/v3/admin").toURL().openConnection()
        connection.setRequestProperty("Authorization", "Bearer " + launcher.environment()["RELAY_ADMIN"])
        connection.setRequestProperty("Content-Type", "application/json")
        connection.doOutput = true
        connection.getOutputStream().use { it.write(command.encodeToByteArray()) }
        return connection.getInputStream().bufferedReader().use { it.readText() }
    }

    fun spool() = listOf("mail.sqlite", "mail.sqlite-wal").map { path.resolve(it) }
        .filter { it.exists() }.joinToString("") { it.readText(Charsets.ISO_8859_1) }

    fun queuedEnvelope(): ByteArray {
        val query = """
            import sqlite3,sys
            db = sqlite3.connect(sys.argv[1])
            (body,), = db.execute("SELECT payload FROM deliveries WHERE payload IS NOT NULL")
            sys.stdout.buffer.write(body)
        """.trimIndent()
        val p = ProcessBuilder("python3", "-c", query, path.resolve("mail.sqlite").path)
            .redirectError(ProcessBuilder.Redirect.INHERIT).start()
        val bytes = p.inputStream.readBytes()
        check(p.waitFor() == 0)
        return bytes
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
        process.stopPeer()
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

// A readiness check alone cannot bound the wait for the rest of a partial line.
internal fun BufferedReader.peerLine(step: String, timeoutMillis: Long = 30_000): String {
    val task = FutureTask<String?> { readLine() }
    kotlin.concurrent.thread(isDaemon = true, name = "peer-response") { task.run() }
    return try {
        task.get(timeoutMillis, TimeUnit.MILLISECONDS) ?: error("Peer closed during $step")
    } catch (_: TimeoutException) {
        task.cancel(true)
        error("Timed out waiting for $step")
    }
}

internal fun Process.stopPeer() {
    destroy()
    if (!waitFor(5, TimeUnit.SECONDS)) {
        destroyForcibly()
        check(waitFor(5, TimeUnit.SECONDS)) { "Peer failed to stop" }
    }
}

internal fun twoHomes(run: (TestRelay, TestRelay) -> Unit) {
    val dir = Files.createTempDirectory("signed-policy").toFile()
    try {
        fun cli(vararg args: String): String {
            val process =
                ProcessBuilder(listOf(System.getenv("SPRIGS_GO_TEST_RELAY"), "directory") + args)
                    .directory(dir)
                    .redirectError(ProcessBuilder.Redirect.INHERIT)
                    .start()
            check(process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0)
            return process.inputStream.bufferedReader().readText().trim()
        }
        val (a, b) =
            ServerSocket(0).use { x -> ServerSocket(0).use { y -> x.localPort to y.localPort } }
        val root = cli("key", "-key", "root")
        val alice = cli("key", "-key", "a")
        val mina = cli("key", "-key", "b")
        cli(
            "create",
            "-file",
            "net",
            "-federation",
            "-roots",
            root,
            "-primary",
            alice,
            "-nodes",
            "$alice=http://127.0.0.1:$a,$mina=http://127.0.0.1:$b",
        )
        cli("sign", "-file", "net", "-key", "root")
        fun home(port: Int, key: String) =
            TestRelay(
                port = port,
                directory =
                    listOf(
                        "-directory",
                        dir.resolve("net").path,
                        "-directory-key",
                        dir.resolve(key).path,
                    ),
            )
        home(a, "a").use { first ->
            first.ready()
            home(b, "b").use { second ->
                second.ready()
                run(first, second)
            }
        }
    } finally {
        dir.deleteRecursively()
    }
}
