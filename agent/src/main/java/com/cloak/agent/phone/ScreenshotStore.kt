package com.cloak.agent.phone

import android.graphics.Bitmap
import java.io.File

/** Saves screenshots inside the app cache. Nothing is uploaded. */
class ScreenshotStore(
    private val cacheDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    data class Saved(val file: File, val width: Int, val height: Int, val bytes: Long)

    fun store(bitmap: Bitmap): Saved? {
        val dir = File(cacheDir, "screenshots").apply { mkdirs() }
        val file = File(dir, "screen_${clock()}.png")
        val written = runCatching {
            file.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
        }.getOrDefault(false)
        if (!written) return null
        return Saved(file = file, width = bitmap.width, height = bitmap.height, bytes = file.length())
    }

    /** Old files are pruned so the cache cannot grow without a bound. */
    fun prune(maxFiles: Int = 10) {
        val dir = File(cacheDir, "screenshots")
        val files = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }
            ?: return
        files.drop(maxFiles).forEach { runCatching { it.delete() } }
    }

    fun directory(): File = File(cacheDir, "screenshots")

    /** Removes every cached screenshot. Called after a task ends. */
    fun clear() {
        val dir = File(cacheDir, "screenshots")
        dir.listFiles()?.forEach { runCatching { it.delete() } }
    }
}
