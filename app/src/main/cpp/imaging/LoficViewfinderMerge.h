#pragma once
#include <algorithm>
#include <array>

namespace rawrcam::imaging {
// Rawr 17U fork, LOFIC viewfinder (phase 2): the Long the viewfinder shows takes the Short's highlights in, so the
// sky the photo keeps is on screen too. The merge itself runs in the RAW14 unpack (raw_ingress raw10_unpack.comp:
// Long below the band, Short x k above, a smoothstep between, as the photo's LoficMerge.kt), linear: the merged
// frame is one exposure with `headroom` times the Long's range. The viewfinder reads it as a sensor with a higher
// white level and lifts it back by `headroom`, so everything under the Long's clip looks as before and what lies
// over it keeps its colour instead of clipping to white.
//  - k: Short-to-Long gain (207 x ISO/50, LoficSetup.modelK)
//  - gain: the viewfinder gain of the frame; gain x headroom has to fit the render's ceiling (maxGain)
struct LoficViewfinderRange {
    float headroom = 1.0f;  // merged range / Long range; 1: no merge
    float outScale = 1.0f;  // the unpack writes (merged + Long black) * outScale into 16 bits
    [[nodiscard]] bool merging() const noexcept { return headroom > 1.0f; }
};

inline constexpr float kLoficLongBlack = 1024.0f;
inline constexpr float kLoficLongSpan = 16383.0f - kLoficLongBlack;
inline constexpr float kLoficShortSpan = 1023.0f - 64.0f;

inline LoficViewfinderRange loficViewfinderRange(float k, float gain, float maxGain) noexcept {
    if (!(k > 1.0f) || !(gain > 0.0f)) return {};
    // At gain >= 1.0, cap at 4 EV (16x) above Long clip so shadows keep 12-bit precision below display white.
    // When live LOFIC ETTR overexposes Long (gain < 1.0, viewfinder darkened back), display white moves up by 1/gain;
    // scaling the cap by 1/gain preserves the exact same 12-bit precision below display white while keeping up to 4 EV
    // of highlight rolloff above display white (up to the full Short ceiling).
    const float maxHeadroom = 16.0f / std::clamp(gain, 1.0f / 64.0f, 1.0f);
    const float headroom = std::min({k * kLoficShortSpan / kLoficLongSpan, maxGain / gain, maxHeadroom});
    if (!(headroom >= 1.5f)) return {};  // nothing worth a merge (a dark scene on a high gain)
    const float top = kLoficLongBlack + headroom * kLoficLongSpan;
    return {headroom, std::min(1.0f, 65535.0f / top)};
}

// Black and white levels of the merged frame, from the Long's.
inline std::array<float, 4> loficViewfinderBlack(const std::array<float, 4>& black,
                                                 const LoficViewfinderRange& r) noexcept {
    return {black[0] * r.outScale, black[1] * r.outScale, black[2] * r.outScale, black[3] * r.outScale};
}
inline float loficViewfinderWhite(float white, const LoficViewfinderRange& r) noexcept {
    return (kLoficLongBlack + r.headroom * (white - kLoficLongBlack)) * r.outScale;
}
}  // namespace rawrcam::imaging
