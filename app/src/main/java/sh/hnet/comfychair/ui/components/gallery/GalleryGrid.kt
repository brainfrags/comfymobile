package sh.hnet.comfychair.ui.components.gallery

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.hnet.comfychair.R
import sh.hnet.comfychair.cache.ActiveView
import sh.hnet.comfychair.cache.MediaCache
import sh.hnet.comfychair.gallery.GalleryItem
import sh.hnet.comfychair.ui.components.GalleryThumbnailCache
import sh.hnet.comfychair.ui.components.rememberGalleryThumbnail
import sh.hnet.comfychair.ui.components.shared.NoOverscrollContainer
import sh.hnet.comfychair.viewmodel.GallerySection
import sh.hnet.comfychair.viewmodel.GalleryUiState
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems

/**
 * The gallery's items, grouped by day, in the chosen view mode, with pull to refresh.
 * Taps, long presses and drag-to-select are handled at grid level (see [gallerySelectGestures]);
 * in move mode an image is held and dragged to its new place (see [GalleryReorderState]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryGrid(
    uiState: GalleryUiState,
    isOfflineMode: Boolean,
    onOpen: (key: String) -> Unit,
    onToggleSelection: (GalleryItem) -> Unit,
    onSelectionChange: (Set<String>) -> Unit,
    /** Put an image right after / before another one; returns false if nothing changed */
    onMoveItem: (key: String, anchorKey: String, after: Boolean) -> Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    val viewMode = uiState.viewMode
    val isMasonry = !viewMode.square && viewMode.columns > 1
    val lazyGridState = rememberLazyGridState()
    val staggeredState = rememberLazyStaggeredGridState()
    val gridState = remember(isMasonry) { GalleryGridState(isMasonry, lazyGridState, staggeredState) }
    val columns = viewMode.columns
    val spacing = if (columns >= 3) 4.dp else 8.dp

    val spacingPx = with(LocalDensity.current) { spacing.roundToPx() }
    val reorder = remember(gridState, spacingPx) {
        GalleryReorderState(cells = { gridState.cells(spacingPx) }, keepScroll = gridState::keepScrollPosition)
    }
    val dragSelectState = remember { DragSelectState() }
    val haptics = LocalHapticFeedback.current
    val edgeThreshold = with(LocalDensity.current) { 64.dp.toPx() }
    val items by rememberUpdatedState(uiState.items)
    val selection by rememberUpdatedState(uiState.selectedItems)
    val isSelectionMode by rememberUpdatedState(uiState.isSelectionMode)
    val open by rememberUpdatedState(onOpen)
    val toggleSelection by rememberUpdatedState(onToggleSelection)
    val changeSelection by rememberUpdatedState(onSelectionChange)
    val moveItem by rememberUpdatedState(onMoveItem)

    // Remembered so the gesture coroutine is not restarted on every recomposition
    val selectGestures = remember(gridState, spacingPx) {
        Modifier.gallerySelectGestures(
            state = dragSelectState,
            haptics = haptics,
            edgeThreshold = edgeThreshold,
            keyAt = { pos -> gridState.keyAt(pos, spacingPx) },
            keys = { items.map { it.key } },
            selection = { selection },
            isSelectionMode = { isSelectionMode },
            onTap = { key ->
                val item = items.firstOrNull { it.key == key }
                if (item != null) {
                    when {
                        isSelectionMode -> toggleSelection(item)
                        else -> open(key)
                    }
                }
            },
            onSelectionChange = { changeSelection(it) }
        )
    }

    // Auto-scroll while drag-selecting near the top/bottom edge
    LaunchedEffect(dragSelectState.autoScrollSpeed) {
        val speed = dragSelectState.autoScrollSpeed
        if (speed != 0f) {
            while (true) {
                gridState.scrollBy(speed * 0.3f)
                dragSelectState.onAutoScrolled()
                delay(16)
            }
        }
    }

    // Start at the top when switching album, view mode or sort order
    LaunchedEffect(uiState.section, uiState.selectedAlbumId, viewMode, uiState.sortOrder) {
        gridState.scrollToTop()
    }

    GalleryPrefetch(uiState.items, gridState, columns)

    // Items split into days (one group without a header when sorted by name/type, and in the
    // trash: it is ordered by when items were deleted, not by date)
    val dateGroups = remember(uiState.items, uiState.sortOrder, uiState.section) {
        groupByDay(uiState.items, byDate = uiState.sortOrder.byDate && uiState.section != GallerySection.TRASH)
    }
    LaunchedEffect(dateGroups) { reorder.onItemsChanged() }
    // While an image is being moved: the order it would get
    val shownGroups = reorder.groups ?: dateGroups
    val currentGroups by rememberUpdatedState(shownGroups)

    val scope = rememberCoroutineScope()
    val reorderGestures = remember(reorder) {
        Modifier.galleryReorderGestures(
            onLift = { pos ->
                val key = gridState.keyAt(pos, spacingPx)
                val lifted = key != null && reorder.lift(key, pos, currentGroups)
                if (lifted) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                lifted
            },
            onDrag = { pos, height ->
                reorder.autoScrollSpeed = edgeScrollSpeed(pos.y, height, edgeThreshold)
                if (reorder.dragTo(pos)) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            },
            onDrop = { scope.launch { reorder.drop { key, anchorKey, after -> moveItem(key, anchorKey, after) } } },
            onCancel = { reorder.cancel() }
        )
    }
    // Scroll while an image is held near the top/bottom edge
    LaunchedEffect(reorder, reorder.autoScrollSpeed) {
        val speed = reorder.autoScrollSpeed
        while (speed != 0f) {
            gridState.scrollBy(speed * 0.3f)
            reorder.onAutoScrolled()
            delay(16)
        }
    }
    val gestures = if (uiState.isMoveMode) reorderGestures else selectGestures

    val showPlaceholder = uiState.items.isEmpty()
    val emptyMessage = when {
        uiState.section == GallerySection.TRASH -> R.string.msg_trash_empty
        uiState.selectedAlbum != null -> R.string.msg_album_empty
        else -> R.string.msg_gallery_empty
    }

    // One grid cell; [placement] animates moves
    @Composable
    fun Cell(item: GalleryItem, placement: Modifier) {
        GalleryItemCard(
            item = item,
            isSelected = item.key in uiState.selectedItems,
            isOfflineMode = isOfflineMode,
            square = viewMode.square,
            compact = columns >= 4,
            // The lifted image is drawn above the grid; its place shows where it lands
            modifier = if (item.key == reorder.item?.key) placement.alpha(0.2f) else placement
        )
    }

    @Composable
    fun Header(group: DateGroup) {
        // No selecting in move mode
        DateGroupHeader(group, uiState.selectedItems, onSelectionChange.takeUnless { uiState.isMoveMode })
    }

    PullToRefreshBox(
        isRefreshing = uiState.isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize()
    ) {
        // Always use a lazy grid for consistent nested scroll behavior with pull-to-refresh
        NoOverscrollContainer(modifier = Modifier.fillMaxSize()) {
            if (isMasonry) {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(columns),
                    state = staggeredState,
                    contentPadding = PaddingValues(spacing),
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                    verticalItemSpacing = spacing,
                    modifier = Modifier.fillMaxSize().then(gestures)
                ) {
                    if (showPlaceholder) {
                        item(span = StaggeredGridItemSpan.FullLine) { GalleryPlaceholder(uiState.isLoading, emptyMessage) }
                    } else {
                        shownGroups.forEach { group ->
                            item(key = group.key, span = StaggeredGridItemSpan.FullLine) { Header(group) }
                            staggeredItems(group.items, key = { it.key }) { item -> Cell(item, Modifier.animateItem()) }
                        }
                    }
                }
            } else {
                // Regular grid for the square/single modes (stable layout)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = lazyGridState,
                    contentPadding = PaddingValues(spacing),
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                    verticalArrangement = Arrangement.spacedBy(spacing),
                    modifier = Modifier.fillMaxSize().then(gestures)
                ) {
                    if (showPlaceholder) {
                        item(span = { GridItemSpan(maxLineSpan) }) { GalleryPlaceholder(uiState.isLoading, emptyMessage) }
                    } else {
                        shownGroups.forEach { group ->
                            item(key = group.key, span = { GridItemSpan(maxLineSpan) }) { Header(group) }
                            gridItems(group.items, key = { it.key }) { item -> Cell(item, Modifier.animateItem()) }
                        }
                    }
                }
            }
            reorder.item?.let { LiftedImage(it, reorder, isOfflineMode, viewMode.square, compact = columns >= 4) }
        }
    }
}

/** The image being moved, above the grid: it follows the finger, then glides into its place. */
@Composable
private fun LiftedImage(
    item: GalleryItem,
    reorder: GalleryReorderState,
    isOfflineMode: Boolean,
    square: Boolean,
    compact: Boolean
) {
    var lifted by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { lifted = true }
    val lift by animateFloatAsState(if (lifted && reorder.isDragging) 1f else 0f, label = "lift")
    val shape = MaterialTheme.shapes.medium
    GalleryItemCard(
        item = item,
        isSelected = false,
        isOfflineMode = isOfflineMode,
        square = square,
        compact = compact,
        modifier = Modifier
            .width(with(LocalDensity.current) { reorder.width.toDp() })
            .graphicsLayer {
                translationX = reorder.topLeft.x
                translationY = reorder.topLeft.y
                scaleX = 1f + 0.08f * lift
                scaleY = scaleX
                shadowElevation = 16.dp.toPx() * lift
                this.shape = shape
            }
    )
}

/**
 * The grid in use: a regular grid for the square/single modes, a staggered one for masonry.
 */
@Stable
private class GalleryGridState(
    val masonry: Boolean,
    val grid: LazyGridState,
    val staggered: LazyStaggeredGridState
) {
    val firstVisibleIndex: Int
        get() = if (masonry) staggered.firstVisibleItemIndex else grid.firstVisibleItemIndex

    val visibleCount: Int
        get() = if (masonry) staggered.layoutInfo.visibleItemsInfo.size else grid.layoutInfo.visibleItemsInfo.size

    /**
     * The visible cells where they are laid out (not where an animation has them right now).
     * The grids report positions without their content [padding] (px).
     */
    fun cells(padding: Int): List<GridCell> {
        fun cell(key: Any, offset: IntOffset, size: IntSize): GridCell? {
            if (key !is String) return null
            val topLeft = Offset((offset.x + padding).toFloat(), (offset.y + padding).toFloat())
            return GridCell(key, key.startsWith(HEADER_PREFIX), Rect(topLeft, Size(size.width.toFloat(), size.height.toFloat())))
        }
        return if (masonry) staggered.layoutInfo.visibleItemsInfo.mapNotNull { cell(it.key, it.offset, it.size) }
        else grid.layoutInfo.visibleItemsInfo.mapNotNull { cell(it.key, it.offset, it.size) }
    }

    /** The key of the image at [pos], or null */
    fun keyAt(pos: Offset, padding: Int): String? =
        cells(padding).firstOrNull { !it.isHeader && it.rect.contains(pos) }?.key

    suspend fun scrollBy(pixels: Float) {
        if (masonry) staggered.scrollBy(pixels) else grid.scrollBy(pixels)
    }

    suspend fun scrollToTop() {
        if (masonry) staggered.scrollToItem(0) else grid.scrollToItem(0)
    }

    /** Stay where we are when the first visible item moves (otherwise the grid follows it). */
    fun keepScrollPosition() {
        if (masonry) staggered.requestScrollToItem(staggered.firstVisibleItemIndex, staggered.firstVisibleItemScrollOffset)
        else grid.requestScrollToItem(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
    }
}

/**
 * Keep thumbnails around the visible items loaded: cache priorities follow the scroll
 * position, and the first screen is prefetched when the items change.
 */
@Composable
private fun GalleryPrefetch(items: List<GalleryItem>, gridState: GalleryGridState, columns: Int) {
    val firstVisibleIndex = gridState.firstVisibleIndex
    val visibleCount = gridState.visibleCount
    val prefetchItems = remember(items) { items.map { it.toPrefetchItem() } }

    // Only update when Gallery is the active view (not when MediaViewer is animating closed)
    LaunchedEffect(firstVisibleIndex, visibleCount) {
        if (prefetchItems.isNotEmpty() && MediaCache.isActiveView(ActiveView.GALLERY)) {
            // Debounce scroll updates to avoid excessive calls during fast scrolling
            delay(100)
            MediaCache.updateGalleryPosition(
                firstVisibleIndex = firstVisibleIndex,
                visibleItemCount = visibleCount,
                allItems = prefetchItems,
                columnsInGrid = columns
            )
        }
    }

    // Prefetch when items become available or change (e.g., after manual refresh)
    val itemsKey = remember(items) { if (items.isEmpty()) "" else "${items.size}_${items.first().promptId}" }
    LaunchedEffect(itemsKey) {
        if (items.isNotEmpty()) {
            // From the current scroll position instead of always starting from 0
            val start = firstVisibleIndex.coerceIn(0, items.size)
            val end = (start + 24).coerceAtMost(items.size)
            MediaCache.initialPrefetch(prefetchItems.subList(start, end))
        }
    }
}

private fun GalleryItem.toPrefetchItem() = MediaCache.PrefetchItem(
    key = toCacheKey(),
    isVideo = isVideo,
    subfolder = subfolder,
    type = type
)

/** Spinner while loading, else the empty message; spans the whole grid width. */
@Composable
private fun GalleryPlaceholder(isLoading: Boolean, emptyMessage: Int) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f),
        contentAlignment = Alignment.Center
    ) {
        if (isLoading) {
            CircularProgressIndicator()
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Default.Image,
                    contentDescription = null,
                    modifier = Modifier.size(64.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                )
                Text(
                    text = stringResource(emptyMessage),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * Items generated on the same day. [day] = epoch day, or null for no header.
 * [key] = unique grid key of the header (a day can come back if the items are not in date order).
 */
internal class DateGroup(val day: Long?, val items: List<GalleryItem>, val key: String = "$HEADER_PREFIX$day")

private const val HEADER_PREFIX = "header_"
internal const val UNKNOWN_DAY = Long.MIN_VALUE

/** Split [items] (already sorted) into runs of the same local day. */
private fun groupByDay(items: List<GalleryItem>, byDate: Boolean): List<DateGroup> {
    if (!byDate || items.isEmpty()) return listOf(DateGroup(null, items))
    val zone = java.time.ZoneId.systemDefault()
    val groups = mutableListOf<DateGroup>()
    var currentDay: Long? = null
    var current = mutableListOf<GalleryItem>()
    for (item in items) {
        val day = if (item.timestamp > 0) {
            java.time.Instant.ofEpochMilli(item.timestamp).atZone(zone).toLocalDate().toEpochDay()
        } else UNKNOWN_DAY
        if (day != currentDay && current.isNotEmpty()) {
            groups += DateGroup(currentDay, current)
            current = mutableListOf()
        }
        currentDay = day
        current += item
    }
    groups += DateGroup(currentDay, current)
    // Grid keys must be unique, or the grid crashes
    val seen = HashMap<Long?, Int>()
    return groups.map { g ->
        val n = (seen[g.day] ?: 0) + 1
        seen[g.day] = n
        if (n == 1) g else DateGroup(g.day, g.items, "$HEADER_PREFIX${g.day}_$n")
    }
}

/**
 * Day header ("Today", "Yesterday", or the date) with a select-all / deselect button
 * for that day's items. Nothing is shown for a group without a day.
 */
@Composable
private fun DateGroupHeader(
    group: DateGroup,
    selected: Set<String>,
    /** null = no select-all button */
    onSelectionChange: ((Set<String>) -> Unit)?
) {
    val day = group.day ?: return
    val label = when (day) {
        UNKNOWN_DAY -> stringResource(R.string.gallery_date_unknown)
        else -> {
            val date = java.time.LocalDate.ofEpochDay(day)
            val today = java.time.LocalDate.now()
            when (date) {
                today -> stringResource(R.string.gallery_date_today)
                today.minusDays(1) -> stringResource(R.string.gallery_date_yesterday)
                else -> {
                    val locale = java.util.Locale.getDefault()
                    val skeleton = if (date.year == today.year) "MMMdEEE" else "yMMMdEEE"
                    val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton)
                    date.format(java.time.format.DateTimeFormatter.ofPattern(pattern, locale))
                }
            }
        }
    }
    val keys = group.items.map { it.key }
    val allSelected = keys.isNotEmpty() && keys.all { it in selected }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f)
        )
        if (onSelectionChange != null) {
            SelectDayChip(allSelected) {
                onSelectionChange(if (allSelected) selected - keys.toSet() else selected + keys)
            }
        } else {
            // Same height as the chip, so the grid doesn't shift
            Spacer(Modifier.height(SELECT_CHIP_HEIGHT))
        }
    }
}

private val SELECT_CHIP_HEIGHT = 32.dp

/**
 * Select / deselect a day's items: a pill with a round check, filled once the whole day
 * is selected (like the checks on the thumbnails).
 */
@Composable
private fun SelectDayChip(allSelected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val background by animateColorAsState(if (allSelected) colors.primary else colors.surfaceContainerHigh, label = "chipBg")
    val content by animateColorAsState(if (allSelected) colors.onPrimary else colors.onSurfaceVariant, label = "chipFg")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .height(SELECT_CHIP_HEIGHT)
            .clip(CircleShape)
            .background(background)
            .clickable(onClick = onClick)
            .padding(start = 8.dp, end = 12.dp)
    ) {
        Icon(
            if (allSelected) Icons.Default.CheckCircle else Icons.Outlined.Circle,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            stringResource(if (allSelected) R.string.gallery_deselect_all else R.string.gallery_select_all),
            style = MaterialTheme.typography.labelLarge,
            color = content
        )
    }
}

/**
 * Gallery item card with lazy bitmap loading.
 * Bitmaps are loaded from MediaCache on-demand.
 */
@Composable
private fun GalleryItemCard(
    item: GalleryItem,
    isSelected: Boolean,
    isOfflineMode: Boolean,
    square: Boolean,
    /** Small cells: smaller badges */
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val (bitmap, isLoading) = rememberGalleryThumbnail(item, context)

    // Square crop, or the media's original aspect ratio (remembered once known)
    val aspect = if (square) 1f else (
        bitmap?.let { if (it.height > 0) it.width.toFloat() / it.height else null }
            ?: GalleryThumbnailCache.aspectRatio(item.key)
            ?: 1f
        ).coerceIn(0.3f, 3f)

    Card(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(aspect)
            .then(
                if (isSelected) {
                    Modifier.border(
                        width = 3.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = MaterialTheme.shapes.medium
                    )
                } else {
                    Modifier
                }
            )
            .clip(MaterialTheme.shapes.medium)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            when {
                bitmap != null -> {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = stringResource(
                            if (item.isVideo) R.string.content_description_gallery_video_thumbnail
                            else R.string.content_description_gallery_thumbnail
                        ),
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                }
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp
                        )
                    }
                }
                else -> {
                    // Not available: CloudOff in offline mode, otherwise the media type
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = when {
                                isOfflineMode -> Icons.Default.CloudOff
                                item.isVideo -> Icons.Default.PlayArrow
                                else -> Icons.Default.Image
                            },
                            contentDescription = if (isOfflineMode) stringResource(R.string.content_description_not_cached) else null,
                            modifier = Modifier.size(32.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                    }
                }
            }

            // Selection indicator
            if (isSelected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(if (compact) 4.dp else 8.dp)
                        .size(24.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = stringResource(R.string.label_item_selected),
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Video indicator (only show when not selected and not loading)
            if (item.isVideo && !isSelected && bitmap != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(if (compact) 28.dp else 48.dp)
                        .background(Color.Black.copy(alpha = 0.5f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = stringResource(R.string.content_description_video),
                        tint = Color.White,
                        modifier = Modifier.size(if (compact) 18.dp else 32.dp)
                    )
                }
            }
        }
    }
}
