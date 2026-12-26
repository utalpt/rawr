package com.rawr.camera.ui

import com.rawr.camera.i18n.tr

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rawr.camera.architecture.CaptureQuickEvent
import com.rawr.camera.model.HIGHLIGHT_THRESHOLD_DEFAULT
import com.rawr.camera.model.HighlightQuickMode
import com.rawr.camera.model.ViewfinderQuickState
import com.rawr.camera.settings.model.CaptureSharpeningLevel
import com.rawr.camera.settings.model.LookSettings
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** A value of the strip that is dragged: its scale and what setting it does. */
internal class TuneScale(
    val value: Float,
    val default: Float,
    val min: Float,
    val max: Float,
    val step: Float,
    val text: (Float) -> String,
    val set: (Float) -> Unit
) {
    val changed: Boolean get() = abs(value - default) > step * .5f
    fun fraction(v: Float): Float = ((v - min) / (max - min)).coerceIn(0f, 1f)
    /** [raw] on the nearest step, inside the scale. */
    fun snap(raw: Float): Float = (((raw - min) / step).roundToInt() * step + min).coerceIn(min, max)
}

private class TuneItem(
    val id: String,
    val label: String,
    val shown: String,
    val help: String,
    val enabled: Boolean,
    val scale: TuneScale?,
    /** The value list a tap opens; null: a tap on a scale opens the ruler. */
    val choices: (() -> List<ChoiceItem>)? = null,
    val tap: (() -> Unit)? = null
)

/** Every key of the strip, in its first order (EDIT hides and moves them, as the other rows'). */
internal val TuneIds = listOf("tune_hl", "tune_comp", "tune_range", "tune_shadows", "tune_sharp", "tune_nr")

/**
 * Rawr 17U fork (Paulo, Dec 26): the values used most, one swipe up on the picture away, with no key added to the
 * screen. One row over the picture's foot in the VIEW sheet's place; every key is a slider: a sideways drag on it
 * changes its value at once, the row turning into a ruler until the finger lifts. A tap opens the list (HL, SHARP),
 * switches (NR) or leaves the ruler open; a double tap goes back to the first value, a long press explains. RANGE and
 * SHADOWS are added to the look in use and never change it (SettingsValues.withLookTrim).
 */
@Composable
internal fun TuneStrip(
    quick: ViewfinderQuickState,
    onEvent: (CaptureQuickEvent) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalCaptureHaptics.current
    val showHelp = rememberControlHelp()
    val nightOn by com.rawr.camera.night.NightSettings.modeOn.collectAsState()
    val mode = DockLayout.modeKey(quick.isVideo, nightOn)
    val editing = DockLayout.editing
    val items = DockLayout.ordered(mode, "tune", tuneItems(quick, onEvent)) { it.id }
        .filter { editing || !DockLayout.isHidden(mode, it.id) }
    val ids = items.map { it.id }

    var activeId by remember { mutableStateOf<String?>(null) }
    var dragging by remember { mutableStateOf(false) }
    var live by remember { mutableFloatStateOf(0f) }
    var touched by remember { mutableIntStateOf(0) }
    var widthPx by remember { mutableIntStateOf(1) }
    val list = remember { SheetList() }
    val active = items.firstOrNull { it.id == activeId }?.takeIf { it.enabled && it.scale != null && !editing }
    // Left open with a tap, the ruler gives the keys back a few seconds after the last touch.
    LaunchedEffect(activeId, dragging, touched) {
        if (activeId != null && !dragging) {
            kotlinx.coroutines.delay(4_000)
            activeId = null
        }
    }
    LaunchedEffect(editing) { list.open = null }

    /** A sideways drag on a key, or on the open ruler: six tenths of the strip run the whole scale. */
    @Composable
    fun Modifier.scrub(item: TuneItem?): Modifier {
        val now by rememberUpdatedState(item)
        return pointerInput(item?.id) {
            var raw = 0f
            fun end() { dragging = false; activeId = null }
            detectHorizontalDragGestures(
                onDragStart = {
                    now?.takeIf { it.enabled }?.scale?.let { s ->
                        raw = s.value
                        live = s.value
                        activeId = now?.id
                        dragging = true
                        haptics.selection()
                    }
                },
                onDragEnd = { end() },
                onDragCancel = { end() },
                onHorizontalDrag = { change, amount ->
                    change.consume()
                    val s = now?.scale
                    if (dragging && s != null) {
                        raw = (raw + amount * (s.max - s.min) / (widthPx * .6f)).coerceIn(s.min, s.max)
                        val next = s.snap(raw)
                        if (abs(next - live) > s.step * .5f) {
                            live = next
                            s.set(next)
                            haptics.sliderTick()
                        }
                    }
                }
            )
        }
    }

    Box(modifier, contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.fillMaxWidth().occupies("tune")
                .flatSheet(RoundedCornerShape(14.dp), Color.Black.copy(alpha = .66f))
                .pointerInput(Unit) { detectTapGestures(onTap = {}) }  // taps between the keys never focus
                .pointerInput(Unit) {
                    var down = 0f
                    detectVerticalDragGestures(
                        onDragStart = { down = 0f },
                        onVerticalDrag = { change, dy ->
                            change.consume()
                            val before = down
                            down += dy
                            if (before <= 32.dp.toPx() && down > 32.dp.toPx()) { haptics.selection(); onClose() }
                        }
                    )
                }
                .testTag("tune_strip")
                .padding(horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(Modifier.padding(vertical = 5.dp).width(28.dp).height(2.5.dp).background(Color.White.copy(alpha = .4f), CircleShape))
            Box(Modifier.fillMaxWidth().padding(bottom = 8.dp).onSizeChanged { widthPx = it.width.coerceAtLeast(1) }) {
                val open = list.open
                if (open != null) SheetListRow(open, CaptureDimens.ControlGap) { list.open = null }
                else Row(
                    // Kept under the ruler: the drag that opened it goes on in its key.
                    Modifier.fillMaxWidth().alpha(if (active != null) 0f else 1f),
                    horizontalArrangement = Arrangement.spacedBy(CaptureDimens.ControlGap)
                ) {
                    items.forEach { item ->
                        key(item.id) {
                            DockEditable(mode, "tune", item.id, ids, Modifier.weight(1f)) {
                                val now by rememberUpdatedState(item)
                                val scale = item.scale
                                fun tap() {
                                    val i = now
                                    if (!i.enabled) return
                                    haptics.selection()
                                    val choices = i.choices
                                    if (choices != null) list.open = SheetList.Open(i.label, choices)
                                    else if (i.tap != null) i.tap.invoke()
                                    else i.scale?.let { live = it.value; activeId = i.id; touched++ }
                                }
                                TuneKey(
                                    item,
                                    Modifier.fillMaxWidth().testTag(item.id)
                                        .pointerInput(item.id, scale != null) {
                                            detectTapGestures(
                                                onLongPress = { haptics.longPress(); showHelp(now.help) },
                                                onDoubleTap = if (scale == null) null else ({
                                                    now.takeIf { it.enabled }?.scale?.let { haptics.selection(); it.set(it.default) }
                                                }),
                                                onTap = { tap() }
                                            )
                                        }
                                        .scrub(item)
                                        .semantics {
                                            contentDescription = "${item.label} ${item.shown}"
                                            onClick { tap(); true }
                                        }
                                )
                            }
                        }
                    }
                }
                val scale = active?.scale
                if (scale != null) TuneRuler(
                    scale, if (dragging) live else scale.value,
                    Modifier.matchParentSize()
                        .pointerInput(active.id) { detectTapGestures { activeId = null } }
                        .scrub(active)
                )
            }
        }
        val scale = active?.scale
        if (scale != null) Column(
            Modifier.offset(y = (-62).dp).height(58.dp)
                .flatSheet(RoundedCornerShape(12.dp), Color.Black.copy(alpha = .66f))
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(tr(active.label), color = overPicture(DockLayout.Label), fontFamily = CaptureMono, fontWeight = FontWeight.SemiBold,
                fontSize = 9.sp, lineHeight = 11.sp, letterSpacing = .8.sp, maxLines = 1)
            Text(scale.text(if (dragging) live else scale.value), color = DockLayout.AccentText, fontFamily = CaptureMono,
                fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 32.sp, maxLines = 1, softWrap = false)
        }
    }
}

/** A key: its name, its value and, for a value with a scale, where it is on it (from the middle where it goes both ways). */
@Composable
private fun TuneKey(item: TuneItem, modifier: Modifier) {
    val changed = item.scale?.changed == true
    val color = if (changed) DockLayout.AccentText else overPicture(Color(0xFFC9CCD1))
    Box(modifier.height(46.dp).alpha(if (item.enabled) 1f else .4f).viewfinderChip(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(tr(item.label), color = overPicture(DockLayout.Label), fontFamily = CaptureMono, fontWeight = FontWeight.SemiBold,
                fontSize = 7.5.sp, lineHeight = 9.sp, letterSpacing = .5.sp, maxLines = 1, softWrap = false)
            Text(item.shown, color = color, fontFamily = CaptureMono, fontWeight = FontWeight.SemiBold,
                fontSize = 11.5.sp, lineHeight = 15.sp, maxLines = 1, softWrap = false)
        }
        val scale = item.scale
        if (scale != null) Canvas(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 7.dp, end = 7.dp, bottom = 6.dp).height(2.dp)) {
            val r = CornerRadius(size.height / 2f, size.height / 2f)
            drawRoundRect(Color.White.copy(alpha = .16f), cornerRadius = r)
            val from = if (scale.min < 0f) scale.fraction(0f) else 0f
            val to = scale.fraction(scale.value)
            val w = maxOf(abs(to - from) * size.width, size.height)
            drawRoundRect(color, Offset((minOf(from, to) * size.width).coerceAtMost(size.width - w), 0f), Size(w, size.height), r)
        }
    }
}

@Composable
private fun TuneRuler(scale: TuneScale, value: Float, modifier: Modifier) {
    val accent = DockLayout.Accent
    Box(modifier) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            for (end in listOf(scale.min, scale.max)) Text(scale.text(end), color = overPicture(DockLayout.Label),
                fontFamily = CaptureMono, fontWeight = FontWeight.SemiBold, fontSize = 8.5.sp, lineHeight = 10.sp)
        }
        Canvas(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
            val base = size.height - 6.dp.toPx()
            for (i in 0..60) {
                val x = size.width * i / 60f
                val major = i % 10 == 0
                drawLine(Color.White.copy(alpha = if (major) .7f else .33f), Offset(x, base - (if (major) 13 else 7).dp.toPx()), Offset(x, base), 1.dp.toPx())
            }
            // The first value (the look's own for RANGE and SHADOWS): where a double tap goes back to.
            drawCircle(Color(0xFFE4E5E8), 2.dp.toPx(), Offset(size.width * scale.fraction(scale.default), base - 18.dp.toPx()))
            val x = size.width * scale.fraction(value)
            drawLine(accent, Offset(x, base - 21.dp.toPx()), Offset(x, base + 2.dp.toPx()), 2.5.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }
}

private fun signed(v: Float): String = v.roundToInt().let { if (it > 0) "+$it" else "$it" }

private fun tuneItems(quick: ViewfinderQuickState, onEvent: (CaptureQuickEvent) -> Unit): List<TuneItem> {
    val free = !quick.locked
    val highlight = quick.highlight
    val opposed = highlight.mode == HighlightQuickMode.Opposed
    val tone = quick.lookTune
    val range = tone?.range
    return buildList {
        add(TuneItem("tune_hl", "HL", highlight.mode.railLabel(), HELP_TUNE_HL, free,
            if (!opposed) null else TuneScale(highlight.threshold, HIGHLIGHT_THRESHOLD_DEFAULT, .5f, 2f, .05f,
                { "%.2f".format(Locale.US, it) }) { onEvent(CaptureQuickEvent.SetHighlightThreshold(it)) },
            choices = {
                HighlightQuickMode.entries.map { m ->
                    ChoiceItem(m.railLabel(), "", m == highlight.mode, "tune_hl_${m.name}") { onEvent(CaptureQuickEvent.SetHighlightMode(m)) }
                }
            }))
        add(TuneItem("tune_comp", "COMP", if (opposed) highlight.compression.roundToInt().toString() else "\u2014", HELP_TUNE_COMP, free && opposed,
            if (!opposed) null else TuneScale(highlight.compression, highlight.compressionDefault, 0f, 300f, 5f,
                { it.roundToInt().toString() }) { onEvent(CaptureQuickEvent.SetHighlightCompression(it)) }))
        add(TuneItem("tune_range", "RANGE", range?.let { "%.1f".format(Locale.US, it) } ?: "\u2014", HELP_TUNE_RANGE, free && range != null,
            if (tone == null || range == null) null else TuneScale(range, tone.lookRange, LookSettings.DR_TARGET_MIN, LookSettings.DR_TARGET_MAX, .1f,
                { "%.1f".format(Locale.US, it) }) { onEvent(CaptureQuickEvent.SetLookRange(it)) }))
        add(TuneItem("tune_shadows", "SHADOWS", tone?.let { signed(it.shadows) } ?: "\u2014", HELP_TUNE_SHADOWS, free && tone != null,
            if (tone == null) null else TuneScale(tone.shadows, tone.lookShadows, -100f, 100f, 1f, ::signed) {
                onEvent(CaptureQuickEvent.SetLookShadows(it))
            }))
        if (!quick.isVideo) add(TuneItem("tune_sharp", "SHARP", if (quick.sharpeningEnabled) quick.sharpeningLevel.railLabel() else "OFF",
            HELP_SHARP, free, null, choices = { sharpeningChoices(quick, onEvent) }))
        add(TuneItem("tune_nr", "NR", if (quick.denoiseEnabled) "ON" else "OFF", HELP_NR, free, null,
            tap = { onEvent(CaptureQuickEvent.ToggleDenoise) }))
    }
}

/** SHARP's values to pick from (the strip and the VIEW sheet). */
internal fun sharpeningChoices(quick: ViewfinderQuickState, onEvent: (CaptureQuickEvent) -> Unit): List<ChoiceItem> =
    listOf(ChoiceItem("OFF", "", !quick.sharpeningEnabled, "sharpening_off") {
        onEvent(CaptureQuickEvent.SetSharpening(false, quick.sharpeningLevel))
    }) + CaptureSharpeningLevel.entries.map { l ->
        ChoiceItem(l.railLabel(), "", quick.sharpeningEnabled && l == quick.sharpeningLevel, "sharpening_${l.name}") {
            onEvent(CaptureQuickEvent.SetSharpening(true, l))
        }
    }

private const val HELP_TUNE_HL =
    "Highlights: how blown-out areas are rebuilt. OFF; PROP spreads colour from around them; OPP works them out from the other colours. Tap to choose. With OPP, drag sideways to set how bright an area must be to count as blown out (1.00 is the sensor's limit); a double tap puts it back."
private const val HELP_TUNE_COMP =
    "Compression: how softly rebuilt highlights roll off to white. Higher keeps more detail in them, but flatter. Drag sideways, or tap for the ruler; a double tap puts it back. Works with OPP."
private const val HELP_TUNE_RANGE =
    "Range: how many stops of light are kept before bright and dark areas are brought closer together. Lower shows more in skies and shade, but flatter. It is added to the look in use and does not change it. Drag sideways; a double tap goes back to the look's own."
private const val HELP_TUNE_SHADOWS =
    "Shadows: lighter (+) or darker (-) dark areas. It is added to the look in use and does not change it. Drag sideways; a double tap goes back to the look's own."
