package app.larmu.ui

import app.larmu.engine.EngineCore
import app.larmu.ui.platform.AlarmEdit
import app.larmu.ui.platform.AlarmItem

/** The platform's engine thread for a screen (M10 L9): [block] runs there; null when it failed (logged by the host). */
interface EngineRunner {
    suspend fun <T> onEngine(block: (EngineCore) -> T): T?
}

/** The alarm list's side that other engine-bound screens update (Android's AndroidAlarmsPort, the desktop's). */
interface AlarmsPublisher {
    /** On the engine thread: the list as the ledger has it now, published. */
    fun publish(core: EngineCore): List<AlarmItem>?
    /** A change of the account's alarm goes to the server now when it can (I3-5); offline it waits in the outbox. */
    fun sendWrites()
    /** [reedit]: 다시 편집 from the alarm's 409 comparison. */
    suspend fun savePersonal(edit: AlarmEdit, reedit: Boolean): AlarmItem?
}
