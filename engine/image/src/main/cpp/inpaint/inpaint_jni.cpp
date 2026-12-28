#include <jni.h>
#include <opencv2/core.hpp>
#include <opencv2/photo.hpp>

#include <cstdint>
#include <exception>

namespace {
constexpr jint METHOD_TELEA = 0;
constexpr jint METHOD_NS = 1;
} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_premkumar4701_dailytool_engine_image_inpaint_OpenCvInpaintNative_nativeInpaint(
    JNIEnv* env,
    jobject /* thiz */,
    jintArray roiArgb,
    jint width,
    jint height,
    jbyteArray mask,
    jint method,
    jdouble radius
) {
    if (roiArgb == nullptr || mask == nullptr) {
        return JNI_FALSE;
    }
    if (width <= 0 || height <= 0 || radius <= 0.0) {
        return JNI_FALSE;
    }
    if (method != METHOD_TELEA && method != METHOD_NS) {
        return JNI_FALSE;
    }

    const jlong pixelCountLong = static_cast<jlong>(width) * static_cast<jlong>(height);
    if (pixelCountLong <= 0 || pixelCountLong > 4096LL * 4096LL) {
        return JNI_FALSE;
    }
    const jsize pixelCount = static_cast<jsize>(pixelCountLong);
    if (env->GetArrayLength(roiArgb) < pixelCount || env->GetArrayLength(mask) < pixelCount) {
        return JNI_FALSE;
    }

    jint* argbPtr = env->GetIntArrayElements(roiArgb, nullptr);
    if (argbPtr == nullptr) {
        return JNI_FALSE;
    }
    jbyte* maskPtr = env->GetByteArrayElements(mask, nullptr);
    if (maskPtr == nullptr) {
        env->ReleaseIntArrayElements(roiArgb, argbPtr, JNI_ABORT);
        return JNI_FALSE;
    }

    jboolean ok = JNI_FALSE;
    try {
        cv::Mat srcBgr(height, width, CV_8UC3);
        for (int y = 0; y < height; ++y) {
            const int rowOffset = y * width;
            cv::Vec3b* dstRow = srcBgr.ptr<cv::Vec3b>(y);
            for (int x = 0; x < width; ++x) {
                const uint32_t px = static_cast<uint32_t>(argbPtr[rowOffset + x]);
                dstRow[x][0] = static_cast<uint8_t>(px & 0xFFu);         // B
                dstRow[x][1] = static_cast<uint8_t>((px >> 8) & 0xFFu);  // G
                dstRow[x][2] = static_cast<uint8_t>((px >> 16) & 0xFFu); // R
            }
        }

        cv::Mat maskMat(height, width, CV_8UC1, reinterpret_cast<uint8_t*>(maskPtr));
        cv::Mat dstBgr;
        const int cvFlags = (method == METHOD_NS) ? cv::INPAINT_NS : cv::INPAINT_TELEA;
        cv::inpaint(srcBgr, maskMat, dstBgr, static_cast<double>(radius), cvFlags);

        for (int y = 0; y < height; ++y) {
            const int rowOffset = y * width;
            const cv::Vec3b* srcRow = dstBgr.ptr<cv::Vec3b>(y);
            for (int x = 0; x < width; ++x) {
                const uint32_t alpha = static_cast<uint32_t>(argbPtr[rowOffset + x]) & 0xFF000000u;
                const uint32_t r = static_cast<uint32_t>(srcRow[x][2]) << 16;
                const uint32_t g = static_cast<uint32_t>(srcRow[x][1]) << 8;
                const uint32_t b = static_cast<uint32_t>(srcRow[x][0]);
                argbPtr[rowOffset + x] = static_cast<jint>(alpha | r | g | b);
            }
        }
        ok = JNI_TRUE;
    } catch (const cv::Exception&) {
        ok = JNI_FALSE;
    } catch (const std::exception&) {
        ok = JNI_FALSE;
    }

    env->ReleaseByteArrayElements(mask, maskPtr, JNI_ABORT);
    env->ReleaseIntArrayElements(roiArgb, argbPtr, ok == JNI_TRUE ? 0 : JNI_ABORT);
    return ok;
}
