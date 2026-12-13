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
        val room = pair()
        rejects { request("a","b") }
        rejects { accept("b","a") }
        rejects { send("c",room,"main","hello","") }
        check(conversations("a").single().topics.single().id == "main")
    }
    scenario("failed first send leaves no empty shared topic") {
        val r=pair()
        rejects { startTopic("a",r,"Main","duplicate","") }
        rejects { startTopic("a",r,"AI","  ","") }
        rejects { startTopic("a",r,"AI","é".repeat(8193),"") }
        check(conversations("b").single().topics.size==1)
    }
    scenario("draft isolation and independent unread counts") {
        val r=pair()
        val t=startTopic("a",r,"AI","first","")
        draft("b",r,t,"private")
        send("b",r,"main","other","")
        check(conversations("a").single().topics.last().draft.isEmpty())
        check(conversations("b").single().topics.last().draft=="private")
        read("b",r,"main")
        check(conversations("b").single().unread==1)
        toggleMute("b",r,t)
        check(conversations("b").single().unread==0)
        check(conversations("b").single().topics.last().unread==1)
    }
    scenario("a hidden topic never leaks through a move or unread count") {
        val r=pair()
        val t=startTopic("a",r,"AI","original","")
        hide("b",r,t)
        val e=send("a",r,t,"private","")
        changeMessage("a",r,t,e,"move","main")
        val chat=conversations("b").single()
        check(chat.unread==0 && chat.topics.single().entries.isEmpty())
        rejects { send("b",r,t,"hidden","") }
    }
    scenario("move preserves ID, read state and author rights") {
        val r=pair()
        val t=startTopic("b",r,"Jobs","job","")
        val e=send("a",r,"main","hi","")
        read("b",r,"main")
        rejects { changeMessage("b",r,"main",e,"recall") }
        changeMessage("a",r,"main",e,"move",t)
        check(conversations("b").single().topics.last().entries.last().id==e)
        check(conversations("b").single().unread==0)
        changeMessage("a",r,t,e,"recall")
        check(conversations("b").single().topics.last().entries.last().body=="")
        rejects { changeMessage("a",r,t,e,"move","main") }
    }
    scenario("delete for me never removes the sender copy") {
        val r=pair()
        val e=send("a",r,"main","hi","")
        changeMessage("b",r,"main",e,"delete")
        check(conversations("b").single().unread==0)
        check(conversations("a").single().topics.single().entries.size==1)
    }
    scenario("every pair and the full roster must consent, then block freezes both rooms") {
        val roster=setOf("a","b","c")
        val direct=pair()
        pair("a","c")
        rejects { confirmedGroup("Club",roster,roster) }
        pair("b","c")
        rejects { confirmedGroup("Club",roster,setOf("a","c")) }
        val group=confirmedGroup("Club",roster,roster)
        send("b",group,"main","hi","")
        block("a","b")
        rejects { send("b",group,"main","late","") }
        rejects { send("a",direct,"main","late","") }
        rejects { request("b","a") }
    }
    scenario("profiles reject each other's room IDs") {
        val demo=Prototype()
        val r=demo.personal.conversations("you").first().id
        rejects { demo.work.send("you",r,"main","private","") }
        check(demo.work.conversations("you").single().topics.none { it.title=="AI" })
    }
    scenario("native screens keep each draft separate across inbox changes") {
        val mobile=MobileSession()
        val topic=mobile.current().topics[1].id
        mobile.selectTopic(topic)
        mobile.edit("hello")
        mobile.switchProfile("work")
        check(!mobile.submit(""))
        mobile.switchProfile("personal")
        mobile.selectTopic(topic)
        check(mobile.timeline().draft=="hello")
        check(mobile.submit("11:30") && !mobile.submit("11:31"))
        check(mobile.timeline().entries.last().body=="hello")
    }
    println("$count scenarios passed")
}
