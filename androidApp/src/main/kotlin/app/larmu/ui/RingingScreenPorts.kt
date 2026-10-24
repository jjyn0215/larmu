package app.larmu.ui

import androidx.activity.ComponentActivity
import app.larmu.ui.platform.AccountPort
import app.larmu.ui.platform.AlarmsPort
import app.larmu.ui.platform.AndroidBackPort
import app.larmu.ui.platform.AndroidHaptics
import app.larmu.ui.platform.AndroidLocaleFormat
import app.larmu.ui.platform.AppSettingsPort
import app.larmu.ui.platform.AuthPort
import app.larmu.ui.platform.ConnectivityPort
import app.larmu.ui.platform.EnginePort
import app.larmu.ui.platform.FileSavePort
import app.larmu.ui.platform.GlassCapability
import app.larmu.ui.platform.GroupSchedulePort
import app.larmu.ui.platform.GroupsPort
import app.larmu.ui.platform.HistoryPort
import app.larmu.ui.platform.ParticipationPort
import app.larmu.ui.platform.PermissionPort
import app.larmu.ui.platform.PlatformPorts
import app.larmu.ui.platform.SharePort

/**
 * Ports for the ringing screen (AlarmActivity, A5): only what it uses, and all of it works before the first unlock — the
 * glass capability, connectivity, locale formats, haptics, back. The app's ports (engine, alarms, settings, account…) read
 * credential-encrypted storage, so they are not here; reaching for one from the ringing screen is a bug.
 */
class RingingScreenPorts(activity: ComponentActivity, override val glass: GlassCapability, override val connectivity: ConnectivityPort) : PlatformPorts {
    override val localeFormat = AndroidLocaleFormat(activity)
    override val haptics = AndroidHaptics(activity.window.decorView)
    override val back = AndroidBackPort()
    override val engine: EnginePort get() = unavailable("engine")
    override val alarms: AlarmsPort get() = unavailable("alarms")
    override val participation: ParticipationPort get() = unavailable("participation")
    override val groups: GroupsPort get() = unavailable("groups")
    override val schedules: GroupSchedulePort get() = unavailable("schedules")
    override val history: HistoryPort get() = unavailable("history")
    override val devices: app.larmu.ui.platform.DevicesPort get() = unavailable("devices")
    override val rights: app.larmu.ui.platform.RightsPort get() = unavailable("rights")
    override val pending: app.larmu.ui.platform.PendingPort get() = unavailable("pending")
    override val permissions: PermissionPort get() = unavailable("permissions")
    override val auth: AuthPort get() = unavailable("auth")
    override val share: SharePort get() = unavailable("share")
    override val files: FileSavePort get() = unavailable("files")
    override val account: AccountPort get() = unavailable("account")
    override val settings: AppSettingsPort get() = unavailable("settings")

    private fun unavailable(port: String): Nothing = error("$port is not available on the ringing screen")
}
