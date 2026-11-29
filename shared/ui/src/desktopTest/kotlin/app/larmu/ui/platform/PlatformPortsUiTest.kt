package app.larmu.ui.platform

import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.tabs_today
import org.jetbrains.compose.resources.stringResource
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

/** Compose UI on the desktop JVM: a shared composable reads a generated contract string and calls a platform port. */
@OptIn(ExperimentalTestApi::class)
class PlatformPortsUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @Test fun composableUsesContractStringAndPort() {
        val default = Locale.getDefault()
        Locale.setDefault(Locale.KOREAN)
        val felt = mutableListOf<HapticKind>()
        val ports = PreviewPorts(haptics = object : Haptics {
            override fun perform(kind: HapticKind) { felt += kind }
        })
        try {
            runComposeUiTest {
                setContent {
                    ProvidePlatformPorts(ports) {
                        val current = LocalPlatformPorts.current
                        BasicText(stringResource(Res.string.tabs_today), Modifier.clickable { current.haptics.perform(HapticKind.TICK) })
                    }
                }
                onNodeWithText("오늘").performClick()
                waitForIdle()
            }
        } finally {
            Locale.setDefault(default)
        }
        assertEquals(listOf(HapticKind.TICK), felt)
    }
}
