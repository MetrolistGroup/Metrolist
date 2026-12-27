/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.android.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.metrolist.shared.ui.theme.LiquidGlassBackdropLayer
import com.metrolist.shared.ui.theme.LiquidGlassTokens
import com.metrolist.shared.ui.theme.LiquidGlassVariant
import com.metrolist.shared.ui.theme.LocalLiquidGlassConfig
import com.metrolist.shared.ui.theme.liquidGlassPress
import com.metrolist.shared.ui.theme.liquidGlassRim
import com.metrolist.shared.ui.theme.liquidGlassRippleTrigger
import com.metrolist.shared.ui.theme.rememberLiquidGlassRippleState

private val FloatingBarElementSize = 48.dp
private val FloatingBarElementShadow = 6.dp

/** Modifier that makes any 48dp action (such as the account button) look like a floating Liquid Glass circle. */
@Composable
fun Modifier.floatingBarCircle(): Modifier {
    val scheme = MaterialTheme.colorScheme
    val darkBackdrop = LiquidGlassTokens.isDark(scheme)
    val glassConfig = LocalLiquidGlassConfig.current
    val useGlass = glassConfig.enabled && glassConfig.scopeTopSearch
    val bg =
        if (useGlass) {
            LiquidGlassTokens.containerColor(
                colorScheme = scheme,
                variant = LiquidGlassVariant.REGULAR,
                darkBackdrop = darkBackdrop,
                accentTint = scheme.primary,
                opacity = (glassConfig.opacity * 0.92f).coerceIn(0.28f, 0.85f),
            )
        } else {
            scheme.surfaceContainerHigh
        }
    return this
        .size(FloatingBarElementSize)
        .shadow(FloatingBarElementShadow, CircleShape)
        .background(bg, CircleShape)
        .then(
            if (useGlass) {
                Modifier
                    .liquidGlassPress(
                        shape = CircleShape,
                        darkBackdrop = darkBackdrop,
                        glowColor = if (darkBackdrop) Color.White else scheme.primary,
                        pressedScale = 0.93f,
                    ).liquidGlassRim(
                        shape = CircleShape,
                        darkBackdrop = darkBackdrop,
                        variant = LiquidGlassVariant.REGULAR,
                        accentTint = scheme.primary,
                        borderWidth = 0.85.dp,
                        intensity = (glassConfig.specularIntensity * 1.1f).coerceIn(0.2f, 1.3f),
                        drawOuterContrastHairline = true,
                    )
            } else {
                Modifier
            },
        )
}

/**
 * Icon button used by the top bar. Renders as a plain [IconButton] in the classic top bar,
 * and as a separate floating Liquid Glass circle in the floating top bar.
 */
@Composable
fun TopBarIconButton(
    onClick: () -> Unit,
    floating: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (floating) {
        val scheme = MaterialTheme.colorScheme
        val darkBackdrop = LiquidGlassTokens.isDark(scheme)
        val glassConfig = LocalLiquidGlassConfig.current
        val useGlass = glassConfig.enabled && glassConfig.scopeTopSearch
        val rippleState = rememberLiquidGlassRippleState()
        FilledTonalIconButton(
            onClick = onClick,
            modifier =
                modifier
                    .size(FloatingBarElementSize)
                    .shadow(FloatingBarElementShadow, CircleShape)
                    .then(
                        if (useGlass) {
                            Modifier
                                .liquidGlassRippleTrigger(rippleState, enabled = glassConfig.waveRippleEnabled)
                                .liquidGlassPress(
                                    shape = CircleShape,
                                    darkBackdrop = darkBackdrop,
                                    glowColor = if (darkBackdrop) Color.White else scheme.primary,
                                    pressedScale = 0.92f,
                                ).liquidGlassRim(
                                    shape = CircleShape,
                                    darkBackdrop = darkBackdrop,
                                    variant = LiquidGlassVariant.REGULAR,
                                    accentTint = scheme.primary,
                                    borderWidth = 0.85.dp,
                                    intensity = (glassConfig.specularIntensity * 1.1f).coerceIn(0.2f, 1.3f),
                                    drawInnerSheen = false,
                                    drawOuterContrastHairline = true,
                                )
                        } else {
                            Modifier
                        },
                    ),
            shape = CircleShape,
            colors =
                IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = if (useGlass) Color.Transparent else scheme.surfaceContainerHigh,
                    contentColor = if (useGlass) scheme.onSurface else scheme.onSurfaceVariant,
                ),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                if (useGlass) {
                    LiquidGlassBackdropLayer(
                        shape = CircleShape,
                        cornerRadius = FloatingBarElementSize / 2,
                        darkBackdrop = darkBackdrop,
                        tintColor = scheme.primary,
                        rippleState = rippleState,
                        scopeEnabled = glassConfig.scopeTopSearch,
                        modifier = Modifier.matchParentSize(),
                    )
                }
                content()
            }
        }
    } else {
        IconButton(
            onClick = onClick,
            modifier = modifier,
            shapes = IconButtonDefaults.shapes(),
            content = content,
        )
    }
}

/**
 * Floating top bar: a rounded Liquid Glass title pill followed by separate circular action buttons,
 * all floating above the content.
 */
@Composable
fun FloatingTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val darkBackdrop = LiquidGlassTokens.isDark(scheme)
    val glassConfig = LocalLiquidGlassConfig.current
    val useGlass = glassConfig.enabled && glassConfig.scopeTopSearch
    val rippleState = rememberLiquidGlassRippleState()
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .windowInsetsPadding(TopAppBarDefaults.windowInsets.exclude(WindowInsets.captionBar))
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier =
                Modifier
                    .weight(1f)
                    .height(FloatingBarElementSize)
                    .then(
                        if (useGlass) {
                            Modifier
                                .liquidGlassRippleTrigger(rippleState, enabled = glassConfig.waveRippleEnabled)
                                .liquidGlassRim(
                                    shape = CircleShape,
                                    darkBackdrop = darkBackdrop,
                                    variant = LiquidGlassVariant.REGULAR,
                                    accentTint = scheme.primary,
                                    borderWidth = 0.85.dp,
                                    intensity = (glassConfig.specularIntensity * 1.1f).coerceIn(0.2f, 1.3f),
                                    drawInnerSheen = false,
                                    drawOuterContrastHairline = true,
                                )
                        } else {
                            Modifier
                        },
                    ),
            shape = CircleShape,
            color = if (useGlass) Color.Transparent else scheme.surfaceContainerHigh,
            contentColor = scheme.onSurface,
            shadowElevation = FloatingBarElementShadow,
        ) {
            Box(contentAlignment = Alignment.CenterStart) {
                if (useGlass) {
                    LiquidGlassBackdropLayer(
                        shape = CircleShape,
                        cornerRadius = FloatingBarElementSize / 2,
                        darkBackdrop = darkBackdrop,
                        tintColor = scheme.primary,
                        rippleState = rippleState,
                        scopeEnabled = glassConfig.scopeTopSearch,
                        modifier = Modifier.matchParentSize(),
                    )
                }
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    title()
                    CompositionLocalProvider(LocalContentColor provides scheme.onSurfaceVariant) {
                        // The pill has a fixed height, so the subtitle takes only the space left after the title.
                        Row(modifier = Modifier.weight(1f, fill = false).padding(start = 8.dp)) { subtitle() }
                    }
                }
            }
        }
        actions()
    }
}
