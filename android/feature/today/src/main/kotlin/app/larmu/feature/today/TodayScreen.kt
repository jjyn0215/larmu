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
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.larmu.core.alarm.SaveNotice
import app.larmu.core.designsystem.format.AlarmFormats
import app.larmu.core.designsystem.theme.LarmuTheme
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import app.larmu.core.designsystem.R as DesignR

@Composable
internal fun TodayScreen(onEdit: (String?) -> Unit, viewModel: TodayViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val locale = AlarmFormats.locale()
    NoticeSnackbar(notice, snackbar, text = { noticeText(context, locale, it, Instant.now(), ZoneId.systemDefault()) }, consume = viewModel::consume)
    TodayScreen(state, snackbar, onEdit = onEdit, onSwitch = viewModel::setEnabled)
}

/**
 * Shows [notice] in [snackbar] and consumes it only once the snackbar has gone. The notice is the effect's key: consuming it
 * first would turn the key to null and cancel the snackbar as it starts. Leaving the screen (or turning it) while one shows
 * keeps the notice for when the screen is back; a newer notice takes its place.
 */
@Composable
internal fun NoticeSnackbar(notice: SaveNotice?, snackbar: SnackbarHostState, text: (SaveNotice) -> String?, consume: (SaveNotice) -> Unit) {
    LaunchedEffect(notice) {
        val shown = notice ?: return@LaunchedEffect
        text(shown)?.let { snackbar.showSnackbar(it) }
        consume(shown)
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
    onEdit: (String?) -> Unit,
    onSwitch: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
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
            Text(
                stringResource(DesignR.string.today_title),
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            )
            when (state) {
                TodayUiState.Loading -> Unit
                is TodayUiState.Loaded -> if (state.alarms.isEmpty()) Empty(onCreate = { onEdit(null) }) else AlarmList(state, onEdit, onSwitch)
            }
        }
    }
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
            onEdit = {},
            onSwitch = { _, _ -> },
        )
    }
}
