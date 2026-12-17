#include "imaging/LoficAutoExposure.h"
#include "imaging/LoficGrab.h"
#include "imaging/LoficViewfinderMerge.h"

#include <algorithm>
#include <array>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <vector>

#define CHECK(cond)                                                                                     \
    do {                                                                                                \
        if (!(cond)) {                                                                                  \
            std::fprintf(stderr, "%s:%d FAILED: %s\n", __FILE__, __LINE__, #cond);                      \
            return 1;                                                                                   \
        }                                                                                               \
    } while (0)

namespace {

using namespace rawrcam::imaging;
using namespace rawrcam::imaging::lofic_ae;

std::vector<uint8_t> packRaw14(const std::vector<int>& raw, uint32_t width, uint32_t rows) {
    const size_t rowBytes = size_t(width / 4u) * 7u;
    std::vector<uint8_t> out(size_t(rows) * rowBytes, 0u);
    for (uint32_t y = 0; y < rows; ++y) {
        uint8_t* dst = out.data() + size_t(y) * rowBytes;
        const int* src = raw.data() + size_t(y) * width;
        for (uint32_t x = 0; x < width; x += 4u, dst += 7u) {
            uint32_t lsb = 0u;
            for (uint32_t i = 0; i < 4u; ++i) {
                const uint32_t v = uint32_t(std::clamp(src[x + i], 0, 16383));
                dst[i] = uint8_t(v >> 6u);
                lsb |= (v & 63u) << (6u * i);
            }
            dst[4] = uint8_t(lsb & 0xffu);
            dst[5] = uint8_t((lsb >> 8u) & 0xffu);
            dst[6] = uint8_t((lsb >> 16u) & 0xffu);
        }
    }
    return out;
}

std::vector<uint8_t> packRaw10(const std::vector<int>& raw, uint32_t width, uint32_t rows) {
    const size_t rowBytes = size_t(width / 4u) * 5u;
    std::vector<uint8_t> out(size_t(rows) * rowBytes, 0u);
    for (uint32_t y = 0; y < rows; ++y) {
        uint8_t* dst = out.data() + size_t(y) * rowBytes;
        const int* src = raw.data() + size_t(y) * width;
        for (uint32_t x = 0; x < width; x += 4u, dst += 5u) {
            uint32_t lsb = 0u;
            for (uint32_t i = 0; i < 4u; ++i) {
                const uint32_t v = uint32_t(std::clamp(src[x + i], 0, 1023));
                dst[i] = uint8_t(v >> 2u);
                lsb |= (v & 3u) << (2u * i);
            }
            dst[4] = uint8_t(lsb & 0xffu);
        }
    }
    return out;
}

// Builds a MeterSample directly from a synthetic scene electron distribution (at exposure `t0Ns`, `iso0`).
MeterSample sampleFromElectrons(const std::vector<double>& electrons, int64_t t0Ns, int32_t iso0) {
    MeterSample m{};
    m.exposureNs = t0Ns;
    m.iso = iso0;
    m.rows = 3072u;
    const double g0 = std::clamp(double(iso0) / double(kIsoBase), 1.0, double(kMaxAnalogGain));
    std::vector<double> shorts, longs;
    shorts.reserve(electrons.size());
    longs.reserve(electrons.size());
    for (const double Ne : electrons) {
        const double lDn = std::clamp(Ne * double(kLongDnPerElecBase) * g0, 0.0, double(kLongClip));
        const double sDn = std::clamp(Ne / double(kLongElecPerShortDn), 0.0, double(kShortClip));
        shorts.push_back(sDn);
        longs.push_back(lDn);
        ++m.totalSamples;
        if (lDn < double(kLongValidMax)) {
            ++m.longBins[logBin(float(lDn), kLongLogMin, kLongLogMax)];
        } else {
            ++m.longClippedSamples;
            ++m.shortBins[logBin(float(sDn), kShortLogMin, kShortLogMax)];
        }
    }
    std::sort(shorts.begin(), shorts.end());
    std::sort(longs.begin(), longs.end());
    const size_t idx = std::min(shorts.size() - 1u, size_t(double(shorts.size()) * 0.999));
    for (size_t c = 0; c < 4u; ++c) {
        m.shortChTop[c] = float(shorts[idx]);
        m.longChTop[c] = float(longs[idx]);
    }
    return m;
}

int testPackedSamplingAndBlueChannel() {
    // Pure blue highlight (BGGR site (0,0) = Blue) covering 1% of frame at S=800; G/R at S=20.
    // Odd strides must detect the Blue highlight in shortChTop[0].
    const uint32_t W = 256u, H = 256u;
    std::vector<int> rawL(size_t(W) * H, kLongBlackDefault + 5000);
    std::vector<int> rawS(size_t(W) * H, kShortBlackDefault + 20);
    for (uint32_t y = 0; y < 32u; ++y) {
        for (uint32_t x = 0; x < 32u; ++x) {
            if ((y & 1u) == 0u && (x & 1u) == 0u) {
                rawL[size_t(y) * W + x] = 16383;
                rawS[size_t(y) * W + x] = kShortBlackDefault + 800;
            }
        }
    }
    const auto lp = packRaw14(rawL, W, H);
    const auto sp = packRaw10(rawS, W, H);
    auto sample = samplePackedPair(lp.data(), size_t(W / 4u) * 7u, sp.data(), size_t(W / 4u) * 5u, W, H);
    sample.exposureNs = 10'000'000;
    sample.iso = 100;
    std::printf("  packed BGGR sample: total=%u shortChTop=[%.0f, %.0f, %.0f, %.0f]\n", sample.totalSamples,
                sample.shortChTop[0], sample.shortChTop[1], sample.shortChTop[2], sample.shortChTop[3]);
    CHECK(sample.shortChTop[0] >= 795.0f);  // Blue highlight captured!
    CHECK(sample.shortChTop[1] <= 25.0f);
    CHECK(sample.shortChTop[2] <= 25.0f);
    CHECK(sample.shortChTop[3] <= 25.0f);
    CHECK(samplePackedPair(lp.data(), size_t(W / 4u) * 7u, sp.data(), size_t(W / 4u) * 5u - 1u, W, H)
              .totalSamples == 0u);
    return 0;
}

int testLiveTimestampMatching() {
    auto& grab = LoficGrab::instance();
    grab.setActive(true);
    CHECK(grab.exposureIntent().mode == -1 && !grab.liveMeterWanted());
    LoficGrab::ExposureIntent intent;
    intent.mode = 0;
    intent.liveMeterEnabled = true;
    grab.setExposureIntent(intent);
    CHECK(grab.liveMeterWanted());

    constexpr uint32_t width = 84u, rows = 76u;
    constexpr int64_t frameA = 1'000'000'000, frameB = frameA + 33'000'000, frameC = frameB + 33'000'000;
    const auto longRaw = packRaw14(std::vector<int>(width * rows, 16383), width, rows);
    const auto shortA = packRaw10(std::vector<int>(width * rows, kShortBlackDefault + 110), width, rows);
    const auto shortB = packRaw10(std::vector<int>(width * rows, kShortBlackDefault + 710), width, rows);
    constexpr size_t shortPitch = width / 4u * 5u;
    const auto latest = [&] {
        const auto now = std::chrono::duration_cast<std::chrono::nanoseconds>(
            std::chrono::steady_clock::now().time_since_epoch()).count();
        return grab.latestMeterSample(now);
    };

    // Long and nearby metadata arrive first. A neighbouring Short or result must not complete the sample.
    grab.sampleLiveMeter(frameA, longRaw.data(), width, rows);
    grab.offerMeterShort(frameB, shortB.data(), shortPitch, width, rows);
    grab.offerResult(frameB, 300, 2'000'000, {});
    CHECK(!latest());
    grab.offerMeterShort(frameA, shortA.data(), shortPitch, width, rows);
    CHECK(!latest());
    grab.offerResult(frameA, 100, 7'000'000, {});
    auto sample = latest();
    CHECK(sample && sample->timestampNs == frameA && sample->iso == 100 && sample->exposureNs == 7'000'000);
    CHECK(sample->totalSamples == sample->longClippedSamples && sample->maxShortTop() == 110.0f);

    // Short and result can also arrive first, with a different exposure and highlight level.
    grab.sampleLiveMeter(frameB, longRaw.data(), width, rows);
    sample = latest();
    CHECK(sample && sample->timestampNs == frameB && sample->iso == 300 && sample->exposureNs == 2'000'000);
    CHECK(sample->maxShortTop() == 710.0f);

    // Buffered Long and old intent cannot be used after a camera session switch.
    grab.sampleLiveMeter(frameC, longRaw.data(), width, rows);
    grab.setActive(false);
    grab.setActive(true);
    CHECK(grab.exposureIntent().mode == -1 && !grab.liveMeterWanted() && !latest());
    grab.setExposureIntent(intent);
    grab.offerResult(frameC, 400, 5'000'000, {});
    grab.offerMeterShort(frameC, shortB.data(), shortPitch, width, rows);
    CHECK(!latest());
    grab.setActive(false);
    return 0;
}

int testStillPairProvenanceAndIsoConversion() {
    auto& grab = LoficGrab::instance();
    grab.setActive(true);
    constexpr uint32_t width = 8u, rows = 2u;
    const auto longRaw = packRaw14(std::vector<int>(width * rows, 4000), width, rows);
    const auto shortRaw = packRaw10(std::vector<int>(width * rows, 400), width, rows);
    constexpr auto noWait = std::chrono::milliseconds(0);
    grab.request();
    grab.offerShort(99, shortRaw.data(), width, rows);
    grab.offerLong(100, longRaw.data(), width, rows);
    CHECK(!grab.wait(noWait));

    grab.request();
    grab.offerLong(101, longRaw.data(), width, rows);
    grab.offerResult(101, 150, 2'000'000, {});
    grab.offerShort(101, shortRaw.data(), width, rows);
    const auto pair = grab.wait(noWait);
    CHECK(pair && pair->resultMatched && pair->iso == 150 && pair->exposureNs == 2'000'000);

    LoficGrab::ExposureIntent intent;
    intent.mode = 0;
    intent.reportedPerRequest = 1.5;
    grab.setExposureIntent(intent);
    grab.noteViewfinderExposure(300'000'000.0, 0.5f);
    const auto shown = grab.viewfinderTargetLogExposure(
        std::chrono::duration_cast<std::chrono::nanoseconds>(
            std::chrono::steady_clock::now().time_since_epoch()).count());
    CHECK(shown && std::abs(*shown - std::log2(100'000'000.0)) < 1e-6);
    grab.setCaptureExposure(4'000'000, 200);
    CHECK(grab.captureExposure() == std::make_pair(int64_t(4'000'000), int32_t(200)));
    CHECK(grab.shotViewfinderExposure(200, 4'000'000) == 0.0);
    CHECK(grab.shotViewfinderExposure(300, 4'000'000) == 300'000'000.0);
    grab.offerResult(102, 300, 4'000'000, {});
    grab.setCaptureExposure(8'000'000, 300);
    CHECK(grab.shotViewfinderExposure(450, 8'000'000) == 300'000'000.0);

    grab.setActive(false);
    CHECK(grab.captureExposure().first == 0 && grab.shotViewfinderExposure(450, 8'000'000) == 0.0);
    grab.setActive(true);
    grab.request();
    grab.offerShort(202, shortRaw.data(), width, rows);
    grab.offerLong(202, longRaw.data(), width, rows);
    grab.offerResult(201, 125, 1'000'000, {});
    grab.offerResult(202, 0, 0, {});
    const auto unmatched = grab.wait(noWait);
    CHECK(unmatched && unmatched->timestampNs == 202 && !unmatched->resultMatched);
    grab.setActive(false);
    return 0;
}

int testAutoShortEttrAndClippedBackoff() {
    // Low-DR daylight scene (100..25,000 e- at 1 ms ISO 50): Auto should lengthen shutter into Short (Short-ETTR)
    // until Short sits ~0.65 EV under clip (~610 DN = ~293,000 e- -> ~11.7x longer -> ~11.7 ms)!
    std::vector<double> scene(4000);
    for (size_t i = 0; i < scene.size(); ++i) scene[i] = 100.0 * std::pow(250.0, double(i) / double(scene.size() - 1));
    auto m = sampleFromElectrons(scene, 1'000'000, 50);
    SolveConfig cfg;
    cfg.mode = Mode::Auto;
    cfg.shutterMaxNs = 33'333'333;
    const auto sol = solve(m, cfg);
    std::printf("  Auto Short-ETTR: 1.0 ms -> %.2f ms ISO %d (headroom=%.2f EV)\n", sol.shutterNs / 1e6, sol.iso,
                sol.shortHeadroomEv);
    CHECK(sol.shutterNs > 9'000'000 && sol.shutterNs < 15'000'000);
    CHECK(sol.iso == 50);
    CHECK(!sol.shutterCapped);

    // When the highlights allow more than either ceiling, Auto follows the selected limit and snaps
    // down to a whole 50 Hz light period.
    const auto dim = sampleFromElectrons(std::vector<double>(4000, 300.0), 1'000'000, 50);
    cfg.flickerPeriodNs = 10'000'000;
    CHECK(solve(dim, cfg).shutterNs == 30'000'000);
    cfg.shutterMaxNs = 66'666'667;
    const auto longer = solve(dim, cfg);
    CHECK(longer.shutterCapped);
    CHECK(longer.shutterNs == 60'000'000);
    LiveController live;
    cfg.shutterMaxNs = 33'333'333;
    CHECK(live.update(dim, cfg, 1'000'000).shutterNs == 30'000'000);
    cfg.shutterMaxNs = 66'666'667;
    for (uint64_t frame = 1; frame <= 60; ++frame)
        live.update(dim, cfg, 1'000'000 + frame * 33'333'333);
    CHECK(live.last().shutterNs == longer.shutterNs);
    cfg.mode = Mode::IsoPriority;
    cfg.lockedIso = 200;
    const auto locked = solve(dim, cfg);
    CHECK(locked.shutterNs == longer.shutterNs && locked.iso == 200);
    cfg.mode = Mode::Auto;
    cfg.flickerPeriodNs = 0;

    // Clipped Short scene: Short already at 959 -> must back off shutter by ~1.5 EV closed-loop!
    std::vector<double> clipped(4000, 600'000.0);
    auto mc = sampleFromElectrons(clipped, 10'000'000, 50);
    const auto solC = solve(mc, cfg);
    std::printf("  Clipped Short backoff: 10.0 ms -> %.2f ms (clipped=%d)\n", solC.shutterNs / 1e6,
                solC.shortWasClipped ? 1 : 0);
    CHECK(solC.shortWasClipped);
    CHECK(solC.shutterNs < 4'500'000);  // pulled back > 1.1 EV
    return 0;
}

int testShutterPriorityPerceptualIsoRegimes() {
    SolveConfig cfg;
    cfg.mode = Mode::ShutterPriority;
    cfg.lockedShutterNs = 20'000'000;  // 1/50 s fixed
    cfg.shutterMaxNs = 200'000'000;
    cfg.frames = 4;
    cfg.guidedMerge = true;

    // 1. Night street + 5% bright lamps: lamps are already in Short at every ISO -> must pick high ISO (~797),
    //    NOT collapse to ISO 50!
    {
        std::vector<double> e(10000);
        for (size_t i = 0; i < e.size(); ++i) {
            const double u = double(i) / double(e.size());
            if (u < 0.60) e[i] = 1.0 + 14.0 * (u / 0.60);
            else if (u < 0.95) e[i] = 15.0 * std::pow(500.0 / 15.0, (u - 0.60) / 0.35);
            else e[i] = 50000.0 * std::pow(4.0, (u - 0.95) / 0.05);
        }
        const auto sol = solve(sampleFromElectrons(e, 20'000'000, 100), cfg);
        std::printf("  S-ETTR Night+lamps: ISO %d (cost %.3f dB vs base %.3f dB)\n", sol.iso, sol.bestCostDb,
                    sol.baseIsoCostDb);
        CHECK(sol.shutterNs == 20'000'000);
        CHECK(sol.iso >= 600);
        CHECK(sol.bestCostDb < sol.baseIsoCostDb - 0.5f);
    }

    // 2. Dim room + bright window (mirrors real 17U indoor doorway DNG): must pick intermediate sweet-spot ISO
    //    (e.g. 150..500), avoiding both ISO 50 shadow penalty and ISO 797 midtone Short spill!
    {
        std::vector<double> e(10000);
        for (size_t i = 0; i < e.size(); ++i) {
            const double u = double(i) / double(e.size());
            if (u < 0.15) e[i] = 4.0 + 20.0 * (u / 0.15);
            else if (u < 0.94) e[i] = 24.0 * std::pow(4500.0 / 24.0, (u - 0.15) / 0.79);
            else e[i] = 50000.0 * std::pow(3.0, (u - 0.94) / 0.06);
        }
        const auto sol = solve(sampleFromElectrons(e, 20'000'000, 400), cfg);
        std::printf("  S-ETTR Dim room+door: ISO %d (cost %.3f dB vs base %.3f dB)\n", sol.iso, sol.bestCostDb,
                    sol.baseIsoCostDb);
        CHECK(sol.iso >= 120 && sol.iso <= 450);
    }

    // 3. Daylight fast shutter + sky (darkest shadows >= 60 e-, already shot-noise dominated): stay at ISO 50!
    {
        std::vector<double> e(10000);
        for (size_t i = 0; i < e.size(); ++i) {
            const double u = double(i) / double(e.size());
            if (u < 0.05) e[i] = 60.0 * std::pow(4.0, u / 0.05);
            else if (u < 0.85) e[i] = 240.0 * std::pow(15000.0 / 240.0, (u - 0.05) / 0.80);
            else e[i] = 40000.0 * std::pow(5.0, (u - 0.85) / 0.15);
        }
        const auto sol = solve(sampleFromElectrons(e, 20'000'000, 100), cfg);
        std::printf("  S-ETTR Daylight+sky: ISO %d (cost %.3f dB vs base %.3f dB)\n", sol.iso, sol.bestCostDb,
                    sol.baseIsoCostDb);
        CHECK(sol.iso == 50);
    }

    // 4. Low-DR dark studio (max 800 e-): everything fits in Long -> full ISO 797!
    {
        std::vector<double> e(10000);
        for (size_t i = 0; i < e.size(); ++i) e[i] = 2.0 * std::pow(400.0, double(i) / double(e.size()));
        const auto sol = solve(sampleFromElectrons(e, 20'000'000, 50), cfg);
        std::printf("  S-ETTR Dark studio: ISO %d (cost %.3f dB vs base %.3f dB)\n", sol.iso, sol.bestCostDb,
                    sol.baseIsoCostDb);
        CHECK(sol.iso == kIsoAnalogMax);
    }

    // 5. Wide log-uniform 2..20,000 e- (0% clipped at ISO 50): intentionally pushes top ~5% into LOFIC Zone 1/2
    //    (ISO > 100) to recover cleaner 2..10 e- shadows while stopping well before ISO 797!
    {
        std::vector<double> e(10000);
        for (size_t i = 0; i < e.size(); ++i) e[i] = 2.0 * std::pow(10000.0, double(i) / double(e.size()));
        const auto sol = solve(sampleFromElectrons(e, 20'000'000, 50), cfg);
        std::printf("  S-ETTR Log-uniform 2..20k e-: ISO %d (cost %.3f dB vs base %.3f dB)\n", sol.iso, sol.bestCostDb,
                    sol.baseIsoCostDb);
        CHECK(sol.iso >= 110 && sol.iso <= 250);
        CHECK(sol.bestCostDb < sol.baseIsoCostDb - 0.15f);
    }
    return 0;
}

int testLiveControllerAndViewfinderHeadroom() {
    // LiveController must lock ShutterPriority shutter immediately and converge ISO smoothly.
    std::vector<double> e(4000);
    for (size_t i = 0; i < e.size(); ++i) e[i] = 2.0 * std::pow(300.0, double(i) / double(e.size()));
    LiveController live;
    SolveConfig cfg;
    cfg.mode = Mode::ShutterPriority;
    cfg.lockedShutterNs = 10'000'000;
    cfg.shutterMaxNs = 200'000'000;
    uint64_t ts = 1'000'000'000ull;
    // Start at ISO 50 on a bright scene, then transition to dark studio: ISO must rise smoothly to 797.
    std::vector<double> bright(4000, 10000.0);
    auto s0 = live.update(sampleFromElectrons(bright, 10'000'000, 50), cfg, ts);
    CHECK(s0.shutterNs == 10'000'000 && s0.iso == 50);
    for (int f = 1; f <= 30; ++f) {
        ts += 100'000'000ull;
        s0 = live.update(sampleFromElectrons(e, 10'000'000, s0.iso), cfg, ts);
    }
    std::printf("  LiveController dark transition: shutter=%lldms iso=%d\n", (long long)(s0.shutterNs / 1'000'000),
                s0.iso);
    CHECK(s0.shutterNs == 10'000'000);
    CHECK(s0.iso >= 700);

    // Viewfinder merge headroom scaling when Long is overexposed (viewfinderGain < 1.0):
    // At gain=0.125 (-3 EV), ISO 200 (k=828, fullShort=51.7x): headroom must expand past old 16x cap up to full Short!
    const auto rNormal = loficViewfinderRange(828.0f, 1.0f, 64.0f);
    const auto rOver3 = loficViewfinderRange(828.0f, 0.125f, 64.0f);
    std::printf("  VF headroom ISO 200: gain=1.0 -> %.1fx | gain=0.125 (-3 EV) -> %.1fx (outScale=%.4f)\n",
                rNormal.headroom, rOver3.headroom, rOver3.outScale);
    CHECK(std::fabs(rNormal.headroom - 16.0f) < 0.01f);
    CHECK(rOver3.headroom > 50.0f && rOver3.headroom * 0.125f <= 64.0f);
    return 0;
}

}  // namespace

int main() {
    if (testPackedSamplingAndBlueChannel() != 0) return 1;
    if (testLiveTimestampMatching() != 0) return 1;
    if (testStillPairProvenanceAndIsoConversion() != 0) return 1;
    if (testAutoShortEttrAndClippedBackoff() != 0) return 1;
    if (testShutterPriorityPerceptualIsoRegimes() != 0) return 1;
    if (testLiveControllerAndViewfinderHeadroom() != 0) return 1;
    std::puts("lofic_auto_exposure_test ok");
    return 0;
}
