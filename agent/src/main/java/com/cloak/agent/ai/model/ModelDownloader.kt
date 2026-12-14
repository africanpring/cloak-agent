package com.cloak.agent.ai.model

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Downloads one catalog model into `files/models/`.
 *
 * The file goes to `<name>.part` first, so a stopped download can continue
 * later. The app checks the size and the SHA-256 before it keeps the file.
 */
class ModelDownloader(private val context: Context) {

    enum class Status { IDLE, RUNNING, DONE, FAILED, CANCELLED }

    data class State(
        val entryId: String? = null,
        val status: Status = Status.IDLE,
        val bytesDone: Long = 0L,
        val totalBytes: Long = 0L,
        val message: String? = null,
    ) {
        val percent: Int get() = ModelCatalog.percent(bytesDone, totalBytes)
        val running: Boolean get() = status == Status.RUNNING
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile
    private var cancelRequested = false

    /** Asks a running download to stop. The part file stays for a resume. */
    fun cancel() {
        cancelRequested = true
    }

    private val directory: File get() = File(context.filesDir, "models")

    suspend fun download(entry: ModelCatalogEntry): State = withContext(Dispatchers.IO) {
        cancelRequested = false
        val dir = directory.apply { mkdirs() }
        val target = File(dir, entry.fileName)
        val part = File(dir, entry.fileName + ".part")

        if (target.isFile && target.length() == entry.sizeBytes) {
            return@withContext publish(
                State(entry.id, Status.DONE, target.length(), entry.sizeBytes,
                    "\"${entry.displayName}\" is already on this phone."),
            )
        }

        var existing = if (part.isFile) part.length() else 0L
        if (existing > entry.sizeBytes) {
            part.delete()
            existing = 0L
        }

        val needed = entry.sizeBytes - existing + SPARE_BYTES
        val usable = runCatching { dir.usableSpace }.getOrDefault(0L)
        if (usable in 1 until needed) {
            return@withContext publish(
                State(entry.id, Status.FAILED, existing, entry.sizeBytes,
                    "Not enough free space. Free up " +
                        "${ModelLimits.formatSize(needed - usable)} and try again."),
            )
        }

        publish(
            State(entry.id, Status.RUNNING, existing, entry.sizeBytes,
                if (existing > 0) "Continuing the download." else "Starting the download."),
        )

        var connection: HttpURLConnection? = null
        try {
            connection = open(entry.url, existing)

            val code = connection.responseCode
            val startAt: Long = when {
                code == HttpURLConnection.HTTP_PARTIAL && existing > 0 -> existing
                code == HttpURLConnection.HTTP_OK -> 0L
                code == 416 -> {
                    part.delete()
                    throw IOException("The saved part of the file does not fit the server copy. " +
                        "It was deleted. Start the download again.")
                }
                else -> throw IOException("The server answered $code.")
            }
            if (startAt == 0L && part.isFile) part.delete()

            val output = RandomAccessFile(part, "rw")
            var total = startAt
            try {
                output.seek(startAt)
                val input = connection.inputStream
                try {
                    val buffer = ByteArray(BUFFER_BYTES)
                    var lastReport = total
                    while (true) {
                        if (cancelRequested) {
                            return@withContext publish(
                                State(entry.id, Status.CANCELLED, total, entry.sizeBytes,
                                    "Download stopped. The part file is kept, so the next try " +
                                        "continues from here."),
                            )
                        }
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        total += read
                        if (total - lastReport >= REPORT_BYTES) {
                            lastReport = total
                            publish(
                                State(entry.id, Status.RUNNING, total, entry.sizeBytes,
                                    "Downloading \"${entry.displayName}\"…"),
                            )
                        }
                    }
                } finally {
                    runCatching { input.close() }
                }
            } finally {
                runCatching { output.close() }
            }

            val length = part.length()
            if (length != entry.sizeBytes) {
                return@withContext publish(
                    State(entry.id, Status.FAILED, length, entry.sizeBytes,
                        "The download stopped early (${ModelLimits.formatSize(length)} of " +
                            "${entry.sizeLabel}). Try again to continue."),
                )
            }

            publish(
                State(entry.id, Status.RUNNING, length, entry.sizeBytes, "Checking the file…"),
            )
            val digest = sha256(part)
            if (!digest.equals(entry.sha256, ignoreCase = true)) {
                part.delete()
                return@withContext publish(
                    State(entry.id, Status.FAILED, 0L, entry.sizeBytes,
                        "The file is damaged: the check value does not match. " +
                            "The file was deleted. Try again."),
                )
            }

            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                throw IOException("The file could not be moved into place.")
            }

            publish(
                State(entry.id, Status.DONE, target.length(), entry.sizeBytes,
                    "Downloaded \"${entry.displayName}\" (${entry.sizeLabel}). " +
                        "It is now the active model."),
            )
        } catch (error: Exception) {
            publish(
                State(entry.id, Status.FAILED, if (part.isFile) part.length() else 0L,
                    entry.sizeBytes,
                    "The download failed: ${error.message ?: "unknown error"}"),
            )
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    /**
     * Opens the link and follows redirects by hand. The model hosts send a
     * redirect, and a redirect made by the platform may drop the Range header,
     * which would restart a long download from the first byte.
     */
    private fun open(url: String, existing: Long): HttpURLConnection {
        var current = url
        var hops = 0
        while (true) {
            val connection = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "CloakAgent")
                if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
            }
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank() || hops >= MAX_REDIRECTS) {
                    throw IOException("The download link did not lead to a file.")
                }
                current = URL(URL(current), location).toString()
                hops++
                continue
            }
            return connection
        }
    }

    private fun publish(state: State): State {
        _state.value = state
        return state
    }

    private suspend fun sha256(file: File): String = withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }

    companion object {
        private const val BUFFER_BYTES = 1 shl 16
        private const val REPORT_BYTES = 1L shl 19

        /** Free space kept after the download, for the app itself. */
        private const val SPARE_BYTES = 64L * 1024 * 1024

        private const val MAX_REDIRECTS = 5
    }
}
