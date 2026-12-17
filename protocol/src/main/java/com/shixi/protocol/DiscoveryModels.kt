package com.shixi.protocol

/**
 * Discovery models mirror the verified public endpoints documented in
 * docs/design/discover-redesign/api-spec.md. Fields stay nullable when the
 * server value or its meaning has not been verified; callers must not invent
 * defaults. Nothing here carries credentials.
 */

data class AlbumBrief(
    val albumId: Long,
    val title: String,
    val cover: String = "",
    val anchorId: Long = 0L,
    val anchorName: String = "",
    val playCount: Long? = null,
    val trackCount: Int? = null,
    val paid: Boolean? = null,
    val vipFree: Boolean? = null,
    /** Only set when the endpoint's flag meaning is verified (category albumFinishTag == 2). */
    val finished: Boolean? = null,
    val subtitle: String = "",
) {
    val valid: Boolean get() = albumId > 0 && title.isNotBlank()
}

data class RecommendSection(
    val title: String,
    val categoryId: Int,
    val categoryCode: String,
    val albums: List<AlbumBrief>,
    val hotWords: List<String> = emptyList(),
    val rankTitle: String = "",
)

data class RecommendFeed(
    val guessYouLike: List<AlbumBrief> = emptyList(),
    val sections: List<RecommendSection> = emptyList(),
)

/** Fallback feed parsed from the mobile discovery API (anonymous responses). */
data class MobileRecommend(
    val albums: List<AlbumBrief> = emptyList(),
    val categorySections: List<RecommendSection> = emptyList(),
)

data class CategoryNode(val id: Int, val title: String, val code: String)

data class CategoryGroup(val title: String, val categories: List<CategoryNode>)

data class SubCategory(val id: Long, val code: String, val title: String)

data class FilterValue(val id: Long, val title: String)

data class FilterDimension(val id: Long, val title: String, val values: List<FilterValue>)

data class CategoryPage(
    val categoryId: Int,
    val title: String,
    val subCategories: List<SubCategory> = emptyList(),
    val filters: List<FilterDimension> = emptyList(),
    val albums: List<AlbumBrief> = emptyList(),
    val total: Int = 0,
    val page: Int = 1,
)

// ---- official 9.4.74 category tabs (CategoryListV2Fragment) ----

/**
 * A top-level category tab. [extraInfo] is the server's raw `extraInfo` object, echoed
 * back verbatim when loading the tab's tag wall; [tags] is pre-filled only for the tab
 * the server inlines (the first one).
 */
data class CategoryTab(
    val id: Int,
    val title: String,
    val refId: Long,
    val extraInfo: String,
    val tags: List<CategoryTag> = emptyList(),
)

/** One cell of a tab's tag wall; [metaTitle] comes from its `msg_type=445` landing page. */
data class CategoryTag(
    val id: Long,
    val categoryId: Int,
    val title: String,
    val subtitle: String = "",
    val metaTitle: String = "",
)

/** A selectable tag on the tag page; [path] is the server's `title`, sent back as-is when searching. */
data class TagFilter(val metaId: Long, val refId: Long, val label: String, val path: String)

data class TagOption(val label: String, val value: Int)

data class TagSearchParams(
    val tags: List<TagFilter> = emptyList(),
    val sorts: List<TagOption> = emptyList(),
    val paid: List<TagOption> = emptyList(),
    val finished: List<TagOption> = emptyList(),
)

data class TagAlbumPage(val albums: List<AlbumBrief>, val hasMore: Boolean)

data class RankGroup(val code: String, val title: String)

data class RankCategory(val title: String, val code: String, val rankId: Long)

data class RankEntry(
    val position: Int,
    val album: AlbumBrief? = null,
    val anchor: AnchorBrief? = null,
)

data class RankPage(
    val clusterCode: String,
    val categoryCode: String,
    val title: String,
    val entries: List<RankEntry> = emptyList(),
)

data class AnchorBrief(
    val uid: Long,
    val name: String,
    val avatar: String = "",
    val fans: Long? = null,
    val albumCount: Int? = null,
    val trackCount: Long? = null,
    val verified: Boolean = false,
    val bio: String = "",
) {
    val valid: Boolean get() = uid > 0 && name.isNotBlank()
}

data class AnchorProfile(
    val uid: Long,
    val name: String,
    val avatar: String = "",
    val background: String = "",
    val bio: String = "",
    val fans: Long? = null,
    val albumCount: Int? = null,
    val tracks: Long? = null,
)

data class AnchorAlbums(val total: Int, val albums: List<AlbumBrief>)

data class AlbumDetail(
    val albumId: Long,
    val title: String,
    val cover: String = "",
    val anchorId: Long = 0L,
    val anchorName: String = "",
    val anchorFans: Long? = null,
    val playCount: Long? = null,
    val trackCount: Int? = null,
    val paid: Boolean? = null,
    val finished: Boolean? = null,
    val summary: String = "",
    val updateDate: String = "",
    /** The full introduction as plain text (paragraphs kept); `summary` is the server's truncated one-liner. */
    val intro: String = "",
    val tags: List<String> = emptyList(),
)

data class RadioStation(
    val id: Long,
    val name: String,
    val cover: String = "",
    val programName: String = "",
    val start: String = "",
    val end: String = "",
    val category: String = "",
    val playCount: Long? = null,
    /** Verified HLS address from the home page (`playUrl.aac64`), already https-upgraded. */
    val streamUrl: String = "",
)

data class RadioModule(val type: String, val title: String, val stations: List<RadioStation>)

data class RadioFilter(val id: Long, val name: String)

data class RadioHome(
    val location: String = "",
    val modules: List<RadioModule> = emptyList(),
    val categories: List<RadioFilter> = emptyList(),
    val locations: List<RadioFilter> = emptyList(),
)

class DiscoveryException(message: String, cause: Throwable? = null) : java.io.IOException(message, cause)
