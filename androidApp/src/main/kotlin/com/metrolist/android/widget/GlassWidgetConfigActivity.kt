@file:OptIn(ExperimentalLayoutApi::class)

package com.metrolist.android.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.metrolist.android.R
import com.metrolist.android.ui.component.FloatingTopAppBar
import com.metrolist.android.ui.component.TopBarIconButton
import com.metrolist.android.ui.theme.MetrolistTheme
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.glass.GlassBackdrop
import com.metrolist.shared.ui.glass.LocalGlassBackdrop
import com.metrolist.shared.ui.glass.glass
import com.metrolist.shared.ui.glass.glassSource
import com.metrolist.shared.ui.glass.rememberGlassBackdrop
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.theme.resolveThemeSeedColor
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
        WindowCompat.enableEdgeToEdge(window)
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
        val materialYou = Settings.shared.materialYouEnabled
        val themeColor =
            resolveThemeSeedColor(
                materialYouEnabled = materialYou,
                songArtworkColorsEnabled = false,
                selectedThemeColor = Settings.shared.selectedThemeColor,
                artworkSeedColor = null,
            )
        setContent {
            MetrolistTheme(
                darkTheme = true,
                pureBlack = false,
                neutralTheme = Settings.shared.themeNeutral,
                themeColor = themeColor,
                dynamicColor = materialYou && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
            ) {
                ConfigScreen(kind = kind, initial = initial, onApply = { save(it) }, onCancel = { finish() })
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
    val appContext = remember(context) { context.applicationContext }
    val scope = rememberCoroutineScope()
    var style by remember { mutableStateOf(initial) }
    var wallpaperVersion by remember { mutableIntStateOf(0) }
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
    var preview by remember { mutableStateOf(GlassWidgets.renderPreview(appContext, kind, initial)) }
    LaunchedEffect(style, wallpaperVersion) {
        preview = withContext(Dispatchers.Default) { GlassWidgets.renderPreview(appContext, kind, style) }
    }
    val wallpaper by
        produceState<Bitmap?>(initialValue = null, key1 = wallpaperVersion, key2 = hasWallpaper) {
            value = if (hasWallpaper) withContext(Dispatchers.IO) { GlassPrefs.wallpaper(appContext) } else null
        }
    val backdrop = rememberGlassBackdrop()
    val accentColor = style.accent.color?.let { Color(it) } ?: MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(28.dp)
    val dividerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)

    Box(Modifier.fillMaxSize()) {
        AmbientBackdrop(backdrop, accentColor, Modifier.fillMaxSize())
        CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
            Column(Modifier.fillMaxSize().navigationBarsPadding()) {
                FloatingTopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.glass_widget_title),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    actions = {
                        TopBarIconButton(onClick = onCancel, floating = true) {
                            Icon(MetrolistIcons.Outlined.Close, contentDescription = stringResource(R.string.glass_widget_close))
                        }
                    },
                )
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        PreviewStage(kind, preview)
                        BackgroundCard(style, hasWallpaper, wallpaper, dividerColor, onPickWallpaper = {
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }, onStyle = { style = it })
                        AccentCard(style, dividerColor, onStyle = { style = it })
                        TextCard(style, dividerColor, onStyle = { style = it })
                        PowerSaverNote()
                        Spacer(Modifier.height(108.dp))
                    }
                    ControlDock(
                        onCancel = onCancel,
                        onApply = { onApply(style) },
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AmbientBackdrop(
    backdrop: GlassBackdrop,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val secondary = MaterialTheme.colorScheme.secondary
    val tertiary = MaterialTheme.colorScheme.tertiary
    Box(
        modifier =
            modifier
                .glassSource(backdrop)
                .drawBehind {
                    drawRect(
                        brush =
                            Brush.verticalGradient(
                                listOf(Color(0xFF07080D), Color(0xFF0B0A15), Color(0xFF050507)),
                            ),
                    )
                    val topRight = Offset(size.width * 0.86f, size.height * 0.12f)
                    drawGlow(topRight, size.minDimension * 0.82f, accent.copy(alpha = 0.55f))
                    val midLeft = Offset(size.width * 0.04f, size.height * 0.48f)
                    drawGlow(midLeft, size.minDimension * 0.66f, secondary.copy(alpha = 0.34f))
                    val bottomRight = Offset(size.width * 0.76f, size.height * 0.92f)
                    drawGlow(bottomRight, size.minDimension * 0.58f, tertiary.copy(alpha = 0.28f))
                },
    )
}

private fun DrawScope.drawGlow(
    center: Offset,
    radius: Float,
    color: Color,
) {
    drawCircle(
        brush =
            Brush.radialGradient(
                colors = listOf(color, color.copy(alpha = color.alpha * 0.35f), Color.Transparent),
                center = center,
                radius = radius,
            ),
        radius = radius,
        center = center,
    )
}

@Composable
private fun PreviewStage(
    kind: GlassKind,
    preview: Bitmap,
) {
    val image = remember(preview) { preview.asImageBitmap() }
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.preview),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier =
                Modifier
                    .fillMaxWidth(if (kind == GlassKind.ART) 0.55f else 0.88f)
                    .aspectRatio(kind.defaultWidth / kind.defaultHeight),
        )
    }
}

@Composable
private fun GlassCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .glass(RoundedCornerShape(28.dp))
                .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun BackgroundCard(
    style: GlassStyle,
    hasWallpaper: Boolean,
    wallpaper: Bitmap?,
    dividerColor: Color,
    onPickWallpaper: () -> Unit,
    onStyle: (GlassStyle) -> Unit,
) {
    GlassCard {
        Text(
            text = stringResource(R.string.glass_widget_background_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassBackground.entries.forEach { option ->
                val selected = option == style.background
                GlassPill(selected = selected, onClick = { onStyle(style.copy(background = option)) }) {
                    Text(
                        text = backgroundLabel(option),
                        style = MaterialTheme.typography.labelLarge,
                        color = pillTextColor(selected),
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
        Text(
            text = stringResource(backgroundDescription(style.background)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (style.background != GlassBackground.DARK) {
            HorizontalDivider(color = dividerColor)
            GlassSlider(stringResource(R.string.glass_widget_strength_title), style.strength, 0, 100) {
                onStyle(style.copy(strength = it))
            }
        }
        if (style.background == GlassBackground.FROSTED) {
            HorizontalDivider(color = dividerColor)
            WallpaperPicker(hasWallpaper, wallpaper, onPickWallpaper)
            if (!hasWallpaper) {
                Text(
                    text = stringResource(R.string.glass_widget_no_wallpaper),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            GlassSlider(stringResource(R.string.glass_widget_blur_title), style.blur, 0, 100) {
                onStyle(style.copy(blur = it))
            }
            GlassSlider(stringResource(R.string.glass_widget_pos_x_title), style.posX, 0, 100) {
                onStyle(style.copy(posX = it))
            }
            GlassSlider(stringResource(R.string.glass_widget_pos_y_title), style.posY, 0, 100) {
                onStyle(style.copy(posY = it))
            }
        }
    }
}

@Composable
private fun WallpaperPicker(
    hasWallpaper: Boolean,
    wallpaper: Bitmap?,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(Color.White.copy(alpha = 0.07f))
                .border(
                    1.dp,
                    Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.06f))),
                    shape,
                ).clickable(onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            if (wallpaper != null) {
                val bitmap = remember(wallpaper) { wallpaper.asImageBitmap() }
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = MetrolistIcons.Outlined.Image,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Text(
            text =
                stringResource(
                    if (hasWallpaper) R.string.glass_widget_wallpaper_change else R.string.glass_widget_wallpaper_choose,
                ),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun AccentCard(
    style: GlassStyle,
    dividerColor: Color,
    onStyle: (GlassStyle) -> Unit,
) {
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
    GlassCard {
        Text(
            text = stringResource(R.string.glass_widget_accent_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = stringResource(R.string.glass_widget_accent_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassAccent.entries.forEach { option ->
                val selected = option == style.accent
                GlassPill(selected = selected, onClick = { onStyle(style.copy(accent = option)) }) {
                    AccentDot(option)
                    Text(
                        text = accentLabels.getValue(option),
                        style = MaterialTheme.typography.labelLarge,
                        color = pillTextColor(selected),
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
        HorizontalDivider(color = dividerColor)
        GlassSlider(
            title = stringResource(R.string.glass_widget_transparency_title),
            value = style.transparency,
            min = 0,
            max = 100,
        ) {
            onStyle(style.copy(transparency = it))
        }
    }
}

@Composable
private fun AccentDot(accent: GlassAccent) {
    val color = accent.color?.let { Color(it) }
    val modifier = Modifier.size(12.dp).clip(CircleShape)
    if (color != null) {
        Box(modifier.background(color))
    } else {
        Box(modifier.background(Brush.sweepGradient(AccentRingColors)))
    }
}

private val AccentRingColors: List<Color> =
    GlassAccent.entries.mapNotNull { it.color?.let { value -> Color(value) } }.let { it + it.first() }

@Composable
private fun TextCard(
    style: GlassStyle,
    dividerColor: Color,
    onStyle: (GlassStyle) -> Unit,
) {
    val fontFamilies = remember { GlassFont.entries.associateWith { FontFamily(it.typeface(GlassWeight.MEDIUM)) } }
    GlassCard {
        Text(
            text = stringResource(R.string.glass_widget_text_colour_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassTone.entries.forEach { option ->
                val selected = option == style.tone
                GlassPill(selected = selected, onClick = { onStyle(style.copy(tone = option)) }) {
                    Text(
                        text = toneLabel(option),
                        style = MaterialTheme.typography.labelLarge,
                        color = pillTextColor(selected),
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
        HorizontalDivider(color = dividerColor)
        Text(
            text = stringResource(R.string.glass_widget_font_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassFont.entries.forEach { option ->
                val selected = option == style.font
                GlassPill(selected = selected, onClick = { onStyle(style.copy(font = option)) }) {
                    Text(
                        text = fontLabel(option),
                        style = MaterialTheme.typography.labelLarge,
                        color = pillTextColor(selected),
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        fontFamily = fontFamilies.getValue(option),
                    )
                }
            }
        }
        HorizontalDivider(color = dividerColor)
        GlassSlider(stringResource(R.string.glass_widget_corner_title), style.corner, 12, 40) {
            onStyle(style.copy(corner = it))
        }
    }
}

@Composable
private fun GlassSlider(
    title: String,
    value: Int,
    min: Int,
    max: Int,
    onChange: (Int) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(
                text = value.toString(),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            valueRange = min.toFloat()..max.toFloat(),
        )
    }
}

@Composable
private fun PowerSaverNote() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = MetrolistIcons.Outlined.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp).size(16.dp),
        )
        Text(
            text = stringResource(R.string.glass_widget_power_saver_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ControlDock(
    onCancel: () -> Unit,
    onApply: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.glass(RoundedCornerShape(36.dp)).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onCancel),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.glass_widget_cancel),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Box(
            modifier =
                Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable(onClick = onApply),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.glass_widget_apply),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
    }
}

@Composable
private fun GlassPill(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val shape = CircleShape
    val fill =
        if (selected) {
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.11f)))
        } else {
            SolidColor(Color.White.copy(alpha = 0.055f))
        }
    val rim =
        Brush.verticalGradient(
            if (selected) {
                listOf(Color.White.copy(alpha = 0.82f), Color.White.copy(alpha = 0.30f))
            } else {
                listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.05f))
            },
        )
    Row(
        modifier =
            modifier
                .clip(shape)
                .background(fill)
                .border(1.dp, rim, shape)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable
private fun pillTextColor(selected: Boolean): Color =
    if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)

@Composable
private fun backgroundLabel(background: GlassBackground): String =
    stringResource(
        when (background) {
            GlassBackground.CLEAR -> R.string.glass_widget_background_clear
            GlassBackground.TINT -> R.string.glass_widget_background_tint
            GlassBackground.DARK -> R.string.glass_widget_background_dark
            GlassBackground.FROSTED -> R.string.glass_widget_background_frosted
        },
    )

private fun backgroundDescription(background: GlassBackground): Int =
    when (background) {
        GlassBackground.CLEAR -> R.string.glass_widget_background_clear_desc
        GlassBackground.TINT -> R.string.glass_widget_background_tint_desc
        GlassBackground.DARK -> R.string.glass_widget_background_dark_desc
        GlassBackground.FROSTED -> R.string.glass_widget_background_frosted_desc
    }

@Composable
private fun toneLabel(tone: GlassTone): String =
    stringResource(
        when (tone) {
            GlassTone.LIGHT -> R.string.glass_widget_tone_light
            GlassTone.DARK -> R.string.glass_widget_tone_dark
        },
    )

@Composable
private fun fontLabel(font: GlassFont): String =
    stringResource(
        when (font) {
            GlassFont.CLEAN -> R.string.glass_widget_font_clean
            GlassFont.SOFT -> R.string.glass_widget_font_soft
            GlassFont.SERIF -> R.string.glass_widget_font_serif
            GlassFont.CONDENSED -> R.string.glass_widget_font_condensed
            GlassFont.MONO -> R.string.glass_widget_font_mono
        },
    )
