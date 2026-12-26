#include "LumaMeter.h"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <vector>

#include "color/AutoKeyExposure.h"

namespace rawrcam::renderer {
namespace {

constexpr float kHeadroomEv = 1.0f;  // Settings::headroomEv

// Local tone's base range (native/local_tone, baseRangeLevel): log2 luminance blurred at about 2% of the long side, its
// 0.5% to 99.5% span in stops. Here block means of the samples.
float baseRangeOf(const std::vector<float>& logLuma, uint32_t w, uint32_t h) {
    const uint32_t cell = std::max(1u, uint32_t(std::lround(0.0222 * double(std::max(w, h)))));
    const uint32_t cw = w / cell, ch = h / cell;
    if (cw < 4 || ch < 4) return 0.0f;
    std::vector<float> means;
    means.reserve(size_t(cw) * ch);
    for (uint32_t y = 0; y < ch; ++y)
        for (uint32_t x = 0; x < cw; ++x) {
            double sum = 0.0;
            for (uint32_t j = 0; j < cell; ++j)
                for (uint32_t i = 0; i < cell; ++i) sum += logLuma[size_t(y * cell + j) * w + x * cell + i];
            means.push_back(float(sum / double(cell * cell)));
        }
    // The pyramid's blur is wider than a block: sigma 0.9 of one.
    constexpr float kKernel[3] = {0.4427f, 0.2394f, 0.0392f};
    std::vector<float> pass(means.size());
    for (const bool across : {true, false}) {
        for (int y = 0; y < int(ch); ++y)
            for (int x = 0; x < int(cw); ++x) {
                float sum = 0.0f;
                for (int k = -2; k <= 2; ++k) {
                    const int xx = across ? std::clamp(x + k, 0, int(cw) - 1) : x;
                    const int yy = across ? y : std::clamp(y + k, 0, int(ch) - 1);
                    sum += kKernel[std::abs(k)] * means[size_t(yy) * cw + size_t(xx)];
                }
                pass[size_t(y) * cw + size_t(x)] = sum;
            }
        means.swap(pass);
    }
    std::sort(means.begin(), means.end());
    const double last = double(means.size() - 1);
    return means[size_t(std::floor(0.995 * last))] - means[size_t(std::floor(0.005 * last))];
}

}  // namespace

std::optional<LumaMeasurement> measureLuma(DngSource& source, bool shading, const std::array<float, 3>& whiteBalance,
                                           const std::array<float, 9>& cameraToAp1ColumnMajor,
                                           color::rawr_ae::NightLook night) {
    using namespace rawrcam::color;
    const auto time = source.exposureTimeNs();
    const auto iso = source.sensitivity();
    if (!time || !iso || *time <= 0 || *iso <= 0) return std::nullopt;
    constexpr std::array<float, 3> kAp1Luma{0.2722287168f, 0.6740817658f, 0.0536895174f};
    std::array<float, 3> lumaRow{};
    for (size_t c = 0; c < 3; ++c)
        for (size_t r = 0; r < 3; ++r) lumaRow[c] += kAp1Luma[r] * cameraToAp1ColumnMajor[c * 3 + r];
    float clipLuma = 0.0f;
    for (size_t c = 0; c < 3; ++c) clipLuma += 0.9f * lumaRow[c] * whiteBalance[c];
    if (!(clipLuma > 0.0f)) return std::nullopt;

    const uint32_t x0 = source.crop[0] & ~1u, y0 = source.crop[1] & ~1u;
    const uint32_t w = source.crop[2] & ~1u, h = source.crop[3] & ~1u;
    if (w < 128 || h < 128) return std::nullopt;
    const uint32_t block = std::max(2u, (w / 510u) & ~1u);
    const uint32_t blocksX = w / block, blocksY = h / block;
    const auto pattern = source.pattern();
    constexpr float kBinsPerEv = float(kSceneKeyBins) / (kSceneKeyMaxEv - kSceneKeyMinEv);
    const auto bin = [](float value) -> uint32_t {
        return value > 0.0f && std::isfinite(value)
                   ? uint32_t(std::clamp((std::log2(value) - kSceneKeyMinEv) * kBinsPerEv, 0.0f, float(kSceneKeyBins - 2u)))
                   : 0u;
    };
    std::array<std::uint32_t, kSceneKeyBins> weighted{}, channel{};
    std::vector<float> logLuma;
    logLuma.reserve(size_t(blocksX) * blocksY);
    for (uint32_t by = 0; by < blocksY; ++by) {
        const uint32_t sy = y0 + by * block + ((block / 2u) & ~1u);
        const auto rows = source.read(x0, sy, w, 2);
        for (uint32_t bx = 0; bx < blocksX; ++bx) {
            const uint32_t lx = bx * block + ((block / 2u) & ~1u);
            float rgb[3]{};
            for (uint32_t yy = 0; yy < 2; ++yy)
                for (uint32_t xx = 0; xx < 2; ++xx) {
                    const uint32_t sx = x0 + lx + xx, syy = sy + yy;
                    const int c = pattern[((syy & 1u) << 1) | (sx & 1u)];
                    const float v = source.normalizedSample(rows[size_t(yy) * w + lx + xx], sx, syy, shading) / 255.0f;
                    rgb[c] += c == 1 ? 0.5f * v : v;
                }
            float luma = 0.0f, peak = 0.0f;
            for (int c = 0; c < 3; ++c) {
                luma += lumaRow[c] * std::max(rgb[c] * whiteBalance[c], 0.0f);
                peak = std::max(peak, rgb[c]);  // over its own saturation: the white balance cancels out
            }
            const uint32_t weight =
                4u * bx >= blocksX && 4u * bx < 3u * blocksX && 4u * by >= blocksY && 4u * by < 3u * blocksY ? 3u : 1u;
            weighted[luma >= clipLuma ? kSceneKeyBins - 1u : bin(luma)] += weight;
            channel[peak >= rawr_ae::kChannelClip ? kSceneKeyBins - 1u : bin(peak)] += weight;
            logLuma.push_back(std::log2(std::max(luma, 1.0f / 65536.0f)));
        }
    }
    LumaMeasurement out;
    out.baseRange = baseRangeOf(logLuma, blocksX, blocksY);
    rawr_ae::FrameObservation f;
    f.weightedBins = weighted.data();
    f.channelBins = channel.data();
    f.clipLumaEv = std::log2(clipLuma);
    f.shutterNs = double(*time);
    f.iso = double(*iso);
    f.logExposure = std::log2(f.shutterNs * f.iso);
    f.aperture = source.aperture().value_or(0.0f);
    auto policy = rawr_ae::meterPolicyFor(0);  // Matrix
    luma17u::applyPolicy(policy, true, out.baseRange);
    const auto plain = rawr_ae::meter(f, night, 0.0f, policy);
    if (!plain) return std::nullopt;
    // As the camera's controller: the headroom its sensor exposure kept for the highlights spares the guard.
    policy.sensorHeadroomEv = std::clamp(float(plain->highlightNeedEv), 0.0f, kHeadroomEv);
    const auto metered = policy.sensorHeadroomEv > 0.0f ? rawr_ae::meter(f, night, 0.0f, policy) : plain;
    if (!metered) return std::nullopt;
    out.metered = *metered;
    out.tone = luma17u::sceneTone(*metered, policy, out.baseRange);
    return out;
}

}  // namespace rawrcam::renderer
