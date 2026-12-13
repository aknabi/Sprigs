package messaging

// Narrow synchronous interface for the first native screens. Each screen keeps a
// single session through layout changes. Production storage must use async events.
class MobileSession {
    private val sample = Prototype()
    private var inbox = sample.personal
    val productName: String get() = PRODUCT_NAME
    val profile: String get() = inbox.profile
    var chatId: String = conversations().first().id
        private set
    var branchId: String = "main"
        private set
    fun conversations(): List<Conversation> = inbox.conversations("you")
    fun current(): Conversation = conversations().first { it.id == chatId }
    fun timeline(): Timeline = current().branches.first { it.id == branchId }
    fun switchProfile(key: String) {
        inbox = sample.inbox(key)
        chatId = conversations().first().id
        branchId = "main"
    }
    fun selectChat(key: String) {
        if(conversations().any { it.id==key }) {
            chatId=key
            branchId="main"
        }
    }
    fun selectBranch(key: String) {
        if(current().branches.any { it.id==key }) branchId=key
    }
    fun read() { inbox.read("you",chatId,branchId) }
    fun edit(text:String) { inbox.draft("you",chatId,branchId,text) }
    fun submit(stamp:String):Boolean {
        val text=timeline().draft
        if(text.isBlank() || text.encodeToByteArray().size>16384) return false
        inbox.send("you",chatId,branchId,text,stamp)
        return true
    }
}
