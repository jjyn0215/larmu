package app.larmu.core.data.net

import kotlinx.serialization.json.Json

/** How this app reads and writes the server's JSON. */
object ApiJson {
    /**
     * The app's: a member the server adds later is ignored (an older app keeps working), nulls are left out of requests (the
     * server decodes strictly and an omitted member is its "keep"), defaults are written (platform).
     */
    val app: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    /** The contract tests' (ADR 0043): an answer member this app does not model fails the test. Writes as [app]. */
    val strict: Json = Json {
        ignoreUnknownKeys = false
        explicitNulls = false
        encodeDefaults = true
    }
}
