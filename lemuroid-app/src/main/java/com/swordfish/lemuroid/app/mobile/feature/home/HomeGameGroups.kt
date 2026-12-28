package com.swordfish.lemuroid.app.mobile.feature.home

import android.net.Uri
import com.swordfish.lemuroid.lib.library.db.entity.Game
import java.text.Normalizer

data class HomeGameGroup(
    val key: String,
    val versions: List<Game>,
) {
    val defaultGame: Game get() = versions.first()
}

internal fun Game.homeName(): String = customName ?: pegasusName ?: title

object HomeGameGroups {
    private val whitespace = Regex("\\s+")
    private val separators = Regex("[\\s\\-_：:]+")
    private val genrePrefix = Regex("^(act|rpg|stg|slg|ftg|fly|puz|rac|avg|spg)(中文)?\\s+")
    private val versionSuffix =
        Regex(
            "(?:[\\s\\-_(（\\[【]*)(?:繁体中文版|简体中文版|繁体汉化版|简体汉化版|繁体汉化|简体汉化|" +
                "中文简化版|中文版|汉化版|中文|汉化|英译版|英文版|日文版|日版|美版|欧版|亚洲版|世界版|" +
                "原版|修改版|改版|加强版|强化版|简化版|超级版|可视化|复刻版|高清版|盗版|superhack|hack|hd|16bit)" +
                "[)）\\]】]*\\d*$",
        )
    private val regionSuffix =
        Regex(
            "\\s*[\\(\\[（【]\\s*(?:usa|japan|europe|world|china|asia|korea|en|ja|zh|rev\\s*[a-z0-9]+|disc\\s*\\d+|disk\\s*\\d+)" +
                "(?:[, ]+(?:usa|japan|europe|world|china|asia|korea|en|ja|zh))*\\s*[\\)\\]）】]\\s*$",
        )
    private val sequel =
        Regex("^(?:\\d|[+＋]|外传|后传|续|之|与|和|对|vs|jr|第[0-9一二三四五六七八九十]+[章部话])")
    private val numberedVariant = Regex("^(?:\\d+(?:人|角色|bit|p)|\\d+\\.\\d+)")
    private val modification =
        Regex("(版|汉化|中文|可视化|强化|加强|无敌|无限|不死|简化|简易|hack|修改|金身|半屏|全屏|速升|速射|换装|换枪|换人|复刻|高清|纪念)")
    private val shortModification = Regex("^(?:ex|hd|msx|sp|plus|dx|boss.*)$")
    private val chinese = Regex("[\\u4e00-\\u9fff]")
    private val subtitleSeparator = Regex("[\\s\\-：:]+")

    fun group(games: List<Game>): List<HomeGameGroup> {
        val entries = games.map { game ->
            val path = Uri.decode(game.fileUri).replace('\\', '/').lowercase()
            val dirs = path.substringBeforeLast('/', "").split('/')
            val hack = dirs.any { it.contains("hack") || it.endsWith("-hd") }
            var title = Normalizer.normalize(game.pegasusName ?: game.title, Normalizer.Form.NFKC).trim().lowercase()
            if (game.systemId == "snes" && hack) title = title.replace(genrePrefix, "")
            title = title.replace(whitespace, " ")
            Entry(game, title, hack)
        }

        val result = mutableListOf<HomeGameGroup>()
        // Home lists contain one system; keep systems separate if a mixed list is passed.
        val keys = arrayOfNulls<String>(entries.size)
        entries.indices.groupBy { entries[it].game.systemId }.forEach { (system, indices) ->
            val arcade = system == "fbneo" || system == "mame2003plus"
            val originals = linkedMapOf<String, String>()
            val subtitles = mutableMapOf<String, MutableSet<String>>()

            indices.forEach { i ->
                val e = entries[i]
                keys[i] = if (arcade) arcadeKey(e.title) else compact(strip(e.title))
            }

            if (!arcade) {
                indices.filter { !entries[it].hack }.forEach { i ->
                    val key = keys[i]!!
                    originals.getOrPut(key) { entries[i].title }
                    val title = strip(entries[i].title)
                    val parts = title.split(subtitleSeparator, limit = 2)
                    if (parts.size == 2) {
                        val short = compact(parts[0])
                        if (short.length >= 2) subtitles.getOrPut(short) { linkedSetOf() }.add(key)
                    }
                }

                indices.filter { entries[it].hack }.forEach { i ->
                    val e = entries[i]
                    val key = keys[i]!!
                    if (key in originals) return@forEach
                    val compactTitle = compact(e.title)
                    var matched: String? = null
                    for (end in compactTitle.length downTo 2) {
                        val base = compactTitle.substring(0, end)
                        if (base !in originals) continue
                        val rest = compactTitle.substring(end)
                        if (rest.isEmpty()) {
                            matched = base
                            break
                        }
                        if (sequel.containsMatchIn(rest) && !numberedVariant.containsMatchIn(rest)) break
                        if (base.last().isDigit() && rest.startsWith("d")) break
                        val delimited =
                            (0 until e.title.length).any { pos ->
                                e.title[pos] in " -_：:" && compact(e.title.substring(0, pos)) == base
                            }
                        if (delimited || modification.containsMatchIn(rest) || shortModification.matches(rest)) {
                            matched = base
                            break
                        }
                    }
                    if (matched == null) {
                        matched = subtitles[key]?.singleOrNull()
                    }
                    if (matched != null) keys[i] = matched
                }
            }

            indices.forEach { i -> keys[i] = "$system:${keys[i]}" }
        }

        val grouped = linkedMapOf<String, MutableList<Entry>>()
        entries.forEachIndexed { i, e ->
            grouped.getOrPut(keys[i]!!) { mutableListOf() }.add(e)
        }
        grouped.forEach { (key, list) ->
            val default = list.firstOrNull { !it.hack } ?: list.first()
            val versions = listOf(default.game) + list.filter { it !== default }.map { it.game }
            result.add(HomeGameGroup(key, versions))
        }
        return result
    }

    private fun arcadeKey(title: String): String {
        val normalized = title.replace('：', ':').replace(':', ' ')
        val parts = normalized.trim().split(whitespace)
        val first = parts.firstOrNull().orEmpty()
        if (!chinese.containsMatchIn(first) && !first.all { it.isDigit() }) {
            return compact(strip(title))
        }
        if (parts.size > 1 && parts[1].matches(Regex("\\d{1,2}"))) {
            return compact(first + parts[1])
        }
        return compact(strip(first))
    }

    private fun strip(title: String): String {
        var current = title.trim()
        repeat(5) {
            val next = current.replace(regionSuffix, "").replace(versionSuffix, "").trim()
            if (next.isEmpty() || next == current) return current
            current = next
        }
        return current
    }

    private fun compact(title: String): String = title.replace(separators, "")

    private class Entry(
        val game: Game,
        val title: String,
        val hack: Boolean,
    )
}
