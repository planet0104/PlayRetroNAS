package com.swordfish.lemuroid.lib.library.metadata

import android.content.Context
import android.net.Uri
import com.swordfish.lemuroid.lib.library.db.RetrogradeDatabase
import com.swordfish.lemuroid.lib.library.db.entity.Game
import com.swordfish.lemuroid.lib.storage.smb.SmbStorageProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber

/** Writes Pegasus sort-by values into games already stored in the library. */
class PegasusSortSync(
    private val context: Context,
    private val db: RetrogradeDatabase,
) {
    suspend fun applyIfNeeded() {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_REVISION, 0) >= REVISION && db.gameDao().countSorted() > 0) return
        if (apply()) {
            prefs.edit().putInt(KEY_REVISION, REVISION).apply()
        }
    }

    suspend fun apply(): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val games = db.gameDao().selectAll()
                if (games.isEmpty()) return@withLock false

                val reader = MetadataReader(context)
                val cache = mutableMapOf<String, PegasusCollection?>()
                var readMetadata = false
                val updated = mutableListOf<Game>()

                games.forEach { game ->
                    val resolved = resolve(game, cache, reader)
                    if (resolved != null) readMetadata = true
                    val collectionSort = resolved?.collectionSort
                    val sortBy = resolved?.sortBy
                    val pegasusName = if (resolved != null) resolved.name else game.pegasusName
                    if (game.collectionSort != collectionSort || game.sortBy != sortBy || game.pegasusName != pegasusName) {
                        updated.add(game.copy(collectionSort = collectionSort, sortBy = sortBy, pegasusName = pegasusName))
                    }
                }

                if (updated.isNotEmpty()) {
                    updated.chunked(200).forEach { db.gameDao().update(it) }
                }
                Timber.i("Pegasus sort updated ${updated.size} of ${games.size} games")
                readMetadata
            }
        }

    private fun resolve(
        game: Game,
        cache: MutableMap<String, PegasusCollection?>,
        reader: MetadataReader,
    ): ResolvedSort? {
        var directory = game.fileUri.substringBeforeLast('/', "")
        repeat(4) {
            if (directory.isBlank() || directory.endsWith(":/")) return null
            val metadataUri = "$directory/$METADATA_FILE"
            val collection =
                cache.getOrPut(metadataUri) {
                    reader.read(metadataUri)?.let(PegasusMetadata::parse)
                }
            if (collection != null) {
                val relative = relativePath(directory, game.fileUri)
                val sortBy = PegasusMetadata.sortOf(collection, relative, game.fileName)
                val name = PegasusMetadata.nameOf(collection, relative, game.fileName)
                return ResolvedSort(collection.collectionSort, sortBy, name)
            }
            directory = directory.substringBeforeLast('/', "")
        }
        return null
    }

    private fun relativePath(
        directory: String,
        fileUri: String,
    ): String {
        val prefix = directory.trimEnd('/') + "/"
        val raw = if (fileUri.startsWith(prefix)) fileUri.removePrefix(prefix) else fileUri.substringAfterLast('/')
        return Uri.decode(raw).replace('\\', '/')
    }

    private data class ResolvedSort(
        val collectionSort: Int?,
        val sortBy: Int?,
        val name: String?,
    )

    private class MetadataReader(context: Context) {
        private val smb = SmbStorageProvider(context.applicationContext)

        fun read(uriText: String): String? {
            val uri = Uri.parse(uriText)
            val stream =
                when (uri.scheme) {
                    SmbStorageProvider.SCHEME -> runCatching { smb.getInputStream(uri) }.getOrNull()
                    "file" -> uri.path?.let { path -> File(path).takeIf { it.isFile }?.inputStream() }
                    else -> null
                } ?: return null
            return stream.use { it.readBytes().toString(Charsets.UTF_8).trim().trimStart('\uFEFF') }
                .takeIf { it.isNotBlank() }
        }
    }

    companion object {
        private const val METADATA_FILE = "metadata.pegasus.txt"
        private const val PREFS = "playretro-pegasus-sort"
        private const val KEY_REVISION = "revision"
        private const val REVISION = 3
        private val mutex = Mutex()
    }
}
