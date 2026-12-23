@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.crash

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.shared.crash.CrashReport
import com.metrolist.shared.crash.device
import com.metrolist.shared.crash.summary
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.crash_app_version
import com.metrolist.shared.ui.components.focusOutline
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.settings.settingsRowContainerColor
import com.metrolist.shared.ui.tv.tvScrollFocus
import com.metrolist.shared.ui.utils.segmentedGroupShape
import org.jetbrains.compose.resources.stringResource

/** From this width the report's details and its log sit side by side. */
internal val CrashTwoPaneWidth = 720.dp
internal val CrashSidePaneWidth = 320.dp

private val LogCardShape = RoundedCornerShape(20.dp)

internal enum class CrashRowTone { NEUTRAL, ERROR, HIGHLIGHT }

internal data class CrashRowItem(
    val title: String,
    val description: String? = null,
    val icon: ImageVector? = null,
    val tone: CrashRowTone = CrashRowTone.NEUTRAL,
    val singleLine: Boolean = false,
    val announceChanges: Boolean = false,
    val leading: (@Composable () -> Unit)? = null,
    val trailing: (@Composable () -> Unit)? = null,
    val onClickLabel: String? = null,
    val onClick: (() -> Unit)? = null,
)

@Composable
internal fun CrashRowGroup(
    items: List<CrashRowItem>,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEachIndexed { index, item -> CrashRow(item, isFirst = index == 0, isLast = index == items.lastIndex) }
    }
}

@Composable
internal fun CrashRow(
    item: CrashRowItem,
    isFirst: Boolean,
    isLast: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val shape = segmentedGroupShape(isFirst, isLast, pressed)
    val container =
        when (item.tone) {
            CrashRowTone.NEUTRAL -> colors.settingsRowContainerColor(pressed)
            CrashRowTone.ERROR -> colors.errorContainer
            CrashRowTone.HIGHLIGHT -> colors.primaryContainer
        }
    val (titleColor, detailColor) =
        when (item.tone) {
            CrashRowTone.NEUTRAL -> colors.onSurface to colors.onSurfaceVariant
            CrashRowTone.ERROR -> colors.onErrorContainer to colors.onErrorContainer
            CrashRowTone.HIGHLIGHT -> colors.onPrimaryContainer to colors.onPrimaryContainer
        }
    val click = item.onClick
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 72.dp)
                .clip(shape)
                .background(container)
                .then(if (item.announceChanges) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier)
                .then(
                    if (click == null) {
                        Modifier.semantics(mergeDescendants = true) {}
                    } else {
                        Modifier.focusOutline(shape).clickable(
                            interactionSource = interactionSource,
                            indication = ripple(),
                            onClickLabel = item.onClickLabel,
                            role = Role.Button,
                            onClick = click,
                        )
                    },
                ).padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (item.leading != null) {
            item.leading()
        } else if (item.icon != null) {
            Icon(item.icon, contentDescription = null, tint = detailColor, modifier = Modifier.size(24.dp))
        }
        val maxLines = if (item.singleLine) 1 else Int.MAX_VALUE
        Column(Modifier.weight(1f)) {
            Text(
                item.title,
                style = MaterialTheme.typography.bodyLarge,
                color = titleColor,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
            item.description?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = detailColor,
                    maxLines = maxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        item.trailing?.invoke()
    }
}

/** What crashed, and the build and device it crashed on. */
@Composable
internal fun crashDetailRows(report: CrashReport): List<CrashRowItem> {
    val summary = remember(report) { report.summary() }
    return listOf(
        CrashRowItem(
            title = summary.error,
            description = summary.message,
            icon = MetrolistIcons.Outlined.Warning,
            tone = CrashRowTone.ERROR,
            singleLine = true,
        ),
        CrashRowItem(
            title = stringResource(Res.string.crash_app_version, report.version),
            description = report.device,
            icon = MetrolistIcons.Outlined.Info,
            singleLine = true,
        ),
    )
}

@Composable
internal fun CrashHeading(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.semantics { heading() },
    )
}

/**
 * The log in a card that scrolls sideways instead of wrapping stack frames. It takes its full height and leaves
 * vertical scrolling to the page, unless [fillsPane] makes the card itself scroll with [verticalScroll].
 */
@Composable
internal fun CrashLogCard(
    text: String,
    verticalScroll: ScrollState,
    modifier: Modifier = Modifier,
    fillsPane: Boolean = false,
) {
    val horizontalScroll = rememberScrollState()
    Surface(
        modifier = modifier.fillMaxWidth().tvScrollFocus(verticalScroll, horizontalScroll, LogCardShape),
        shape = LogCardShape,
        color = MaterialTheme.colorScheme.settingsRowContainerColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        // Stack frames read left to right in every locale.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(
                Modifier
                    .then(if (fillsPane) Modifier.verticalScroll(verticalScroll) else Modifier)
                    .horizontalScroll(horizontalScroll)
                    .padding(16.dp),
            ) {
                SelectionContainer {
                    Text(
                        text,
                        style =
                            MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                letterSpacing = 0.sp,
                            ),
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
internal fun CrashButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tonal: Boolean = false,
) {
    val contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.MediumContainerHeight, hasStartIcon = icon != null)
    val content: @Composable () -> Unit = {
        icon?.let {
            Icon(it, contentDescription = null, modifier = Modifier.padding(end = 8.dp).size(20.dp))
        }
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    val sized = modifier.heightIn(min = ButtonDefaults.MediumContainerHeight).focusOutline(ButtonDefaults.shape)
    if (tonal) {
        FilledTonalButton(onClick, shapes = ButtonDefaults.shapes(), modifier = sized, contentPadding = contentPadding) { content() }
    } else {
        Button(onClick, shapes = ButtonDefaults.shapes(), modifier = sized, contentPadding = contentPadding) { content() }
    }
}
