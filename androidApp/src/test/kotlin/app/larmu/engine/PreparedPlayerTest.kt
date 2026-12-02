package app.larmu.engine

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource

/** Review 2026-12-02: a player that cannot be prepared is released before the next source is tried (ringing and preview alike). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PreparedPlayerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun failing(source: SoundSource.Source, system: Uri? = null): MediaPlayer {
        var made: MediaPlayer? = null
        val failure = runCatching { AlarmRingingService.preparedPlayer(context, source, system) { MediaPlayer().also { made = it } } }
        assertTrue(failure.isFailure, "$source should not prepare")
        return made!!
    }

    @Test fun aSourceThatWillNotOpenIsReleased() {
        val uri = Uri.parse("content://media/external/audio/media/404")
        ShadowMediaPlayer.addException(DataSource.toDataSource(context, uri), IOException("gone"))
        assertEquals(ShadowMediaPlayer.State.END, shadowOf(failing(SoundSource.Source.Device(uri.toString()))).state)
    }

    @Test fun noAlarmSoundOnThePhoneIsReleasedToo() {
        assertEquals(ShadowMediaPlayer.State.END, shadowOf(failing(SoundSource.Source.System, system = null)).state)
    }
}
