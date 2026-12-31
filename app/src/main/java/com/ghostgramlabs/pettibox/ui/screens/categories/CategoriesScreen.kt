package com.ghostgramlabs.pettibox.ui.screens.categories

import com.ghostgramlabs.pettibox.ui.components.KeeperPose

import com.ghostgramlabs.pettibox.domain.model.displayName

import androidx.compose.ui.res.pluralStringResource

import androidx.compose.ui.res.stringResource

import com.ghostgramlabs.pettibox.R

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.LocalOffer
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ghostgramlabs.pettibox.data.local.CategoryEntity
import com.ghostgramlabs.pettibox.data.local.SaveItemEntity
import com.ghostgramlabs.pettibox.data.local.TagWithCount
import com.ghostgramlabs.pettibox.ui.components.CategoryChip
import com.ghostgramlabs.pettibox.ui.components.CollectionPickerSheet
import com.ghostgramlabs.pettibox.ui.components.CollectionColorSeeds
import com.ghostgramlabs.pettibox.ui.components.CollectionEmojiSeeds
import com.ghostgramlabs.pettibox.ui.components.EmptyState
import com.ghostgramlabs.pettibox.ui.components.QuickActionSheet
import com.ghostgramlabs.pettibox.ui.components.ReminderCustomSheet
import com.ghostgramlabs.pettibox.ui.components.ReminderPickerSheet
import com.ghostgramlabs.pettibox.ui.components.SaveCard
import com.ghostgramlabs.pettibox.ui.components.ScreenHeading
import com.ghostgramlabs.pettibox.ui.components.rememberNotificationPermissionRequester
import com.ghostgramlabs.pettibox.ui.components.CreateCollectionDialog
import com.ghostgramlabs.pettibox.ui.components.EditCollectionDialog
import com.ghostgramlabs.pettibox.ui.components.NewCollectionChip
import com.ghostgramlabs.pettibox.ui.components.toLongHex
import com.ghostgramlabs.pettibox.ui.lock.AppLockSession
import com.ghostgramlabs.pettibox.ui.screens.save.AddFab
import com.ghostgramlabs.pettibox.ui.screens.save.AddFlow
import com.ghostgramlabs.pettibox.ui.screens.save.rememberAddFlowState
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoriesScreen(
    onBack: () -> Unit,
    onOpenItem: (Long) -> Unit,
    viewModel: CategoriesViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val destination = state.destination
    val selectedCategory = (destination as? BrowseDestination.Category)?.let { dest ->
        state.categories.firstOrNull { it.id == dest.id }
    }
    var showDeleteCategory by remember { mutableStateOf(false) }
    var showEditCategory by remember { mutableStateOf(false) }
    var selectedItems by remember(destination) { mutableStateOf<Set<Long>>(emptySet()) }
    var selectionMode by remember(destination) { mutableStateOf(false) }
    // O(1) lookup for items rendered in special destinations where we
    // don't have a hand-picked accent color (Favorites, Archive, Tag drill).
    val categoriesById = remember(state.categories) {
        state.categories.associateBy { it.id }
    }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val collectionTags by viewModel.collectionTags.collectAsStateWithLifecycle()
    val tagFilter by viewModel.tagFilter.collectAsStateWithLifecycle()

    if (showDeleteCategory && selectedCategory != null) {
        AlertDialog(
            onDismissRequest = { showDeleteCategory = false },
            title = { Text(stringResource(R.string.settings_delete, selectedCategory.displayName)) },
            text = { Text(stringResource(R.string.browse_saves_collection_will_stay_pettibox)) },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteCategory = false
                    viewModel.deleteSelectedCategory()
                }) { Text(stringResource(R.string.settings_delete_2), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteCategory = false }) { Text(stringResource(R.string.settings_cancel)) }
            },
            shape = RoundedCornerShape(24.dp)
        )
    }

    val ctx = LocalContext.current
    val activity = ctx as? FragmentActivity
    val unlockCollections: () -> Unit = {
        if (activity != null) AppLockSession.unlockCollections(activity)
    }

    // A locked collection relocked (or was deleted) while open: it's gone
    // from the list, so step back to Browse instead of an empty page.
    LaunchedEffect(destination, selectedCategory == null, state.categoriesLoaded) {
        if (destination is BrowseDestination.Category && selectedCategory == null && state.categoriesLoaded) {
            viewModel.navigate(BrowseDestination.Grid)
        }
    }

    // "+ New" from the grid; null = closed, else the name to start with.
    var createCollectionName by remember { mutableStateOf<String?>(null) }
    createCollectionName?.let { initial ->
        CreateCollectionDialog(
            initialName = initial,
            onCreate = { nc ->
                createCollectionName = null
                viewModel.createCollection(nc) { created ->
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            if (created != null) ctx.getString(R.string.settings_created, created.emoji, created.name)
                            else ctx.getString(R.string.settings_collection_named_already_exists, nc.name.trim())
                        )
                    }
                }
            },
            onDismiss = { createCollectionName = null }
        )
    }

    if (showEditCategory && selectedCategory != null) {
        EditCollectionDialog(
            category = selectedCategory,
            lockAvailable = AppLockSession.isAvailable(ctx),
            onLockedChange = { locked ->
                if (!locked) {
                    viewModel.setSelectedCategoryLocked(false)
                } else if (activity != null) {
                    // Confirm they can unlock it before hiding it away.
                    AppLockSession.unlockCollections(activity) {
                        viewModel.setSelectedCategoryLocked(true)
                        Toast.makeText(
                            ctx,
                            if (state.showLockedTile) ctx.getString(R.string.browse_locked_find_under_browse_locked)
                            else ctx.getString(R.string.browse_locked_open_settings_privacy),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            },
            onDismiss = { showEditCategory = false },
            onSave = { name, emoji, colorHex ->
                showEditCategory = false
                viewModel.updateSelectedCategory(name, emoji, colorHex)
            }
        )
    }

    // Recently deleted: tapping a save asks restore-or-delete instead of opening it.
    var trashPromptItem by remember { mutableStateOf<SaveItemEntity?>(null) }
    var showEmptyTrash by remember { mutableStateOf(false) }
    trashPromptItem?.let { item ->
        AlertDialog(
            onDismissRequest = { trashPromptItem = null },
            title = { Text(item.title.ifBlank { stringResource(R.string.detail_untitled_save) }) },
            text = { Text(stringResource(R.string.browse_put_back_where_was_delete)) },
            confirmButton = {
                TextButton(onClick = {
                    trashPromptItem = null
                    viewModel.restore(listOf(item))
                    scope.launch { snackbarHostState.showSnackbar(ctx.getString(R.string.browse_restored_one)) }
                }) { Text(stringResource(R.string.settings_restore)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    trashPromptItem = null
                    scope.launch {
                        viewModel.deletePermanently(item)
                        snackbarHostState.showSnackbar(ctx.getString(R.string.browse_deleted_one_for_good))
                    }
                }) { Text(stringResource(R.string.browse_delete_good), color = MaterialTheme.colorScheme.error) }
            },
            shape = RoundedCornerShape(24.dp)
        )
    }
    if (showEmptyTrash) {
        AlertDialog(
            onDismissRequest = { showEmptyTrash = false },
            title = { Text(stringResource(R.string.browse_empty_recently_deleted)) },
            text = { Text(stringResource(R.string.browse_everything_here_removed_good_including)) },
            confirmButton = {
                TextButton(onClick = {
                    showEmptyTrash = false
                    scope.launch {
                        val n = viewModel.emptyTrash()
                        snackbarHostState.showSnackbar(
                            ctx.resources.getQuantityString(R.plurals.browse_deleted_for_good, n, n)
                        )
                    }
                }) { Text(stringResource(R.string.browse_empty_action), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyTrash = false }) { Text(stringResource(R.string.settings_cancel)) }
            },
            shape = RoundedCornerShape(24.dp)
        )
    }

    // Long-press quick-action plumbing for drilled-in items.
    var quickActionItem by remember { mutableStateOf<SaveItemEntity?>(null) }
    var reminderItem by remember { mutableStateOf<SaveItemEntity?>(null) }
    var customReminderItem by remember { mutableStateOf<SaveItemEntity?>(null) }
    val requestNotificationPermission = rememberNotificationPermissionRequester()
    val requestDelete: (SaveItemEntity) -> Unit = { item ->
        scope.launch {
            if (destination == BrowseDestination.Trash) {
                // Already in Recently deleted: this is the for-good delete.
                viewModel.deletePermanently(item)
                snackbarHostState.showSnackbar(ctx.getString(R.string.browse_deleted_one_for_good))
            } else {
                // Everywhere else a delete lands in Recently deleted for 30
                // days — archived or not — so Undo is just the fast path.
                viewModel.stageDelete(item)
                val result = snackbarHostState.showSnackbar(
                    message = ctx.getString(R.string.browse_moved_one_to_trash),
                    actionLabel = ctx.getString(R.string.detail_undo),
                    duration = SnackbarDuration.Long
                )
                if (result == SnackbarResult.ActionPerformed) viewModel.undoStagedDelete(item)
            }
        }
    }

    quickActionItem?.let { item ->
        QuickActionSheet(
            item = item,
            categories = state.categories,
            onTogglePin = { viewModel.togglePinned(item) },
            onToggleFavorite = { viewModel.toggleFavorite(item) },
            onToggleArchive = { viewModel.toggleArchived(item) },
            onRemind = { reminderItem = item },
            onMoveTo = { id -> viewModel.moveTo(item, id) },
            onMoveToNew = { nc -> viewModel.moveToNew(item, nc.name, nc.emoji, nc.colorHex) },
            onDelete = { requestDelete(item) },
            onDismiss = { quickActionItem = null }
        )
    }
    reminderItem?.let { item ->
        ReminderPickerSheet(
            currentRemindAt = item.remindAt,
            onPick = { at ->
                reminderItem = null
                if (at != null) requestNotificationPermission { viewModel.setRemindAt(item, at) }
                else viewModel.setRemindAt(item, null)
            },
            onCustom = {
                reminderItem = null
                customReminderItem = item
            },
            onDismiss = { reminderItem = null }
        )
    }
    customReminderItem?.let { item ->
        ReminderCustomSheet(
            onConfirm = { at ->
                customReminderItem = null
                requestNotificationPermission { viewModel.setRemindAt(item, at) }
            },
            onDismiss = { customReminderItem = null }
        )
    }

    // Moving one or many saves, with an Undo that puts each back where it was.
    val moveWithUndo: (List<SaveItemEntity>, suspend () -> Pair<String, String>) -> Unit = { items, target ->
        selectedItems = emptySet()
        selectionMode = false
        scope.launch {
            val (id, name) = target()
            viewModel.moveItems(items, id)
            // Filing several in a row: the latest message replaces the one before.
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = ctx.getString(R.string.browse_moved_to, name),
                actionLabel = ctx.getString(R.string.detail_undo),
                duration = SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) viewModel.undoMove(items)
        }
    }
    var movingItems by remember { mutableStateOf<List<SaveItemEntity>?>(null) }
    movingItems?.let { items ->
        CollectionPickerSheet(
            // Not the one they're already in.
            categories = state.categories.filter { it.id != selectedCategory?.id },
            currentCategoryId = null,
            onPick = { id ->
                state.categories.firstOrNull { it.id == id }?.let { c -> moveWithUndo(items) { c.id to c.displayName } }
            },
            onCreate = { nc -> moveWithUndo(items) { viewModel.createCollectionFor(nc) to nc.name } },
            onDismiss = { movingItems = null }
        )
    }

    // "+" inside a collection saves straight into it.
    val addFlow = rememberAddFlowState()
    val saveHereLabel = selectedCategory?.let { stringResource(R.string.save_save_3, it.displayName) }
    AddFlow(addFlow, onOpenItem = onOpenItem, chooserTitle = saveHereLabel)

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            // Not while selecting, nor in the archived view, where a new save
            // wouldn't show up.
            if (selectedCategory != null && saveHereLabel != null && !selectionMode && !state.showArchived) {
                AddFab(
                    contentDescription = saveHereLabel,
                    onClick = {
                        // Or the new save would be missing from the filtered list.
                        viewModel.setTagFilter(null)
                        addFlow.openChooser(selectedCategory.id)
                    }
                )
            }
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            when (destination) {
                BrowseDestination.Grid -> BrowseGrid(
                    state = state,
                    onBack = onBack,
                    onSelectCategory = { id -> viewModel.navigate(BrowseDestination.Category(id)) },
                    onOpenFavorites = { viewModel.navigate(BrowseDestination.Favorites) },
                    onOpenArchive = { viewModel.navigate(BrowseDestination.Archive) },
                    onOpenReminders = { viewModel.navigate(BrowseDestination.Reminders) },
                    onOpenTags = { viewModel.navigate(BrowseDestination.TagList) },
                    onOpenUnread = { viewModel.navigate(BrowseDestination.Unread) },
                    onOpenTrash = { viewModel.navigate(BrowseDestination.Trash) },
                    onOpenUnsorted = { viewModel.navigate(BrowseDestination.Unsorted) },
                    onNewCollection = { name -> createCollectionName = name },
                    onToggleLockedCollections = {
                        if (state.collectionsUnlocked) AppLockSession.lockCollections()
                        else unlockCollections()
                    }
                )

                BrowseDestination.TagList -> TagListView(
                    tags = state.topTags,
                    onBack = { viewModel.navigate(BrowseDestination.Grid) },
                    onPickTag = { name -> viewModel.navigate(BrowseDestination.Tag(name)) }
                )

                else -> DrillView(
                    destination = destination,
                    selectedCategory = selectedCategory,
                    categoriesById = categoriesById,
                    showArchived = state.showArchived,
                    onBack = { viewModel.navigate(BrowseDestination.Grid) },
                    onToggleArchived = { viewModel.toggleArchivedView() },
                    onEditCategory = { showEditCategory = true },
                    onDeleteCategory = { showDeleteCategory = true },
                    sort = state.sort,
                    onSort = viewModel::setSort,
                    selectedIds = selectedItems,
                    selectionMode = selectionMode,
                    onStartSelection = { selectionMode = true },
                    onToggleSelect = { item ->
                        selectedItems = if (item.id in selectedItems) selectedItems - item.id else selectedItems + item.id
                    },
                    onClearSelection = {
                        selectedItems = emptySet()
                        selectionMode = false
                    },
                    onArchiveSelected = { items ->
                        viewModel.archiveItems(items)
                        selectedItems = emptySet()
                        selectionMode = false
                    },
                    onDeleteSelected = { items ->
                        selectedItems = emptySet()
                        selectionMode = false
                        scope.launch {
                            if (destination == BrowseDestination.Trash) {
                                viewModel.deleteItemsPermanently(items)
                                snackbarHostState.showSnackbar(
                                    if (items.size == 1) ctx.getString(R.string.browse_deleted_one_for_good)
                                    else ctx.resources.getQuantityString(R.plurals.browse_deleted_for_good, items.size, items.size)
                                )
                            } else {
                                viewModel.stageDeleteItems(items)
                                val result = snackbarHostState.showSnackbar(
                                    message = if (items.size == 1) ctx.getString(R.string.browse_moved_one_to_trash)
                                    else ctx.resources.getQuantityString(R.plurals.browse_moved_to_trash, items.size, items.size),
                                    actionLabel = ctx.getString(R.string.detail_undo),
                                    duration = SnackbarDuration.Long
                                )
                                if (result == SnackbarResult.ActionPerformed) {
                                    viewModel.undoStagedDeleteItems(items)
                                }
                            }
                        }
                    },
                    onRestoreSelected = { items ->
                        selectedItems = emptySet()
                        selectionMode = false
                        viewModel.restore(items)
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                if (items.size == 1) ctx.getString(R.string.browse_restored_one)
                                else ctx.resources.getQuantityString(R.plurals.browse_restored, items.size, items.size)
                            )
                        }
                    },
                    onMoveSelected = { movingItems = it },
                    tags = collectionTags,
                    tagFilter = tagFilter,
                    onTagFilter = { tag ->
                        // Or some selected saves would be out of sight.
                        selectedItems = emptySet()
                        viewModel.setTagFilter(tag)
                    },
                    suggestionFor = viewModel::suggestionFor,
                    onAcceptSuggestion = { item, c -> moveWithUndo(listOf(item)) { c.id to c.displayName } },
                    onEmptyTrash = { showEmptyTrash = true },
                    canEmptyTrash = state.trashCount > 0,
                    onOpenItem = onOpenItem,
                    onLongPressItem = { quickActionItem = it },
                    onTrashItem = { trashPromptItem = it },
                    drillItems = viewModel.drillItems
                )
            }
        }
    }

}

@Composable
private fun BrowseGrid(
    state: CategoriesState,
    onBack: () -> Unit,
    onSelectCategory: (String) -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenArchive: () -> Unit,
    onOpenReminders: () -> Unit,
    onOpenTags: () -> Unit,
    onOpenUnread: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenUnsorted: () -> Unit,
    onNewCollection: (initialName: String) -> Unit,
    onToggleLockedCollections: () -> Unit
) {
    var collectionQuery by remember { mutableStateOf("") }
    val visibleCategories = remember(state.categories, collectionQuery) {
        val query = collectionQuery.trim()
        if (query.isBlank()) {
            state.categories
        } else {
            state.categories.filter { category ->
                category.displayName.contains(query, ignoreCase = true) ||
                    category.emoji.contains(query)
            }
        }
    }
    ScreenHeading(
        title = stringResource(R.string.home_browse)
    )
    // A staggered grid would be wrong here — the special row needs a
    // full-line span so the three pills always sit on one row and the
    // collection grid lives in its own 2-up rhythm beneath.
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Adaptive(156.dp),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 8.dp),
        verticalItemSpacing = 12.dp,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(span = StaggeredGridItemSpan.FullLine) {
            Column {
                // Special collections sit above the user's stashes. These
                // are virtual destinations bound to flags rather than
                // category_id — Favorites = is_favorite, Archive =
                // is_archived (regardless of collection, so orphan
                // archived saves are reachable), Tags = the hub.
                SpecialRow(
                    items = listOfNotNull(
                        // First, and only while there's something to tidy.
                        if (state.unsortedCount > 0) SpecialEntry(
                            icon = Icons.Rounded.Inbox,
                            label = stringResource(R.string.browse_not_sorted),
                            count = state.unsortedCount,
                            accent = UnsortedAccent,
                            onClick = onOpenUnsorted
                        ) else null,
                        SpecialEntry(
                            icon = Icons.Rounded.AutoStories,
                            label = stringResource(R.string.shortcut_unread_short),
                            count = state.unreadCount,
                            accent = UnreadAccent,
                            onClick = onOpenUnread
                        ),
                        SpecialEntry(
                            icon = Icons.Rounded.Favorite,
                            label = stringResource(R.string.browse_favorites),
                            count = state.favoriteCount,
                            accent = Color(0xFFE85A6E),
                            onClick = onOpenFavorites
                        ),
                        SpecialEntry(
                            icon = Icons.Rounded.Archive,
                            label = stringResource(R.string.browse_archive_title),
                            count = state.archivedCount,
                            accent = Color(0xFF8B7355),
                            onClick = onOpenArchive
                        ),
                        SpecialEntry(
                            icon = Icons.Rounded.AccessTime,
                            label = stringResource(R.string.settings_reminders),
                            count = state.reminderCount,
                            accent = Color(0xFF2F9B8F),
                            onClick = onOpenReminders
                        ),
                        SpecialEntry(
                            icon = Icons.Rounded.LocalOffer,
                            label = stringResource(R.string.detail_tags),
                            count = state.topTags.size,
                            accent = Color(0xFF5B7BC9),
                            onClick = onOpenTags
                        ),
                        // Only worth a pill while there's something to restore.
                        if (state.trashCount > 0) SpecialEntry(
                            icon = Icons.Rounded.RestoreFromTrash,
                            label = stringResource(R.string.browse_recently_deleted),
                            count = state.trashCount,
                            accent = TrashAccent,
                            onClick = onOpenTrash
                        ) else null
                    )
                )
                Spacer(Modifier.height(20.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 8.dp)
                ) {
                    Text(
                        stringResource(R.string.settings_collections),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f)
                    )
                    NewCollectionChip(onClick = { onNewCollection("") })
                }
                CollectionFinder(
                    query = collectionQuery,
                    onQueryChange = { collectionQuery = it },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        // Use the count-based overload here because the file has three
        // `items` extensions in scope (regular Lazy, LazyGrid, and
        // LazyStaggeredGrid) and Kotlin can't disambiguate a List<T>
        // overload at this call site without an explicit type ascription.
        items(
            count = visibleCategories.size,
            key = { idx -> visibleCategories[idx].id },
            contentType = { "category" }
        ) { idx ->
            val c = visibleCategories[idx]
            val tilt = if (c.sortOrder % 2 == 0) -1f else 1f
            CategoryTile(
                c = c,
                count = state.countsByCategory[c.id] ?: 0,
                tilt = tilt,
                onClick = { onSelectCategory(c.id) }
            )
        }
        // The way into locked collections, like Photos' Locked Folder.
        // While locked they're missing from the grid above entirely. With
        // "Show Locked in Browse" off the tile appears only once they've
        // been opened from Settings, to offer "Lock again".
        val showTile = state.showLockedTile || state.collectionsUnlocked
        if (state.lockedCount > 0 && showTile && collectionQuery.isBlank()) {
            item(key = "locked", contentType = "locked") {
                LockedTile(
                    lockedCount = state.lockedCount,
                    unlocked = state.collectionsUnlocked,
                    onClick = onToggleLockedCollections
                )
            }
        }
        if (visibleCategories.isEmpty() && collectionQuery.isNotBlank()) {
            item(span = StaggeredGridItemSpan.FullLine) {
                Column(Modifier.padding(horizontal = 4.dp, vertical = 12.dp)) {
                    Text(
                        stringResource(R.string.home_no_collection_matches, collectionQuery),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    NewCollectionChip(
                        label = stringResource(R.string.save_create, collectionQuery.trim().take(28)),
                        onClick = { onNewCollection(collectionQuery.trim()) }
                    )
                }
            }
        }
    }
}

@Composable
private fun CollectionFinder(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        placeholder = { Text(stringResource(R.string.browse_find_collection)) },
        leadingIcon = {
            Icon(
                Icons.Rounded.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        trailingIcon = {
            if (query.isNotBlank()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.browse_clear_collection_search))
                }
            }
        },
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.padding(top = 2.dp, bottom = 10.dp)
    )
}

private val UnreadAccent = Color(0xFFD9822B)
private val UnsortedAccent = Color(0xFF7A6FB0)
private val TrashAccent = Color(0xFF8A8580)
private val LockedAccent = Color(0xFF5E5A72)

private data class SpecialEntry(
    val icon: ImageVector,
    val label: String,
    val count: Int,
    val accent: Color,
    val onClick: () -> Unit
)

/**
 * Horizontally-scrolling row of hub pills. Was a weighted 4-up FlowRow
 * that compressed each label to ~80 dp wide — "Favorites" and "Reminders"
 * wrapped to a second line inside the pill, making the row look broken.
 * A scrolling row lets each pill take its natural width, fits more hubs
 * if we add them later, and re-uses the same horizontal-strip rhythm
 * the rest of Home uses (CategoryStrip / SourceStrip).
 */
@Composable
private fun SpecialRow(items: List<SpecialEntry>) {
    // Not lazy: a lazy row stays on the pill it was showing, so "Not sorted"
    // arriving in front once the counts load would sit out of view.
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 4.dp)
    ) {
        items.forEach { e -> SpecialPill(entry = e) }
    }
}

@Composable
private fun SpecialPill(entry: SpecialEntry) {
    val scheme = MaterialTheme.colorScheme
    // Horizontal layout (icon + Column of label/count) gives the label
    // room to stay on a single line at every reasonable label length,
    // and keeps the pill compact vertically so the Browse header
    // doesn't dominate the screen.
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(entry.accent.copy(alpha = 0.14f))
            .clickable(onClick = entry.onClick)
            .padding(start = 10.dp, end = 14.dp, top = 10.dp, bottom = 10.dp)
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(entry.accent.copy(alpha = 0.95f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                entry.icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                entry.label,
                maxLines = 1,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
                color = scheme.onSurface
            )
            Text(
                if (entry.count == 0) stringResource(R.string.browse_empty) else entry.count.toString(),
                maxLines = 1,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun TagListView(
    tags: List<TagWithCount>,
    onBack: () -> Unit,
    onPickTag: (String) -> Unit
) {
    ScreenHeading(
        title = stringResource(R.string.detail_tags),
        subtitle = stringResource(R.string.browse_cross_cutting_labels_youve_added),
        leading = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.detail_back))
            }
        }
    )
    if (tags.isEmpty()) {
        EmptyState(
            emoji = "🏷",
            headline = stringResource(R.string.browse_no_tags_yet),
            body = stringResource(R.string.browse_tags_short_labels_urgent_read),
            pose = KeeperPose.Search
        )
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(tags, key = { it.id }) { t ->
            TagRow(name = t.name, count = t.count, onClick = { onPickTag(t.name) })
        }
    }
}

@Composable
private fun TagRow(name: String, count: Int, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(scheme.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(scheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.LocalOffer,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "#$name",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = scheme.onSurface
            )
            Text(
                pluralStringResource(R.plurals.count_saves, count, count),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant
            )
        }
        Icon(
            Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = scheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun DrillView(
    destination: BrowseDestination,
    selectedCategory: CategoryEntity?,
    categoriesById: Map<String, CategoryEntity>,
    showArchived: Boolean,
    onBack: () -> Unit,
    onToggleArchived: () -> Unit,
    onEditCategory: () -> Unit,
    onDeleteCategory: () -> Unit,
    sort: BrowseSort,
    onSort: (BrowseSort) -> Unit,
    selectedIds: Set<Long>,
    selectionMode: Boolean,
    onStartSelection: () -> Unit,
    onToggleSelect: (SaveItemEntity) -> Unit,
    onClearSelection: () -> Unit,
    onArchiveSelected: (List<SaveItemEntity>) -> Unit,
    onDeleteSelected: (List<SaveItemEntity>) -> Unit,
    onRestoreSelected: (List<SaveItemEntity>) -> Unit,
    onMoveSelected: (List<SaveItemEntity>) -> Unit,
    tags: List<TagWithCount>,
    tagFilter: String?,
    onTagFilter: (String) -> Unit,
    suggestionFor: (SaveItemEntity) -> kotlinx.coroutines.flow.Flow<CategoryEntity?>,
    onAcceptSuggestion: (SaveItemEntity, CategoryEntity) -> Unit,
    onEmptyTrash: () -> Unit,
    canEmptyTrash: Boolean,
    onOpenItem: (Long) -> Unit,
    onLongPressItem: (SaveItemEntity) -> Unit,
    onTrashItem: (SaveItemEntity) -> Unit,
    drillItems: kotlinx.coroutines.flow.Flow<androidx.paging.PagingData<SaveItemEntity>>
) {
    var showBulkDeleteConfirm by remember { mutableStateOf(false) }
    val inTrash = destination == BrowseDestination.Trash
    val title = when (destination) {
        BrowseDestination.Favorites -> stringResource(R.string.browse_favorites)
        BrowseDestination.Archive -> stringResource(R.string.browse_archive_title)
        BrowseDestination.Reminders -> stringResource(R.string.settings_reminders)
        BrowseDestination.Unread -> stringResource(R.string.shortcut_unread_short)
        BrowseDestination.Trash -> stringResource(R.string.browse_recently_deleted)
        BrowseDestination.Unsorted -> stringResource(R.string.browse_not_sorted)
        is BrowseDestination.Tag -> "#${destination.name}"
        is BrowseDestination.Category ->
            if (selectedCategory != null) "${selectedCategory.emoji} ${selectedCategory.displayName}"
            else stringResource(R.string.detail_collection)
        else -> ""
    }
    val subtitle = when (destination) {
        BrowseDestination.Favorites -> stringResource(R.string.browse_saves_marked_heart)
        BrowseDestination.Archive -> stringResource(R.string.browse_everything_youve_tucked_away)
        BrowseDestination.Reminders -> stringResource(R.string.browse_upcoming_nudges_sorted_time)
        BrowseDestination.Unread -> stringResource(R.string.browse_saved_but_not_opened_yet)
        BrowseDestination.Trash -> stringResource(R.string.browse_kept_30_days_then_removed)
        BrowseDestination.Unsorted -> stringResource(R.string.browse_not_sorted_hint)
        is BrowseDestination.Tag -> stringResource(R.string.browse_saves_carrying_tag)
        is BrowseDestination.Category -> if (showArchived) stringResource(R.string.browse_archived_saves) else null
        else -> null
    }
    val defaultAccent = MaterialTheme.colorScheme.primary
    val accent: Color = when (destination) {
        BrowseDestination.Favorites -> Color(0xFFE85A6E)
        BrowseDestination.Archive -> Color(0xFF8B7355)
        BrowseDestination.Reminders -> Color(0xFF2F9B8F)
        BrowseDestination.Unread -> UnreadAccent
        BrowseDestination.Trash -> TrashAccent
        BrowseDestination.Unsorted -> UnsortedAccent
        is BrowseDestination.Tag -> Color(0xFF5B7BC9)
        is BrowseDestination.Category -> selectedCategory?.let { Color(it.colorHex) } ?: defaultAccent
        else -> defaultAccent
    }
    ScreenHeading(
        title = title,
        subtitle = subtitle,
        leading = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.detail_back))
            }
        },
        trailing = {
            // Per-category archive toggle is still useful inside a single
            // collection. The first-class Archive destination covers the
            // global case.
            if (destination is BrowseDestination.Category) {
                Row {
                    IconButton(onClick = onToggleArchived) {
                        Icon(
                            if (showArchived) Icons.Rounded.Unarchive else Icons.Rounded.Archive,
                            contentDescription = if (showArchived) stringResource(R.string.browse_show_active) else stringResource(R.string.browse_show_archived),
                            tint = if (showArchived) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(onClick = onEditCategory) {
                        Icon(Icons.Rounded.Edit, contentDescription = stringResource(R.string.browse_edit_collection))
                    }
                    IconButton(onClick = onDeleteCategory) {
                        Icon(
                            Icons.Rounded.Delete,
                            contentDescription = stringResource(R.string.browse_delete_collection),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
            if (inTrash && canEmptyTrash) {
                TextButton(onClick = onEmptyTrash) {
                    Text(stringResource(R.string.browse_empty_action), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            }
        }
    )

    val items = drillItems.collectAsLazyPagingItems()
    val selectedVisibleItems = (0 until items.itemCount)
        .mapNotNull { idx -> items.peek(idx) }
        .filter { it.id in selectedIds }
    val isEmpty = items.itemCount == 0 &&
        items.loadState.refresh is androidx.paging.LoadState.NotLoading

    if (showBulkDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showBulkDeleteConfirm = false },
            title = {
                Text(
                    if (inTrash) pluralStringResource(R.plurals.browse_delete_n_for_good, selectedVisibleItems.size, selectedVisibleItems.size)
                    else pluralStringResource(R.plurals.browse_delete_n_selected, selectedVisibleItems.size, selectedVisibleItems.size)
                )
            },
            text = {
                Text(
                    if (inTrash) stringResource(R.string.browse_theyre_removed_good_including_their)
                    else stringResource(R.string.browse_they_move_recently_deleted_browse)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showBulkDeleteConfirm = false
                    onDeleteSelected(selectedVisibleItems)
                }) {
                    Text(
                        if (inTrash) stringResource(R.string.browse_delete_good) else stringResource(R.string.settings_delete_2),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showBulkDeleteConfirm = false }) { Text(stringResource(R.string.settings_cancel)) }
            },
            shape = RoundedCornerShape(24.dp)
        )
    }

    if (isEmpty) {
        val (emoji, headline, body) = when (destination) {
            BrowseDestination.Favorites -> Triple(
                "❤️",
                stringResource(R.string.browse_no_favorites_yet),
                stringResource(R.string.browse_tap_heart_save_long_press)
            )
            BrowseDestination.Archive -> Triple(
                "🗃",
                stringResource(R.string.browse_nothing_archived),
                stringResource(R.string.browse_archive_save_long_press_archive)
            )
            BrowseDestination.Reminders -> Triple(
                "⏰",
                stringResource(R.string.browse_no_reminders_waiting),
                stringResource(R.string.browse_set_reminder_save_card_save)
            )
            BrowseDestination.Unread -> Triple(
                "📭",
                stringResource(R.string.browse_all_caught_up),
                stringResource(R.string.browse_youve_opened_everything_saved_new)
            )
            BrowseDestination.Unsorted -> Triple(
                "📥",
                stringResource(R.string.browse_all_caught_up),
                stringResource(R.string.browse_not_sorted_empty)
            )
            BrowseDestination.Trash -> Triple(
                "🧺",
                stringResource(R.string.browse_nothing_deleted),
                stringResource(R.string.browse_deleted_saves_stay_here_30)
            )
            is BrowseDestination.Tag -> Triple(
                "🏷",
                stringResource(R.string.browse_no_saves, destination.name),
                stringResource(R.string.browse_items_tagged_will_appear_here, destination.name)
            )
            else -> Triple(
                "📬",
                if (showArchived) stringResource(R.string.browse_no_archived_saves) else stringResource(R.string.browse_nothing_here_yet),
                if (showArchived) stringResource(R.string.browse_archived_items_appear_here_toggle)
                else selectedCategory?.displayName?.let { stringResource(R.string.browse_empty_collection_named, it) }
                    ?: stringResource(R.string.browse_empty_collection)
            )
        }
        val pose = when (destination) {
            BrowseDestination.Favorites -> KeeperPose.SaveSuccess
            BrowseDestination.Archive -> KeeperPose.Archive
            BrowseDestination.Reminders -> KeeperPose.Reminder
            is BrowseDestination.Tag -> KeeperPose.Search
            else -> if (showArchived) KeeperPose.Archive else KeeperPose.EmptyShelf
        }
        EmptyState(emoji = emoji, headline = headline, body = body, accent = accent, pose = pose)
        return
    }

    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Adaptive(156.dp),
        contentPadding = PaddingValues(
            start = 12.dp, top = 8.dp, end = 12.dp,
            // Room to scroll the last card clear of the "+".
            bottom = if (destination is BrowseDestination.Category) 88.dp else 4.dp
        ),
        verticalItemSpacing = 12.dp,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(span = StaggeredGridItemSpan.FullLine) {
            Column {
                // Recently deleted is always newest-deleted first.
                if (!inTrash) SortStrip(selected = sort, onSelect = onSort)
                if (destination is BrowseDestination.Category && tags.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    TagFilterStrip(tags = tags, selected = tagFilter, onSelect = onTagFilter)
                }
                if (selectionMode) {
                    Spacer(Modifier.height(8.dp))
                    if (selectedIds.isEmpty()) {
                        SelectionHintBar(onClear = onClearSelection)
                    } else {
                        BulkActionBar(
                            count = selectedIds.size,
                            onClear = onClearSelection,
                            primaryLabel = if (inTrash) stringResource(R.string.settings_restore) else stringResource(R.string.detail_archive),
                            onPrimary = {
                                if (inTrash) onRestoreSelected(selectedVisibleItems)
                                else onArchiveSelected(selectedVisibleItems)
                            },
                            onMove = if (inTrash) null else ({ onMoveSelected(selectedVisibleItems) }),
                            onDelete = { showBulkDeleteConfirm = true }
                        )
                    }
                } else {
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onStartSelection) {
                        Text(stringResource(R.string.browse_select))
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        items(
            count = items.itemCount,
            key = { idx -> items.peek(idx)?.id ?: idx }
        ) { idx ->
            val item = items[idx] ?: return@items
            // In Favorites / Archive / Tag drills the per-item category
            // accent matters: items come from across collections, so a
            // single screen-wide accent would erase the visual cue. Use
            // the item's own category when available; fall back to the
            // destination accent.
            val perItemCategory = item.categoryId?.let { categoriesById[it] }
            val perItemAccent = perItemCategory?.let { Color(it.colorHex) } ?: accent
            Column {
            Box {
                SaveCard(
                    item = item,
                    accent = perItemAccent,
                    categoryEmoji = perItemCategory?.emoji,
                    categoryName = perItemCategory?.displayName,
                    onClick = {
                        when {
                            selectionMode -> onToggleSelect(item)
                            inTrash -> onTrashItem(item)
                            else -> onOpenItem(item.id)
                        }
                    },
                    onLongClick = when {
                        selectionMode -> null
                        inTrash -> ({ onTrashItem(item) })
                        else -> ({ onLongPressItem(item) })
                    }
                )
                if (item.id in selectedIds) {
                    Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = stringResource(R.string.browse_selected),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(28.dp)
                    )
                }
            }
            if (destination == BrowseDestination.Unsorted && !selectionMode) {
                val suggestion by remember(item, suggestionFor) { suggestionFor(item) }.collectAsState(initial = null)
                suggestion?.let { c ->
                    CategoryChip(
                        label = c.displayName,
                        emoji = c.emoji,
                        color = Color(c.colorHex),
                        selected = false,
                        suggested = true,
                        modifier = Modifier.padding(top = 6.dp).fillMaxWidth(),
                        onClick = { onAcceptSuggestion(item, c) }
                    )
                }
            }
            }
        }
    }
}

/** The collection's own tags: one tap narrows the list to it, another shows everything again. */
@Composable
private fun TagFilterStrip(tags: List<TagWithCount>, selected: String?, onSelect: (String) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(tags, key = { it.id }) { t ->
            CategoryChip(
                label = "#${t.name}  ${t.count}",
                emoji = null,
                color = Color(0xFF5B7BC9),
                selected = t.name == selected,
                onClick = { onSelect(t.name) }
            )
        }
    }
}

/**
 * Sort selector styled to match the rest of the app: rounded chips with
 * a slight alternating tilt (same hand-arranged feel as CategoryChip),
 * selected chip fills with primary, unselected uses a soft accent tint.
 * Earlier this used hard-edged outlined-button rectangles that looked
 * borrowed from a different design system.
 */
@Composable
private fun SortStrip(selected: BrowseSort, onSelect: (BrowseSort) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(BrowseSort.entries, key = { it.name }) { sort ->
            CategoryChip(
                label = sort.label,
                emoji = sort.identityMark,
                color = sort.identityAccent,
                selected = selected == sort,
                tilt = if (sort.ordinal % 2 == 0) -1.5f else 1.5f,
                onClick = { onSelect(sort) }
            )
        }
    }
}

private val BrowseSort.identityMark: String
    get() = when (this) {
        BrowseSort.NEWEST -> "↓"
        BrowseSort.OLDEST -> "↑"
        BrowseSort.UPDATED -> "✎"
        BrowseSort.REMINDER -> "⏰"
    }

private val BrowseSort.identityAccent: Color
    @Composable
    get() = when (this) {
        BrowseSort.NEWEST -> MaterialTheme.colorScheme.secondary
        BrowseSort.OLDEST -> MaterialTheme.colorScheme.tertiary
        BrowseSort.UPDATED -> Color(0xFF6E7FB8)
        BrowseSort.REMINDER -> Color(0xFF2F9B8F)
    }

@Composable
private fun SelectionHintBar(onClear: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // As tall as BulkActionBar, which takes its place after the first
            // tap: the cards mustn't move under the finger.
            .heightIn(min = 104.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(scheme.primary.copy(alpha = 0.10f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onClear, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.browse_exit_selection))
        }
        Text(
            stringResource(R.string.browse_tap_saves_select),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = scheme.primary
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BulkActionBar(
    count: Int,
    onClear: () -> Unit,
    primaryLabel: String,
    onPrimary: () -> Unit,
    onMove: (() -> Unit)?,
    onDelete: () -> Unit
) {
    // Actions on their own line: three of them next to the count don't fit in
    // most languages.
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClear) {
            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.browse_clear_selection))
        }
        Text(
            pluralStringResource(R.plurals.browse_n_selected, count, count),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
    }
    FlowRow(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
        onMove?.let { TextButton(onClick = it) { Text(stringResource(R.string.browse_move)) } }
        TextButton(onClick = onPrimary) { Text(primaryLabel) }
        TextButton(onClick = onDelete) {
            Text(stringResource(R.string.settings_delete_2), color = MaterialTheme.colorScheme.error)
        }
    }
    }
}

@Composable
private fun CategoryTile(c: CategoryEntity, count: Int, tilt: Float, onClick: () -> Unit) {
    val color = Color(c.colorHex)
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 168.dp)
            .rotate(tilt)
            .clip(RoundedCornerShape(22.dp))
            .background(color.copy(alpha = 0.16f))
            .clickable(onClick = onClick)
            .padding(18.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Box(
            Modifier
                .size(72.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(color.copy(alpha = 0.95f)),
            contentAlignment = Alignment.Center
        ) { Text(c.emoji, style = MaterialTheme.typography.displaySmall) }
        Column {
            Text(
                c.displayName,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (c.isLocked) {
                    Icon(
                        Icons.Rounded.Lock,
                        contentDescription = stringResource(R.string.browse_locked),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 4.dp).size(14.dp)
                    )
                }
                Text(
                    if (count == 0) stringResource(R.string.browse_empty) else pluralStringResource(R.plurals.count_items, count, count),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** Opens (or closes again) the locked collections. Names nothing inside them. */
@Composable
private fun LockedTile(lockedCount: Int, unlocked: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 168.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(scheme.surfaceVariant.copy(alpha = 0.6f))
            .border(1.dp, scheme.outline.copy(alpha = 0.4f), RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .padding(18.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Box(
            Modifier
                .size(72.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(LockedAccent),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (unlocked) Icons.Rounded.LockOpen else Icons.Rounded.Lock,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(32.dp)
            )
        }
        Column {
            Text(
                if (unlocked) stringResource(R.string.settings_lock_again) else stringResource(R.string.browse_locked),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                color = scheme.onSurface
            )
            Text(
                if (unlocked) stringResource(R.string.browse_hide_locked_collections)
                else pluralStringResource(R.plurals.count_collections, lockedCount, lockedCount),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant
            )
        }
    }
}

// EditCollectionDialog moved to components/EditCollectionDialog.kt so
// Settings can open the same dialog without duplicating the rename /
// emoji / color UX. Imported above.
