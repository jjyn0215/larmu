package app.larmu.ui.platform

import app.larmu.shared.domain.DraftContent
import app.larmu.ui.conflict.ConflictCase

/**
 * I3-5: the 409 comparisons this device keeps (design/final 충돌) — a change of the account's alarm, personal or a group's
 * schedule, that met a newer one on the server. Nothing is merged without the person: they pick, keep the latest or edit again.
 */
interface ConflictPort {
    /** The comparison kept for [alarmId]; null when there is none (sent or dropped meanwhile). */
    suspend fun conflict(alarmId: String): ConflictCase?

    /** 고른 대로 저장: [merged] goes as a change on the latest revision, which the server checks again. False when it was not kept. */
    suspend fun apply(alarmId: String, merged: DraftContent): Boolean

    /** 최신 그대로 두기: my change is dropped and the latest stays. */
    suspend fun keepLatest(alarmId: String): Boolean

    /**
     * 다시 편집, then 저장 (a personal alarm's): [edit] — mine edited again — goes on the base mine started from, so the server
     * compares it again (DraftPolicy.reedit: nothing is saved over the latest unseen); the comparison ends meanwhile. The saved
     * alarm, null when it could not be saved.
     */
    suspend fun reedit(edit: AlarmEdit): AlarmItem? = null

    /** No account, no comparisons (before sign-in, the desktop preview). */
    object None : ConflictPort {
        override suspend fun conflict(alarmId: String): ConflictCase? = null
        override suspend fun apply(alarmId: String, merged: DraftContent) = false
        override suspend fun keepLatest(alarmId: String) = false
    }
}
