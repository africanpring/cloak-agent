package com.cloak.agent.ai.llama

/** Callback for streamed pieces of generated text. Return false to stop. */
fun interface TokenSink {
    fun onToken(piece: String): Boolean
}

/** The small native surface the engine needs. A fake is used in unit tests. */
interface LlamaBridgeApi {
    val isAvailable: Boolean

    fun loadModel(path: String, contextSize: Int, threads: Int): Long

    fun freeModel(handle: Long)

    fun tokenCount(handle: Long, text: String): Int

    fun generate(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        sink: TokenSink,
    ): String

    /** Asks a running generation to stop at the next token. */
    fun stop(handle: Long)
}

/**
 * JNI bridge. The library `libcloak_llama.so` is built only when the project
 * is built with `-PwithLlama=true`; without it [isAvailable] is false and the
 * engine reports a clear error instead of pretending to run.
 */
object LlamaNative : LlamaBridgeApi {

    private val loaded: Boolean = runCatching { System.loadLibrary("cloak_llama") }.isSuccess

    override val isAvailable: Boolean get() = loaded

    external override fun loadModel(path: String, contextSize: Int, threads: Int): Long

    external override fun freeModel(handle: Long)

    external override fun tokenCount(handle: Long, text: String): Int

    external override fun generate(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        sink: TokenSink,
    ): String

    external override fun stop(handle: Long)
}
