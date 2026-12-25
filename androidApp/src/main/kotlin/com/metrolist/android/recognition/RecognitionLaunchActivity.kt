package com.metrolist.android.recognition

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import com.metrolist.android.MainActivity
import com.metrolist.shared.recognition.RecognitionStatus

@SuppressLint("CustomSplashScreen")
class RecognitionLaunchActivity : Activity() {
    override fun onResume() {
        super.onResume()
        // Microphone foreground services must start while the activity is visible.
        // When internal audio capture is needed, defer starting until MainActivity obtains MediaProjection consent.
        val status = MusicRecognitionService.status.value
        val isActive =
            RecognitionWidgetService.isActiveOrPending ||
                status is RecognitionStatus.Listening ||
                status is RecognitionStatus.Processing
        val isStoppingToggle = intent.action == RecognitionWidgetService.ACTION_TOGGLE && RecognitionWidgetService.isActiveOrPending
        if (MusicRecognitionService.hasRecordPermission(this) &&
            (isStoppingToggle || !MusicRecognitionService.shouldUseInternalAudio(this))
        ) {
            RecognitionWidgetService.start(
                this,
                if (intent.action == RecognitionWidgetService.ACTION_TOGGLE) {
                    RecognitionWidgetService.ACTION_TOGGLE
                } else {
                    RecognitionWidgetService.ACTION_START
                },
            )
        } else if (MusicRecognitionService.hasRecordPermission(this)) {
            if (!isActive) {
                MusicRecognitionService.requestLaunchStart()
            }
        } else {
            MusicRecognitionService.reset()
            // The screen's start asks for the microphone permission; nothing can be recording without it.
            MusicRecognitionService.requestScreenStart()
        }
        startActivity(
            Intent(this, MainActivity::class.java)
                .setAction(MainActivity.ACTION_RECOGNITION)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }
}
