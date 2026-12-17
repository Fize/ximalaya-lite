package com.shixi.protocol

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure parsers for the verified public endpoints. They never invent values:
 * missing fields stay null/empty and malformed rows are dropped instead of
 * being replaced with placeholders.
 */
object DiscoveryParsers {

    /** First-party covers arrive as absolute, protocol-relative or bare CDN paths. */
    fun cover(raw: String): String {
        val value = raw.trim()
        return when {
            value.isEmpty() || value == "null" -> ""
            value.startsWith("//") -> "https:$value"
            value.startsWith("http://") -> "https://" + value.removePrefix("http://")
            value.startsWith("https://") -> value
            else -> "https://imagev2.xmcdn.com/" + value
        }
    }

    private fun JSONObject.text(key: String): String =
        optString(key).let { if (it == "null") "" else it }.trim()

    private fun JSONArray?.objects(): List<JSONObject> = when {
        this == null -> emptyList()
        else -> (0 until length()).mapNotNull { optJSONObject(it) }
    }

    private fun album(
        id: Long,
        title: String,
        rawCover: String,
        anchorId: Long = 0,
        anchorName: String = "",
        plays: Long? = null,
        tracks: Int? = null,
        paid: Boolean? = null,
        vipFree: Boolean? = null,
        finished: Boolean? = null,
        subtitle: String = "",
    ) = AlbumBrief(id, title.trim(), cover(rawCover), anchorId, anchorName.trim(), plays, tracks, paid, vipFree, finished, subtitle.trim())

    /** Category list rows: albumInfo + anchorInfo + statCountInfo. */
    fun categoryAlbum(row: JSONObject): AlbumBrief? {
        val info = row.optJSONObject("albumInfo") ?: return null
        val id = info.optLong("id")
        val title = info.text("title")
        if (id <= 0 || title.isBlank()) return null
        val anchor = row.optJSONObject("anchorInfo")
        val stat = row.optJSONObject("statCountInfo")
        val finishTag = info.optInt("albumFinishTag", -1)
        return album(
            id = id,
            title = title,
            rawCover = info.text("cover"),
            anchorId = anchor?.optLong("id") ?: 0,
            anchorName = anchor?.text("nickname").orEmpty(),
            plays = stat?.optLong("playCount")?.takeIf { it > 0 },
            tracks = stat?.optInt("trackCount")?.takeIf { it > 0 },
            paid = info.optInt("albumPayType", -1).let { if (it < 0) null else it == 1 },
            vipFree = info.optInt("albumVipPayType", -1).let { if (it < 0) null else it == 2 },
            finished = if (finishTag < 0) null else finishTag == 2,
            subtitle = info.text("recommendReason").ifBlank { info.text("customTitle") },
        )
    }

    /** Web explore recommendation rows. */
    fun webAlbum(row: JSONObject): AlbumBrief? {
        val id = row.optLong("albumId")
        val title = row.text("albumTitle")
        if (id <= 0 || title.isBlank()) return null
        return album(
            id = id,
            title = title,
            rawCover = row.text("albumCoverPath"),
            anchorId = row.optLong("anchorId"),
            anchorName = row.text("albumUserNickName"),
            plays = row.optLong("albumPlayCount").takeIf { it > 0 },
            tracks = row.optInt("albumTrackCount").takeIf { it > 0 },
            paid = if (row.has("isPaid")) row.optBoolean("isPaid") else null,
            // isFinished semantics differ between web and category payloads; do not guess.
            subtitle = row.text("intro"),
        )
    }

    /** Mobile discovery rows (`guessYouLike`, `categoriesForExplore`, `cityCategory`). */
    fun mobileAlbum(row: JSONObject): AlbumBrief? {
        val id = row.optLong("albumId")
        val title = row.text("title")
        if (id <= 0 || title.isBlank()) return null
        return album(
            id = id,
            title = title,
            rawCover = row.text("pic"),
            plays = row.optLong("playsCount").takeIf { it > 0 },
            tracks = row.optInt("tracksCount").takeIf { it > 0 },
            paid = if (row.has("isPaid")) row.optBoolean("isPaid") else null,
            vipFree = if (row.has("isVipFree")) row.optBoolean("isVipFree") else null,
            subtitle = row.text("subtitle"),
        )
    }

    fun recommendFeed(json: JSONObject): RecommendFeed {
        val cards = json.optJSONObject("data")?.optJSONArray("cards").objects()
        val sections = cards.mapNotNull { card ->
            val albums = card.optJSONArray("albumList").objects().mapNotNull(::webAlbum)
            if (albums.isEmpty()) return@mapNotNull null
            RecommendSection(
                title = card.text("title"),
                categoryId = card.optInt("categoryId"),
                categoryCode = card.text("name"),
                albums = albums,
                hotWords = card.optJSONArray("hotWord").let { array ->
                    if (array == null) emptyList() else (0 until array.length()).map { array.optString(it) }.filter { it.isNotBlank() }
                },
                rankTitle = card.text("rankTitle"),
            )
        }
        return RecommendFeed(sections = sections)
    }

    fun guessYouLike(json: JSONObject): List<AlbumBrief> =
        json.optJSONObject("data")?.optJSONArray("recommendInfoList").objects()
            .mapNotNull(::webAlbum)
            .distinctBy { it.albumId }

    fun mobileRecommend(json: JSONObject): MobileRecommend {
        val modules = json.optJSONArray("list").objects()
        val albums = mutableListOf<AlbumBrief>()
        val sections = mutableListOf<RecommendSection>()
        modules.forEach { module ->
            when (module.optString("moduleType")) {
                "guessYouLike" -> albums += module.optJSONArray("list").objects().mapNotNull(::mobileAlbum)
                "categoriesForExplore", "cityCategory" -> {
                    val rows = module.optJSONArray("list").objects().mapNotNull(::mobileAlbum)
                    if (rows.isNotEmpty()) sections += RecommendSection(
                        title = module.text("title"),
                        categoryId = module.optInt("categoryId"),
                        categoryCode = "",
                        albums = rows,
                    )
                }
                // "ad" is never parsed. "playlist" has no verified detail endpoint.
                // "live" is deliberately ignored: the app no longer ships live rooms.
            }
        }
        return MobileRecommend(albums = albums.distinctBy { it.albumId }, categorySections = sections)
    }

    /** Flat pinyin navigation list (29 categories) merged with the 5 web groups. */
    fun categoryGroups(breadcrumb: JSONObject, all: JSONObject): List<CategoryGroup> {
        val nodes = breadcrumb.optJSONObject("data")?.optJSONArray("categories").objects()
            .mapNotNull { row ->
                val id = row.optInt("id")
                val title = row.text("displayName")
                val code = row.text("pinyin")
                if (id <= 0 || title.isBlank() || code.isBlank()) null else CategoryNode(id, title, code)
            }
            .distinctBy { it.id }
        if (nodes.isEmpty()) return emptyList()
        val byId = nodes.associateBy { it.id }
        val groups = all.optJSONArray("data").objects().mapNotNull { group ->
            val categories = group.optJSONArray("categories").objects().mapNotNull { byId[it.optInt("id")] }
            if (categories.isEmpty()) null else CategoryGroup(group.text("name"), categories)
        }
        val used = groups.flatMap { it.categories }.map { it.id }.toSet()
        val rest = nodes.filter { it.id !in used }
        return when {
            rest.isEmpty() -> groups
            groups.isEmpty() -> listOf(CategoryGroup("其他", rest))
            // The navigation list can contain a category the web groups omit; keep it visible
            // in the last group instead of showing a one-item "其他" section.
            else -> groups.dropLast(1) + groups.last().copy(categories = groups.last().categories + rest)
        }
    }

    private fun subCategories(data: JSONObject): List<SubCategory> =
        data.optJSONArray("subCategories").objects().mapNotNull { row ->
            val code = row.text("code")
            val title = row.text("displayValue")
            if (code.isBlank() || title.isBlank()) null else SubCategory(row.optLong("subCategoryId"), code, title)
        }

    private fun filters(data: JSONObject): List<FilterDimension> =
        data.optJSONArray("categoryMetaDatas").objects().mapNotNull { dimension ->
            val id = dimension.optLong("id")
            val title = dimension.text("name")
            val values = dimension.optJSONArray("metaValues").objects().mapNotNull { value ->
                val valueId = value.optLong("id")
                val label = value.text("displayName").ifBlank { value.text("name") }
                if (valueId <= 0 || label.isBlank()) null else FilterValue(valueId, label)
            }
            if (id <= 0 || title.isBlank() || values.isEmpty()) null else FilterDimension(id, title, values)
        }

    fun categoryPage(json: JSONObject): CategoryPage {
        val data = json.optJSONObject("data") ?: return CategoryPage(0, "")
        val page = data.optJSONObject("firstPageCategoryAlbums")
        return CategoryPage(
            categoryId = data.optInt("categoryId"),
            title = data.text("categoryDisplayName"),
            subCategories = subCategories(data),
            filters = filters(data),
            albums = page?.optJSONArray("albumBriefDetailInfos").objects().mapNotNull(::categoryAlbum).orEmpty(),
            total = page?.optInt("totalCount") ?: 0,
            page = page?.optInt("page") ?: 1,
        )
    }

    fun categoryAlbums(json: JSONObject): List<AlbumBrief> =
        json.optJSONObject("data")?.optJSONArray("albumBriefDetailInfos").objects().mapNotNull(::categoryAlbum).orEmpty()

    // ---- official 9.4.74 category tabs ----

    private fun categoryTag(row: JSONObject): CategoryTag? {
        // id 0 is the wall's trailing 「全部」 cell: the same page with no tag pre-selected.
        val id = row.optLong("id", -1)
        val categoryId = row.optInt("categoryId")
        val title = row.text("title")
        if (id < 0 || categoryId <= 0 || title.isBlank()) return null
        // iting://open?msg_type=445&categoryId=..&metaTitle=11564:采信标签,11565:网文&metaValueId=..
        val metaTitle = row.text("landingPage").substringAfter("?", "").split('&')
            .firstOrNull { it.startsWith("metaTitle=") }?.removePrefix("metaTitle=")
            ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }.orEmpty()
        return CategoryTag(id, categoryId, title, row.text("subTitle"), metaTitle)
    }

    /** `queryCardList/all_category`: the `tagList` card's body is the tab list. */
    fun categoryTabs(json: JSONObject): List<CategoryTab> {
        val card = json.optJSONObject("data")?.optJSONArray("cards").objects()
            .firstOrNull { it.text("cardType") == "tagList" } ?: return emptyList()
        return card.optJSONArray("body").objects().mapNotNull { row ->
            val id = row.optInt("id")
            val title = row.text("title")
            val extra = row.optJSONObject("extraInfo")
            if (id <= 0 || title.isBlank() || extra == null) return@mapNotNull null
            CategoryTab(id, title, row.optLong("refId"), extra.toString(), row.optJSONArray("subElements").objects().mapNotNull(::categoryTag))
        }.distinctBy { it.id }
    }

    /** `cardTabChangeData/tagListByCategoryId`: `data.body` is the tag wall. */
    fun categoryTabTags(json: JSONObject): List<CategoryTag> =
        json.optJSONObject("data")?.optJSONArray("body").objects().mapNotNull(::categoryTag).distinctBy { it.id }

    private fun options(array: JSONArray?): List<TagOption> = array.objects().mapNotNull { row ->
        val label = row.text("k")
        if (label.isBlank() || !row.has("v")) null else TagOption(label, row.optInt("v"))
    }

    fun tagSearchParams(json: JSONObject): TagSearchParams {
        val data = json.optJSONObject("data") ?: return TagSearchParams()
        return TagSearchParams(
            tags = data.optJSONArray("hotTags").objects().mapNotNull { row ->
                val metaId = row.optLong("id")
                val path = row.text("title")
                val label = row.text("summary").ifBlank { row.text("subTitle") }
                if (metaId <= 0 || path.isBlank() || label.isBlank()) null else TagFilter(metaId, row.optLong("refId"), label, path)
            },
            sorts = options(data.optJSONArray("sortTypeKvs")),
            paid = options(data.optJSONArray("paidTypeKvs")),
            finished = options(data.optJSONArray("finishedTypeKvs")),
        )
    }

    /** `mobile-category/v1/search`: album cards; `refId` is the album id. */
    fun tagAlbums(json: JSONObject): TagAlbumPage {
        val data = json.optJSONObject("data") ?: return TagAlbumPage(emptyList(), false)
        val albums = data.optJSONArray("body").objects().mapNotNull { row ->
            if (row.text("bizType") != "Album") return@mapNotNull null
            val id = row.optLong("refId")
            val title = row.text("title")
            if (id <= 0 || title.isBlank()) return@mapNotNull null
            val plays = row.optJSONObject("extraInfo")?.optJSONArray("showTags").objects()
                .firstOrNull { it.text("type") == "count/play" }?.text("value")?.toLongOrNull()?.takeIf { it > 0 }
            val paid = row.optJSONObject("status")?.optInt("isPaid", -1)?.takeIf { it >= 0 }?.let { it == 1 }
            album(
                id = id,
                title = title,
                rawCover = row.text("cover"),
                anchorId = row.optJSONObject("anchor")?.optLong("uid") ?: 0,
                plays = plays,
                paid = paid,
                subtitle = row.text("subTitle"),
            )
        }.distinctBy { it.albumId }
        return TagAlbumPage(albums, data.optBoolean("hasMore"))
    }

    fun rankGroups(json: JSONObject): List<RankGroup> =
        json.optJSONArray("data").objects().mapNotNull { row ->
            val code = row.text("clusterCode")
            val title = row.text("clusterName")
            if (code.isBlank() || title.isBlank()) null else RankGroup(code, title)
        }

    fun rankCategories(json: JSONObject, clusterCode: String): List<RankCategory> {
        val cluster = json.optJSONArray("data").objects().firstOrNull { it.text("clusterCode") == clusterCode } ?: return emptyList()
        return cluster.optJSONArray("categoryInfos").objects().mapNotNull { row ->
            val code = row.text("categoryCode")
            val title = row.text("title")
            if (code.isBlank() || title.isBlank()) null else RankCategory(title, code, row.optLong("rankId"))
        }
    }

    fun rankPage(json: JSONObject, clusterCode: String, categoryCode: String): RankPage {
        val data = json.optJSONObject("data") ?: return RankPage(clusterCode, categoryCode, "")
        val entries = data.optJSONArray("rankModuleInfoList").objects().mapIndexedNotNull { index, row ->
            val user = row.optJSONObject("userInfo")
            val album = row.optJSONObject("albumInfo")
            when {
                user != null -> {
                    val brief = anchorBrief(user, row.optJSONObject("statCountInfo"), index)
                    if (brief == null) null else RankEntry(index + 1, anchor = brief)
                }
                album != null -> {
                    val brief = rankAlbum(album, row.optJSONObject("statCountInfo"))
                    if (brief == null) null else RankEntry(index + 1, album = brief)
                }
                else -> null
            }
        }
        return RankPage(clusterCode, categoryCode, data.text("title"), entries)
    }

    private fun rankAlbum(info: JSONObject, stat: JSONObject?): AlbumBrief? {
        val id = info.optLong("id")
        val title = info.text("title")
        if (id <= 0 || title.isBlank()) return null
        return album(
            id = id,
            title = title,
            rawCover = info.text("cover"),
            plays = stat?.optLong("playCount")?.takeIf { it > 0 },
            tracks = stat?.optInt("trackCount")?.takeIf { it > 0 },
            paid = info.optInt("albumPayType", -1).let { if (it < 0) null else it == 1 },
            subtitle = info.text("customTitle").ifBlank { info.text("recommendReason") },
        )
    }

    private fun anchorBrief(user: JSONObject, stat: JSONObject?, index: Int): AnchorBrief? {
        val uid = user.optLong("id")
        val name = user.text("nickname")
        if (uid <= 0 || name.isBlank()) return null
        return AnchorBrief(
            uid = uid,
            name = name,
            avatar = cover(user.text("logo")),
            fans = stat?.optLong("followerCount")?.takeIf { it > 0 },
            albumCount = stat?.optInt("albumCount")?.takeIf { it > 0 },
            trackCount = stat?.optLong("trackCount")?.takeIf { it > 0 },
            verified = user.optInt("verifyStatus", 0) > 0,
            bio = user.text("personDescribe").ifBlank { user.text("ptitle") },
        ).takeIf { index >= 0 }
    }

    fun anchorProfile(json: JSONObject): AnchorProfile? {
        val data = json.optJSONObject("data") ?: return null
        val uid = data.optLong("uid")
        val name = data.text("nickName")
        if (uid <= 0 || name.isBlank()) return null
        return AnchorProfile(
            uid = uid,
            name = name,
            avatar = cover(data.text("cover")),
            background = cover(data.text("background")),
            bio = data.text("personalSignature").ifBlank { data.text("personalDescription") },
            fans = data.optLong("fansCount").takeIf { it > 0 },
            albumCount = data.optInt("albumsCount").takeIf { it > 0 },
            tracks = data.optLong("tracksCount").takeIf { it > 0 },
        )
    }

    fun anchorAlbums(json: JSONObject): AnchorAlbums {
        val page = json.optJSONObject("data")?.optJSONObject("pubPageInfo") ?: return AnchorAlbums(0, emptyList())
        val albums = page.optJSONArray("pubInfoList").objects().mapNotNull { row ->
            val id = row.optLong("id")
            val title = row.text("title")
            if (id <= 0 || title.isBlank()) return@mapNotNull null
            album(
                id = id,
                title = title,
                rawCover = row.text("coverPath"),
                anchorId = row.optLong("anchorUid"),
                anchorName = row.text("anchorNickName"),
                plays = row.optLong("playCount").takeIf { it > 0 },
                tracks = row.optInt("trackCount").takeIf { it > 0 },
                paid = if (row.has("isPaid")) row.optBoolean("isPaid") else null,
                subtitle = row.text("subTitle"),
            )
        }
        return AnchorAlbums(page.optInt("totalCount"), albums)
    }

    fun radioHome(json: JSONObject): RadioHome {
        val data = json.optJSONObject("data") ?: return RadioHome()
        var categories: List<RadioFilter> = emptyList()
        var locations: List<RadioFilter> = emptyList()
        val modules = data.optJSONArray("modules").objects().mapNotNull { module ->
            module.optJSONArray("categories")?.let { array ->
                categories = array.objects().mapNotNull { row ->
                    val id = row.optLong("id")
                    val name = row.text("name")
                    if (name.isBlank()) null else RadioFilter(id, name)
                }
            }
            module.optJSONArray("locations")?.let { array ->
                locations = array.objects().mapNotNull { row ->
                    val name = row.text("name")
                    if (name.isBlank()) null else RadioFilter(row.optLong("id"), name)
                }
            }
            val stations = module.optJSONArray("radios").objects().mapNotNull(::station)
            if (stations.isEmpty()) null else RadioModule(module.text("type"), module.text("name"), stations)
        }
        return RadioHome(data.text("location"), modules, categories, locations)
    }

    private fun station(row: JSONObject): RadioStation? {
        val id = row.optLong("id")
        val name = row.text("name")
        if (id <= 0 || name.isBlank()) return null
        val play = row.optJSONObject("playUrl")
        val stream = listOf("aac64", "ts64", "aac24", "ts24")
            .map { play?.text(it).orEmpty() }
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
        return RadioStation(
            id = id,
            name = name,
            cover = cover(row.text("coverLarge").ifBlank { row.text("coverSmall") }),
            programName = row.text("programName"),
            start = row.text("start"),
            end = row.text("end"),
            category = row.text("categoryName"),
            playCount = row.optLong("playCount").takeIf { it > 0 },
            streamUrl = if (stream.isBlank()) "" else cover(stream),
        )
    }

    fun albumDetail(json: JSONObject): AlbumDetail? {
        val data = json.optJSONObject("data") ?: return null
        val info = data.optJSONObject("mainInfo") ?: return null
        val id = data.optLong("albumId").takeIf { it > 0 } ?: info.optLong("id")
        val title = info.text("albumTitle")
        if (id <= 0 || title.isBlank()) return null
        val anchor = data.optJSONObject("anchorInfo")
        val tracks = data.optJSONObject("tracksInfo")
        return AlbumDetail(
            albumId = id,
            title = title,
            cover = cover(info.text("cover")),
            anchorId = anchor?.optLong("anchorId") ?: 0,
            anchorName = anchor?.text("anchorName").orEmpty(),
            anchorFans = anchor?.optLong("anchorFansCount")?.takeIf { it > 0 },
            playCount = info.optLong("playCount").takeIf { it > 0 },
            trackCount = tracks?.optInt("trackTotalCount")?.takeIf { it > 0 },
            paid = if (info.has("isPaid")) info.optBoolean("isPaid") else null,
            finished = if (info.has("isFinished")) info.optBoolean("isFinished") else null,
            summary = info.text("shortIntro").ifBlank { htmlText(info.text("richIntro")) },
            updateDate = info.text("updateDate"),
            // richIntro is cut off with "..."; detailRichIntro is the whole text the album page shows.
            intro = htmlText(info.text("detailRichIntro").ifBlank { info.text("richIntro") }).ifBlank { info.text("shortIntro") },
            tags = info.optJSONArray("tags")?.let { array -> (0 until array.length()).map { array.optString(it).trim() } }
                .orEmpty().filter { it.isNotBlank() && it != "null" }.distinct(),
        )
    }

    private val BLOCK_END = Regex("(?i)<br\\s*/?>|</(p|div|li|h[1-6]|blockquote)>")
    private val TAG = Regex("<[^>]*>")
    private val ENTITY = Regex("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);")
    private val NAMED = mapOf("nbsp" to " ", "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "#39" to "'")

    /** The album intro is editor HTML (styled paragraphs, links, images); keep only its text and line breaks. */
    fun htmlText(html: String): String {
        if (html.isBlank()) return ""
        val text = html.replace(BLOCK_END, "\n").replace(TAG, "").replace(ENTITY) { match ->
            val name = match.groupValues[1]
            NAMED[name] ?: when {
                name.startsWith("#x") || name.startsWith("#X") -> name.drop(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
                name.startsWith("#") -> name.drop(1).toIntOrNull()?.let { String(Character.toChars(it)) }
                else -> null
            } ?: match.value
        }
        return text.lines().map { it.replace('\u00A0', ' ').trim() }
            .fold(mutableListOf<String>()) { lines, line ->
                // Collapse runs of empty paragraphs into one blank line.
                if (line.isNotEmpty() || lines.lastOrNull()?.isNotEmpty() == true) lines.add(line)
                lines
            }
            .joinToString("\n").trim()
    }
}
