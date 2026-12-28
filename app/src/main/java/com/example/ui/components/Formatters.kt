package com.example.ui.components

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Formatters {
    fun formatRate(bytesPerSec: Long): String {
        val mbps = (bytesPerSec * 8.0) / 1_000_000.0
        return when {
            mbps >= 10.0 -> String.format(Locale.US, "%.1f Mbps", mbps)
            mbps >= 1.0 -> String.format(Locale.US, "%.2f Mbps", mbps)
            bytesPerSec >= 1024L -> String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0)
            else -> "$bytesPerSec B/s"
        }
    }

    fun formatBytes(bytes: Long): String {
        return when {
            bytes >= 1_073_741_824L -> String.format(Locale.US, "%.2f GB", bytes / 1_073_741_824.0)
            bytes >= 1_048_576L -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
            bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
            else -> "$bytes B"
        }
    }

    fun formatDuration(elapsedMs: Long): String {
        val totalSec = (elapsedMs / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d:%02d", hours, mins, secs)
    }

    fun formatTime(timestampMs: Long): String {
        val sdf = SimpleDateFormat("HH:mm:ss", Locale.US)
        return sdf.format(Date(timestampMs))
    }

    fun formatMbps(mbps: Double): String =
        when {
            mbps >= 100.0 -> String.format(Locale.US, "%.0f", mbps)
            mbps >= 10.0 -> String.format(Locale.US, "%.1f", mbps)
            else -> String.format(Locale.US, "%.2f", mbps)
        }
}
