// JNI bridge for whisper.cpp. Kotlin side: com.jyhklam.voi2tx.stt.WhisperNative.
// One handle per loaded model. Transcription runs on the calling (background) thread;
// progress and cancellation are shared through atomics so Kotlin can poll and cancel.
#include <jni.h>
#ifdef __ANDROID__
#include <android/log.h>
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#else
#include <cstdio>
#define LOGW(...) fprintf(stderr, __VA_ARGS__)
#endif
#include <atomic>
#include <cstring>
#include <string>
#include <thread>
#include <vector>
#include "whisper.h"

#define TAG "Voi2TxWhisper"
namespace {

struct Handle {
    whisper_context *ctx = nullptr;
    std::atomic<bool> cancel{false};
    std::atomic<int> progress{0};
};

Handle *from(jlong h) { return reinterpret_cast<Handle *>(h); }

std::string str(JNIEnv *env, jstring s) {
    if (s == nullptr) return {};
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

// whisper.cpp output is UTF-8 but can split a multi-byte character across segments.
// NewStringUTF expects modified UTF-8 and aborts on invalid input, so build the Java string from bytes.
jstring toJava(JNIEnv *env, const char *text) {
    const auto len = static_cast<jsize>(strlen(text));
    jbyteArray bytes = env->NewByteArray(len);
    env->SetByteArrayRegion(bytes, 0, len, reinterpret_cast<const jbyte *>(text));
    jclass stringClass = env->FindClass("java/lang/String");
    jmethodID ctor = env->GetMethodID(stringClass, "<init>", "([BLjava/lang/String;)V");
    jstring charset = env->NewStringUTF("UTF-8");
    auto result = static_cast<jstring>(env->NewObject(stringClass, ctor, bytes, charset));
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(charset);
    env->DeleteLocalRef(stringClass);
    return result;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_jyhklam_voi2tx_stt_WhisperNative_load(JNIEnv *env, jobject, jstring path) {
    whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;
    whisper_context *ctx = whisper_init_from_file_with_params(str(env, path).c_str(), params);
    if (ctx == nullptr) return 0;
    auto *h = new Handle();
    h->ctx = ctx;
    return reinterpret_cast<jlong>(h);
}

JNIEXPORT void JNICALL
Java_com_jyhklam_voi2tx_stt_WhisperNative_free(JNIEnv *, jobject, jlong handle) {
    Handle *h = from(handle);
    if (h == nullptr) return;
    whisper_free(h->ctx);
    delete h;
}

JNIEXPORT void JNICALL
Java_com_jyhklam_voi2tx_stt_WhisperNative_cancel(JNIEnv *, jobject, jlong handle) {
    if (Handle *h = from(handle)) h->cancel.store(true);
}

JNIEXPORT jint JNICALL
Java_com_jyhklam_voi2tx_stt_WhisperNative_progress(JNIEnv *, jobject, jlong handle) {
    Handle *h = from(handle);
    return h ? h->progress.load() : 0;
}

// Returns 0 on success, 1 if cancelled, negative on failure.
JNIEXPORT jint JNICALL
Java_com_jyhklam_voi2tx_stt_WhisperNative_transcribe(
        JNIEnv *env, jobject, jlong handle, jfloatArray samples, jstring language, jstring prompt, jint threads) {
    Handle *h = from(handle);
    if (h == nullptr) return -1;
    h->cancel.store(false);
    h->progress.store(0);

    const jsize n = env->GetArrayLength(samples);
    std::vector<float> pcm(static_cast<size_t>(n));
    env->GetFloatArrayRegion(samples, 0, n, pcm.data());

    const std::string lang = str(env, language);
    const std::string initialPrompt = str(env, prompt);

    whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_BEAM_SEARCH);
    p.beam_search.beam_size = 3;
    p.n_threads = threads > 0 ? threads : 4;
    p.translate = false;  // keep the original language (AI spec §3)
    p.language = lang.empty() ? "auto" : lang.c_str();
    p.detect_language = false;
    p.no_context = true;
    p.print_progress = false;
    p.print_realtime = false;
    p.print_timestamps = false;
    p.print_special = false;
    p.suppress_blank = true;
    p.token_timestamps = true;  // word times, used to split lines where the speaker changes
    if (!initialPrompt.empty()) p.initial_prompt = initialPrompt.c_str();
    p.progress_callback = [](whisper_context *, whisper_state *, int progress, void *user) {
        static_cast<Handle *>(user)->progress.store(progress);
    };
    p.progress_callback_user_data = h;
    p.abort_callback = [](void *user) { return static_cast<Handle *>(user)->cancel.load(); };
    p.abort_callback_user_data = h;

    const int rc = whisper_full(h->ctx, p, pcm.data(), n);
    if (h->cancel.load()) return 1;
    if (rc != 0) {
        LOGW("whisper_full failed: %d", rc);
        return -2;
    }
    h->progress.store(100);
    return 0;
}

JNIEXPORT jint JNICALL
Java_com_jyhklam_voi2tx_stt_WhisperNative_segmentCount(JNIEnv *, jobject, jlong handle) {
    Handle *h = from(handle);
    return h ? whisper_full_n_segments(h->ctx) : 0;
}

JNIEXPORT jstring JNICALL
Java_com_jyhklam_voi2tx_stt_WhisperNative_segmentText(JNIEnv *env, jobject, jlong handle, jint i) {
    return toJava(env, whisper_full_get_segment_text(from(handle)->ctx, i));
}

// Segment times in milliseconds (whisper.cpp reports centiseconds).
JNIEXPORT jlong JNICALL
Java_com_jyhklam_voi2tx_stt_WhisperNative_segmentStart(JNIEnv *, jobject, jlong handle, jint i) {
    return whisper_full_get_segment_t0(from(handle)->ctx, i) * 10;
}

JNIEXPORT jlong JNICALL
Java_com_jyhklam_voi2tx_stt_WhisperNative_segmentEnd(JNIEnv *, jobject, jlong handle, jint i) {
    return whisper_full_get_segment_t1(from(handle)->ctx, i) * 10;
}

JNIEXPORT jfloat JNICALL
Java_com_jyhklam_voi2tx_stt_WhisperNative_segmentNoSpeech(JNIEnv *, jobject, jlong handle, jint i) {
    return whisper_full_get_segment_no_speech_prob(from(handle)->ctx, i);
}

// Text tokens of a segment (special tokens such as timestamps are skipped by the caller via tokenIsText).
JNIEXPORT jint JNICALL
Java_com_jyhklam_voi2tx_stt_WhisperNative_tokenCount(JNIEnv *, jobject, jlong handle, jint i) {
    return whisper_full_n_tokens(from(handle)->ctx, i);
}

JNIEXPORT jboolean JNICALL
Java_com_jyhklam_voi2tx_stt_WhisperNative_tokenIsText(JNIEnv *, jobject, jlong handle, jint i, jint j) {
    whisper_context *ctx = from(handle)->ctx;
    return whisper_full_get_token_id(ctx, i, j) < whisper_token_eot(ctx) ? JNI_TRUE : JNI_FALSE;
}

// Raw bytes: one CJK character can be split over two tokens, so no string conversion here.
JNIEXPORT jbyteArray JNICALL
Java_com_jyhklam_voi2tx_stt_WhisperNative_tokenBytes(JNIEnv *env, jobject, jlong handle, jint i, jint j) {
    const char *text = whisper_full_get_token_text(from(handle)->ctx, i, j);
    const jsize n = text ? static_cast<jsize>(strlen(text)) : 0;
    jbyteArray out = env->NewByteArray(n);
    if (n > 0) env->SetByteArrayRegion(out, 0, n, reinterpret_cast<const jbyte *>(text));
    return out;
}

JNIEXPORT jlong JNICALL
Java_com_jyhklam_voi2tx_stt_WhisperNative_tokenStart(JNIEnv *, jobject, jlong handle, jint i, jint j) {
    return whisper_full_get_token_data(from(handle)->ctx, i, j).t0 * 10;
}

JNIEXPORT jlong JNICALL
Java_com_jyhklam_voi2tx_stt_WhisperNative_tokenEnd(JNIEnv *, jobject, jlong handle, jint i, jint j) {
    return whisper_full_get_token_data(from(handle)->ctx, i, j).t1 * 10;
}

JNIEXPORT jstring JNICALL
Java_com_jyhklam_voi2tx_stt_WhisperNative_language(JNIEnv *env, jobject, jlong handle) {
    const int id = whisper_full_lang_id(from(handle)->ctx);
    const char *code = id >= 0 ? whisper_lang_str(id) : "";
    return env->NewStringUTF(code ? code : "");
}

JNIEXPORT jstring JNICALL
Java_com_jyhklam_voi2tx_stt_WhisperNative_systemInfo(JNIEnv *env, jobject) {
    return env->NewStringUTF(whisper_print_system_info());
}

}  // extern "C"
