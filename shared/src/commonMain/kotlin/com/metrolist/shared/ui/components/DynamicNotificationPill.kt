package com.metrolist.shared.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.metrolist.shared.ui.theme.LiquidGlassBackdropLayer
import com.metrolist.shared.ui.theme.LiquidGlassTokens
import com.metrolist.shared.ui.theme.LiquidGlassVariant
import com.metrolist.shared.ui.theme.LocalLiquidGlassConfig
import com.metrolist.shared.ui.theme.liquidGlassRim

@Composable
fun DynamicNotificationPill(
    snackbarData: SnackbarData,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val darkBackdrop = LiquidGlassTokens.isDark(scheme)
    val glassConfig = LocalLiquidGlassConfig.current
    val useGlass = glassConfig.enabled && glassConfig.scopeNavMiniPlayer
    val shape = RoundedCornerShape(24.dp)
    if (useGlass) {
        Box(
            modifier =
                modifier
                    .padding(horizontal = 16.dp)
                    .widthIn(min = 120.dp, max = 400.dp)
                    .wrapContentWidth()
                    .liquidGlassRim(
                        shape = shape,
                        darkBackdrop = darkBackdrop,
                        variant = LiquidGlassVariant.REGULAR,
                        accentTint = scheme.primary,
                        borderWidth = 0.85.dp,
                        intensity = (glassConfig.specularIntensity * 1.1f).coerceIn(0.2f, 1.3f),
                        drawInnerSheen = false,
                        drawOuterContrastHairline = true,
                    ),
        ) {
            LiquidGlassBackdropLayer(
                shape = shape,
                cornerRadius = 24.dp,
                darkBackdrop = darkBackdrop,
                tintColor = scheme.primary,
                scopeEnabled = glassConfig.scopeNavMiniPlayer,
                opacityOverride = (glassConfig.opacity * 1.15f).coerceIn(0.45f, 0.88f),
                modifier = Modifier.matchParentSize(),
            )
            Snackbar(
                snackbarData = snackbarData,
                actionOnNewLine = true,
                shape = shape,
                containerColor = Color.Transparent,
                contentColor = scheme.onSurface,
                actionColor = scheme.primary,
            )
        }
    } else {
        Snackbar(
            snackbarData = snackbarData,
            modifier =
                modifier
                    .padding(horizontal = 16.dp)
                    .widthIn(min = 120.dp, max = 400.dp)
                    .wrapContentWidth(),
            actionOnNewLine = true,
            shape = shape,
            containerColor = scheme.inverseSurface,
            contentColor = scheme.inverseOnSurface,
            actionColor = scheme.inversePrimary,
        )
    }
}
