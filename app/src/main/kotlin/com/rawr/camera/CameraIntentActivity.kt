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
 * would fight it for the camera. Opened on a locked phone (HyperOS's lock screen camera shortcut pointed at Rawr, a
 * ROM's double press while locked), it asks to unlock first and opens the viewfinder once unlocked; cancelled, nothing
 * opens. Rawr does not run over the lock screen (no secure mode: its gallery, settings and Renderer would be open).
 */
class CameraIntentActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CameraIntentRequest.mode = when (intent?.action) {
            MediaStore.INTENT_ACTION_VIDEO_CAMERA -> CaptureMode.Video
            else -> CaptureMode.Photo
        }
        val keyguard = getSystemService(android.app.KeyguardManager::class.java)
        val locked = keyguard?.isKeyguardLocked == true
        android.util.Log.i("RawrCamCapture", "CAMERA_INTENT action=${intent?.action} mode=${CameraIntentRequest.mode} locked=$locked")
        if (!locked) {
            openViewfinder()
            return
        }
        // Over the lock screen only to ask for the unlock; the viewfinder opens once it is done (Dec 12: launched by the
        // lock screen shortcut, the viewfinder opened behind the lock screen and the shortcut showed an empty screen).
        setShowWhenLocked(true)
        keyguard?.requestDismissKeyguard(this, object : android.app.KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() {
                android.util.Log.i("RawrCamCapture", "CAMERA_INTENT unlocked")
                openViewfinder()
            }

            override fun onDismissCancelled() {
                android.util.Log.i("RawrCamCapture", "CAMERA_INTENT unlock cancelled")
                CameraIntentRequest.mode = null
                finish()
            }

            override fun onDismissError() {
                android.util.Log.i("RawrCamCapture", "CAMERA_INTENT unlock error")
                CameraIntentRequest.mode = null
                finish()
            }
        })
    }

    private fun openViewfinder() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}

/** Rawr 17U fork: the mode a camera intent asked for, taken by MainActivity when it comes to the front. */
object CameraIntentRequest {
    @Volatile var mode: CaptureMode? = null

    fun take(): CaptureMode? = mode.also { mode = null }
}
