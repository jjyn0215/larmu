package app.larmu.ui

import android.content.Context
import android.content.Intent
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import app.larmu.engine.AlarmRingingService
import app.larmu.engine.SoundSource
import app.larmu.ui.platform.DevicePick
import app.larmu.ui.platform.DeviceSoundChoice
import app.larmu.ui.platform.SoundPort

/**
 * Android's alarm sounds for the sheet (docs/sound-plan.md 6): previews at the alarm volume (USAGE_ALARM, a transient focus that
 * is given back; none when it is refused, so editing never talks over another app), and the system sound picker for a sound of
 * this phone's own. The picker never changes the phone's default alarm sound (no `setActualDefaultRingtoneUri`, no WRITE_SETTINGS),
 * and no storage permission is asked: a pick that cannot be opened here is refused ([DevicePick.Unusable]).
 */
class AndroidSoundPort(
    private val context: Context,
    /** Starts the picker intent from the activity's launcher (registered before it started); its picked URI, null when cancelled. */
    private val launchPicker: (suspend (Intent) -> Uri?)? = null,
) : SoundPort {
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private val stop = Runnable { stopPreview() }

    override val hasSystemAlarmSound: Boolean
        get() = runCatching { RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM) != null }.getOrDefault(false)

    override val canPickDeviceSound: Boolean
        get() = launchPicker != null && pickerIntent(null).resolveActivity(context.packageManager) != null

    override fun preview(sound: String) {
        play(SoundSource.chain(sound, null, hasSystemAlarmSound).first())
    }

    override fun previewDevice(uri: String) = play(SoundSource.Source.Device(uri))

    override fun stopPreview() {
        handler.removeCallbacks(stop)
        player?.runCatching { stop(); release() }
        player = null
        focus?.let { context.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
        focus = null
    }

    override suspend fun pickDeviceSound(currentUri: String?): DevicePick? {
        val launch = launchPicker ?: return null
        val uri = launch(pickerIntent(currentUri)) ?: return null
        val title = DeviceSounds.open(context, uri.toString()) ?: return DevicePick.Unusable
        return DevicePick.Picked(DeviceSoundChoice(uri.toString(), title))
    }

    private fun play(source: SoundSource.Source) {
        stopPreview()
        val audio = context.getSystemService(AudioManager::class.java)
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(AlarmRingingService.ALARM_ATTRIBUTES).build()
        if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        focus = request
        player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(AlarmRingingService.ALARM_ATTRIBUTES)
                when (source) {
                    is SoundSource.Source.Device -> setDataSource(context, Uri.parse(source.uri))
                    SoundSource.Source.System -> setDataSource(context, RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM)!!)
                    is SoundSource.Source.Bundled -> context.resources.openRawResourceFd(SoundSource.rawRes(source.id))
                        .use { setDataSource(it.fileDescriptor, it.startOffset, it.length) }
                }
                isLooping = true
                prepare()
                start()
            }
        }.getOrNull()
        if (player == null) stopPreview() else handler.postDelayed(stop, PREVIEW_MS)
    }

    private fun pickerIntent(currentUri: String?) = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
        .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, false) // the phone's default is in Larmu's list already
        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false) // silence is 진동만
        .apply { currentUri?.let { putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(it)) } }

    private companion object {
        const val PREVIEW_MS = 4_000L
    }
}

/** This phone's own sounds (sound-plan 6): whether one opens here, and its title (also what later checks compare). */
object DeviceSounds {
    /** The title of the sound at [uri] when it can be opened for reading here; null when it cannot (gone, no permission). */
    fun open(context: Context, uri: String): String? = runCatching {
        val parsed = Uri.parse(uri)
        context.contentResolver.openAssetFileDescriptor(parsed, "r")?.use { } ?: return null
        RingtoneManager.getRingtone(context, parsed)?.getTitle(context) ?: parsed.lastPathSegment ?: uri
    }.getOrNull()
}
