#include <jni.h>
#include <string>
#include <vector>

#include "mnn_tts_engine.h"

namespace {
ruvoice::MnnTtsEngine g_engine;
std::string g_last_error;

std::string jstrToStd(JNIEnv* env, jstring s) {
    if (!s) return "";
    const char* chars = env->GetStringUTFChars(s, nullptr);
    std::string out(chars ? chars : "");
    if (chars) env->ReleaseStringUTFChars(s, chars);
    return out;
}
}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_ru_ruvoicelegacy_tts_nativebridge_MnnTtsBridge_nativeLoadModel(
        JNIEnv* env, jclass, jstring modelDir, jint numThreads) {
    std::string dir = jstrToStd(env, modelDir);
    std::string err;
    bool ok = g_engine.load(dir, static_cast<int>(numThreads), err);
    g_last_error = err;
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_ru_ruvoicelegacy_tts_nativebridge_MnnTtsBridge_nativeUnloadModel(JNIEnv*, jclass) {
    g_engine.unload();
}

JNIEXPORT jboolean JNICALL
Java_ru_ruvoicelegacy_tts_nativebridge_MnnTtsBridge_nativeIsLoaded(JNIEnv*, jclass) {
    return g_engine.isLoaded() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_ru_ruvoicelegacy_tts_nativebridge_MnnTtsBridge_nativeCancel(JNIEnv*, jclass) {
    g_engine.cancel();
}

JNIEXPORT void JNICALL
Java_ru_ruvoicelegacy_tts_nativebridge_MnnTtsBridge_nativeResetCancel(JNIEnv*, jclass) {
    g_engine.resetCancel();
}

JNIEXPORT jboolean JNICALL
Java_ru_ruvoicelegacy_tts_nativebridge_MnnTtsBridge_nativeProbeModel(JNIEnv*, jclass) {
    std::string err;
    bool ok = g_engine.probe(err);
    g_last_error = err;
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_ru_ruvoicelegacy_tts_nativebridge_MnnTtsBridge_nativeGetSampleRate(JNIEnv*, jclass) {
    return static_cast<jint>(g_engine.sampleRate());
}

JNIEXPORT jstring JNICALL
Java_ru_ruvoicelegacy_tts_nativebridge_MnnTtsBridge_nativeGetRuntimeInfo(JNIEnv* env, jclass) {
    return env->NewStringUTF(g_engine.runtimeInfo().c_str());
}

JNIEXPORT jstring JNICALL
Java_ru_ruvoicelegacy_tts_nativebridge_MnnTtsBridge_nativeGetLastError(JNIEnv* env, jclass) {
    return env->NewStringUTF(g_last_error.c_str());
}

JNIEXPORT jshortArray JNICALL
Java_ru_ruvoicelegacy_tts_nativebridge_MnnTtsBridge_nativeSynthesizeSegment(
        JNIEnv* env, jclass,
        jintArray tokenIds, jintArray typeIds, jintArray focusMask,
        jint speakerId, jfloat speechRate, jfloat pitchScale) {
    if (!tokenIds || !typeIds || !focusMask) {
        g_last_error = "Null input array";
        return nullptr;
    }
    jsize len = env->GetArrayLength(tokenIds);
    if (len <= 0 || env->GetArrayLength(typeIds) != len || env->GetArrayLength(focusMask) != len) {
        g_last_error = "Mismatched input array lengths";
        return nullptr;
    }

    jint* tok = env->GetIntArrayElements(tokenIds, nullptr);
    jint* typ = env->GetIntArrayElements(typeIds, nullptr);
    jint* foc = env->GetIntArrayElements(focusMask, nullptr);

    std::vector<int16_t> pcm;
    std::string err;
    bool ok = g_engine.synthesize(
            reinterpret_cast<const int32_t*>(tok),
            reinterpret_cast<const int32_t*>(typ),
            reinterpret_cast<const int32_t*>(foc),
            static_cast<int>(len),
            static_cast<int>(speakerId),
            static_cast<float>(speechRate),
            static_cast<float>(pitchScale),
            pcm,
            err);

    env->ReleaseIntArrayElements(tokenIds, tok, JNI_ABORT);
    env->ReleaseIntArrayElements(typeIds, typ, JNI_ABORT);
    env->ReleaseIntArrayElements(focusMask, foc, JNI_ABORT);

    g_last_error = err;
    if (!ok) {
        return nullptr;
    }

    jshortArray res = env->NewShortArray(static_cast<jsize>(pcm.size()));
    if (!res) {
        g_last_error = "Failed to allocate PCM jshortArray";
        return nullptr;
    }
    env->SetShortArrayRegion(res, 0, static_cast<jsize>(pcm.size()),
                             reinterpret_cast<const jshort*>(pcm.data()));
    return res;
}

}  // extern "C"
