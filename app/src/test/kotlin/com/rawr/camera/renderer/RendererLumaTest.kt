package com.rawr.camera.renderer

import com.rawr.camera.frame.FrameConfig
import com.rawr.camera.frame.FrameStyle
import com.rawr.camera.frame.choosing
import com.rawr.camera.settings.model.*
import org.json.JSONObject
import kotlin.test.*

/** Rawr 17U fork: RAWR 17U LUMA and the photo frame in the Renderer. */
class RendererLumaTest {
    private val library = SettingsCatalog.initialState().values.copy(lookEngineEnabled = true, look = LookSettings())
    private val details = "exposure +0.52 EV, shadows +25, range -1.4 stops, highlights -46, blacks -0.82 EV, blue +100%"

    @Test fun theDetailsLineGivesWhatLumaDid() {
        val scene = assertNotNull(RendererRecipe.lumaSceneFromDetails(details))
        assertEquals(.52, scene.getDouble("liftEv"), 1e-6)
        assertEquals(25.0, scene.getDouble("shadows"), 1e-6)
        assertEquals(1.4, scene.getDouble("rangeCut"), 1e-6)
        assertEquals(46.0, scene.getDouble("highlightsCut"), 1e-6)
        assertEquals(.82, scene.getDouble("blacksEv"), 1e-6)
        assertEquals(1.0, scene.getDouble("blue"), 1e-6)
        val short = assertNotNull(RendererRecipe.lumaSceneFromDetails("exposure +0.80 EV, shadows +40, blacks -0.11 EV"))
        assertEquals(0.0, short.getDouble("rangeCut"), 1e-6)
        assertNull(RendererRecipe.lumaSceneFromDetails("something else"))
    }

    @Test fun theLineIsReadFromTheHeadOfTheFile() {
        val file = kotlin.io.path.createTempFile("luma", ".dng").toFile()
        try {
            file.writeBytes(ByteArray(300) + "Exposure:\n- RAWR 17U LUMA: $details\n\nLook".toByteArray() + ByteArray(5000))
            assertEquals(details, RendererRecipe.lumaDetails(file))
            file.writeBytes(ByteArray(2000))
            assertNull(RendererRecipe.lumaDetails(file))
        } finally { file.delete() }
    }

    @Test fun aLumaPhotoOpensWithLumaAndKeepsItThroughEdits() {
        val plain = RendererRecipe.encode(library)
        val frozen = RendererRecipe.withLumaScene(JSONObject(plain), null, details).put("rawr17uNight", 1).toString()
        val opened = RendererRecipe.decode(RendererRecipe.startingDraft(frozen, library, captured = true), library)
        assertTrue(RendererProfiles.lumaOn(opened))
        val draft = JSONObject(RendererRecipe.rebuiltDraft(opened.copy(photoFccSteps = 4), frozen, frozen))
        assertTrue(draft.getBoolean("rawr17uLuma"))
        assertEquals(.52, draft.getJSONObject("scene17u").getDouble("liftEv"), 1e-6)
        assertEquals(1, draft.getInt("rawr17uNight"))
        assertFalse(RendererProfiles.lumaOn(RendererRecipe.decode(plain, library)))
        // Taken with the look on but untouched by it (manual exposure): nothing to add.
        val untouched = RendererRecipe.withLumaScene(JSONObject(RendererRecipe.encode(library.copy(look = LookSettings(daylight = true)))), null, null)
        assertEquals(1, untouched.getJSONObject("scene17u").getInt("version"))
        assertFalse(untouched.getJSONObject("scene17u").has("liftEv"))
    }

    private fun pick(v: SettingsValues, captured: SettingsValues, name: String): SettingsValues {
        val choice = RendererProfiles.choices(v, captured, rawr = true, on17Ultra = true).single { it.label == name }
        val state = SettingsCatalog.initialState().copy(values = v)
        return com.rawr.camera.settings.architecture.reduceRendererProfile(state, choice.action).values
    }
    private fun label(v: SettingsValues, captured: SettingsValues) =
        RendererProfiles.label(v, RendererProfiles.choices(v, captured, rawr = true, on17Ultra = true))

    @Test fun whatIsPickedIsWhatTheListShows() {
        val start = RendererRecipe.decode(RendererRecipe.encode(library), library)
        assertEquals("RAWR NTRL", label(start, start))
        assertEquals(listOf("RAWR NTRL", "RAWR 17U LUMA", "sRGB"),
            RendererProfiles.choices(start, start, rawr = true, on17Ultra = true).map { it.label })
        assertEquals(listOf("RAWR NTRL", "sRGB"), RendererProfiles.choices(start, start, rawr = true, on17Ultra = false).map { it.label })
        assertEquals(listOf("RAWR NTRL", "sRGB"), RendererProfiles.choices(start, start, rawr = false, on17Ultra = true).map { it.label })
        for (name in listOf("RAWR 17U LUMA", "sRGB", "RAWR NTRL")) {
            val picked = pick(start, start, name)
            assertEquals(name, label(picked, start))
            assertEquals(name, label(RendererRecipe.decode(RendererRecipe.encode(picked), library), start))
        }
        assertEquals("RAWR 17U LUMA", RendererProfiles.exportName(pick(start, start, "RAWR 17U LUMA")))
    }

    @Test fun aPhotosOwnLookHasAWayBack() {
        val own = library.copy(look = LookSettings(lookLutId = "m9", chroma = 10f))
        val captured = RendererRecipe.decode(RendererRecipe.encode(own), library)
        assertEquals("As captured", label(captured, captured))
        val luma = pick(captured, captured, "RAWR 17U LUMA")
        assertNull(luma.look?.lookLutId)
        assertEquals(captured.look, pick(luma, captured, "As captured").look)
    }

    @Test fun aDngWithoutTheLookEngineGoesBackToItsOwnRendering() {
        val old = RendererRecipe.decode(RendererRecipe.encode(library.copy(lookEngineEnabled = false, look = null)), library)
        assertFalse(old.lookEngineEnabled)
        assertEquals("RAWR NTRL", label(old, old))
        val luma = pick(old, old, "RAWR 17U LUMA")
        assertTrue(RendererProfiles.lumaOn(luma))
        assertFalse(pick(luma, old, "RAWR NTRL").lookEngineEnabled)
    }

    @Test fun theFrameChoiceIsTheExportsOwn() {
        val draft = RendererRecipe.encode(library)
        assertNull(RendererRecipe.photoFrame(draft))
        val bar = RendererRecipe.withPhotoFrame(draft, "bar")
        assertEquals("bar", RendererRecipe.photoFrame(RendererRecipe.rebuiltDraft(library, bar, draft)))
        assertNull(RendererRecipe.photoFrame(RendererRecipe.withPhotoFrame(bar, null)))
        val off = FrameConfig()
        assertEquals(off, off.choosing(null))
        assertTrue(off.choosing("bar").enabled)
        assertEquals(FrameStyle.Bar, off.choosing("bar").style)
        assertFalse(off.copy(enabled = true).choosing("off").enabled)
        assertEquals(off, off.choosing("gone"))
    }
}
