#pragma once
// Rawr 17U fork: a photo frame put into a finished JPEG without saving the photo again.
// The photo's own DCT blocks are copied as they are. Only the blocks the frame touches (its text, its borders) are
// encoded from pixels, with the photo's own quantisation tables and chroma sampling.

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace rawrcam::encoding {

struct FramedPicture {
    // The whole framed picture, photo and frame, in the JPEG's stored orientation: RGBA, 8 bits.
    const std::uint8_t* rgba = nullptr;
    std::size_t rgbaStride = 0;
    // One byte per pixel, anything but 0 where the frame was drawn (and where there is no photo).
    const std::uint8_t* drawn = nullptr;
    std::size_t drawnStride = 0;
    std::uint32_t width = 0, height = 0;
    // Where the photo's top left pixel sits. Multiples of kFramedJpegGrid, or the blocks cannot be copied.
    std::uint32_t left = 0, top = 0;
};
constexpr std::uint32_t kFramedJpegGrid = 16;

struct FramedJpegStats {
    std::uint64_t copiedBlocks = 0, encodedBlocks = 0;
};

// [source] is the photo's JPEG. [exif] is the APP1 block to write (marker and length included, may be empty).
// [hdr], when not empty, is a small Ultra HDR JPEG that carries the framed gain map: its gain map and its descriptions of
// it go into the result, its own picture does not. Without it the source's other APP segments are kept.
// False with [error] when the picture cannot be made this way; nothing is written to [out] then.
bool framedJpeg(const std::uint8_t* source, std::size_t sourceSize, const FramedPicture& picture,
                const std::vector<std::uint8_t>& exif, const std::vector<std::uint8_t>& hdr,
                std::vector<std::uint8_t>& out, FramedJpegStats& stats, std::string& error);

}  // namespace rawrcam::encoding
