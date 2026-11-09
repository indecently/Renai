#include <jni.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <cstring>
#include <algorithm>
#include <mutex>
#include <chrono>
#include <unistd.h>
#include <cstdio>

#if RENAI_HAS_LLAMA_CPP
#include "llama.h"
#endif

#define LOG_TAG "LlamaBridge"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

struct LlamaNativeSession {
#if RENAI_HAS_LLAMA_CPP
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    llama_sampler * sampler = nullptr;
    ggml_threadpool * threadpool = nullptr;
    int32_t n_ctx = 4096;
    int32_t n_threads = 4;
    int32_t n_past_main = 0;       // Active token cursor for seq_id 0 (main chat)
    int32_t n_system_tokens = 0;   // Static system prompt token count pinned at start of seq_id 0
    std::string cached_system_prompt;
    float temperature = 0.7f;
    int32_t top_k = 40;
    float top_p = 0.95f;
    float min_p = 0.05f;
    float repeat_penalty = 1.1f;
#endif
};

#if RENAI_HAS_LLAMA_CPP
static std::once_flag g_backend_init_flag;

static std::vector<llama_token> tokenizeText(
    const llama_vocab * vocab,
    const std::string & text,
    bool add_special,
    bool parse_special
) {
    if (text.empty()) return {};
    int32_t n_tokens = llama_tokenize(
        vocab,
        text.c_str(),
        static_cast<int32_t>(text.size()),
        nullptr,
        0,
        add_special,
        parse_special
    );
    if (n_tokens < 0) {
        n_tokens = -n_tokens;
    }
    if (n_tokens <= 0) return {};

    std::vector<llama_token> tokens(n_tokens);
    int32_t actual = llama_tokenize(
        vocab,
        text.c_str(),
        static_cast<int32_t>(text.size()),
        tokens.data(),
        static_cast<int32_t>(tokens.size()),
        add_special,
        parse_special
    );
    if (actual < 0) return {};
    tokens.resize(actual);
    return tokens;
}

static void rebuildSampler(LlamaNativeSession * session, bool disableReasoning = false) {
    if (!session || !session->model) return;
    if (session->sampler) {
        llama_sampler_free(session->sampler);
        session->sampler = nullptr;
    }

    auto sparams = llama_sampler_chain_default_params();
    sparams.no_perf = true;
    llama_sampler * chain = llama_sampler_chain_init(sparams);

    const llama_vocab * vocab = llama_model_get_vocab(session->model);
    int32_t n_vocab = llama_vocab_n_tokens(vocab);

    // REASONING CONTROL: When reasoning mode is disabled in UI, ban <think>, <thought>, etc.
    // by assigning them -INFINITY logit bias. This mathematically prevents the model from
    // entering thinking monologues and forces immediate direct answers.
    if (disableReasoning) {
        std::vector<llama_logit_bias> biases;
        // Search vocab for reasoning tokens (e.g. <think>, <thought>, <|channel>thought)
        // This is 100% robust regardless of whether the tokenizer treats them as special tokens or raw text
        for (llama_token t = 0; t < n_vocab; ++t) {
            const char * txt = llama_vocab_get_text(vocab, t);
            if (txt != nullptr) {
                if (strstr(txt, "<think>") != nullptr ||
                    strstr(txt, "</think>") != nullptr ||
                    strstr(txt, "<thought>") != nullptr ||
                    strstr(txt, "</thought>") != nullptr ||
                    strstr(txt, "<|channel>thought") != nullptr ||
                    strstr(txt, "<channel|>") != nullptr) {
                    biases.push_back({ t, -INFINITY });
                    LOGI("Banning reasoning token ID %d: '%s'", t, txt);
                }
            }
        }
        if (!biases.empty()) {
            llama_sampler_chain_add(
                chain,
                llama_sampler_init_logit_bias(n_vocab, static_cast<int32_t>(biases.size()), biases.data())
            );
            LOGI("Applied -INFINITY logit bias to %zu reasoning tag token(s)", biases.size());
        }
    }

    if (session->repeat_penalty > 1.001f) {
        llama_sampler_chain_add(
            chain,
            llama_sampler_init_penalties(n_vocab, 64, session->repeat_penalty, 0.0f, 0.0f)
        );
    }

    if (session->temperature <= 0.01f || session->top_k == 1) {
        llama_sampler_chain_add(chain, llama_sampler_init_greedy());
    } else {
        if (session->top_k > 0) {
            llama_sampler_chain_add(chain, llama_sampler_init_top_k(session->top_k));
        }
        if (session->top_p > 0.0f && session->top_p < 1.0f) {
            llama_sampler_chain_add(chain, llama_sampler_init_top_p(session->top_p, 1));
        }
        if (session->min_p > 0.0f) {
            llama_sampler_chain_add(chain, llama_sampler_init_min_p(session->min_p, 1));
        }
        llama_sampler_chain_add(chain, llama_sampler_init_temp(session->temperature));
        llama_sampler_chain_add(chain, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    session->sampler = chain;
}

static bool evalTokensBatch(
    llama_context * ctx,
    const std::vector<llama_token> & tokens,
    int32_t n_past_start,
    llama_seq_id seq_id
) {
    if (tokens.empty()) return true;
    const int32_t n_batch = std::max<int32_t>(128, static_cast<int32_t>(llama_n_batch(ctx)));
    int32_t total = static_cast<int32_t>(tokens.size());

    for (int32_t i = 0; i < total; i += n_batch) {
        int32_t chunk = std::min(n_batch, total - i);
        llama_batch batch = llama_batch_init(chunk, 0, 1);
        batch.n_tokens = chunk;
        for (int32_t j = 0; j < chunk; ++j) {
            batch.token[j] = tokens[i + j];
            batch.pos[j] = n_past_start + i + j;
            batch.n_seq_id[j] = 1;
            batch.seq_id[j][0] = seq_id;
            batch.logits[j] = (i + j == total - 1) ? 1 : 0;
        }
        int32_t rc = llama_decode(ctx, batch);
        llama_batch_free(batch);
        if (rc != 0) {
            LOGE("llama_decode failed during batch evaluation (rc=%d, seq_id=%d)", rc, seq_id);
            return false;
        }
    }
    return true;
}

static std::string applyChatTemplateOrFallback(
    const llama_model * model,
    const std::string & role,
    const std::string & content,
    bool add_assistant
) {
    const char * tmpl = llama_model_chat_template(model, nullptr);
    if (tmpl != nullptr && strlen(tmpl) > 0) {
        llama_chat_message msg{ role.c_str(), content.c_str() };
        int32_t alloc_size = static_cast<int32_t>(content.size() * 2 + 256);
        std::vector<char> buf(alloc_size);
        int32_t written = llama_chat_apply_template(tmpl, &msg, 1, add_assistant, buf.data(), alloc_size);
        if (written > alloc_size) {
            buf.resize(written + 16);
            written = llama_chat_apply_template(tmpl, &msg, 1, add_assistant, buf.data(), static_cast<int32_t>(buf.size()));
        }
        if (written > 0) {
            return std::string(buf.data(), written);
        }
    }
    // Fallback to Gemma / ChatML style turn tags
    std::string out = "<start_of_turn>" + role + "\n" + content + "\n<end_of_turn>\n";
    if (add_assistant) {
        out += "<start_of_turn>model\n";
    }
    return out;
}

static void configurePerformanceCoreAffinity(struct ggml_threadpool_params * params, int n_threads) {
    long numCores = sysconf(_SC_NPROCESSORS_CONF);
    if (numCores <= 0) numCores = 8;

    struct CoreFreq {
        int coreId;
        long maxFreq;
    };
    std::vector<CoreFreq> freqs;
    freqs.reserve(numCores);

    for (int i = 0; i < numCores; ++i) {
        char path[128];
        snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq", i);
        long maxFreq = 0;
        FILE * f = fopen(path, "r");
        if (f) {
            if (fscanf(f, "%ld", &maxFreq) != 1) maxFreq = 0;
            fclose(f);
        }
        freqs.push_back({i, maxFreq});
    }

    // Sort by max frequency descending; break ties by preferring higher core IDs (perf/prime clusters)
    std::sort(freqs.begin(), freqs.end(), [](const CoreFreq & a, const CoreFreq & b) {
        if (a.maxFreq != b.maxFreq) return a.maxFreq > b.maxFreq;
        return a.coreId > b.coreId;
    });

    memset(params->cpumask, 0, sizeof(params->cpumask));
    int count = std::min<int>(n_threads, static_cast<int>(freqs.size()));
    for (int i = 0; i < count; ++i) {
        int core = freqs[i].coreId;
        if (core >= 0 && core < GGML_MAX_N_THREADS) {
            params->cpumask[core] = true;
            LOGI("Threadpool performance core %d pinned (max freq: %ld kHz)", core, freqs[i].maxFreq);
        }
    }
    params->strict_cpu = false;
}
#endif

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_birkneo_Renai_ai_engine_LlamaBridge_nativeIsAvailable(JNIEnv * env, jobject /* thiz */) {
#if RENAI_HAS_LLAMA_CPP
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jlong JNICALL
Java_com_birkneo_Renai_ai_engine_LlamaBridge_nativeInitModel(
    JNIEnv * env,
    jobject /* thiz */,
    jstring modelPathJ,
    jint nGpuLayers,
    jint nCtx,
    jint nThreads,
    jboolean useMmap
) {
#if RENAI_HAS_LLAMA_CPP
    std::call_once(g_backend_init_flag, []() {
        llama_backend_init();
    });

    const char * modelPath = env->GetStringUTFChars(modelPathJ, nullptr);
    if (!modelPath) return 0L;

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = nGpuLayers;
    mparams.load_mode = useMmap ? LLAMA_LOAD_MODE_MMAP : LLAMA_LOAD_MODE_NONE;

    LOGI("Loading GGUF model: %s (n_gpu_layers=%d, n_ctx=%d, threads=%d, mmap=%d)",
         modelPath, nGpuLayers, nCtx, nThreads, useMmap ? 1 : 0);

    llama_model * model = llama_model_load_from_file(modelPath, mparams);
    if (!model && nGpuLayers != 0) {
        LOGW("GPU layer offload failed; retrying on CPU (n_gpu_layers=0)");
        mparams.n_gpu_layers = 0;
        model = llama_model_load_from_file(modelPath, mparams);
    }

    env->ReleaseStringUTFChars(modelPathJ, modelPath);

    if (!model) {
        LOGE("Failed to load GGUF model");
        return 0L;
    }

    int32_t safeCtx = std::max<int32_t>(512, nCtx);
    int32_t safeThreads = std::max<int32_t>(1, nThreads);

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(safeCtx);
    cparams.n_batch = 512;
    cparams.n_ubatch = 256;
    cparams.n_seq_max = 2; // seq 0 = stateful chat, seq 1 = stateless LTM/Agent
    cparams.n_threads = safeThreads;
    cparams.n_threads_batch = safeThreads;
    cparams.offload_kqv = (nGpuLayers != 0);
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
    cparams.no_perf = true;

    llama_context * ctx = llama_init_from_model(model, cparams);
    if (!ctx) {
        LOGE("Failed to initialize llama_context");
        llama_model_free(model);
        return 0L;
    }

    struct ggml_threadpool_params tp_params = ggml_threadpool_params_default(safeThreads);
    tp_params.prio = GGML_SCHED_PRIO_NORMAL; // Avoid EPERM from SCHED_FIFO on unprivileged Android apps
    tp_params.poll = 2; // Low spin-wait count prevents thermal throttling and scheduler penalties
    configurePerformanceCoreAffinity(&tp_params, safeThreads);
    struct ggml_threadpool * tp = ggml_threadpool_new(&tp_params);
    if (tp) {
        llama_attach_threadpool(ctx, tp, nullptr);
    }

    auto * session = new LlamaNativeSession();
    session->model = model;
    session->ctx = ctx;
    session->threadpool = tp;
    session->n_ctx = safeCtx;
    session->n_threads = safeThreads;
    session->n_past_main = 0;
    session->n_system_tokens = 0;

    rebuildSampler(session);
    LOGI("GGUF model loaded and context initialized successfully (threads=%d, prio=HIGH, flash_attn=1)", safeThreads);
    return reinterpret_cast<jlong>(session);
#else
    return 0L;
#endif
}

JNIEXPORT void JNICALL
Java_com_birkneo_Renai_ai_engine_LlamaBridge_nativeConfigureSampling(
    JNIEnv * /* env */,
    jobject /* thiz */,
    jlong handle,
    jfloat temperature,
    jint topK,
    jfloat topP,
    jfloat minP,
    jfloat repeatPenalty
) {
#if RENAI_HAS_LLAMA_CPP
    auto * session = reinterpret_cast<LlamaNativeSession *>(handle);
    if (!session) return;
    session->temperature = temperature;
    session->top_k = topK;
    session->top_p = topP;
    session->min_p = minP;
    session->repeat_penalty = repeatPenalty;
    rebuildSampler(session);
#endif
}

JNIEXPORT void JNICALL
Java_com_birkneo_Renai_ai_engine_LlamaBridge_nativeResetConversation(
    JNIEnv * env,
    jobject /* thiz */,
    jlong handle,
    jstring systemPromptJ
) {
#if RENAI_HAS_LLAMA_CPP
    auto * session = reinterpret_cast<LlamaNativeSession *>(handle);
    if (!session || !session->ctx || !session->model) return;

    llama_memory_t mem = llama_get_memory(session->ctx);
    if (mem) {
        llama_memory_clear(mem, true);
    }
    session->n_past_main = 0;
    session->n_system_tokens = 0;
    session->cached_system_prompt.clear();

    if (session->sampler) {
        llama_sampler_reset(session->sampler);
    }

    if (systemPromptJ != nullptr) {
        const char * sysChars = env->GetStringUTFChars(systemPromptJ, nullptr);
        if (sysChars) {
            std::string sysStr(sysChars);
            env->ReleaseStringUTFChars(systemPromptJ, sysChars);
            if (!sysStr.empty()) {
                session->cached_system_prompt = sysStr;
                std::string formattedSys = applyChatTemplateOrFallback(session->model, "system", sysStr, false);
                const llama_vocab * vocab = llama_model_get_vocab(session->model);
                auto tokens = tokenizeText(vocab, formattedSys, true, true);
                if (!tokens.empty() && evalTokensBatch(session->ctx, tokens, 0, 0)) {
                    session->n_past_main = static_cast<int32_t>(tokens.size());
                    session->n_system_tokens = session->n_past_main;
                    LOGI("Seeded static system prompt into KV cache (%d tokens)", session->n_system_tokens);
                }
            }
        }
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_birkneo_Renai_ai_engine_LlamaBridge_nativeGenerateStream(
    JNIEnv * env,
    jobject /* thiz */,
    jlong handle,
    jstring promptJ,
    jint maxTokens,
    jboolean stateless,
    jobject callback
) {
#if RENAI_HAS_LLAMA_CPP
    auto * session = reinterpret_cast<LlamaNativeSession *>(handle);
    if (!session || !session->ctx || !session->model || !promptJ || !callback) return -1;

    const char * promptChars = env->GetStringUTFChars(promptJ, nullptr);
    if (!promptChars) return -1;
    std::string rawPrompt(promptChars);
    env->ReleaseStringUTFChars(promptJ, promptChars);

    jclass cbClass = env->GetObjectClass(callback);
    jmethodID onTokenMid = env->GetMethodID(cbClass, "onToken", "(Ljava/lang/String;)Z");
    if (!onTokenMid) return -1;

    const llama_vocab * vocab = llama_model_get_vocab(session->model);
    llama_memory_t mem = llama_get_memory(session->ctx);

    llama_seq_id seq_id = stateless ? 1 : 0;
    int32_t n_past = stateless ? 0 : session->n_past_main;

    if (stateless && mem) {
        llama_memory_seq_rm(mem, 1, -1, -1);
    }

    // Format user turn with model's chat template unless already wrapped in turn tags
    std::string formattedPrompt;
    if (rawPrompt.find("<start_of_turn>") != std::string::npos ||
        rawPrompt.find("<|im_start|>") != std::string::npos ||
        rawPrompt.find("<|start_header_id|>") != std::string::npos) {
        formattedPrompt = rawPrompt;
    } else {
        formattedPrompt = applyChatTemplateOrFallback(session->model, "user", rawPrompt, true);
    }

    // CRITICAL REASONING MODE CONTROL:
    // When reasoning mode is disabled, strip any <think>\n or <think> trailing tags that were
    // unconditionally injected by the model's Jinja chat template.
    bool reasoningDisabled = (rawPrompt.find("[REASONING MODE DISABLED") != std::string::npos);
    bool reasoningEnabled = (rawPrompt.find("[REASONING MODE ENABLED") != std::string::npos);

    if (reasoningDisabled) {
        size_t lastThink = formattedPrompt.rfind("<think>");
        if (lastThink == std::string::npos) {
            lastThink = formattedPrompt.rfind("<thought>");
        }
        if (lastThink != std::string::npos && lastThink + 16 >= formattedPrompt.size()) {
            formattedPrompt.erase(lastThink);
            LOGI("Erased trailing reasoning tag at offset %zu from template (reasoning mode disabled)", lastThink);
        }
        while (!formattedPrompt.empty() && (formattedPrompt.back() == ' ' || formattedPrompt.back() == '\t' || formattedPrompt.back() == '\n' || formattedPrompt.back() == '\r')) {
            if (formattedPrompt.size() >= 2 && formattedPrompt[formattedPrompt.size() - 2] == '>') break;
            formattedPrompt.pop_back();
        }
    } else if (reasoningEnabled) {
        // If reasoning mode is enabled and template did not include it, ensure prompt ends in <think>\n
        if (formattedPrompt.find("<think>") == std::string::npos) {
            formattedPrompt += "<think>\n";
            LOGI("Appended <think>\\n to formatted prompt (reasoning mode enabled)");
        }
    }

    bool add_bos = (n_past == 0);
    auto promptTokens = tokenizeText(vocab, formattedPrompt, add_bos, true);
    if (promptTokens.empty()) return 0;

    // Context window protection: if n_past + promptTokens + maxNew exceeds n_ctx, shift seq 0 KV cache
    int32_t maxNew = std::min<int32_t>(std::max<int32_t>(64, maxTokens), session->n_ctx / 2);
    int32_t requiredCtx = n_past + static_cast<int32_t>(promptTokens.size()) + maxNew;

    if (!stateless && requiredCtx >= session->n_ctx && mem) {
        int32_t keep = std::min<int32_t>(session->n_system_tokens, session->n_ctx / 4);
        int32_t discard = std::max<int32_t>(256, (n_past - keep) / 2);
        if (n_past - keep > discard && llama_memory_can_shift(mem)) {
            llama_memory_seq_rm(mem, 0, keep, keep + discard);
            llama_memory_seq_add(mem, 0, keep + discard, -1, -discard);
            n_past -= discard;
            session->n_past_main = n_past;
            LOGI("KV cache shifted: kept %d system tokens, discarded %d old tokens, new n_past=%d",
                 keep, discard, n_past);
        } else {
            // Fallback: reset back to system tokens
            llama_memory_seq_rm(mem, 0, keep, -1);
            n_past = keep;
            session->n_past_main = n_past;
        }
    }

    // Truncate prompt if single turn exceeds available context
    int32_t maxPromptTokens = std::max<int32_t>(128, session->n_ctx - n_past - 128);
    if (static_cast<int32_t>(promptTokens.size()) > maxPromptTokens) {
        promptTokens.erase(promptTokens.begin(), promptTokens.end() - maxPromptTokens);
    }

    if (!evalTokensBatch(session->ctx, promptTokens, n_past, seq_id)) {
        if (stateless && mem) llama_memory_seq_rm(mem, 1, -1, -1);
        return -2;
    }
    n_past += static_cast<int32_t>(promptTokens.size());

    // Rebuild sampler with logit bias for reasoning tags if reasoning is disabled
    rebuildSampler(session, reasoningDisabled);

    int32_t generatedCount = 0;
    std::string pendingUtf8;
    std::string tailWindow;
    std::string fullGenerated;
    auto genStartTime = std::chrono::steady_clock::now();

    llama_batch nextBatch = llama_batch_init(1, 0, 1);
    nextBatch.n_tokens = 1;
    nextBatch.n_seq_id[0] = 1;
    nextBatch.seq_id[0][0] = seq_id;
    nextBatch.logits[0] = 1;

    for (int32_t step = 0; step < maxNew; ++step) {
        if (n_past >= session->n_ctx - 4) break;

        llama_token newToken = llama_sampler_sample(session->sampler, session->ctx, -1);
        if (newToken < 0 || llama_vocab_is_eog(vocab, newToken)) {
            break;
        }

        char pieceBuf[256];
        int32_t pieceLen = llama_token_to_piece(vocab, newToken, pieceBuf, sizeof(pieceBuf), 0, false);
        if (pieceLen > 0) {
            if (step == 0) {
                LOGI("First token generated: '%s' (token=%d, reasoningDisabled=%d)",
                     std::string(pieceBuf, pieceLen).c_str(), newToken, reasoningDisabled ? 1 : 0);
            }
            pendingUtf8.append(pieceBuf, pieceLen);
            tailWindow.append(pieceBuf, pieceLen);
            fullGenerated.append(pieceBuf, pieceLen);
            if (tailWindow.size() > 64) {
                tailWindow.erase(0, tailWindow.size() - 64);
            }

            // Trap common turn-ending stop sequences across Gemma, ChatML, and Llama 3
            if (tailWindow.find("<end_of_turn>") != std::string::npos ||
                tailWindow.find("<|im_end|>") != std::string::npos ||
                tailWindow.find("<|eot_id|>") != std::string::npos ||
                tailWindow.find("<|end|>") != std::string::npos) {
                break;
            }

            // Validate UTF-8 completeness before creating jstring to prevent crashes on split multi-byte characters
            bool hasIncompleteUtf8 = false;
            size_t len = pendingUtf8.size();
            if (len > 0) {
                unsigned char last = static_cast<unsigned char>(pendingUtf8[len - 1]);
                if ((last & 0x80) != 0) {
                    size_t i = len;
                    while (i > 0 && (static_cast<unsigned char>(pendingUtf8[i - 1]) & 0xC0) == 0x80) {
                        i--;
                    }
                    if (i > 0) {
                        unsigned char lead = static_cast<unsigned char>(pendingUtf8[i - 1]);
                        size_t expected = 1;
                        if ((lead & 0xE0) == 0xC0) expected = 2;
                        else if ((lead & 0xF0) == 0xE0) expected = 3;
                        else if ((lead & 0xF8) == 0xF0) expected = 4;
                        if ((len - i + 1) < expected) {
                            hasIncompleteUtf8 = true;
                        }
                    }
                }
            }

            if (!hasIncompleteUtf8 && !pendingUtf8.empty()) {
                jstring tokenStr = env->NewStringUTF(pendingUtf8.c_str());
                pendingUtf8.clear();
                if (tokenStr != nullptr) {
                    jboolean keepGoing = env->CallBooleanMethod(callback, onTokenMid, tokenStr);
                    env->DeleteLocalRef(tokenStr);
                    if (env->ExceptionCheck()) {
                        LOGE("JNI callback threw an exception during token streaming!");
                        env->ExceptionDescribe();
                        env->ExceptionClear();
                        break;
                    }
                    if (keepGoing == JNI_FALSE) {
                        break;
                    }
                }
            }
        }

        // Decode the newly sampled token to advance KV cache (reusing batch)
        nextBatch.token[0] = newToken;
        nextBatch.pos[0] = n_past;

        int32_t rc = llama_decode(session->ctx, nextBatch);
        if (rc != 0) {
            LOGW("llama_decode stopped at step %d (rc=%d)", step, rc);
            break;
        }

        n_past += 1;
        generatedCount += 1;
    }
    llama_batch_free(nextBatch);

    auto genEndTime = std::chrono::steady_clock::now();
    double genSecs = std::chrono::duration<double>(genEndTime - genStartTime).count();
    double tokPerSec = (genSecs > 0) ? (generatedCount / genSecs) : 0.0;
    LOGI("Generation complete: %d tokens in %.2f s (%.2f tok/s) -> '%s'",
         generatedCount, genSecs, tokPerSec, fullGenerated.c_str());

    if (!pendingUtf8.empty()) {
        jstring tokenStr = env->NewStringUTF(pendingUtf8.c_str());
        pendingUtf8.clear();
        if (tokenStr != nullptr) {
            env->CallBooleanMethod(callback, onTokenMid, tokenStr);
            env->DeleteLocalRef(tokenStr);
            if (env->ExceptionCheck()) env->ExceptionClear();
        }
    }

    if (stateless) {
        if (mem) {
            llama_memory_seq_rm(mem, 1, -1, -1);
        }
    } else {
        session->n_past_main = n_past;
    }

    return generatedCount;
#else
    return -1;
#endif
}

JNIEXPORT jint JNICALL
Java_com_birkneo_Renai_ai_engine_LlamaBridge_nativeCountTokens(
    JNIEnv * env,
    jobject /* thiz */,
    jlong handle,
    jstring textJ
) {
#if RENAI_HAS_LLAMA_CPP
    auto * session = reinterpret_cast<LlamaNativeSession *>(handle);
    if (!session || !session->model || !textJ) return 0;
    const char * chars = env->GetStringUTFChars(textJ, nullptr);
    if (!chars) return 0;
    std::string text(chars);
    env->ReleaseStringUTFChars(textJ, chars);

    const llama_vocab * vocab = llama_model_get_vocab(session->model);
    int32_t count = llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), nullptr, 0, false, false);
    return count < 0 ? -count : count;
#else
    return 0;
#endif
}

JNIEXPORT jstring JNICALL
Java_com_birkneo_Renai_ai_engine_LlamaBridge_nativeGetModelDescription(
    JNIEnv * env,
    jobject /* thiz */,
    jlong handle
) {
#if RENAI_HAS_LLAMA_CPP
    auto * session = reinterpret_cast<LlamaNativeSession *>(handle);
    if (!session || !session->model) return env->NewStringUTF("GGUF Model");
    char desc[256] = {0};
    llama_model_desc(session->model, desc, sizeof(desc));
    return env->NewStringUTF(desc);
#else
    return env->NewStringUTF("GGUF Model");
#endif
}

JNIEXPORT void JNICALL
Java_com_birkneo_Renai_ai_engine_LlamaBridge_nativeFreeModel(
    JNIEnv * /* env */,
    jobject /* thiz */,
    jlong handle
) {
#if RENAI_HAS_LLAMA_CPP
    auto * session = reinterpret_cast<LlamaNativeSession *>(handle);
    if (!session) return;
    if (session->sampler) {
        llama_sampler_free(session->sampler);
        session->sampler = nullptr;
    }
    if (session->threadpool) {
        if (session->ctx) {
            llama_detach_threadpool(session->ctx);
        }
        ggml_threadpool_free(session->threadpool);
        session->threadpool = nullptr;
    }
    if (session->ctx) {
        llama_free(session->ctx);
        session->ctx = nullptr;
    }
    if (session->model) {
        llama_model_free(session->model);
        session->model = nullptr;
    }
    delete session;
    LOGI("GGUF native session freed");
#endif
}

} // extern "C"
