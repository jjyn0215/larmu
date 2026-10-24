package app.larmu.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RadialGradientShader
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.larmu.ui.glass.glass
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.AccountSummary
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.a11y_back
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.LocalSky
import org.jetbrains.compose.resources.stringResource
import kotlin.math.hypot

/**
 * Round glass icon button (css `.icon-btn`): 48dp, ripple, named by [label]. [pip] adds the warning dot of the readiness
 * shield (the label then says how many things to check, colour is not the only signal).
 */
@Composable
fun GlassIconButton(
    icon: LarmuIcon,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    pip: Boolean = false,
    glass: Boolean = true,
    enabled: Boolean = true,
) {
    val c = LocalAppColors.current
    Box(
        modifier
            .size(Dimens.touch)
            .then(if (glass) Modifier.glass(Dimens.backdrop.button, CircleShape, shadow = null) else Modifier)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = null, onClick = onClick)
            .alpha(if (enabled) 1f else 0.4f)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, size = 22.dp)
        if (pip) {
            val sky = LocalSky.current.colors
            Box(
                Modifier.align(Alignment.TopEnd).offset((-9).dp, 9.dp).size(9.dp).drawBehind {
                    drawCircle(sky.value.s1, radius = size.minDimension / 2f + 2.dp.toPx())
                    drawCircle(c.warn)
                },
            )
        }
    }
}

/** Profile button (css `.avatar`): the account initial on the dawn gradient, or a person icon before sign-in. */
@Composable
fun Avatar(account: AccountSummary?, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    Box(
        modifier
            .size(Dimens.touch)
            .clip(CircleShape)
            .background(AvatarBrush)
            .border(1.dp, c.line, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        val ink = rememberColor(Color(0xFF1A1C3B))
        if (account == null) Icon(LarmuIcons.user, contentDescription = null, size = 22.dp, tint = ink)
        else AppText(account.initial, style = LocalAppTypography.current.body.copy(fontWeight = FontWeight.Bold), color = ink)
    }
}

/** css `radial-gradient(circle at 32% 28%, #FFE9D6, #F4B7A0 55%, #B99BEB)` to the farthest corner. */
private val AvatarBrush = object : ShaderBrush() {
    override fun createShader(size: Size): Shader {
        val center = Offset(size.width * 0.32f, size.height * 0.28f)
        val radius = hypot(size.width - center.x, size.height - center.y)
        return RadialGradientShader(center, radius, listOf(Color(0xFFFFE9D6), Color(0xFFF4B7A0), Color(0xFFB99BEB)), listOf(0f, 0.55f, 1f))
    }
}

/**
 * Tab header (css `.apphead`): kicker + large title (start aligned, a heading, at most 52dp tall type like
 * `min(--fs-title-l, 52px)`), actions at the end, bottom-aligned. At large font sizes the title wraps.
 */
@Composable
fun AppHead(kicker: String, title: String, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
    val type = LocalAppTypography.current
    val density = LocalDensity.current
    val titleSize = with(density) { if (type.titleL.fontSize.toDp() > 52.dp) 52.dp.toSp() else type.titleL.fontSize }
    Row(
        modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 12.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(Modifier.weight(1f)) {
            AppText(kicker, style = type.caption.copy(letterSpacing = 0.04.em), color = LocalLiveColors.current.ink2)
            AppText(title, Modifier.padding(top = 4.dp).semantics { heading() }, style = type.titleL.copy(fontSize = titleSize, lineHeight = 1.1.em, letterSpacing = (-0.025).em))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/**
 * M3 small top app bar (ANDROID-CONVENTIONS 2, css `.subbar`): ← (auto-mirrored) or another start icon ([navIcon], e.g.
 * the editor's ✕), start-aligned title, actions; it sits under the status bar on a fade of the sky's top colour so content
 * can scroll beneath it.
 */
@Composable
fun SubBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    navIcon: LarmuIcon = LarmuIcons.back,
    navLabel: String = stringResource(Res.string.a11y_back),
    actions: @Composable RowScope.() -> Unit = {},
) {
    val sky = LocalSky.current.colors
    Row(
        modifier
            .fillMaxWidth()
            .drawBehind {
                val s1 = sky.value.s1
                drawRect(Brush.verticalGradient(0f to s1, 0.78f to s1, 1f to s1.copy(alpha = 0f)))
            }
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconButton(navIcon, navLabel, onBack, glass = false)
        AppText(
            title,
            Modifier.weight(1f).padding(start = 4.dp).semantics { heading() },
            style = LocalAppTypography.current.titleS.copy(fontWeight = FontWeight(650), lineHeight = 1.25.em),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}
