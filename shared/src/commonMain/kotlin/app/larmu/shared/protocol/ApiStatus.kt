package app.larmu.shared.protocol

/**
 * How every client reads an HTTP answer (PRD 6.4 큐·삭제, P9). Single source for the API client (`:shared:client`), the outbox
 * rules of the local ledger (shared/storage `OutboxRouting`) and the web (`web/src/api`, checked against a golden written by
 * the server tests), so an answer is never judged two ways.
 */
object ApiStatus {
    enum class Kind {
        /** 2xx. */
        OK,
        /** 401: the session is gone or expired — sign in again, then repeat with the same Idempotency-Key. */
        REAUTH,
        /** No answer (offline, timeout), 408, 429, 5xx: the same request again later, exponential backoff, same key. */
        BACKOFF,
        /** 403/404/410: the target is gone or not ours; repeating cannot help. Ends every outbox row (revocations too). */
        TERMINAL,
        /** Any other answer (400/409/422 …): the server read the request and said no. Ends an ordinary row, not a revocation. */
        REJECTED,
    }

    val TERMINAL: Set<Int> = setOf(403, 404, 410)

    /** [status] null = no answer. */
    fun of(status: Int?): Kind = when {
        status == null -> Kind.BACKOFF
        status in 200..299 -> Kind.OK
        status == 401 -> Kind.REAUTH
        status == 408 || status == 429 || status >= 500 -> Kind.BACKOFF
        status in TERMINAL -> Kind.TERMINAL
        else -> Kind.REJECTED
    }

    /** Repeated later with the same key (no answer, 401, 408, 429, 5xx). */
    fun retried(status: Int?): Boolean = of(status).let { it == Kind.REAUTH || it == Kind.BACKOFF }

    /**
     * Whether a non-2xx answer ends an outbox row for good. A [revocation] (consent revoke, receive off, sharing off) ends only
     * on [TERMINAL] — FR-025, an off never lapses silently, so its 400/409/422 keep it queued; an ordinary row also ends on a
     * refusal a retry cannot change.
     */
    fun endsRow(revocation: Boolean, status: Int?): Boolean = when (of(status)) {
        Kind.REAUTH, Kind.BACKOFF -> false
        Kind.TERMINAL -> true
        Kind.REJECTED -> !revocation
        Kind.OK -> true
    }

    /** A revocation the server received and refused: kept queued and blocking, but counted as sent (PRD 6.4 해석: 거절 수신 = 보냄). */
    fun refused(revocation: Boolean, status: Int?): Boolean = revocation && of(status) == Kind.REJECTED

    /** The 409 code of a key whose first request still runs: it says nothing about the request, the same key asks again. */
    const val IDEMPOTENCY_IN_PROGRESS = "IDEMPOTENCY_IN_PROGRESS"

    /** The 401 code of a session the account ended on purpose ([SessionRevokeReason]); `UNAUTHENTICATED` is the other 401. */
    const val SESSION_REVOKED = "SESSION_REVOKED"

    /**
     * S1-d5: a [Kind.REAUTH] answer that must NOT be renewed silently — the session was revoked on purpose (sign-out, device
     * removal, account deletion, a newer web sign-in). The client ends the account here and shows [ApiError.reason]; any other
     * 401 may be renewed.
     */
    fun revokedSession(status: Int?, code: String?): Boolean = status == 401 && code == SESSION_REVOKED
}
