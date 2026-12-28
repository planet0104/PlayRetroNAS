package com.swordfish.lemuroid.lib.storage.smb

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.leanback.preference.LeanbackPreferenceFragment
import com.swordfish.lemuroid.common.kotlin.extractEntryToFile
import com.swordfish.lemuroid.lib.R
import com.swordfish.lemuroid.lib.bios.BiosManager
import com.swordfish.lemuroid.lib.game.GamePrepareProgress
import com.swordfish.lemuroid.lib.library.GameSystem
import com.swordfish.lemuroid.lib.library.db.entity.DataFile
import com.swordfish.lemuroid.lib.library.db.entity.Game
import com.swordfish.lemuroid.lib.storage.BaseStorageFile
import com.swordfish.lemuroid.lib.storage.IgnoredFolders
import com.swordfish.lemuroid.lib.storage.RomFiles
import com.swordfish.lemuroid.lib.storage.StorageFile
import com.swordfish.lemuroid.lib.storage.StorageProvider
import com.swordfish.lemuroid.lib.storage.local.GameCacheUtils
import com.swordfish.lemuroid.lib.storage.local.StorageAccessFrameworkProvider
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import timber.log.Timber

/**
 * Games library on a network share (SMB), used instead of the local folder when it is the chosen source
 * ([SmbConfigStore.librarySource]). Files are "smb://server/share/folder/file" URIs. Cores that can read through a
 * file descriptor (e.g. PCSX ReARMed) read games straight from the share ([SmbProxyFile]); for the others they are
 * copied to the cache before playing.
 */
class SmbStorageProvider(private val context: Context) : StorageProvider {
    override val id: String = "smb"

    override val name: String = context.getString(R.string.smb_storage)

    override val uriSchemes = listOf(SCHEME)

    override val prefsFragmentClass: Class<LeanbackPreferenceFragment>? = null

    override val enabledByDefault = true

    private val configStore = SmbConfigStore(context)

    // The same connection is used for the whole scan and for the games, instead of one per file.
    private var openShare: SmbShare? = null
    private var openShareConfig: SmbConfig? = null
    private val coverFiles = java.util.concurrent.ConcurrentHashMap<String, Map<String, String>>()
    private var downloadDone = 0L
    private var downloadTotal = 0L

    override fun listBaseStorageFiles(): Flow<List<BaseStorageFile>> {
        if (configStore.librarySource != SmbConfigStore.LibrarySource.SMB) return emptyFlow()
        val config = configStore.load()?.takeIf { it.isValid() } ?: return emptyFlow()
        coverFiles.clear()

        return flow {
            val directories = mutableListOf(config.folder)
            while (directories.isNotEmpty()) {
                val directory = directories.removeAt(0)
                val entries =
                    runCatching { share(config).list(directory) }
                        .onFailure { Timber.e(it, "Error while listing $directory") }
                        .getOrDefault(emptyList())

                // Consoles that the app doesn't support (e.g. PS2) and PC games are not entered.
                directories += entries.filter { it.isDirectory && !IgnoredFolders.isIgnored(it.name) }.map { it.path }
                // Folders on a network share often have other things too (e.g. PC games): those files are skipped
                // without reading them, since each file read goes through the network.
                emit(
                    entries.filter { !it.isDirectory && isScannable(it.name) && !it.name.equals("neogeo.zip", ignoreCase = true) }.map {
                        val uri = buildUri(config, it.path)
                        BaseStorageFile(
                            name = it.name,
                            size = it.size,
                            uri = uri,
                            path = uri.path,
                            lastModified = it.lastModified,
                        )
                    },
                )
            }
        }
    }

    override fun getStorageFile(baseStorageFile: BaseStorageFile): StorageFile {
        // Library scan uses the share listing: name, size and path. Reading the whole ROM to compute a CRC
        // would pull every unmatched zip across the network. Content checks belong to game launch.
        return StorageFile(
            name = baseStorageFile.name,
            size = baseStorageFile.size,
            uri = baseStorageFile.uri,
            path = baseStorageFile.path,
        )
    }

    override fun getInputStream(uri: Uri): InputStream? {
        val config = configStore.load() ?: return null
        return share(config).openRead(pathInShare(uri))
    }

    fun fileSize(uri: Uri): Long = remoteSize(uri)

    override fun findSidecarCover(game: Game): String? {
        val config = configStore.load()?.takeIf { it.isValid() } ?: return null
        val gameUri = Uri.parse(game.fileUri)
        if (gameUri.scheme != SCHEME) return null

        val bases =
            linkedSetOf<String>().apply {
                gameUri.lastPathSegment?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }?.let(::add)
                game.fileName.substringBeforeLast('.').takeIf { it.isNotBlank() }?.let(::add)
                game.title.takeIf { it.isNotBlank() }?.let(::add)
            }
        val gameDir = pathInShare(gameUri).substringBeforeLast(SmbConfig.SMB_SEPARATOR, "")
        val directories = listOf(gameDir, joinPath(gameDir, COVERS_FOLDER), COVERS_FOLDER).distinct()

        for (directory in directories) {
            val files = coverFilesIn(config, directory)
            for (base in bases) {
                for (extension in COVER_EXTENSIONS) {
                    val actual = files["$base.$extension".lowercase()] ?: continue
                    return buildUri(config, joinPath(directory, actual)).toString()
                }
            }
        }
        return null
    }

    private fun coverFilesIn(
        config: SmbConfig,
        directory: String,
    ): Map<String, String> {
        coverFiles[directory]?.let { return it }
        val files =
            runCatching {
                share(config).list(directory)
                    .filter { !it.isDirectory }
                    .associate { it.name.lowercase() to it.name }
            }.getOrDefault(emptyMap())
        return coverFiles.putIfAbsent(directory, files) ?: files
    }

    private fun joinPath(
        directory: String,
        name: String,
    ): String = if (directory.isEmpty()) name else "$directory${SmbConfig.SMB_SEPARATOR}$name"

    override fun getGameRomFiles(
        game: Game,
        dataFiles: List<DataFile>,
        allowVirtualFiles: Boolean,
    ): RomFiles {
        val uri = Uri.parse(game.fileUri)
        val zipName = uri.lastPathSegment
        val isZip = zipName?.endsWith(".zip", ignoreCase = true) == true
        val arcade = game.systemId == "fbneo" || game.systemId == "mame2003plus"
        val consoleZip = isZip && !arcade && dataFiles.isEmpty()
        // Proxy file descriptors, used to read a game straight from the share, start at Android 8.
        val useVirtualFiles = allowVirtualFiles && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

        beginDownloadProgress(bytesStillNeeded(game, dataFiles, uri, arcade, consoleZip, useVirtualFiles))
        try {
            if (arcade) {
                ensureNeoGeoBios(uri)
            }

            if (consoleZip) {
                return RomFiles.Standard(listOf(extractConsoleZip(uri, game)))
            }

            if (useVirtualFiles) {
                val config = requireConfig()
                val gameEntry = virtualEntry(config, game.fileName, uri)
                val dataEntries = dataFiles.map { virtualEntry(config, it.fileName, Uri.parse(it.fileUri)) }
                return RomFiles.Virtual(listOf(gameEntry) + dataEntries)
            }

            val gameFile = copyToCache(uri, GameCacheUtils.getCacheFileForGame(SMB_CACHE_SUBFOLDER, context, game))
            verifyDownloadedGame(gameFile, game.fileSize ?: sizeOrRemote(uri, 0L))
            val dataEntries =
                dataFiles.map {
                    val dataUri = Uri.parse(it.fileUri)
                    val dataFile =
                        copyToCache(
                            dataUri,
                            GameCacheUtils.getDataFileForGame(SMB_CACHE_SUBFOLDER, context, game, it),
                        )
                    verifyDownloadedGame(dataFile, sizeOrRemote(dataUri, 0L))
                    dataFile
                }
            return RomFiles.Standard(listOf(gameFile) + dataEntries)
        } finally {
            downloadDone = 0L
            downloadTotal = 0L
        }
    }

    private fun bytesStillNeeded(
        game: Game,
        dataFiles: List<DataFile>,
        uri: Uri,
        arcade: Boolean,
        consoleZip: Boolean,
        allowVirtualFiles: Boolean,
    ): Long {
        var total = 0L
        if (arcade && !File(context.filesDir, "system/neogeo.zip").exists()) {
            total += neoGeoBiosSize(uri)
        }
        if (consoleZip) {
            if (cachedConsoleRom(uri, game) == null) {
                total += sizeOrRemote(uri, game.fileSize ?: 0L)
            }
            return total
        }
        if (allowVirtualFiles) return total
        val gameCache = GameCacheUtils.getCacheFileForGame(SMB_CACHE_SUBFOLDER, context, game)
        if (!gameCache.exists()) total += sizeOrRemote(uri, game.fileSize ?: 0L)
        dataFiles.forEach { dataFile ->
            val cache = GameCacheUtils.getDataFileForGame(SMB_CACHE_SUBFOLDER, context, game, dataFile)
            if (!cache.exists()) total += sizeOrRemote(Uri.parse(dataFile.fileUri), 0L)
        }
        return total
    }

    private fun sizeOrRemote(
        uri: Uri,
        knownSize: Long,
    ): Long = if (knownSize > 0L) knownSize else remoteSize(uri)

    private fun remoteSize(uri: Uri): Long {
        val path = pathInShare(uri)
        val directory = path.substringBeforeLast(SmbConfig.SMB_SEPARATOR, "")
        val name = path.substringAfterLast(SmbConfig.SMB_SEPARATOR)
        return runCatching {
            share(requireConfig()).list(directory).firstOrNull { it.name == name }?.size ?: 0L
        }.getOrDefault(0L)
    }

    private fun neoGeoBiosSize(gameUri: Uri): Long {
        val gamePath = pathInShare(gameUri)
        val directory = gamePath.substringBeforeLast(SmbConfig.SMB_SEPARATOR, "")
        val candidates = listOf(joinPath(directory, "neogeo.zip"), "fbneo/neogeo.zip", "neogeo.zip").distinct()
        for (candidate in candidates) {
            val size = remoteSize(buildUri(requireConfig(), candidate))
            if (size > 0L) return size
        }
        return 0L
    }

    private fun beginDownloadProgress(total: Long) {
        downloadDone = 0L
        downloadTotal = total
        if (total > 0L) GamePrepareProgress.report(0L, total)
    }

    private fun reportDownload(copiedInFile: Long) {
        if (downloadTotal <= 0L) return
        GamePrepareProgress.report((downloadDone + copiedInFile).coerceAtMost(downloadTotal), downloadTotal)
    }

    private fun virtualEntry(
        config: SmbConfig,
        fileName: String,
        uri: Uri,
    ): RomFiles.Virtual.Entry {
        val path = pathInShare(uri)
        // share() connects again when the connection was closed, so a game can go on after a network drop.
        val fd = SmbProxyFile.open(context) { share(config).openRandomAccess(path) }
        return RomFiles.Virtual.Entry("${StorageAccessFrameworkProvider.VIRTUAL_FILE_PATH}/$fileName", fd)
    }

    // Copied once: next time the game starts from the cache. A partial copy is not kept.
    private fun extractConsoleZip(
        uri: Uri,
        game: Game,
    ): File {
        cachedConsoleRom(uri, game)?.let { return it }

        val zipName = uri.lastPathSegment ?: game.fileName
        val cacheDir = GameCacheUtils.getCacheFileForGame(SMB_CACHE_SUBFOLDER, context, game).parentFile!!
        val zipFile = File(cacheDir, "$zipName.download")
        try {
            copyToCache(uri, zipFile)
            verifyDownloadedGame(zipFile, game.fileSize ?: sizeOrRemote(uri, 0L))
            LegacyZipNames.sanitize(zipFile)
            val entryName = findConsoleRomEntry(zipFile, game)
            val cacheFile =
                GameCacheUtils.getCacheFileForGame(
                    SMB_CACHE_SUBFOLDER,
                    context,
                    game.copy(fileName = File(entryName).name),
                )
            if (!cacheFile.exists()) {
                ZipInputStream(zipFile.inputStream()).use { it.extractEntryToFile(entryName, cacheFile) }
            }
            extractedMarker(uri, game).writeText(cacheFile.name)
            return cacheFile
        } finally {
            zipFile.delete()
            File(zipFile.parentFile, zipFile.name + PART_SUFFIX).delete()
        }
    }

    private fun cachedConsoleRom(
        uri: Uri,
        game: Game,
    ): File? {
        val marker = extractedMarker(uri, game)
        if (!marker.exists()) return null
        val name = marker.readText().trim()
        if (name.isEmpty() || name != File(name).name) return null
        val cacheFile = File(marker.parentFile, name)
        return cacheFile.takeIf { it.exists() }
    }

    private fun extractedMarker(
        uri: Uri,
        game: Game,
    ): File {
        val zipName = uri.lastPathSegment ?: game.fileName
        val cacheFile = GameCacheUtils.getCacheFileForGame(SMB_CACHE_SUBFOLDER, context, game)
        return File(cacheFile.parentFile, "$zipName.extracted")
    }

    private fun findConsoleRomEntry(
        zipFile: File,
        game: Game,
    ): String {
        val system = GameSystem.findById(game.systemId)
        val preferred = game.fileName.takeUnless { it.endsWith(".zip", ignoreCase = true) }
        var fallback: String? = null
        ZipInputStream(zipFile.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val entryName = File(entry.name).name
                if (preferred != null && entryName == preferred) return entry.name
                val extension = entryName.substringAfterLast('.', "").lowercase()
                if (extension in system.uniqueExtensions || extension in system.supportedExtensions) {
                    return entry.name
                }
                if (fallback == null) fallback = entry.name
            }
        }
        return fallback ?: throw IOException("No ROM in ${zipFile.name}")
    }

    private fun ensureNeoGeoBios(gameUri: Uri) {
        val biosFile = File(context.filesDir, "system/neogeo.zip")
        if (biosFile.exists()) return
        biosFile.parentFile?.mkdirs()
        val gamePath = pathInShare(gameUri)
        val directory = gamePath.substringBeforeLast(SmbConfig.SMB_SEPARATOR, "")
        val candidates =
            listOf(
                joinPath(directory, "neogeo.zip"),
                "fbneo/neogeo.zip",
                "neogeo.zip",
            ).distinct()
        for (candidate in candidates) {
            val copied =
                runCatching {
                    copyStream(openGameStream(buildSiblingUri(gameUri, candidate)), biosFile)
                    true
                }.getOrDefault(false)
            if (copied && biosFile.exists() && biosFile.length() > 0L) {
                verifyDownloadedGame(biosFile, biosFile.length())
                downloadDone += biosFile.length()
                reportDownload(0L)
                return
            }
            biosFile.delete()
        }
    }

    private fun buildSiblingUri(
        gameUri: Uri,
        path: String,
    ): Uri {
        val config = requireConfig()
        return buildUri(config, path)
    }

    private fun copyToCache(
        uri: Uri,
        cacheFile: File,
    ): File {
        if (cacheFile.exists()) return cacheFile
        val partFile = File(cacheFile.parentFile, cacheFile.name + PART_SUFFIX)
        try {
            copyStream(openGameStream(uri), partFile)
            // Renaming can fail on some storages: then it is copied, so the game never starts from a missing file.
            if (!partFile.renameTo(cacheFile)) partFile.copyTo(cacheFile, overwrite = true)
            downloadDone += cacheFile.length()
            reportDownload(0L)
        } finally {
            partFile.delete()
        }
        return cacheFile
    }

    // Checked when the game is opened, after the file is on the device. Scanning only uses the name and path.
    private fun verifyDownloadedGame(
        file: File,
        expectedSize: Long,
    ) {
        if (!file.isFile || file.length() <= 0L) {
            throw IOException("Downloaded game is empty: ${file.name}")
        }
        if (expectedSize > 0L && file.length() != expectedSize) {
            file.delete()
            throw IOException("Downloaded game size mismatch: ${file.name}")
        }
        if (file.extension.equals("zip", ignoreCase = true)) {
            ZipFile(file).use { zip ->
                if (!zip.entries().hasMoreElements()) {
                    file.delete()
                    throw IOException("Downloaded zip has no entries: ${file.name}")
                }
            }
        }
    }

    private fun copyStream(
        input: InputStream,
        file: File,
    ) {
        input.use { stream ->
            file.outputStream().use { output ->
                val buffer = ByteArray(COPY_BUFFER_SIZE)
                var copied = 0L
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    copied += read
                    reportDownload(copied)
                }
            }
        }
    }

    // The share may have been removed in the settings while the library still has its games: the game then fails
    // to load with the usual error instead of closing the app.
    private fun requireConfig(): SmbConfig = configStore.load() ?: throw IOException("Network share not configured")

    private fun openGameStream(uri: Uri): InputStream = share(requireConfig()).openRead(pathInShare(uri))

    @Synchronized
    private fun share(config: SmbConfig): SmbShare {
        val current = openShare
        if (current != null && current.isConnected && openShareConfig == config) return current
        // Without waiting: a broken connection would wait for the whole request timeout.
        current?.closeInBackground()
        return SmbShare.open(config).also {
            openShare = it
            openShareConfig = config
        }
    }

    companion object {
        const val SCHEME = "smb"
        const val SMB_CACHE_SUBFOLDER = "smb-games"
        private const val PART_SUFFIX = ".part"
        private const val COPY_BUFFER_SIZE = 64 * 1024
        private const val COVERS_FOLDER = "covers"
        private val COVER_EXTENSIONS = listOf("png", "jpg", "jpeg", "webp")

        // Discs split in tracks or with extra files, and the archives that may hold games or BIOS files.
        private val EXTRA_EXTENSIONS = setOf("bin", "img", "sub", "ccd", "mdf", "cue", "m3u", "iso", "chd", "zip")

        private val SCANNABLE_EXTENSIONS: Set<String> by lazy {
            (GameSystem.all().flatMap { it.uniqueExtensions + it.supportedExtensions } + EXTRA_EXTENSIONS)
                .map { it.lowercase() }
                .toSet() + BiosManager.BIOS_EXTENSIONS
        }

        private fun isScannable(name: String): Boolean =
            name.substringAfterLast('.', "").lowercase() in SCANNABLE_EXTENSIONS

        /** "smb://server/share/folder/file" for a [path] inside the share of the [config]. */
        fun buildUri(
            config: SmbConfig,
            path: String,
        ): Uri {
            val builder = Uri.Builder().scheme(SCHEME).authority(config.server.trim()).appendPath(config.shareName)
            path.split(SmbConfig.SMB_SEPARATOR).filter { it.isNotEmpty() }.forEach { builder.appendPath(it) }
            return builder.build()
        }

        /** Path inside the share of an "smb://" [uri]: its path without the share name. */
        fun pathInShare(uri: Uri): String = uri.pathSegments.drop(1).joinToString(SmbConfig.SMB_SEPARATOR)
    }
}
