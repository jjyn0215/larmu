package app.larmu.ui.theme

import androidx.compose.ui.unit.dp
import app.larmu.ui.contract.LarmuTokens

/** Spacing, corner, touch and component sizes (design/final 간격·모서리·그림자·크기), CSS px = dp. */
object Dimens {
    val sp1 = LarmuTokens.Spacing.sp1
    val sp2 = LarmuTokens.Spacing.sp2
    val sp3 = LarmuTokens.Spacing.sp3
    val sp4 = LarmuTokens.Spacing.sp4
    val sp5 = LarmuTokens.Spacing.sp5
    val sp6 = LarmuTokens.Spacing.sp6
    val sp7 = LarmuTokens.Spacing.sp7
    val sp8 = LarmuTokens.Spacing.sp8

    /** Screen side gutter. */
    val gutter = LarmuTokens.Spacing.gutter
    val section = 28.dp
    val sectionSmall = 14.dp

    /** Minimum touch target on every control (PRD 4 접근성). */
    val touch = LarmuTokens.Size.touch

    val radiusField = LarmuTokens.Radius.rField
    val radiusCard = LarmuTokens.Radius.rCard
    val radiusGroup = LarmuTokens.Radius.rGroup
    val radiusSheet = LarmuTokens.Radius.rSheet
    val radiusDialog = LarmuTokens.Radius.rDialog
    val radiusSnackbar = 16.dp
    val radiusRingButton = 40.dp

    /** Switch: 52×32 track, knob 18 → 24 when on, 56×48 touch (M3 Switch shape). */
    val switchTouchWidth = 56.dp
    val switchTrackWidth = 52.dp
    val switchTrackHeight = 32.dp
    val switchKnob = 18.dp
    val switchKnobOn = 24.dp

    /** Sheet drag handle: 36×4 bar inside a 48dp tall button; dragging 96dp down (or flinging) closes the sheet. */
    val handleWidth = 36.dp
    val handleHeight = 4.dp
    val sheetCloseDistance = 96.dp

    val dialogMaxWidth = 340.dp
    val ringButton = 76.dp
    val ringButtonLarge = 100.dp

    /** Backdrop roles: blur radius and saturation per glass surface (tokens.json backdrop, checked against the design CSS). */
    val backdrop = LarmuTokens.Backdrop
}
