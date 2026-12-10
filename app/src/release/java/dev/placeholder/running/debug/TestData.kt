package dev.placeholder.running.debug

import dev.placeholder.running.data.RunRepository

/** Release builds: no test data (the real implementation lives in src/debug). */
object TestData {
    const val AVAILABLE = false
    const val TITLE_PREFIX = "Test run"

    suspend fun addRuns(repository: RunRepository, count: Int = 500, onProgress: (Int) -> Unit = {}) = Unit

    suspend fun removeRuns(repository: RunRepository): Int = 0
}
