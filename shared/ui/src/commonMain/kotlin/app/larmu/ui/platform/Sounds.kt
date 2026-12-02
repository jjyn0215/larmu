package app.larmu.ui.platform

/**
 * Alarm sounds as the screens use them (docs/sound-plan.md). The choice itself is an [app.larmu.shared.domain.AlarmSound] id kept
 * with the alarm ([AlarmEdit.sound], [MySettings.sound]); this port plays previews and, on Android, lets the user pick a sound of
 * this phone's own for one alarm ([DeviceSoundChoice]). The defaults do nothing: a platform without sounds yet (desktop until
 * M10 L7b) shows the list without previews or the phone's picker.
 */
interface SoundPort {
    /** The platform has its own alarm sound, which `system_default` plays (Android); elsewhere the fallback rings instead. */
    val hasSystemAlarmSound: Boolean get() = false

    /** The system sound picker is here (Android with RINGTONE_PICKER): the sheet offers this phone's own sound. */
    val canPickDeviceSound: Boolean get() = false

    /** Plays [sound] (an AlarmSound id) for a few seconds at the alarm volume; a new preview replaces the one playing. */
    fun preview(sound: String) {}

    /** Plays this phone's own sound [uri] the same way. */
    fun previewDevice(uri: String) {}

    fun stopPreview() {}

    /**
     * Opens the system picker on [currentUri]. [DevicePick.Picked] when the chosen sound can be opened here, [DevicePick.Unusable]
     * when it cannot (no permission to read it), null when the user cancelled. Never changes the phone's own default alarm sound.
     */
    suspend fun pickDeviceSound(currentUri: String?): DevicePick? = null

    object None : SoundPort
}

sealed interface DevicePick {
    data class Picked(val choice: DeviceSoundChoice) : DevicePick
    data object Unusable : DevicePick
}

/** A sound of this phone's own for one alarm (a content URI and its title when picked); [missing]: the last check could not open it. */
data class DeviceSoundChoice(val uri: String, val title: String?, val missing: Boolean = false)
