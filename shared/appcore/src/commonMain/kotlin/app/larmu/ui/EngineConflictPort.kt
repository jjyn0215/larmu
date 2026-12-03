package app.larmu.ui

import app.larmu.engine.EngineCore
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.DraftContent
import app.larmu.ui.conflict.ConflictCase
import app.larmu.ui.platform.AlarmEdit
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.ConflictPort

/**
 * I3-5: the 409 comparisons kept in the account's ledger (design/final 충돌), on the engine thread. A personal alarm's latest came
 * from another device or the web; a group's from another admin (who saved it, and when, is not kept here: 다른 관리자, no time
 * on the line). What is chosen goes to the server at once when it can.
 */
class EngineConflictPort(private val engine: EngineRunner, private val alarms: AlarmsPublisher, private val send: () -> Unit) : ConflictPort {

    override suspend fun conflict(alarmId: String): ConflictCase? = onEngine { core ->
        core.comparison(alarmId)?.let { c ->
            ConflictCase(alarmId, c.draft.base ?: DraftContent.of(c.latest), c.draft.baseRevision, c.draft.draft, DraftContent.of(c.latest), c.latest.revision,
                latestBy = null, latestAt = null, fromDraft = false, groupId = c.latest.groupId, personal = c.latest.scope == AlarmScope.PERSONAL)
        }
    }

    override suspend fun apply(alarmId: String, merged: DraftContent): Boolean =
        (onEngine { core -> core.resolveComparison(alarmId, merged).also { if (it) alarms.publish(core) } } == true).also { if (it) send() }

    override suspend fun keepLatest(alarmId: String): Boolean = onEngine { core -> core.keepLatest(alarmId).also { if (it) alarms.publish(core) } } == true

    override suspend fun reedit(edit: AlarmEdit): AlarmItem? = alarms.savePersonal(edit, reedit = true)

    private suspend fun <T> onEngine(block: (EngineCore) -> T): T? = engine.onEngine(block)
}
