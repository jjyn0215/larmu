package app.larmu.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.larmu.shared.domain.AlarmSound
import app.larmu.ui.components.LarmuBottomSheet
import app.larmu.ui.components.SheetTitle
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.glass.glass
import app.larmu.ui.platform.DevicePick
import app.larmu.ui.platform.DeviceSoundChoice
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.tone_blackbird
import app.larmu.ui.resources.tone_dawn_birds
import app.larmu.ui.resources.tone_default
import app.larmu.ui.resources.tone_deviceFallback
import app.larmu.ui.resources.tone_deviceMissing
import app.larmu.ui.resources.tone_deviceSection
import app.larmu.ui.resources.tone_deviceUnusable
import app.larmu.ui.resources.tone_electronic_alarm
import app.larmu.ui.resources.tone_newer
import app.larmu.ui.resources.tone_pendulum_clock
import app.larmu.ui.resources.tone_pickDevice
import app.larmu.ui.resources.tone_steel_drum
import app.larmu.ui.resources.tone_system
import app.larmu.ui.resources.tone_systemElsewhere
import app.larmu.ui.resources.tone_title
import app.larmu.ui.resources.tone_wind_chimes
import app.larmu.ui.resources.tone_wind_up_clock
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.together.ListRow
import app.larmu.ui.together.RadioList
import app.larmu.ui.together.RadioOption
import app.larmu.ui.together.SectionTitle
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The name of a sound id in the app's language; an id from a newer version has none here. */
internal fun soundNameRes(id: String): StringResource = when (id) {
    AlarmSound.SYSTEM_DEFAULT -> Res.string.tone_system
    "larmu_wind_chimes" -> Res.string.tone_wind_chimes
    "larmu_pendulum_clock" -> Res.string.tone_pendulum_clock
    "larmu_wind_up_clock" -> Res.string.tone_wind_up_clock
    "larmu_electronic_alarm" -> Res.string.tone_electronic_alarm
    "larmu_dawn_birds" -> Res.string.tone_dawn_birds
    "larmu_blackbird" -> Res.string.tone_blackbird
    "larmu_steel_drum" -> Res.string.tone_steel_drum
    else -> Res.string.tone_newer
}

/** 알람음 row of 울리는 방식: what this alarm rings with, opening [SoundSheet]. */
@Composable
internal fun SoundRow(draft: Draft, onClick: () -> Unit) {
    val device = draft.deviceSound
    val name = device?.title ?: stringResource(soundNameRes(draft.sound))
    val sub = if (device?.missing == true) stringResource(Res.string.tone_deviceMissing) else name
    val shape = RoundedCornerShape(Dimens.radiusCard)
    Column(Modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape).clip(shape)) {
        ListRow(stringResource(Res.string.tone_title), sub, onClick = onClick)
    }
}

/**
 * 알람음 sheet (docs/sound-plan.md 6): the phone's own alarm sound, the bundled sounds (the default marked), and — where the system
 * picker is — a sound of this phone's own for this alarm only. Choosing plays a short preview at the alarm volume; closing stops
 * it. Choosing a listed sound drops this phone's own one; picking one keeps the listed choice for the other devices.
 */
@Composable
internal fun SoundSheet(
    visible: Boolean,
    sound: String,
    device: DeviceSoundChoice?,
    onChange: (sound: String, device: DeviceSoundChoice?) -> Unit,
    onClose: () -> Unit,
) {
    val sounds = LocalPlatformPorts.current.sounds
    val title = stringResource(Res.string.tone_title)
    val scope = rememberCoroutineScope()
    var unusable by rememberSaveable(visible) { mutableStateOf(false) }
    DisposableEffect(visible) { onDispose { sounds.stopPreview() } }
    LarmuBottomSheet(visible, { sounds.stopPreview(); onClose() }, title) {
        SheetTitle(title)
        val elsewhere = stringResource(Res.string.tone_systemElsewhere)
        val default = stringResource(Res.string.tone_default)
        val options = buildList {
            add(RadioOption(AlarmSound.SYSTEM_DEFAULT, stringResource(Res.string.tone_system), if (sounds.hasSystemAlarmSound) null else elsewhere))
            AlarmSound.BUNDLED.forEach { id -> add(RadioOption(id, stringResource(soundNameRes(id)), if (id == AlarmSound.DEFAULT) default else null)) }
            if (device != null) {
                val sub = if (device.missing) stringResource(Res.string.tone_deviceMissing)
                    else LarmuText.tone_otherDevices(name = stringResource(soundNameRes(sound))).resolve()
                add(RadioOption(DEVICE, device.title ?: stringResource(Res.string.tone_pickDevice), sub))
            }
        }
        RadioList(options, if (device != null) DEVICE else sound, { id ->
            unusable = false
            if (id == DEVICE) device?.let { sounds.previewDevice(it.uri) }
            else { onChange(id, null); sounds.preview(id) }
        })
        if (sounds.canPickDeviceSound) {
            SectionTitle(stringResource(Res.string.tone_deviceSection), modifier = Modifier.padding(top = Dimens.section))
            val shape = RoundedCornerShape(Dimens.radiusCard)
            Column(Modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape).clip(shape)) {
                ListRow(stringResource(Res.string.tone_pickDevice), if (unusable) stringResource(Res.string.tone_deviceUnusable) else null, onClick = {
                    sounds.stopPreview()
                    scope.launch {
                        when (val pick = sounds.pickDeviceSound(device?.uri)) {
                            is DevicePick.Picked -> { unusable = false; onChange(sound, pick.choice); sounds.previewDevice(pick.choice.uri) }
                            DevicePick.Unusable -> unusable = true
                            null -> Unit
                        }
                    }
                })
            }
            AppText(stringResource(Res.string.tone_deviceFallback), Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp),
                style = LocalAppTypography.current.caption.copy(fontWeight = FontWeight(400)), color = LocalLiveColors.current.ink2)
        }
    }
}

private const val DEVICE = "device"
