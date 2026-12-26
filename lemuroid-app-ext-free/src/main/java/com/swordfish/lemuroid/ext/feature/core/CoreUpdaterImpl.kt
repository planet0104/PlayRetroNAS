/*
 * CoreManager.kt
 *
 * Copyright (C) 2017 Retrograde Project
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package com.swordfish.lemuroid.ext.feature.core

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import com.swordfish.lemuroid.common.files.safeDelete
import com.swordfish.lemuroid.lib.core.CoreUpdater
import com.swordfish.lemuroid.lib.core.assetsmanager.PPSSPPAssetsManager
import com.swordfish.lemuroid.lib.library.CoreID
import com.swordfish.lemuroid.lib.preferences.SharedPreferencesHelper
import com.swordfish.lemuroid.lib.storage.DirectoriesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.Retrofit
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class CoreUpdaterImpl(
    private val directoriesManager: DirectoriesManager,
    retrofit: Retrofit,
) : CoreUpdater {
    // This is the last tagged versions of cores.
    companion object {
        private const val CORES_VERSION = CoreChecksums.CORES_VERSION
        private const val TEMP_SUFFIX = ".part"

        // The library scan and the core update work can download at the same time: one at a time, so they don't
        // write the same ".part" file.
        private val downloadMutex = Mutex()
    }

    // Own fork of LemuroidCores (1.17.0 cores plus SwanStation), so the cores can be extended.
    private val baseUri = Uri.parse("https://github.com/branches78/PlayRetroCores/")

    private val api = retrofit.create(CoreUpdater.CoreManagerApi::class.java)

    override suspend fun downloadCores(
        context: Context,
        coreIDs: List<CoreID>,
        onProgress: ((bytesDone: Long, bytesTotal: Long) -> Unit)?,
    ) {
        val sharedPreferences = SharedPreferencesHelper.getSharedPreferences(context.applicationContext)
        downloadMutex.withLock {
            coreIDs.asFlow()
                .onEach { retrieveAssets(context, it, sharedPreferences, onProgress) }
                .onEach { retrieveFile(context, it, onProgress) }
                .collect()
        }
    }

    private suspend fun retrieveFile(
        context: Context,
        coreID: CoreID,
        onProgress: ((bytesDone: Long, bytesTotal: Long) -> Unit)?,
    ) {
        findBundledLibrary(context, coreID)
            ?: downloadCoreFromNas(context, coreID, onProgress)
            ?: downloadCoreFromGithub(coreID, onProgress)
    }

    private suspend fun retrieveAssets(
        context: Context,
        coreID: CoreID,
        sharedPreferences: SharedPreferences,
        onProgress: ((bytesDone: Long, bytesTotal: Long) -> Unit)?,
    ) {
        if (coreID == CoreID.PPSSPP) {
            retrievePpssppAssetsFromNas(context, sharedPreferences, onProgress)
        }
        CoreID.getAssetManager(coreID)
            .retrieveAssetsIfNeeded(api, directoriesManager, sharedPreferences)
    }

    private suspend fun retrievePpssppAssetsFromNas(
        context: Context,
        sharedPreferences: SharedPreferences,
        onProgress: ((bytesDone: Long, bytesTotal: Long) -> Unit)?,
    ) {
        val assetsManager = PPSSPPAssetsManager()
        if (!assetsManager.needsUpdate(directoriesManager, sharedPreferences)) {
            return
        }

        val tempFile = File(directoriesManager.getCoresDirectory(), "ppsspp.zip$TEMP_SUFFIX")
        try {
            val copied =
                withContext(Dispatchers.IO) {
                    NasCoreStore(context.applicationContext).copyPpssppAssets(tempFile, onProgress)
                }
            if (!copied) {
                return
            }
            assetsManager.retrieveAssetsFromLocalZip(tempFile, directoriesManager, sharedPreferences)
            Timber.i("Installed PPSSPP assets from NAS")
        } catch (e: Throwable) {
            Timber.w(e, "Unable to install PPSSPP assets from NAS")
        } finally {
            tempFile.safeDelete()
        }
    }

    private suspend fun downloadCoreFromNas(
        context: Context,
        coreID: CoreID,
        onProgress: ((bytesDone: Long, bytesTotal: Long) -> Unit)?,
    ): File? {
        val mainCoresDirectory = directoriesManager.getCoresDirectory()
        val coresDirectory =
            File(mainCoresDirectory, CORES_VERSION).apply {
                mkdirs()
            }

        val libFileName = coreID.libretroFileName
        val destFile = File(coresDirectory, libFileName)
        if (destFile.exists()) {
            return destFile
        }

        val nasCoreStore = NasCoreStore(context.applicationContext)
        if (!nasCoreStore.isAvailable()) {
            return null
        }

        Timber.i("Downloading core $coreID from NAS")
        runCatching {
            deleteOutdatedCores(mainCoresDirectory, CORES_VERSION)
        }

        val tempFile = File(coresDirectory, "$libFileName$TEMP_SUFFIX")
        for (abi in Build.SUPPORTED_ABIS) {
            try {
                tempFile.safeDelete()
                val copied =
                    withContext(Dispatchers.IO) {
                        nasCoreStore.copyCore(CORES_VERSION, abi, libFileName, tempFile, onProgress)
                    }
                if (!copied) {
                    continue
                }
                verifyCore(abi, libFileName, tempFile)
                if (!tempFile.renameTo(destFile)) {
                    throw IOException("Unable to move downloaded core to ${destFile.name}")
                }
                return destFile
            } catch (e: Throwable) {
                Timber.w(e, "NAS core $coreID/$abi was not usable")
                tempFile.safeDelete()
                destFile.safeDelete()
            }
        }
        return null
    }

    private suspend fun downloadCoreFromGithub(
        coreID: CoreID,
        onProgress: ((bytesDone: Long, bytesTotal: Long) -> Unit)?,
    ): File {
        Timber.i("Downloading core $coreID from github")

        val mainCoresDirectory = directoriesManager.getCoresDirectory()
        val coresDirectory =
            File(mainCoresDirectory, CORES_VERSION).apply {
                mkdirs()
            }

        val libFileName = coreID.libretroFileName
        val destFile = File(coresDirectory, libFileName)

        if (destFile.exists()) {
            return destFile
        }

        runCatching {
            deleteOutdatedCores(mainCoresDirectory, CORES_VERSION)
        }

        val abi = Build.SUPPORTED_ABIS.first()
        val uri =
            baseUri.buildUpon()
                .appendEncodedPath("raw/$CORES_VERSION/lemuroid_core_${coreID.coreName}/src/main/jniLibs/")
                .appendPath(abi)
                .appendPath(libFileName)
                .build()

        // Downloaded to a temporary file first: an interrupted download must never leave a broken core behind,
        // because an existing core file is never downloaded again.
        val tempFile = File(coresDirectory, "$libFileName$TEMP_SUFFIX")
        try {
            tempFile.safeDelete()
            downloadFile(uri, tempFile, onProgress)
            verifyCore(abi, libFileName, tempFile)
            if (!tempFile.renameTo(destFile)) {
                throw IOException("Unable to move downloaded core to ${destFile.name}")
            }
            return destFile
        } catch (e: Throwable) {
            tempFile.safeDelete()
            destFile.safeDelete()
            throw e
        }
    }

    private suspend fun downloadFile(
        uri: Uri,
        destFile: File,
        onProgress: ((bytesDone: Long, bytesTotal: Long) -> Unit)?,
    ) {
        val response = api.downloadFile(uri.toString())

        if (!response.isSuccessful) {
            Timber.e("Download core response was unsuccessful")
            throw Exception(response.errorBody()?.string() ?: "Download error")
        }

        val body = response.body() ?: throw IOException("Empty core download")
        val total = response.headers()["Content-Length"]?.toLongOrNull() ?: -1L
        body.use { input ->
            destFile.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var copied = 0L
                var lastReportAt = 0L
                if (total > 0L) onProgress?.invoke(0L, total)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    copied += read
                    val now = System.currentTimeMillis()
                    if (total > 0L && (copied >= total || now - lastReportAt >= 200L)) {
                        lastReportAt = now
                        onProgress?.invoke(copied, total)
                    }
                }
            }
        }
        if (total > 0L && destFile.length() != total) {
            throw IOException("Incomplete core download")
        }
    }

    /** Cores are native code: only files identical to the ones published for this version are accepted. */
    private fun verifyCore(
        abi: String,
        libFileName: String,
        file: File,
    ) {
        val expected =
            CoreChecksums.BLOB_IDS["$abi/$libFileName"]
                ?: throw IOException("Unknown core $abi/$libFileName for version $CORES_VERSION")
        if (computeGitBlobId(file) != expected) {
            throw IOException("Checksum mismatch for core $abi/$libFileName")
        }
    }

    /** Same id git uses for files: SHA-1 of "blob <size>\u0000" followed by the content. */
    private fun computeGitBlobId(file: File): String {
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update("blob ${file.length()}\u0000".toByteArray())
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun findBundledLibrary(
        context: Context,
        coreID: CoreID,
    ): File? =
        withContext(Dispatchers.IO) {
            File(context.applicationInfo.nativeLibraryDir)
                .walkBottomUp()
                .firstOrNull { it.name == coreID.libretroFileName }
        }

    private fun deleteOutdatedCores(
        mainCoresDirectory: File,
        applicationVersion: String,
    ) {
        mainCoresDirectory.listFiles()
            ?.filter { it.name != applicationVersion }
            ?.forEach { it.deleteRecursively() }
    }
}
