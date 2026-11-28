package com.woodearth.downloader.ui

import java.util.Locale

fun formatSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var i = 0
    while (value >= 1024 && i < units.lastIndex) {
        value /= 1024
        i++
    }
    return if (i == 0) {
        "${value.toLong()} ${units[i]}"
    } else {
        String.format(Locale.US, "%.1f %s", value, units[i])
    }
}

fun formatSpeed(bytesPerSecond: Long): String =
    if (bytesPerSecond <= 0) "0 B/s" else "${formatSize(bytesPerSecond)}/s"

fun formatProgress(progress: Float): String =
    String.format(Locale.US, "%.1f%%", progress * 100)
