// جسر «القراءة الدقيقة»: يحمّل نموذج Qari-OCR (Qwen2-VL) ويقرأ صورة صفحة ويرجع نصها.
// القراءة حتمية (اختيار الأرجح دائمًا) مع عقوبة خفيفة على التكرار.
#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <string>
#include <vector>
#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"
#include "ggml-backend.h"

#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "Qari", __VA_ARGS__)

namespace {
struct Engine {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    mtmd_context * mctx = nullptr;
    std::atomic<bool> cancel{false};
};

std::string jstr(JNIEnv * env, jstring s) {
    const char * c = env->GetStringUTFChars(s, nullptr);
    std::string r(c);
    env->ReleaseStringUTFChars(s, c);
    return r;
}

// نص UTF-8 قد ينتهي بحرف ناقص (تُولَّد الحروف العربية على أكثر من رمز): يُقطع عند آخر حرف كامل
size_t valid_utf8_prefix(const std::string & s) {
    size_t i = 0, last = 0;
    while (i < s.size()) {
        unsigned char c = s[i];
        size_t n = c < 0x80 ? 1 : (c >> 5) == 0x6 ? 2 : (c >> 4) == 0xE ? 3 : (c >> 3) == 0x1E ? 4 : 1;
        if (i + n > s.size()) break;
        i += n; last = i;
    }
    return last;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_om_salah_scanner_QariNative_init(JNIEnv * env, jobject, jstring libDir, jstring modelPath, jstring mmprojPath, jint threads, jint nCtx) {
    static bool backends = false;
    if (!backends) {
        ggml_backend_load_all_from_path(jstr(env, libDir).c_str());
        llama_backend_init();
        backends = true;
    }
    auto * e = new Engine();
    auto mp = llama_model_default_params();
    e->model = llama_model_load_from_file(jstr(env, modelPath).c_str(), mp);
    if (!e->model) { LOG("model load failed"); delete e; return 0; }

    auto cp = llama_context_default_params();
    cp.n_ctx = nCtx;
    cp.n_batch = 2048;
    cp.n_ubatch = 512;
    cp.n_threads = threads;
    cp.n_threads_batch = threads;
    e->ctx = llama_init_from_model(e->model, cp);
    if (!e->ctx) { LOG("context failed"); llama_model_free(e->model); delete e; return 0; }

    auto mpar = mtmd_context_params_default();
    mpar.use_gpu = false;
    mpar.n_threads = threads;
    mpar.print_timings = true;
    mpar.warmup = false;
    e->mctx = mtmd_init_from_file(jstr(env, mmprojPath).c_str(), e->model, mpar);
    if (!e->mctx) { LOG("mmproj load failed"); llama_free(e->ctx); llama_model_free(e->model); delete e; return 0; }
    return reinterpret_cast<jlong>(e);
}

extern "C" JNIEXPORT void JNICALL
Java_om_salah_scanner_QariNative_cancel(JNIEnv *, jobject, jlong h) {
    if (h) reinterpret_cast<Engine *>(h)->cancel = true;
}

extern "C" JNIEXPORT void JNICALL
Java_om_salah_scanner_QariNative_free(JNIEnv *, jobject, jlong h) {
    auto * e = reinterpret_cast<Engine *>(h);
    if (!e) return;
    mtmd_free(e->mctx);
    llama_free(e->ctx);
    llama_model_free(e->model);
    delete e;
}

// rgb: بايتات RGB متتالية (w*h*3). يرجع النص، أو null عند الخطأ.
extern "C" JNIEXPORT jstring JNICALL
Java_om_salah_scanner_QariNative_read(JNIEnv * env, jobject, jlong h, jbyteArray rgb, jint w, jint hgt, jstring prompt, jint maxTokens) {
    auto * e = reinterpret_cast<Engine *>(h);
    if (!e) return nullptr;
    e->cancel = false;
    llama_memory_clear(llama_get_memory(e->ctx), true);

    std::vector<unsigned char> buf(env->GetArrayLength(rgb));
    env->GetByteArrayRegion(rgb, 0, (jsize) buf.size(), reinterpret_cast<jbyte *>(buf.data()));
    mtmd_bitmap * bmp = mtmd_bitmap_init((uint32_t) w, (uint32_t) hgt, buf.data());

    // قالب محادثة Qwen2-VL؛ mtmd يحيط الصورة بعلامتي بداية الرؤية ونهايتها
    std::string text = std::string("<|im_start|>system\nYou are a helpful assistant.<|im_end|>\n<|im_start|>user\n")
        + mtmd_default_marker() + jstr(env, prompt) + "<|im_end|>\n<|im_start|>assistant\n";
    mtmd_input_text in{ text.c_str(), text.size(), false, true };
    mtmd_input_chunks * chunks = mtmd_input_chunks_init();
    const mtmd_bitmap * bmps[] = { bmp };
    int32_t rc = mtmd_tokenize(e->mctx, chunks, &in, bmps, 1);
    mtmd_bitmap_free(bmp);
    if (rc != 0) { LOG("tokenize failed %d", rc); mtmd_input_chunks_free(chunks); return nullptr; }

    llama_pos n_past = 0;
    rc = mtmd_helper_eval_chunks(e->mctx, e->ctx, chunks, 0, 0, 2048, true, &n_past);
    mtmd_input_chunks_free(chunks);
    if (rc != 0) { LOG("eval failed %d", rc); return nullptr; }

    const llama_vocab * vocab = llama_model_get_vocab(e->model);
    auto sp = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sp);
    // أفضل ٤٠ أولًا (عقوبة التكرار على المعجم كله بطيئة)، ثم عقوبة خفيفة، ثم الأرجح
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), 64, 1.05f, 0.0f, 0.0f));
    llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    llama_batch_ext * batch = llama_batch_ext_init(e->ctx);
    std::string out;
    char piece[256];
    for (int i = 0; i < maxTokens && !e->cancel; i++) {
        llama_token t = llama_sampler_sample(smpl, e->ctx, -1);
        if (llama_vocab_is_eog(vocab, t)) break;
        int n = llama_token_to_piece(vocab, t, piece, sizeof(piece), 0, false);
        if (n > 0) out.append(piece, n);
        llama_batch_ext_clear(batch);
        int32_t idx = llama_batch_ext_add_token(batch, 0, t);
        llama_pos pos = n_past++;
        llama_batch_ext_set_pos(batch, idx, &pos);
        llama_batch_ext_set_output_logits(batch, idx, true);
        if (llama_process(e->ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) { LOG("decode failed"); break; }
    }
    llama_batch_ext_free(batch);
    llama_sampler_free(smpl);
    if (e->cancel) return nullptr;
    out.resize(valid_utf8_prefix(out));
    // يُنشأ النص من بايتات UTF-8 مباشرة (NewStringUTF لا يقبل كل الحروف)
    jbyteArray bytes = env->NewByteArray((jsize) out.size());
    env->SetByteArrayRegion(bytes, 0, (jsize) out.size(), reinterpret_cast<const jbyte *>(out.data()));
    jclass strCls = env->FindClass("java/lang/String");
    jmethodID ctor = env->GetMethodID(strCls, "<init>", "([BLjava/lang/String;)V");
    return (jstring) env->NewObject(strCls, ctor, bytes, env->NewStringUTF("UTF-8"));
}
