package app.larmu

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.larmu.engine.EngineCore
import app.larmu.engine.EngineHost
import app.larmu.engine.ReconcileScheduler
import app.larmu.engine.RingingCapabilities
import app.larmu.engine.RingingMode
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import app.larmu.ui.platform.enableLarmuEdgeToEdge
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import java.text.DateFormat
import java.util.Date
import kotlin.time.Duration.Companion.seconds

/**
 * M2 minimal screen: readiness (PRD 5.2 진단) and the 1-minute test alarm (FR-002). Full UI is M4.
 * Foreground = a reconcile point (PRD 6.3.6).
 */
class MainActivity : ComponentActivity() {
    private var status by mutableStateOf<EngineCore.Status?>(null)
    private var caps by mutableStateOf<RingingCapabilities?>(null)
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableLarmuEdgeToEdge(lightSky = true) // M2 screen is light Material; the M4 shell follows the sky (SystemBarsFollowSky)
        setContent { MaterialTheme { Surface { Screen() } } }
    }

    override fun onResume() {
        super.onResume()
        EngineHost.get(this).submit { it.reconcileAll("FOREGROUND"); ReconcileScheduler.ensure(this) }
        refresh()
    }

    private fun refresh() {
        caps = RingingCapabilities.read(this)
        EngineHost.get(this).submit { core -> core.status().let { runOnUiThread { status = it } } }
    }

    /** Next whole minute at least 60 s ahead, one-time, in the device's current IANA zone. */
    private fun testAlarm(mode: RingingMode) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val zone = TimeZone.currentSystemDefault()
        val at = nextWholeMinute(Clock.System.now() + 60.seconds).toLocalDateTime(zone)
        val title = getString(R.string.test_alarm_title)
        EngineHost.get(this).submit { it.createLocalAlarm(EngineCore.NewAlarm(title, ScheduleRule(LocalTime(at.hour, at.minute), WeekdaySet.NONE, zone.id, at.date), mode)); runOnUiThread { refresh() } }
    }

    @Composable
    private fun Screen() {
        val c = caps
        Column(Modifier.safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            if (c != null) Readiness(c)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { testAlarm(RingingMode.SOUND) }) { Text(stringResource(R.string.test_alarm_sound)) }
                OutlinedButton(onClick = { testAlarm(RingingMode.VIBRATE_ONLY) }) { Text(stringResource(R.string.test_alarm_vibrate)) }
            }
            status?.open?.forEach { o ->
                Text("${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(o.plannedAt.toEpochMilliseconds()))} · ${o.status} · ${o.api ?: "-"}")
            }
        }
    }

    @Composable
    private fun Readiness(c: RingingCapabilities) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.readiness), style = MaterialTheme.typography.titleMedium)
            Line(R.string.diag_ready_exact, c.exactAlarm, fix = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
            })
            Line(R.string.diag_ready_notifications, c.notifications && c.ringingChannelEnabled, fix = {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            })
            Line(R.string.diag_ready_fsi, c.fullScreenIntent, fix = {
                if (Build.VERSION.SDK_INT >= 34) startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
            })
            Line(R.string.diag_ready_volume, c.alarmVolume > 0, null)
            Line(R.string.diag_ready_dnd, !c.dndActive, null)
            Line(R.string.diag_ready_battery, c.ignoringBatteryOptimizations, null, okText = R.string.state_unrestricted, failText = R.string.state_optimized)
        }
    }

    @Composable
    private fun Line(label: Int, ok: Boolean, fix: (() -> Unit)?, okText: Int = R.string.state_ok, failText: Int = R.string.state_limited) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(label) + ": " + stringResource(if (ok) okText else failText))
            if (!ok && fix != null) OutlinedButton(onClick = fix) { Text(stringResource(R.string.fix)) }
        }
    }

    companion object {
        fun nextWholeMinute(at: Instant): Instant = Instant.fromEpochSeconds((at.epochSeconds + if (at.nanosecondsOfSecond > 0) 1 else 0).let { (it + 59) / 60 * 60 })
    }
}
