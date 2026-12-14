// JNI bridge between com.cloak.agent.ai.llama.LlamaNative and llama.cpp.
//
// Written against llama.cpp tag b7525. The app loads the model, tokenizes the
// prompt with the model's own tokenizer, and generates tokens with a sampler
// chain. Generation stops on EOG, on the token limit, or when Kotlin asks.

#include <jni.h>

#include <android/log.h>

#include <atomic>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"

#define LOG_TAG "cloak_llama"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

struct EngineHandle {
    llama_model *model = nullptr;
    llama_context *context = nullptr;
    const llama_vocab *vocab = nullptr;
    std::atomic<bool> stop{false};
    std::mutex generationMutex;
};

EngineHandle *fromHandle(jlong handle) {
    return reinterpret_cast<EngineHandle *>(handle);
}

std::string toStdString(JNIEnv *env, jstring value) {
    if (value == nullptr) {
        return {};
    }
    const char *chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) {
        return {};
    }
    std::string text(chars);
    env->ReleaseStringUTFChars(value, chars);
    return text;
}

jstring toJString(JNIEnv *env, const std::string &value) {
    return env->NewStringUTF(value.c_str());
}

// Returns false when the Kotlin callback asked to stop.
bool emitPiece(JNIEnv *env, jobject sink, jmethodID method, const std::string &piece) {
    if (sink == nullptr || method == nullptr) {
        return true;
    }
    jstring text = env->NewStringUTF(piece.c_str());
    jboolean keepGoing = env->CallBooleanMethod(sink, method, text);
    env->DeleteLocalRef(text);
    return keepGoing != JNI_FALSE;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_cloak_agent_ai_llama_LlamaNative_loadModel(
    JNIEnv *env,
    jobject /*thiz*/,
    jstring pathJ,
    jint contextSize,
    jint threads) {
    const std::string path = toStdString(env, pathJ);

    llama_model_params modelParams = llama_model_default_params();
    modelParams.n_gpu_layers = 0;  // CPU only: no GPU backend is built.

    llama_model *model = llama_model_load_from_file(path.c_str(), modelParams);
    if (model == nullptr) {
        LOGE("Failed to load model from %s", path.c_str());
        return 0;
    }

    llama_context_params contextParams = llama_context_default_params();
    contextParams.n_ctx = static_cast<uint32_t>(contextSize);
    contextParams.n_batch = static_cast<uint32_t>(contextSize);
    contextParams.n_threads = threads > 0 ? threads : 4;
    contextParams.n_threads_batch = threads > 0 ? threads : 4;

    llama_context *context = llama_init_from_model(model, contextParams);
    if (context == nullptr) {
        LOGE("Failed to create llama context");
        llama_model_free(model);
        return 0;
    }

    auto *handle = new EngineHandle();
    handle->model = model;
    handle->context = context;
    handle->vocab = llama_model_get_vocab(model);
    return reinterpret_cast<jlong>(handle);
}

JNIEXPORT void JNICALL
Java_com_cloak_agent_ai_llama_LlamaNative_freeModel(JNIEnv *, jobject, jlong handleJ) {
    EngineHandle *handle = fromHandle(handleJ);
    if (handle == nullptr) {
        return;
    }
    handle->stop = true;
    if (handle->context != nullptr) {
        llama_free(handle->context);
    }
    if (handle->model != nullptr) {
        llama_model_free(handle->model);
    }
    delete handle;
}

JNIEXPORT jint JNICALL
Java_com_cloak_agent_ai_llama_LlamaNative_tokenCount(JNIEnv *env, jobject, jlong handleJ, jstring textJ) {
    EngineHandle *handle = fromHandle(handleJ);
    if (handle == nullptr || handle->vocab == nullptr) {
        return 0;
    }
    const std::string text = toStdString(env, textJ);
    const int needed = -llama_tokenize(
        handle->vocab,
        text.c_str(),
        static_cast<int32_t>(text.size()),
        nullptr,
        0,
        true,
        true);
    return needed > 0 ? needed : 0;
}

JNIEXPORT jstring JNICALL
Java_com_cloak_agent_ai_llama_LlamaNative_generate(
    JNIEnv *env,
    jobject,
    jlong handleJ,
    jstring promptJ,
    jint maxTokens,
    jfloat temperature,
    jfloat topP,
    jobject sink) {
    EngineHandle *handle = fromHandle(handleJ);
    if (handle == nullptr || handle->context == nullptr) {
        return nullptr;
    }

    std::lock_guard<std::mutex> lock(handle->generationMutex);
    handle->stop = false;

    const std::string prompt = toStdString(env, promptJ);

    jclass sinkClass = env->GetObjectClass(sink);
    jmethodID onToken = env->GetMethodID(sinkClass, "onToken", "(Ljava/lang/String;)Z");
    if (onToken == nullptr) {
        LOGE("TokenSink.onToken not found");
        return nullptr;
    }

    // Tokenize the whole prompt with the model's tokenizer.
    std::vector<llama_token> tokens(prompt.size() + 64);
    int count = llama_tokenize(
        handle->vocab,
        prompt.c_str(),
        static_cast<int32_t>(prompt.size()),
        tokens.data(),
        static_cast<int32_t>(tokens.size()),
        true,
        true);
    if (count < 0) {
        tokens.resize(static_cast<size_t>(-count));
        count = llama_tokenize(
            handle->vocab,
            prompt.c_str(),
            static_cast<int32_t>(prompt.size()),
            tokens.data(),
            static_cast<int32_t>(tokens.size()),
            true,
            true);
    }
    if (count <= 0) {
        LOGE("Tokenization failed");
        return nullptr;
    }
    tokens.resize(static_cast<size_t>(count));

    llama_memory_clear(llama_get_memory(handle->context), true);

    llama_sampler_chain_params samplerParams = llama_sampler_chain_default_params();
    samplerParams.no_perf = true;
    llama_sampler *sampler = llama_sampler_chain_init(samplerParams);
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(topP, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string output;
    int processed = 0;
    const int tokenLimit = maxTokens > 0 ? maxTokens : 512;

    llama_batch batch = llama_batch_get_one(tokens.data(), static_cast<int32_t>(tokens.size()));
    if (llama_decode(handle->context, batch) != 0) {
        LOGE("llama_decode failed on the prompt");
        llama_sampler_free(sampler);
        return nullptr;
    }
    processed += static_cast<int>(tokens.size());

    for (int generated = 0; generated < tokenLimit; generated++) {
        if (handle->stop.load()) {
            break;
        }
        if (processed >= static_cast<int>(llama_n_ctx(handle->context))) {
            break;
        }

        llama_token id = llama_sampler_sample(sampler, handle->context, -1);
        if (llama_vocab_is_eog(handle->vocab, id)) {
            break;
        }

        char buffer[256];
        int pieceLength = llama_token_to_piece(handle->vocab, id, buffer, sizeof(buffer), 0, true);
        if (pieceLength < 0) {
            std::vector<char> big(static_cast<size_t>(-pieceLength));
            pieceLength = llama_token_to_piece(handle->vocab, id, big.data(), static_cast<int32_t>(big.size()), 0, true);
            if (pieceLength > 0) {
                std::string piece(big.data(), static_cast<size_t>(pieceLength));
                output += piece;
                if (!emitPiece(env, sink, onToken, piece)) {
                    break;
                }
            }
        } else if (pieceLength > 0) {
            std::string piece(buffer, static_cast<size_t>(pieceLength));
            output += piece;
            if (!emitPiece(env, sink, onToken, piece)) {
                break;
            }
        }

        batch = llama_batch_get_one(&id, 1);
        if (llama_decode(handle->context, batch) != 0) {
            LOGE("llama_decode failed during generation");
            break;
        }
        processed++;
    }

    llama_sampler_free(sampler);
    return toJString(env, output);
}

JNIEXPORT void JNICALL
Java_com_cloak_agent_ai_llama_LlamaNative_stop(JNIEnv *, jobject, jlong handleJ) {
    EngineHandle *handle = fromHandle(handleJ);
    if (handle != nullptr) {
        handle->stop = true;
    }
}

}  // extern "C"
