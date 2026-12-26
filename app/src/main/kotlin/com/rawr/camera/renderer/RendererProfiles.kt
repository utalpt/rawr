package com.rawr.camera.renderer

import com.rawr.camera.settings.architecture.SetRendererProfile
import com.rawr.camera.settings.model.BuiltInLooks
import com.rawr.camera.settings.model.ColorRenderProfile
import com.rawr.camera.settings.model.LookSettings
import com.rawr.camera.settings.model.LookTonemap
import com.rawr.camera.settings.model.SettingsValues

/**
 * Rawr 17U fork: the Renderer's Profile list (Render tab, RAWR tone mapping). RAWR 17U LUMA goes on any Rawr DNG on the
 * 17 Ultra: a photo taken with it shows what it did there, another one is metered from its RAW (renderer/LumaMeter.h).
 */
internal object RendererProfiles {
    data class Choice(val label: String, val action: SetRendererProfile)

    fun choices(v: SettingsValues, captured: SettingsValues, rawr: Boolean, on17Ultra: Boolean): List<Choice> = buildList {
        capturedChoice(captured)?.let(::add)
        // Only a DNG taken without the look engine goes back to rendering without it.
        val engine = captured.lookEngineEnabled || !rawr && v.lookEngineEnabled
        add(Choice(BuiltInLooks.Ntrl.name, SetRendererProfile(LookSettings(), ColorRenderProfile.RawrBase, engine = engine)))
        if (rawr && on17Ultra)
            add(Choice(BuiltInLooks.Rawr17U.name, SetRendererProfile(LookSettings(daylight = true), ColorRenderProfile.RawrBase)))
        add(Choice("sRGB", SetRendererProfile(LookSettings(), ColorRenderProfile.SRgb, engine = engine)))
        v.userLutProfiles.forEach { lut ->
            add(Choice(lut.name, SetRendererProfile(
                LookSettings(tonemap = LookTonemap.TechnicalLut, technicalLutId = lut.id), ColorRenderProfile.UserLut, lut.id, engine)))
        }
    }

    /** The photo's own look, when it is more than one of the plain profiles: it had no way back once another was picked. */
    private fun capturedChoice(captured: SettingsValues): Choice? {
        val look = captured.look?.takeIf { captured.lookEngineEnabled } ?: return null
        if (captured.colorRenderProfile == ColorRenderProfile.AgX || look.plain() == LookSettings() &&
            captured.colorRenderProfile != ColorRenderProfile.UserLut) return null
        val lut = captured.userLutProfiles.firstOrNull { it.id == (look.lookLutId ?: captured.selectedUserLutProfileId) }?.name
        return Choice(if (lut.isNullOrBlank()) "As captured" else "As captured · $lut",
            SetRendererProfile(look, captured.colorRenderProfile, captured.selectedUserLutProfileId))
    }

    private fun LookSettings.plain() = LookSettings().let { d ->
        copy(daylight = false, filmOn = false, film = d.film, filmPresetId = null, agx = null) }

    /** What is in use, by the name it has in the list. */
    fun label(v: SettingsValues, choices: List<Choice>): String {
        fun LookSettings?.shape() = this?.copy(filmOn = false, film = LookSettings().film, filmPresetId = null)
        val exact = choices.firstOrNull { c ->
            c.action.profile == v.colorRenderProfile && c.action.engine == v.lookEngineEnabled &&
                (c.action.profile != ColorRenderProfile.UserLut || c.action.lutId == v.selectedUserLutProfileId) &&
                (!v.lookEngineEnabled || c.action.look.shape() == v.look.shape())
        }
        return exact?.label ?: when (v.colorRenderProfile) {
            ColorRenderProfile.SRgb -> "sRGB"
            ColorRenderProfile.UserLut -> v.userLutProfiles.firstOrNull { it.id == v.selectedUserLutProfileId }?.name ?: "LUT"
            else -> if (lumaOn(v)) BuiltInLooks.Rawr17U.name else BuiltInLooks.Ntrl.name
        }
    }

    fun lumaOn(v: SettingsValues): Boolean = v.lookEngineEnabled && v.look?.daylight == true

    /** The name an export goes by in the JPEG's details and on its frame. */
    fun exportName(v: SettingsValues): String =
        if (lumaOn(v) && v.colorRenderProfile == ColorRenderProfile.RawrBase && !v.filmOn()) BuiltInLooks.Rawr17U.name
        else v.captureRendererDisplayName()
}
