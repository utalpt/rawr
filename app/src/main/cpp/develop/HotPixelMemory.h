#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace rawrcam::develop {

// Rawr 17U fork (Dec 10): hot pixels learned from long-exposure bursts, for the single frames that can't find them.
// A burst proves a site is a sensor defect (it stands out on the same site in its first and last frame); a single frame
// can't tell a defect from a star or a far light. Sites the bursts find are kept per camera and RAW size (a file in the
// app's files folder); a site found by two bursts or more is repaired in single frames' JPEG copies.
namespace HotPixelMemory {

// Adds the sites ([x0, y0, x1, y1, ...]) one burst found, then saves.
void learn(const std::string& cameraId, std::uint32_t width, std::uint32_t height, const std::vector<std::int32_t>& sites);

// The sites found by [minHits] bursts or more, [x0, y0, ...]; empty when none.
std::vector<std::int32_t> sites(const std::string& cameraId, std::uint32_t width, std::uint32_t height, int minHits = 2);

}  // namespace HotPixelMemory
}  // namespace rawrcam::develop
