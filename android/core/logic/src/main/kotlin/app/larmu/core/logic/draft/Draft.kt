package app.larmu.core.logic.draft

/** A confirmed definition as a draft's base: its revision and content when editing started. */
data class BaseDefinition(val revision: Long, val content: AlarmContent)

/** How the server answered a draft (SPEC.md 5.6 `outcomes`). */
sealed interface DraftAnswer {
    data object Confirmed : DraftAnswer
    data object Conflict : DraftAnswer
    data object Retry : DraftAnswer
    data class Rejected(val code: String) : DraftAnswer

    companion object {
        /**
         * No answer, 401, 408, 429, 5xx → retry; 2xx → confirmed; 409 REVISION_CONFLICT → conflict (the 3-way comparison);
         * 409 IDEMPOTENCY_IN_PROGRESS → retry; 404 → rejected NOT_FOUND; anything else → rejected with its code (HTTP_<status>
         * without one).
         */
        fun of(status: Int?, code: String?): DraftAnswer = when {
            status == null || status == 401 || status == 408 || status == 429 || status in 500..599 -> Retry
            status in 200..299 -> Confirmed
            status == 409 && code == "REVISION_CONFLICT" -> Conflict
            status == 409 && code == "IDEMPOTENCY_IN_PROGRESS" -> Retry
            status == 404 -> Rejected("NOT_FOUND")
            else -> Rejected(code ?: "HTTP_$status")
        }
    }
}

enum class DraftStatus { PENDING, REJECTED }

enum class DraftRequest { CREATE, UPDATE }

/**
 * A definition waiting to reach the server (P8, design/final 대기 초안). The base is the confirmed definition when editing
 * started and never moves on re-edit, retry or resend; only a 3-way resolution ([resolved]) puts it on the latest. A new
 * draft has no base (revision 0) and is created. Each send carries [key] (idempotency).
 */
data class PendingDraft(
    val base: BaseDefinition?,
    val content: AlarmContent,
    val key: String,
    val status: DraftStatus = DraftStatus.PENDING,
    val rejectCode: String? = null,
) {
    val baseRevision: Long get() = base?.revision ?: 0
    val request: DraftRequest get() = if (baseRevision == 0L) DraftRequest.CREATE else DraftRequest.UPDATE

    /** New content and key; the base stays. */
    fun reedit(content: AlarmContent, key: String) = copy(content = content, key = key, status = DraftStatus.PENDING, rejectCode = null)

    /** The same base and key again. */
    fun retry() = copy(status = DraftStatus.PENDING, rejectCode = null)

    /** After the server's answer: null once confirmed (the draft is gone); a conflict or a retry keeps it as it is. */
    fun answer(status: Int?, code: String?): PendingDraft? = when (val a = DraftAnswer.of(status, code)) {
        DraftAnswer.Confirmed -> null
        DraftAnswer.Conflict, DraftAnswer.Retry -> this
        is DraftAnswer.Rejected -> copy(status = DraftStatus.REJECTED, rejectCode = a.code)
    }

    /** After the 3-way choice: on the latest definition, with the chosen content and a new key. */
    fun resolved(latest: BaseDefinition, content: AlarmContent, key: String) = PendingDraft(latest, content, key)

    companion object {
        /** Editing starts: a copy of [confirmed] is the base (null: a new definition, created). */
        fun start(confirmed: BaseDefinition?, content: AlarmContent, key: String) = PendingDraft(confirmed, content, key)
    }
}
