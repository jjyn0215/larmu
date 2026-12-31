package app.larmu.feature.today

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.larmu.core.alarm.SaveNotice
import app.larmu.core.alarm.ready.Readiness
import app.larmu.core.alarm.ready.ReadyItem
import app.larmu.core.designsystem.format.AlarmFormats
import app.larmu.core.designsystem.theme.LarmuTheme
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import app.larmu.core.designsystem.R as DesignR

/** [onReadiness]: open 울림 준비; first: from a save's 울림 준비 확인 (`ready.firstTitle`). [onAccount]: open 계정. */
@Composable
internal fun TodayScreen(
    onEdit: (String?) -> Unit,
    onReadiness: (first: Boolean) -> Unit,
    onAccount: () -> Unit,
    viewModel: TodayViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val readiness by viewModel.readiness.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.refreshReadiness()
        onPauseOrDispose {}
    }
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val locale = AlarmFormats.locale()
    val check = stringResource(DesignR.string.res_checkReady)
    NoticeSnackbar(
        notice,
        snackbar,
        text = { noticeText(context, locale, it, Instant.now(), ZoneId.systemDefault()) },
        consume = viewModel::consume,
        action = { if (viewModel.offersReadiness(it)) check else null },
        onAction = { onReadiness(true) },
    )
    TodayScreen(state, snackbar, readiness, onEdit = onEdit, onSwitch = viewModel::setEnabled, onReadiness = { onReadiness(false) }, onAccount = onAccount)
}

/**
 * Shows [notice] in [snackbar] and consumes it only once the snackbar has gone. The notice is the effect's key: consuming it
 * first would turn the key to null and cancel the snackbar as it starts. Leaving the screen (or turning it) while one shows
 * keeps the notice for when the screen is back; a newer notice takes its place. [action]: the snackbar's button, if any (it
 * then stays longer); pressed, the notice is consumed and [onAction] runs.
 */
@Composable
internal fun NoticeSnackbar(
    notice: SaveNotice?,
    snackbar: SnackbarHostState,
    text: (SaveNotice) -> String?,
    consume: (SaveNotice) -> Unit,
    action: (SaveNotice) -> String? = { null },
    onAction: () -> Unit = {},
) {
    LaunchedEffect(notice) {
        val shown = notice ?: return@LaunchedEffect
        val words = text(shown)
        val label = words?.let { action(shown) }
        val result = words?.let { snackbar.showSnackbar(it, actionLabel = label, duration = if (label != null) SnackbarDuration.Long else SnackbarDuration.Short) }
        consume(shown)
        if (result == SnackbarResult.ActionPerformed) onAction()
    }
}

/**
 * The words of a notice: a switch says when it rings or that it is off, a save when it is scheduled (seen from [here]), a
 * refused one 예약 실패, and one registered without the exact permission sends to 울림 준비 (`res.risk`). Null: nothing to
 * say (a delete).
 */
internal fun noticeText(context: Context, locale: Locale, notice: SaveNotice, now: Instant, here: ZoneId): String? = when (notice) {
    is SaveNotice.Failed -> context.getString(DesignR.string.app_toast_onFailed)
    is SaveNotice.Deleted -> null
    is SaveNotice.Saved -> {
        val next = notice.nextAt
        when {
            next == null -> context.getString(if (notice.switched) DesignR.string.toast_off else DesignR.string.res_snackOff)
            notice.limited -> context.getString(DesignR.string.res_risk)
            notice.switched -> context.getString(DesignR.string.toast_onIn, AlarmFormats.remaining(context, locale, Duration.between(now, next)))
            else -> {
                val local = next.atZone(here)
                val day = AlarmFormats.day(context, locale, local.toLocalDate(), now.atZone(here).toLocalDate())
                context.getString(DesignR.string.res_snack, context.getString(DesignR.string.app_when, day, AlarmFormats.time(context, locale, local.toLocalTime())))
            }
        }
    }
}

@Composable
internal fun TodayScreen(
    state: TodayUiState,
    snackbar: SnackbarHostState,
    readiness: Readiness?,
    onEdit: (String?) -> Unit,
    onSwitch: (String, Boolean) -> Unit,
    onReadiness: () -> Unit,
    modifier: Modifier = Modifier,
    onAccount: () -> Unit = {},
) {
    val newAlarm = stringResource(DesignR.string.edit_titleNew)
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (state is TodayUiState.Loaded && state.alarms.isNotEmpty()) {
                FloatingActionButton(onClick = { onEdit(null) }, modifier = Modifier.semantics { contentDescription = newAlarm }) {
                    Text("+", style = MaterialTheme.typography.headlineSmall)
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(DesignR.string.today_title), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                ReadinessEntry(readiness, onReadiness)
                AccountEntry(onAccount)
            }
            val issues = readiness?.issues.orEmpty()
            if (issues.isNotEmpty()) ReadinessStrip(issues, onReadiness)
            when (state) {
                TodayUiState.Loading -> Unit
                is TodayUiState.Loaded -> if (state.alarms.isEmpty()) Empty(onCreate = { onEdit(null) }) else AlarmList(state, onEdit, onSwitch)
            }
        }
    }
}

/** The head's 울림 준비 (the design's shield): always there; a screen reader hears whether something is to check. */
@Composable
private fun ReadinessEntry(readiness: Readiness?, onClick: () -> Unit) {
    val issues = readiness?.issues.orEmpty()
    val described = if (issues.isEmpty()) stringResource(DesignR.string.ready_a11yOk) else stringResource(DesignR.string.ready_a11yIssues, issues.size.toString())
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = described }) {
        Icon(
            painterResource(R.drawable.ic_readiness),
            contentDescription = null,
            tint = if (issues.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
        )
    }
}

/** The head's 계정 (R3-1). */
@Composable
private fun AccountEntry(onClick: () -> Unit) {
    val described = stringResource(DesignR.string.app_acct_title)
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = described }) {
        Icon(painterResource(R.drawable.ic_account), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Only while something is to check (사용자 결정 2026-11-29): how many, which, and that a tap fixes them. Once all are 정상 the
 * head's entry stays ([ReadinessEntry]).
 */
@Composable
private fun ReadinessStrip(issues: List<ReadyItem>, onClick: () -> Unit) {
    val names = issues.map { stringResource(it.label) }.joinToString(", ")
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(pluralStringResource(DesignR.plurals.ready_stripIssue, issues.size, issues.size.toString()), style = MaterialTheme.typography.titleSmall)
            Text("$names — ${stringResource(DesignR.string.ready_tapFix)}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** The check's name (`ready.*`). */
private val ReadyItem.label: Int get() = when (this) {
    ReadyItem.EXACT -> DesignR.string.ready_exact
    ReadyItem.NOTIFICATIONS -> DesignR.string.ready_notif
    ReadyItem.FULL_SCREEN -> DesignR.string.ready_fullscreen
    ReadyItem.VOLUME -> DesignR.string.ready_volume
    ReadyItem.BATTERY -> DesignR.string.ready_battery
}

@Composable
private fun Empty(onCreate: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(DesignR.string.empty_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(DesignR.string.empty_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = onCreate) { Text(stringResource(DesignR.string.empty_cta)) }
    }
}

@Composable
private fun AlarmList(state: TodayUiState.Loaded, onEdit: (String?) -> Unit, onSwitch: (String, Boolean) -> Unit) {
    val listLabel = stringResource(DesignR.string.today_list)
    LazyColumn(Modifier.fillMaxSize().semantics { contentDescription = listLabel }, contentPadding = PaddingValues(bottom = 96.dp)) {
        items(state.alarms, key = { it.id }) { row ->
            AlarmItem(row, state.now, onClick = { onEdit(row.id) }, onSwitch = { onSwitch(row.id, it) })
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
private fun AlarmItem(row: AlarmRow, now: Instant, onClick: () -> Unit, onSwitch: (Boolean) -> Unit) {
    val context = LocalContext.current
    val locale = AlarmFormats.locale()
    val here = ZoneId.systemDefault()
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).alpha(if (row.on) 1f else 0.55f)) {
            Text(AlarmFormats.time(row.time), style = MaterialTheme.typography.displaySmall)
            Text(row.title, style = MaterialTheme.typography.bodyLarge)
            Text(AlarmFormats.repeat(row.days), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (row.zone.normalized() != here.normalized()) {
                Text(stringResource(DesignR.string.app_today_tzZone, row.zone.id), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val next = row.nextAt
            Text(
                if (next != null) AlarmFormats.remaining(context, locale, Duration.between(now, next)) else stringResource(DesignR.string.badge_off),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.padding(start = 12.dp))
        Switch(checked = row.on, onCheckedChange = onSwitch)
    }
}

@Preview
@Composable
private fun TodayScreenPreview() {
    LarmuTheme {
        TodayScreen(
            TodayUiState.Loaded(Instant.EPOCH, listOf(AlarmRow("a", "Alarm", LocalTime.of(7, 0), emptySet(), ZoneId.of("Asia/Seoul"), true, Instant.EPOCH.plusSeconds(3600)))),
            remember { SnackbarHostState() },
            readiness = null,
            onEdit = {},
            onSwitch = { _, _ -> },
            onReadiness = {},
        )
    }
}
