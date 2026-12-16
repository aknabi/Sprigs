import messaging.foundation.Engine

fun main() {
    while (true) println(Engine.transition(readlnOrNull() ?: return))
}
