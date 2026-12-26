@file:Suppress("FunctionName")

package com.metrolist.shared.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.preview
import com.metrolist.shared.generated.resources.ux_player_widget
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.glass.LocalGlassBackdrop
import com.metrolist.shared.ui.glass.glass
import com.metrolist.shared.ui.glass.glassSource
import com.metrolist.shared.ui.glass.rememberGlassBackdrop
import com.metrolist.shared.ui.icons.MetrolistIcons
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource

/** Live sample of the glass settings, plus an approximation of the player widget. */
@Composable
internal fun GlassSettingsPreview(
    showWidget: Boolean,
    modifier: Modifier = Modifier,
) {
    val backdrop = rememberGlassBackdrop()
    Box(modifier.clip(RoundedCornerShape(28.dp))) {
        // Sharp shapes and text behind the glass, so a change in blur is easy to see.
        Box(
            Modifier
                .fillMaxSize()
                .glassSource(backdrop)
                .background(Brush.linearGradient(listOf(Color(0xFF3A1C71), Color(0xFFD76D77), Color(0xFFFFAF7B)))),
        ) {
            Box(Modifier.align(Alignment.TopEnd).padding(12.dp).size(96.dp).background(Color(0xFF00C9FF), CircleShape))
            Box(Modifier.align(Alignment.BottomStart).padding(20.dp).size(72.dp).background(Color(0xFFFFE259), CircleShape))
            Text(
                "Donnify ♪ Donnify ♪",
                color = Color.White,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
            Column(
                Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.SpaceEvenly,
            ) {
                val settings = Settings.shared
                val rim = settings.glassRimStrength.coerceIn(0f, 2f)
                val activePresetLabel =
                    when (Triple(settings.glassBlurRadius, settings.glassTintStrength, settings.glassRimStrength)) {
                        Triple(28f, 0.14f, 1f) -> "Soft"
                        Triple(12f, 0.06f, 1.5f) -> "Clear"
                        Triple(44f, 0.26f, 0.7f) -> "Dense"
                        Triple(20f, 0.10f, 1.15f) -> "Obsidian"
                        else -> "Custom"
                    }
                val previewShape = RoundedCornerShape(24.dp)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .glass(previewShape)
                        .border(
                            width = (0.5f + 0.75f * rim).dp,
                            color = Color.White.copy(alpha = (0.12f + 0.28f * rim).coerceIn(0f, 0.7f)),
                            shape = previewShape,
                        )
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "Liquid Glass · " + stringResource(Res.string.preview),
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            "Rim ${(rim * 100).roundToInt()}%",
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                            fontSize = 11.sp,
                        )
                    }
                    Text(
                        text = activePresetLabel,
                        color = Color(0xFFF5F5F7),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier =
                            Modifier
                                .background(Color(0xFF1C1C1E).copy(alpha = 0.72f), RoundedCornerShape(999.dp))
                                .border(0.5.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(999.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
                if (showWidget) WidgetSample()
            }
        }
    }
}

@Composable
private fun WidgetSample() {
    val settings = Settings.shared
    val glass = settings.widgetGlass
    val isObsidian = glass && settings.widgetGlassTint == "OBSIDIAN"
    val tint =
        when {
            !glass -> MaterialTheme.colorScheme.surfaceContainer
            settings.widgetGlassTint == "LIGHT" -> Color.White
            settings.widgetGlassTint == "ACCENT" -> MaterialTheme.colorScheme.primaryContainer
            isObsidian -> Color(0xFF0D0D10)
            else -> Color.Black
        }
    val background =
        when {
            !glass -> tint
            isObsidian -> tint.copy(alpha = (settings.widgetGlassOpacity + 0.12f).coerceIn(0.2f, 0.95f))
            else -> tint.copy(alpha = settings.widgetGlassOpacity.coerceIn(0.05f, 0.95f))
        }
    val icon =
        when (settings.widgetIconColor) {
            "WHITE" -> Color.White
            "BLACK" -> Color(0xFF111111)
            "ALBUM" -> MaterialTheme.colorScheme.primary
            else -> if (glass && settings.widgetGlassTint == "LIGHT") Color(0xFF111111) else MaterialTheme.colorScheme.onSurface
        }
    val style = settings.widgetButtonStyle
    val side =
        when (style) {
            "COLOR" -> MaterialTheme.colorScheme.secondaryContainer
            "GLASS" -> Color.White.copy(alpha = 0.19f)
            else -> Color.Transparent
        }
    val widgetShape = RoundedCornerShape(24.dp)
    val rimAlpha = if (isObsidian) (0.16f + 0.18f * settings.glassRimStrength.coerceIn(0f, 2f)).coerceIn(0f, 0.65f) else 0f
    Row(
        Modifier
            .fillMaxWidth()
            .background(background, widgetShape)
            .then(
                if (isObsidian) Modifier.border(0.75.dp, Color(0xFFF5F5F7).copy(alpha = rimAlpha), widgetShape) else Modifier,
            )
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(Res.string.ux_player_widget), color = icon, maxLines = 1, modifier = Modifier.weight(1f))
        listOf(
            MetrolistIcons.Rounded.SkipPrevious to side,
            MetrolistIcons.Filled.PlayArrow to if (style == "PLAIN") Color.Transparent else MaterialTheme.colorScheme.primary,
            MetrolistIcons.Rounded.SkipNext to side,
        ).forEachIndexed { index, (image, fill) ->
            Box(Modifier.size(36.dp).background(fill, CircleShape), contentAlignment = Alignment.Center) {
                val filledPlay = index == 1 && style != "PLAIN"
                Icon(image, contentDescription = null, tint = if (filledPlay) MaterialTheme.colorScheme.onPrimary else icon)
            }
        }
    }
}
