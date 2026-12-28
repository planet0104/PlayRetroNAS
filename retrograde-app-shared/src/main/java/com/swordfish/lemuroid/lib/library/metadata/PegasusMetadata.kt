package com.swordfish.lemuroid.lib.library.metadata

/** One Pegasus collection file: the collection order and each game's sort-by. */
data class PegasusCollection(
    val collectionSort: Int?,
    val sortByFile: Map<String, Int>,
    val nameByFile: Map<String, String> = emptyMap(),
)

object PegasusMetadata {
    fun parse(text: String): PegasusCollection {
        var collectionSort: Int? = null
        var seenGame = false
        var inFiles = false
        var currentFiles = mutableListOf<String>()
        var currentSort: Int? = null
        val sortByFile = linkedMapOf<String, Int>()
        val nameByFile = linkedMapOf<String, String>()
        var currentName = ""

        fun finishGame() {
            currentFiles.forEach { file ->
                val key = normalize(file)
                val name = key.substringAfterLast('/')
                if (currentName.isNotBlank()) {
                    if (key.isNotBlank()) nameByFile.putIfAbsent(key, currentName)
                    if (name.isNotBlank()) nameByFile.putIfAbsent(name, currentName)
                }
                val sort = currentSort
                if (sort != null) {
                    if (key.isNotBlank()) sortByFile.putIfAbsent(key, sort)
                    if (name.isNotBlank()) sortByFile.putIfAbsent(name, sort)
                }
            }
        }

        text.lineSequence().forEach { raw ->
            val line = raw.trimEnd()
            when {
                line.startsWith("game:") -> {
                    if (seenGame) finishGame()
                    seenGame = true
                    inFiles = false
                    currentFiles = mutableListOf()
                    currentSort = null
                    currentName = line.substringAfter(':').trim()
                }
                !seenGame && line.startsWith("sort-by:") -> {
                    collectionSort = sortNumber(line.substringAfter(':'))
                }
                !seenGame -> Unit
                line.startsWith("files:") -> {
                    inFiles = true
                    line.substringAfter(':').trim().takeIf { it.isNotBlank() }?.let { currentFiles.add(it) }
                }
                inFiles && (raw.startsWith(" ") || raw.startsWith("\t")) -> {
                    line.trim().takeIf { it.isNotBlank() }?.let { currentFiles.add(it) }
                }
                else -> {
                    inFiles = false
                    when {
                        line.startsWith("file:") -> currentFiles.add(line.substringAfter(':').trim())
                        line.startsWith("sort-by:") -> currentSort = sortNumber(line.substringAfter(':'))
                    }
                }
            }
        }
        if (seenGame) finishGame()
        return PegasusCollection(collectionSort, sortByFile, nameByFile)
    }

    fun nameOf(
        collection: PegasusCollection,
        relativePath: String,
        fileName: String,
    ): String? =
        collection.nameByFile[normalize(relativePath)]
            ?: collection.nameByFile[normalize(fileName)]

    fun sortOf(
        collection: PegasusCollection,
        relativePath: String,
        fileName: String,
    ): Int? {
        val relative = normalize(relativePath)
        return collection.sortByFile[relative]
            ?: collection.sortByFile[normalize(fileName)]
    }

    private fun sortNumber(raw: String): Int? = raw.trim().toIntOrNull()

    private fun normalize(path: String): String =
        path.trim().replace('\\', '/').trimStart('/').lowercase()
}
