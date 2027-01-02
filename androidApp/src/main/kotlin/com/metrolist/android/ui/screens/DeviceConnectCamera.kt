/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DefaultDecoderFactory

@Composable
internal fun DeviceConnectCamera(onResult: (String?) -> Unit) {
    var granted by remember { mutableStateOf(false) }
    val request =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (it) granted = true else onResult(null)
        }
    LaunchedEffect(Unit) { request.launch(Manifest.permission.CAMERA) }
    if (!granted) return

    val context = LocalContext.current
    val result by rememberUpdatedState(onResult)
    val camera =
        remember(context) {
            BarcodeView(context).apply {
                decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
                addStateListener(
                    object : CameraPreview.StateListener {
                        override fun cameraError(error: Exception) = result(null)

                        override fun previewSized() = Unit

                        override fun previewStarted() = Unit

                        override fun previewStopped() = Unit

                        override fun cameraClosed() = Unit
                    },
                )
            }
        }
    AndroidView(factory = { camera }, modifier = Modifier.fillMaxWidth().aspectRatio(1f))
    LifecycleResumeEffect(camera) {
        camera.decodeSingle { result(it.text) }
        camera.resume()
        onPauseOrDispose {
            camera.stopDecoding()
            camera.pause()
        }
    }
}
