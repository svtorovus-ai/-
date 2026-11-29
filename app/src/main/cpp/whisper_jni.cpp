// JNI-обгортка над whisper.cpp: завантажити модель, розшифрувати шматок PCM, звільнити.
#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <string>
#include "whisper.h"

#define TAG "CallNotesWhisper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

struct CallbackCtx {
    JNIEnv *env;
    jobject listener;
    jmethodID onProgress;
    std::atomic<bool> *cancel;
};

std::atomic<bool> g_cancel{false};

void progress_cb(struct whisper_context *, struct whisper_state *, int progress, void *user) {
    auto *cb = static_cast<CallbackCtx *>(user);
    if (cb && cb->listener && cb->onProgress) {
        cb->env->CallVoidMethod(cb->listener, cb->onProgress, (jint) progress);
        if (cb->env->ExceptionCheck()) cb->env->ExceptionClear();
    }
}

bool abort_cb(void *user) {
    auto *flag = static_cast<std::atomic<bool> *>(user);
    return flag && flag->load();
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_ua_callnotes_whisper_WhisperNative_initContext(JNIEnv *env, jclass, jstring jpath) {
    const char *path = env->GetStringUTFChars(jpath, nullptr);
    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    cparams.flash_attn = true;
    whisper_context *ctx = whisper_init_from_file_with_params(path, cparams);
    if (!ctx) LOGE("failed to load model %s", path);
    env->ReleaseStringUTFChars(jpath, path);
    return reinterpret_cast<jlong>(ctx);
}

extern "C" JNIEXPORT void JNICALL
Java_ua_callnotes_whisper_WhisperNative_freeContext(JNIEnv *, jclass, jlong ptr) {
    if (ptr) whisper_free(reinterpret_cast<whisper_context *>(ptr));
}

extern "C" JNIEXPORT void JNICALL
Java_ua_callnotes_whisper_WhisperNative_cancel(JNIEnv *, jclass) {
    g_cancel.store(true);
}

/**
 * Повертає сегменти у вигляді рядків "t0\tt1\tтекст\n", де t0/t1 у мілісекундах
 * (відносно початку переданого шматка). null — якщо whisper впав або скасовано.
 */
extern "C" JNIEXPORT jstring JNICALL
Java_ua_callnotes_whisper_WhisperNative_transcribe(
        JNIEnv *env, jclass,
        jlong ptr, jfloatArray jsamples, jstring jlang, jint threads,
        jstring jprompt, jstring jvadPath, jobject listener) {
    auto *ctx = reinterpret_cast<whisper_context *>(ptr);
    if (!ctx) return nullptr;
    g_cancel.store(false);

    const char *lang = env->GetStringUTFChars(jlang, nullptr);
    const char *prompt = jprompt ? env->GetStringUTFChars(jprompt, nullptr) : nullptr;
    const char *vadPath = jvadPath ? env->GetStringUTFChars(jvadPath, nullptr) : nullptr;

    whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    p.n_threads = threads;
    p.language = lang;
    p.detect_language = false;
    p.translate = false;
    p.print_realtime = false;
    p.print_progress = false;
    p.print_timestamps = false;
    p.print_special = false;
    p.no_context = true;          // менше зациклених галюцинацій на довгих розмовах
    p.suppress_blank = true;
    p.suppress_nst = true;
    p.initial_prompt = prompt;
    if (vadPath && vadPath[0]) {
        p.vad = true;
        p.vad_model_path = vadPath;
    }

    CallbackCtx cb{env, listener, nullptr, &g_cancel};
    if (listener) {
        jclass cls = env->GetObjectClass(listener);
        cb.onProgress = env->GetMethodID(cls, "onProgress", "(I)V");
        p.progress_callback = progress_cb;
        p.progress_callback_user_data = &cb;
    }
    p.abort_callback = abort_cb;
    p.abort_callback_user_data = &g_cancel;

    jsize n = env->GetArrayLength(jsamples);
    jfloat *samples = env->GetFloatArrayElements(jsamples, nullptr);
    int rc = whisper_full(ctx, p, samples, n);
    env->ReleaseFloatArrayElements(jsamples, samples, JNI_ABORT);

    jstring result = nullptr;
    if (rc == 0 && !g_cancel.load()) {
        std::string out;
        int segs = whisper_full_n_segments(ctx);
        for (int i = 0; i < segs; ++i) {
            // whisper повертає час у сотих секунди
            int64_t t0 = whisper_full_get_segment_t0(ctx, i) * 10;
            int64_t t1 = whisper_full_get_segment_t1(ctx, i) * 10;
            const char *text = whisper_full_get_segment_text(ctx, i);
            out += std::to_string(t0);
            out += '\t';
            out += std::to_string(t1);
            out += '\t';
            for (const char *c = text; c && *c; ++c) out += (*c == '\n' || *c == '\t') ? ' ' : *c;
            out += '\n';
        }
        // NewStringUTF хоче modified UTF-8; кирилиця в BMP — ок, але емодзі ламаються,
        // тому віддаємо байти й декодуємо в Kotlin.
        jbyteArray bytes = env->NewByteArray((jsize) out.size());
        env->SetByteArrayRegion(bytes, 0, (jsize) out.size(), reinterpret_cast<const jbyte *>(out.data()));
        jclass strCls = env->FindClass("java/lang/String");
        jmethodID ctor = env->GetMethodID(strCls, "<init>", "([BLjava/lang/String;)V");
        jstring enc = env->NewStringUTF("UTF-8");
        result = (jstring) env->NewObject(strCls, ctor, bytes, enc);
    } else {
        LOGE("whisper_full rc=%d cancel=%d", rc, (int) g_cancel.load());
    }

    env->ReleaseStringUTFChars(jlang, lang);
    if (prompt) env->ReleaseStringUTFChars(jprompt, prompt);
    if (vadPath) env->ReleaseStringUTFChars(jvadPath, vadPath);
    return result;
}

extern "C" JNIEXPORT jstring JNICALL
Java_ua_callnotes_whisper_WhisperNative_systemInfo(JNIEnv *env, jclass) {
    return env->NewStringUTF(whisper_print_system_info());
}
