package com.cloak.agent.files

import android.net.Uri
import com.cloak.agent.data.local.dao.FileIndexDao
import com.cloak.agent.data.local.dao.SourceFolderDao
import com.cloak.agent.data.local.entity.FileIndexEntity
import java.util.ArrayDeque
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class IndexMode { INCREMENTAL, FULL }

/** Hard limits. A phone index must not grow without a bound. */
data class IndexLimits(
    val maxDepth: Int = 8,
    val maxFilesPerFolder: Int = 5_000,
    val maxTotalFiles: Int = 20_000,
)

data class IndexResult(
    val folderId: Long,
    val mode: IndexMode,
    val indexed: Int = 0,
    val skipped: Int = 0,
    val removed: Int = 0,
    val truncated: Boolean = false,
    val cancelled: Boolean = false,
    val durationMs: Long = 0,
    val error: String? = null,
)

data class IndexProgress(
    val running: Boolean = false,
    val folderId: Long? = null,
    val folderName: String? = null,
    val indexed: Int = 0,
    val skipped: Int = 0,
    val currentPath: String? = null,
    val finished: Boolean = false,
    val cancelled: Boolean = false,
    val message: String? = null,
)

/** Pure walking rules, so the limits are testable without Android. */
object IndexPolicy {

    private val NOISE_DIRECTORIES = setOf(
        "node_modules", "build", "target", "__pycache__", ".idea", ".gradle",
        ".git", "vendor", "android", "cache", "tmp", "dist", "out",
    )

    fun shouldSkip(name: String): Boolean {
        if (name.isBlank()) return true
        if (name.startsWith(".")) return true
        return name.lowercase() in NOISE_DIRECTORIES
    }

    fun shouldDescend(depth: Int, limits: IndexLimits): Boolean = depth < limits.maxDepth

    /** True when one more file fits inside the per-folder limit. */
    fun acceptsFile(seen: Int, limits: IndexLimits): Boolean = seen < limits.maxFilesPerFolder

    fun acceptsTotal(total: Int, limits: IndexLimits): Boolean = total < limits.maxTotalFiles
}

/**
 * Walks granted trees with DocumentsContract and writes `file_index` rows.
 *
 * Every run is cancellable at any point, reports progress through a StateFlow,
 * and never leaves a folder without a fresh `lastIndexedAt` when it finishes.
 */
class FileIndexer(
    private val docs: SafDocuments,
    private val folderDao: SourceFolderDao,
    private val fileDao: FileIndexDao,
    private val limits: IndexLimits = IndexLimits(),
    private val clock: () -> Long = System::currentTimeMillis,
) {

    private val _progress = MutableStateFlow(IndexProgress())
    val progress: StateFlow<IndexProgress> = _progress.asStateFlow()

    private val mutex = Mutex()

    @Volatile
    private var activeJob: Job? = null

    fun start(scope: CoroutineScope, folderId: Long, mode: IndexMode): Job {
        val job = scope.launch {
            try {
                indexFolder(folderId, mode)
            } catch (cancelled: CancellationException) {
                _progress.update {
                    it.copy(
                        running = false,
                        finished = true,
                        cancelled = true,
                        message = "Indexing cancelled.",
                    )
                }
                throw cancelled
            }
        }
        activeJob = job
        job.invokeOnCompletion { if (activeJob === job) activeJob = null }
        return job
    }

    fun cancel() {
        activeJob?.cancel()
    }

    suspend fun indexAll(mode: IndexMode): List<IndexResult> {
        val results = mutableListOf<IndexResult>()
        var total = 0
        for (folder in folderDao.all()) {
            if (!IndexPolicy.acceptsTotal(total, limits)) {
                results += IndexResult(folder.id, mode, truncated = true, error = "Total file limit reached.")
                continue
            }
            val result = indexFolder(folder.id, mode)
            results += result
            total += result.indexed
        }
        return results
    }

    suspend fun indexFolder(folderId: Long, mode: IndexMode): IndexResult = mutex.withLock {
        val folder = folderDao.findById(folderId)
            ?: return IndexResult(folderId, mode, error = "Folder $folderId is not registered.")
        val ref = SafUri.parseTree(folder.treeUri)
            ?: return IndexResult(folderId, mode, error = "The stored folder URI is not a tree URI.")
        val treeUri = Uri.parse(folder.treeUri)

        val startedAt = clock()
        var indexed = 0
        var skipped = 0
        var removed = 0
        var truncated = false
        val seen = HashSet<String>()

        val existing = if (mode == IndexMode.INCREMENTAL) {
            fileDao.forFolder(folderId).associateBy { it.uri }
        } else {
            removed = fileDao.countForFolder(folderId)
            fileDao.deleteForFolder(folderId)
            emptyMap()
        }

        _progress.value = IndexProgress(
            running = true,
            folderId = folderId,
            folderName = folder.displayName,
            currentPath = "",
        )

        try {
            val stack = ArrayDeque<Pair<String, Int>>()
            stack.addLast(ref.treeDocumentId to 0)
            val now = clock()

            walk@ while (stack.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                val (parentDocumentId, depth) = stack.removeLast()
                for (child in docs.children(treeUri, parentDocumentId)) {
                    if (IndexPolicy.shouldSkip(child.displayName)) continue

                    if (child.isDirectory) {
                        if (IndexPolicy.shouldDescend(depth, limits)) {
                            stack.addLast(child.documentId to depth + 1)
                        } else {
                            truncated = true
                        }
                        continue
                    }

                    if (!IndexPolicy.acceptsFile(seen.size, limits)) {
                        truncated = true
                        break@walk
                    }

                    val uri = docs.documentUri(treeUri, child.documentId).toString()
                    seen.add(uri)

                    val relative = SafUri.relativePath(child.documentId, ref.treeDocumentId) ?: continue
                    val previous = existing[uri]
                    if (previous != null &&
                        previous.lastModified == child.lastModified &&
                        previous.sizeBytes == child.size
                    ) {
                        skipped++
                        continue
                    }

                    fileDao.upsert(
                        FileIndexEntity(
                            uri = uri,
                            sourceFolderId = folderId,
                            displayName = child.displayName,
                            extension = SafUri.extensionOf(child.displayName),
                            mimeType = child.mimeType,
                            sizeBytes = child.size.coerceAtLeast(0),
                            lastModified = child.lastModified,
                            parentPath = relative.substringBeforeLast('/', ""),
                            folderUri = folder.treeUri,
                            indexedAt = now,
                        ),
                    )
                    indexed++
                    _progress.update {
                        it.copy(indexed = indexed, skipped = skipped, currentPath = relative)
                    }
                }
            }

            val stale = existing.keys - seen
            if (stale.isNotEmpty()) {
                if (seen.isEmpty()) fileDao.deleteForFolder(folderId)
                else fileDao.deleteStale(folderId, seen.toList())
                removed += stale.size
            }

            folderDao.updateLastIndexed(folderId, clock())
        } catch (cancelled: CancellationException) {
            _progress.update {
                it.copy(
                    running = false,
                    finished = true,
                    cancelled = true,
                    message = "Indexing cancelled.",
                )
            }
            throw cancelled
        } catch (error: Exception) {
            val result = IndexResult(
                folderId = folderId,
                mode = mode,
                indexed = indexed,
                skipped = skipped,
                removed = removed,
                truncated = truncated,
                durationMs = clock() - startedAt,
                error = "Indexing failed: ${error.message}",
            )
            _progress.update {
                it.copy(running = false, finished = true, message = result.error)
            }
            return result
        }

        val result = IndexResult(
            folderId = folderId,
            mode = mode,
            indexed = indexed,
            skipped = skipped,
            removed = removed,
            truncated = truncated,
            durationMs = clock() - startedAt,
        )
        _progress.update {
            it.copy(
                running = false,
                finished = true,
                indexed = indexed,
                skipped = skipped,
                currentPath = null,
                message = buildString {
                    append(if (mode == IndexMode.FULL) "Full scan: " else "Incremental scan: ")
                    append("$indexed files indexed")
                    if (skipped > 0) append(", $skipped unchanged")
                    if (removed > 0) append(", $removed removed")
                    if (truncated) append(". Limits reached, some folders were skipped")
                },
            )
        }
        return result
    }
}
