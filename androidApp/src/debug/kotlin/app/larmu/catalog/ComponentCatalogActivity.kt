package app.larmu.catalog

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.larmu.ui.components.ApplyStatus
import app.larmu.ui.components.ApplyStatusIcon
import app.larmu.ui.components.ApplyStatusLine
import app.larmu.ui.components.BadgeTone
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.DialogAction
import app.larmu.ui.components.DialogText
import app.larmu.ui.components.LarmuBadge
import app.larmu.ui.components.LarmuBottomSheet
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.LarmuDialog
import app.larmu.ui.components.LarmuRoot
import app.larmu.ui.components.LarmuSegmented
import app.larmu.ui.components.LarmuSnackbarHost
import app.larmu.ui.components.LarmuSnackbarState
import app.larmu.ui.components.LarmuSwitch
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.contract.LarmuTokens
import app.larmu.ui.glass.glass
import app.larmu.ui.platform.AndroidBackPort
import app.larmu.ui.platform.AndroidGlassCapability
import app.larmu.ui.platform.AndroidSharePort
import app.larmu.ui.platform.AppPermission
import app.larmu.ui.platform.AuthPort
import app.larmu.ui.platform.AuthResult
import app.larmu.ui.platform.EnginePort
import app.larmu.ui.platform.FileSavePort
import app.larmu.ui.platform.GlassCapability
import app.larmu.ui.platform.HapticKind
import app.larmu.ui.platform.Haptics
import app.larmu.ui.platform.LocaleFormat
import app.larmu.ui.platform.PermissionPort
import app.larmu.ui.platform.PlatformPorts
import app.larmu.ui.platform.ProvidePlatformPorts
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.SystemBarsFollowSky
import app.larmu.ui.platform.enableLarmuEdgeToEdge
import app.larmu.ui.platform.rememberAndroidGlassCapability
import app.larmu.ui.platform.rememberSystemReduceMotion
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LarmuTheme
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.SkyStage
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.theme.isLight
import kotlinx.coroutines.launch
import kotlinx.datetime.DayOfWeek

/**
 * Debug-only component catalog (m4-m5-plan P5): every shared component on the real sky, with the stage, theme, reduced
 * motion and the solid-glass fallback switchable, so blur (API 31+) and predictive back can be checked on a device.
 * Labels are developer text (English, not contract strings: `Res` stays internal to :shared:ui, whose screens own the
 * contract strings); the formatted samples and every component's own text (status, sheet handle) come from the contract.
 */
class ComponentCatalogActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableLarmuEdgeToEdge()
        setContent { Catalog(this) }
    }
}

/** Real glass and back; the rest does nothing (the catalog schedules and rings nothing). */
private class CatalogPorts(activity: ComponentActivity, glass: GlassCapability) : PlatformPorts {
    override val engine = object : EnginePort {
        override fun requestReschedule() = Unit
        override fun startTestRing(withSound: Boolean) = Unit
        override fun readinessIssues(): Set<ReadinessIssue> = emptySet()
    }
    override val permissions = object : PermissionPort {
        override fun isGranted(permission: AppPermission) = true
        override fun request(permission: AppPermission, onResult: (granted: Boolean) -> Unit) = onResult(true)
    }
    override val auth = object : AuthPort {
        override suspend fun signInWithGoogle(): AuthResult = AuthResult.Cancelled
    }
    override val share = AndroidSharePort(activity)
    override val files = object : FileSavePort {
        override suspend fun save(suggestedName: String, mimeType: String, bytes: ByteArray) = false
    }
    override val back = AndroidBackPort()
    override val glass = glass
    override val haptics = object : Haptics {
        override fun perform(kind: HapticKind) = Unit
    }
    override val localeFormat = object : LocaleFormat {
        override fun is24Hour() = true
        override fun firstDayOfWeek() = DayOfWeek.SUNDAY
    }
}

/** The device capability, or solid glass when the catalog forces the fallback. */
private class SwitchableGlass(private val real: AndroidGlassCapability, private val solid: Boolean) : GlassCapability {
    override fun blurAvailable() = !solid && real.blurAvailable()
    override fun backdropEffect(blurRadiusPx: Float, saturation: Float) = real.backdropEffect(blurRadiusPx, saturation)
}

@Composable
private fun Catalog(activity: ComponentActivity) {
    var stage by remember { mutableStateOf(SkyStage.DAWN) }
    var mode by remember { mutableStateOf(ThemeMode.FOLLOW_SKY) }
    val systemReduce = rememberSystemReduceMotion()
    var reduce by remember { mutableStateOf(systemReduce) }
    LaunchedEffect(systemReduce) { reduce = systemReduce }
    var solid by remember { mutableStateOf(false) }
    val real = rememberAndroidGlassCapability()
    val ports = remember(real, solid) { CatalogPorts(activity, SwitchableGlass(real, solid)) }
    ProvidePlatformPorts(ports) {
        LarmuTheme(stage, mode, reduce) {
            SystemBarsFollowSky(activity, LocalAppColors.current.isLight)
            val snackbar = remember { LarmuSnackbarState() }
            var dialog by remember { mutableStateOf(false) }
            var sheet by remember { mutableStateOf(false) }
            LarmuRoot {
                CatalogContent(
                    stage = stage, onStage = { stage = it }, mode = mode, onMode = { mode = it },
                    reduce = reduce, onReduce = { reduce = it }, solid = solid, onSolid = { solid = it },
                    blurOnDevice = real.blurAvailable(), snackbar = snackbar, openDialog = { dialog = true }, openSheet = { sheet = true },
                )
                LarmuSnackbarHost(snackbar)
                LarmuDialog(
                    dialog, { dialog = false }, title = "Delete this alarm?",
                    confirm = DialogAction("Delete", { dialog = false }, destructive = true),
                    dismiss = DialogAction("Cancel", { dialog = false }),
                    text = { DialogText("Dialog: start-aligned title, end-aligned text actions, scrim, back closes.") },
                )
                LarmuBottomSheet(sheet, { sheet = false }, title = "Sheet") {
                    AppText("Sheet", style = LocalAppTypography.current.titleM, modifier = Modifier.padding(top = 6.dp, bottom = 8.dp))
                    DialogText("Drag the handle down, tap it, tap the scrim or use system back.")
                    LarmuButton("OK", { sheet = false }, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CatalogContent(
    stage: SkyStage, onStage: (SkyStage) -> Unit, mode: ThemeMode, onMode: (ThemeMode) -> Unit,
    reduce: Boolean, onReduce: (Boolean) -> Unit, solid: Boolean, onSolid: (Boolean) -> Unit,
    blurOnDevice: Boolean, snackbar: LarmuSnackbarState, openDialog: () -> Unit, openSheet: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val type = LocalAppTypography.current
    var on by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf(ApplyStatus.QUEUED) }
    val undo = "Undo"
    val saved = LarmuText.res_snack(`when` = "07:30").resolve()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.safeDrawing).padding(Dimens.gutter),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        AppText("Component catalog (debug)", Modifier.semantics { heading() }, style = type.titleL)
        AppText("API ${Build.VERSION.SDK_INT} · device blur ${if (blurOnDevice) "on" else "off (solid)"}", style = type.caption, color = LocalLiveColors.current.ink2)
        Section("Sky")
        LarmuSegmented(SkyStage.order.map { it.name.lowercase() }, SkyStage.order.indexOf(stage), { onStage(SkyStage.order[it]) })
        LarmuSegmented(listOf("follow sky", "always dark"), mode.ordinal, { onMode(ThemeMode.entries[it]) })
        Toggle("Reduced motion", reduce, onReduce)
        Toggle("Force solid glass", solid, onSolid)
        Section("Glass roles")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((name, style) in listOf("glass" to LarmuTokens.Backdrop.glass, "button" to LarmuTokens.Backdrop.button, "chip" to LarmuTokens.Backdrop.chip,
                "tabbar" to LarmuTokens.Backdrop.tabbar, "sheet" to LarmuTokens.Backdrop.sheet, "snackbar" to LarmuTokens.Backdrop.snackbar)) {
                Box(Modifier.glass(style, RoundedCornerShape(Dimens.radiusCard)).padding(16.dp)) {
                    AppText("$name ${style.blur.value.toInt()}·${(style.saturation * 100).toInt()}%", style = type.label)
                }
            }
        }
        Section("Buttons · ripple")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LarmuButton("Save", {})
            LarmuButton("Cancel", {}, kind = ButtonKind.GLASS)
            LarmuButton(undo, {}, kind = ButtonKind.TEXT)
            LarmuButton("Danger", {}, kind = ButtonKind.DANGER)
            LarmuButton("Delete account", {}, kind = ButtonKind.DANGER_SOLID)
            LarmuButton("Disabled", {}, enabled = false)
        }
        Section("Switch · segment")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            LarmuSwitch(on, { on = it }, contentDescription = "Switch")
            LarmuSwitch(!on, null)
            LarmuSwitch(true, {}, enabled = false, contentDescription = "Disabled switch")
        }
        Section("Badges")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LarmuBadge(LarmuText.badge_groupOf(name = "Morning run").resolve(), tone = BadgeTone.GROUP)
            LarmuBadge("Personal")
            LarmuBadge("Off", tone = BadgeTone.OFF)
            LarmuBadge("Waiting to sync", tone = BadgeTone.WARN)
            LarmuBadge("Remote unconfirmed", tone = BadgeTone.DANGER)
            LarmuBadge(LarmuText.badge_snoozing(time = "07:40").resolve(), tone = BadgeTone.INK)
            LarmuBadge("Test", tone = BadgeTone.OK)
        }
        Section("Apply status")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) { ApplyStatus.entries.forEach { ApplyStatusIcon(it, size = 28.dp) } }
        ApplyStatus.entries.forEach { ApplyStatusLine(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ApplyStatusIcon(status, size = 36.dp)
            LarmuButton("Next state", { status = ApplyStatus.entries[(status.ordinal + 1) % ApplyStatus.entries.size] }, kind = ButtonKind.GLASS)
        }
        Section("Snackbar · dialog · sheet")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LarmuButton("Snackbar", { scope.launch { snackbar.show(saved) } }, kind = ButtonKind.GLASS)
            LarmuButton("Snackbar + undo", { scope.launch { snackbar.show(saved, undo) } }, kind = ButtonKind.GLASS)
            LarmuButton("Dialog", openDialog, kind = ButtonKind.GLASS)
            LarmuButton("Sheet", openSheet, kind = ButtonKind.GLASS)
        }
        Box(Modifier.padding(bottom = 120.dp))
    }
}

@Composable
private fun Section(title: String) {
    AppText(title, Modifier.padding(top = 14.dp).semantics { heading() }, style = LocalAppTypography.current.titleS)
}

@Composable
private fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AppText(label, Modifier.weight(1f))
        LarmuSwitch(value, onChange, contentDescription = label)
    }
}
