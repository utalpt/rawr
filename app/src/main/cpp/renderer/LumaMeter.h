#pragma once
#include <array>
#include <optional>

#include "DngSource.h"
#include "color/LumaScene.h"

namespace rawrcam::renderer {

// Rawr 17U fork, RAWR 17U LUMA in the Renderer: what the look would have done to a DNG taken with another one. The
// camera's meter (the same histograms and rules, color/LumaScene.h) on the RAW itself. A photo taken with LUMA does not
// need it: its DNG says what was done. One sample per block, centre half weighted 3 (Matrix), no focus area.
struct LumaMeasurement {
    color::luma17u::SceneTone tone;
    color::rawr_ae::Metered metered;
    float baseRange = 0.0f;
};
std::optional<LumaMeasurement> measureLuma(DngSource& source, bool shading, const std::array<float, 3>& whiteBalance,
                                           const std::array<float, 9>& cameraToAp1ColumnMajor,
                                           color::rawr_ae::NightLook night);

}  // namespace rawrcam::renderer
