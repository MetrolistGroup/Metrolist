/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.device_connect_qr_failed
import com.metrolist.shared.generated.resources.device_connect_qr_pair
import org.jetbrains.compose.resources.stringResource

@Composable
fun DeviceConnectQrCode(payload: String) {
    val matrix =
        remember(payload) {
            runCatching { QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 0, 0) }.getOrNull()
        }
    if (matrix == null) {
        Text(stringResource(Res.string.device_connect_qr_failed))
        return
    }
    Canvas(
        modifier = Modifier.sizeIn(maxWidth = 280.dp, maxHeight = 280.dp).aspectRatio(1f, matchHeightConstraintsFirst = true),
        contentDescription = stringResource(Res.string.device_connect_qr_pair),
    ) {
        drawRect(Color.White)
        // Keep module boundaries on whole pixels and preserve the encoder's quiet zone.
        val unit = (size.minDimension / matrix.width).toInt().coerceAtLeast(1)
        val start = (size.minDimension.toInt() - unit * matrix.width) / 2
        val block = Size(unit.toFloat(), unit.toFloat())
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                if (matrix[x, y]) drawRect(Color.Black, Offset((start + x * unit).toFloat(), (start + y * unit).toFloat()), block)
            }
        }
    }
}
