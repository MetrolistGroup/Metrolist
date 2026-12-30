package com.metrolist.shared.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.metrolist.shared.settings.MiniPlayerBackground
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.theme.getGradientColors
import com.metrolist.shared.ui.theme.rememberArtworkSeedColor
import com.metrolist.shared.ui.utils.LocalContentBackdrop
import com.metrolist.shared.ui.utils.artworkBlur
import com.metrolist.shared.ui.utils.supportsNativeBlur

/** A cover or gradient lets this much of itself cover the blurred content behind the player. */
private const val BACKGROUND_OVER_BACKDROP_ALPHA = 0.65f

/** Whether text on the background is white in every theme. */
val MiniPlayerBackground.isDark: Boolean
    get() = this != MiniPlayerBackground.DEFAULT

/** The background to draw for a song, which can only blur a cover it has. */
fun MiniPlayerBackground.forArtwork(url: String?): MiniPlayerBackground =
    if (this == MiniPlayerBackground.BLURRED_ARTWORK && url == null) MiniPlayerBackground.DEFAULT else this

@Composable
fun miniPlayerContainerColor(
    background: MiniPlayerBackground,
    themedColor: Color,
): Color =
    when {
        background == MiniPlayerBackground.SOLID_BLACK -> Color.Black

        // White text needs a dark base where bright content shows through a translucent cover or gradient.
        background.isDark && LocalContentBackdrop.current != null -> Color.Black

        else -> themedColor
    }

/** Keeps a cover or gradient translucent while the player shows the content behind it. */
@Composable
fun Modifier.miniPlayerBackgroundOverBackdrop(): Modifier =
    if (LocalContentBackdrop.current == null) this else alpha(BACKGROUND_OVER_BACKDROP_ALPHA)

/** Draws the cover or gradient of [background]. The container color covers the other two styles. */
@Composable
fun MiniPlayerBackgroundImage(
    background: MiniPlayerBackground,
    artworkUrl: String?,
    active: Boolean,
    containerColor: Color,
    modifier: Modifier = Modifier,
) {
    when (background) {
        MiniPlayerBackground.BLURRED_ARTWORK -> {
            Box(modifier.miniPlayerBackgroundOverBackdrop()) {
                if (supportsNativeBlur()) {
                    AsyncImage(
                        url = artworkUrl,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize().artworkBlur(24.dp, containerColor),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    BlurredArtworkBackground(
                        url = artworkUrl,
                        modifier = Modifier.fillMaxSize(),
                        blurRadiusPx = with(LocalDensity.current) { 24.dp.toPx() },
                        crossfade = true,
                    )
                }
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)))
            }
        }

        MiniPlayerBackground.GRADIENT -> {
            val seedColor = (if (active) rememberArtworkSeedColor(artworkUrl) else null) ?: MaterialTheme.colorScheme.primary
            val colors = remember(seedColor) { getGradientColors(seedColor) }
            Box(
                modifier
                    .miniPlayerBackgroundOverBackdrop()
                    .background(Brush.horizontalGradient(colors))
                    .background(Color.Black.copy(alpha = 0.2f)),
            )
        }

        MiniPlayerBackground.DEFAULT, MiniPlayerBackground.SOLID_BLACK -> {}
    }
}
