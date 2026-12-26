/*
 * Donnify (C) 2026
 * Licensed under GPL-3.0
 */

package com.metrolist.shared.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.shared.ui.icons.MetrolistIcons

/** True inside settings, so shared widgets (switch, top bar, row shapes) draw the iOS way. */
val LocalIosSettingsStyle = staticCompositionLocalOf { false }

private val IosBlue = Color(0xFF0A84FF)
private val IosCard = Color(0xFF1C1C1E)
private val IosCardPressed = Color(0xFF2C2C2E)
private val IosGray = Color(0xFF98989F)
private val IosSeparator = Color(0xFF38383A)

// Fixed on purpose: settings ignore the app theme, accent colour and font.
private val IosColors =
    darkColorScheme(
        primary = IosBlue,
        onPrimary = Color.White,
        primaryContainer = Color(0xFF10365C),
        onPrimaryContainer = Color.White,
        secondary = IosBlue,
        onSecondary = Color.White,
        secondaryContainer = IosCardPressed,
        onSecondaryContainer = Color.White,
        tertiary = IosBlue,
        background = Color.Black,
        onBackground = Color.White,
        surface = Color.Black,
        onSurface = Color.White,
        surfaceVariant = IosCardPressed,
        onSurfaceVariant = IosGray,
        surfaceTint = Color.Transparent,
        surfaceContainerLowest = Color.Black,
        surfaceContainerLow = Color.Black,
        surfaceContainer = IosCard,
        surfaceContainerHigh = IosCard,
        surfaceContainerHighest = IosCardPressed,
        outline = Color(0xFF5A5A5F),
        outlineVariant = IosSeparator,
        error = Color(0xFFFF453A),
    )

private val IosTypography =
    Typography().run {
        fun TextStyle.ios(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
            copy(fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = 0.sp)
        copy(
            displaySmall = displaySmall.ios(34, 41, FontWeight.Bold),
            titleLarge = titleLarge.ios(17, 22, FontWeight.SemiBold),
            titleMedium = titleMedium.ios(17, 22),
            titleSmall = titleSmall.ios(13, 18),
            bodyLarge = bodyLarge.ios(17, 22),
            bodyMedium = bodyMedium.ios(15, 20),
            bodySmall = bodySmall.ios(13, 18),
            labelLarge = labelLarge.ios(17, 22),
        )
    }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun IosSettingsTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalIosSettingsStyle provides true) {
        MaterialExpressiveTheme(colorScheme = IosColors, typography = IosTypography, content = content)
    }
}

/** Inset-grouped corners: only the ends of a group are rounded. */
fun iosGroupShape(first: Boolean, last: Boolean): RoundedCornerShape {
    val top = if (first) 12.dp else 0.dp
    val bottom = if (last) 12.dp else 0.dp
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

fun Modifier.iosSeparator(show: Boolean, inset: Dp = 16.dp): Modifier =
    if (!show) {
        this
    } else {
        drawWithContent {
            drawContent()
            val height = 0.5.dp.toPx()
            val x = if (layoutDirection == LayoutDirection.Rtl) 0f else inset.toPx()
            drawRect(IosSeparator, Offset(x, size.height - height), Size(size.width - inset.toPx(), height))
        }
    }

@Composable
fun settingsBackIcon(): ImageVector =
    when {
        !LocalIosSettingsStyle.current -> MetrolistIcons.AutoMirrored.Filled.ArrowBack
        LocalLayoutDirection.current == LayoutDirection.Rtl -> MetrolistIcons.Outlined.ChevronRight
        else -> MetrolistIcons.Filled.ChevronLeft
    }

@Composable
internal fun IosIconTile(color: Color, content: @Composable () -> Unit) {
    Box(
        Modifier.size(29.dp).background(color, RoundedCornerShape(7.dp)),
        contentAlignment = Alignment.Center,
    ) { content() }
}

internal fun iosTileColor(page: SettingsPageId): Color =
    when (page) {
        SettingsPageId.PLAYER, SettingsPageId.LYRICS -> Color(0xFFFF375F)
        SettingsPageId.PLAYBACK_PLUS, SettingsPageId.EQUALIZER -> Color(0xFFFF9F0A)
        SettingsPageId.APPEARANCE, SettingsPageId.CONTENT -> IosBlue
        SettingsPageId.GLASS_CUSTOM -> Color(0xFF5E5CE6)
        SettingsPageId.PERFORMANCE, SettingsPageId.UPDATES -> Color(0xFF30D158)
        SettingsPageId.PRIVACY -> Color(0xFF0A60D0)
        SettingsPageId.INTEGRATIONS, SettingsPageId.LISTEN_TOGETHER -> Color(0xFFBF5AF2)
        else -> Color(0xFF8E8E93)
    }
