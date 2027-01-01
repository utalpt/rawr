package com.rawr.camera.burst

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.util.Log
import com.rawr.camera.model.DeviceSupport
import com.rawr.camera.renderer.RendererStore
import com.rawr.camera.settings.model.SettingsCatalog
import com.rawr.camera.settings.preferences.SettingsPreferencesStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * Rawr 17U fork (Paulo, Jan 1): the burst viewer's SAVE JPG. The chosen frame's DNG, in the app's cache, goes through the Renderer with
 * the camera's settings as they are now - look or film, and the photo frame - as the LOFIC photos do (lofic/LoficJpegQueue), one after
 * the other. Its exposure: cpp/renderer/BurstExposure.h.
 */
internal object BurstJpeg {
    /** [waiting]: frames still to come, the one being developed included. [done] counts the finished ones, for the viewer's message. */
    data class State(val waiting: Int = 0, val done: Int = 0, val name: String = "", val error: String = "")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lane = Mutex()
    private val mutableState = MutableStateFlow(State())
    val state: StateFlow<State> = mutableState.asStateFlow()

    /** Where a frame's DNG waits; left over from an app that was closed meanwhile, it is cleared. */
    fun folder(context: Context): File = File(context.cacheDir, "burst_jpg").apply {
        mkdirs()
        if (state.value.waiting == 0) listFiles()?.forEach { it.delete() }
    }

    /** Where a frame on its way to the Renderer stands until it has its own copy; the ones before are cleared. */
    fun editFolder(context: Context): File = File(context.cacheDir, "burst_edit").apply {
        mkdirs()
        val now = System.currentTimeMillis()
        listFiles()?.forEach { if (now - it.lastModified() > 120_000) it.delete() }
    }

    fun add(context: Context, dng: File) {
        val app = context.applicationContext
        mutableState.update { it.copy(waiting = it.waiting + 1) }
        scope.launch {
            lane.withLock {
                val began = android.os.SystemClock.uptimeMillis()
                val error = runCatching {
                    val store = RendererStore.get(app)
                    val settings = SettingsPreferencesStore.editor(app, SettingsCatalog.initialState().values)
                    // Another batch can start between the wait and the call, which then starts nothing: wait again.
                    do store.bulk.first { !it.running }
                    while (!store.renderAll(listOf(Uri.fromFile(dng) to dng.name)) { settings.values.first() })
                    val end = store.bulk.first { !it.running }
                    end.failed.firstOrNull()?.substringAfter(": ") ?: if (end.done > 0) "" else "stopped"
                }.getOrElse { it.message ?: "failed" }
                dng.delete()
                val name = dng.name.substringBefore(com.rawr.camera.renderer.BURST_JPEG) + ".jpg"
                Log.i("RawrBurst", "BURST_SAVE_JPG name=$name error=$error ms=${android.os.SystemClock.uptimeMillis() - began}")
                mutableState.update { State((it.waiting - 1).coerceAtLeast(0), it.done + 1, name, error) }
            }
        }
    }

    /**
     * What a saved frame's DNG says besides: the lens in 35 mm terms, the start of the recording, local time's offset, and where the
     * 17 Ultra's tele stood (0: another lens, or not known).
     */
    data class Still(val focal35: Int, val startedUnixMs: Long, val offsetMinutes: Int, val teleMm: Double = 0.0)

    fun still(context: Context, header: JSONObject, name: String): Still {
        val started = header.optLong("startedUnixMs", 0L)
        val offset = offsetMinutes(name, started)
        val lens = header.optJSONObject("snapshot")?.optString("lensId").orEmpty()
        if (DeviceSupport.isXiaomi17Ultra && lens.startsWith("tele", ignoreCase = true)) {
            // Its optics move from 75 to 100 mm; a file that does not say where they were gets no figure, rather than a guess.
            val mm = teleMm(lens, header.optDouble("teleZoomCode", 0.0))
            return Still((mm * (if (isIsz(lens)) 2.0 else 1.0)).roundToInt(), started, offset, mm)
        }
        val focal = header.optJSONObject("camera")?.optDouble("focalLengthMm", 0.0) ?: 0.0
        val size = runCatching {
            context.getSystemService(CameraManager::class.java).getCameraCharacteristics(header.optString("cameraId"))
                .get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        }.getOrNull()
        return Still(focal35(focal, size?.let { hypot(it.width, it.height).toDouble() } ?: 0.0, isIsz(lens)), started, offset)
    }

    private fun isIsz(lens: String) = lens.contains("ISZ", ignoreCase = true)

    /** The tele's position from the camera's own code for it (TeleOpticalZoom.code); "Tele ISZ" stays at 100 mm. 0: not known. */
    fun teleMm(lens: String, code: Double): Double = when {
        lens == "Tele ISZ" -> 100.0
        code in 3.19..4.31 -> (75.0 + (code - 3.2) / 0.044).coerceIn(75.0, 100.0)
        else -> 0.0
    }

    /** Full frame's diagonal (43.27 mm) over the sensor's; an in-sensor zoom lens uses half of it each way. 0: unknown. */
    fun focal35(focalMm: Double, diagonalMm: Double, inSensorZoom: Boolean): Int =
        if (focalMm <= 0.0 || diagonalMm <= 0.0) 0
        else (focalMm * 43.27 / diagonalMm * (if (inSensorZoom) 2.0 else 1.0)).roundToInt()

    /** The recording's name is in the local time it was made in, wherever the phone is now; else the phone's own. */
    fun offsetMinutes(name: String, startedUnixMs: Long): Int {
        val here = TimeZone.getDefault().getOffset(startedUnixMs) / 60_000
        val stamp = Regex("[0-9]{8}_[0-9]{6}").find(name)?.value ?: return here
        val local = runCatching {
            SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(stamp)?.time
        }.getOrNull() ?: return here
        val minutes = ((local - startedUnixMs) / 900_000.0).roundToInt() * 15
        return if (minutes in -14 * 60..14 * 60) minutes else here
    }
}
