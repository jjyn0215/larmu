package app.larmu.shared

import kotlinx.serialization.json.*
import kotlin.test.*

class FixtureEscapingTest {
    @Test fun dollarSignsTripleQuotesAndUnicodeSurviveGeneration() {
        val value = Json.parseToJsonElement(fixtureStringEscaping).jsonObject.getValue("value").jsonPrimitive.content
        assertEquals("\$name \${template} \"\"\" \\ 한글\n", value)
    }
}
