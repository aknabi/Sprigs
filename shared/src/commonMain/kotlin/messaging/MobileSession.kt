package messaging

// Narrow synchronous interface for the first native screens. Each screen keeps a
// single session through layout changes. Production storage must use async events.
class MobileSession {
    private val sample = Prototype()
    private var inbox = sample.personal
    val productName: String get() = PRODUCT_NAME
    val profile: String get() = inbox.profile
    var roomId: String = conversations().first().id
        private set
    var topicId: String = "main"
        private set
    fun conversations(): List<Conversation> = inbox.conversations("you")
    fun current(): Conversation = conversations().first { it.id == roomId }
    fun timeline(): Timeline = current().topics.first { it.id == topicId }
    fun switchProfile(key: String) {
        inbox = sample.inbox(key)
        roomId = conversations().first().id
        topicId = "main"
    }
    fun selectRoom(key: String) {
        if(conversations().any { it.id==key }) {
            roomId=key
            topicId="main"
        }
    }
    fun selectTopic(key: String) {
        if(current().topics.any { it.id==key }) topicId=key
    }
    fun read() { inbox.read("you",roomId,topicId) }
    fun edit(text:String) { inbox.draft("you",roomId,topicId,text) }
    fun submit(stamp:String):Boolean {
        val text=timeline().draft
        if(text.isBlank() || text.encodeToByteArray().size>16384) return false
        inbox.send("you",roomId,topicId,text,stamp)
        return true
    }
}
