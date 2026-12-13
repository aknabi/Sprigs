package messaging

private fun rejects(block: () -> Unit) {
    try { block() } catch (_: IllegalArgumentException) { return }
    error("Expected the operation to be denied")
}

fun main() {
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
    scenario("Main stays first and sprigs belong to their person or group") {
        val direct = pair()
        val group = createGroup("a", "Book club")
        invite("a", group, "b")
        answer("b", group, true)
        val privateId = startSprig("a", direct, "AI", "Just us", "")
        val sharedId = startSprig("b", group, "AI", "For the club", "")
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
    scenario("failed first send leaves no empty shared sprig") {
        val r=pair()
        rejects { startSprig("a",r,"Main","duplicate","") }
        rejects { startSprig("a",r,"AI","  ","") }
        rejects { startSprig("a",r,"AI","é".repeat(8193),"") }
        check(conversations("b").single().branches.size==1)
    }
    scenario("draft isolation and independent unread counts") {
        val r=pair()
        val t=startSprig("a",r,"AI","first","")
        draft("b",r,t,"private")
        send("b",r,"main","other","")
        check(conversations("a").single().branches.last().draft.isEmpty())
        check(conversations("b").single().branches.last().draft=="private")
        read("b",r,"main")
        check(conversations("b").single().unread==1)
        toggleMute("b",r,t)
        check(conversations("b").single().unread==0)
        check(conversations("b").single().branches.last().unread==1)
    }
    scenario("a hidden sprig never leaks through a move or unread count") {
        val r=pair()
        val t=startSprig("a",r,"AI","original","")
        hide("b",r,t)
        val e=send("a",r,t,"private","")
        changeMessage("a",r,t,e,"move","main")
        val chat=conversations("b").single()
        check(chat.unread==0 && chat.branches.single().entries.isEmpty())
        rejects { send("b",r,t,"hidden","") }
    }
    scenario("move preserves ID, read state and author rights") {
        val r=pair()
        val t=startSprig("b",r,"Jobs","job","")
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
        val t=startSprig("a",group,"Next month","old proposal","")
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
    println("$count scenarios passed")
}
