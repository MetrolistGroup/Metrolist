/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.theme

import android.app.LocaleManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocaleList
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.intl.LocaleList
import android.os.LocaleList as AndroidLocaleList
import android.provider.Settings as AndroidSystemSettings

@Composable
internal actual fun systemLocaleList(): LocaleList {
    val context = LocalContext.current
    val androidLocales =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context
                .getSystemService(LocaleManager::class.java)
                ?.systemLocales
                ?.takeUnless(AndroidLocaleList::isEmpty)
        } else {
            null
        } ?: Resources.getSystem().configuration.locales
    val tags =
        (0 until androidLocales.size())
            .map { androidLocales[it].toLanguageTag() }
            .filter { it.isNotBlank() && it != "und" }
    return if (tags.isEmpty()) LocalLocaleList.current else LocaleList(tags.map(::Locale))
}

@Composable
actual fun localeAwareSystemFontFamily(languageTag: String): FontFamily = FontFamily.Default

@Suppress("SameReturnValue")
actual class ThemeColorExtractor {
    actual fun extractSeedColor(image: Any): Color {
        val bitmap = image as? Bitmap ?: return DefaultThemeColor
        val source =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE) {
                bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return DefaultThemeColor
            } else {
                bitmap
            }
        try {
            val pixels = IntArray(source.width * source.height)
            source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
            return selectArtworkSeedColor(source.width, source.height) { x, y -> pixels[y * source.width + x] }
        } finally {
            if (source !== bitmap) source.recycle()
        }
    }

    actual fun isArtworkBright(image: Any): Boolean = false
}

@Composable
internal actual fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            AndroidSystemSettings.Global.getFloat(
                context.contentResolver,
                AndroidSystemSettings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }
}
