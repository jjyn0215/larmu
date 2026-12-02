package app.larmu.desktop.linux

import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.ReadinessState
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** M10 L7a/L7b/L10: the desktop's readiness read from the system tools, and the autostart entry. */
class ReadinessAndAutostartTest {
    private val dir = Files.createTempDirectory("larmu-ready")

    @AfterTest fun clean() { dir.toFile().deleteRecursively() }

    private fun readiness(answers: Map<String, String>, autostart: Boolean = true, keep: Boolean = true) =
        DesktopReadiness({ null }, { autostart }, { keep }, Commands { cmd -> answers[cmd.joinToString(" ")] })

    @Test fun volumeFromWpctlThenPactl() {
        assertEquals(true, readiness(mapOf("wpctl get-volume @DEFAULT_AUDIO_SINK@" to "Volume: 0.40 [MUTED]\n")).silent())
        assertEquals(true, readiness(mapOf("wpctl get-volume @DEFAULT_AUDIO_SINK@" to "Volume: 0.00\n")).silent())
        assertEquals(false, readiness(mapOf("wpctl get-volume @DEFAULT_AUDIO_SINK@" to "Volume: 0.62\n")).silent())
        assertEquals(true, readiness(mapOf("pactl get-sink-mute @DEFAULT_SINK@" to "Mute: no",
            "pactl get-sink-volume @DEFAULT_SINK@" to "Volume: front-left: 0 /   0% / -inf dB,   front-right: 0 /   0% / -inf dB")).silent())
        assertEquals(false, readiness(mapOf("pactl get-sink-mute @DEFAULT_SINK@" to "Mute: no",
            "pactl get-sink-volume @DEFAULT_SINK@" to "Volume: front-left: 32768 /  50% / -18.06 dB")).silent())
        assertNull(readiness(emptyMap()).silent(), "no tool: not known")
    }

    @Test fun theDesktopChecks() {
        val muted = readiness(mapOf("wpctl get-volume @DEFAULT_AUDIO_SINK@" to "Volume: 0.40 [MUTED]",
            "gsettings get org.gnome.desktop.notifications show-banners" to "false\n"), autostart = false, keep = false).read()
        assertEquals(ReadinessState.OFF, muted[ReadinessIssue.ALARM_VOLUME])
        assertEquals(ReadinessState.LIMITED, muted[ReadinessIssue.DO_NOT_DISTURB])
        assertEquals(ReadinessState.OFF, muted[ReadinessIssue.NOTIFICATIONS], "no notification server")
        assertEquals(ReadinessState.OFF, muted[ReadinessIssue.AUTOSTART])
        assertEquals(ReadinessState.OFF, muted[ReadinessIssue.BACKGROUND])
        assertEquals(ReadinessState.LIMITED, muted[ReadinessIssue.SLEEP])
        assertFalse(ReadinessIssue.EXACT_ALARM in muted || ReadinessIssue.BATTERY_OPTIMIZATION in muted || ReadinessIssue.FULL_SCREEN_INTENT in muted)
        val fine = readiness(mapOf("wpctl get-volume @DEFAULT_AUDIO_SINK@" to "Volume: 0.40")).read()
        assertEquals(ReadinessState.OK, fine[ReadinessIssue.ALARM_VOLUME])
        assertEquals(ReadinessState.OK, fine[ReadinessIssue.DO_NOT_DISTURB])
    }

    /** Review 2-9: no volume tool is 확인, not fine; a ring whose sound found no player is 알람 음량 off until one plays. */
    @Test fun anUnknownVolumeOrALostSoundIsShown() {
        assertEquals(ReadinessState.CHECK, readiness(emptyMap()).read()[ReadinessIssue.ALARM_VOLUME])
        var failed = true
        val r = DesktopReadiness({ null }, { true }, { true }, Commands { cmd -> if (cmd.first() == "wpctl") "Volume: 0.40" else null }, soundFailed = { failed })
        assertEquals(ReadinessState.OFF, r.read()[ReadinessIssue.ALARM_VOLUME])
        failed = false
        assertEquals(ReadinessState.OK, r.read()[ReadinessIssue.ALARM_VOLUME])
    }

    @Test fun autostartEntryInTheUsersDirectory() {
        val autostart = Autostart(dir.resolve("autostart")) { "/opt/larmu/bin/larmu" }
        assertFalse(autostart.enabled())
        assertTrue(autostart.set(true))
        val text = Files.readString(dir.resolve("autostart/app.larmu.desktop"))
        assertTrue("Exec=/opt/larmu/bin/larmu --background" in text, text)
        assertTrue("Icon=app.larmu" in text && "StartupWMClass=app.larmu" in text, "one desktop ID and icon name (review 2-5): $text")
        assertTrue(autostart.enabled())
        assertTrue(autostart.set(false))
        assertFalse(autostart.enabled())
        assertFalse(Autostart(dir.resolve("autostart")) { null }.set(true), "a Gradle run has no launcher to start")
        assertEquals("\"/home/u/My Apps/Larmu.AppImage\"", Autostart.quote("/home/u/My Apps/Larmu.AppImage"))
    }
}
