package com.swordfish.lemuroid.app.shared.covers

import android.content.Context
import android.net.Uri
import com.swordfish.lemuroid.lib.library.db.entity.Game
import com.swordfish.lemuroid.lib.storage.smb.SmbStorageProvider
import com.swordfish.lemuroid.lib.storage.smb.SmbUiSession
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import timber.log.Timber

/** Finds the preview video of a game and copies it to the cache so the player can open a local file. */
object GamePreviewVideo {
    suspend fun localFile(
        context: Context,
        game: Game,
        onProgress: suspend (Float) -> Unit = {},
    ): File? =
        withContext(Dispatchers.IO) {
            cachedFile(context, game)?.let {
                onProgress(1f)
                return@withContext it
            }
            val cacheFile = cacheFile(context, game)
            for (uri in candidates(game)) {
                val copied = runCatching { copyToCache(context, uri, cacheFile, onProgress) }.getOrDefault(false)
                if (copied) {
                    return@withContext cacheFile
                }
            }
            null
        }

    private fun candidates(game: Game): List<Uri> {
        val gameUri = Uri.parse(game.fileUri)
        val base = game.fileName.substringBeforeLast('.').ifBlank { return emptyList() }
        val parent = game.fileUri.substringBeforeLast('/', "")
        if (parent.isBlank()) return emptyList()
        val encodedBase = Uri.encode(base)
        val grandParent = parent.substringBeforeLast('/', "")
        return buildList {
            add(Uri.parse("$parent/$encodedBase.mp4"))
            add(Uri.parse("$parent/media/$encodedBase/video.mp4"))
            if (grandParent.isNotBlank()) {
                add(Uri.parse("$grandParent/media/$encodedBase/video.mp4"))
            }
        }.also {
            if (gameUri.scheme.isNullOrBlank()) {
                Timber.w("Game has no URI scheme: %s", game.fileUri)
            }
        }
    }

    private suspend fun copyToCache(
        context: Context,
        uri: Uri,
        cacheFile: File,
        onProgress: suspend (Float) -> Unit,
    ): Boolean {
        cacheFile.parentFile?.mkdirs()
        val partFile = File(cacheFile.parentFile, cacheFile.name + ".part")
        val input =
            when (uri.scheme) {
                SmbStorageProvider.SCHEME -> SmbUiSession.media(context).getInputStream(uri)
                "file" -> uri.path?.let { File(it).takeIf { file -> file.isFile }?.inputStream() }
                "content" -> context.contentResolver.openInputStream(uri)
                else -> null
            } ?: return false

        val total = sourceSize(context, uri)
        return try {
            input.use { source ->
                partFile.outputStream().use { output ->
                    val buffer = ByteArray(COPY_BUFFER_SIZE)
                    var copied = 0L
                    var lastReportAt = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = source.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        if (total > 0L) {
                            val now = System.currentTimeMillis()
                            if (now - lastReportAt >= 50L || copied >= total) {
                                lastReportAt = now
                                onProgress((copied.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
            }
            if (partFile.length() == 0L) {
                false
            } else {
                onProgress(1f)
                if (cacheFile.exists()) cacheFile.delete()
                partFile.renameTo(cacheFile) || partFile.copyTo(cacheFile, overwrite = true).let { true }
            }
        } catch (e: Exception) {
            Timber.d(e, "No preview video at %s", uri)
            false
        } finally {
            partFile.delete()
        }
    }

    private fun sourceSize(
        context: Context,
        uri: Uri,
    ): Long =
        when (uri.scheme) {
            SmbStorageProvider.SCHEME ->
                runCatching { SmbUiSession.media(context).fileSize(uri) }.getOrDefault(0L)
            "file" -> uri.path?.let { File(it).takeIf { file -> file.isFile }?.length() } ?: 0L
            "content" ->
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
                    descriptor.length.takeIf { it > 0L } ?: 0L
                } ?: 0L
            else -> 0L
        }

    fun cachedFile(
        context: Context,
        game: Game,
    ): File? {
        val cacheFile = cacheFile(context, game)
        return cacheFile.takeIf { it.exists() && it.length() > 0L }
    }

    private fun cacheFile(
        context: Context,
        game: Game,
    ): File {
        val digest = MessageDigest.getInstance("SHA-1").digest(game.fileUri.toByteArray())
        val name = digest.joinToString("") { "%02x".format(it.toInt() and 0xff) } + ".mp4"
        return File(File(context.cacheDir, "preview-videos"), name)
    }

    private const val COPY_BUFFER_SIZE = 64 * 1024
}
