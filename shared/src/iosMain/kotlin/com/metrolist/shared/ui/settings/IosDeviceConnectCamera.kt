/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalForeignApi::class)

package com.metrolist.shared.ui.settings

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.AVFoundation.AVCaptureConnection
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVCaptureDeviceInput
import platform.AVFoundation.AVCaptureMetadataOutput
import platform.AVFoundation.AVCaptureMetadataOutputObjectsDelegateProtocol
import platform.AVFoundation.AVCaptureOutput
import platform.AVFoundation.AVCaptureSession
import platform.AVFoundation.AVCaptureSessionRuntimeErrorNotification
import platform.AVFoundation.AVCaptureVideoOrientationLandscapeLeft
import platform.AVFoundation.AVCaptureVideoOrientationLandscapeRight
import platform.AVFoundation.AVCaptureVideoOrientationPortrait
import platform.AVFoundation.AVCaptureVideoOrientationPortraitUpsideDown
import platform.AVFoundation.AVCaptureVideoPreviewLayer
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVMetadataMachineReadableCodeObject
import platform.AVFoundation.AVMetadataObjectTypeQRCode
import platform.AVFoundation.requestAccessForMediaType
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIInterfaceOrientationLandscapeLeft
import platform.UIKit.UIInterfaceOrientationLandscapeRight
import platform.UIKit.UIInterfaceOrientationPortrait
import platform.UIKit.UIInterfaceOrientationPortraitUpsideDown
import platform.UIKit.UIView
import platform.darwin.NSObject
import platform.darwin.dispatch_get_main_queue
import kotlin.coroutines.resume

@Composable
internal fun IosDeviceConnectCamera(onResult: (String?) -> Unit) {
    val result by rememberUpdatedState(onResult)
    val session = remember { AVCaptureSession() }
    val delegate =
        remember {
            object : NSObject(), AVCaptureMetadataOutputObjectsDelegateProtocol {
                override fun captureOutput(
                    output: AVCaptureOutput,
                    didOutputMetadataObjects: List<*>,
                    fromConnection: AVCaptureConnection,
                ) {
                    val code = didOutputMetadataObjects.singleOrNull() as? AVMetadataMachineReadableCodeObject
                    code?.stringValue?.let(result)
                }
            }
        }
    val camera =
        remember(session) {
            object : UIView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0)) {
                val preview = AVCaptureVideoPreviewLayer.layerWithSession(session)

                init {
                    clipsToBounds = true
                    preview.videoGravity = AVLayerVideoGravityResizeAspectFill
                    layer.addSublayer(preview)
                }

                override fun layoutSubviews() {
                    super.layoutSubviews()
                    preview.frame = bounds
                    val connection = preview.connection ?: return
                    if (!connection.supportsVideoOrientation) return
                    connection.videoOrientation =
                        when (window?.windowScene?.interfaceOrientation) {
                            UIInterfaceOrientationPortrait -> AVCaptureVideoOrientationPortrait
                            UIInterfaceOrientationPortraitUpsideDown -> AVCaptureVideoOrientationPortraitUpsideDown
                            UIInterfaceOrientationLandscapeLeft -> AVCaptureVideoOrientationLandscapeLeft
                            UIInterfaceOrientationLandscapeRight -> AVCaptureVideoOrientationLandscapeRight
                            else -> return
                        }
                }
            }
        }
    UIKitView(
        factory = { camera },
        modifier = Modifier.fillMaxWidth().aspectRatio(1f),
    )
    LaunchedEffect(session) {
        val granted =
            suspendCancellableCoroutine<Boolean> { continuation ->
                AVCaptureDevice.requestAccessForMediaType(AVMediaTypeVideo) { continuation.resume(it) }
            }
        if (!granted) return@LaunchedEffect result(null)
        val device = AVCaptureDevice.defaultDeviceWithMediaType(AVMediaTypeVideo) ?: return@LaunchedEffect result(null)
        val input = AVCaptureDeviceInput.deviceInputWithDevice(device, null) ?: return@LaunchedEffect result(null)
        val output = AVCaptureMetadataOutput()
        session.automaticallyConfiguresApplicationAudioSession = false
        if (!session.canAddInput(input)) return@LaunchedEffect result(null)
        session.addInput(input)
        camera.setNeedsLayout()
        if (!session.canAddOutput(output)) return@LaunchedEffect result(null)
        session.addOutput(output)
        if (AVMetadataObjectTypeQRCode !in output.availableMetadataObjectTypes) return@LaunchedEffect result(null)
        output.metadataObjectTypes = listOf(AVMetadataObjectTypeQRCode)
        output.setMetadataObjectsDelegate(delegate, dispatch_get_main_queue())
        val center = NSNotificationCenter.defaultCenter
        val observer =
            center.addObserverForName(AVCaptureSessionRuntimeErrorNotification, session, NSOperationQueue.mainQueue) { result(null) }
        try {
            withContext(Dispatchers.Default) { session.startRunning() }
            if (!session.running) return@LaunchedEffect result(null)
            awaitCancellation()
        } finally {
            center.removeObserver(observer)
            output.setMetadataObjectsDelegate(null, null)
            withContext(NonCancellable + Dispatchers.Default) { session.stopRunning() }
        }
    }
}
