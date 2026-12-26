package com.swordfish.lemuroid.app.shared.covers

import android.content.Context
import android.net.Uri
import com.swordfish.lemuroid.lib.library.db.entity.Game
import com.swordfish.lemuroid.lib.storage.smb.SmbStorageProvider
import com.swordfish.lemuroid.lib.storage.smb.SmbUiSession
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class GamePreviewDetails(
    val subtitle: String? = null,
    val description: String? = null,
    val logoUri: String? = null,
)

/** Reads the Pegasus-style title, logo and description stored next to a ROM. */
object GamePreviewDetailsLoader {
    private val metadataCache = mutableMapOf<String, List<PegasusGame>>()

    suspend fun load(
        context: Context,
        game: Game,
    ): GamePreviewDetails =
        withContext(Dispatchers.IO) {
            readCachedDetails(context, game)?.let { return@withContext it }
            val parent = game.fileUri.substringBeforeLast('/', "")
            if (parent.isBlank()) return@withContext GamePreviewDetails()
        val base = game.fileName.substringBeforeLast('.')
        val relativeParent = parent.substringAfterLast('/')
        val sidecarLogo =
            firstExisting(
                context,
                logoCandidates(parent, base) +
                    listOfNotNull(
                        parent.substringBeforeLast('/', "").takeIf { it.isNotBlank() }?.let {
                            "$it/media/${Uri.encode(base)}/logo.png"
                        },
                        "$parent/media/${Uri.encode(relativeParent)}/logo.png",
                    ),
            )
            val sidecarText = readText(context, "$parent/${Uri.encode(base)}.txt")
            val metadata = findMetadata(context, game)
            val subtitle =
                listOf(metadata?.publisher, metadata?.developer, game.developer)
                    .firstOrNull { !it.isNullOrBlank() && !it.equals(game.displayName(), ignoreCase = true) }
            val details =
                GamePreviewDetails(
                    subtitle = subtitle,
                    description = sidecarText?.takeIf { it.isNotBlank() } ?: metadata?.description,
                    logoUri = sidecarLogo ?: metadata?.logoUri,
                )
            writeCachedDetails(context, game, details)
            details
        }

    private fun readCachedDetails(
        context: Context,
        game: Game,
    ): GamePreviewDetails? {
        val file = detailsCacheFile(context, game)
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching {
            val json = JSONObject(file.readText())
            GamePreviewDetails(
                subtitle = json.optString("subtitle").takeIf { it.isNotBlank() },
                description = json.optString("description").takeIf { it.isNotBlank() },
                logoUri = json.optString("logoUri").takeIf { it.isNotBlank() },
            )
        }.getOrNull()
    }

    private fun writeCachedDetails(
        context: Context,
        game: Game,
        details: GamePreviewDetails,
    ) {
        if (details.subtitle == null && details.description == null && details.logoUri == null) return
        val file = detailsCacheFile(context, game)
        file.parentFile?.mkdirs()
        val json =
            JSONObject()
                .put("subtitle", details.subtitle ?: "")
                .put("description", details.description ?: "")
                .put("logoUri", details.logoUri ?: "")
        runCatching { file.writeText(json.toString()) }
    }

    private fun detailsCacheFile(
        context: Context,
        game: Game,
    ): File {
        val digest = MessageDigest.getInstance("SHA-1").digest(game.fileUri.toByteArray())
        val name = digest.joinToString("") { "%02x".format(it.toInt() and 0xff) } + ".json"
        return File(File(context.cacheDir, "preview-details"), name)
    }

    private fun logoCandidates(
        parent: String,
        base: String,
    ): List<String> {
        val encoded = Uri.encode(base)
        return listOf(
            "$parent/$encoded.logo.png",
            "$parent/$encoded.logo.jpg",
            "$parent/media/$encoded/logo.png",
        )
    }

    private fun findMetadata(
        context: Context,
        game: Game,
    ): ResolvedMetadata? {
        var directory = game.fileUri.substringBeforeLast('/', "")
        repeat(3) {
            if (directory.isBlank()) return null
            val metadataUri = "$directory/metadata.pegasus.txt"
            val text = readText(context, metadataUri)
            if (text != null) {
                val games = metadataCache.getOrPut(metadataUri) { parseMetadata(text) }
                val relative = relativePath(directory, game.fileUri)
                val base = game.fileName.substringBeforeLast('.')
                val matched =
                    games.firstOrNull { entry -> entry.files.any { it.equals(relative, ignoreCase = true) } }
                        ?: games.firstOrNull { entry ->
                            entry.files.any { it.substringAfterLast('/').equals(game.fileName, ignoreCase = true) }
                        }
                if (matched != null) {
                    val parentName = relative.substringBeforeLast('/', "").substringAfterLast('/')
                    val logo =
                        firstExisting(
                            context,
                            listOfNotNull(
                                matched.logo?.let { join(directory, it) },
                                join(directory, "media/$base/logo.png"),
                                parentName.takeIf { it.isNotBlank() }?.let { join(directory, "media/$it/logo.png") },
                                matched.name?.let { join(directory, "media/$it/logo.png") },
                            ),
                        )
                    return ResolvedMetadata(matched.publisher, matched.developer, matched.description, logo)
                }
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

    private fun join(
        directory: String,
        relative: String,
    ): String {
        val encoded = relative.replace('\\', '/').split('/').joinToString("/") { Uri.encode(it) }
        return directory.trimEnd('/') + "/" + encoded
    }

    private fun firstExisting(
        context: Context,
        uris: List<String>,
    ): String? = uris.firstOrNull { exists(context, it) }

    private fun exists(
        context: Context,
        uriText: String,
    ): Boolean {
        val uri = Uri.parse(uriText)
        return when (uri.scheme) {
            SmbStorageProvider.SCHEME ->
                runCatching { SmbUiSession.media(context).fileSize(uri) > 0L }.getOrDefault(false)
            "file" -> uri.path?.let { File(it).isFile } == true
            "content" ->
                runCatching {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } == true
                }.getOrDefault(false)
            else -> false
        }
    }

    private fun readText(
        context: Context,
        uriText: String,
    ): String? {
        val uri = Uri.parse(uriText)
        val stream =
            when (uri.scheme) {
                SmbStorageProvider.SCHEME -> runCatching { SmbUiSession.media(context).getInputStream(uri) }.getOrNull()
                "file" -> uri.path?.let { File(it).takeIf { file -> file.isFile }?.inputStream() }
                "content" -> runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
                else -> null
            } ?: return null
        return stream.use { it.readBytes().toString(Charsets.UTF_8).trim().trimStart('\uFEFF') }
            .takeIf { it.isNotBlank() }
    }

    private fun parseMetadata(text: String): List<PegasusGame> {
        val games = mutableListOf<PegasusGame>()
        var current: PegasusGame? = null
        var inFiles = false
        text.lineSequence().forEach { raw ->
            val line = raw.trimEnd()
            when {
                line.startsWith("game:") -> {
                    current?.let(games::add)
                    current = PegasusGame(name = line.substringAfter(':').trim())
                    inFiles = false
                }
                current == null -> Unit
                line.startsWith("files:") -> {
                    inFiles = true
                    line.substringAfter(':').trim().takeIf { it.isNotBlank() }?.let { current!!.files.add(it) }
                }
                inFiles && (raw.startsWith(" ") || raw.startsWith("\t")) -> {
                    line.trim().takeIf { it.isNotBlank() }?.let { current!!.files.add(it.replace('\\', '/')) }
                }
                else -> {
                    inFiles = false
                    when {
                        line.startsWith("file:") -> current!!.files.add(line.substringAfter(':').trim().replace('\\', '/'))
                        line.startsWith("developer:") -> current!!.developer = line.substringAfter(':').trim()
                        line.startsWith("publisher:") -> current!!.publisher = line.substringAfter(':').trim()
                        line.startsWith("assets.logo:") -> current!!.logo = line.substringAfter(':').trim()
                        line.startsWith("description:") ->
                            current!!.description =
                                line.substringAfter(':').trim().replace("\\n", "\n").takeIf { it.isNotBlank() }
                    }
                }
            }
        }
        current?.let(games::add)
        return games
    }

    private data class PegasusGame(
        val name: String? = null,
        val files: MutableList<String> = mutableListOf(),
        var developer: String? = null,
        var publisher: String? = null,
        var description: String? = null,
        var logo: String? = null,
    )

    private data class ResolvedMetadata(
        val publisher: String?,
        val developer: String?,
        val description: String?,
        val logoUri: String?,
    )
}
