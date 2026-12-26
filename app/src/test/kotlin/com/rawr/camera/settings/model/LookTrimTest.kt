package com.rawr.camera.settings.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** Rawr 17U fork: the strip's Range and Shadows go on top of the look in use, once, and never change it. */
class LookTrimTest {
    private val look = LookSettings(localToneTarget = 7f, localToneShadows = 10f)
    private val base = SettingsValues(lookEngineEnabled = true, look = look)

    @Test
    fun theTrimIsAddedToThePhotoAndNotToTheLook() {
        val v = base.withLookRange(6.2f).withLookShadows(25f)
        assertEquals(look, v.effectiveLook())
        val photo = v.withLookTrim()
        assertEquals(6.2f, photo.effectiveLook().localToneTarget, 1e-3f)
        assertEquals(25f, photo.effectiveLook().localToneShadows, 1e-3f)
        // Taken again (a capture's settings are resolved more than once) it stays the same.
        assertEquals(photo.effectiveLook(), photo.withLookTrim().lookResolved().effectiveLook())
    }

    @Test
    fun anotherLookKeepsItsOwnValuesUnderTheTrim() {
        val v = base.withLookShadows(25f).copy(look = look.copy(localToneShadows = -20f))
        assertEquals(-5f, v.withLookTrim().effectiveLook().localToneShadows, 1e-3f)
    }

    @Test
    fun theLooksOwnValueIsNoTrimAtAll() {
        val v = base.withLookRange(5f).withLookRange(7f).withLookShadows(10f)
        assertEquals(0f, v.lookTrimRange, 1e-6f)
        assertSame(v, v.withLookTrim())
        assertSame(base.copy(lookEngineEnabled = false).let { it }.withLookTrim().look, look)
    }
}
