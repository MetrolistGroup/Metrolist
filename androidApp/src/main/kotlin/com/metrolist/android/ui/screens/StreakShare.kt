package com.metrolist.android.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.metrolist.android.utils.shareImage
import com.metrolist.shared.generated.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import timber.log.Timber

private const val CARD_WIDTH = 1080
private const val CARD_HEIGHT = 1350

/** Draws the shareable streak card straight onto a bitmap, so it does not depend on what is on screen. */
internal fun renderStreakShareBitmap(
    days: Int,
    title: String,
    daysLabel: String,
    brand: String,
): Bitmap {
    val w = CARD_WIDTH.toFloat()
    val h = CARD_HEIGHT.toFloat()
    val bitmap = Bitmap.createBitmap(CARD_WIDTH, CARD_HEIGHT, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    paint.shader =
        LinearGradient(
            0f,
            0f,
            0f,
            h,
            intArrayOf(0xFF2A1208.toInt(), 0xFF140A12.toInt(), 0xFF0B0B10.toInt()),
            null,
            Shader.TileMode.CLAMP,
        )
    canvas.drawRect(0f, 0f, w, h, paint)

    paint.shader = RadialGradient(w / 2f, 520f, 520f, 0x66FF7A1A, 0x00FF7A1A, Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, w, h, paint)
    paint.shader = null

    paint.textAlign = Paint.Align.CENTER
    paint.color = 0xCCFFFFFF.toInt()
    paint.typeface = Typeface.DEFAULT_BOLD
    paint.textSize = 56f
    canvas.drawText(title, w / 2f, 170f, paint)

    paint.textSize = 300f
    canvas.drawText("🔥", w / 2f, 560f, paint)

    paint.color = 0xFFFFFFFF.toInt()
    paint.textSize = 300f
    canvas.drawText(days.toString(), w / 2f, 880f, paint)

    paint.color = 0xCCFFFFFF.toInt()
    paint.typeface = Typeface.DEFAULT
    paint.textSize = 64f
    canvas.drawText(daysLabel, w / 2f, 980f, paint)

    paint.color = 0x99FFFFFF.toInt()
    paint.typeface = Typeface.DEFAULT_BOLD
    paint.textSize = 48f
    canvas.drawText(brand, w / 2f, 1240f, paint)
    return bitmap
}

@Composable
internal fun StreakShareButton(
    days: Int,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cardTitle = stringResource(Res.string.streak_share_card_title)
    val daysLabel = stringResource(Res.string.streak_days_in_row)
    val chooser = stringResource(Res.string.streak_share_chooser)
    FilledTonalButton(
        modifier = modifier.fillMaxWidth(),
        onClick = {
            scope.launch {
                try {
                    val bitmap = renderStreakShareBitmap(days, cardTitle, daysLabel, "Donnify")
                    shareImage(context, bitmap.asImageBitmap(), chooser)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Failed to share streak card")
                }
            }
        },
    ) {
        Text(stringResource(Res.string.streak_share_button))
    }
}
