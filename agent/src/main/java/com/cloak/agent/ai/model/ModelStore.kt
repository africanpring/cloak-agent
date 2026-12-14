package com.cloak.agent.ai.model

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.cloak.agent.data.local.dao.AgentConfigDao
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One imported GGUF file. */
data class ModelFile(
    val path: String,
    val fileName: String,
    val sizeBytes: Long,
    val gguf: GgufInfo?,
) {
    val displayName: String get() = gguf?.name ?: fileName
    val quantization: String? get() = gguf?.quantization
}

sealed interface ImportResult {
    data class Imported(val model: ModelFile, val warning: String?) : ImportResult
    data class Refused(val reason: String) : ImportResult
    data class Failed(val reason: String) : ImportResult
}

/**
 * Copies a user-picked `.gguf` file into `files/models/`.
 *
 * The app never downloads a model. It copies the file the user picks through
 * SAF, checks the size first, and keeps only the private copy it can open.
 */
class ModelStore(
    private val context: Context,
    private val configDao: AgentConfigDao,
) {

    private val directory: File get() = File(context.filesDir, "models")

    suspend fun list(): List<ModelFile> = withContext(Dispatchers.IO) {
        val dir = directory
        if (!dir.isDirectory) return@withContext emptyList()
        (dir.listFiles() ?: emptyArray())
            .filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) }
            .sortedBy { it.name.lowercase() }
            .map { file ->
                ModelFile(
                    path = file.absolutePath,
                    fileName = file.name,
                    sizeBytes = file.length(),
                    gguf = GgufHeader.read(file),
                )
            }
    }

    suspend fun import(uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var displayName = "model.gguf"
        var size: Long? = null

        runCatching {
            resolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0) displayName = cursor.getString(nameIndex) ?: displayName
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
                }
            }
        }

        when (val check = ModelLimits.check(size)) {
            is ModelLimits.SizeCheck.Refused -> return@withContext ImportResult.Refused(check.reason)
            is ModelLimits.SizeCheck.Ok -> {
                val warning = check.warning
                val safeName = safeFileName(displayName)
                val target = File(directory.apply { mkdirs() }, safeName)

                val copied = runCatching {
                    resolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output ->
                            val buffer = ByteArray(1 shl 16)
                            var total = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                total += read
                                if (total > ModelLimits.MAX_BYTES) {
                                    throw IllegalStateException("The file grew past the 4 GB limit while copying.")
                                }
                                output.write(buffer, 0, read)
                            }
                            total
                        }
                    } ?: throw IllegalStateException("The file could not be opened.")
                }.getOrElse { error ->
                    target.delete()
                    return@withContext ImportResult.Failed(
                        "The model could not be copied: ${error.message ?: "unknown error"}",
                    )
                }

                val info = GgufHeader.read(target)
                if (info == null) {
                    target.delete()
                    return@withContext ImportResult.Refused(
                        "\"$displayName\" is not a GGUF file. Export the model as .gguf and try again.",
                    )
                }

                ImportResult.Imported(
                    model = ModelFile(
                        path = target.absolutePath,
                        fileName = target.name,
                        sizeBytes = copied,
                        gguf = info,
                    ),
                    warning = warning,
                )
            }
        }
    }

    suspend fun delete(path: String): Boolean = withContext(Dispatchers.IO) {
        val file = File(path)
        if (!file.isFile) return@withContext false
        val deleted = file.delete()
        val config = configDao.get()
        if (deleted && config?.modelPath == path) {
            configDao.put(
                config.copy(
                    modelPath = null,
                    modelId = com.cloak.agent.ai.EngineSelector.FAKE_ID,
                    modelDisplayName = com.cloak.agent.ai.EngineSelector.displayName(
                        com.cloak.agent.ai.EngineSelector.FAKE_ID,
                    ),
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
        deleted
    }

    suspend fun setActive(model: ModelFile) {
        val config = configDao.get() ?: return
        configDao.put(
            config.copy(
                modelPath = model.path,
                modelDisplayName = model.displayName,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun setEngine(engineId: String) {
        val config = configDao.get() ?: return
        configDao.put(
            config.copy(
                modelId = engineId,
                modelDisplayName = com.cloak.agent.ai.EngineSelector.displayName(engineId),
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    companion object {
        fun safeFileName(name: String): String {
            val base = name.substringAfterLast('/').substringAfterLast('\\')
            val cleaned = base.map { char ->
                if (char.isLetterOrDigit() || char == '.' || char == '-' || char == '_') char else '_'
            }.joinToString("")
            val withExtension = if (cleaned.endsWith(".gguf", ignoreCase = true)) cleaned else "$cleaned.gguf"
            return withExtension.takeLast(96)
        }
    }
}
