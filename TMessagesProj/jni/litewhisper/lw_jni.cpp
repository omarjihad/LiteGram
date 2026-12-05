// LiteGram JNI bridge to whisper.cpp
#include <jni.h>
#include <mutex>
#include <string>
#include "whisper.h"

static whisper_context *g_ctx = nullptr;
static std::string g_path;
static std::mutex g_lock;

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_telegram_messenger_LiteGramWhisper_nativeTranscribe(JNIEnv *env, jclass, jstring jpath, jfloatArray jpcm, jstring jlang, jint threads) {
    std::lock_guard<std::mutex> guard(g_lock);
    const char *p = env->GetStringUTFChars(jpath, nullptr);
    std::string path(p);
    env->ReleaseStringUTFChars(jpath, p);
    if (g_ctx == nullptr || g_path != path) {
        if (g_ctx != nullptr) {
            whisper_free(g_ctx);
            g_ctx = nullptr;
        }
        whisper_context_params cp = whisper_context_default_params();
        cp.use_gpu = false;
        g_ctx = whisper_init_from_file_with_params(path.c_str(), cp);
        g_path = path;
    }
    if (g_ctx == nullptr) {
        return nullptr;
    }
    const char *l = env->GetStringUTFChars(jlang, nullptr);
    std::string lang(l);
    env->ReleaseStringUTFChars(jlang, l);

    jsize n = env->GetArrayLength(jpcm);
    jfloat *pcm = env->GetFloatArrayElements(jpcm, nullptr);

    whisper_full_params wp = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    wp.language = lang.c_str();
    wp.n_threads = threads;
    wp.translate = false;
    wp.print_progress = false;
    wp.print_realtime = false;
    wp.print_special = false;
    wp.print_timestamps = false;
    wp.no_timestamps = true;
    wp.suppress_blank = true;

    int r = whisper_full(g_ctx, wp, pcm, n);
    env->ReleaseFloatArrayElements(jpcm, pcm, JNI_ABORT);

    std::string out;
    if (r == 0) {
        int segments = whisper_full_n_segments(g_ctx);
        for (int i = 0; i < segments; i++) {
            out += whisper_full_get_segment_text(g_ctx, i);
        }
    }
    jbyteArray arr = env->NewByteArray((jsize) out.size());
    env->SetByteArrayRegion(arr, 0, (jsize) out.size(), (const jbyte *) out.data());
    return arr;
}
