package com.swordfish.lemuroid.app.shared.covers

import android.content.Context
import android.net.Uri
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.request.Options
import com.swordfish.lemuroid.lib.storage.smb.SmbStorageProvider
import com.swordfish.lemuroid.lib.storage.smb.SmbUiSession
import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.FileSystem
import okio.Path.Companion.toOkioPath

class SmbCoverFetcher(
    private val context: Context,
    private val provider: SmbStorageProvider,
    private val uri: Uri,
    private val options: Options,
) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val cacheFile = cacheFileFor(context, uri)
        if (!cacheFile.exists() || cacheFile.length() == 0L) {
            // One cover at a time: the shared SMB connection stalls when many cards download together.
            downloadMutex.withLock {
                if (!cacheFile.exists() || cacheFile.length() == 0L) {
                    cacheFile.parentFile?.mkdirs()
                    val stream = provider.getInputStream(uri) ?: error("Cannot open cover $uri")
                    val partFile = File(cacheFile.parentFile, cacheFile.name + ".part")
                    try {
                        stream.use { input ->
                            partFile.outputStream().use { output -> input.copyTo(output) }
                        }
                        if (!partFile.renameTo(cacheFile)) {
                            partFile.copyTo(cacheFile, overwrite = true)
                        }
                    } finally {
                        partFile.delete()
                    }
                }
            }
        }
        return SourceResult(
            source = ImageSource(cacheFile.toOkioPath(), FileSystem.SYSTEM),
            mimeType = null,
            dataSource = DataSource.DISK,
        )
    }

    class UriFactory(context: Context) : Fetcher.Factory<Uri> {
        private val loader = Loader(context)

        override fun create(
            data: Uri,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher? = loader.create(data, options)
    }

    class StringFactory(context: Context) : Fetcher.Factory<String> {
        private val loader = Loader(context)

        override fun create(
            data: String,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher? = loader.create(Uri.parse(data), options)
    }

    private class Loader(context: Context) {
        private val appContext = context.applicationContext
        private val provider = SmbUiSession.covers(appContext)

        fun create(
            uri: Uri,
            options: Options,
        ): Fetcher? {
            if (uri.scheme != SmbStorageProvider.SCHEME) return null
            return SmbCoverFetcher(appContext, provider, uri, options)
        }
    }

    companion object {
        private val downloadMutex = Mutex()

        fun cacheFileFor(
            context: Context,
            uri: Uri,
        ): File {
            val directory = File(context.cacheDir, "smb-covers").apply { mkdirs() }
            val extension = uri.lastPathSegment?.substringAfterLast('.', "png") ?: "png"
            return File(directory, Integer.toHexString(uri.toString().hashCode()) + "." + extension)
        }
    }
}
