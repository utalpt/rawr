// Rawr 17U fork, burst viewer: a frame saved on its own carries its date and the 35 mm focal length, the CinemaDNG sequence neither;
// and the exposure its JPEG gets (renderer/BurstExposure.h).
#include <sys/mman.h>
#include <tinydng.h>
#include <unistd.h>

#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

#include "encoding/LensMetadata.h"
#include "renderer/BurstExposure.h"
#include "renderer/SourceCaptureExif.h"
#include "video/RawVideoConvert.h"

#define CHECK(x) do { if (!(x)) { std::fprintf(stderr, "%s:%d: %s\n", __FILE__, __LINE__, #x); std::exit(1); } } while (0)

namespace {
constexpr uint32_t kWidth = 64, kHeight = 48;
constexpr int64_t kStart = 1798776278753;  // 2027-01-01 04:04:38.753 UTC

template <typename T>
void put(std::vector<uint8_t>& out, T v) {
    const auto* p = reinterpret_cast<const uint8_t*>(&v);
    out.insert(out.end(), p, p + sizeof v);
}
void record(std::vector<uint8_t>& out, const char* tag, int64_t ts, const std::vector<uint8_t>& payload) {
    out.insert(out.end(), tag, tag + 4);
    put<uint32_t>(out, uint32_t(payload.size()));
    put<int64_t>(out, ts);
    out.insert(out.end(), payload.begin(), payload.end());
}
// Two frames 1.5 s apart. Their tile is no LJPEG: the compressed DNG copies it as it is.
int recording() {
    std::vector<uint8_t> out{'R', 'R', 'A', 'W'};
    const std::string header = "{\"burstIntervalMs\":1500}";
    put<uint32_t>(out, 1);
    put<uint32_t>(out, uint32_t(header.size()));
    out.insert(out.end(), header.begin(), header.end());
    for (int i = 0; i < 2; ++i) {
        const int64_t ts = 1'000'000'000 + int64_t(i) * 1'500'000'000;
        std::vector<uint8_t> meta;
        for (int k = 0; k < 4; ++k) put<float>(meta, 1024.0f);
        put<float>(meta, 16383.0f);
        for (float v : {0.5f, 1.0f, 0.6f}) put<float>(meta, v);
        put<int32_t>(meta, 400);
        put<int64_t>(meta, 20'000'000);
        record(out, "META", ts, meta);
        std::vector<uint8_t> frame;
        for (uint32_t v : {kWidth, kHeight, 14u, kHeight, 1u, 101u}) put<uint32_t>(frame, v);
        frame.resize(frame.size() + 101, uint8_t(0x5A + i));
        record(out, "VFRM", ts, frame);
    }
    const int fd = memfd_create("burst", 0);
    CHECK(fd >= 0 && write(fd, out.data(), out.size()) == ssize_t(out.size()));
    return fd;
}
std::vector<uint8_t> dng(rawrcam::video::RawVideoConverter& c, size_t index) {
    const int fd = memfd_create("dng", 0);
    std::string error;
    CHECK(c.writeDng(index, fd, true, error));
    std::vector<uint8_t> out(size_t(lseek(fd, 0, SEEK_END)));
    CHECK(pread(fd, out.data(), out.size(), 0) == ssize_t(out.size()));
    ::close(fd);
    return out;
}
uint32_t at(const std::vector<uint8_t>& d, size_t offset, int bytes) {
    CHECK(offset + size_t(bytes) <= d.size());
    uint32_t v = 0;
    std::memcpy(&v, d.data() + offset, size_t(bytes));
    return v;
}
// Value (or where it is) of [tag] in the IFD at [ifd]; 0: not there. The tags must come in order.
uint32_t value(const std::vector<uint8_t>& d, uint32_t ifd, uint16_t tag) {
    uint32_t found = 0, last = 0;
    for (uint32_t i = 0, n = at(d, ifd, 2); i < n; ++i) {
        const uint32_t e = ifd + 2 + i * 12, t = at(d, e, 2);
        CHECK(t > last);
        last = t;
        if (t == tag) found = at(d, e + 8, 4);
    }
    return found;
}
rawrcam::video::RawDngParams params() {
    rawrcam::video::RawDngParams p;
    p.make = "Xiaomi";
    p.model = p.uniqueModel = "17 Ultra";
    p.software = "Rawr";
    p.colorMatrix1 = {1, 0, 0, 0, 1, 0, 0, 0, 1};
    p.illuminant1 = 21;
    p.focalLengthMm = 9.0;
    p.aperture = 1.67;
    return p;
}
}  // namespace

int main() {
    rawrcam::video::RawVideoConverter c;
    std::string error;
    CHECK(c.open(recording(), error));
    c.setParams(params());
    CHECK(c.outputCount() == 2);
    const auto plain = dng(c, 1);
    CHECK(value(plain, 8, 34665) == 0 && value(plain, 8, 306) == 0);
    CHECK(at(plain, value(plain, 8, 324), 1) == 0x5B);

    rawrcam::video::RawVideoConverter::Still tele{100, kStart, -240};
    const auto stood = rawrcam::encoding::teleZoomExif(100.0);
    tele.focalMm = stood.focalMm;
    tele.fNumber = stood.fNumber;
    c.setStill(tele);
    const auto far = dng(c, 0);
    const uint32_t own = value(far, 8, 34665);
    CHECK(value(far, own, 41989) == 100);
    CHECK(at(far, value(far, own, 37386), 4) == 26500 && at(far, value(far, own, 33437), 4) == 296);

    c.setStill({23, kStart, -240});
    const auto still = dng(c, 1);
    const uint32_t exif = value(still, 8, 34665);
    CHECK(exif > 8 && exif % 2 == 0);
    CHECK(std::string(reinterpret_cast<const char*>(still.data()) + value(still, exif, 36867)) == "2027:01:01 00:04:40");
    CHECK(std::string(reinterpret_cast<const char*>(still.data()) + value(still, 8, 306)) == "2027:01:01 00:04:40");
    CHECK(value(still, exif, 41989) == 23 && value(still, exif, 34855) == 400);
    const uint32_t tile = value(still, 8, 324);
    CHECK(tile + 101 == still.size() && at(still, tile, 1) == 0x5B && at(still, tile - 1, 1) != 0x5B);

    // As the Renderer reads it.
    tinydng_error failed{};
    tinydng_config config{};
    auto* context = tinydng_context_create(&config, &failed);
    tinydng_open_options options{};
    options.flags = TINYDNG_OPEN_PARSE_SUBIFDS | TINYDNG_OPEN_METADATA_ONLY;
    tinydng_document* document = nullptr;
    CHECK(tinydng_open_memory(context, still.data(), still.size(), &options, &document, &failed) == TINYDNG_OK);
    const auto* image = tinydng_image_get(document, 0);
    CHECK(image && image->cfa.present);
    const auto read = rawrcam::renderer::readSourceCaptureExif(image->exif, tinydng_document_exif(document), nullptr, &image->raw);
    CHECK(read.dateTimeOriginal == "2027:01:01 00:04:40" && read.offsetTimeOriginal == "-04:00" && read.subsecTimeOriginal == "253");
    CHECK(read.focalLength35mm == 23 && read.sensitivity == 400 && read.exposureTimeNs == 20'000'000);
    CHECK(read.focalLengthMm && std::abs(*read.focalLengthMm - 9.0f) < 0.01f && read.fNumber && std::abs(*read.fNumber - 1.67f) < 0.01f);
    tinydng_context_destroy(context);

    using rawrcam::renderer::burstGainEv;
    CHECK(burstGainEv(1.0f, 10.0f) == 1.0f);   // by day, the camera's
    CHECK(burstGainEv(2.5f, 0.0f) == 0.0f);    // by night, as taken
    CHECK(burstGainEv(2.5f, -3.0f) == 0.0f);
    CHECK(burstGainEv(-1.0f, 10.0f) == 0.0f);  // never under 1x
    CHECK(burstGainEv(9.0f, 10.0f) == 3.0f);
    CHECK(burstGainEv(1.0f, 3.0f) > 0.0f && burstGainEv(1.0f, 3.0f) < burstGainEv(1.0f, 5.0f));
    CHECK(burstGainEv(std::nanf(""), 10.0f) == 0.0f && burstGainEv(1.0f, std::nanf("")) == 0.0f);
    std::puts("burst_still_test OK");
}
