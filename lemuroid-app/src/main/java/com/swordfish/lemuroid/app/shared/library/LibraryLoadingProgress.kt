package com.swordfish.lemuroid.app.shared.library

/**
 * Progress of the library indexing work. Cores are downloaded when a game is opened, so the scan ends with the files.
 * [total] is null while the files are still being listed.
 */
data class LibraryLoadingProgress(val stage: Stage, val processed: Int, val total: Int?) {
    enum class Stage { FILES, CORES }

    /** Completed part of the file scan, from 0 to 1, or null while the files are still being listed. */
    val fraction: Float?
        get() {
            val total = total ?: return null
            return if (total == 0) 1f else (processed.toFloat() / total).coerceIn(0f, 1f)
        }
}
