@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ShortNavigationBarDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.ui.components.focusOutline
import com.metrolist.shared.ui.theme.LiquidGlassBackdropLayer
import com.metrolist.shared.ui.theme.LiquidGlassMotion
import com.metrolist.shared.ui.theme.LiquidGlassTokens
import com.metrolist.shared.ui.theme.LiquidGlassVariant
import com.metrolist.shared.ui.theme.LocalLiquidGlassConfig
import com.metrolist.shared.ui.theme.liquidGlassPress
import com.metrolist.shared.ui.theme.liquidGlassRim
import com.metrolist.shared.ui.theme.liquidGlassRippleTrigger
import com.metrolist.shared.ui.theme.rememberLiquidGlassRippleState

val LocalFloatingNavBar = compositionLocalOf { false }

private val FloatingBarHeight = 64.dp
private val FloatingItemHeight = 48.dp
private val FloatingBarShadow = 14.dp

@Composable
internal fun <T> FloatingNavigation(
    items: List<AdaptiveNavigationItem<T>>,
    selectedKey: T?,
    onSelect: (T) -> Unit,
    navigationVisible: Boolean,
    separateKey: T?,
    itemModifier: @Composable (T) -> Modifier,
    onBarHeightChanged: (Dp) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    // Snap like the classic bar: animating the size clips the pill and moves the mini player every frame.
    if (navigationVisible) {
        FloatingNavigationBar(
            items = items,
            selectedKey = selectedKey,
            onSelect = onSelect,
            separateKey = separateKey,
            itemModifier = itemModifier,
            modifier =
                modifier.onSizeChanged { size ->
                    onBarHeightChanged(with(density) { size.height.toDp() })
                },
        )
    }
}

@Composable
private fun <T> FloatingNavigationBar(
    items: List<AdaptiveNavigationItem<T>>,
    selectedKey: T?,
    onSelect: (T) -> Unit,
    separateKey: T?,
    itemModifier: @Composable (T) -> Modifier,
    modifier: Modifier = Modifier,
) {
    val pillItems = items.filter { it.key != separateKey }
    val separateItem = items.firstOrNull { it.key == separateKey }
    val scheme = MaterialTheme.colorScheme
    val darkBackdrop = LiquidGlassTokens.isDark(scheme)
    val glassConfig = LocalLiquidGlassConfig.current
    val useGlass = glassConfig.enabled && glassConfig.scopeNavMiniPlayer
    val pillRipple = rememberLiquidGlassRippleState()
    val searchRipple = rememberLiquidGlassRippleState()
    val glassContainer =
        if (useGlass) {
            Color.Transparent
        } else {
            LiquidGlassTokens.containerColor(
                colorScheme = scheme,
                variant = LiquidGlassVariant.REGULAR,
                darkBackdrop = darkBackdrop,
                accentTint = scheme.primary,
            )
        }

    Row(
        modifier =
            modifier
                .wrapContentWidth()
                .windowInsetsPadding(ShortNavigationBarDefaults.windowInsets)
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier =
                Modifier
                    .wrapContentWidth()
                    .height(FloatingBarHeight)
                    .liquidGlassRippleTrigger(pillRipple, enabled = useGlass && glassConfig.waveRippleEnabled)
                    .liquidGlassRim(
                        shape = CircleShape,
                        darkBackdrop = darkBackdrop,
                        variant = LiquidGlassVariant.REGULAR,
                        accentTint = scheme.primary,
                        borderWidth = if (useGlass) 0.9.dp else 1.dp,
                        intensity = if (useGlass) (glassConfig.specularIntensity * 1.15f).coerceIn(0.2f, 1.35f) else 1.05f,
                        drawInnerSheen = !useGlass,
                        drawOuterContrastHairline = true,
                    ),
            shape = CircleShape,
            color = glassContainer,
            contentColor = scheme.onSurface,
            shadowElevation = FloatingBarShadow,
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (useGlass) {
                    LiquidGlassBackdropLayer(
                        shape = CircleShape,
                        cornerRadius = FloatingBarHeight / 2,
                        darkBackdrop = darkBackdrop,
                        tintColor = scheme.primary,
                        rippleState = pillRipple,
                        scopeEnabled = glassConfig.scopeNavMiniPlayer,
                        enableShimmer = true,
                        modifier = Modifier.matchParentSize(),
                    )
                }
                Row(
                    modifier = Modifier.wrapContentWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    pillItems.forEach { item ->
                        FloatingNavigationItem(
                            item = item,
                            selected = item.key == selectedKey,
                            darkBackdrop = darkBackdrop,
                            onClick = { onSelect(item.key) },
                            modifier = itemModifier(item.key),
                        )
                    }
                }
            }
        }

        if (separateItem != null) {
            val selected = separateItem.key == selectedKey
            val targetContainer =
                if (useGlass && !selected) {
                    Color.Transparent
                } else {
                    LiquidGlassTokens.containerColor(
                        colorScheme = scheme,
                        variant = LiquidGlassVariant.REGULAR,
                        selected = selected,
                        darkBackdrop = darkBackdrop,
                        accentTint = scheme.primary,
                    )
                }
            val container by animateColorAsState(
                targetContainer,
                animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
                label = "floatingSearchContainer",
            )
            val content by animateColorAsState(
                if (selected) scheme.primary else scheme.onSurface,
                animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
                label = "floatingSearchContent",
            )
            Surface(
                onClick = { onSelect(separateItem.key) },
                modifier =
                    Modifier
                        .size(FloatingBarHeight)
                        .liquidGlassRippleTrigger(searchRipple, enabled = useGlass && glassConfig.waveRippleEnabled)
                        .liquidGlassPress(
                            shape = CircleShape,
                            darkBackdrop = darkBackdrop,
                            glowColor = if (selected) scheme.primary else Color.White,
                            pressedScale = 0.93f,
                        ).liquidGlassRim(
                            shape = CircleShape,
                            darkBackdrop = darkBackdrop,
                            variant = LiquidGlassVariant.REGULAR,
                            accentTint = scheme.primary,
                            borderWidth = 0.95.dp,
                            intensity = if (selected) 1.25f else 1.05f,
                            drawInnerSheen = !useGlass,
                            drawOuterContrastHairline = true,
                        ).then(itemModifier(separateItem.key)),
                shape = CircleShape,
                color = container,
                contentColor = content,
                shadowElevation = FloatingBarShadow,
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    if (useGlass) {
                        LiquidGlassBackdropLayer(
                            shape = CircleShape,
                            cornerRadius = FloatingBarHeight / 2,
                            darkBackdrop = darkBackdrop,
                            tintColor = if (selected) scheme.primary else scheme.surfaceTint,
                            rippleState = searchRipple,
                            scopeEnabled = glassConfig.scopeNavMiniPlayer,
                            enableShimmer = true,
                            modifier = Modifier.matchParentSize(),
                        )
                    }
                    Icon(
                        imageVector = if (selected) separateItem.selectedIcon else separateItem.icon,
                        contentDescription = separateItem.label,
                    )
                }
            }
        }
    }
}

@Composable
private fun <T> FloatingNavigationItem(
    item: AdaptiveNavigationItem<T>,
    selected: Boolean,
    darkBackdrop: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val indicatorTarget =
        if (selected) {
            LiquidGlassTokens.containerColor(
                colorScheme = scheme,
                variant = LiquidGlassVariant.REGULAR,
                selected = true,
                darkBackdrop = darkBackdrop,
                accentTint = scheme.primary,
            )
        } else {
            Color.Transparent
        }
    val indicator by animateColorAsState(
        indicatorTarget,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "floatingItemIndicator",
    )
    val contentColor by animateColorAsState(
        if (selected) scheme.onSurface else scheme.onSurfaceVariant,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "floatingItemContent",
    )
    Row(
        modifier =
            modifier
                .height(FloatingItemHeight)
                .liquidGlassPress(
                    shape = CircleShape,
                    darkBackdrop = darkBackdrop,
                    glowColor = if (selected) scheme.primary else Color.White,
                    pressedScale = 0.95f,
                    glowAlpha = 0.22f,
                ).clip(CircleShape)
                .background(indicator)
                .then(
                    if (selected) {
                        Modifier.liquidGlassRim(
                            shape = CircleShape,
                            darkBackdrop = darkBackdrop,
                            variant = LiquidGlassVariant.CLEAR,
                            accentTint = scheme.primary,
                            borderWidth = 0.75.dp,
                            intensity = 0.85f,
                            drawInnerSheen = true,
                        )
                    } else {
                        Modifier
                    },
                ).focusOutline(CircleShape)
                .selectable(
                    selected = selected,
                    onClick = onClick,
                    role = Role.Tab,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(enableFocusIndication = false),
                ).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        AnimatedVisibility(
            visible = selected,
            enter = fadeIn(LiquidGlassMotion.MaterializeFadeSpec) + expandHorizontally(spring(dampingRatio = 0.72f, stiffness = 500f)),
            exit = fadeOut(LiquidGlassMotion.MaterializeFadeSpec) + shrinkHorizontally(spring(dampingRatio = 0.78f, stiffness = 560f)),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(imageVector = item.selectedIcon, contentDescription = null, tint = if (selected) scheme.primary else contentColor)
                Spacer(Modifier.width(8.dp))
            }
        }
        Text(
            text = item.label,
            color = contentColor,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
