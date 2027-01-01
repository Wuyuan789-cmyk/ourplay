package dev.shizzi

import java.util.Locale
import kotlin.math.roundToLong

@androidx.compose.runtime.Immutable
data class Traffic(val up: Long = 0, val down: Long = 0) {

    companion object {
        private const val UNIT = 1000.0
        private val SCALE = listOf("B", "KB", "MB", "GB", "TB")

        fun format(bytes: Long): String {
            val safe = bytes.coerceAtLeast(0L)
            if (safe < UNIT) return "$safe B"

            var value = safe.toDouble()
            var step = 0
            while (value >= UNIT && step < SCALE.lastIndex) {
                value /= UNIT
                step++
            }

            val rendered = when {
                value < 10 -> String.format(Locale.US, "%.1f", value)
                else -> value.roundToLong().toString()
            }
            return "$rendered ${SCALE[step]}"
        }

        fun formatSpeed(bytesPerSecond: Long): String = "${format(bytesPerSecond)}/s"

        fun rate(previous: Traffic, current: Traffic, elapsedMs: Long): Traffic {
            if (elapsedMs <= 0L) return Traffic()
            val deltaUp = (current.up - previous.up).coerceAtLeast(0L)
            val deltaDown = (current.down - previous.down).coerceAtLeast(0L)
            return Traffic(
                up = (deltaUp * 1000.0 / elapsedMs).roundToLong(),
                down = (deltaDown * 1000.0 / elapsedMs).roundToLong(),
            )
        }
    }
}

