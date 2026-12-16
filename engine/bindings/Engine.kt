package messaging.foundation

object Engine {
    val available = runCatching { System.loadLibrary("sprigs_jni") }.isSuccess

    // JNI strings use modified UTF-8. Pass actual UTF-8 bytes for emoji and non-Latin text.
    private external fun apply(input: ByteArray): ByteArray?

    fun transition(input: String): String =
        checkNotNull(apply(input.encodeToByteArray())).decodeToString(throwOnInvalidSequence = true)
}
