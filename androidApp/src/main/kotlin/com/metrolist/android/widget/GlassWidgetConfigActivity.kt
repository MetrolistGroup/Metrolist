package com.metrolist.android.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.metrolist.android.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Settings for one glass widget. Android opens it when the widget is added and from the launcher's
 * long-press menu ("Reconfigure"), so every widget can have its own background, text colour and font.
 */
class GlassWidgetConfigActivity : ComponentActivity() {
    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appWidgetId =
            intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        val provider = AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)?.provider?.className
        val kind = GlassKind.entries.firstOrNull { it.receiver.name == provider } ?: GlassKind.PLAYER
        val initial = GlassPrefs.load(this, appWidgetId)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    ConfigScreen(kind = kind, initial = initial, onApply = { save(it) }, onCancel = { finish() })
                }
            }
        }
    }

    private fun save(style: GlassStyle) {
        GlassPrefs.save(this, appWidgetId, style)
        GlassWidgets.refreshAllAsync(this)
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        finish()
    }
}

@Composable
private fun ConfigScreen(
    kind: GlassKind,
    initial: GlassStyle,
    onApply: (GlassStyle) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var style by remember { mutableStateOf(initial) }
    var wallpaperVersion by remember { mutableStateOf(0) }
    var hasWallpaper by remember { mutableStateOf(GlassPrefs.hasWallpaper(context)) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                scope.launch(Dispatchers.IO) {
                    val ok = GlassPrefs.importWallpaper(context, uri)
                    withContext(Dispatchers.Main) {
                        if (ok) {
                            hasWallpaper = true
                            wallpaperVersion += 1
                        }
                    }
                }
            }
        }
    val preview = remember(style, wallpaperVersion) { GlassWidgets.renderPreview(context, kind, style) }
    val accentLabels =
        mapOf(
            GlassAccent.AUTO to stringResource(R.string.glass_widget_accent_auto),
            GlassAccent.SKY to stringResource(R.string.glass_widget_accent_sky),
            GlassAccent.ROSE to stringResource(R.string.glass_widget_accent_rose),
            GlassAccent.MINT to stringResource(R.string.glass_widget_accent_mint),
            GlassAccent.VIOLET to stringResource(R.string.glass_widget_accent_violet),
            GlassAccent.AMBER to stringResource(R.string.glass_widget_accent_amber),
            GlassAccent.CORAL to stringResource(R.string.glass_widget_accent_coral),
        )

    Column(
        modifier =
            Modifier
                .systemBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Widget settings", style = MaterialTheme.typography.headlineSmall)

        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF6A6A74), Color(0xFF1B1B21), Color(0xFF9A9AA4))))
                    .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = preview.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxWidth(if (kind == GlassKind.ART) 0.6f else 1f).aspectRatio(kind.defaultWidth / kind.defaultHeight),
            )
        }

        Text(
            when (style.background) {
                GlassBackground.CLEAR -> "Clear glass is see-through, so your real wallpaper shows behind the widget."
                GlassBackground.TINT -> "Tinted glass is see-through and takes its colour from the artwork."
                GlassBackground.DARK -> "Dark glass is opaque, with a blurred copy of the artwork."
                GlassBackground.FROSTED -> "Frosted blurs a wallpaper picture behind the widget. Pick the picture you use as wallpaper."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        ChipRow("Background", GlassBackground.entries, style.background, { it.label }) { style = style.copy(background = it) }
        if (style.background != GlassBackground.DARK) {
            SliderRow("Glass strength", style.strength, 0, 100) { style = style.copy(strength = it) }
        }
        if (style.background == GlassBackground.FROSTED) {
            OutlinedButton(onClick = {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) {
                Text(if (hasWallpaper) "Change wallpaper picture" else "Choose wallpaper picture")
            }
            if (!hasWallpaper) {
                Text(
                    "No picture yet, so Frosted looks like Clear glass for now.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            SliderRow("Blur", style.blur, 0, 100) { style = style.copy(blur = it) }
            SliderRow("Position across the screen", style.posX, 0, 100) { style = style.copy(posX = it) }
            SliderRow("Position down the screen", style.posY, 0, 100) { style = style.copy(posY = it) }
        }

        Text(
            stringResource(R.string.glass_widget_accent_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ChipRow(
            title = stringResource(R.string.glass_widget_accent_title),
            options = GlassAccent.entries,
            selected = style.accent,
            label = { accentLabels.getValue(it) },
        ) { style = style.copy(accent = it) }
        SliderRow(
            title = stringResource(R.string.glass_widget_transparency_title),
            value = style.transparency,
            min = 0,
            max = 100,
        ) { style = style.copy(transparency = it) }

        ChipRow("Text colour", GlassTone.entries, style.tone, { it.label }) { style = style.copy(tone = it) }
        ChipRow("Font", GlassFont.entries, style.font, { it.label }) { style = style.copy(font = it) }
        SliderRow("Corner roundness", style.corner, 12, 40) { style = style.copy(corner = it) }

        Text(
            stringResource(R.string.glass_widget_power_saver_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) { Text("Cancel") }
            Button(onClick = { onApply(style) }, modifier = Modifier.weight(1f)) { Text("Apply") }
        }
    }
}

@Composable
private fun <T> ChipRow(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { option ->
                FilterChip(
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    label = { Text(label(option)) },
                )
            }
        }
    }
}

@Composable
private fun SliderRow(
    title: String,
    value: Int,
    min: Int,
    max: Int,
    onChange: (Int) -> Unit,
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(value.toString(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            valueRange = min.toFloat()..max.toFloat(),
        )
    }
}
