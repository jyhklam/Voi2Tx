// JNI bridge for llama.cpp. Kotlin side: com.jyhklam.voi2tx.llm.LlamaNative.
// Uses only llama.cpp's core C API: load, tokenize, decode, grammar-constrained greedy sampling.
#include <jni.h>
#include <atomic>
#include <cmath>
#include <cstring>
#include <string>
#include <vector>
#include "llama.h"

#ifdef __ANDROID__
#include <android/log.h>
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, "Voi2TxLlama", __VA_ARGS__)
#else
#include <cstdio>
#define LOGW(...) fprintf(stderr, __VA_ARGS__)
#endif

namespace {

struct Handle {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    std::atomic<bool> cancel{false};
    std::atomic<int> generated{0};
};

Handle *from(jlong h) { return reinterpret_cast<Handle *>(h); }

std::string str(JNIEnv *env, jstring s) {
    if (s == nullptr) return {};
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

jstring toJava(JNIEnv *env, const std::string &text) {
    const auto len = static_cast<jsize>(text.size());
    jbyteArray bytes = env->NewByteArray(len);
    env->SetByteArrayRegion(bytes, 0, len, reinterpret_cast<const jbyte *>(text.data()));
    jclass stringClass = env->FindClass("java/lang/String");
    jmethodID ctor = env->GetMethodID(stringClass, "<init>", "([BLjava/lang/String;)V");
    jstring charset = env->NewStringUTF("UTF-8");
    auto result = static_cast<jstring>(env->NewObject(stringClass, ctor, bytes, charset));
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(charset);
    env->DeleteLocalRef(stringClass);
    return result;
}

void quiet_log(ggml_log_level level, const char *text, void *) {
    if (level >= GGML_LOG_LEVEL_WARN) LOGW("%s", text);
}

bool decode(llama_context *ctx, std::vector<llama_token> &tokens, int n_batch) {
    for (size_t i = 0; i < tokens.size(); i += n_batch) {
        const int n = static_cast<int>(std::min(tokens.size() - i, static_cast<size_t>(n_batch)));
        if (llama_decode(ctx, llama_batch_get_one(tokens.data() + i, n)) != 0) return false;
    }
    return true;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_jyhklam_voi2tx_llm_LlamaNative_load(JNIEnv *env, jobject, jstring path, jint nCtx, jint threads) {
    static bool initialised = false;
    if (!initialised) {
        llama_log_set(quiet_log, nullptr);
        llama_backend_init();
        initialised = true;
    }
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    llama_model *model = llama_model_load_from_file(str(env, path).c_str(), mp);
    if (model == nullptr) return 0;
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = static_cast<uint32_t>(nCtx);
    cp.n_batch = 512;
    cp.n_threads = threads;
    cp.n_threads_batch = threads;
    auto *h = new Handle();
    h->model = model;
    h->ctx = llama_init_from_model(model, cp);
    if (h->ctx == nullptr) {
        llama_model_free(model);
        delete h;
        return 0;
    }
    llama_set_abort_callback(h->ctx, [](void *user) { return static_cast<Handle *>(user)->cancel.load(); }, h);
    return reinterpret_cast<jlong>(h);
}

JNIEXPORT void JNICALL
Java_com_jyhklam_voi2tx_llm_LlamaNative_free(JNIEnv *, jobject, jlong handle) {
    Handle *h = from(handle);
    if (h == nullptr) return;
    llama_free(h->ctx);
    llama_model_free(h->model);
    delete h;
}

JNIEXPORT void JNICALL
Java_com_jyhklam_voi2tx_llm_LlamaNative_cancel(JNIEnv *, jobject, jlong handle) {
    if (Handle *h = from(handle)) h->cancel.store(true);
}

JNIEXPORT jint JNICALL
Java_com_jyhklam_voi2tx_llm_LlamaNative_generatedTokens(JNIEnv *, jobject, jlong handle) {
    Handle *h = from(handle);
    return h ? h->generated.load() : 0;
}

JNIEXPORT jint JNICALL
Java_com_jyhklam_voi2tx_llm_LlamaNative_countTokens(JNIEnv *env, jobject, jlong handle, jstring text) {
    Handle *h = from(handle);
    const std::string s = str(env, text);
    const llama_vocab *vocab = llama_model_get_vocab(h->model);
    const int n = -llama_tokenize(vocab, s.c_str(), static_cast<int32_t>(s.size()), nullptr, 0, false, true);
    return n;
}

// Returns the generated text. Throws IllegalStateException with a code on failure:
// "cancelled", "too_long", "grammar", "decode".
JNIEXPORT jstring JNICALL
Java_com_jyhklam_voi2tx_llm_LlamaNative_generate(
        JNIEnv *env, jobject, jlong handle, jstring jprompt, jstring jgrammar, jint maxTokens) {
    Handle *h = from(handle);
    auto fail = [&](const char *code) -> jstring {
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), code);
        return nullptr;
    };
    if (h == nullptr) return fail("decode");
    h->cancel.store(false);
    h->generated.store(0);
    llama_memory_clear(llama_get_memory(h->ctx), true);

    const llama_vocab *vocab = llama_model_get_vocab(h->model);
    const std::string prompt = str(env, jprompt);
    const int n_prompt = -llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), nullptr, 0, false, true);
    std::vector<llama_token> tokens(n_prompt);
    llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), tokens.data(), n_prompt, false, true);
    if (n_prompt + maxTokens > static_cast<int>(llama_n_ctx(h->ctx))) return fail("too_long");

    const std::string grammar = str(env, jgrammar);
    llama_sampler *chain = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (!grammar.empty()) {
        llama_sampler *g = llama_sampler_init_grammar(vocab, grammar.c_str(), "root");
        if (g == nullptr) {
            llama_sampler_free(chain);
            return fail("grammar");
        }
        llama_sampler_chain_add(chain, g);
    }
    // Greedy: extraction should be repeatable, not creative.
    llama_sampler_chain_add(chain, llama_sampler_init_greedy());

    if (!decode(h->ctx, tokens, 512)) {
        llama_sampler_free(chain);
        return fail(h->cancel.load() ? "cancelled" : "decode");
    }
    std::string out;
    char piece[256];
    for (int i = 0; i < maxTokens; i++) {
        if (h->cancel.load()) {
            llama_sampler_free(chain);
            return fail("cancelled");
        }
        llama_token tok = llama_sampler_sample(chain, h->ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) break;
        const int n = llama_token_to_piece(vocab, tok, piece, sizeof(piece), 0, false);
        if (n > 0) out.append(piece, n);
        h->generated.store(i + 1);
        std::vector<llama_token> next{tok};
        if (!decode(h->ctx, next, 1)) {
            llama_sampler_free(chain);
            return fail(h->cancel.load() ? "cancelled" : "decode");
        }
    }
    llama_sampler_free(chain);
    return toJava(env, out);
}

// Loads an embedding model (encoder with mean pooling). Same handle type as load(); free with free().
JNIEXPORT jlong JNICALL
Java_com_jyhklam_voi2tx_llm_LlamaNative_loadEmbedder(JNIEnv *env, jobject, jstring path, jint nCtx, jint threads) {
    static bool initialised = false;
    if (!initialised) {
        llama_log_set(quiet_log, nullptr);
        llama_backend_init();
        initialised = true;
    }
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    llama_model *model = llama_model_load_from_file(str(env, path).c_str(), mp);
    if (model == nullptr) return 0;
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = static_cast<uint32_t>(nCtx);
    // An encoder sees the whole input at once, so batch and micro-batch must hold all of it.
    cp.n_batch = static_cast<uint32_t>(nCtx);
    cp.n_ubatch = static_cast<uint32_t>(nCtx);
    cp.n_threads = threads;
    cp.n_threads_batch = threads;
    cp.embeddings = true;
    cp.pooling_type = LLAMA_POOLING_TYPE_MEAN;
    auto *h = new Handle();
    h->model = model;
    h->ctx = llama_init_from_model(model, cp);
    if (h->ctx == nullptr) {
        llama_model_free(model);
        delete h;
        return 0;
    }
    return reinterpret_cast<jlong>(h);
}

JNIEXPORT jint JNICALL
Java_com_jyhklam_voi2tx_llm_LlamaNative_embeddingSize(JNIEnv *, jobject, jlong handle) {
    Handle *h = from(handle);
    return h ? llama_model_n_embd(h->model) : 0;
}

// Returns the L2-normalised, mean-pooled embedding of text. Input longer than the context is cut,
// keeping the final (separator) token. Throws IllegalStateException "decode" on failure.
JNIEXPORT jfloatArray JNICALL
Java_com_jyhklam_voi2tx_llm_LlamaNative_embed(JNIEnv *env, jobject, jlong handle, jstring jtext) {
    Handle *h = from(handle);
    auto fail = [&](const char *code) -> jfloatArray {
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), code);
        return nullptr;
    };
    if (h == nullptr) return fail("decode");
    const llama_vocab *vocab = llama_model_get_vocab(h->model);
    const std::string text = str(env, jtext);
    const int n = -llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), nullptr, 0, true, false);
    std::vector<llama_token> tokens(n);
    llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), tokens.data(), n, true, false);
    const int limit = static_cast<int>(llama_n_ctx(h->ctx));
    if (static_cast<int>(tokens.size()) > limit) {
        const llama_token last = tokens.back();
        tokens.resize(limit);
        tokens[limit - 1] = last;
    }
    if (tokens.empty()) return fail("decode");
    llama_memory_clear(llama_get_memory(h->ctx), true);
    if (llama_decode(h->ctx, llama_batch_get_one(tokens.data(), static_cast<int32_t>(tokens.size()))) != 0) return fail("decode");
    const float *e = llama_get_embeddings_seq(h->ctx, 0);
    if (e == nullptr) return fail("decode");
    const int dim = llama_model_n_embd(h->model);
    std::vector<float> out(e, e + dim);
    double sum = 0;
    for (float v : out) sum += static_cast<double>(v) * v;
    const float norm = sum > 0 ? static_cast<float>(1.0 / std::sqrt(sum)) : 0.0f;
    for (float &v : out) v *= norm;
    jfloatArray result = env->NewFloatArray(dim);
    env->SetFloatArrayRegion(result, 0, dim, out.data());
    return result;
}

JNIEXPORT jstring JNICALL
Java_com_jyhklam_voi2tx_llm_LlamaNative_systemInfo(JNIEnv *env, jobject) {
    return env->NewStringUTF(llama_print_system_info());
}

}  // extern "C"
