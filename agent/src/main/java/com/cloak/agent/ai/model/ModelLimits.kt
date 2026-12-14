package com.cloak.agent.ai.model

import java.util.Locale

/** Size rules for imported model files. Pure code, unit tested. */
object ModelLimits {

    /** Hard cap: refuse anything larger, it cannot work on a phone. */
    const val MAX_BYTES: Long = 4L * 1024 * 1024 * 1024

    /** Warn above this size; it is likely too big for the phone's RAM. */
    const val WARN_BYTES: Long = 3L * 1024 * 1024 * 1024

    /** Below this it is certainly not a model file. */
    const val MIN_BYTES: Long = 1024L

    sealed interface SizeCheck {
        data class Ok(val warning: String?) : SizeCheck
        data class Refused(val reason: String) : SizeCheck
    }

    fun check(sizeBytes: Long?): SizeCheck {
        if (sizeBytes == null || sizeBytes < 0) {
            return SizeCheck.Refused("The file size is unknown, so the app cannot copy it safely.")
        }
        if (sizeBytes < MIN_BYTES) {
            return SizeCheck.Refused("The file is smaller than ${formatSize(MIN_BYTES)}. It is not a model.")
        }
        if (sizeBytes > MAX_BYTES) {
            return SizeCheck.Refused(
                "The file is ${formatSize(sizeBytes)}. The limit is ${formatSize(MAX_BYTES)} " +
                    "(about 4 GB). Pick a smaller quantization, for example Q4_K_M.",
            )
        }
        val warning = if (sizeBytes > WARN_BYTES) {
            "This file is ${formatSize(sizeBytes)}. It needs a lot of RAM. On an 8 GB phone, " +
                "a 1-3B Q4_K_M model is safer."
        } else {
            null
        }
        return SizeCheck.Ok(warning)
    }

    fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }
}
