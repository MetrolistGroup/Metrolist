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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.metrolist.android.R
import com.metrolist.android.ui.theme.MetrolistTheme
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.theme.resolveThemeSeedColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// Soft iOS-inspired grouped dark palette (zero stacked live blur = silky 120 FPS)
private val IosBg = Color(0xFF000000)
private val IosCard = Color(0xFF1C1C1E)
private val IosControlBg = Color(0xFF2C2C2E)
private val IosControlActive = Color(0xFF48484A)
private val IosHairline = Color(0x1FFFFFFF)
private val IosTextPrimary = Color(0xFFF5F5F7)
private val IosTextSecondary = Color(0xFF8E8E93)
private val IosButtonPrimary = Color(0xFFF5F5F7)
private val IosButtonPrimaryText = Color(0xFF09090B)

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
                pureBlack = true,
                neutralTheme = Settings.shared.themeNeutral,
                themeColor = themeColor,
                dynamicColor = materialYou && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
            ) {
                Surface(color = IosBg, contentColor = IosTextPrimary, modifier = Modifier.fillMaxSize()) {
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

    // Debounced off-main-thread bitmap render so dragging sliders stays butter-smooth
    var preview by remember { mutableStateOf(GlassWidgets.renderPreview(appContext, kind, initial)) }
    LaunchedEffect(style, wallpaperVersion) {
        delay(36)
        preview = withContext(Dispatchers.Default) { GlassWidgets.renderPreview(appContext, kind, style) }
    }
    val wallpaper by
        produceState<Bitmap?>(initialValue = null, key1 = wallpaperVersion, key2 = hasWallpaper) {
            value = if (hasWallpaper) withContext(Dispatchers.IO) { GlassPrefs.wallpaper(appContext) } else null
        }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(IosBg)
                .statusBarsPadding()
                .navigationBarsPadding(),
    ) {
        // Single clean iOS-style top header (no duplicate pill, zero live blur)
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.glass_widget_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = IosTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                modifier =
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(IosControlBg)
                        .clickable(onClick = onCancel),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MetrolistIcons.Outlined.Close,
                    contentDescription = stringResource(R.string.glass_widget_close),
                    tint = IosTextPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        // Scrollable soft grouped settings
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            PreviewStage(kind, preview)

            SettingsSection(title = stringResource(R.string.glass_widget_background_title)) {
                BackgroundCard(
                    style = style,
                    hasWallpaper = hasWallpaper,
                    wallpaper = wallpaper,
                    onPickWallpaper = {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onStyle = { style = it },
                )
            }

            SettingsSection(title = stringResource(R.string.glass_widget_accent_title)) {
                AccentCard(style = style, onStyle = { style = it })
            }

            SettingsSection(title = stringResource(R.string.glass_widget_text_colour_title)) {
                TextCard(style = style, onStyle = { style = it })
            }

            PowerSaverNote()
            Spacer(Modifier.height(12.dp))
        }

        // Clean docked bottom action bar (never overlaps cards)
        ControlDock(
            onCancel = onCancel,
            onApply = { onApply(style) },
        )
    }
}

@Composable
private fun PreviewStage(
    kind: GlassKind,
    preview: Bitmap,
) {
    val image = remember(preview) { preview.asImageBitmap() }
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF141418), Color(0xFF0A0A0D)),
                    ),
                ).border(0.5.dp, IosHairline, RoundedCornerShape(24.dp))
                .padding(horizontal = 16.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.preview).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            letterSpacing = 1.2.sp,
            color = IosTextSecondary,
        )
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier =
                Modifier
                    .fillMaxWidth(if (kind == GlassKind.ART) 0.56f else 0.90f)
                    .aspectRatio(kind.defaultWidth / kind.defaultHeight),
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.8.sp,
            color = IosTextSecondary,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        content()
    }
}

@Composable
private fun GroupedCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(IosCard)
                .border(0.5.dp, IosHairline, RoundedCornerShape(20.dp))
                .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun BackgroundCard(
    style: GlassStyle,
    hasWallpaper: Boolean,
    wallpaper: Bitmap?,
    onPickWallpaper: () -> Unit,
    onStyle: (GlassStyle) -> Unit,
) {
    val options = GlassBackground.entries
    GroupedCard {
        // Symmetrical 2x2 grid (no orphan chip!)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.chunked(2).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowItems.forEach { option ->
                        val selected = option == style.background
                        SegmentButton(
                            label = backgroundLabel(option),
                            selected = selected,
                            onClick = { onStyle(style.copy(background = option)) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (rowItems.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        Text(
            text = stringResource(backgroundDescription(style.background)),
            style = MaterialTheme.typography.bodySmall,
            color = IosTextSecondary,
        )
        if (style.background != GlassBackground.DARK) {
            HorizontalDivider(thickness = 0.5.dp, color = IosHairline)
            IosSlider(
                title = stringResource(R.string.glass_widget_strength_title),
                value = style.strength,
                min = 0,
                max = 100,
            ) { onStyle(style.copy(strength = it)) }
        }
        if (style.background == GlassBackground.FROSTED) {
            HorizontalDivider(thickness = 0.5.dp, color = IosHairline)
            WallpaperPicker(hasWallpaper, wallpaper, onPickWallpaper)
            if (!hasWallpaper) {
                Text(
                    text = stringResource(R.string.glass_widget_no_wallpaper),
                    style = MaterialTheme.typography.bodySmall,
                    color = IosTextSecondary,
                )
            }
            IosSlider(stringResource(R.string.glass_widget_blur_title), style.blur, 0, 100) {
                onStyle(style.copy(blur = it))
            }
            IosSlider(stringResource(R.string.glass_widget_pos_x_title), style.posX, 0, 100) {
                onStyle(style.copy(posX = it))
            }
            IosSlider(stringResource(R.string.glass_widget_pos_y_title), style.posY, 0, 100) {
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
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(IosControlBg)
                .clickable(onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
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
                    tint = IosTextSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Text(
            text =
                stringResource(
                    if (hasWallpaper) R.string.glass_widget_wallpaper_change else R.string.glass_widget_wallpaper_choose,
                ),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = IosTextPrimary,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun AccentCard(
    style: GlassStyle,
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
    GroupedCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.glass_widget_accent_desc),
                style = MaterialTheme.typography.bodySmall,
                color = IosTextSecondary,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            Text(
                text = accentLabels.getValue(style.accent),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = IosTextPrimary,
            )
        }
        // Clean single centered row of circular color swatches like iOS Settings
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassAccent.entries.forEach { option ->
                val selected = option == style.accent
                Box(
                    modifier =
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .border(
                                width = if (selected) 2.dp else 0.dp,
                                color = if (selected) Color.White else Color.Transparent,
                                shape = CircleShape,
                            ).padding(if (selected) 4.dp else 2.dp)
                            .selectable(selected = selected, role = Role.RadioButton, onClick = { onStyle(style.copy(accent = option)) }),
                    contentAlignment = Alignment.Center,
                ) {
                    AccentDot(option, Modifier.fillMaxSize())
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = IosHairline)
        IosSlider(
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
private fun AccentDot(
    accent: GlassAccent,
    modifier: Modifier = Modifier,
) {
    val color = accent.color?.let { Color(it) }
    val base = modifier.clip(CircleShape)
    if (color != null) {
        Box(base.background(color))
    } else {
        Box(base.background(Brush.sweepGradient(AccentRingColors)))
    }
}

private val AccentRingColors: List<Color> =
    GlassAccent.entries.mapNotNull { it.color?.let { value -> Color(value) } }.let { it + it.first() }

@Composable
private fun TextCard(
    style: GlassStyle,
    onStyle: (GlassStyle) -> Unit,
) {
    val fontFamilies = remember { GlassFont.entries.associateWith { FontFamily(it.typeface(GlassWeight.MEDIUM)) } }
    GroupedCard {
        // Full-width iOS Segmented Control for Light / Dark text
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(IosControlBg)
                    .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            GlassTone.entries.forEach { option ->
                val selected = option == style.tone
                Box(
                    modifier =
                        Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (selected) IosControlActive else Color.Transparent)
                            .selectable(selected = selected, role = Role.RadioButton, onClick = { onStyle(style.copy(tone = option)) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = toneLabel(option),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) IosTextPrimary else IosTextSecondary,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = IosHairline)
        Text(
            text = stringResource(R.string.glass_widget_font_title),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = IosTextPrimary,
        )
        // Symmetrical font grid (3 + 2 equal columns)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassFont.entries.chunked(3).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowItems.forEach { option ->
                        val selected = option == style.font
                        SegmentButton(
                            label = fontLabel(option),
                            selected = selected,
                            onClick = { onStyle(style.copy(font = option)) },
                            fontFamily = fontFamilies.getValue(option),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(3 - rowItems.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = IosHairline)
        IosSlider(stringResource(R.string.glass_widget_corner_title), style.corner, 12, 40) {
            onStyle(style.copy(corner = it))
        }
    }
}

@Composable
private fun SegmentButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fontFamily: FontFamily? = null,
) {
    Box(
        modifier =
            modifier
                .height(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(if (selected) IosButtonPrimary else IosControlBg)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) IosButtonPrimaryText else IosTextPrimary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            fontFamily = fontFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun IosSlider(
    title: String,
    value: Int,
    min: Int,
    max: Int,
    onChange: (Int) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = IosTextPrimary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = value.toString(),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = IosTextSecondary,
            )
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            valueRange = min.toFloat()..max.toFloat(),
            colors =
                SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = Color.White,
                    inactiveTrackColor = IosControlBg,
                ),
        )
    }
}

@Composable
private fun PowerSaverNote() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = MetrolistIcons.Outlined.Info,
            contentDescription = null,
            tint = IosTextSecondary,
            modifier = Modifier.padding(top = 1.dp).size(15.dp),
        )
        Text(
            text = stringResource(R.string.glass_widget_power_saver_note),
            style = MaterialTheme.typography.bodySmall,
            color = IosTextSecondary,
        )
    }
}

@Composable
private fun ControlDock(
    onCancel: () -> Unit,
    onApply: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(Color(0xFF0B0B0D)),
    ) {
        HorizontalDivider(thickness = 0.5.dp, color = IosHairline)
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(IosCard)
                        .border(0.5.dp, IosHairline, RoundedCornerShape(14.dp))
                        .clickable(onClick = onCancel),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.glass_widget_cancel),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = IosTextPrimary,
                )
            }
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(IosButtonPrimary)
                        .clickable(onClick = onApply),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.glass_widget_apply),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = IosButtonPrimaryText,
                )
            }
        }
    }
}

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
