import messaging.relay.RelayPeer
import java.util.Base64

// Host test only. Use the same Kotlin code and JCA operations as the Android APK.
fun main(args: Array<String>) {
    fun decode(value: String) = if (value == "-") "" else Base64.getDecoder().decode(value).decodeToString()
    fun encode(value: String?) = if (value.isNullOrEmpty()) "-" else Base64.getEncoder().encodeToString(value.encodeToByteArray())
    val peer = RelayPeer(readln(), args.single().toInt())
    while (true) {
        val fields = (readlnOrNull() ?: return).split(" ")
        val status = try {
            when (fields[0]) {
                "sync" -> peer.sync()
                "approve" -> peer.approve()
                "send" -> peer.send(decode(fields[1]), decode(fields[2]))
                else -> return
            }
            "ok"
        } catch (_: Exception) { "error" }
        val view = peer.view()
        val last = view.messages.lastOrNull()
        println(listOf(status, view.fingerprint ?: "-", if (view.approved) 1 else 0,
            if (view.confirmed) 1 else 0, if (view.pending) 1 else 0, view.messages.size,
            encode(last?.topic), encode(last?.body)).joinToString("|"))
    }
}
