#include <jni.h>
#include <sys/stat.h>
#include <unistd.h>

#include <cerrno>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "fpdf_text.h"
#include "fpdfview.h"

namespace {

// Return codes mirrored in PdfiumNative.kt.
constexpr jint kResultOk = 0;
constexpr jint kResultPasswordRequired = 1;
constexpr jint kResultWrongPassword = 2;
constexpr jint kResultCorrupted = 3;
constexpr jint kResultIoError = 4;

std::mutex g_pdfium_mutex;
bool g_pdfium_initialized = false;

void EnsureInitializedLocked() {
    if (!g_pdfium_initialized) {
        FPDF_InitLibrary();
        g_pdfium_initialized = true;
    }
}

struct PdfHandle {
    int fd;
    unsigned long file_len;
    FPDF_FILEACCESS access;
    FPDF_DOCUMENT doc;
};

int ReadBlockFromFd(void* param,
                    unsigned long position,
                    unsigned char* pBuf,
                    unsigned long size) {
    if (param == nullptr || pBuf == nullptr || size == 0) {
        return 0;
    }
    const auto* handle = static_cast<const PdfHandle*>(param);
    if (position > handle->file_len || size > handle->file_len - position) {
        return 0;
    }

    unsigned long total_read = 0;
    while (total_read < size) {
        const ssize_t n = pread(
            handle->fd,
            pBuf + total_read,
            static_cast<size_t>(size - total_read),
            static_cast<off_t>(position + total_read));
        if (n > 0) {
            total_read += static_cast<unsigned long>(n);
        } else if (n < 0 && errno == EINTR) {
            continue;
        } else {
            return 0;
        }
    }
    return 1;
}

std::string JStringToUtf8(JNIEnv* env, jstring value) {
    if (value == nullptr) {
        return {};
    }
    const jsize utf_len = env->GetStringUTFLength(value);
    if (utf_len <= 0) {
        return {};
    }
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) {
        return {};
    }
    std::string out(chars, static_cast<size_t>(utf_len));
    env->ReleaseStringUTFChars(value, chars);
    return out;
}

}  // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_io_github_premkumar4701_dailytool_engine_document_PdfiumNative_nativeOpenFd(
    JNIEnv* env,
    jclass /* clazz */,
    jint fd,
    jstring password,
    jlongArray out_handle) {
    if (fd < 0 || out_handle == nullptr || env->GetArrayLength(out_handle) < 1) {
        return kResultIoError;
    }

    const int dup_fd = dup(fd);
    if (dup_fd < 0) {
        return kResultIoError;
    }

    struct stat st {};
    if (fstat(dup_fd, &st) != 0) {
        close(dup_fd);
        return kResultIoError;
    }
    if (!S_ISREG(st.st_mode) || st.st_size <= 0) {
        close(dup_fd);
        return kResultCorrupted;
    }

    const std::string pw_str = JStringToUtf8(env, password);
    const char* pw_cstr = pw_str.empty() ? nullptr : pw_str.c_str();

    auto* handle = new PdfHandle();
    handle->fd = dup_fd;
    handle->file_len = static_cast<unsigned long>(st.st_size);
    handle->access.m_FileLen = handle->file_len;
    handle->access.m_GetBlock = &ReadBlockFromFd;
    handle->access.m_Param = handle;
    handle->doc = nullptr;

    unsigned long err = FPDF_ERR_UNKNOWN;
    {
        std::lock_guard<std::mutex> lock(g_pdfium_mutex);
        EnsureInitializedLocked();
        handle->doc = FPDF_LoadCustomDocument(&handle->access, pw_cstr);
        if (handle->doc == nullptr) {
            err = FPDF_GetLastError();
        }
    }

    if (handle->doc == nullptr) {
        close(handle->fd);
        delete handle;
        switch (err) {
            case FPDF_ERR_PASSWORD:
                return pw_str.empty() ? kResultPasswordRequired : kResultWrongPassword;
            case FPDF_ERR_FILE:
                return kResultIoError;
            case FPDF_ERR_FORMAT:
            case FPDF_ERR_SECURITY:
            case FPDF_ERR_PAGE:
            default:
                return kResultCorrupted;
        }
    }

    const jlong handle_val = reinterpret_cast<jlong>(handle);
    env->SetLongArrayRegion(out_handle, 0, 1, &handle_val);
    return kResultOk;
}

JNIEXPORT jint JNICALL
Java_io_github_premkumar4701_dailytool_engine_document_PdfiumNative_nativePageCount(
    JNIEnv* /* env */,
    jclass /* clazz */,
    jlong handle_ptr) {
    if (handle_ptr == 0) {
        return -1;
    }
    auto* handle = reinterpret_cast<PdfHandle*>(handle_ptr);
    std::lock_guard<std::mutex> lock(g_pdfium_mutex);
    if (handle->doc == nullptr) {
        return -1;
    }
    return FPDF_GetPageCount(handle->doc);
}

JNIEXPORT jobjectArray JNICALL
Java_io_github_premkumar4701_dailytool_engine_document_PdfiumNative_nativeExtractPage(
    JNIEnv* env,
    jclass /* clazz */,
    jlong handle_ptr,
    jint page_index) {
    if (handle_ptr == 0 || page_index < 0) {
        return nullptr;
    }
    auto* handle = reinterpret_cast<PdfHandle*>(handle_ptr);

    std::vector<jint> codepoints;
    std::vector<jfloat> boxes;
    std::vector<jint> flags;
    float page_width = 0.0f;
    float page_height = 0.0f;
    bool ok = false;

    {
        std::lock_guard<std::mutex> lock(g_pdfium_mutex);
        if (handle->doc != nullptr) {
            const int page_count = FPDF_GetPageCount(handle->doc);
            if (page_index < page_count) {
                FPDF_PAGE page = FPDF_LoadPage(handle->doc, page_index);
                if (page != nullptr) {
                    page_width = FPDF_GetPageWidthF(page);
                    page_height = FPDF_GetPageHeightF(page);
                    FPDF_TEXTPAGE text_page = FPDFText_LoadPage(page);
                    if (text_page != nullptr) {
                        const int char_count = FPDFText_CountChars(text_page);
                        if (char_count > 0) {
                            codepoints.reserve(static_cast<size_t>(char_count));
                            boxes.reserve(static_cast<size_t>(char_count) * 4);
                            flags.reserve(static_cast<size_t>(char_count));

                            for (int i = 0; i < char_count; ++i) {
                                const unsigned int unicode = FPDFText_GetUnicode(text_page, i);
                                // Prefer loose (em-box / advance) char boxes so punctuation
                                // (commas, periods, apostrophes) and descenders share the line
                                // baseline and narrow glyphs keep their full advance width.
                                double left = 0.0;
                                double right = 0.0;
                                double bottom = 0.0;
                                double top = 0.0;
                                FS_RECTF loose {};
                                FPDF_BOOL has_box = FPDFText_GetLooseCharBox(text_page, i, &loose);
                                if (has_box && loose.right > loose.left && loose.top > loose.bottom) {
                                    left = loose.left;
                                    right = loose.right;
                                    bottom = loose.bottom;
                                    top = loose.top;
                                } else {
                                    has_box = FPDFText_GetCharBox(
                                        text_page, i, &left, &right, &bottom, &top);
                                    if (!has_box) {
                                        left = loose.left;
                                        right = loose.right;
                                        bottom = loose.bottom;
                                        top = loose.top;
                                    }
                                }

                                jint flag = 0;
                                if (FPDFText_IsGenerated(text_page, i) == 1) {
                                    flag |= 1;
                                }
                                if (FPDFText_IsHyphen(text_page, i) == 1) {
                                    flag |= 2;
                                }
                                if (FPDFText_HasUnicodeMapError(text_page, i) == 1) {
                                    flag |= 4;
                                }

                                // Convert PDF bottom-up Y coords to top-down page coords.
                                const float top_down_top = page_height - static_cast<float>(top);
                                const float top_down_bottom = page_height - static_cast<float>(bottom);

                                codepoints.push_back(static_cast<jint>(unicode));
                                boxes.push_back(static_cast<jfloat>(left));
                                boxes.push_back(top_down_top);
                                boxes.push_back(static_cast<jfloat>(right));
                                boxes.push_back(top_down_bottom);
                                flags.push_back(flag);
                            }
                        }
                        FPDFText_ClosePage(text_page);
                        ok = true;
                    }
                    FPDF_ClosePage(page);
                }
            }
        }
    }

    if (!ok) {
        return nullptr;
    }

    jclass object_cls = env->FindClass("java/lang/Object");
    if (object_cls == nullptr) {
        return nullptr;
    }
    jobjectArray result = env->NewObjectArray(4, object_cls, nullptr);
    if (result == nullptr) {
        return nullptr;
    }

    const jsize n = static_cast<jsize>(codepoints.size());
    jintArray cp_arr = env->NewIntArray(n);
    jfloatArray box_arr = env->NewFloatArray(n * 4);
    jintArray flag_arr = env->NewIntArray(n);
    jfloatArray size_arr = env->NewFloatArray(2);
    if (cp_arr == nullptr || box_arr == nullptr || flag_arr == nullptr || size_arr == nullptr) {
        return nullptr;
    }

    if (n > 0) {
        env->SetIntArrayRegion(cp_arr, 0, n, codepoints.data());
        env->SetFloatArrayRegion(box_arr, 0, n * 4, boxes.data());
        env->SetIntArrayRegion(flag_arr, 0, n, flags.data());
    }
    const jfloat page_size[2] = {page_width, page_height};
    env->SetFloatArrayRegion(size_arr, 0, 2, page_size);

    env->SetObjectArrayElement(result, 0, cp_arr);
    env->SetObjectArrayElement(result, 1, box_arr);
    env->SetObjectArrayElement(result, 2, flag_arr);
    env->SetObjectArrayElement(result, 3, size_arr);
    return result;
}

JNIEXPORT void JNICALL
Java_io_github_premkumar4701_dailytool_engine_document_PdfiumNative_nativeClose(
    JNIEnv* /* env */,
    jclass /* clazz */,
    jlong handle_ptr) {
    if (handle_ptr == 0) {
        return;
    }
    auto* handle = reinterpret_cast<PdfHandle*>(handle_ptr);
    {
        std::lock_guard<std::mutex> lock(g_pdfium_mutex);
        if (handle->doc != nullptr) {
            FPDF_CloseDocument(handle->doc);
            handle->doc = nullptr;
        }
    }
    if (handle->fd >= 0) {
        close(handle->fd);
        handle->fd = -1;
    }
    delete handle;
}

}  // extern "C"
