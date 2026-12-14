package com.cloak.agent.phone

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import androidx.core.content.ContextCompat
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Screenshot via AccessibilityService.takeScreenshot (API 30+).
 *
 * The image stays on the phone: the caller saves it to app cache. On API 29 and
 * lower the platform has no such API, so the tool returns a typed error instead
 * of a fake result.
 */
object ScreenshotCapturer {

    const val MIN_SDK = Build.VERSION_CODES.R

    suspend fun capture(service: AccessibilityService): Result<Bitmap> {
        if (Build.VERSION.SDK_INT < MIN_SDK) {
            return Result.failure(
                UnsupportedOperationException(
                    "Screenshots need Android 11 (API 30) or newer. This device runs API ${Build.VERSION.SDK_INT}.",
                ),
            )
        }

        return suspendCancellableCoroutine { continuation ->
            val executor = ContextCompat.getMainExecutor(service)
            runCatching {
                service.takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    executor,
                    object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                            val bitmap = runCatching {
                                val buffer = result.hardwareBuffer
                                try {
                                    Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                                        ?.copy(Bitmap.Config.ARGB_8888, false)
                                } finally {
                                    buffer.close()
                                }
                            }.getOrNull()

                            if (continuation.isActive) {
                                if (bitmap != null) {
                                    continuation.resume(Result.success(bitmap))
                                } else {
                                    continuation.resume(
                                        Result.failure(IllegalStateException("The screenshot could not be decoded.")),
                                    )
                                }
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            if (continuation.isActive) {
                                continuation.resume(
                                    Result.failure(
                                        IllegalStateException("Android refused the screenshot (code $errorCode)."),
                                    ),
                                )
                            }
                        }
                    },
                )
            }.onFailure { error ->
                if (continuation.isActive) continuation.resume(Result.failure(error))
            }
        }
    }
}
