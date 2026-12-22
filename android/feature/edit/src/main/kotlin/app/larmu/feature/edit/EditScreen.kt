package app.larmu.feature.edit

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.larmu.core.data.AlarmDraft
import app.larmu.core.data.RingMode
import app.larmu.core.designsystem.format.AlarmFormats
import app.larmu.core.logic.AlarmRules
import app.larmu.core.logic.sound.AlarmSounds
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import app.larmu.core.designsystem.R as DesignR

@Composable
internal fun EditScreen(onDone: () -> Unit, viewModel: EditViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(state) { if (state == EditUiState.Done) onDone() }
    val defaultTitle = stringResource(DesignR.string.alarm_default)
    when (val s = state) {
        is EditUiState.Editing -> EditScreen(
            editing = s,
            nextRing = viewModel.nextRing(s),
            onChange = viewModel::edit,
            onSave = { viewModel.save(defaultTitle) },
            onDelete = viewModel::delete,
            onCancel = onDone,
        )
        EditUiState.Loading, EditUiState.Done -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun EditScreen(
    editing: EditUiState.Editing,
    nextRing: Instant?,
    onChange: ((EditForm) -> EditForm) -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    val form = editing.form
    val context = LocalContext.current
    val locale = AlarmFormats.locale()
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(if (editing.alarmId == null) DesignR.string.edit_titleNew else DesignR.string.edit_title)) },
                navigationIcon = { TextButton(onClick = onCancel) { Text(stringResource(DesignR.string.common_cancel)) } },
                actions = { TextButton(onClick = onSave, enabled = !editing.busy) { Text(stringResource(DesignR.string.common_save)) } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (editing.failed) Text(stringResource(DesignR.string.app_editor_saveFailed), color = MaterialTheme.colorScheme.error)

            // The picker's state is made once per loaded revision (a conflict reload shows the latest).
            key(editing.alarmId, editing.revision) {
                val picker = rememberTimePickerState(form.time.hour, form.time.minute, is24Hour = DateFormat.is24HourFormat(context))
                LaunchedEffect(picker.hour, picker.minute) { onChange { it.copy(time = LocalTime.of(picker.hour, picker.minute)) } }
                Section(stringResource(DesignR.string.edit_ringAt)) {
                    TimePicker(state = picker, modifier = Modifier.align(Alignment.CenterHorizontally))
                }
            }
            Text(
                if (nextRing == null) stringResource(DesignR.string.badge_off)
                else stringResource(DesignR.string.edit_ringsIn, AlarmFormats.remaining(context, locale, Duration.between(Instant.now(), nextRing))),
                style = MaterialTheme.typography.titleMedium,
            )

            OutlinedTextField(
                value = form.title,
                onValueChange = { text -> if (text.codePointCount(0, text.length) <= AlarmDraft.MAX_TITLE) onChange { it.copy(title = text) } },
                label = { Text(stringResource(DesignR.string.edit_name)) },
                placeholder = { Text(stringResource(DesignR.string.edit_namePh)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )

            Section(stringResource(DesignR.string.edit_repeat)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AlarmFormats.weekOrder(locale).forEach { day ->
                        FilterChip(
                            selected = day in form.days,
                            onClick = { onChange { it.copy(days = if (day in it.days) it.days - day else it.days + day) } },
                            label = { Text(AlarmFormats.dayName(day, locale)) },
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QUICK_PICKS.forEach { (label, days) ->
                        FilterChip(selected = form.days == days, onClick = { onChange { it.copy(days = days) } }, label = { Text(stringResource(label)) })
                    }
                }
            }

            Section(stringResource(DesignR.string.edit_snoozeGap)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    AlarmRules.ALARM_SNOOZE_MINUTES.forEachIndexed { i, minutes ->
                        SegmentedButton(
                            selected = form.snoozeMinutes == minutes,
                            onClick = { onChange { it.copy(snoozeMinutes = minutes) } },
                            shape = SegmentedButtonDefaults.itemShape(i, AlarmRules.ALARM_SNOOZE_MINUTES.size),
                        ) { Text(AlarmFormats.minutes(context, locale, minutes)) }
                    }
                }
                Text(stringResource(DesignR.string.edit_snoozeRule), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Section(stringResource(DesignR.string.edit_how)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    RING_MODES.forEachIndexed { i, (mode, label) ->
                        SegmentedButton(
                            selected = form.ringMode == mode,
                            onClick = { onChange { it.copy(ringMode = mode) } },
                            shape = SegmentedButtonDefaults.itemShape(i, RING_MODES.size),
                        ) { Text(stringResource(label)) }
                    }
                }
            }

            if (form.ringMode != RingMode.VIBRATE_ONLY) {
                Section(stringResource(DesignR.string.tone_title)) {
                    Column(Modifier.selectableGroup()) {
                        SOUNDS.forEach { id ->
                            Row(
                                Modifier.fillMaxWidth().selectable(selected = form.soundId == id, onClick = { onChange { it.copy(soundId = id) } }, role = Role.RadioButton)
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = form.soundId == id, onClick = null)
                                Text(stringResource(soundLabel(id)), modifier = Modifier.padding(start = 12.dp))
                            }
                        }
                    }
                }
            }

            Section(stringResource(DesignR.string.edit_tz)) {
                Text(editing.zone.id, style = MaterialTheme.typography.bodyLarge)
                if (editing.zone.normalized() != ZoneId.systemDefault().normalized()) {
                    Text(stringResource(DesignR.string.app_today_tzZone, editing.zone.id), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            if (editing.alarmId != null) {
                TextButton(onClick = onDelete, enabled = !editing.busy) {
                    Text(stringResource(DesignR.string.edit_delete), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

private val WEEKDAYS = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)

private val QUICK_PICKS: List<Pair<Int, Set<DayOfWeek>>> = listOf(
    DesignR.string.days_every to DayOfWeek.entries.toSet(),
    DesignR.string.days_weekdays to WEEKDAYS,
    DesignR.string.days_weekend to setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
    DesignR.string.days_once to emptySet(),
)

private val RING_MODES: List<Pair<RingMode, Int>> = listOf(
    RingMode.SOUND to DesignR.string.sound_both,
    RingMode.SOUND_ONLY to DesignR.string.sound_sound,
    RingMode.VIBRATE_ONLY to DesignR.string.sound_vibrate,
)

/** The picker's list (ADR 0017): the bundled sounds in their order, then the phone's alarm sound. */
private val SOUNDS: List<String> = AlarmSounds.BUNDLED + AlarmSounds.SYSTEM_DEFAULT

private fun soundLabel(id: String): Int = when (id) {
    "larmu_wind_chimes" -> DesignR.string.tone_wind_chimes
    "larmu_pendulum_clock" -> DesignR.string.tone_pendulum_clock
    "larmu_wind_up_clock" -> DesignR.string.tone_wind_up_clock
    "larmu_electronic_alarm" -> DesignR.string.tone_electronic_alarm
    "larmu_dawn_birds" -> DesignR.string.tone_dawn_birds
    "larmu_blackbird" -> DesignR.string.tone_blackbird
    "larmu_steel_drum" -> DesignR.string.tone_steel_drum
    AlarmSounds.SYSTEM_DEFAULT -> DesignR.string.tone_system
    else -> DesignR.string.tone_newer
}
