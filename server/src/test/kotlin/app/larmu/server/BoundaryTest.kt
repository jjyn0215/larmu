package app.larmu.server
import app.larmu.shared.domain.ActionGate
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.FanOutPlanner
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.OwnActionRequest
import app.larmu.shared.domain.OwnState
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.PlannedOccurrence
import app.larmu.shared.domain.RecoveryAction
import app.larmu.shared.domain.RecoveryPolicy
import app.larmu.shared.protocol.OccurrenceActionRequest
import app.larmu.shared.protocol.ProtocolJson
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerializationException
import kotlin.test.*

/** AGENTS.md boundary: the server reuses shared domain but never loads local DB, UI (:shared:ui) or device SDK classes. */
class BoundaryTest {
    @Test fun sharedDomainRunsOnServerJvm() {
        val planned = Instant.parse("2026-10-13T07:00:00Z")
        assertEquals(RecoveryAction.LATE_RING, RecoveryPolicy.decide(planned, Instant.parse("2026-10-13T07:05:00Z"), handled = false))
    }

    /** Server-authoritative decisions come from shared: target selection, gate counts and the strict wire DTOs. */
    @Test fun serverAuthorityUsesSharedDecisions() {
        val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
        val actor = "11111111-1111-4111-8111-111111111111"
        val target = "22222222-2222-4222-8222-222222222222"
        val planned = Instant.parse("2026-10-13T07:00:00Z")
        val occurrence = PlannedOccurrence(OccurrenceId.of(alarm, 1, planned), alarm, 1, planned, LocalDate(2026, 10, 13))
        val request = OwnActionRequest("0f8fad5b-d9cb-469f-a165-70867728950e", ActionType.DISMISS, ActionScope.CONSENTED_GROUP, 0, Instant.parse("2026-10-13T07:01:00Z"))
        val plan = FanOutPlanner.plan(
            FanOutPlanner.Actor(actor, Participation(alarm, actor, true, 1, 7, allowRemoteDismiss = true, dismissScope = ActionScope.CONSENTED_GROUP), true, false),
            AlarmScope.GROUP, occurrence, request, Instant.parse("2026-10-13T07:01:01Z"),
            listOf(FanOutPlanner.Candidate(Participation(alarm, target, true, 1, 7, allowRemoteDismiss = true, dismissConsentEpoch = 4), true, 7, OwnState(), ActionGate(), null)),
        )
        assertEquals(listOf(target), plan.effects.map { it.targetUserId })
        assertEquals(null, plan.effects.single().visibleActorId)
        // A client-supplied target list is not part of the contract and fails decoding (FR-010: targetUserIds 금지).
        assertFailsWith<SerializationException> {
            ProtocolJson.strict.decodeFromString(OccurrenceActionRequest.serializer(),
                """{"actionId":"a","type":"DISMISS","requestedScope":"CONSENTED_GROUP","baseMemberRevision":"0","clientActionAt":"2026-10-13T07:01:00Z","targetUserIds":["$target"]}""")
        }
    }

    /** The test-only conformance runner and client storage never reach the server runtime (Gradle runtimeClasspath jar names). */
    @Test fun runtimeClasspathHasNoTestOrClientModules() {
        val jars = requireNotNull(System.getProperty("larmu.runtimeClasspath")) { "larmu.runtimeClasspath not set" }.split("|")
        assertTrue(jars.any { it.startsWith("shared-jvm") }, "shared domain must be on the runtime classpath: $jars")
        val forbidden = jars.filter { jar -> listOf("conformance", "storage", "sqldelight", "sqlite", "compose", "android", "skiko", "engine", "appcore", "desktop", "dbus").any { it in jar.lowercase() } }
        assertTrue(forbidden.isEmpty(), "test/client-only jars on server runtime classpath: $forbidden")
        // P9: the API client (:shared:client, jar client-jvm) and its HTTP client stack are the apps' side, never the server's.
        val apiClient = jars.filter { it.startsWith("client-jvm") || it.startsWith("ktor-client-") }
        assertTrue(apiClient.isEmpty(), "API client jars on server runtime classpath: $apiClient")
        // Shared UI (P10): the :shared:ui desktop jar is ui-desktop.jar; Compose MP desktop jars are ui-*/runtime-*/foundation-* too.
        assertTrue(jars.none { it.startsWith("ui-") || it.startsWith("foundation-") || it.startsWith("components-resources") }, "shared UI/Compose jars on server runtime classpath: $jars")
        // M3: Firebase Admin Java SDK is the server-side SDK (PRD 6.1); its Firestore/Storage clients stay excluded (PRD 6.6 RSS).
        assertTrue(jars.any { it.startsWith("firebase-admin") }, "firebase-admin missing: $jars")
        assertTrue(jars.none { "firestore" in it || it.startsWith("google-cloud-storage") }, "unused Firebase clients on classpath: $jars")
        // firebase-admin's default JSON factory (ApiClientUtils) is JacksonFactory, which the POM does not declare: it only came
        // through the excluded clients.
        assertTrue(jars.any { it.startsWith("google-http-client-jackson2-") }, "google-http-client-jackson2 missing (Firebase mode cannot start): $jars")
        // One Netty line for Ktor and firebase-admin.
        assertEquals(1, jars.filter { it.startsWith("netty-") && it.endsWith(".Final.jar") }.map { it.substringAfterLast('-').removeSuffix(".jar") }.toSet().size, "$jars")
    }

    @Test fun clientOnlyLibrariesAreNotOnServerClasspath() {
        val forbidden = listOf(
            "app.cash.sqldelight.db.SqlDriver",
            "app.larmu.storage.AlarmDatabase",
            "app.larmu.storage.LocalLedger",
            "androidx.compose.runtime.Composer",
            "android.content.Context",
            // P9 API client (:shared:client): apps only.
            "app.larmu.client.LarmuApi",
            "app.larmu.client.OutboxSender",
            // Shared UI (P10): ports, generated contract code, Compose MP resources and the desktop Skia runtime.
            "app.larmu.ui.platform.PlatformPorts",
            "app.larmu.ui.contract.LarmuTokens",
            "org.jetbrains.compose.resources.StringResource",
            "org.jetbrains.skiko.Library",
            // M10: the ringing engine (:shared:engine), the app layer (:shared:appcore) and the desktop app are the apps' side.
            "app.larmu.engine.EngineCore",
            "app.larmu.net.AccountCore",
            "app.larmu.ui.EngineUiKt",
            "app.larmu.desktop.MainKt",
            // Device-only Firebase/Play services classes. The server will use Firebase Admin Java SDK
            // (PRD 6.1/7.2), so com.google.firebase.FirebaseApp must stay allowed. Checked 2026-10-15:
            // none of these exist in the 115 runtime jars of com.google.firebase:firebase-admin:9.11.0
            // (FirebaseApp does, in firebase-admin itself), and no jar there has com/google/android/.
            "com.google.android.gms.tasks.Task",
            "com.google.firebase.auth.FirebaseUser",
            "com.google.firebase.messaging.FirebaseMessagingService",
        )
        val loaded = forbidden.filter { runCatching { Class.forName(it) }.isSuccess }
        assertTrue(loaded.isEmpty(), "client-only classes on server classpath: $loaded")
    }

    /**
     * The installDist output itself (`build/install/server/lib`, what server-runtime.Dockerfile copies and server.Dockerfile
     * builds): exactly the runtime classpath plus server.jar, so the checks above hold for the shipped directory too.
     */
    @Test fun installDistLibIsTheRuntimeClasspath() {
        val lib = java.io.File(requireNotNull(System.getProperty("larmu.installDistLib")) { "larmu.installDistLib not set" })
        val shipped = requireNotNull(lib.list()) { "installDist lib missing: $lib" }.toSet()
        val runtime = System.getProperty("larmu.runtimeClasspath")!!.split("|").toSet()
        assertEquals(runtime + "server.jar", shipped, "installDist lib differs from runtimeClasspath")
        assertTrue(shipped.any { it.startsWith("google-http-client-jackson2-") }, "google-http-client-jackson2 missing in $lib")
    }
}
