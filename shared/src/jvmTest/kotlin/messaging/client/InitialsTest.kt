package messaging.client

import com.google.gson.JsonParser
import kotlin.test.*

class InitialsTest {
    /** The same examples as in the browser and Swift tests. */
    @Test
    fun initialsAreTheSameEverywhere() {
        val file = checkNotNull(javaClass.getResource("/initials.json")).readText()
        for (row in JsonParser.parseString(file).asJsonArray.map { it.asJsonObject })
            assertEquals(
                row.get("initials").asString,
                initials(row.get("name").asString) { word ->
                    Regex("\\X").findAll(word).map { it.value }.toList()
                },
                row.get("name").asString,
            )
    }
}
