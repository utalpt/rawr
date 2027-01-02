#include "encoding/jpeg/FramedJpeg.h"

#include <algorithm>
#include <cmath>
#include <csetjmp>
#include <cstdio>
#include <cstdlib>
#include <cstring>

#include <jpeglib.h>

namespace rawrcam::encoding {
namespace {

using Bytes = std::vector<std::uint8_t>;

struct JpegError {
    jpeg_error_mgr pub;
    std::jmp_buf jump;
    char message[JMSG_LENGTH_MAX];
};
void onError(j_common_ptr info) {
    auto* e = reinterpret_cast<JpegError*>(info->err);
    (*info->err->format_message)(info, e->message);
    std::longjmp(e->jump, 1);
}
void onMessage(j_common_ptr, int) {}

// The forward DCT of one 8 x 8 block, quantised.
struct Dct {
    float c[8][8];
    Dct() {
        for (int k = 0; k < 8; ++k)
            for (int n = 0; n < 8; ++n)
                c[k][n] = static_cast<float>((k ? std::sqrt(2.0 / 8.0) : std::sqrt(1.0 / 8.0)) *
                                             std::cos((2 * n + 1) * k * 3.14159265358979323846 / 16.0));
    }
    void operator()(const float in[64], const UINT16* quant, JCOEF* out) const {
        float t[64];
        for (int y = 0; y < 8; ++y)
            for (int k = 0; k < 8; ++k) {
                float s = 0;
                for (int x = 0; x < 8; ++x) s += in[y * 8 + x] * c[k][x];
                t[y * 8 + k] = s;
            }
        for (int k = 0; k < 8; ++k)
            for (int x = 0; x < 8; ++x) {
                float s = 0;
                for (int y = 0; y < 8; ++y) s += t[y * 8 + x] * c[k][y];
                const long q = std::lround(s / static_cast<float>(quant[k * 8 + x]));
                out[k * 8 + x] = static_cast<JCOEF>(std::clamp(q, -1023L, 1023L));
            }
    }
};

// What the transcoding needs, plain data only: a libjpeg error jumps over it.
struct Work {
    jpeg_decompress_struct in;
    jpeg_compress_struct out;
    JpegError inError, outError;
    unsigned char* buffer;
    unsigned long size;
    std::uint8_t* drawnMcu;   // 1 where a minimum coded unit has to be encoded
    bool inReady, outReady;
};
void release(Work& w) {
    if (w.outReady) jpeg_destroy_compress(&w.out);
    if (w.inReady) jpeg_destroy_decompress(&w.in);
    std::free(w.buffer);
    std::free(w.drawnMcu);
    w.buffer = nullptr;
    w.drawnMcu = nullptr;
    w.outReady = w.inReady = false;
}

// One component's 8 x 8 block at (bx, by), from the framed picture's pixels. hs, vs: pixels per sample.
void blockFromPixels(const FramedPicture& p, int component, int components, std::uint32_t bx, std::uint32_t by, int hs, int vs,
                     const Dct& dct, const UINT16* quant, JCOEF* out) {
    float block[64];
    const float scale = 1.0f / static_cast<float>(hs * vs);
    for (int y = 0; y < 8; ++y)
        for (int x = 0; x < 8; ++x) {
            float s = 0;
            for (int j = 0; j < vs; ++j)
                for (int i = 0; i < hs; ++i) {
                    const std::uint32_t px = std::min((bx * 8 + x) * hs + i, p.width - 1);
                    const std::uint32_t py = std::min((by * 8 + y) * vs + j, p.height - 1);
                    const std::uint8_t* c = p.rgba + py * p.rgbaStride + px * 4;
                    const float r = c[0], g = c[1], b = c[2];
                    if (component == 0 || components == 1) s += 0.299f * r + 0.587f * g + 0.114f * b - 128.0f;
                    else if (component == 1) s += -0.168735892f * r - 0.331264108f * g + 0.5f * b;
                    else s += 0.5f * r - 0.418687589f * g - 0.081312411f * b;
                }
            block[y * 8 + x] = s * scale;
        }
    dct(block, quant, out);
}

// The framed picture as a bare JPEG (no APP segments) in w.buffer. Everything libjpeg allocates belongs to [w].
bool transcode(Work& w, const std::uint8_t* source, std::size_t sourceSize, const FramedPicture& p, const Dct& dct,
               FramedJpegStats& stats, const char*& why) {
    w.in.err = jpeg_std_error(&w.inError.pub);
    w.out.err = jpeg_std_error(&w.outError.pub);
    w.inError.pub.error_exit = w.outError.pub.error_exit = onError;
    w.inError.pub.emit_message = w.outError.pub.emit_message = onMessage;
    if (setjmp(w.inError.jump)) { why = w.inError.message; return false; }
    if (setjmp(w.outError.jump)) { why = w.outError.message; return false; }
    jpeg_create_decompress(&w.in);
    w.inReady = true;
    jpeg_create_compress(&w.out);
    w.outReady = true;
    jpeg_mem_src(&w.in, source, static_cast<unsigned long>(sourceSize));
    jpeg_read_header(&w.in, TRUE);
    jpeg_decompress_struct& in = w.in;
    if (in.data_precision != 8 || !((in.num_components == 3 && in.jpeg_color_space == JCS_YCbCr) ||
                                    (in.num_components == 1 && in.jpeg_color_space == JCS_GRAYSCALE))) {
        why = "not an 8-bit YCbCr or grey JPEG";
        return false;
    }
    const std::uint32_t mcuW = in.max_h_samp_factor * DCTSIZE, mcuH = in.max_v_samp_factor * DCTSIZE;
    for (int c = 0; c < in.num_components; ++c) {
        const jpeg_component_info& i = in.comp_info[c];
        if (in.max_h_samp_factor % i.h_samp_factor || in.max_v_samp_factor % i.v_samp_factor || (c == 0 && in.num_components == 1 && mcuW != 8)) {
            why = "unusual chroma sampling";
            return false;
        }
    }
    if (p.left % mcuW || p.top % mcuH || p.left + in.image_width > p.width || p.top + in.image_height > p.height) {
        why = "the photo is not on the block grid";
        return false;
    }
    const bool sameSize = p.width == in.image_width && p.height == in.image_height;
    jvirt_barray_ptr* from = jpeg_read_coefficients(&in);

    jpeg_compress_struct& out = w.out;
    jpeg_copy_critical_parameters(&in, &out);
    out.image_width = p.width;
    out.image_height = p.height;
    out.optimize_coding = TRUE;
    out.write_JFIF_header = FALSE;
    out.write_Adobe_marker = FALSE;
    const std::uint32_t mcusX = (p.width + mcuW - 1) / mcuW, mcusY = (p.height + mcuH - 1) / mcuH;

    // Units with anything of the frame in them, or not wholly covered by the photo.
    w.drawnMcu = static_cast<std::uint8_t*>(std::calloc(std::size_t(mcusX) * mcusY, 1));
    if (!w.drawnMcu) { why = "out of memory"; return false; }
    for (std::uint32_t my = 0; my < mcusY; ++my)
        for (std::uint32_t mx = 0; mx < mcusX; ++mx) {
            const std::uint32_t x0 = mx * mcuW, y0 = my * mcuH, x1 = std::min(x0 + mcuW, p.width), y1 = std::min(y0 + mcuH, p.height);
            bool drawn = x0 < p.left || y0 < p.top || x1 > p.left + in.image_width || y1 > p.top + in.image_height;
            for (std::uint32_t y = y0; y < y1 && !drawn; ++y) {
                const std::uint8_t* d = p.drawn + y * p.drawnStride;
                for (std::uint32_t x = x0; x < x1 && !drawn; ++x) drawn = d[x] != 0;
            }
            w.drawnMcu[std::size_t(my) * mcusX + mx] = drawn;
        }

    // Same size: the frame's blocks go into the photo's own arrays. Larger: new arrays, as the picture needs.
    jvirt_barray_ptr* to = from;
    if (!sameSize) {
        to = static_cast<jvirt_barray_ptr*>((*out.mem->alloc_small)(reinterpret_cast<j_common_ptr>(&out), JPOOL_IMAGE,
                                                                    sizeof(jvirt_barray_ptr) * in.num_components));
        for (int c = 0; c < in.num_components; ++c) {
            const jpeg_component_info& i = in.comp_info[c];
            to[c] = (*out.mem->request_virt_barray)(reinterpret_cast<j_common_ptr>(&out), JPOOL_IMAGE, FALSE,
                                                    mcusX * i.h_samp_factor, mcusY * i.v_samp_factor, i.v_samp_factor);
        }
        (*out.mem->realize_virt_arrays)(reinterpret_cast<j_common_ptr>(&out));
    }
    const std::uint32_t skipX = p.left / mcuW, skipY = p.top / mcuH;
    j_common_ptr toOwner = sameSize ? reinterpret_cast<j_common_ptr>(&in) : reinterpret_cast<j_common_ptr>(&out);
    for (int c = 0; c < in.num_components; ++c) {
        const jpeg_component_info& i = in.comp_info[c];
        const UINT16* quant = i.quant_table ? i.quant_table->quantval : in.quant_tbl_ptrs[i.quant_tbl_no]->quantval;
        const int hs = in.max_h_samp_factor / i.h_samp_factor, vs = in.max_v_samp_factor / i.v_samp_factor;
        for (std::uint32_t my = 0; my < mcusY; ++my) {
            JBLOCKARRAY rows = (*toOwner->mem->access_virt_barray)(toOwner, to[c], my * i.v_samp_factor, i.v_samp_factor, TRUE);
            const bool photoRow = my >= skipY && my - skipY < in.total_iMCU_rows;
            JBLOCKARRAY photo = sameSize || !photoRow ? nullptr
                : (*in.mem->access_virt_barray)(reinterpret_cast<j_common_ptr>(&in), from[c], (my - skipY) * i.v_samp_factor, i.v_samp_factor, FALSE);
            for (std::uint32_t mx = 0; mx < mcusX; ++mx) {
                const bool drawn = w.drawnMcu[std::size_t(my) * mcusX + mx] != 0;
                (drawn ? stats.encodedBlocks : stats.copiedBlocks) += std::uint64_t(i.h_samp_factor) * i.v_samp_factor;
                if (!drawn && sameSize) continue;
                for (int v = 0; v < i.v_samp_factor; ++v)
                    for (int h = 0; h < i.h_samp_factor; ++h) {
                        const std::uint32_t bx = mx * i.h_samp_factor + h;
                        if (drawn) blockFromPixels(p, c, in.num_components, bx, my * i.v_samp_factor + v, hs, vs, dct, quant, rows[v][bx]);
                        else std::memcpy(rows[v][bx], photo[v][(mx - skipX) * i.h_samp_factor + h], sizeof(JBLOCK));
                    }
            }
        }
    }
    jpeg_mem_dest(&out, &w.buffer, &w.size);
    jpeg_write_coefficients(&out, to);
    jpeg_finish_compress(&out);
    jpeg_finish_decompress(&in);
    return true;
}

std::uint32_t be(const std::uint8_t* p, int n) { std::uint32_t v = 0; while (n--) v = v << 8 | *p++; return v; }

struct Segment { std::uint8_t marker; std::size_t at, size; };   // size: marker and length included
// The APP and comment segments before the picture.
bool leadingSegments(const std::uint8_t* d, std::size_t n, std::vector<Segment>& list) {
    if (n < 4 || d[0] != 0xFF || d[1] != 0xD8) return false;
    for (std::size_t at = 2; at + 4 <= n;) {
        if (d[at] != 0xFF) return false;
        const std::uint8_t m = d[at + 1];
        if (m == 0xFF) { ++at; continue; }
        const std::size_t size = 2 + be(d + at + 2, 2);
        if (size < 4 || at + size > n) return false;
        if ((m >= 0xE0 && m <= 0xEF) || m == 0xFE) list.push_back({m, at, size});
        else if (m == 0xDA || m == 0xD9) return true;
        at += size;
    }
    return false;
}
bool starts(const std::uint8_t* d, const Segment& s, const char* id, std::size_t n) { return s.size >= 4 + n && !std::memcmp(d + s.at + 4, id, n); }

// The multi-picture index of an Ultra HDR JPEG: where its entries are, counted from the index's own TIFF header.
struct MultiPicture { std::size_t header = 0, entries = 0; bool little = false; std::uint32_t count = 0; };
bool readIndex(const std::uint8_t* d, std::size_t n, const Segment& s, MultiPicture& m) {
    m.header = s.at + 8;
    const std::size_t end = s.at + s.size;
    if (m.header + 8 > end || end > n) return false;
    m.little = d[m.header] == 'I';
    const auto get = [&](std::size_t at, int bytes) {
        std::uint32_t v = 0;
        for (int i = 0; i < bytes; ++i) v |= std::uint32_t(d[at + i]) << 8 * (m.little ? i : bytes - 1 - i);
        return v;
    };
    std::size_t at = m.header + get(m.header + 4, 4);
    if (at + 2 > end) return false;
    const std::uint32_t tags = get(at, 2);
    at += 2;
    if (at + 12ull * tags > end) return false;
    for (std::uint32_t i = 0; i < tags; ++i, at += 12)
        if (get(at, 2) == 0xB002) {
            m.count = get(at + 4, 4) / 16;
            m.entries = m.header + get(at + 8, 4);
        }
    return m.count >= 2 && m.entries + 16ull * m.count <= end;
}

}  // namespace

bool framedJpeg(const std::uint8_t* source, std::size_t sourceSize, const FramedPicture& picture, const Bytes& exif, const Bytes& hdr,
                Bytes& out, FramedJpegStats& stats, std::string& error) {
    std::vector<Segment> own, gain;
    if (!leadingSegments(source, sourceSize, own)) { error = "not a JPEG"; return false; }
    Segment index{};
    MultiPicture map;
    std::size_t gainAt = 0;
    if (!hdr.empty()) {
        if (!leadingSegments(hdr.data(), hdr.size(), gain)) { error = "the gain map's file is not a JPEG"; return false; }
        for (const Segment& s : gain) if (s.marker == 0xE2 && starts(hdr.data(), s, "MPF\0", 4)) index = s;
        if (!index.size || !readIndex(hdr.data(), hdr.size(), index, map)) { error = "the gain map's file has no picture index"; return false; }
        const std::uint8_t* second = hdr.data() + map.entries + 16;
        std::uint32_t offset = 0;
        for (int i = 0; i < 4; ++i) offset |= std::uint32_t(second[8 + i]) << 8 * (map.little ? i : 3 - i);
        gainAt = map.header + offset;
        if (gainAt + 4 > hdr.size() || hdr[gainAt] != 0xFF || hdr[gainAt + 1] != 0xD8) { error = "the gain map is not where its index says"; return false; }
    }

    static const Dct dct;
    Work w;
    std::memset(static_cast<void*>(&w), 0, sizeof w);
    const char* why = "failed";
    stats = {};
    if (!transcode(w, source, sourceSize, picture, dct, stats, why)) {
        error = why;
        release(w);
        return false;
    }
    Bytes result;
    result.reserve(w.size + exif.size() + 65536 + (hdr.size() > gainAt ? hdr.size() - gainAt : 0));
    const auto add = [&](const std::uint8_t* d, std::size_t n) { result.insert(result.end(), d, d + n); };
    add(w.buffer, 2);
    add(exif.data(), exif.size());
    const auto isExif = [](const std::uint8_t* d, const Segment& s) { return s.marker == 0xE1 && starts(d, s, "Exif\0", 5); };
    const auto isProfile = [](const std::uint8_t* d, const Segment& s) { return s.marker == 0xE2 && starts(d, s, "ICC_PROFILE\0", 12); };
    std::size_t indexAt = 0;
    for (const Segment& s : own) {
        if (isExif(source, s) && !exif.empty()) continue;
        const bool aboutGain = (s.marker == 0xE2 && (starts(source, s, "MPF\0", 4) || starts(source, s, "urn:iso:std:iso:ts:21496", 24))) ||
                               (s.marker == 0xE1 && !isExif(source, s));
        // With a gain map the descriptions of it come from its own file; without one, the index and the map's text would
        // point at a picture that is not there.
        static constexpr char kGain[] = "hdrgm:";
        const std::uint8_t *from = source + s.at, *to = from + s.size;
        const bool saysGain = s.marker == 0xE1 && std::search(from, to, kGain, kGain + sizeof kGain - 1) != to;
        if (hdr.empty() ? ((s.marker == 0xE2 && aboutGain) || saysGain) : (aboutGain || s.marker == 0xE0)) continue;
        add(source + s.at, s.size);
    }
    if (!hdr.empty())
        for (const Segment& s : gain) {
            if (isExif(hdr.data(), s) || isProfile(hdr.data(), s) || s.marker == 0xE0 || s.marker == 0xFE) continue;
            if (s.at == index.at) indexAt = result.size();
            add(hdr.data() + s.at, s.size);
        }
    add(w.buffer + 2, w.size - 2);
    release(w);
    if (!hdr.empty()) {
        // The index counts from its own header: the first picture's new size, and where the gain map now starts.
        const std::uint32_t primary = static_cast<std::uint32_t>(result.size());
        const std::size_t header = indexAt + (map.header - index.at), entries = indexAt + (map.entries - index.at);
        const auto put = [&](std::size_t at, std::uint32_t v) {
            for (int i = 0; i < 4; ++i) result[at + i] = std::uint8_t(v >> 8 * (map.little ? i : 3 - i));
        };
        put(entries + 4, primary);
        put(entries + 16 + 8, static_cast<std::uint32_t>(primary - header));
        add(hdr.data() + gainAt, hdr.size() - gainAt);
    }
    out.swap(result);
    return true;
}

}  // namespace rawrcam::encoding
