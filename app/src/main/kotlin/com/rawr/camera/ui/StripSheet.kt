package com.rawr.camera.ui

import com.rawr.camera.i18n.tr

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.ceil

/*
 * Rawr 17U fork (Paulo, Dec 26: "shouldn't the bars be one?"): the one bar over the picture's foot in Studio and
 * Minimal, used by the ruler of ISO, shutter, EV, WB and focus and by the strip a swipe up opens: the same sheet and
 * height, the same ruler, the value large above it, and a swipe down that closes it.
 */

/** The height of what is inside the sheet, whatever it is, so the picture's foot does not jump. */
internal val StripContentHeight = 46.dp

@Composable
internal fun StripSheet(tag: String, onClose: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val haptics = LocalCaptureHaptics.current
    val close by rememberUpdatedState(onClose)
    Column(
        Modifier.fillMaxWidth()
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
                        if (before <= 32.dp.toPx() && down > 32.dp.toPx()) { haptics.selection(); close() }
                    }
                )
            }
            .testTag(tag)
            .padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.padding(vertical = 5.dp).width(28.dp).height(2.5.dp).background(Color.White.copy(alpha = .4f), CircleShape))
        Box(Modifier.fillMaxWidth().padding(bottom = 8.dp).height(StripContentHeight), content = content)
    }
}

/** The bar's place over the picture's foot: the strip's own margins. */
@Composable
internal fun KeepsKeysClear(modifier: Modifier, content: @Composable BoxScope.() -> Unit) =
    Box(modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 10.dp), contentAlignment = Alignment.TopCenter, content = content)

/** The value in hand, large above the bar ([lift]: above the Fn row too, when that is open over the bar). */
@Composable
internal fun RulerValue(title: String, value: String, lift: Dp = 0.dp) {
    Column(
        Modifier.offset(y = -(62.dp + lift)).height(58.dp)
            .background(Color(0xFF0E0E10).copy(alpha = sheetAlpha(.9f, LocalKeysAlpha.current)), RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(tr(title), color = overPicture(DockLayout.Label), fontFamily = CaptureMono, fontWeight = FontWeight.SemiBold,
            fontSize = 9.sp, lineHeight = 11.sp, letterSpacing = .8.sp, maxLines = 1)
        Text(value, color = DockLayout.AccentText, fontFamily = CaptureMono, fontWeight = FontWeight.SemiBold,
            fontSize = 28.sp, lineHeight = 32.sp, maxLines = 1, softWrap = false)
    }
}

/** AUTO (or the first value) at the left, the scale beside it. */
@Composable
internal fun Ruler(first: String?, onFirst: () -> Unit, scale: @Composable (Modifier) -> Unit) {
    val haptics = LocalCaptureHaptics.current
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (first != null) Box(
            Modifier.width(56.dp).fillMaxHeight().viewfinderChip()
                .captureClickable(shape = CaptureTextRippleShape) { haptics.selection(); onFirst() }
                .testTag("ruler_first"),
            contentAlignment = Alignment.Center
        ) {
            Text(tr(first), color = overPicture(Color(0xFFC9CCD1)), fontFamily = CaptureMono, fontWeight = FontWeight.SemiBold,
                fontSize = 11.5.sp, maxLines = 1, softWrap = false)
        }
        scale(Modifier.weight(1f).fillMaxHeight())
    }
}

private val Steps = intArrayOf(1, 2, 5, 10, 20, 50, 100)

/** How many values apart ticks or labels are so that they are at least [roomPx] apart ([atLeast] by the caller's wish). */
internal fun rulerEvery(roomPx: Float, spacingPx: Float, atLeast: Int = 1): Int {
    val needed = ceil(roomPx / spacingPx).toInt().coerceAtLeast(1)
    if (needed <= atLeast) return atLeast
    return if (atLeast > 1) ceil(needed / atLeast.toFloat()).toInt() * atLeast else Steps.firstOrNull { it >= needed } ?: needed
}

/** The scale: it moves under the marker in the middle. [mark]: the value to go back to, as a dot. */
@Composable
internal fun RulerScale(
    labels: List<String>, index: Int, dragPx: Float, spacingPx: Float, every: Int, majors: Set<Int>?, mark: Int?, modifier: Modifier
) {
    val measurer = rememberTextMeasurer()
    val accent = DockLayout.Accent
    val style = TextStyle(color = overPicture(Color(0xFF9FA2A8)), fontSize = 9.sp, fontFamily = CaptureMono, fontWeight = FontWeight.Medium)
    Canvas(modifier) {
        val cx = size.width / 2f
        val base = 24.dp.toPx()
        val widest = if (majors != null) 0f
            else maxOf(measurer.measure(labels.firstOrNull().orEmpty(), style).size.width,
                measurer.measure(labels.lastOrNull().orEmpty(), style).size.width,
                measurer.measure(labels.maxByOrNull { it.length }.orEmpty(), style).size.width).toFloat()
        val labelled = rulerEvery(widest + 10.dp.toPx(), spacingPx, every)
        val ticked = rulerEvery(5.dp.toPx(), spacingPx)
        val range = (cx / spacingPx).toInt() + 1
        for (i in (index - range).coerceAtLeast(0)..(index + range).coerceAtMost(labels.lastIndex)) {
            val x = cx + (i - index) * spacingPx + dragPx
            if (x < 0f || x > size.width) continue
            val major = majors?.contains(i) ?: (i % labelled == 0)
            // Fading towards the ends, where the scale goes on.
            val fade = (1f - abs(x - cx) / cx * .75f).coerceIn(.25f, 1f)
            if (major || i % ticked == 0) drawLine(Color.White.copy(alpha = (if (major) .8f else .38f) * fade),
                Offset(x, base - (if (major) 13 else 7).dp.toPx()), Offset(x, base), 1.dp.toPx())
            if (major) {
                val text = measurer.measure(labels[i], style)
                drawText(text, topLeft = Offset((x - text.size.width / 2f), base + 5.dp.toPx()), alpha = fade)
            }
            if (i == mark) drawCircle(Color(0xFFE4E5E8), 2.dp.toPx(), Offset(x, base - 18.dp.toPx()))
        }
        drawLine(accent, Offset(cx, base - 21.dp.toPx()), Offset(cx, base + 2.dp.toPx()), 2.5.dp.toPx(), StrokeCap.Round)
    }
}
