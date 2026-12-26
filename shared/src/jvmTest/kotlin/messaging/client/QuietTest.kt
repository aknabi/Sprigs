package messaging.client

import com.google.gson.JsonParser
import java.util.Calendar
import java.util.TimeZone
import kotlin.test.*

class QuietTest {
    private val madrid = TimeZone.getTimeZone("Europe/Madrid")
    private val night = QuietPlan((0..6).toList())

    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int = 0) =
        Calendar.getInstance(madrid).apply {
            clear()
            set(y, m - 1, d, h, min)
        }.timeInMillis

    /** The same cases as in the browser and Swift tests. */
    @Test
    fun plansFollowTheWallClock() {
        val file = checkNotNull(javaClass.getResource("/quiet-hours.json")).readText()
        for (row in JsonParser.parseString(file).asJsonObject.getAsJsonArray("cases")) {
            val case = row.asJsonObject
            val plans = case.getAsJsonArray("plans").map { json.fromJson(it, QuietPlan::class.java) }
            assertTrue(plans.all { it.valid })
            assertEquals(case.get("left").asInt, quietLeft(plans, case.get("minute").asInt), case.get("why").asString)
        }
    }

    /** Real moments around clock changes, also the same as in the browser and Swift tests. */
    @Test
    fun endsAreTheFirstRealMinuteThatIsNotQuiet() {
        val file = checkNotNull(javaClass.getResource("/quiet-hours.json")).readText()
        fun time(text: String) = java.time.OffsetDateTime.parse(text).toInstant().toEpochMilli()
        for (row in JsonParser.parseString(file).asJsonObject.getAsJsonArray("moments")) {
            val case = row.asJsonObject
            val why = case.get("why").asString
            val zone = TimeZone.getTimeZone(case.get("zone").asString)
            val plans = case.getAsJsonArray("plans").map { json.fromJson(it, QuietPlan::class.java) }
            val now = time(case.get("at").asString)
            val until = case.get("until").takeIf { !it.isJsonNull }?.asString
            val quiet = Quiet().with(plans)
            assertEquals(
                when (until) {
                    null -> 0L
                    "never" -> Long.MAX_VALUE
                    else -> time(until)
                },
                quiet.until(now, zone),
                why,
            )
            val over = time(case.get("endedUntil")?.asString ?: continue)
            val ended = quiet.end(now, zone)
            assertEquals(over, ended.skip?.until, why)
            for (t in now until over step 60000) assertEquals(0, ended.until(t, zone), why)
        }
    }

    @Test
    fun endsAreRealTimes() {
        val now = at(2026, 12, 24, 23, 15)
        assertEquals(0, Quiet().until(now, madrid))
        val nights = Quiet().with(listOf(night))
        assertEquals(at(2026, 12, 25, 7), nights.until(now + 30_000, madrid))
        // Clocks change in this night. It still ends at seven.
        assertEquals(at(2026, 3, 29, 7), nights.until(at(2026, 3, 28, 23), madrid))
        assertEquals(at(2026, 10, 25, 7), nights.until(at(2026, 10, 24, 23), madrid))
        assertEquals(now + 3600000, Quiet().start(1, now).until(now, madrid))
        assertEquals(at(2026, 12, 25, 7), nights.start(4, at(2026, 12, 24, 19)).until(at(2026, 12, 24, 20), madrid))
        assertEquals(Long.MAX_VALUE, Quiet().start(null, now).until(now + 1, madrid))
        assertEquals(0, Quiet().start(4, now).until(now - 1, madrid))
        val skipped = nights.end(now, madrid)
        assertEquals(0, skipped.until(now + 60000, madrid))
        assertEquals(at(2026, 12, 26, 7), skipped.until(at(2026, 12, 25, 22), madrid))
        assertFailsWith<IllegalArgumentException> { Quiet().with(listOf(QuietPlan(listOf(7)))) }
        assertFailsWith<IllegalArgumentException> { Quiet().with(List(9) { night }) }
        // A damaged plan is left out. The others still count.
        val stored = json.fromJson("""{"plans":[{"on":true},{"days":[0,1,2,3,4,5,6],"from":1320,"to":420,"on":true}]}""", Quiet::class.java)
        assertEquals(1, stored.schedule.size)
    }
}
