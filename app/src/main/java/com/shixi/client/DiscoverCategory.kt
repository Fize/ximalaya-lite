package com.shixi.client

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shixi.protocol.AlbumBrief
import com.shixi.protocol.CategoryPage
import com.shixi.protocol.CategoryTab
import com.shixi.protocol.CategoryTag
import com.shixi.protocol.FilterDimension
import com.shixi.protocol.TagFilter
import com.shixi.protocol.TagOption
import com.shixi.protocol.TagSearchParams
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun DiscoverChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        border = null,
        modifier = Modifier.heightIn(min = 36.dp),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = colors.surfaceContainer,
            labelColor = colors.onSurface,
            selectedContainerColor = colors.primaryContainer,
            selectedLabelColor = colors.primary,
        ),
    )
}

@Composable
fun AlbumListRow(album: AlbumBrief, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "查看专辑 ${album.title}", onClick = onClick)
            .heightIn(min = 88.dp)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CoverArtwork(album.cover, Modifier.size(64.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(album.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val meta = buildList {
                if (album.anchorName.isNotBlank()) add(album.anchorName)
                album.playCount?.let { add("${formatCount(it)}播放") }
                album.trackCount?.let { add("$it 集") }
            }.joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

// ---- category tab: the official 9.4.74 layout (tab row → tag wall → tag page) ----

/** A tag page target, encoded as a String so the per-tab back stack can save it. */
data class TagRoute(val categoryId: Int, val metaValueId: Long, val metaTitle: String, val title: String) {
    fun encode(): String = PREFIX + listOf(categoryId.toString(), metaValueId.toString(), metaTitle, title)
        .joinToString("|") { java.net.URLEncoder.encode(it, "UTF-8") }

    companion object {
        private const val PREFIX = "tag:"

        fun of(tag: CategoryTag, tab: CategoryTab) =
            TagRoute(tag.categoryId, tag.id, tag.metaTitle, if (tag.id == 0L) tab.title else tag.title)

        fun decode(value: String): TagRoute? {
            if (!value.startsWith(PREFIX)) return null
            val parts = value.removePrefix(PREFIX).split('|').map { java.net.URLDecoder.decode(it, "UTF-8") }
            if (parts.size != 4) return null
            val categoryId = parts[0].toIntOrNull() ?: return null
            val metaValueId = parts[1].toLongOrNull() ?: return null
            return TagRoute(categoryId, metaValueId, parts[2], parts[3])
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverCategory(repo: DiscoveryRepository, onTag: (TagRoute) -> Unit) {
    val scope = rememberCoroutineScope()
    var tabs by remember { mutableStateOf<List<CategoryTab>?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var generation by remember { mutableIntStateOf(0) }
    var selected by rememberSaveable { mutableIntStateOf(0) }

    fun load() {
        val token = ++generation
        loading = tabs == null
        error = ""
        scope.launch {
            try {
                val value = repo.categoryTabs()
                if (token == generation) tabs = value
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (token == generation) error = discoveryMessage(failure)
            } finally {
                if (token == generation) loading = false
            }
        }
    }

    LaunchedEffect(Unit) { if (tabs == null) load() }

    val current = tabs
    when {
        current == null && loading -> Box(Modifier.fillMaxSize()) { SkeletonRows(6) }
        current.isNullOrEmpty() -> EmptyBlock("分类加载失败", error.ifBlank { "请检查网络后重试" }, actionLabel = "重试") { load() }
        else -> Column(Modifier.fillMaxSize()) {
            val index = selected.coerceIn(0, current.lastIndex)
            PrimaryScrollableTabRow(
                selectedTabIndex = index,
                edgePadding = 0.dp,
                divider = {},
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                current.forEachIndexed { i, tab ->
                    Tab(
                        selected = i == index,
                        onClick = { selected = i },
                        text = { Text(tab.title, style = MaterialTheme.typography.labelLarge) },
                        selectedContentColor = MaterialTheme.colorScheme.primary,
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val tab = current[index]
            key(tab.id) { CategoryTagWall(repo, tab) { onTag(TagRoute.of(it, tab)) } }
        }
    }
}

@Composable
private fun CategoryTagWall(repo: DiscoveryRepository, tab: CategoryTab, onTag: (CategoryTag) -> Unit) {
    var tags by remember { mutableStateOf<List<CategoryTag>?>(null) }
    var error by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(attempt) {
        error = ""
        try {
            tags = repo.categoryTabTags(tab, refresh = attempt > 0)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = discoveryMessage(failure)
        }
    }

    val current = tags
    when {
        current == null && error.isBlank() -> Box(Modifier.fillMaxSize()) { SkeletonRows(6) }
        current == null -> EmptyBlock("标签加载失败", error, actionLabel = "重试") { attempt++ }
        current.isEmpty() -> EmptyBlock("该分类暂无标签", "换个分类看看", actionLabel = "重试") { attempt++ }
        else -> LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 96.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            gridItems(current, key = { it.id }) { tag -> TagCell(tag) { onTag(tag) } }
        }
    }
}

@Composable
private fun TagCell(tag: CategoryTag, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) {
        Column(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(tag.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (tag.subtitle.isNotBlank()) {
                Text(
                    tag.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Keeps a discover list page as it was while an album or the player covers it. The navigation entry
 * leaves composition then, so plain `remember` state — the loaded pages, filters and the scroll
 * position — would be rebuilt from page 1 on the way back. One instance lives per tab and is
 * cleared whenever a different category opens there.
 */
class DiscoverPageMemory {
    internal var tag: TagPageSnapshot? = null
    internal var category: CategoryPageSnapshot? = null

    fun clear() {
        tag = null
        category = null
    }
}

internal class TagPageSnapshot(
    val route: TagRoute,
    val params: TagSearchParams,
    val tag: TagFilter?,
    val sort: Int,
    val paid: Int,
    val finished: Int,
    val albums: List<AlbumBrief>,
    val nextPage: Int,
    val more: Boolean,
    val index: Int,
    val offset: Int,
)

internal class CategoryPageSnapshot(
    val code: String,
    val meta: CategoryPage,
    val albums: List<AlbumBrief>,
    val subCode: String?,
    val sort: Int,
    val metas: Map<Long, Long>,
    val nextPage: Int,
    val more: Boolean,
    val index: Int,
    val offset: Int,
)

// ---- tag page (official TagChannelContentFragmentV2 / ChannelCategoryMetadataFragmentV2) ----

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DiscoverTagPage(
    repo: DiscoveryRepository,
    route: TagRoute,
    onAlbum: (AlbumBrief) -> Unit,
    onBack: () -> Unit,
    memory: DiscoverPageMemory = remember { DiscoverPageMemory() },
) {
    val scope = rememberCoroutineScope()
    val restored = remember(route) { memory.tag?.takeIf { it.route == route } }
    val listState = rememberLazyListState(restored?.index ?: 0, restored?.offset ?: 0)
    var params by remember(route) { mutableStateOf(restored?.params) }
    var tag by remember(route) { mutableStateOf(restored?.tag) }
    var sort by remember(route) { mutableIntStateOf(restored?.sort ?: 0) }
    var paid by remember(route) { mutableIntStateOf(restored?.paid ?: 0) }
    var finished by remember(route) { mutableIntStateOf(restored?.finished ?: 0) }
    var albums by remember(route) { mutableStateOf(restored?.albums ?: emptyList()) }
    var nextPage by remember(route) { mutableIntStateOf(restored?.nextPage ?: 1) }
    var more by remember(route) { mutableStateOf(restored?.more ?: false) }
    var loading by remember(route) { mutableStateOf(restored == null) }
    var appending by remember(route) { mutableStateOf(false) }
    var error by remember(route) { mutableStateOf("") }
    var showFilter by remember { mutableStateOf(false) }
    var generation by remember(route) { mutableIntStateOf(0) }
    var paramsAttempt by remember(route) { mutableIntStateOf(0) }

    fun apply(reset: Boolean) {
        val token = ++generation
        val page = if (reset) 1 else nextPage
        error = ""
        if (reset) loading = true else appending = true
        scope.launch {
            try {
                val result = repo.tagAlbums(route.categoryId, tag, sort, paid, finished, page)
                if (token != generation) return@launch
                val before = albums.size
                albums = if (reset) result.albums else (albums + result.albums).distinctBy { it.albumId }
                nextPage = page + 1
                // Stop when the server keeps returning the same rows instead of looping forever.
                more = result.hasMore && albums.size > (if (reset) 0 else before)
                loading = false
                appending = false
                // Only scroll a list that exists: with no rows the LazyColumn is never composed and
                // scrollToItem would wait forever for its first layout.
                if (reset && albums.isNotEmpty()) listState.scrollToItem(0)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (token == generation) error = discoveryMessage(failure)
            } finally {
                if (token == generation) {
                    loading = false
                    appending = false
                }
            }
        }
    }

    DisposableEffect(route) {
        onDispose {
            val value = params
            memory.tag = if (value != null && albums.isNotEmpty()) {
                TagPageSnapshot(route, value, tag, sort, paid, finished, albums, nextPage, more,
                    listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
            } else null
        }
    }

    LaunchedEffect(route, paramsAttempt) {
        // Coming back from an album: the page is already as the user left it.
        if (paramsAttempt == 0 && restored != null) return@LaunchedEffect
        error = ""
        loading = true
        try {
            val value = repo.tagSearchParams(route.categoryId, route.metaValueId, route.metaTitle)
            params = value
            // The official page opens with the tapped tag selected; 「全部」 (id 0) selects none.
            tag = value.tags.firstOrNull { route.metaValueId > 0 && it.refId == route.metaValueId }
            sort = value.sorts.firstOrNull()?.value ?: 0
            paid = value.paid.firstOrNull()?.value ?: 0
            finished = value.finished.firstOrNull()?.value ?: 0
            apply(true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = discoveryMessage(failure)
            loading = false
        }
    }

    LaunchedEffect(listState, albums.size, more, appending, loading) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last ->
                if (more && error.isBlank() && !appending && !loading && albums.isNotEmpty() && last >= albums.size - 3) apply(false)
            }
    }

    val current = params
    val filtered = current != null &&
        (paid != (current.paid.firstOrNull()?.value ?: 0) || finished != (current.finished.firstOrNull()?.value ?: 0))

    Column(Modifier.fillMaxSize()) {
        SubpageBar(route.title.ifBlank { "分类" }, onBack) {
            val canFilter = current != null && (current.paid.size > 1 || current.finished.size > 1)
            TextButton(onClick = { showFilter = true }, enabled = canFilter) { Text(if (filtered) "筛选 ·" else "筛选") }
        }

        if (current != null && current.tags.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 4.dp)) {
                item(key = "all") { DiscoverChip("全部", tag == null) { if (tag != null) { tag = null; apply(true) } } }
                items(current.tags, key = { "${it.metaId}-${it.refId}" }) { filter ->
                    DiscoverChip(filter.label, tag == filter) {
                        if (tag != filter) { tag = filter; apply(true) }
                    }
                }
            }
        }

        if (current != null && current.sorts.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                current.sorts.forEach { option ->
                    TextButton(onClick = { if (sort != option.value) { sort = option.value; apply(true) } }) {
                        Text(
                            option.label,
                            color = if (sort == option.value) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        when {
            loading && albums.isEmpty() -> SkeletonRows(5)
            current == null -> EmptyBlock("分类加载失败", error.ifBlank { "请检查网络后重试" }, actionLabel = "重试") { paramsAttempt++ }
            albums.isEmpty() && error.isNotBlank() -> EmptyBlock("加载失败", error, actionLabel = "重试") { apply(true) }
            albums.isEmpty() -> EmptyBlock("暂无符合条件的专辑", "换个标签或筛选条件看看", actionLabel = "重试") { apply(true) }
            else -> LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (error.isNotBlank()) item { DiscoverErrorBanner(error) { apply(true) } }
                items(albums, key = { it.albumId }) { album -> AlbumListRow(album) { onAlbum(album) } }
                item(key = "footer") {
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                        when {
                            appending -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            error.isNotBlank() && more -> TextButton(onClick = { apply(false) }) { Text("加载失败，点击重试") }
                            !more -> Text("已显示全部内容", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    if (showFilter && current != null) {
        var pickPaid by remember { mutableIntStateOf(paid) }
        var pickFinished by remember { mutableIntStateOf(finished) }
        ModalBottomSheet(onDismissRequest = { showFilter = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
                Text("筛选", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                TagOptionGroup("付费", current.paid, pickPaid) { pickPaid = it }
                TagOptionGroup("状态", current.finished, pickFinished) { pickFinished = it }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(
                        onClick = {
                            pickPaid = current.paid.firstOrNull()?.value ?: 0
                            pickFinished = current.finished.firstOrNull()?.value ?: 0
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("重置") }
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = {
                            showFilter = false
                            if (pickPaid != paid || pickFinished != finished) {
                                paid = pickPaid
                                finished = pickFinished
                                apply(true)
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("应用") }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagOptionGroup(title: String, options: List<TagOption>, selected: Int, onPick: (Int) -> Unit) {
    if (options.size < 2) return
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            options.forEach { option -> DiscoverChip(option.label, selected == option.value) { onPick(option.value) } }
        }
    }
}

// ---- category result page ----

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverCategoryPage(
    repo: DiscoveryRepository,
    code: String,
    onAlbum: (AlbumBrief) -> Unit,
    onBack: () -> Unit,
    memory: DiscoverPageMemory = remember { DiscoverPageMemory() },
) {
    val scope = rememberCoroutineScope()
    val restored = remember(code) { memory.category?.takeIf { it.code == code } }
    val listState = rememberLazyListState(restored?.index ?: 0, restored?.offset ?: 0)
    var meta by remember(code) { mutableStateOf(restored?.meta) }
    var albums by remember(code) { mutableStateOf(restored?.albums ?: emptyList()) }
    var subCode by remember(code) { mutableStateOf(restored?.subCode) }
    var sort by remember(code) { mutableIntStateOf(restored?.sort ?: 0) }
    var metas by remember(code) { mutableStateOf(restored?.metas ?: emptyMap()) }
    var nextPage by remember(code) { mutableIntStateOf(restored?.nextPage ?: 2) }
    var more by remember(code) { mutableStateOf(restored?.more ?: false) }
    var loading by remember(code) { mutableStateOf(restored == null) }
    var appending by remember(code) { mutableStateOf(false) }
    var error by remember(code) { mutableStateOf("") }
    var showFilter by remember { mutableStateOf(false) }
    var generation by remember(code) { mutableIntStateOf(0) }

    fun apply(reset: Boolean) {
        val token = ++generation
        val page = if (reset) 1 else nextPage
        error = ""
        if (reset) {
            loading = albums.isEmpty()
        } else {
            appending = true
        }
        scope.launch {
            try {
                val rows = repo.categoryAlbums(code, subCode, sort, metas.toList(), page)
                if (token != generation) return@launch
                val before = albums.size
                albums = if (reset) rows else (albums + rows).distinctBy { it.albumId }
                nextPage = page + 1
                // Stop when the server keeps returning the same rows instead of looping forever.
                more = rows.size >= 20 && (reset || albums.size > before)
                // With no rows the LazyColumn is never composed, and scrollToItem suspends until
                // the list's first layout — forever — so `finally` never clears the skeleton.
                if (reset && rows.isNotEmpty()) listState.scrollToItem(0)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (token == generation) error = discoveryMessage(failure)
            } finally {
                if (token == generation) {
                    loading = false
                    appending = false
                }
            }
        }
    }

    var metaAttempt by remember(code) { mutableIntStateOf(0) }
    DisposableEffect(code) {
        onDispose {
            val value = meta
            memory.category = if (value != null && albums.isNotEmpty()) {
                CategoryPageSnapshot(code, value, albums, subCode, sort, metas, nextPage, more,
                    listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
            } else null
        }
    }

    LaunchedEffect(code, metaAttempt) {
        if (metaAttempt == 0 && restored != null) return@LaunchedEffect
        try {
            val page = repo.categoryPage(code)
            meta = page
            if (page.albums.isNotEmpty()) {
                // queryCategoryPage returns 30 rows; the paged endpoint uses 20/page.
                // Showing the first 20 keeps page 2 (items 21-40) contiguous.
                albums = page.albums.take(20)
                nextPage = 2
                more = page.albums.size > 20
            }
            loading = false
            if (page.albums.isEmpty()) apply(true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = discoveryMessage(failure)
            loading = false
        }
    }

    LaunchedEffect(listState, albums.size, more, appending, loading) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last ->
                if (more && error.isBlank() && !appending && !loading && albums.isNotEmpty() && last >= albums.size - 4) apply(false)
            }
    }

    Column(Modifier.fillMaxSize()) {
        SubpageBar(meta?.title?.takeIf { it.isNotBlank() } ?: "分类", onBack) {
            TextButton(onClick = { showFilter = true }, enabled = meta != null) { Text("筛选") }
        }

        val subCategories = meta?.subCategories.orEmpty()
        if (subCategories.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 4.dp)) {
                item(key = "all") { DiscoverChip("全部", subCode == null) { if (subCode != null) { subCode = null; apply(true) } } }
                items(subCategories, key = { it.code }) { sub ->
                    DiscoverChip(sub.title, subCode == sub.code) {
                        if (subCode != sub.code) { subCode = sub.code; apply(true) }
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "综合", 1 to "最近更新", 2 to "最多播放").forEach { (value, label) ->
                TextButton(onClick = { if (sort != value) { sort = value; apply(true) } }) {
                    Text(
                        label,
                        color = if (sort == value) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (metas.isNotEmpty()) {
                TextButton(onClick = { metas = emptyMap(); apply(true) }) { Text("清除筛选") }
            }
        }

        when {
            loading && albums.isEmpty() -> SkeletonRows(5)
            albums.isEmpty() -> EmptyBlock("该分类暂无专辑", "换个分类或筛选条件看看", actionLabel = "重试") { metaAttempt++; apply(true) }
            else -> LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (error.isNotBlank()) item { DiscoverErrorBanner(error) { apply(true) } }
                items(albums, key = { it.albumId }) { album -> AlbumListRow(album) { onAlbum(album) } }
                item(key = "footer") {
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                        when {
                            appending -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            !more && albums.isNotEmpty() -> Text("已显示全部内容", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            error.isNotBlank() -> TextButton(onClick = { apply(false) }) { Text("加载失败，点击重试") }
                        }
                    }
                }
            }
        }
    }

    if (showFilter) {
        val dimensions = meta?.filters.orEmpty()
        val pick = remember(metas, dimensions) {
            mutableStateMapOf<Long, Long>().apply { metas.forEach { (key, value) -> put(key, value) } }
        }
        ModalBottomSheet(onDismissRequest = { showFilter = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().fillMaxHeight(0.85f).padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
                Text("筛选", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    dimensions.forEach { dimension -> FilterGroup(dimension, pick) }
                    Spacer(Modifier.height(16.dp))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = { pick.clear() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("重置") }
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = {
                            metas = pick.toMap()
                            showFilter = false
                            apply(true)
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("应用") }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterGroup(dimension: FilterDimension, pick: MutableMap<Long, Long>) {
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Text(dimension.title, style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            dimension.values.forEach { value ->
                val selected = pick[dimension.id] == value.id
                DiscoverChip(value.title, selected) {
                    if (selected) pick.remove(dimension.id) else pick[dimension.id] = value.id
                }
            }
        }
    }
}
