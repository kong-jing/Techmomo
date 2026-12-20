// 端侧 Qwen3 推理的 JNI 封装:llama.cpp 源码放在仓库同级目录(路径由 gradle 通过
// -DLLAMA_SRC 传入),和本文件一起编译成 libqwen_jni.so。
// 一次只加载一个 GGUF;调用方(LocalLLM)保证所有请求串行执行,这里不再加锁。
// 聊天模板直接硬编码 Qwen3 的 ChatML 格式,不调用 llama.cpp 的模板 API,避免上游接口变动;
// system 里附带 /no_think 软开关,关闭 Qwen3 的思维链输出。

#include <jni.h>
#include <android/log.h>
#include <string>
#include <vector>

#include "llama.h"

#define LOG_TAG "QwenLLM"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

struct llama_model *g_model = nullptr;
struct llama_context *g_ctx = nullptr;
const struct llama_vocab *g_vocab = nullptr;
struct llama_sampler *g_sampler = nullptr;
uint32_t g_nCtx = 2048;

// 容量不够时 llama_tokenize 返回负数,翻倍重试
std::vector<llama_token> tokenize(const std::string &text) {
    std::vector<llama_token> tokens;
    int32_t cap = (int32_t) text.size() + 16;
    for (;;) {
        tokens.resize(cap);
        int32_t n = llama_tokenize(g_vocab, text.data(), (int32_t) text.size(),
                                   tokens.data(), cap,
                                   /*add_special=*/false, /*parse_special=*/true);
        if (n >= 0) {
            tokens.resize(n);
            return tokens;
        }
        cap *= 2;
    }
}

std::string detokenize(const std::vector<llama_token> &tokens) {
    std::vector<char> buf(tokens.size() * 8 + 64);
    int32_t n = llama_detokenize(g_vocab, tokens.data(), (int32_t) tokens.size(),
                                 buf.data(), (int32_t) buf.size(),
                                 /*remove_special=*/false, /*unparse_special=*/true);
    if (n < 0) { // 缓冲区不够,翻倍再试一次
        buf.resize(buf.size() * 2);
        n = llama_detokenize(g_vocab, tokens.data(), (int32_t) tokens.size(),
                             buf.data(), (int32_t) buf.size(),
                             /*remove_special=*/false, /*unparse_special=*/true);
    }
    if (n < 0) {
        return std::string();
    }
    return std::string(buf.data(), n);
}

void unloadAll() {
    if (g_sampler) {
        llama_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    if (g_ctx) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_vocab = nullptr;
}

} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_kongjing_techmomo_translate_LocalLLM_nativeLoad(
        JNIEnv *env, jclass, jstring jPath, jint nCtx, jint nThreads) {
    const char *path = env->GetStringUTFChars(jPath, nullptr);
    std::string modelPath(path ? path : "");
    env->ReleaseStringUTFChars(jPath, path);

    unloadAll();
    llama_backend_init();

    auto mp = llama_model_default_params();
    mp.n_gpu_layers = 0;                       // 未编译 GPU 后端,明确纯 CPU
    mp.load_mode = LLAMA_LOAD_MODE_MMAP;       // mmap 权重,省内存、启动快
    g_model = llama_model_load_from_file(modelPath.c_str(), mp);
    if (!g_model) {
        LOGE("模型加载失败: %s", modelPath.c_str());
        llama_backend_free();
        return JNI_FALSE;
    }
    g_vocab = llama_model_get_vocab(g_model);

    auto cp = llama_context_default_params();
    g_nCtx = (uint32_t) nCtx;
    cp.n_ctx = g_nCtx;
    cp.n_batch = g_nCtx;  // 整段 prompt 一次提交,llama_decode 内部按微批切分
    cp.n_ubatch = 512;
    cp.n_threads = nThreads;
    cp.n_threads_batch = nThreads;
    cp.no_perf = true;
    g_ctx = llama_init_from_model(g_model, cp);
    if (!g_ctx) {
        LOGE("上下文创建失败(内存不足?)");
        llama_model_free(g_model);
        g_model = nullptr;
        g_vocab = nullptr;
        llama_backend_free();
        return JNI_FALSE;
    }

    // 采样:Qwen3 非思考模式推荐的 top_k 20 / top_p 0.8,温度调低换取翻译稳定
    auto sp = llama_sampler_chain_default_params();
    sp.no_perf = true;
    g_sampler = llama_sampler_chain_init(sp);
    llama_sampler_chain_add(g_sampler, llama_sampler_init_top_k(20));
    llama_sampler_chain_add(g_sampler, llama_sampler_init_top_p(0.8f, 1));
    llama_sampler_chain_add(g_sampler, llama_sampler_init_temp(0.2f));
    llama_sampler_chain_add(g_sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    LOGI("模型就绪 ctx=%u threads=%d", g_nCtx, (int) nThreads);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_kongjing_techmomo_translate_LocalLLM_nativeRun(
        JNIEnv *env, jclass, jstring jSystem, jstring jUser, jint jMaxTokens) {
    if (!g_model || !g_ctx || !g_sampler) {
        return nullptr;
    }
    std::string sys;
    std::string usr;
    {
        const char *p = jSystem ? env->GetStringUTFChars(jSystem, nullptr) : nullptr;
        if (p) {
            sys = p;
            env->ReleaseStringUTFChars(jSystem, p);
        }
        p = jUser ? env->GetStringUTFChars(jUser, nullptr) : nullptr;
        if (p) {
            usr = p;
            env->ReleaseStringUTFChars(jUser, p);
        }
    }

    std::string prompt =
            "<|im_start|>system\n" + sys + "<|im_end|>\n"
            "<|im_start|>user\n" + usr + "<|im_end|>\n"
            "<|im_start|>assistant\n";
    std::vector<llama_token> tokens = tokenize(prompt);

    int32_t maxNew = (int32_t) jMaxTokens;
    if ((int32_t) tokens.size() + maxNew > (int32_t) g_nCtx - 8) {
        maxNew = (int32_t) g_nCtx - 8 - (int32_t) tokens.size();
        if (maxNew < 16) {
            LOGW("输入过长(%u tokens),上下文装不下", (unsigned) tokens.size());
            return nullptr;
        }
    }

    llama_memory_clear(llama_get_memory(g_ctx), true); // 每次请求从头算
    llama_sampler_reset(g_sampler);
    LOGI("nativeRun 开始 tokens=%u maxNew=%d", (unsigned) tokens.size(), maxNew);
    if (llama_decode(g_ctx, llama_batch_get_one(tokens.data(), (int32_t) tokens.size()))) {
        LOGE("prompt 处理失败");
        return nullptr;
    }

    std::vector<llama_token> gen;
    gen.reserve(maxNew);
    for (int32_t i = 0; i < maxNew; i++) {
        llama_token id = llama_sampler_sample(g_sampler, g_ctx, -1);
        if (llama_vocab_is_eog(g_vocab, id)) {
            LOGI("EOG at step %d", i);
            break;
        }
        gen.push_back(id);
        if ((i & 63) == 63) {
            LOGI("生成中 step=%d", i + 1);
        }
        if (llama_decode(g_ctx, llama_batch_get_one(&id, 1))) {
            LOGE("解码失败(第 %d 步)", i);
            break;
        }
    }
    LOGI("nativeRun 完成 gen=%u", (unsigned) gen.size());
    if (gen.empty()) {
        return nullptr;
    }
    std::string out = detokenize(gen);
    if (out.empty()) {
        return nullptr;
    }
    return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_kongjing_techmomo_translate_LocalLLM_nativeUnload(JNIEnv *, jclass) {
    unloadAll();
    llama_backend_free();
}
