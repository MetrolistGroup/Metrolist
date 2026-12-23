@file:Suppress("FunctionName")

package com.metrolist.shared.ui.settings

import androidx.compose.foundation.background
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
                Box(Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(14.dp)) {
                    Text("Liquid Glass · " + stringResource(Res.string.preview), color = MaterialTheme.colorScheme.onSurface)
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
    val tint =
        when {
            !glass -> MaterialTheme.colorScheme.surfaceContainer
            settings.widgetGlassTint == "LIGHT" -> Color.White
            settings.widgetGlassTint == "ACCENT" -> MaterialTheme.colorScheme.primaryContainer
            else -> Color.Black
        }
    val background = if (glass) tint.copy(alpha = settings.widgetGlassOpacity.coerceIn(0.05f, 0.95f)) else tint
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
    Row(
        Modifier.fillMaxWidth().background(background, RoundedCornerShape(24.dp)).padding(12.dp),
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
