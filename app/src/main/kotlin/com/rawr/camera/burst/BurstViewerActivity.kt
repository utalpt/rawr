package com.rawr.camera.burst

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rawr.camera.i18n.tr
import com.rawr.camera.ui.CaptureColors
import com.rawr.camera.ui.CaptureFlat
import com.rawr.camera.ui.CapturePalette
import com.rawr.camera.ui.CaptureTheme
import com.rawr.camera.ui.flatPanel
import com.rawr.camera.video.RawVideoConversion
import com.rawr.camera.video.RawVideoConvertNative
import java.io.File
import java.util.concurrent.Executors
import org.json.JSONObject

/**
 * Rawr 17U fork: the burst viewer (DRIVE on BURST; burst/BurstDrive). Lists the bursts (the *_BURST.rraw files in
 * Documents/Rawr RAW) and, since Dec 14, the RAW videos (the same .rraw; marked RAW VIDEO, deleted only after asking),
 * and, in one, shows every frame as a quick look decoded straight from the file (no file per
 * frame, nothing developed at capture): a strip of small pictures, the chosen frame larger, and SAVE DNG for the
 * chosen frame (into DCIM/Camera, compressed or not as Settings > Video's CinemaDNG option says) or SAVE JPG
 * (BurstJpeg: with the camera's look or film and its photo frame), or EDIT to open it in the Renderer. In the list, holding one selects it and taps add
 * others, to delete them together (Paulo, Jan 1). The quick look is
 * not a development: levels, white balance, the camera's matrix and a brightness for the screen.
 */
class BurstViewerActivity : ComponentActivity() {
    private data class Open(val clip: RawVideoConversion.Clip, val handle: Long, val frames: Int, val rotation: Int,
                            val fps: Int)

    // One worker: the reader behind a handle is used by one thread at a time.
    private val worker = Executors.newSingleThreadExecutor()
    private var clips by mutableStateOf<List<RawVideoConversion.Clip>>(emptyList())
    private var open by mutableStateOf<Open?>(null)
    private var selected by mutableIntStateOf(0)
    private var large by mutableStateOf<Bitmap?>(null)
    private var busy by mutableStateOf("")
    // The merge's range: frames A to B (both in), set from the chosen frame.
    private var rangeA by mutableIntStateOf(0)
    private var rangeB by mutableIntStateOf(0)
    private var thumbMs = 0L
    private var thumbCount = 0
    private val small = mutableStateMapOf<Int, Bitmap>()
    private val covers = mutableStateMapOf<String, Bitmap>()
    private val asked = HashSet<Int>()
    // The list: names chosen to be deleted together; empty: none, a tap opens.
    private var chosen by mutableStateOf<Set<String>>(emptySet())
    private class Question(val text: String, val yes: () -> Unit)
    private var question by mutableStateOf<Question?>(null)
    // The list stays where it was while a burst is open (Paulo, Jan 1); [last] is the one seen last, outlined in it.
    private val list = LazyListState()
    private var last by mutableStateOf("")
    private val coverAsked = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile private var generation = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { CaptureTheme { Screen() } }
        refresh()
    }

    override fun onDestroy() {
        val current = open
        open = null
        ++generation
        worker.execute { current?.let { RawVideoConvertNative.nativeClose(it.handle) } }
        worker.shutdown()
        super.onDestroy()
    }

    private fun refresh() {
        worker.execute {
            // Rawr 17U fork (Paulo, Dec 14): the RAW videos too (the same .rraw), to look at and save single frames.
            val found = RawVideoConversion.clips(this)
            runOnUiThread {
                clips = found
                chosen = chosen intersect found.map { it.name }.toSet()
            }
        }
    }

    private fun listed(name: String) = list.layoutInfo.visibleItemsInfo.any { it.key == name }

    /** A row's picture, read when the row comes into view (only the newest 40 had one); rows scrolled past are skipped. */
    private fun askCover(clip: RawVideoConversion.Clip) {
        if (covers.containsKey(clip.name) || !coverAsked.add(clip.name)) return
        worker.execute {
            val bitmap = if (open != null || !listed(clip.name)) null else runCatching {
                val handle = openHandle(clip) ?: return@runCatching null
                try {
                    val info = JSONObject(RawVideoConvertNative.nativeInfo(handle.first))
                    bitmapOf(handle.first, 0, 3, info.optJSONObject("header")?.optInt("rotationDegrees") ?: 0)
                } finally {
                    RawVideoConvertNative.nativeClose(handle.first)
                }
            }.getOrNull()
            coverAsked.remove(clip.name)
            if (bitmap != null) runOnUiThread {
                if (covers.size >= MAX_COVERS) covers.keys.filterNot { listed(it) }.forEach { covers.remove(it) }
                covers[clip.name] = bitmap
            }
        }
    }

    /** The reader's handle and its DNG count, set up as the CinemaDNG conversion sets it up. */
    private fun openHandle(clip: RawVideoConversion.Clip): Pair<Long, Int>? {
        val fd = contentResolver.openFileDescriptor(clip.uri, "r")?.detachFd() ?: return null
        val handle = RawVideoConvertNative.nativeOpen(fd)
        if (handle == 0L) return null
        val info = JSONObject(RawVideoConvertNative.nativeInfo(handle))
        val timeline = JSONObject(RawVideoConversion.setup(handle, info.optJSONObject("header") ?: JSONObject()))
        return handle to timeline.optInt("outputs", info.optInt("frames"))
    }

    private fun bitmapOf(handle: Long, index: Int, shift: Int, rotation: Int): Bitmap? {
        val data = RawVideoConvertNative.nativeThumbnail(handle, index, shift)
        if (data.size < 3) return null
        val w = data[0]
        val h = data[1]
        if (w <= 0 || h <= 0 || data.size < 2 + w * h) return null
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(data, 2, w, 0, 0, w, h)
        val turn = ((rotation % 360) + 360) % 360
        if (turn == 0) return bitmap
        return Bitmap.createBitmap(bitmap, 0, 0, w, h, Matrix().apply { postRotate(turn.toFloat()) }, true)
    }

    private fun openBurst(clip: RawVideoConversion.Clip) {
        busy = "Opening"
        val mine = ++generation
        worker.execute {
            val result = runCatching {
                val handle = openHandle(clip) ?: return@runCatching null
                val header = JSONObject(RawVideoConvertNative.nativeInfo(handle.first)).optJSONObject("header") ?: JSONObject()
                BurstJpeg.still(this, header, clip.name).let {
                    RawVideoConvertNative.nativeStill(handle.first, it.focal35, it.startedUnixMs, it.offsetMinutes, it.teleMm)
                }
                Open(clip, handle.first, handle.second, header.optInt("rotationDegrees"), header.optInt("fps", 30))
            }.getOrNull()
            runOnUiThread {
                busy = ""
                if (result == null) {
                    Toast.makeText(this, tr("Could not open the burst"), Toast.LENGTH_LONG).show()
                } else if (mine != generation) {
                    worker.execute { RawVideoConvertNative.nativeClose(result.handle) }
                } else {
                    // From one burst straight to another: the one on screen until now.
                    open?.let { before -> worker.execute { RawVideoConvertNative.nativeClose(before.handle) } }
                    last = clip.name
                    small.clear()
                    asked.clear()
                    large = null
                    selected = 0
                    rangeA = 0
                    rangeB = (result.frames - 1).coerceAtLeast(0)
                    open = result
                    select(0)
                }
            }
        }
    }

    /** The next (+1) or previous (-1) burst or RAW video of the list. */
    private fun step(by: Int) {
        val current = open ?: return
        if (busy.isNotEmpty()) return
        val at = clips.indexOfFirst { it.name == current.clip.name }
        if (at >= 0) clips.getOrNull(at + by)?.let { openBurst(it) }
    }

    private fun closeBurst() {
        val current = open ?: return
        open = null
        ++generation
        small.clear()
        asked.clear()
        large = null
        worker.execute { RawVideoConvertNative.nativeClose(current.handle) }
        refresh()
    }

    private fun select(index: Int) {
        val current = open ?: return
        selected = index
        val mine = generation
        worker.execute {
            if (mine != generation || selected != index) return@execute
            val bitmap = runCatching { bitmapOf(current.handle, index, 1, current.rotation) }.getOrNull()
            runOnUiThread { if (mine == generation && selected == index) large = bitmap }
        }
    }

    /** A RAW video (Settings > Video > Codec: RAW), not a burst. */
    private fun isVideo(clip: RawVideoConversion.Clip) = !clip.name.contains("_BURST")

    private fun askSmall(index: Int) {
        val current = open ?: return
        if (!asked.add(index)) return
        val mine = generation
        worker.execute {
            if (mine != generation) return@execute
            val began = android.os.SystemClock.uptimeMillis()
            val bitmap = runCatching { bitmapOf(current.handle, index, 3, current.rotation) }.getOrNull() ?: return@execute
            thumbMs += android.os.SystemClock.uptimeMillis() - began
            if (++thumbCount % 10 == 0) android.util.Log.i("RawrBurst", "BURST_THUMBS count=$thumbCount avgMs=${thumbMs / thumbCount}")
            runOnUiThread {
                if (mine != generation) return@runOnUiThread
                small[index] = bitmap
                // A RAW video can hold thousands of frames: keep the small pictures near this one (each ~0.8 MB),
                // the others are decoded again when the strip comes back to them.
                if (small.size > MAX_SMALL) {
                    small.keys.filter { kotlin.math.abs(it - index) > MAX_SMALL / 2 }.forEach {
                        small.remove(it)
                        asked.remove(it)
                    }
                }
            }
        }
    }

    private fun saveDng(index: Int) {
        val current = open ?: return
        if (busy.isNotEmpty()) return
        busy = "Saving"
        val mine = generation
        worker.execute {
            val name = current.clip.name.removeSuffix(".rraw") + "_" + (index + 1).toString().padStart(3, '0') + ".dng"
            val error = runCatching {
                if (mine != generation) return@runCatching "closed"
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/x-adobe-dng")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/Camera")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@runCatching "no file"
                val message = contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                    RawVideoConvertNative.nativeDng(current.handle, index, pfd.fd, RawVideoConversion.compressed(this))
                } ?: "no file"
                if (message.isEmpty()) {
                    contentResolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                } else {
                    contentResolver.delete(uri, null, null)
                }
                message
            }.getOrElse { it.message ?: "failed" }
            android.util.Log.i("RawrBurst", "BURST_SAVE_DNG frame=${index + 1} name=$name error=$error")
            runOnUiThread {
                busy = ""
                Toast.makeText(this, if (error.isEmpty()) tr("Saved to DCIM/Camera") + ": $name" else tr("Could not save") + ": $error",
                    Toast.LENGTH_LONG).show()
            }
        }
    }

    /**
     * The chosen frame with the camera's look or film and its photo frame: a JPEG into DCIM/Camera (BurstJpeg), or [edit]: open in the
     * Renderer with the same recipe, which keeps a copy of its own; no DNG goes to the gallery.
     */
    private fun develop(index: Int, edit: Boolean) {
        val current = open ?: return
        if (busy.isNotEmpty()) return
        busy = if (edit) "Opening" else "Saving"
        // Leaving the burst meanwhile is fine: its file is closed on this same thread, after this.
        worker.execute {
            val name = current.clip.name.removeSuffix(".rraw") + "_" + (index + 1).toString().padStart(3, '0') +
                com.rawr.camera.renderer.BURST_JPEG + ".dng"
            val dng = runCatching { File(if (edit) BurstJpeg.editFolder(this) else BurstJpeg.folder(this), name) }.getOrNull()
            val error = if (dng == null) "no folder" else runCatching {
                android.os.ParcelFileDescriptor.open(dng, android.os.ParcelFileDescriptor.MODE_CREATE or
                    android.os.ParcelFileDescriptor.MODE_READ_WRITE or android.os.ParcelFileDescriptor.MODE_TRUNCATE).use { pfd ->
                    RawVideoConvertNative.nativeDng(current.handle, index, pfd.fd, true)
                }
            }.getOrElse { it.message ?: "failed" }
            if (error.isEmpty() && dng != null) { if (!edit) BurstJpeg.add(this, dng) } else dng?.delete()
            runOnUiThread {
                busy = ""
                if (error.isNotEmpty()) Toast.makeText(this, tr("Could not save") + ": $error", Toast.LENGTH_LONG).show()
                else if (edit && dng != null && !isFinishing) startActivity(Intent(Intent.ACTION_EDIT)
                    .setClass(this, com.rawr.camera.renderer.RendererActivity::class.java)
                    .setDataAndType(android.net.Uri.fromFile(dng), "image/x-adobe-dng"))
            }
        }
    }

    /** Frames A to B merged into one DNG in DCIM/Camera: [combine] 3 = STACK (aligned average), 2 = TRAILS (lighten). */
    private fun merge(combine: Int) {
        val current = open ?: return
        if (busy.isNotEmpty()) return
        val first = minOf(rangeA, rangeB)
        val count = (maxOf(rangeA, rangeB) - first + 1).coerceAtMost(MAX_MERGE)
        if (count < 2) {
            Toast.makeText(this, tr("Set A and B on two different frames first"), Toast.LENGTH_LONG).show()
            return
        }
        busy = "Merging"
        val mine = generation
        worker.execute {
            val kind = if (combine == 2) "TRAILS" else "STACK"
            val name = current.clip.name.removeSuffix(".rraw") + "_${kind}_" + (first + 1).toString().padStart(3, '0') +
                "-" + (first + count).toString().padStart(3, '0') + ".dng"
            val began = android.os.SystemClock.uptimeMillis()
            var report = ""
            val error = runCatching {
                if (mine != generation) return@runCatching "closed"
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/x-adobe-dng")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/Camera")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@runCatching "no file"
                val answer = contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                    RawVideoConvertNative.nativeMerge(current.handle, first, count, combine, pfd.fd)
                } ?: "no file|"
                val message = answer.substringBefore('|')
                report = answer.substringAfter('|', "")
                if (message.isEmpty()) {
                    contentResolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                } else {
                    contentResolver.delete(uri, null, null)
                }
                message
            }.getOrElse { it.message ?: "failed" }
            android.util.Log.i("RawrBurst", "BURST_MERGE kind=$kind first=${first + 1} count=$count name=$name error=$error " +
                "$report wallMs=${android.os.SystemClock.uptimeMillis() - began}")
            runOnUiThread {
                busy = ""
                Toast.makeText(this, if (error.isEmpty()) tr("Saved to DCIM/Camera") + ": $name" else tr("Could not save") + ": $error",
                    Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun deleteBurst() {
        val current = open ?: return
        // Asked once (Paulo, Jan 1): the key stands in the row of the one that goes to the next burst.
        question = Question(tr(if (isVideo(current.clip)) "Delete this RAW video?" else "Delete this burst?") + "\n" +
            "%.0f MB".format(java.util.Locale.ROOT, current.clip.bytes / 1e6)) { deleteNow(current) }
    }

    private fun deleteNow(current: Open) {
        if (open?.clip?.name != current.clip.name) return
        closeBurst()
        worker.execute {
            runCatching { contentResolver.delete(current.clip.uri, null, null) }
            android.util.Log.i("RawrBurst", "BURST_DELETED ${current.clip.name}")
            refresh()
        }
    }

    /** The chosen bursts and RAW videos, after one question. */
    private fun deleteChosen() {
        val going = clips.filter { it.name in chosen }
        if (going.isEmpty()) return
        val videos = going.count { isVideo(it) }
        question = Question(tr("Delete the selected files?") + "\n" + sizeOf(going) +
            if (videos > 0) " · $videos ${tr("RAW VIDEO")}" else "") {
            chosen = emptySet()
            worker.execute {
                val left = going.count { clip ->
                    runCatching { contentResolver.delete(clip.uri, null, null) }.getOrDefault(0) <= 0
                }
                android.util.Log.i("RawrBurst", "BURST_DELETED_MANY files=${going.size} left=$left")
                if (left > 0) runOnUiThread {
                    Toast.makeText(this, "$left ${tr("could not be deleted")}", Toast.LENGTH_LONG).show()
                }
                refresh()
            }
        }
    }

    private fun sizeOf(files: List<RawVideoConversion.Clip>): String {
        val bytes = files.sumOf { it.bytes }
        return "${files.size} · " + if (bytes >= 1e9) "%.1f GB".format(java.util.Locale.ROOT, bytes / 1e9)
            else "%.0f MB".format(java.util.Locale.ROOT, bytes / 1e6)
    }

    @Composable
    private fun Screen() {
        val current = open
        val jpegs by BurstJpeg.state.collectAsState()
        // One message per finished JPEG; what finished before the viewer opened is not news.
        var told by remember { mutableIntStateOf(jpegs.done) }
        LaunchedEffect(jpegs.done) {
            if (jpegs.done == told) return@LaunchedEffect
            told = jpegs.done
            Toast.makeText(this@BurstViewerActivity, if (jpegs.error.isEmpty()) tr("Saved to DCIM/Camera") + ": ${jpegs.name}"
                else tr("Could not save") + ": ${jpegs.error}", Toast.LENGTH_LONG).show()
        }
        question?.let { asked ->
            androidx.compose.ui.window.Dialog(onDismissRequest = { question = null }) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(CaptureColors.Background)
                    .border(1.dp, Color.White.copy(alpha = .12f), RoundedCornerShape(18.dp)).padding(18.dp)) {
                    Text(asked.text, color = Color.White, fontSize = 15.sp, lineHeight = 22.sp)
                    Spacer(Modifier.height(18.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Key(Modifier.weight(1f), label = "BACK") { question = null }
                        Key(Modifier.weight(1f), BurstIcons.Delete, "DELETE") {
                            question = null
                            asked.yes()
                        }
                    }
                }
            }
        }
        BackHandler(enabled = current != null || chosen.isNotEmpty()) { if (current != null) closeBurst() else chosen = emptySet() }
        Column(Modifier.fillMaxSize().background(CaptureColors.Background).systemBarsPadding().padding(12.dp)) {
            Row(Modifier.fillMaxWidth().height(KEY_HEIGHT), verticalAlignment = Alignment.CenterVertically) {
                Key(icon = BurstIcons.Back, description = "BACK") {
                    if (current != null) closeBurst() else if (chosen.isNotEmpty()) chosen = emptySet() else finish()
                }
                if (current != null) {
                    Spacer(Modifier.weight(1f))
                    Key(icon = BurstIcons.Previous, description = "Previous") { step(-1) }
                    Title("${clips.indexOfFirst { it.name == current.clip.name } + 1} / ${clips.size}")
                    Key(icon = BurstIcons.Next, description = "Next") { step(1) }
                    Spacer(Modifier.weight(1f))
                    Key(icon = BurstIcons.Delete, description = "DELETE") { deleteBurst() }
                } else {
                    Title(if (chosen.isEmpty()) tr("Bursts") else sizeOf(clips.filter { it.name in chosen }))
                    Spacer(Modifier.weight(1f))
                    when {
                        busy.isNotEmpty() -> Text(tr(busy), color = CaptureColors.Accent, fontSize = 13.sp)
                        chosen.isNotEmpty() -> Key(icon = BurstIcons.Delete, description = "DELETE") { deleteChosen() }
                        clips.isNotEmpty() -> Text(tr("Hold one to select"), color = CaptureColors.TextSecondary, fontSize = 12.sp)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (current == null) BurstList() else BurstFrames(current, jpegs.waiting)
        }
    }

    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Composable
    private fun BurstList() {
        if (clips.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(tr("No bursts yet. In Photo, set DRIVE to BURST and tap the shutter."), color = CaptureColors.TextSecondary, fontSize = 14.sp)
            }
            return
        }
        // Back from a burst reached with « »: where it is in the list, if out of view.
        LaunchedEffect(Unit) {
            val at = clips.indexOfFirst { it.name == last }
            if (at >= 0 && !listed(last)) list.scrollToItem((at - 2).coerceAtLeast(0))
        }
        LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(clips, key = { it.name }) { clip ->
                LaunchedEffect(clip.name) {
                    kotlinx.coroutines.delay(80) // a row scrolled past is gone by then
                    askCover(clip)
                }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CaptureFlat.fill(CaptureColors.Chip))
                        .border(2.dp, if (clip.name in chosen) CaptureColors.Accent
                            else if (clip.name == last) Color(0xFF6C8CD5) else Color.Transparent, RoundedCornerShape(12.dp))
                        .combinedClickable(onLongClick = { chosen = chosen.flipped(clip.name) }) {
                            if (chosen.isEmpty()) openBurst(clip) else chosen = chosen.flipped(clip.name)
                        }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(84.dp, 64.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black)) {
                        covers[clip.name]?.let {
                            Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(clip.name.removeSuffix(".rraw").removeSuffix("_BURST").removePrefix("RAWR_"),
                            color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text((if (isVideo(clip)) tr("RAW VIDEO") + " · " else "") +
                            "%.0f MB".format(java.util.Locale.ROOT, clip.bytes / 1e6), color = CaptureColors.TextSecondary, fontSize = 12.sp)
                    }
                }
            }
        }
    }

    @Composable
    private fun BurstFrames(current: Open, jpegs: Int) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(12.dp)).background(Color.Black),
                contentAlignment = Alignment.Center) {
                val picture = large ?: small[selected]
                if (picture != null) Image(picture.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                @Composable fun note(text: String, color: Color, where: Alignment) = Text(text, color = color, fontSize = 13.sp,
                    modifier = Modifier.align(where).padding(8.dp)
                        .background(Color.Black.copy(alpha = .55f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
                note("${selected + 1} / ${current.frames} · ${current.fps} fps", Color.White, Alignment.TopStart)
                if (busy.isNotEmpty()) note(tr(busy), CaptureColors.Accent, Alignment.TopEnd)
                else if (jpegs > 0) note("JPG · $jpegs", CaptureColors.Accent, Alignment.TopEnd)
                if (selected > 0) Key(Modifier.align(Alignment.CenterStart).padding(8.dp), BurstIcons.FrameBack, overPicture = true,
                    description = "Previous") { select(selected - 1) }
                if (selected < current.frames - 1) Key(Modifier.align(Alignment.CenterEnd).padding(8.dp), BurstIcons.FrameNext,
                    overPicture = true, description = "Next") { select(selected + 1) }
            }
            Spacer(Modifier.height(8.dp))
            val strip = androidx.compose.runtime.key(current.handle) { rememberLazyListState() }
            LaunchedEffect(selected) {  // the arrows went out of the strip's view
                val seen = strip.layoutInfo.visibleItemsInfo
                if (seen.isNotEmpty() && selected !in seen.first().index + 1 until seen.last().index) strip.animateScrollToItem((selected - 1).coerceAtLeast(0))
            }
            LazyRow(state = strip, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.height(72.dp)) {
                items((0 until current.frames).toList(), key = { it }) { index ->
                    LaunchedEffect(index, current.handle) { askSmall(index) }
                    Box(
                        Modifier.size(96.dp, 72.dp).clip(RoundedCornerShape(6.dp)).background(CaptureFlat.fill(CaptureColors.Chip))
                            .border(2.dp, if (index == selected) CaptureColors.Accent
                                else if (index in minOf(rangeA, rangeB)..maxOf(rangeA, rangeB)) Color(0xFF6C8CD5)
                                else Color.Transparent, RoundedCornerShape(6.dp))
                            .clickable { select(index) }
                    ) {
                        small[index]?.let {
                            Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            // The merge: A and B mark the range on the chosen frame (blue in the strip); STACK and TRAILS merge it.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Key(Modifier.weight(1f), label = "A ${rangeA + 1}") { rangeA = selected }
                Key(Modifier.weight(1f), label = "B ${rangeB + 1}") { rangeB = selected }
                Key(Modifier.weight(1f), label = "TRAILS") { merge(2) }
                Key(Modifier.weight(1f), label = "STACK") { merge(3) }
            }
            Spacer(Modifier.height(8.dp))
            // The chosen frame: into the Renderer, or saved.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Key(Modifier.weight(1f), BurstIcons.Edit, "EDIT") { develop(selected, edit = true) }
                Key(Modifier.weight(1f), BurstIcons.Dng, "DNG", description = "SAVE DNG") { saveDng(selected) }
                Key(Modifier.weight(1f), BurstIcons.Jpg, "JPG", description = "SAVE JPG") { develop(selected, edit = false) }
            }
        }
    }

    @Composable
    private fun Title(text: String) = Text(text, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
        modifier = Modifier.padding(horizontal = 12.dp))

    /** Every key of the viewer: one look, the theme's (Paulo, Jan 1) - the capture screen's surface and shape, the icon in the accent. */
    @Composable
    private fun Key(modifier: Modifier = Modifier, icon: ImageVector? = null, label: String = "", overPicture: Boolean = false,
                    description: String = label, onClick: () -> Unit) {
        val shape = CapturePalette.shape(12.dp)
        val said = tr(description)
        Row(
            modifier.height(KEY_HEIGHT).then(if (label.isEmpty()) Modifier.width(KEY_HEIGHT) else Modifier).clip(shape)
                .flatPanel(CaptureFlat.fill(CaptureColors.Chip), shape, overPicture)
                .border(1.dp, Color.White.copy(alpha = .08f), shape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = said },
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = CaptureColors.Accent)
            if (icon != null && label.isNotEmpty()) Spacer(Modifier.width(7.dp))
            if (label.isNotEmpty()) Text(tr(label), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, softWrap = false)
        }
    }

    private fun Set<String>.flipped(name: String) = if (name in this) this - name else this + name

    companion object {
        private val KEY_HEIGHT = 46.dp

        /** Small pictures kept around the one being looked at. */
        private const val MAX_SMALL = 160

        /** List pictures kept (under 1 MB each). */
        private const val MAX_COVERS = 120

        /** Most frames in one merge (time, not memory: the stacker works in strips). */
        const val MAX_MERGE = 100

        fun open(context: Context) {
            context.startActivity(Intent(context, BurstViewerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
