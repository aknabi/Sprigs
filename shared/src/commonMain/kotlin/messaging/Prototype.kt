package messaging

// The only display-name setting. Keep package IDs and persistence keys stable through rebrands.
const val PRODUCT_NAME = "Sprigs"

class Prototype {
    val personal = Inbox("personal", listOf(
        Person("you","Alex"), Person("petra","Petra Weber"), Person("mina","Mina Park"),
        Person("lou","Lou Reyes"), Person("jo","Jo Ellis")
    ))
    val work = Inbox("work",listOf(Person("you","Alex"),Person("petra","Petra Weber"), Person("kai","Kai Tran")))
    fun inbox(key: String) = when (key) {
        "personal" -> personal
        "work" -> work
        else -> error("Invalid profile")
    }
    private fun connect(box: Inbox, a: String, b: String): String {
        box.request(a,b)
        return box.accept(b,a)
    }
    init {
        with(personal) {
            val petra = connect(this,"you","petra")
            val mina = connect(this,"you","mina")
            val club = createGroup("you","Book club")
            for (person in listOf("petra","mina")) {
                invite("you",club,person)
                answer(person,club,true)
            }
            val lou = connect(this,"you","lou")
            send("petra",petra,"main","Hey, how’s your week going?","09:15")
            send("you",petra,"main","Busy but good! Let’s catch up soon.","09:17")
            val drinks = startTopic("petra",petra,"Drinks next week","Are you free next week for a drink?","10:21")
            send("you",petra,drinks,"Yes! How about Thursday?","10:23")
            send("petra",petra,drinks,"Thursday works. There’s a new place by the canal.","10:25")
            send("you",petra,drinks,"The one with the rooftop terrace?","10:26")
            send("petra",petra,drinks,"That’s the one! Shall we meet there at seven?","10:28")
            val ai = startTopic("petra",petra,"AI","Have you tried running a model on your phone?","09:48")
            toggleMute("you",petra,ai)
            val jobs = startTopic("petra",petra,"Job hunting","I found another design role for you.","10:01")
            send("petra",petra,jobs,"Want me to introduce you?","10:02")
            send("mina",mina,"main","Coffee after the market?","09:52")
            send("mina",club,"main","What should we read next?","09:32")
            startTopic("petra",club,"August picks","I vote for a mystery this time.","09:40")
            send("you",lou,"main","See you tomorrow!","08:55")
            request("jo","you")
        }
        with(work) {
            val petra = connect(this,"you","petra")
            send("petra",petra,"main","Can you review the project brief?","10:15")
            startTopic("you",petra,"Project planning","I’ll send the schedule this afternoon.","10:18")
        }
    }
}
