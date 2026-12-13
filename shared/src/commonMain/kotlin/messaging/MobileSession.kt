package messaging

data class ChatMatch(val chat: Conversation, val branches: List<Timeline>)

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
    var entryToReveal: String? = null
        private set
    var resumeDraft: Boolean = false
        private set
    var navigationId: Int = 0
        private set
    fun conversations(): List<Conversation> = inbox.conversations("you")
    // Keep only visible matches. Navigation and totals still use the full conversation.
    fun search(query: String, mainLabel: String): List<ChatMatch> {
        val term = query.trim()
        return conversations().mapNotNull { chat ->
            val matches = if (term.isEmpty() || chat.name.contains(term, ignoreCase = true)) {
                chat.branches
            } else chat.branches.filter {
                val title = if (it.id == "main") mainLabel else it.title
                title.contains(term, ignoreCase = true)
            }
            if (matches.isEmpty()) null else ChatMatch(chat, matches)
        }
    }
    fun current(): Conversation = conversations().first { it.id == chatId }
    fun timeline(): Timeline = current().branches.first { it.id == branchId }
    fun switchProfile(key: String) {
        inbox = sample.inbox(key)
        select(conversations().first(), "main")
    }
    private fun select(chat: Conversation, branch: String, entry: String? = null, resume: Boolean = false) {
        if (chat.branches.none { it.id == branch }) return
        chatId = chat.id
        branchId = branch
        entryToReveal = entry
        resumeDraft = resume
        navigationId++
    }
    fun selectChat(key: String) {
        val chat = conversations().find { it.id == key } ?: return
        val draft = chat.draftBranchId != null
        select(chat, chat.preferredBranchId, if (draft) null else chat.unreadEntryId, draft)
    }
    fun selectUnread(key: String) {
        val chat = conversations().find { it.id == key } ?: return
        select(chat, chat.unreadBranchId ?: return, chat.unreadEntryId)
    }
    fun openBranch(chat: String, branch: String) {
        select(conversations().find { it.id == chat } ?: return, branch)
    }
    fun selectBranch(key: String) = select(current(), key)
    fun toggleMute() = inbox.toggleMute("you", chatId, branchId)
    fun authorName(key: String) = inbox.name(key)
    fun createTopic(expectedChat: String, title: String, mainLabel: String, message: String, stamp: String): Boolean {
        // A form opened for a different person, group or profile must never send here.
        if (chatId != expectedChat || title.trim().equals(mainLabel, ignoreCase = true)) return false
        val created = try {
            inbox.startTopic("you", chatId, title, message, stamp)
        } catch (_: IllegalArgumentException) {
            return false
        }
        selectBranch(created)
        return true
    }
    fun read() { inbox.read("you",chatId,branchId) }
    fun edit(text:String) { inbox.draft("you",chatId,branchId,text) }
    fun submit(stamp:String):Boolean {
        val text=timeline().draft
        if(text.isBlank() || text.encodeToByteArray().size>16384) return false
        inbox.send("you",chatId,branchId,text,stamp)
        entryToReveal = null
        resumeDraft = false
        return true
    }
}
