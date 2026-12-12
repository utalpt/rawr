package com.rawr.camera

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import com.rawr.camera.model.CaptureMode

/**
 * Rawr 17U fork (itzdfplayer's request on Telegram, Dec 12): Rawr as one of Android's camera apps. The system opens
 * the camera app for STILL_IMAGE_CAMERA (the double press on the power button, the lock screen's camera shortcut
 * once unlocked, "Open camera" in other apps) and VIDEO_CAMERA. This brings Rawr's viewfinder to the front in Photo
 * or Video, as GripAttachActivity does: a running Rawr's task comes to the front, never a second viewfinder that
 * would fight it for the camera. Not over the lock screen (STILL_IMAGE_CAMERA_SECURE needs a secure mode whose
 * gallery shows only that session's photos): there Android asks to unlock first.
 */
class CameraIntentActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CameraIntentRequest.mode = when (intent?.action) {
            MediaStore.INTENT_ACTION_VIDEO_CAMERA -> CaptureMode.Video
            else -> CaptureMode.Photo
        }
        android.util.Log.i("RawrCamCapture", "CAMERA_INTENT action=${intent?.action} mode=${CameraIntentRequest.mode}")
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}

/** Rawr 17U fork: the mode a camera intent asked for, taken by MainActivity when it comes to the front. */
object CameraIntentRequest {
    @Volatile var mode: CaptureMode? = null

    fun take(): CaptureMode? = mode.also { mode = null }
}
