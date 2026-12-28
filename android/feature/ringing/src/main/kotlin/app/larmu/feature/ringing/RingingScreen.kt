package app.larmu.feature.ringing

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.larmu.core.alarm.ring.Ring
import app.larmu.core.designsystem.format.AlarmFormats
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import app.larmu.core.designsystem.R as Contract

/**
 * The ringing screen (PRD 4 울림 화면 원칙): the name, the big time and the date, a big 끄기 and, apart from it, N분 뒤 다시.
 * Rings under way together show one at a time, the next one named above (이어서 {time} {name}); answering one shows the next.
 * Over the lock screen only the generic name shows, the details once unlocked. No 모두 해제.
 */
@Composable
fun RingingScreen(rings: List<Ring>, locked: Boolean, onSnooze: (Ring) -> Unit, onDismiss: (Ring) -> Unit) {
    val front = rings.firstOrNull() ?: return
    val next = rings.getOrNull(1)
    val zone = ZoneId.systemDefault()
    var now by remember { mutableStateOf(LocalDateTime.now(zone)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L * (60 - now.second).coerceAtLeast(1))
            now = LocalDateTime.now(zone)
        }
    }
    val locale = AlarmFormats.locale()
    val generic = stringResource(Contract.string.ring_generic)
    fun name(ring: Ring) = if (locked) generic else ring.title ?: generic
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                if (next != null) stringResource(Contract.string.app_ring_upNext, AlarmFormats.time(next.plannedAt.atZone(zone).toLocalTime()), name(next)) else "",
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(name(front), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                Text(AlarmFormats.time(now.toLocalTime().withSecond(0).withNano(0)), style = MaterialTheme.typography.displayLarge)
                Text(now.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMMEEEEd"), locale)), style = MaterialTheme.typography.titleMedium)
                if (locked) {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(Contract.string.ring_unlockForMore), style = MaterialTheme.typography.bodySmall)
                }
            }
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (front.canSnooze) {
                    val again = stringResource(Contract.string.app_ring_again, front.snoozeMinutes.toString())
                    val described = stringResource(Contract.string.app_ring_againA11y, front.snoozeMinutes.toString(), front.snoozesLeft.toString())
                    OutlinedButton(onClick = { onSnooze(front) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).semantics { contentDescription = described }) {
                        Text(again, style = MaterialTheme.typography.titleMedium)
                    }
                } else if (!front.failOpen && front.snoozesLeft == 0) {
                    Text(stringResource(Contract.string.ring_snoozeSpentShort), style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(24.dp))
                Button(onClick = { onDismiss(front) }, modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp)) {
                    Text(stringResource(Contract.string.app_ring_stop), style = MaterialTheme.typography.headlineSmall)
                }
            }
        }
    }
}
