package com.cloak.agent.phone

/** Why a screen tool may or may not run. Pure, so every rule is testable. */
object ScreenAccessPolicy {

    sealed interface Decision {
        data object Allowed : Decision
        data object ServiceDisabled : Decision
        data object Paused : Decision
        data object NoForegroundApp : Decision
        data class Blocked(val packageName: String) : Decision
    }

    fun evaluate(
        serviceConnected: Boolean,
        paused: Boolean,
        foregroundPackage: String?,
        ownPackage: String,
        blockedPackages: Set<String>,
    ): Decision {
        if (!serviceConnected) return Decision.ServiceDisabled
        if (paused) return Decision.Paused
        val foreground = foregroundPackage?.takeIf { it.isNotBlank() }
            ?: return Decision.NoForegroundApp
        if (foreground in blockedPackages) return Decision.Blocked(foreground)
        // The own package is not special: the user may block it too.
        return Decision.Allowed
    }
}

/** Coordinate clamping for gestures. Pure, so it is testable. */
object GestureBounds {

    data class Point(val x: Int, val y: Int)

    fun clamp(x: Int, y: Int, width: Int, height: Int): Point {
        if (width <= 0 || height <= 0) return Point(0, 0)
        return Point(
            x = x.coerceIn(0, width - 1),
            y = y.coerceIn(0, height - 1),
        )
    }

    data class Swipe(val start: Point, val end: Point)

    fun clampSwipe(
        startX: Int,
        startY: Int,
        endX: Int,
        endY: Int,
        width: Int,
        height: Int,
    ): Swipe = Swipe(
        start = clamp(startX, startY, width, height),
        end = clamp(endX, endY, width, height),
    )

    /** A swipe for scrolling in one direction, inside the safe middle band. */
    fun scrollSwipe(
        direction: String,
        width: Int,
        height: Int,
        distanceFraction: Float = 0.5f,
    ): Swipe {
        val fraction = distanceFraction.coerceIn(0.1f, 0.8f)
        val centerX = width / 2
        val centerY = height / 2
        val dx = (width * fraction / 2).toInt()
        val dy = (height * fraction / 2).toInt()
        return when (direction.lowercase()) {
            "down" -> clampSwipe(centerX, centerY - dy, centerX, centerY + dy, width, height)
            "up" -> clampSwipe(centerX, centerY + dy, centerX, centerY - dy, width, height)
            "right" -> clampSwipe(centerX - dx, centerY, centerX + dx, centerY, width, height)
            else -> clampSwipe(centerX + dx, centerY, centerX - dx, centerY, width, height)
        }
    }
}

/** Only http and https links may leave the app. */
object UrlValidator {

    fun validate(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.length !in 8..2048) return null
        if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return null
        val scheme = trimmed.substringBefore(':', "").lowercase()
        if (scheme != "http" && scheme != "https") return null
        val rest = trimmed.substringAfter("://", "")
        val host = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if (host.isBlank() || host.contains('@')) return null
        if (!host.contains('.') && host != "localhost") return null
        return runCatching { java.net.URI(trimmed) }.getOrNull()
            ?.takeIf { it.host != null }
            ?.toString()
    }
}
