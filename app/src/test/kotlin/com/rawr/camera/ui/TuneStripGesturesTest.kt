package com.rawr.camera.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.rawr.camera.architecture.CaptureQuickEvent
import com.rawr.camera.model.HighlightQuickMode
import com.rawr.camera.model.HighlightQuickState
import com.rawr.camera.model.LookTuneQuick
import com.rawr.camera.model.ViewfinderQuickState
import com.rawr.camera.registerComposeTestActivity
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Rawr 17U fork: a finger on the strip a swipe up opens: drag, tap, double tap, swipe down. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w384dp-h800dp")
class TuneStripGesturesTest {
    init { registerComposeTestActivity() }

    @get:Rule val compose = createComposeRule()

    private var quick by mutableStateOf(ViewfinderQuickState(
        highlight = HighlightQuickState(HighlightQuickMode.Opposed, 1f, 45f, 45f),
        lookTune = LookTuneQuick(7f, 7f, 0f, 0f)
    ))
    private var closed = false

    @After fun tidy() { DockLayout.editing = false }

    private fun show() {
        DockLayout.useForTests(0)
        compose.setContent {
            CaptureTheme {
                Box(Modifier.fillMaxWidth().padding(top = 200.dp)) {
                    TuneStrip(quick, { e ->
                        quick = when (e) {
                            is CaptureQuickEvent.SetHighlightCompression -> quick.copy(highlight = quick.highlight.copy(compression = e.value))
                            is CaptureQuickEvent.SetHighlightMode -> quick.copy(highlight = quick.highlight.copy(mode = e.mode))
                            is CaptureQuickEvent.SetLookShadows -> quick.copy(lookTune = quick.lookTune!!.copy(shadows = e.value))
                            CaptureQuickEvent.ToggleDenoise -> quick.copy(denoiseEnabled = !quick.denoiseEnabled)
                            else -> quick
                        }
                    }, { closed = true }, Modifier.fillMaxWidth())
                }
            }
        }
    }

    @Test fun oneDragOnAKeyRunsPastItsEdgesWhileTheRulerShows() {
        show()
        // From SHADOWS across the next keys: the drag stays with the key it began on.
        compose.onNodeWithTag("tune_shadows").performTouchInput {
            down(center)
            repeat(12) { moveBy(Offset(width / 6f, 0f)) }
        }
        val during = quick.lookTune!!.shadows
        assertTrue(during > 30f, "shadows $during")
        compose.onNodeWithTag("tune_shadows").performTouchInput { repeat(3) { moveBy(Offset(-width / 6f, 0f)) }; up() }
        assertTrue(quick.lookTune!!.shadows < during)
        assertEquals(45f, quick.highlight.compression)
        compose.waitForIdle()
        compose.onNodeWithTag("tune_comp").assertIsDisplayed()
    }

    @Test fun aDoubleTapGoesBackAndATapOpensTheList() {
        quick = quick.copy(highlight = quick.highlight.copy(compression = 120f))
        show()
        compose.onNodeWithTag("tune_comp").performTouchInput { doubleClick() }
        compose.waitForIdle()
        assertEquals(45f, quick.highlight.compression)
        compose.onNodeWithTag("tune_nr").performClick()
        compose.waitForIdle()
        assertTrue(quick.denoiseEnabled)
        compose.onNodeWithTag("tune_hl").performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithTag("tune_hl_Off").performClick()
        compose.waitForIdle()
        assertEquals(HighlightQuickMode.Off, quick.highlight.mode)
        // COMP has nothing to act on then: a drag leaves it alone.
        compose.onNodeWithTag("tune_comp").performTouchInput { down(center); repeat(8) { moveBy(Offset(width / 6f, 0f)) }; up() }
        assertEquals(45f, quick.highlight.compression)
    }

    @Test fun aTapOpensTheRulerWhoseScaleFollowsTheFinger() {
        show()
        compose.onNodeWithTag("tune_shadows").performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithTag("tune_ruler").assertIsDisplayed()
        // The scale moves with the finger, as ISO's: to the left brings higher values.
        compose.onNodeWithTag("tune_ruler").performTouchInput { down(center); repeat(6) { moveBy(Offset(-12.dp.toPx(), 0f)) }; up() }
        compose.waitForIdle()
        assertTrue(quick.lookTune!!.shadows in 10f..20f, "shadows ${quick.lookTune!!.shadows}")
        compose.onNodeWithTag("ruler_first").performClick()
        compose.waitForIdle()
        assertEquals(0f, quick.lookTune!!.shadows)
    }

    @Test fun aSwipeDownOnAKeyClosesTheStrip() {
        show()
        compose.onNodeWithTag("tune_range").performTouchInput { down(center); repeat(8) { moveBy(Offset(0f, 12.dp.toPx())) }; up() }
        compose.waitForIdle()
        assertTrue(closed)
    }
}
