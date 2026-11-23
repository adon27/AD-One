// JNI bridge between AD ONE (feature/aichat/engine/LlamaNative.kt) and llama.cpp.
//
// Written against llama.cpp tag b12653 (commit 7d9b931df9bb7c689f067a7fed23e7f5253951f6), using only the public
// C API in include/llama.h of that tree: model/context creation, the extended batch API (llama_batch_ext_* +
// llama_process, which replace the deprecated llama_batch_get_one/llama_decode there), tokenisation and the
// sampler chain. Nothing from llama.cpp's `common` library is used.
//
// Rules:
//  - Every failure becomes a Java exception (IllegalStateException with a short code, or OutOfMemoryError);
//    no code path here calls abort(). (llama.cpp itself can still GGML_ABORT on internal assertion failures,
//    which this file cannot prevent.)
//  - Prompts and answers are never logged. Only llama.cpp's own error-level messages go to logcat.
//  - One process-wide stop flag, checked before every token and, through the context's abort callback, during
//    prompt processing.

#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <new>
#include <string>
#include <vector>

#include "llama.h"

namespace {

constexpr const char *TAG = "adone_llm";
constexpr int BATCH = 512;

std::atomic<bool> g_stop{false};

struct Session {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    const llama_vocab *vocab = nullptr;
    int n_ctx = 0;
};

void log_callback(ggml_log_level level, const char *text, void * /*user*/) {
    if (level == GGML_LOG_LEVEL_ERROR && text != nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "%s", text);
    }
}

bool abort_callback(void * /*data*/) { return g_stop.load(std::memory_order_relaxed); }

void throw_ise(JNIEnv *env, const char *code) {
    if (env->ExceptionCheck()) return;
    jclass cls = env->FindClass("java/lang/IllegalStateException");
    if (cls != nullptr) env->ThrowNew(cls, code);
}

void throw_oom(JNIEnv *env) {
    if (env->ExceptionCheck()) return;
    jclass cls = env->FindClass("java/lang/OutOfMemoryError");
    if (cls != nullptr) env->ThrowNew(cls, "native");
}

Session *session_of(JNIEnv *env, jlong handle) {
    auto *s = reinterpret_cast<Session *>(handle);
    if (s == nullptr || s->model == nullptr || s->ctx == nullptr) {
        throw_ise(env, "bad_handle");
        return nullptr;
    }
    return s;
}

bool bytes_of(JNIEnv *env, jbyteArray array, std::string &out) {
    if (array == nullptr) return false;
    const jsize n = env->GetArrayLength(array);
    out.resize(static_cast<size_t>(n));
    if (n > 0) env->GetByteArrayRegion(array, 0, n, reinterpret_cast<jbyte *>(&out[0]));
    return !env->ExceptionCheck();
}

// Tokenises with the model's BOS (add_special) and with control strings parsed (parse_special), as the
// chat template expects. Returns false when the text cannot be tokenised.
bool tokenize(const llama_vocab *vocab, const std::string &text, std::vector<llama_token> &out) {
    if (text.size() > static_cast<size_t>(INT32_MAX / 2)) return false;
    const auto len = static_cast<int32_t>(text.size());
    int32_t n = llama_tokenize(vocab, text.data(), len, nullptr, 0, true, true);
    if (n == INT32_MIN) return false;
    if (n < 0) n = -n;
    out.resize(static_cast<size_t>(n) + 1);
    const int32_t r = llama_tokenize(vocab, text.data(), len, out.data(), static_cast<int32_t>(out.size()), true, true);
    if (r < 0) return false;
    out.resize(static_cast<size_t>(r));
    return true;
}

// The bytes of one token, with special tokens rendered (the Kotlin side recognises the template's control strings).
bool piece_of(const llama_vocab *vocab, llama_token token, std::string &out) {
    char buf[256];
    int32_t n = llama_token_to_piece(vocab, token, buf, sizeof(buf), 0, true);
    if (n >= 0) {
        out.assign(buf, static_cast<size_t>(n));
        return true;
    }
    std::vector<char> big(static_cast<size_t>(-n));
    n = llama_token_to_piece(vocab, token, big.data(), static_cast<int32_t>(big.size()), 0, true);
    if (n < 0) return false;
    out.assign(big.data(), static_cast<size_t>(n));
    return true;
}

// Fills [batch] with tokens[from, from+count) at positions pos0.., asking for logits on the last one when [want_last].
bool fill_batch(llama_batch_ext *batch, const llama_token *tokens, int32_t count, llama_pos pos0, bool want_last) {
    llama_batch_ext_clear(batch);
    for (int32_t i = 0; i < count; ++i) {
        const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        if (idx < 0) return false;
        const llama_pos pos = pos0 + i;
        if (!llama_batch_ext_set_pos(batch, idx, &pos)) return false;
        if (want_last && i == count - 1) llama_batch_ext_set_output_logits(batch, idx, true);
    }
    return true;
}

llama_sampler *make_sampler(const llama_vocab *vocab, float temp, float top_p, float min_p, float repeat, uint32_t seed) {
    llama_sampler_chain_params sp = llama_sampler_chain_default_params();
    sp.no_perf = true;
    llama_sampler *chain = llama_sampler_chain_init(sp);
    if (chain == nullptr) return nullptr;
    if (temp <= 0.0f) {
        if (repeat > 1.0f) llama_sampler_chain_add(chain, llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), 64, repeat, 0.0f, 0.0f));
        llama_sampler_chain_add(chain, llama_sampler_init_greedy());
        return chain;
    }
    // top-k first so the penalty sampler does not scan the whole vocabulary (see llama.h).
    llama_sampler_chain_add(chain, llama_sampler_init_top_k(40));
    if (repeat > 1.0f) llama_sampler_chain_add(chain, llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), 64, repeat, 0.0f, 0.0f));
    llama_sampler_chain_add(chain, llama_sampler_init_top_p(std::clamp(top_p, 0.05f, 1.0f), 1));
    llama_sampler_chain_add(chain, llama_sampler_init_min_p(std::clamp(min_p, 0.0f, 0.5f), 1));
    llama_sampler_chain_add(chain, llama_sampler_init_temp(std::clamp(temp, 0.01f, 2.0f)));
    llama_sampler_chain_add(chain, llama_sampler_init_dist(seed));
    return chain;
}

} // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_adone_app_feature_aichat_engine_LlamaNative_nativeInit(JNIEnv * /*env*/, jclass /*cls*/) {
    llama_log_set(log_callback, nullptr);
    llama_backend_init();
}

JNIEXPORT jlong JNICALL
Java_com_adone_app_feature_aichat_engine_LlamaNative_nativeLoad(JNIEnv *env, jclass /*cls*/, jstring jpath, jint n_ctx, jint n_threads) {
    if (jpath == nullptr) { throw_ise(env, "load_failed"); return 0; }
    const char *path = env->GetStringUTFChars(jpath, nullptr);
    if (path == nullptr) { throw_oom(env); return 0; }
    std::string p(path);
    env->ReleaseStringUTFChars(jpath, path);

    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    try {
        llama_model_params mp = llama_model_default_params();
        mp.n_gpu_layers = 0;                // CPU only
        mp.load_mode = LLAMA_LOAD_MODE_MMAP; // file-backed pages: Android can reclaim them under pressure
        model = llama_model_load_from_file(p.c_str(), mp);
        if (model == nullptr) { throw_ise(env, "load_failed"); return 0; }

        int ctx_size = std::max(512, static_cast<int>(n_ctx));
        const int trained = llama_model_n_ctx_train(model);
        if (trained > 0) ctx_size = std::min(ctx_size, trained);

        llama_context_params cp = llama_context_default_params();
        cp.n_ctx = static_cast<uint32_t>(ctx_size);
        cp.n_batch = BATCH;
        cp.n_ubatch = BATCH;
        cp.n_threads = std::clamp(static_cast<int>(n_threads), 1, 8);
        cp.n_threads_batch = cp.n_threads;
        cp.no_perf = true;
        cp.abort_callback = abort_callback;
        cp.abort_callback_data = nullptr;
        ctx = llama_init_from_model(model, cp);
        if (ctx == nullptr) {
            llama_model_free(model);
            throw_ise(env, "context_failed");
            return 0;
        }
        auto *s = new Session();
        s->model = model;
        s->ctx = ctx;
        s->vocab = llama_model_get_vocab(model);
        s->n_ctx = static_cast<int>(llama_n_ctx(ctx));
        return reinterpret_cast<jlong>(s);
    } catch (const std::bad_alloc &) {
        if (ctx != nullptr) llama_free(ctx);
        if (model != nullptr) llama_model_free(model);
        throw_oom(env);
    } catch (...) {
        if (ctx != nullptr) llama_free(ctx);
        if (model != nullptr) llama_model_free(model);
        throw_ise(env, "load_failed");
    }
    return 0;
}

JNIEXPORT jstring JNICALL
Java_com_adone_app_feature_aichat_engine_LlamaNative_nativeChatTemplate(JNIEnv *env, jclass /*cls*/, jlong handle) {
    Session *s = session_of(env, handle);
    if (s == nullptr) return nullptr;
    const char *tmpl = llama_model_chat_template(s->model, nullptr);
    if (tmpl == nullptr) return nullptr;
    // The template is ASCII in practice; NewStringUTF is fine for the control strings the app reads from it.
    return env->NewStringUTF(tmpl);
}

JNIEXPORT jstring JNICALL
Java_com_adone_app_feature_aichat_engine_LlamaNative_nativeInfo(JNIEnv *env, jclass /*cls*/, jlong handle) {
    Session *s = session_of(env, handle);
    if (s == nullptr) return nullptr;
    char arch[64] = {0};
    char desc[128] = {0};
    if (llama_model_meta_val_str(s->model, "general.architecture", arch, sizeof(arch)) < 0) arch[0] = 0;
    llama_model_desc(s->model, desc, sizeof(desc));
    std::string out;
    out += "arch="; out += arch; out += '\n';
    out += "desc="; out += desc; out += '\n';
    out += "size="; out += std::to_string(llama_model_size(s->model)); out += '\n';
    out += "params="; out += std::to_string(llama_model_n_params(s->model)); out += '\n';
    out += "ctx_train="; out += std::to_string(llama_model_n_ctx_train(s->model)); out += '\n';
    out += "n_ctx="; out += std::to_string(s->n_ctx); out += '\n';
    return env->NewStringUTF(out.c_str());
}

JNIEXPORT jint JNICALL
Java_com_adone_app_feature_aichat_engine_LlamaNative_nativeCountTokens(JNIEnv *env, jclass /*cls*/, jlong handle, jbyteArray jtext) {
    Session *s = session_of(env, handle);
    if (s == nullptr) return 0;
    try {
        std::string text;
        if (!bytes_of(env, jtext, text)) { throw_ise(env, "bad_input"); return 0; }
        std::vector<llama_token> tokens;
        if (!tokenize(s->vocab, text, tokens)) { throw_ise(env, "bad_input"); return 0; }
        return static_cast<jint>(tokens.size());
    } catch (const std::bad_alloc &) {
        throw_oom(env);
    } catch (...) {
        throw_ise(env, "bad_input");
    }
    return 0;
}

JNIEXPORT jint JNICALL
Java_com_adone_app_feature_aichat_engine_LlamaNative_nativeGenerate(
        JNIEnv *env, jclass /*cls*/, jlong handle, jbyteArray jprompt, jint max_tokens,
        jfloat temp, jfloat top_p, jfloat min_p, jfloat repeat, jint seed, jobject callback) {
    g_stop.store(false);
    Session *s = session_of(env, handle);
    if (s == nullptr) return 0;
    if (callback == nullptr) { throw_ise(env, "bad_input"); return 0; }
    jclass cb_class = env->GetObjectClass(callback);
    jmethodID on_token = cb_class != nullptr ? env->GetMethodID(cb_class, "onToken", "([B)Z") : nullptr;
    if (on_token == nullptr) { env->ExceptionClear(); throw_ise(env, "bad_input"); return 0; }

    llama_sampler *sampler = nullptr;
    llama_batch_ext *batch = nullptr;
    int generated = 0;
    try {
        std::string prompt;
        if (!bytes_of(env, jprompt, prompt)) { throw_ise(env, "bad_input"); return 0; }
        std::vector<llama_token> tokens;
        if (!tokenize(s->vocab, prompt, tokens) || tokens.empty()) { throw_ise(env, "bad_input"); return 0; }
        const int n_prompt = static_cast<int>(tokens.size());
        if (n_prompt >= s->n_ctx - 4) { throw_ise(env, "prompt_too_long"); return 0; }
        const int budget = std::max(0, std::min(static_cast<int>(max_tokens), s->n_ctx - n_prompt - 1));

        llama_memory_clear(llama_get_memory(s->ctx), true);
        sampler = make_sampler(s->vocab, temp, top_p, min_p, repeat, static_cast<uint32_t>(seed));
        batch = llama_batch_ext_init(s->ctx);
        if (sampler == nullptr || batch == nullptr) throw std::bad_alloc();

        // Prompt, in chunks of at most BATCH tokens; logits only for the very last prompt token.
        for (int i = 0; i < n_prompt; i += BATCH) {
            if (g_stop.load()) break;
            const int count = std::min(BATCH, n_prompt - i);
            if (!fill_batch(batch, tokens.data() + i, count, i, i + count == n_prompt)) { throw_ise(env, "decode_failed"); break; }
            const int32_t rc = llama_process(s->ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
            if (rc == 2) break; // aborted by the stop flag
            if (rc != 0) { throw_ise(env, "decode_failed"); break; }
        }

        llama_pos pos = n_prompt;
        std::string piece;
        while (!env->ExceptionCheck() && !g_stop.load() && generated < budget) {
            const llama_token token = llama_sampler_sample(sampler, s->ctx, -1);
            if (llama_vocab_is_eog(s->vocab, token)) break;
            if (!piece_of(s->vocab, token, piece)) { throw_ise(env, "decode_failed"); break; }
            generated++;

            jbyteArray jpiece = env->NewByteArray(static_cast<jsize>(piece.size()));
            if (jpiece == nullptr) break; // OutOfMemoryError is pending
            if (!piece.empty()) env->SetByteArrayRegion(jpiece, 0, static_cast<jsize>(piece.size()), reinterpret_cast<const jbyte *>(piece.data()));
            const jboolean keep_going = env->CallBooleanMethod(callback, on_token, jpiece);
            env->DeleteLocalRef(jpiece);
            if (env->ExceptionCheck() || !keep_going) break;
            if (generated >= budget) break;

            if (!fill_batch(batch, &token, 1, pos, true)) { throw_ise(env, "decode_failed"); break; }
            const int32_t rc = llama_process(s->ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
            if (rc == 2) break;
            if (rc != 0) { throw_ise(env, "decode_failed"); break; }
            pos++;
        }
    } catch (const std::bad_alloc &) {
        throw_oom(env);
    } catch (...) {
        throw_ise(env, "decode_failed");
    }
    if (batch != nullptr) llama_batch_ext_free(batch);
    if (sampler != nullptr) llama_sampler_free(sampler);
    return static_cast<jint>(generated);
}

JNIEXPORT void JNICALL
Java_com_adone_app_feature_aichat_engine_LlamaNative_nativeStop(JNIEnv * /*env*/, jclass /*cls*/) {
    g_stop.store(true);
}

JNIEXPORT void JNICALL
Java_com_adone_app_feature_aichat_engine_LlamaNative_nativeFree(JNIEnv * /*env*/, jclass /*cls*/, jlong handle) {
    auto *s = reinterpret_cast<Session *>(handle);
    if (s == nullptr) return;
    if (s->ctx != nullptr) llama_free(s->ctx);
    if (s->model != nullptr) llama_model_free(s->model);
    delete s;
}

} // extern "C"
