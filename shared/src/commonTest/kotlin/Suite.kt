package messaging

private fun rejects(block: () -> Unit) {
    try { block() } catch (_: IllegalArgumentException) { return }
    error("Expected the operation to be denied")
}

internal fun runScenarios() {
    var count = 0
    fun scenario(label: String, test: Inbox.() -> Unit) {
        Inbox("p",listOf(Person("a","A"),Person("b","B"),Person("c","C"))).test()
        println("PASS  $label")
        count++
    }
    fun Inbox.pair(a:String="a",b:String="b"): String {
        request(a,b)
        return accept(b,a)
    }
    scenario("a request grants neither side message access") {
        request("a","b")
        rejects { accept("a","b") }
        rejects { request("b","a") }
        rejects { send("a","p-1","main","hello","") }
        check(conversations("b").isEmpty())
        closeRequest("b","a")
        rejects { accept("b","a") }
    }
    scenario("one Main per approved pair, no outsider access") {
        val chat = pair()
        rejects { request("a","b") }
        rejects { accept("b","a") }
        rejects { send("c",chat,"main","hello","") }
        check(conversations("a").single().branches.single().id == "main")
    }
    scenario("Main stays first and topics belong to their person or group") {
        val direct = pair()
        val group = createGroup("a", "Book club")
        invite("a", group, "b")
        answer("b", group, true)
        val privateId = startTopic("a", direct, "AI", "Just us", "")
        val sharedId = startTopic("b", group, "AI", "For the club", "")
        for (actor in listOf("a", "b")) {
            val (person, club) = conversations(actor)
            check(person.name == (if (actor == "a") "B" else "A"))
            check(person.owner == null && club.owner == "a" && club.name == "Book club")
            check(person.branches.map { it.id } == listOf("main", privateId))
            check(club.branches.map { it.id } == listOf("main", sharedId))
            rejects { send(actor, group, privateId, "wrong audience", "") }
            rejects { send(actor, direct, sharedId, "wrong audience", "") }
        }
        rejects { invite("a", direct, "c") }
    }
    scenario("failed first send leaves no empty shared topic") {
        val r=pair()
        rejects { startTopic("a",r,"Main","duplicate","") }
        rejects { startTopic("a",r,"AI","  ","") }
        rejects { startTopic("a",r,"AI","é".repeat(8193),"") }
        check(conversations("b").single().branches.size==1)
    }
    scenario("draft isolation and independent unread counts") {
        val r=pair()
        val t=startTopic("a",r,"AI","first","")
        draft("b",r,t,"private")
        send("b",r,"main","other","")
        check(conversations("a").single().branches.last().draft.isEmpty())
        check(conversations("b").single().branches.last().draft=="private")
        read("b",r,"main")
        check(conversations("b").single().unread==1)
        toggleMute("b",r,t)
        check(conversations("b").single().unread==1)
        check(conversations("b").single().badgeUnread==0)
        check(conversations("b").single().branches.last().unread==1)
    }
    scenario("a hidden topic never leaks through a move or unread count") {
        val r=pair()
        val t=startTopic("a",r,"AI","original","")
        hide("b",r,t)
        val e=send("a",r,t,"private","")
        changeMessage("a",r,t,e,"move","main")
        val chat=conversations("b").single()
        check(chat.unread==0 && chat.branches.single().entries.isEmpty())
        rejects { send("b",r,t,"hidden","") }
    }
    scenario("move preserves ID, read state and author rights") {
        val r=pair()
        val t=startTopic("b",r,"Jobs","job","")
        val e=send("a",r,"main","hi","")
        read("b",r,"main")
        rejects { changeMessage("b",r,"main",e,"recall") }
        changeMessage("a",r,"main",e,"move",t)
        check(conversations("b").single().branches.last().entries.last().id==e)
        check(conversations("b").single().unread==0)
        changeMessage("a",r,t,e,"recall")
        check(conversations("b").single().branches.last().entries.last().body=="")
        rejects { changeMessage("a",r,t,e,"move","main") }
    }
    scenario("delete for me never removes the sender copy") {
        val r=pair()
        val e=send("a",r,"main","hi","")
        changeMessage("b",r,"main",e,"delete")
        check(conversations("b").single().unread==0)
        check(conversations("a").single().branches.single().entries.size==1)
    }
    scenario("owner and invitee suffice, no member vote or implicit private connection") {
        pair()
        pair("a","c")
        val group=createGroup("a","Book club")
        invite("a",group,"b")
        answer("b",group,true)
        val old=send("b",group,"main","before","")
        val t=startTopic("a",group,"Next month","old proposal","")
        rejects { invite("b",group,"c") }
        invite("a",group,"c")
        rejects { send("c",group,"main","pending","") }
        answer("c",group,true)
        rejects { answer("c",group,true) }
        check(conversations("c").last().branches.all { it.entries.isEmpty() })
        send("c",group,t,"hello","")
        check(conversations("b").last().branches.last().entries.last().body=="hello")
        changeMessage("b",group,"main",old,"move",t)
        check(conversations("c").last().branches.last().entries.size==1)
        check(directChat("b","c")==null && directChat("c","b")==null)
        val privateChat=pair("b","c")
        check(directChat("b","c")==privateChat)
        send("c",privateChat,"main","private","")
        rejects { send("a",privateChat,"main","owner","") }
    }
    scenario("owner blocks an invitee, then a group member") {
        val direct=pair()
        pair("a","c")
        val group=createGroup("a","Club")
        invite("a",group,"b")
        answer("b",group,true)
        invite("a",group,"c")
        block("a","c")
        rejects { answer("c",group,true) }
        block("a","b")
        rejects { send("b",group,"main","late","") }
        rejects { send("a",direct,"main","late","") }
        rejects { request("b","a") }
    }
    scenario("decline grants no membership or history") {
        pair()
        val g=createGroup("a","Club")
        invite("a",g,"b")
        answer("b",g,false)
        rejects { answer("b",g,true) }
        rejects { read("b",g,"main") }
        check(conversations("b").none { it.id==g })
    }
    scenario("profiles reject each other's chat IDs") {
        val demo=Prototype()
        val r=demo.personal.conversations("you").first().id
        rejects { demo.work.send("you",r,"main","private","") }
        check(demo.work.conversations("you").single().branches.none { it.title=="AI" })
    }
    scenario("topic titles reserve both built-in names in every locale") {
        val c = pair()
        for (title in listOf("Main", " ALLGEMEIN ", " ", "👋".repeat(33))) {
            rejects { startTopic("a", c, title, "sample", "") }
        }
        check(conversations("b").single().branches.size == 1)
    }
    scenario("unread navigation uses visible incoming message order, including muted topics") {
        val c = pair()
        val a = startTopic("a",c,"First","original","23:59")
        val b = startTopic("b",c,"Second","created by me","00:00")
        send("a",c,"main","hi","20:00")
        val last = send("a",c,a,"newest unread","00:01")
        send("b",c,b,"outgoing","00:02")
        toggleMute("b",c,a)
        val newer = send("a",c,b,"removed","00:03")
        changeMessage("a",c,b,newer,"recall")
        val deleted = send("a",c,b,"removed locally","00:04")
        changeMessage("b",c,b,deleted,"delete")
        val view = conversations("b").single()
        check(view.unread == 3 && view.badgeUnread == 1)
        check(view.preferredBranchId == a && view.unreadEntryId == last)
        read("b",c,a)
        check(conversations("b").single().unread == 1)
        read("b",c,"main")
        val empty = conversations("b").single()
        check(empty.preferredBranchId == "main" && empty.unreadEntryId == null)
    }
    scenario("private draft priority follows real edits and excludes hidden or blank drafts") {
        val c = pair()
        val a = startTopic("a",c,"First","first","")
        val b = startTopic("a",c,"Second","second","")
        fun view() = conversations("b").single()
        draft("b",c,a,"old")
        draft("b",c,"main","new")
        check(view().preferredBranchId == "main" && view().unreadBranchId == b)
        check(conversations("a").single().draftBranchId == null)
        draft("b",c,a,"revised")
        check(view().preferredBranchId == a)
        draft("b",c,"main","new")
        check(view().preferredBranchId == a)
        send("b",c,a,"sent","")
        check(view().preferredBranchId == "main")
        draft("b",c,"main","  ")
        check(view().preferredBranchId == b && view().draftBranchId == null)
        draft("b",c,b,"secret")
        hide("b",c,b)
        check(view().draftBranchId == null && view().preferredBranchId == a && view().unread == 1)
        block("a","b")
        check(view().unread == 0 && view().preferredBranchId == "main")
    }
    scenario("person and group names resume drafts, count skips drafts, explicit Main always works") {
        val mobile = MobileSession()
        val chats = mobile.conversations()
        for (chat in listOf(chats.first { it.owner == null }, chats.first { it.owner != null })) {
            val topic = chat.branches.first { it.id != "main" }
            mobile.selectChat(chat.id)
            check(mobile.entryToReveal == chat.unreadEntryId && mobile.entryToReveal != null)
            mobile.openBranch(chat.id,"main")
            mobile.edit("Main for " + chat.name)
            mobile.selectBranch(topic.id)
            mobile.edit("Draft for " + topic.title)
            mobile.selectChat(chat.id)
            check(mobile.resumeDraft && mobile.entryToReveal == null && mobile.branchId == topic.id)
            mobile.selectUnread(chat.id)
            check(mobile.entryToReveal == chat.unreadEntryId && !mobile.resumeDraft)
            mobile.openBranch(chat.id,"main")
            check(mobile.timeline().draft == "Main for " + chat.name && mobile.entryToReveal == null)
            mobile.selectChat(chat.id)
            check(mobile.timeline().draft == "Draft for " + topic.title)
        }
    }
    scenario("native screens keep each draft separate across inbox changes") {
        val mobile=MobileSession()
        val branch=mobile.current().branches[1].id
        mobile.selectBranch(branch)
        mobile.edit("hello")
        mobile.switchProfile("work")
        check(!mobile.submit(""))
        mobile.switchProfile("personal")
        mobile.selectBranch(branch)
        check(mobile.timeline().draft=="hello")
        check(mobile.submit("11:30") && !mobile.submit("11:31"))
        check(mobile.timeline().entries.last().body=="hello")
    }
    scenario("native creation sends the first message to the selected person or group only") {
        val mobile = MobileSession()
        val chats = mobile.conversations()
        for (chat in listOf(chats.first(), chats.first { it.owner != null })) {
            mobile.openBranch(chat.id, "main")
            mobile.edit("Keep this draft")
            check(mobile.createTopic(chat.id, "  Weekend  ", "Main", chat.name, "16:04"))
            check(mobile.timeline().title == "Weekend")
            check(mobile.timeline().entries.single().body == chat.name)
            check(mobile.current().branches.first().draft == "Keep this draft")
            check(mobile.current().branches.size == chat.branches.size + 1)
            mobile.toggleMute()
            check(mobile.timeline().muted && !mobile.current().branches.first().muted)
        }
        check(mobile.search("weekend", "Main").size == 2)
    }
    scenario("invalid or stale topic forms preserve drafts and never create an empty topic") {
        val mobile = MobileSession()
        val id = mobile.chatId
        mobile.edit("Unsent")
        val before = mobile.conversations()
        for (title in listOf(" ", "Main", " ALLGEMEIN ", "a".repeat(65))) {
            check(!mobile.createTopic(id, title, "Allgemein", "First", ""))
        }
        for (body in listOf(" ", "é".repeat(8193))) {
            check(!mobile.createTopic(id, "Dinner", "Main", body, ""))
        }
        mobile.selectChat(before.last().id)
        check(!mobile.createTopic(id, "Dinner", "Main", "Wrong recipient", ""))
        check(mobile.conversations() == before)
        mobile.switchProfile("work")
        check(!mobile.createTopic(id, "Dinner", "Main", "Wrong inbox", ""))
    }
    scenario("native search narrows topic rows while keeping full unread totals and destinations") {
        val mobile = MobileSession()
        val chat = mobile.current()
        val match = mobile.search(" DRINKS ", "Main").single()
        check(match.branches.single().title == "Drinks next week")
        check(match.chat.unread == chat.unread && match.chat.preferredBranchId == chat.preferredBranchId)
        check(mobile.search("Weber", "Main").single().branches == chat.branches)
        check(mobile.search("allgemein", "Allgemein").all { it.branches.single().id == "main" })
        check(mobile.search("August", "Main").single().chat.name == "Book club")
        mobile.toggleMute()
        check(mobile.current().unread == chat.unread)
        check(mobile.current().badgeUnread == chat.badgeUnread - chat.branches.first().unread)
        mobile.switchProfile("work")
        check(mobile.search("Drinks", "Main").isEmpty())
    }
    println("$count scenarios passed")
}
