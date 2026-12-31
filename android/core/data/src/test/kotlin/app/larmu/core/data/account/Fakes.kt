package app.larmu.core.data.account

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A [SessionStore] in memory (the JVM tests and the contract tests: no Android). */
class MemorySessionStore(override val installationId: String = "android-test-" + java.util.UUID.randomUUID()) : SessionStore {
    private val sessionFlow = MutableStateFlow<Session?>(null)
    private val endedFlow = MutableStateFlow<String?>(null)
    override val session: StateFlow<Session?> = sessionFlow
    override val ended: StateFlow<String?> = endedFlow

    override fun save(session: Session) {
        sessionFlow.value = session
        endedFlow.value = null
    }

    override fun clear(endedReason: String?) {
        sessionFlow.value = null
        endedFlow.value = endedReason
    }

    override fun acknowledgeEnded() {
        endedFlow.value = null
    }
}

/** An ID token source whose answers a test sets; [silentGate], when set, holds a renewal until the test completes it. */
class FakeTokens(override val provider: String = IdTokenSource.DEV) : IdTokenSource {
    var interactiveAnswer: IdToken = IdToken.Fresh("dev:alice", "alice", "Alice", "alice@example.com")
    var silentAnswer: IdToken = IdToken.Fresh("dev:alice", "alice", "Alice", "alice@example.com")
    var silentGate: CompletableDeferred<Unit>? = null
    val silentAsked = mutableListOf<String>()
    val refreshAsked = mutableListOf<String?>()

    override fun available() = true

    override suspend fun interactive(request: SignInRequest) = interactiveAnswer

    override suspend fun silent(subject: String, refresh: String?): IdToken {
        silentAsked += subject
        refreshAsked += refresh
        silentGate?.await()
        return silentAnswer
    }
}

val FACTS = DeviceFacts(
    appVersion = "0.3.0",
    osVersion = "Android 15",
    name = "Pixel 9",
    installKey = "a".repeat(64),
    uiLanguage = "ko",
    formatLocale = "ko-KR",
    zoneId = "Asia/Seoul",
    h24 = true,
)

val POLICY = PolicyVersions(terms = "2026-12-04", privacy = "2026-12-21")
