#pragma once
#include <algorithm>
#include <cmath>

#include "color/RawrAutoExposure.h"

namespace rawrcam::renderer {

// Rawr 17U fork, burst viewer's SAVE JPG (Paulo, Jan 1): the gain of a frame of a burst, which carries none from the viewfinder.
// By day what the camera's meter gives a photo of it ([needEv]: the sensor keeps about a stop for the highlights). By night 1x, as
// it was taken: the camera has put all the light it wanted in the sensor, and the sky behind a firework has to stay dark. Between the
// two (the night look's own range) it fades. Never under 1x: what the sensor clipped would turn grey.
inline float burstDaylight(float sceneEv100, const color::rawr_ae::MeterPolicy& p = {}) noexcept {
    if (!std::isfinite(sceneEv100) || !(p.dayEv100 > p.nightEv100)) return 0.0f;
    const float x = std::clamp((sceneEv100 - p.nightEv100) / (p.dayEv100 - p.nightEv100), 0.0f, 1.0f);
    return x * x * (3.0f - 2.0f * x);
}
inline float burstGainEv(float needEv, float sceneEv100, const color::rawr_ae::MeterPolicy& p = {}) noexcept {
    return std::isfinite(needEv) ? std::clamp(needEv, 0.0f, 3.0f) * burstDaylight(sceneEv100, p) : 0.0f;
}

}  // namespace rawrcam::renderer
