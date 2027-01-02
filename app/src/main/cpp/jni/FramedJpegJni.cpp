// Rawr 17U fork: a photo frame put into the photo's own JPEG (encoding/jpeg/FramedJpeg), for frame/FramedJpegNative.kt.
#include <android/bitmap.h>
#include <jni.h>

#include <cstdint>
#include <fstream>
#include <string>
#include <vector>

#include "encoding/jpeg/FramedJpeg.h"

namespace {
std::vector<std::uint8_t> bytes(JNIEnv* env, jbyteArray array) {
    std::vector<std::uint8_t> out(array ? static_cast<std::size_t>(env->GetArrayLength(array)) : 0);
    if (!out.empty()) env->GetByteArrayRegion(array, 0, static_cast<jsize>(out.size()), reinterpret_cast<jbyte*>(out.data()));
    return out;
}
struct Pixels {
    Pixels(JNIEnv* e, jobject b) : env(e), bitmap(b) {
        if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
            AndroidBitmap_lockPixels(env, bitmap, &data) != ANDROID_BITMAP_RESULT_SUCCESS) data = nullptr;
    }
    ~Pixels() { if (data) AndroidBitmap_unlockPixels(env, bitmap); }
    Pixels(const Pixels&) = delete;
    Pixels& operator=(const Pixels&) = delete;
    JNIEnv* env;
    jobject bitmap;
    AndroidBitmapInfo info{};
    void* data = nullptr;
};
}  // namespace

// "ok ..." with what was copied and what was encoded, or "no: " and why.
extern "C" JNIEXPORT jstring JNICALL Java_com_rawr_camera_frame_FramedJpegNative_write(
    JNIEnv* env, jobject, jbyteArray source, jobject framed, jobject drawn, jint left, jint top, jbyteArray exif, jbyteArray hdr, jstring path) {
    std::string answer;
    try {
        const auto photo = bytes(env, source), details = bytes(env, exif), gain = bytes(env, hdr);
        std::vector<std::uint8_t> out;
        rawrcam::encoding::FramedJpegStats stats;
        std::string error;
        bool done = false;
        {
            const Pixels picture(env, framed), mask(env, drawn);
            if (!picture.data || !mask.data || picture.info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
                mask.info.format != ANDROID_BITMAP_FORMAT_A_8 || mask.info.width != picture.info.width ||
                mask.info.height != picture.info.height || left < 0 || top < 0) {
                error = "the pictures cannot be read";
            } else {
                rawrcam::encoding::FramedPicture p;
                p.rgba = static_cast<const std::uint8_t*>(picture.data);
                p.rgbaStride = picture.info.stride;
                p.drawn = static_cast<const std::uint8_t*>(mask.data);
                p.drawnStride = mask.info.stride;
                p.width = picture.info.width;
                p.height = picture.info.height;
                p.left = static_cast<std::uint32_t>(left);
                p.top = static_cast<std::uint32_t>(top);
                done = rawrcam::encoding::framedJpeg(photo.data(), photo.size(), p, details, gain, out, stats, error);
            }
        }
        if (done) {
            const char* name = env->GetStringUTFChars(path, nullptr);
            std::ofstream file(name, std::ios::binary | std::ios::trunc);
            env->ReleaseStringUTFChars(path, name);
            file.write(reinterpret_cast<const char*>(out.data()), static_cast<std::streamsize>(out.size()));
            file.close();
            if (!file) { done = false; error = "the file could not be written"; }
        }
        answer = done ? "ok copied=" + std::to_string(stats.copiedBlocks) + " encoded=" + std::to_string(stats.encodedBlocks) : "no: " + error;
    } catch (const std::exception& e) {
        answer = std::string("no: ") + e.what();
    }
    return env->NewStringUTF(answer.c_str());
}
