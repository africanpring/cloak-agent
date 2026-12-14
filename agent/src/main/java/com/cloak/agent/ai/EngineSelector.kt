package com.cloak.agent.ai

/** Chooses the engine for a task from the saved config and the device state. */
object EngineSelector {

    const val FAKE_ID: String = "fake-echo-v1"
    const val LLAMA_ID: String = "llama-cpp"

    data class Choice(val engineId: String, val note: String?)

    /**
     * @param configuredId engine saved in `agent_config.modelId`
     * @param modelPath active model path from `agent_config`
     * @param modelFileExists result of a real file check
     * @param nativeAvailable true when the llama.cpp library loaded
     */
    fun choose(
        configuredId: String?,
        modelPath: String?,
        modelFileExists: Boolean,
        nativeAvailable: Boolean,
    ): Choice {
        if (configuredId != LLAMA_ID) {
            return Choice(FAKE_ID, "The fake engine is selected in Settings.")
        }
        if (!nativeAvailable) {
            return Choice(
                FAKE_ID,
                "The llama.cpp native library is not in this build. " +
                    "Build it with -PwithLlama=true, then pick the model again.",
            )
        }
        if (modelPath.isNullOrBlank() || !modelFileExists) {
            return Choice(
                FAKE_ID,
                "No model file is active. Import a .gguf file in Settings, or keep the fake engine.",
            )
        }
        return Choice(LLAMA_ID, null)
    }

    fun displayName(engineId: String): String = when (engineId) {
        LLAMA_ID -> "llama.cpp (on-device model)"
        else -> "Fake engine (no model)"
    }
}
