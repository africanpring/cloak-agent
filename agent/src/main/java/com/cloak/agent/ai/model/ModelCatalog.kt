package com.cloak.agent.ai.model

/**
 * A model the app can download itself. [sizeBytes] and [sha256] come from the
 * publisher, so the app can check the file it gets.
 */
data class ModelCatalogEntry(
    val id: String,
    val displayName: String,
    val fileName: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
    val note: String,
) {
    val sizeLabel: String get() = ModelLimits.formatSize(sizeBytes)
}

/** The short list shown in Settings. Both files are Qwen2.5 instruct models. */
object ModelCatalog {

    val entries: List<ModelCatalogEntry> = listOf(
        ModelCatalogEntry(
            id = "qwen2.5-3b-instruct-q4_k_m",
            displayName = "Qwen2.5 3B Instruct",
            fileName = "qwen2.5-3b-instruct-q4_k_m.gguf",
            url = "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/" +
                "qwen2.5-3b-instruct-q4_k_m.gguf?download=true",
            sizeBytes = 2_104_932_768L,
            sha256 = "626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d",
            note = "About 2.1 GB. Best quality. Needs about 2.7 GB of free RAM while it runs, " +
                "so use it on a phone with 8 GB.",
        ),
        ModelCatalogEntry(
            id = "qwen2.5-1.5b-instruct-q4_k_m",
            displayName = "Qwen2.5 1.5B Instruct",
            fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            url = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/" +
                "qwen2.5-1.5b-instruct-q4_k_m.gguf?download=true",
            sizeBytes = 1_117_320_736L,
            sha256 = "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e",
            note = "About 1.1 GB. Smaller and faster. Good for a phone with 4 GB of RAM.",
        ),
    )

    fun byId(id: String): ModelCatalogEntry? = entries.firstOrNull { it.id == id }

    /** Whole percent, 0..100. Returns 0 when the total is unknown. */
    fun percent(done: Long, total: Long): Int {
        if (total <= 0L) return 0
        val value = (done.coerceAtLeast(0L) * 100L / total).toInt()
        return value.coerceIn(0, 100)
    }
}
