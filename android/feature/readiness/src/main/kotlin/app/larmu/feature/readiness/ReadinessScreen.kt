package app.larmu.feature.readiness

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.larmu.core.alarm.ready.Readiness
import app.larmu.core.alarm.ready.ReadyItem
import app.larmu.core.alarm.ready.ReadyState
import kotlinx.coroutines.launch
import app.larmu.core.designsystem.R as DesignR

/**
 * 울림 준비 (PRD 4 기기 / 준비 상태): each check with its state, and for one that is not 정상 why it matters and 설정 열기.
 * Notifications are 필수: off, a ring shows no screen. Read again whenever the screen is back in front (the system settings
 * give no answer). [first]: opened from a save (`ready.firstTitle`).
 */
@Composable
internal fun ReadinessScreen(first: Boolean, onBack: () -> Unit, viewModel: ReadinessViewModel = hiltViewModel()) {
    val readiness by viewModel.readiness.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose {}
    }
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val noScreen = stringResource(DesignR.string.app_ready_noScreen)
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { viewModel.refresh() }
    ReadinessScreen(first, readiness, snackbar, onBack = onBack, onFix = { row ->
        // Full-screen alerts off because the app's notifications are: the notifications' fix brings both back.
        val item = if (readiness?.byNotifications.orEmpty().contains(row)) ReadyItem.NOTIFICATIONS else row
        if (item == ReadyItem.NOTIFICATIONS && readiness?.state(item) == ReadyState.ASK && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            viewModel.askingNotifications()
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (!context.openFirst(fixIntents(context.packageName, item, byChannel = readiness?.byChannel.orEmpty().contains(item)))) {
            scope.launch { snackbar.showSnackbar(noScreen) }
        }
    })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReadinessScreen(
    first: Boolean,
    readiness: Readiness?,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onFix: (ReadyItem) -> Unit,
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(if (first) DesignR.string.ready_firstTitle else DesignR.string.ready_title)) },
                navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(DesignR.string.common_close)) } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            Text(
                stringResource(DesignR.string.ready_body),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
            if (readiness != null) {
                for (item in ReadyItem.entries) {
                    ReadyRow(item, readiness.state(item), onFix = { onFix(item) })
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                }
            }
        }
    }
}

@Composable
private fun ReadyRow(item: ReadyItem, state: ReadyState, onFix: () -> Unit) {
    val name = stringResource(item.label)
    val ok = state == ReadyState.OK
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                if (!ok && item == ReadyItem.NOTIFICATIONS) {
                    Text(stringResource(DesignR.string.app_ready_required), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                }
            }
            Text(
                stringResource(state.label),
                style = MaterialTheme.typography.bodyMedium,
                color = if (ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
            if (!ok) Text(stringResource(item.why), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!ok) {
            val described = stringResource(DesignR.string.ready_fixA11y, name)
            OutlinedButton(onClick = onFix, modifier = Modifier.semantics { contentDescription = described }) {
                Text(stringResource(DesignR.string.ready_fix))
            }
        }
    }
}

/** The check's name (`ready.*`). */
internal val ReadyItem.label: Int get() = when (this) {
    ReadyItem.EXACT -> DesignR.string.ready_exact
    ReadyItem.NOTIFICATIONS -> DesignR.string.ready_notif
    ReadyItem.FULL_SCREEN -> DesignR.string.ready_fullscreen
    ReadyItem.VOLUME -> DesignR.string.ready_volume
    ReadyItem.BATTERY -> DesignR.string.ready_battery
}

/**
 * Why a check that is not 정상 matters (`ready.why.*`). Notifications say what is at stake (no screen when it rings), as the
 * old app did (P0 2026-12-02); a restricted battery use takes the battery's words, its state saying 제한됨.
 */
private val ReadyItem.why: Int get() = when (this) {
    ReadyItem.EXACT -> DesignR.string.ready_why_exact
    ReadyItem.NOTIFICATIONS -> DesignR.string.app_ready_whyNotifRequired
    ReadyItem.FULL_SCREEN -> DesignR.string.ready_why_fullscreen
    ReadyItem.VOLUME -> DesignR.string.ready_why_volume
    ReadyItem.BATTERY -> DesignR.string.ready_why_battery
}

/** `rstate.*`. */
private val ReadyState.label: Int get() = when (this) {
    ReadyState.OK -> DesignR.string.rstate_ok
    ReadyState.ASK -> DesignR.string.rstate_ask
    ReadyState.OFF -> DesignR.string.rstate_off
    ReadyState.CHECK -> DesignR.string.rstate_check
    ReadyState.LIMITED -> DesignR.string.rstate_limited
}
