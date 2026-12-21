#include <jni.h>
#include <cstdlib>
#include <vector>
#include "kiss_fftr.h"

namespace {
struct KissFftHandle {
    int nFft;
    int bins; // nFft / 2 + 1
    kiss_fftr_cfg fwd;
    kiss_fftr_cfg inv;
    std::vector<kiss_fft_cpx> scratchFreq;
};
} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_naqistudio_app_core_dsp_KissFftBridge_nativeCreate(
    JNIEnv*,
    jobject,
    jint nFft
) {
    // kiss_fftr requires even nFft (handles mixed-radix factors 2, 3, 5 such as 5120 & 7680).
    if (nFft <= 0 || (nFft % 2) != 0) {
        return 0;
    }
    auto* handle = new KissFftHandle();
    handle->nFft = nFft;
    handle->bins = nFft / 2 + 1;
    handle->fwd = kiss_fftr_alloc(nFft, 0, nullptr, nullptr);
    handle->inv = kiss_fftr_alloc(nFft, 1, nullptr, nullptr);
    handle->scratchFreq.resize(handle->bins);

    if (!handle->fwd || !handle->inv) {
        if (handle->fwd) kiss_fftr_free(handle->fwd);
        if (handle->inv) kiss_fftr_free(handle->inv);
        delete handle;
        return 0;
    }
    return reinterpret_cast<jlong>(handle);
}

JNIEXPORT void JNICALL
Java_com_naqistudio_app_core_dsp_KissFftBridge_nativeForward(
    JNIEnv* env,
    jobject,
    jlong handlePtr,
    jfloatArray timeIn,
    jfloatArray realOut,
    jfloatArray imagOut
) {
    auto* handle = reinterpret_cast<KissFftHandle*>(handlePtr);
    if (!handle) return;

    jfloat* inPtr = env->GetFloatArrayElements(timeIn, nullptr);
    jfloat* rePtr = env->GetFloatArrayElements(realOut, nullptr);
    jfloat* imPtr = env->GetFloatArrayElements(imagOut, nullptr);

    kiss_fftr(handle->fwd, inPtr, handle->scratchFreq.data());

    for (int k = 0; k < handle->bins; ++k) {
        rePtr[k] = handle->scratchFreq[k].r;
        imPtr[k] = handle->scratchFreq[k].i;
    }

    env->ReleaseFloatArrayElements(timeIn, inPtr, JNI_ABORT);
    env->ReleaseFloatArrayElements(realOut, rePtr, 0);
    env->ReleaseFloatArrayElements(imagOut, imPtr, 0);
}

JNIEXPORT void JNICALL
Java_com_naqistudio_app_core_dsp_KissFftBridge_nativeInverse(
    JNIEnv* env,
    jobject,
    jlong handlePtr,
    jfloatArray realIn,
    jfloatArray imagIn,
    jfloatArray timeOut
) {
    auto* handle = reinterpret_cast<KissFftHandle*>(handlePtr);
    if (!handle) return;

    jfloat* rePtr = env->GetFloatArrayElements(realIn, nullptr);
    jfloat* imPtr = env->GetFloatArrayElements(imagIn, nullptr);
    jfloat* outPtr = env->GetFloatArrayElements(timeOut, nullptr);

    for (int k = 0; k < handle->bins; ++k) {
        handle->scratchFreq[k].r = rePtr[k];
        handle->scratchFreq[k].i = imPtr[k];
    }

    kiss_fftri(handle->inv, handle->scratchFreq.data(), outPtr);

    // kiss_fftri is unnormalized; scale by 1 / nFft to match numpy irfft.
    const float scale = 1.0f / static_cast<float>(handle->nFft);
    for (int i = 0; i < handle->nFft; ++i) {
        outPtr[i] *= scale;
    }

    env->ReleaseFloatArrayElements(realIn, rePtr, JNI_ABORT);
    env->ReleaseFloatArrayElements(imagIn, imPtr, JNI_ABORT);
    env->ReleaseFloatArrayElements(timeOut, outPtr, 0);
}

JNIEXPORT void JNICALL
Java_com_naqistudio_app_core_dsp_KissFftBridge_nativeDestroy(
    JNIEnv*,
    jobject,
    jlong handlePtr
) {
    auto* handle = reinterpret_cast<KissFftHandle*>(handlePtr);
    if (!handle) return;
    if (handle->fwd) kiss_fftr_free(handle->fwd);
    if (handle->inv) kiss_fftr_free(handle->inv);
    delete handle;
}

} // extern "C"
