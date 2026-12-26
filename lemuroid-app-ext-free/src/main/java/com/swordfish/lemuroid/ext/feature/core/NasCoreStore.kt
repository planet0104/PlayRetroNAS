package com.swordfish.lemuroid.ext.feature.core

import android.content.Context
import com.swordfish.lemuroid.lib.storage.smb.SmbConfig
import com.swordfish.lemuroid.lib.storage.smb.SmbConfigStore
import com.swordfish.lemuroid.lib.storage.smb.SmbShare
import timber.log.Timber
import java.io.File
import java.io.IOException

/**
 * Cores stored on the same NAS share as the games library:
 * cores/<version>/<abi>/<library>, plus cores/ppsspp.zip for PPSSPP assets.
 */
class NasCoreStore(context: Context) {
    private val configStore = SmbConfigStore(context)

    fun isAvailable(): Boolean = configStore.load()?.isValid() == true

    fun copyCore(
        version: String,
        abi: String,
        libFileName: String,
        destFile: File,
        onProgress: ((bytesDone: Long, bytesTotal: Long) -> Unit)? = null,
    ): Boolean {
        val relative = listOf(CORES_FOLDER, version, abi, libFileName)
        return copyFirstExisting(relative, destFile, onProgress)
    }

    fun copyPpssppAssets(
        destFile: File,
        onProgress: ((bytesDone: Long, bytesTotal: Long) -> Unit)? = null,
    ): Boolean {
        return copyFirstExisting(listOf(CORES_FOLDER, PPSSPP_ASSETS_FILE), destFile, onProgress)
    }

    private fun copyFirstExisting(
        relativeParts: List<String>,
        destFile: File,
        onProgress: ((bytesDone: Long, bytesTotal: Long) -> Unit)?,
    ): Boolean {
        val config = configStore.load()?.takeIf { it.isValid() } ?: return false
        return try {
            SmbShare.open(config).use { share ->
                for (path in candidatePaths(config, relativeParts)) {
                    val info = runCatching { share.info(path) }.getOrNull() ?: continue
                    if (info.size <= 0L) continue
                    destFile.parentFile?.mkdirs()
                    share.openRead(path).use { input ->
                        copyWithProgress(input, destFile, info.size, onProgress)
                    }
                    if (destFile.length() != info.size) {
                        destFile.delete()
                        throw IOException("Incomplete NAS copy of $path")
                    }
                    Timber.i("Copied $path from NAS (${info.size} bytes)")
                    return true
                }
                false
            }
        } catch (e: Exception) {
            destFile.delete()
            Timber.w(e, "Unable to copy ${relativeParts.joinToString("/")} from NAS")
            false
        }
    }

    private fun copyWithProgress(
        input: java.io.InputStream,
        destFile: File,
        total: Long,
        onProgress: ((bytesDone: Long, bytesTotal: Long) -> Unit)?,
    ) {
        destFile.outputStream().use { output ->
            val buffer = ByteArray(64 * 1024)
            var copied = 0L
            var lastReportAt = 0L
            onProgress?.invoke(0L, total)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                copied += read
                val now = System.currentTimeMillis()
                if (copied >= total || now - lastReportAt >= 200L) {
                    lastReportAt = now
                    onProgress?.invoke(copied, total)
                }
            }
        }
    }

    private fun candidatePaths(
        config: SmbConfig,
        relativeParts: List<String>,
    ): List<String> {
        val relative = relativeParts.joinToString(SmbConfig.SMB_SEPARATOR)
        val inLibrary =
            if (config.folder.isEmpty()) {
                relative
            } else {
                config.folder + SmbConfig.SMB_SEPARATOR + relative
            }
        return listOf(inLibrary, relative).distinct()
    }

    companion object {
        const val CORES_FOLDER = "cores"
        const val PPSSPP_ASSETS_FILE = "ppsspp.zip"
    }
}
