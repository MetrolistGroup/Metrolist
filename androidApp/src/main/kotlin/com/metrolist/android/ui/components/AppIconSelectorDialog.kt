/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.ui.components

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
import android.telephony.TelephonyManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.metrolist.android.locale.AppLocale
import com.metrolist.android.utils.IconUtils
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.appearance_app_icon
import com.metrolist.shared.generated.resources.appearance_app_icon_credit
import com.metrolist.shared.generated.resources.apply
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.Dialog
import com.metrolist.shared.ui.settings.AppIcon
import com.metrolist.shared.ui.theme.slideMotion
import com.metrolist.shared.utils.isArabRegion
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

internal fun getAvailableAppIcons(context: Context): List<AppIcon> {
    val telephony = context.getSystemService(TelephonyManager::class.java)
    val telephonyFeature =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PackageManager.FEATURE_TELEPHONY_RADIO_ACCESS
        } else {
            PackageManager.FEATURE_TELEPHONY
        }
    val hasTelephonyFeature = context.packageManager.hasSystemFeature(telephonyFeature)
    val networkCountryIso = if (hasTelephonyFeature) telephony?.networkCountryIso else null
    val restricted =
        isArabRegion(
            networkCountryIso,
            telephony?.simCountryIso,
            AppLocale.systemLocale(context).country,
        )

    return AppIcon.available(regionRestricted = restricted, selected = AppIcon.fromPreference(Settings.shared.appIcon))
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppIconSelectorDialog(
    availableIcons: List<AppIcon>,
    currentIcon: AppIcon,
    onDismiss: () -> Unit,
    onApply: (AppIcon) -> Unit,
) {
    var selectedIcon by remember(currentIcon, availableIcons) {
        mutableStateOf(if (currentIcon in availableIcons) currentIcon else AppIcon.ORIGINAL)
    }
    var hasExplicitSelection by remember(currentIcon, availableIcons) {
        mutableStateOf(currentIcon in availableIcons)
    }
    // The Palestine styles appear next to the Palestine icon once it is tapped.
    val palestineStyles = remember(availableIcons) { availableIcons.filter { it.isPalestineVariant } }
    val mainIcons = remember(availableIcons) { availableIcons.filterNot { it.isPalestineVariant } }
    var palestineExpanded by remember(currentIcon, availableIcons) {
        mutableStateOf(
            palestineStyles.isNotEmpty() &&
                currentIcon in availableIcons &&
                (currentIcon == AppIcon.PALESTINE || currentIcon.isPalestineVariant),
        )
    }
    val gridIcons =
        remember(mainIcons, palestineStyles, palestineExpanded) {
            buildList {
                mainIcons.forEach {
                    add(it)
                    if (it == AppIcon.PALESTINE && palestineExpanded) addAll(palestineStyles)
                }
            }
        }
    val gridState = rememberLazyGridState()
    val isAtEnd by remember {
        derivedStateOf {
            gridState.layoutInfo.totalItemsCount > 0 && !gridState.canScrollForward
        }
    }
    val creditAlpha by animateFloatAsState(
        targetValue = if (isAtEnd) 1f else 0f,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>(),
        label = "appIconCreditAlpha",
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
            ) {
                Text(
                    text = stringResource(Res.string.appearance_app_icon),
                    style = MaterialTheme.typography.headlineSmall,
                )

                Spacer(modifier = Modifier.height(16.dp))

                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                ) {
                    if (hasExplicitSelection) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors =
                                CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                ),
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Column(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                AppIconPreview(
                                    icon = selectedIcon,
                                    modifier =
                                        Modifier
                                            .size(76.dp)
                                            .clip(RoundedCornerShape(20.dp)),
                                )

                                Spacer(modifier = Modifier.height(10.dp))

                                Text(
                                    text = stringResource(selectedIcon.label),
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                    }

                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 64.dp),
                        state = gridState,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 120.dp, max = 260.dp)
                                .selectableGroup(),
                        contentPadding = PaddingValues(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(gridIcons, key = { it.name }) { icon ->
                            val isSelected = hasExplicitSelection && icon == selectedIcon
                            Column(
                                modifier =
                                    Modifier
                                        .animateItem(placementSpec = slideMotion())
                                        .clip(RoundedCornerShape(14.dp))
                                        .selectable(
                                            selected = isSelected,
                                            role = Role.RadioButton,
                                            onClick = {
                                                palestineExpanded =
                                                    when {
                                                        icon == AppIcon.PALESTINE && palestineStyles.isNotEmpty() -> {
                                                            !(palestineExpanded && selectedIcon == AppIcon.PALESTINE)
                                                        }

                                                        icon.isPalestineVariant -> {
                                                            true
                                                        }

                                                        else -> {
                                                            false
                                                        }
                                                    }
                                                selectedIcon = icon
                                                hasExplicitSelection = true
                                            },
                                        ).padding(4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(
                                    modifier =
                                        Modifier
                                            .size(54.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .then(
                                                if (isSelected) {
                                                    Modifier.border(
                                                        width = 2.5.dp,
                                                        color = MaterialTheme.colorScheme.primary,
                                                        shape = RoundedCornerShape(14.dp),
                                                    )
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                ) {
                                    AppIconPreview(
                                        icon = icon,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = stringResource(icon.label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color =
                                        if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        item(
                            key = "credit",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            Text(
                                text = stringResource(Res.string.appearance_app_icon_credit),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp, bottom = 8.dp)
                                        .graphicsLayer { alpha = creditAlpha },
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(Res.string.cancel))
                    }
                    Button(
                        onClick = {
                            if (hasExplicitSelection) onApply(selectedIcon)
                        },
                        enabled = hasExplicitSelection,
                    ) {
                        Text(stringResource(Res.string.apply))
                    }
                }
            }
        }
    }
}

/** Draws the layers the launcher uses, cropped to its viewport, so the preview cannot drift from the real icon. */
@Composable
private fun AppIconPreview(
    icon: AppIcon,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val configuration = LocalConfiguration.current
    val launcherIcon =
        remember(icon, context, resources, configuration) {
            resources.getDrawable(IconUtils.iconResource(context, icon), context.theme)
        }
    Spacer(
        modifier =
            modifier.drawBehind {
                val width = size.width.roundToInt()
                val height = size.height.roundToInt()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && launcherIcon is AdaptiveIconDrawable) {
                    val insetX = (width * AdaptiveIconDrawable.getExtraInsetFraction()).roundToInt()
                    val insetY = (height * AdaptiveIconDrawable.getExtraInsetFraction()).roundToInt()
                    listOfNotNull(launcherIcon.background, launcherIcon.foreground).forEach { layer ->
                        layer.setBounds(-insetX, -insetY, width + insetX, height + insetY)
                        layer.draw(drawContext.canvas.nativeCanvas)
                    }
                } else {
                    launcherIcon.setBounds(0, 0, width, height)
                    launcherIcon.draw(drawContext.canvas.nativeCanvas)
                }
            },
    )
}
