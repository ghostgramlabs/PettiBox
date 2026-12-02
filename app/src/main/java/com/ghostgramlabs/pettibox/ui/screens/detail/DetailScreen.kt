package com.ghostgramlabs.pettibox.ui.screens.detail

import com.ghostgramlabs.pettibox.util.OpenWith
import com.ghostgramlabs.pettibox.ui.components.OpenWithSheet
import androidx.compose.foundation.combinedClickable
import com.ghostgramlabs.pettibox.domain.model.displayName

import androidx.compose.ui.res.pluralStringResource

import androidx.compose.ui.res.stringResource

import com.ghostgramlabs.pettibox.R

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import coil.compose.AsyncImage
import com.ghostgramlabs.pettibox.data.local.ArticleCopyEntity
import com.ghostgramlabs.pettibox.data.local.AttachmentEntity
import com.ghostgramlabs.pettibox.data.local.OcrStatusEntity
import com.ghostgramlabs.pettibox.data.util.TimeFormat
import com.ghostgramlabs.pettibox.domain.model.ContentType
import com.ghostgramlabs.pettibox.domain.model.SourceApp
import com.ghostgramlabs.pettibox.ui.components.COLLECTION_FINDER_THRESHOLD
import com.ghostgramlabs.pettibox.ui.components.CategoryChip
import com.ghostgramlabs.pettibox.ui.components.CollectionPickerSheet
import com.ghostgramlabs.pettibox.ui.components.CreateCollectionDialog
import com.ghostgramlabs.pettibox.ui.components.NewCollectionChip
import com.ghostgramlabs.pettibox.ui.components.KeeperMascot
import com.ghostgramlabs.pettibox.ui.components.ReviewPrompt
import com.ghostgramlabs.pettibox.ui.components.KeeperPose
import com.ghostgramlabs.pettibox.ui.components.ReminderCustomSheet
import com.ghostgramlabs.pettibox.ui.components.ReminderPickerSheet
import com.ghostgramlabs.pettibox.ui.components.ScreenHeading
import com.ghostgramlabs.pettibox.ui.components.formatReminderAt
import com.ghostgramlabs.pettibox.ui.components.rememberNotificationPermissionRequester
import com.ghostgramlabs.pettibox.ui.lock.LockedCollectionPanel
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun DetailScreen(
    onBack: () -> Unit,
    onDeleted: () -> Unit,
    onOpenTag: (String) -> Unit = {},
    viewModel: DetailViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val lockedOut by viewModel.lockedOut.collectAsStateWithLifecycle()
    val conflicts by viewModel.conflicts.collectAsStateWithLifecycle()
    val item = state.item
    val article by viewModel.article.collectAsStateWithLifecycle()
    val readerTextZoom by viewModel.readerTextZoom.collectAsStateWithLifecycle()
    // The full offline copy is loaded only while the reader is open.
    var readerCopy by remember { mutableStateOf<ArticleCopyEntity?>(null) }
    // An "Update copy" that finishes while the reader is open swaps in the new text.
    LaunchedEffect(article?.fetchedAt) {
        val open = readerCopy ?: return@LaunchedEffect
        if (article?.fetchedAt != open.fetchedAt) viewModel.loadArticle()?.let { readerCopy = it }
    }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val haptics = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val clipboard = LocalClipboardManager.current
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showCollectionPicker by remember { mutableStateOf(false) }
    var showCreateCollection by remember { mutableStateOf(false) }
    var viewerIndex by remember { mutableStateOf<Int?>(null) }
    var openWithRequest by remember { mutableStateOf<OpenWith.Request?>(null) }
    var showReminderSheet by remember { mutableStateOf(false) }
    var showCustomReminder by remember { mutableStateOf(false) }
    val requestNotificationPermission = rememberNotificationPermissionRequester()
    // Per-attachment delete: a confirm dialog, then the file is taken out of
    // the save at once, with Undo on a snackbar. Only the file's bytes wait
    // for the snackbar, so leaving the screen never loses the removal.
    var attachmentDeleteCandidate by remember { mutableStateOf<Long?>(null) }

    val requestAttachmentDelete: (Long) -> Unit = { id ->
        attachmentDeleteCandidate = id
    }
    val confirmAttachmentDelete: (Long) -> Unit = { id ->
        attachmentDeleteCandidate = null
        scope.launch {
            if (!viewModel.removeAttachment(id)) return@launch
            val result = snackbarHostState.showSnackbar(
                message = ctx.getString(R.string.detail_item_removed),
                actionLabel = ctx.getString(R.string.detail_undo),
                duration = SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) viewModel.undoRemoveAttachment(id)
            else viewModel.finishRemoveAttachment(id)
        }
    }

    if (showDeleteConfirm) {
        val isArchived = state.item?.isArchived == true
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.detail_delete_save)) },
            text = {
                Text(
                    stringResource(if (isArchived) R.string.detail_delete_body else R.string.detail_delete_body_archive_hint)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    scope.launch {
                        val stagedItem = viewModel.stageDelete() ?: return@launch
                        val result = snackbarHostState.showSnackbar(
                            message = ctx.getString(R.string.detail_moved_recently_deleted),
                            actionLabel = ctx.getString(R.string.detail_undo),
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            viewModel.undoStagedDelete(stagedItem)
                        } else {
                            onDeleted()
                        }
                    }
                }) {
                    Text(stringResource(R.string.settings_delete_2), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { showDeleteConfirm = false }) { Text(stringResource(R.string.settings_cancel)) }
                    if (!isArchived) {
                        TextButton(onClick = {
                            showDeleteConfirm = false
                            viewModel.setArchived(true)
                            scope.launch {
                                snackbarHostState.showSnackbar(ctx.getString(R.string.detail_tucked_away_archive))
                            }
                        }) { Text(stringResource(R.string.detail_archive_instead)) }
                    }
                }
            },
            shape = RoundedCornerShape(24.dp)
        )
    }

    if (showReminderSheet) {
        ReminderPickerSheet(
            currentRemindAt = item?.remindAt,
            onPick = { at ->
                showReminderSheet = false
                if (at != null) {
                    requestNotificationPermission {
                        viewModel.setRemindAt(at)
                        scope.launch {
                            snackbarHostState.showSnackbar(ctx.getString(R.string.reminder_remind_at, formatReminderAt(at)))
                        }
                    }
                } else {
                    viewModel.setRemindAt(null)
                    scope.launch { snackbarHostState.showSnackbar(ctx.getString(R.string.detail_reminder_cleared)) }
                }
            },
            onCustom = {
                showReminderSheet = false
                showCustomReminder = true
            },
            onDismiss = { showReminderSheet = false }
        )
    }

    if (showCustomReminder) {
        ReminderCustomSheet(
            onConfirm = { at ->
                showCustomReminder = false
                requestNotificationPermission {
                    viewModel.setRemindAt(at)
                    scope.launch {
                        snackbarHostState.showSnackbar(ctx.getString(R.string.reminder_remind_at, formatReminderAt(at)))
                    }
                }
            },
            onDismiss = { showCustomReminder = false }
        )
    }

    attachmentDeleteCandidate?.let { id ->
        AlertDialog(
            onDismissRequest = { attachmentDeleteCandidate = null },
            title = { Text(stringResource(R.string.detail_remove_item)) },
            text = { Text(stringResource(R.string.detail_can_undo_right_after)) },
            confirmButton = {
                TextButton(onClick = { confirmAttachmentDelete(id) }) {
                    Text(stringResource(R.string.settings_remove), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { attachmentDeleteCandidate = null }) { Text(stringResource(R.string.settings_cancel)) }
            },
            shape = RoundedCornerShape(24.dp)
        )
    }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        if (lockedOut != false) {
            if (lockedOut == true) {
                LockedCollectionPanel(onBack = onBack, modifier = Modifier.padding(padding))
            }
            return@Scaffold
        }
        if (item == null) {
            if (state.isLoaded) {
                MissingSaveState(
                    onBack = onBack,
                    modifier = Modifier.padding(padding)
                )
            } else {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.detail_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            return@Scaffold
        }
        val accent = state.category?.let { Color(it.colorHex) } ?: MaterialTheme.colorScheme.primary
        val source = runCatching { SourceApp.valueOf(item.sourceApp) }.getOrDefault(SourceApp.UNKNOWN)

        // Opening the saved URL in the browser. Shared by the "Open original"
        // button and — for link saves whose hero is the web preview — a tap on
        // the photo itself.
        // A remembered app (reddit.com → Reddit) opens straight away; when an
        // app made for the site is installed and nothing is remembered yet,
        // the Open with sheet asks once. Long-press asks again.
        val openOriginalWith: (Boolean) -> Unit = { forceAsk ->
            val url = item.url
            if (!url.isNullOrBlank()) {
                when (val outcome = OpenWith.openLink(ctx, url, forceAsk)) {
                    is OpenWith.Outcome.Ask -> openWithRequest = outcome.request
                    OpenWith.Outcome.NoApp ->
                        scope.launch { snackbarHostState.showSnackbar(ctx.getString(R.string.detail_couldnt_open_original)) }
                    OpenWith.Outcome.Opened -> Unit
                }
            }
        }
        val openOriginal: () -> Unit = { openOriginalWith(false) }
        openWithRequest?.let { request ->
            OpenWithSheet(
                request = request,
                onPick = { target, remember ->
                    openWithRequest = null
                    if (!OpenWith.launch(ctx, request, target, remember)) {
                        scope.launch { snackbarHostState.showSnackbar(ctx.getString(R.string.detail_no_app_phone_can_open)) }
                    }
                },
                onDismiss = { openWithRequest = null }
            )
        }

        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                // Tapping empty space clears focus so the focused field (title,
                // note, or tag) commits its edit — Compose doesn't blur a text
                // field on an outside tap by itself. This OBSERVES the gesture
                // without consuming it and only acts when no child consumed the
                // tap, so text selection / copy-paste inside the fields keep
                // working (detectTapGestures consumed events and broke them).
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        val up = waitForUpOrCancellation()
                        if (up != null && !up.isConsumed) {
                            focusManager.clearFocus()
                        }
                    }
                }
                .verticalScroll(rememberScrollState())
        ) {
            // Bold page heading + a single inline action row replace the
            // generic Material TopAppBar — Detail used to read as a
            // different app from Home/Browse because the topbar lost the
            // hand-drawn voice. Title, source emoji, and "saved …"
            // metadata now sit at the top of the scrolling column with
            // the same displayMedium-Black treatment as every other
            // screen.
            ScreenHeading(
                title = item.title.ifBlank { stringResource(R.string.detail_untitled_save) },
                subtitle = stringResource(R.string.detail_subtitle, source.emoji, source.displayName, TimeFormat.relative(item.createdAt)),
                leading = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.detail_back))
                    }
                }
            )
            DetailActionBar(
                isPinned = item.isPinned,
                isFavorite = item.isFavorite,
                isArchived = item.isArchived,
                hasReminder = item.remindAt != null,
                onTogglePin = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    viewModel.togglePinned()
                },
                onToggleFavorite = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    viewModel.toggleFavorite()
                },
                onRemind = { showReminderSheet = true },
                onToggleArchive = {
                    val nowArchived = item.isArchived
                    viewModel.setArchived(!nowArchived)
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = if (!nowArchived) ctx.getString(R.string.detail_tucked_away) else ctx.getString(R.string.detail_back_shelf),
                            actionLabel = ctx.getString(R.string.detail_undo),
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            viewModel.setArchived(nowArchived)
                        }
                    }
                },
                onShare = {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, item.url ?: item.title)
                    }
                    runCatching {
                        ctx.startActivity(Intent.createChooser(intent, ctx.getString(R.string.detail_share)))
                    }.onFailure {
                        scope.launch { snackbarHostState.showSnackbar(ctx.getString(R.string.detail_couldnt_share_save)) }
                    }
                },
                onDelete = { showDeleteConfirm = true }
            )
            Spacer(Modifier.height(16.dp))

            // Big preview: horizontal scroll if there are multiple attachments,
            // single hero otherwise.
            val visibleAttachments = state.attachments
            val gallery: List<GalleryItem> = visibleAttachments.map { it.toGalleryItem() }
                .ifEmpty {
                    listOfNotNull(item.thumbnailUri ?: item.localUri).map {
                        GalleryItem(uri = it, kind = item.contentType)
                    }
                }
            // When the only "image" is a link's web preview (no real
            // attachments), tapping the hero should open the page, not a photo
            // zoom — an og:image isn't worth zooming, the destination is.
            val heroIsLinkPreview = visibleAttachments.isEmpty() && !item.url.isNullOrBlank()
            viewerIndex = viewerIndex?.takeIf { it in gallery.indices }
            viewerIndex?.let { index ->
                AttachmentViewerDialog(
                    items = gallery,
                    index = index,
                    title = item.title,
                    accent = accent,
                    onSelect = { viewerIndex = it },
                    onDismiss = { viewerIndex = null },
                    onShare = { galleryItem ->
                        if (!shareGalleryItem(ctx, galleryItem, item.title)) {
                            scope.launch { snackbarHostState.showSnackbar(ctx.getString(R.string.detail_couldnt_share_item)) }
                        }
                    },
                    onOpenExternally = { galleryItem ->
                        when (val outcome = openGalleryItemExternally(ctx, galleryItem)) {
                            is OpenWith.Outcome.Ask -> openWithRequest = outcome.request
                            OpenWith.Outcome.NoApp ->
                                scope.launch { snackbarHostState.showSnackbar(ctx.getString(R.string.detail_no_app_phone_can_open)) }
                            OpenWith.Outcome.Opened -> Unit
                        }
                    },
                    onDelete = { galleryItem ->
                        val id = galleryItem.attachmentId ?: return@AttachmentViewerDialog
                        requestAttachmentDelete(id)
                    }
                )
            }

            if (gallery.size > 1) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(gallery, key = { it.uri }) { galleryItem ->
                        AttachmentPreview(
                            galleryItem = galleryItem,
                            accent = accent,
                            title = item.title,
                            onOpen = { viewerIndex = gallery.indexOf(galleryItem) },
                            onShare = {
                                if (!shareGalleryItem(ctx, galleryItem, item.title)) {
                                    scope.launch { snackbarHostState.showSnackbar(ctx.getString(R.string.detail_couldnt_share_item)) }
                                }
                            },
                            onDelete = {
                                val id = galleryItem.attachmentId ?: return@AttachmentPreview
                                requestAttachmentDelete(id)
                            },
                            modifier = Modifier
                                .fillParentMaxWidth(0.85f)
                                .heightIn(min = 280.dp, max = 380.dp)
                        )
                    }
                }
            } else if (gallery.isNotEmpty()) {
                AttachmentPreview(
                    galleryItem = gallery.first(),
                    accent = accent,
                    title = item.title,
                    // Link preview → open the page; a real attached image → zoom.
                    onOpen = { if (heroIsLinkPreview) openOriginal() else { viewerIndex = 0 } },
                    linkPreview = heroIsLinkPreview,
                    onShare = {
                        if (!shareGalleryItem(ctx, gallery.first(), item.title)) {
                            scope.launch { snackbarHostState.showSnackbar(ctx.getString(R.string.detail_couldnt_share_item)) }
                        }
                    },
                    onDelete = {
                        val id = gallery.first().attachmentId ?: return@AttachmentPreview
                        requestAttachmentDelete(id)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 220.dp)
                        .padding(horizontal = 16.dp)
                )
            } else {
                // No preview image. For a link this placeholder is still the
                // natural "tap to open" target, so make it open the page too.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(accent.copy(alpha = 0.18f))
                        .let { m -> if (heroIsLinkPreview) m.clickable(onClick = openOriginal) else m },
                    contentAlignment = Alignment.Center
                ) {
                    if (heroIsLinkPreview) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(source.emoji, style = MaterialTheme.typography.displayLarge)
                            Spacer(Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.OpenInNew, null, tint = accent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    stringResource(R.string.detail_open_link),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = accent,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    } else {
                        Text(source.emoji, style = MaterialTheme.typography.displayLarge)
                    }
                }
            }

            if (gallery.size > 1) {
                Spacer(Modifier.height(8.dp))
                Text(
                    pluralStringResource(R.plurals.detail_gallery_hint, gallery.size, gallery.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp)
                )
            }
            Spacer(Modifier.height(16.dp))

            // Body uses the same 20.dp horizontal rhythm as Home / Browse /
            // Search. Was 24.dp before — 4 px off looks fine alone but
            // visibly misaligns when the user navigates between screens.
            Column(Modifier.padding(horizontal = 20.dp)) {
                // Edited on two devices at once: both versions were kept.
                conflicts.forEach { conflict ->
                    val settled: (Boolean) -> Unit = { changed ->
                        if (!changed) scope.launch {
                            snackbarHostState.showSnackbar(ctx.getString(R.string.detail_already_chosen_another_device_nothing))
                        }
                    }
                    ConflictCard(
                        conflict = conflict,
                        onUse = { value -> scope.launch { settled(viewModel.useVersion(conflict, value)) } },
                        onKeep = { scope.launch { settled(viewModel.keepCurrent(conflict)) } }
                    )
                    Spacer(Modifier.height(12.dp))
                }
                // Editable title still lives in the body so the user can
                // rename their save inline — but it's secondary now: the
                // big page title above shows the canonical name; this
                // field is a tap-to-edit affordance.
                EditableTitle(
                    initial = item.title,
                    onCommit = { old, new ->
                        viewModel.updateTitle(new)
                        scope.launch {
                            val r = snackbarHostState.showSnackbar(
                                message = ctx.getString(R.string.detail_title_updated),
                                actionLabel = ctx.getString(R.string.detail_undo),
                                duration = SnackbarDuration.Short
                            )
                            if (r == SnackbarResult.ActionPerformed) viewModel.updateTitle(old)
                        }
                    }
                )

                // Reminder callout. Was previously surfaced only as a
                // clock icon in the action bar — the user couldn't see
                // when they'd be nudged without re-opening the picker.
                // Tappable: jumps back into the picker for re-snooze or
                // clear.
                if (item.remindAt != null && item.remindAt > System.currentTimeMillis()) {
                    Spacer(Modifier.height(14.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(accent.copy(alpha = 0.16f))
                            .clickable { showReminderSheet = true }
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.AccessTime,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            stringResource(R.string.reminder_nudge_at, formatReminderAt(item.remindAt)),
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = accent
                        )
                    }
                }

                if (!item.url.isNullOrBlank()) {
                    Spacer(Modifier.height(16.dp))
                    // URL text is shown as a selectable monospace block so
                    // the user can drag-select a substring (e.g. just the
                    // domain, or a path segment) instead of being forced
                    // to copy the whole link. The "Open original" pill
                    // sits below for the common single-tap action.
                    SelectionContainer {
                        Text(
                            item.url,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(accent.copy(alpha = 0.14f))
                                .combinedClickable(
                                    onClick = openOriginal,
                                    onLongClick = { openOriginalWith(true) },
                                    onLongClickLabel = ctx.getString(R.string.detail_open_2)
                                )
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.OpenInNew, null, tint = accent,
                                modifier = Modifier.padding(end = 8.dp)
                            )
                            Text(
                                stringResource(R.string.detail_open_original),
                                style = MaterialTheme.typography.labelLarge,
                                color = accent,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                                .clickable {
                                    clipboard.setText(AnnotatedString(item.url))
                                    Toast.makeText(ctx, ctx.getString(R.string.detail_link_copied), Toast.LENGTH_SHORT).show()
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Icon(
                                Icons.Rounded.ContentCopy, null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(end = 8.dp).size(18.dp)
                            )
                            Text(
                                stringResource(R.string.detail_copy),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    if (item.contentType == ContentType.LINK.name) {
                        Spacer(Modifier.height(10.dp))
                        OfflineCopyCard(
                            url = item.url,
                            copy = article,
                            accent = accent,
                            onRead = {
                                scope.launch {
                                    val copy = viewModel.loadArticle()
                                    if (copy?.html.isNullOrBlank()) {
                                        snackbarHostState.showSnackbar(ctx.getString(R.string.detail_couldnt_open_offline_copy))
                                    } else {
                                        readerCopy = copy
                                    }
                                }
                            },
                            onRequest = viewModel::requestArticleCopy
                        )
                        // For finding it again by eye: the page itself as the
                        // card picture, when the site's own image is a logo
                        // or missing.
                        TextButton(
                            onClick = {
                                viewModel.requestPageScreenshot()
                                Toast.makeText(ctx, ctx.getString(R.string.detail_taking_screenshot_page), Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.padding(top = 2.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Wallpaper, null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(end = 8.dp).size(18.dp)
                            )
                            Text(
                                stringResource(R.string.detail_use_page_screenshot_picture),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                readerCopy?.let { copy ->
                    ArticleReaderDialog(
                        title = item.title,
                        url = item.url.orEmpty(),
                        copy = copy,
                        textZoom = readerTextZoom,
                        onTextZoomChange = viewModel::setReaderTextZoom,
                        onOpenOriginal = openOriginal,
                        onUpdateCopy = {
                            viewModel.requestArticleCopy()
                            Toast.makeText(ctx, ctx.getString(R.string.detail_updating_offline_copy), Toast.LENGTH_SHORT).show()
                        },
                        onDismiss = {
                            readerCopy = null
                            scope.launch {
                                val activity = ctx as? android.app.Activity
                                if (activity != null && viewModel.recordOfflineRead()) ReviewPrompt.launch(activity)
                            }
                        }
                    )
                }

                Spacer(Modifier.height(20.dp))
                Text(
                    stringResource(R.string.detail_collection),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(Modifier.height(8.dp))
                if (state.categories.size > COLLECTION_FINDER_THRESHOLD) {
                    // Too many collections to scroll through sideways: show the
                    // current one and open the searchable picker to change it.
                    if (showCollectionPicker) {
                        CollectionPickerSheet(
                            categories = state.categories,
                            currentCategoryId = item.categoryId,
                            onPick = viewModel::setCategory,
                            onDismiss = { showCollectionPicker = false },
                            onCreate = viewModel::createCollectionAndMove
                        )
                    }
                    val current = state.categories.firstOrNull { it.id == item.categoryId }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (current != null) {
                            CategoryChip(
                                label = current.displayName,
                                emoji = current.emoji,
                                color = Color(current.colorHex),
                                selected = true,
                                tilt = if (current.sortOrder % 2 == 0) -2f else 1.5f,
                                onClick = { showCollectionPicker = true }
                            )
                        }
                        CollectionFinderChip(
                            label = if (current != null) stringResource(R.string.settings_change) else stringResource(R.string.detail_choose_collection),
                            onClick = { showCollectionPicker = true }
                        )
                    }
                } else {
                    // Keep the save's collection in sight, a new one included.
                    val chipRow = rememberLazyListState()
                    LaunchedEffect(item.categoryId, state.categories.size) {
                        val i = state.categories.indexOfFirst { it.id == item.categoryId }
                        if (i >= 0) chipRow.animateScrollToItem(i)
                    }
                    LazyRow(
                        state = chipRow,
                        contentPadding = PaddingValues(end = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(state.categories, key = { it.id }) { c ->
                            // Same hand-arranged feel as the Home strip — alternating
                            // tilt by sortOrder so a category leans the same way
                            // every time you see it.
                            val tilt = if (c.sortOrder % 2 == 0) -2f else 1.5f
                            CategoryChip(
                                label = c.displayName,
                                emoji = c.emoji,
                                color = Color(c.colorHex),
                                selected = item.categoryId == c.id,
                                tilt = tilt,
                                onClick = {
                                    viewModel.setCategory(if (item.categoryId == c.id) null else c.id)
                                }
                            )
                        }
                        item { NewCollectionChip(onClick = { showCreateCollection = true }) }
                    }
                }
                if (showCreateCollection) {
                    CreateCollectionDialog(
                        onCreate = { nc ->
                            viewModel.createCollectionAndMove(nc)
                            showCreateCollection = false
                        },
                        onDismiss = { showCreateCollection = false }
                    )
                }

                Spacer(Modifier.height(24.dp))
                TagsRow(
                    tags = state.tags.map { it.name },
                    accent = accent,
                    onAdd = { tag ->
                        viewModel.addTag(tag)
                        val clean = tag.trim().trimStart('#').trim()
                        if (clean.isNotBlank() && clean.length <= 24) {
                            scope.launch {
                                val r = snackbarHostState.showSnackbar(
                                    message = ctx.getString(R.string.detail_tag_added),
                                    actionLabel = ctx.getString(R.string.detail_undo),
                                    duration = SnackbarDuration.Short
                                )
                                if (r == SnackbarResult.ActionPerformed) viewModel.removeTag(clean)
                            }
                        }
                    },
                    onRemove = { tag ->
                        viewModel.removeTag(tag)
                        scope.launch {
                            val r = snackbarHostState.showSnackbar(
                                message = ctx.getString(R.string.detail_tag_removed),
                                actionLabel = ctx.getString(R.string.detail_undo),
                                duration = SnackbarDuration.Short
                            )
                            if (r == SnackbarResult.ActionPerformed) viewModel.addTag(tag)
                        }
                    },
                    onOpenTag = onOpenTag
                )

                Spacer(Modifier.height(24.dp))
                NotesEditor(
                    initial = item.notes.orEmpty(),
                    onCommit = { old, new ->
                        viewModel.updateNotes(new)
                        scope.launch {
                            val r = snackbarHostState.showSnackbar(
                                message = ctx.getString(R.string.detail_note_updated),
                                actionLabel = ctx.getString(R.string.detail_undo),
                                duration = SnackbarDuration.Short
                            )
                            if (r == SnackbarResult.ActionPerformed) viewModel.updateNotes(old)
                        }
                    }
                )

                if (item.contentType == ContentType.LINK.name && !item.ocrText.isNullOrBlank()) {
                    Spacer(Modifier.height(24.dp))
                    AboutLinkSection(item.ocrText)
                } else if (!item.ocrText.isNullOrBlank() || hasIndexableAttachments(state.attachments) || isIndexableKind(item.contentType)) {
                    Spacer(Modifier.height(24.dp))
                    val readingStates by viewModel.readingStates.collectAsStateWithLifecycle()
                    OcrTextSections(
                        itemId = item.id,
                        itemText = item.ocrText,
                        itemKind = item.contentType,
                        attachments = state.attachments,
                        autoScanEnabled = state.ocrAutoScanEnabled,
                        states = readingStates,
                        onRetry = viewModel::readTextAgain
                    )
                } else if (state.ocrAutoScanEnabled && isIndexingText(item.contentType, state.attachments)) {
                    Spacer(Modifier.height(24.dp))
                    IndexingTextSection()
                }

                Spacer(Modifier.height(48.dp))
            }
        }
    }
}

@Composable
private fun MissingSaveState(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ScreenHeading(
            title = stringResource(R.string.detail_save_unavailable),
            subtitle = stringResource(R.string.detail_may_have_been_deleted_moved),
            leading = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.detail_back))
                }
            }
        )
        Spacer(Modifier.height(48.dp))
        KeeperMascot(size = 128.dp, pose = KeeperPose.MissingSave)
        Spacer(Modifier.height(20.dp))
        Text(
            stringResource(R.string.detail_save_no_longer_available),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.detail_can_head_back_keep_browsing),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(18.dp))
        TextButton(onClick = onBack) {
            Text(stringResource(R.string.detail_back_pettibox))
        }
    }
}

/**
 * Horizontal pill-shaped action bar that sits right under the page
 * heading. Six round icon-only targets — pin / favorite / remind /
 * archive / share / delete — that mirror the long-press QuickActionSheet
 * one-to-one. Replaces the prior Material `TopAppBar.actions` row, which
 * lived in a default M3 surface and stripped the rest of the screen's
 * hand-drawn voice.
 *
 * Active states tint with primary (or error on delete); inactive states
 * use a quiet surface so the bar reads as a tool palette rather than as
 * the page header.
 */
@Composable
private fun DetailActionBar(
    isPinned: Boolean,
    isFavorite: Boolean,
    isArchived: Boolean,
    hasReminder: Boolean,
    onTogglePin: () -> Unit,
    onToggleFavorite: () -> Unit,
    onRemind: () -> Unit,
    onToggleArchive: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DetailActionButton(
            icon = if (isPinned) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
            label = if (isPinned) stringResource(R.string.detail_unpin) else stringResource(R.string.detail_pin),
            active = isPinned,
            onClick = onTogglePin
        )
        DetailActionButton(
            icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            label = if (isFavorite) stringResource(R.string.detail_loved) else stringResource(R.string.detail_love),
            active = isFavorite,
            onClick = onToggleFavorite
        )
        DetailActionButton(
            icon = Icons.Rounded.AccessTime,
            label = if (hasReminder) stringResource(R.string.detail_reminder_set) else stringResource(R.string.detail_remind),
            active = hasReminder,
            onClick = onRemind
        )
        DetailActionButton(
            icon = if (isArchived) Icons.Rounded.Unarchive else Icons.Rounded.Archive,
            label = if (isArchived) stringResource(R.string.detail_unarchive) else stringResource(R.string.detail_archive),
            active = isArchived,
            onClick = onToggleArchive
        )
        DetailActionButton(
            icon = Icons.Rounded.Share,
            label = stringResource(R.string.detail_share),
            active = false,
            onClick = onShare
        )
        DetailActionButton(
            icon = Icons.Rounded.Delete,
            label = stringResource(R.string.settings_delete_2),
            active = false,
            destructive = true,
            onClick = onDelete
        )
    }
}

@Composable
private fun DetailActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val tint = when {
        destructive -> scheme.error
        active -> scheme.primary
        else -> scheme.onSurface
    }
    val bg = when {
        active -> scheme.primary.copy(alpha = 0.14f)
        else -> scheme.surface
    }
    val border = when {
        active -> scheme.primary.copy(alpha = 0.55f)
        else -> scheme.outline.copy(alpha = 0.5f)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(18.dp))
    }
}

private data class GalleryItem(
    val uri: String,
    val kind: String,
    val attachmentId: Long? = null
)

private fun AttachmentEntity.toGalleryItem(): GalleryItem =
    GalleryItem(uri = uri, kind = kind, attachmentId = id)

@Composable
private fun AttachmentViewerDialog(
    items: List<GalleryItem>,
    index: Int,
    title: String,
    accent: Color,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
    onShare: (GalleryItem) -> Unit,
    onOpenExternally: (GalleryItem) -> Unit,
    onDelete: (GalleryItem) -> Unit
) {
    val pagerState = rememberPagerState(
        initialPage = index.coerceIn(items.indices),
        pageCount = { items.size }
    )
    val scope = rememberCoroutineScope()
    val current = items[pagerState.currentPage.coerceIn(items.indices)]
    // (current page, page count) per PDF in the pager, for the header.
    val pdfPages = remember { mutableStateMapOf<Int, Pair<Int, Int>>() }
    val header = listOfNotNull(
        pdfPages[pagerState.currentPage]
            ?.takeIf { current.contentType() == ContentType.PDF }
            ?.let { (page, count) -> stringResource(R.string.detail_page_of, page, count) },
        stringResource(R.string.detail_item_of, pagerState.currentPage + 1, items.size).takeIf { items.size > 1 }
    ).joinToString(" · ")

    LaunchedEffect(pagerState.currentPage) {
        onSelect(pagerState.currentPage)
    }

    // Full screen, edge to edge. A plain Dialog sat partly under the
    // navigation bar, which swallowed taps on Previous/Next.
    FullScreenDialog(onDismissRequest = onDismiss) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.systemBars)
                    .padding(12.dp)
            ) { page ->
                val pageItem = items[page]
                when (pageItem.contentType()) {
                    ContentType.PDF -> PdfPages(
                        uri = pageItem.uri,
                        title = title,
                        onOpenExternally = { onOpenExternally(pageItem) },
                        onPageChanged = { p, count -> pdfPages[page] = p to count },
                        // Clear the header bar, and the Previous/Next row when shown.
                        contentPadding = PaddingValues(top = 60.dp, bottom = if (items.size > 1) 72.dp else 16.dp)
                    )
                    ContentType.FILE -> PdfUnavailable(
                        onOpenExternally = { onOpenExternally(pageItem) },
                        message = stringResource(R.string.detail_file_type_opens_another_app)
                    )
                    else -> {
                        val zoom = rememberZoomState()
                        AsyncImage(
                            model = pageItem.uri,
                            contentDescription = stringResource(R.string.detail_item, title, page + 1, items.size),
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .zoomable(zoom)
                                .zoomTransform(zoom)
                        )
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.94f))
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.detail_close))
                }
                Text(
                    header,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                val type = current.contentType()
                if (type == ContentType.PDF || type == ContentType.FILE) {
                    IconButton(onClick = { onOpenExternally(current) }) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = stringResource(R.string.detail_open_another_app), tint = accent)
                    }
                }
                IconButton(onClick = { onShare(current) }) {
                    Icon(Icons.Rounded.Share, contentDescription = stringResource(R.string.detail_share_item), tint = accent)
                }
                if (current.attachmentId != null) {
                    IconButton(onClick = {
                        onDelete(current)
                    }) {
                        Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.detail_delete_item), tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
            if (items.size > 1) Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(16.dp)
            ) {
                TextButton(
                    enabled = pagerState.currentPage > 0,
                    onClick = {
                        scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                    }
                ) { Text(stringResource(R.string.detail_previous)) }
                TextButton(
                    enabled = pagerState.currentPage < items.lastIndex,
                    onClick = {
                        scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                    }
                ) { Text(stringResource(R.string.detail_next)) }
            }
        }
    }
}

@Composable
private fun AttachmentPreview(
    galleryItem: GalleryItem,
    accent: Color,
    title: String,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    // When true, this hero is a link's web preview rather than a real photo:
    // tapping opens the page, and we show an "Open link" affordance so the
    // tap target doesn't masquerade as a zoomable image.
    linkPreview: Boolean = false
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier
            .clip(RoundedCornerShape(24.dp))
            .background(accent.copy(alpha = 0.12f))
    ) {
        if (galleryItem.contentType() == ContentType.PDF) {
            PdfFirstPage(
                uri = galleryItem.uri,
                contentDescription = stringResource(R.string.detail_open, title),
                // A whole portrait page would push the rest of the detail
                // screen far down; show its top, like a photo hero.
                modifier = Modifier
                    .fillMaxSize()
                    .heightIn(min = 220.dp, max = 380.dp)
                    .clickable(onClick = onOpen)
            )
        } else {
            AsyncImage(
                model = galleryItem.uri,
                contentDescription = if (linkPreview) stringResource(R.string.detail_open_browser, title) else title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(onClick = onOpen)
            )
        }
        if (linkPreview) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(scheme.surface.copy(alpha = 0.92f))
                    .clickable(onClick = onOpen)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.detail_open_link),
                    style = MaterialTheme.typography.labelMedium,
                    color = accent,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
        ) {
            // No Share button on a link's web preview: it would share the
            // og:image URL as an EXTRA_STREAM with a text/plain mime, which
            // most targets can't consume. The detail action bar already
            // shares the link URL correctly.
            if (!linkPreview) {
                IconButton(
                    onClick = onShare,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(scheme.surface.copy(alpha = 0.92f))
                        .size(48.dp)
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = stringResource(R.string.detail_share_item), tint = scheme.primary)
                }
            }
            if (galleryItem.attachmentId != null) {
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(scheme.surface.copy(alpha = 0.92f))
                        .size(48.dp)
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.detail_delete_item), tint = scheme.error)
                }
            }
        }
    }
}

private fun GalleryItem.contentType(): ContentType =
    runCatching { ContentType.valueOf(kind) }.getOrDefault(ContentType.FILE)

/** A URI other apps can read: our private file:// paths go through the FileProvider. */
private fun grantableUri(ctx: Context, item: GalleryItem): Uri? {
    val source = Uri.parse(item.uri)
    return when (source.scheme) {
        "file" -> runCatching {
            FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", File(source.path ?: return null))
        }.getOrNull()
        else -> source
    }
}

private fun openGalleryItemExternally(ctx: Context, item: GalleryItem): OpenWith.Outcome {
    val uri = grantableUri(ctx, item) ?: return OpenWith.Outcome.NoApp
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, exactMime(ctx, uri) ?: mimeForKind(item.kind))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return OpenWith.openFile(ctx, intent)
}

/** The file's real type (so a remembered choice is per PDF / per .docx, not per "file"). */
private fun exactMime(ctx: Context, uri: Uri): String? {
    val fromResolver = runCatching { ctx.contentResolver.getType(uri) }.getOrNull()
    if (!fromResolver.isNullOrBlank() && fromResolver != "application/octet-stream") return fromResolver
    val ext = android.webkit.MimeTypeMap.getFileExtensionFromUrl(uri.toString()).lowercase()
    return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
}

private fun shareGalleryItem(ctx: Context, item: GalleryItem, title: String): Boolean {
    val shareUri = grantableUri(ctx, item) ?: return false
    val mime = mimeForKind(item.kind)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, shareUri)
        putExtra(Intent.EXTRA_SUBJECT, title)
        clipData = ClipData.newUri(ctx.contentResolver, title, shareUri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return runCatching { ctx.startActivity(Intent.createChooser(intent, ctx.getString(R.string.detail_share_item))) }.isSuccess
}

private fun mimeForKind(kind: String): String = when (
    runCatching { ContentType.valueOf(kind) }.getOrDefault(ContentType.FILE)
) {
    ContentType.IMAGE -> "image/*"
    ContentType.PDF -> "application/pdf"
    ContentType.TEXT, ContentType.NOTE -> "text/plain"
    ContentType.LINK -> "text/plain"
    ContentType.FILE -> "*/*"
}

private fun isIndexingText(kind: String, attachments: List<AttachmentEntity>): Boolean {
    val type = runCatching { ContentType.valueOf(kind) }.getOrDefault(ContentType.FILE)
    return when (type) {
        ContentType.IMAGE, ContentType.PDF -> true
        else -> attachments.any {
            val attachmentType = runCatching { ContentType.valueOf(it.kind) }.getOrDefault(ContentType.FILE)
            (attachmentType == ContentType.IMAGE || attachmentType == ContentType.PDF) && it.ocrText.isNullOrBlank()
        }
    }
}

private fun isIndexableKind(kind: String): Boolean {
    val type = runCatching { ContentType.valueOf(kind) }.getOrDefault(ContentType.FILE)
    return type == ContentType.IMAGE || type == ContentType.PDF
}

private fun hasIndexableAttachments(attachments: List<AttachmentEntity>): Boolean =
    attachments.any { isIndexableKind(it.kind) }

@Composable
private fun IndexingTextSection() {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(16.dp)
    ) {
        Text(
            stringResource(R.string.detail_indexing_text_save_search_will),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private data class OcrDocText(
    val title: String,
    val subtitle: String,
    val text: String?,
    val status: String?,
    /** Offer "Try again" (nothing found, or reading failed). */
    val retry: Boolean = false
)

/** Channel / site / description captured when a link was saved (and searchable). */
@Composable
private fun AboutLinkSection(details: String) {
    Text(
        stringResource(R.string.detail_about_link),
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
        color = MaterialTheme.colorScheme.onBackground
    )
    Spacer(Modifier.height(8.dp))
    SelectionContainer {
        Text(
            details,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                .padding(14.dp)
        )
    }
}

@Composable
private fun OcrTextSections(
    itemId: Long,
    itemText: String?,
    itemKind: String,
    attachments: List<AttachmentEntity>,
    autoScanEnabled: Boolean,
    states: Map<String, OcrStatusEntity>,
    onRetry: () -> Unit
) {
    val itemState = states[OcrStatusEntity.sourceOf(itemId, null)]
    val res = LocalContext.current.resources
    val attachmentDocs = attachments
        .filter { isIndexableKind(it.kind) }
        .mapIndexed { index, attachment ->
            val type = runCatching { ContentType.valueOf(attachment.kind) }.getOrDefault(ContentType.FILE)
            OcrDocText(
                title = stringResource(R.string.detail_ocr_numbered, stringResource(type.displayLabel()), index + 1),
                subtitle = stringResource(if (type == ContentType.PDF) R.string.detail_ocr_from_this_pdf else R.string.detail_ocr_from_this_image),
                text = attachment.ocrText,
                status = ocrStatusText(res, attachment.ocrText, autoScanEnabled, type, states[OcrStatusEntity.sourceOf(itemId, attachment.id)]),
                retry = canRetry(attachment.ocrText, states[OcrStatusEntity.sourceOf(itemId, attachment.id)])
            )
        }

    val docs = if (attachmentDocs.isNotEmpty()) {
        val hasAttachmentText = attachmentDocs.any { !it.text.isNullOrBlank() }
        // The combined card is for older saves that kept all their text together: only when there is some.
        if (hasAttachmentText || itemText.isNullOrBlank()) attachmentDocs else {
            attachmentDocs + OcrDocText(
                title = stringResource(R.string.detail_combined_extracted_text),
                subtitle = stringResource(R.string.detail_older_saves_may_store_ocr),
                text = itemText,
                status = ocrStatusText(res, itemText, autoScanEnabled, runCatching { ContentType.valueOf(itemKind) }.getOrDefault(ContentType.FILE), itemState),
                retry = canRetry(itemText, itemState)
            )
        }
    } else {
        listOf(
            OcrDocText(
                title = stringResource(R.string.detail_extracted_text),
                subtitle = stringResource(fromThisLabel(runCatching { ContentType.valueOf(itemKind) }.getOrDefault(ContentType.FILE))),
                text = itemText,
                status = ocrStatusText(res, itemText, autoScanEnabled, runCatching { ContentType.valueOf(itemKind) }.getOrDefault(ContentType.FILE), itemState),
                retry = canRetry(itemText, itemState)
            )
        )
    }

    Text(
        stringResource(R.string.detail_extracted_text),
        style = MaterialTheme.typography.titleMedium
    )
    Spacer(Modifier.height(8.dp))
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        docs.forEach { doc ->
            OcrTextSection(doc, onRetry)
        }
    }
}

/** What a file's reading came to, said plainly ([OcrStatusEntity]); without a record, the general case. */
private fun ocrStatusText(
    res: android.content.res.Resources,
    text: String?,
    autoScanEnabled: Boolean,
    type: ContentType,
    state: OcrStatusEntity?
): String? {
    val pdf = type == ContentType.PDF
    if (!text.isNullOrBlank()) {
        // There's text from before; say if the latest reading didn't go through.
        return when (state?.state) {
            OcrStatusEntity.READING -> res.getQuantityString(R.plurals.detail_ocr_reading_again, state.pagesDone, state.pagesDone)
            OcrStatusEntity.FAILED -> res.getString(if (pdf) R.string.detail_ocr_failed_again_pdf else R.string.detail_ocr_failed_again_image)
            OcrStatusEntity.UNREADABLE -> res.getString(R.string.detail_ocr_unreadable_now)
            else -> null
        }
    }
    when (state?.state) {
        OcrStatusEntity.PENDING -> return res.getString(R.string.detail_ocr_pending)
        OcrStatusEntity.READING -> return res.getQuantityString(R.plurals.detail_ocr_reading, state.pagesDone, state.pagesDone)
        OcrStatusEntity.NO_TEXT -> return res.getString(if (pdf) R.string.detail_ocr_no_text_pdf else R.string.detail_ocr_no_text_image)
        OcrStatusEntity.UNREADABLE -> return res.getString(R.string.detail_ocr_unreadable)
        OcrStatusEntity.FAILED -> return res.getString(if (pdf) R.string.detail_ocr_failed_pdf else R.string.detail_ocr_failed_image)
    }
    if (!autoScanEnabled) return res.getString(R.string.detail_ocr_off)
    return res.getString(if (pdf) R.string.detail_ocr_none_yet_pdf else R.string.detail_ocr_none_yet_image)
}

private fun canRetry(text: String?, state: OcrStatusEntity?): Boolean =
    state?.state == OcrStatusEntity.FAILED || (text.isNullOrBlank() && state?.state == OcrStatusEntity.NO_TEXT)

private fun ContentType.displayLabel(): Int = when (this) {
    ContentType.IMAGE -> R.string.content_image
    ContentType.PDF -> R.string.content_pdf
    ContentType.TEXT -> R.string.content_text
    ContentType.NOTE -> R.string.content_note
    ContentType.LINK -> R.string.content_link
    ContentType.FILE -> R.string.content_file
}

/** "From this PDF", "From this image"…: where a card's extracted text came from. */
private fun fromThisLabel(type: ContentType): Int = when (type) {
    ContentType.IMAGE -> R.string.detail_ocr_from_image
    ContentType.PDF -> R.string.detail_ocr_from_pdf
    ContentType.TEXT -> R.string.detail_ocr_from_text
    ContentType.NOTE -> R.string.detail_ocr_from_note
    ContentType.LINK -> R.string.detail_ocr_from_link
    ContentType.FILE -> R.string.detail_ocr_from_file
}

@Composable
private fun OcrTextSection(doc: OcrDocText, onRetry: () -> Unit) {
    var expanded by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    doc.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    doc.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!doc.text.isNullOrBlank()) {
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(doc.text))
                        Toast.makeText(ctx, ctx.getString(R.string.detail_extracted_text_copied), Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = stringResource(R.string.detail_copy_all_extracted_text))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        if (doc.text.isNullOrBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                KeeperMascot(size = 54.dp, pose = KeeperPose.Ocr)
                Spacer(Modifier.width(12.dp))
                Text(
                    doc.status.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
            }
            if (doc.retry) {
                TextButton(onClick = onRetry) { Text(stringResource(R.string.ocr_try_again), fontWeight = FontWeight.Bold) }
            }
        } else {
            // Text from before, with what became of the latest reading if it didn't go through.
            if (!doc.status.isNullOrBlank()) {
                // A failure (it offers Try again) reads as one; "Reading again…" is just progress.
                Text(
                    doc.status,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (doc.retry) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (doc.retry) TextButton(onClick = onRetry) { Text(stringResource(R.string.ocr_try_again), fontWeight = FontWeight.Bold) }
                Spacer(Modifier.height(6.dp))
            }
            Text(
                stringResource(R.string.detail_long_press_select_line_drag),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            SelectionContainer {
                Text(
                    doc.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = if (expanded) Int.MAX_VALUE else 6,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            }
            if (doc.text.lineSequence().count() > 6 || doc.text.length > 360) {
                androidx.compose.material3.TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) stringResource(R.string.detail_show_less) else stringResource(R.string.detail_show_all))
                }
            }
        }
    }
}

/**
 * Big-headline title that's tap-to-edit. We use [androidx.compose.foundation.text.BasicTextField]
 * (no Material container) so the visual matches the original [Text] until the
 * user focuses it. Saves on focus loss - avoids spamming the DB on every keystroke.
 *
 * A pencil icon hints at editability; a hairline underline appears on focus
 * so the user has visual confirmation they're typing.
 */
/**
 * Auto-save-with-undo plumbing for a text field. Commits the buffer when the
 * field loses focus or the screen is torn down (so an edit is never silently
 * lost on back-navigation) and reports the pre-edit value so the caller can
 * offer a one-tap Undo. The DB write runs in viewModelScope, so the commit
 * still lands even as this composable leaves composition.
 */
@Composable
private fun Modifier.commitFieldOnExit(
    current: String,
    original: String,
    onCommit: (old: String, new: String) -> Unit,
    onFocusChange: (Boolean) -> Unit = {}
): Modifier {
    val latestCurrent = rememberUpdatedState(current)
    val latestOriginal = rememberUpdatedState(original)
    val latestCommit = rememberUpdatedState(onCommit)
    var wasFocused by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose {
            if (latestCurrent.value != latestOriginal.value) {
                latestCommit.value(latestOriginal.value, latestCurrent.value)
            }
        }
    }
    return this.onFocusChanged { fs ->
        onFocusChange(fs.isFocused)
        if (wasFocused && !fs.isFocused && latestCurrent.value != latestOriginal.value) {
            latestCommit.value(latestOriginal.value, latestCurrent.value)
        }
        wasFocused = fs.isFocused
    }
}

@Composable
private fun EditableTitle(initial: String, onCommit: (old: String, new: String) -> Unit) {
    var value by androidx.compose.runtime.remember(initial) {
        androidx.compose.runtime.mutableStateOf(initial)
    }
    var focused by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary

    Column {
        Text(
            stringResource(R.string.detail_title),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Top) {
            androidx.compose.foundation.text.BasicTextField(
                value = value,
                onValueChange = { value = it },
                textStyle = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onBackground
                ),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(accent),
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
                    .let { m ->
                        // Hairline underline only when focused, so the user knows
                        // their keystrokes are landing.
                        if (focused) m.drawBehind {
                            val y = size.height
                            drawLine(
                                color = accent,
                                start = androidx.compose.ui.geometry.Offset(0f, y),
                                end = androidx.compose.ui.geometry.Offset(size.width, y),
                                strokeWidth = 2f
                            )
                        } else m
                    }
                    .commitFieldOnExit(value, initial, onCommit) { focused = it }
            )
            Icon(
                imageVector = Icons.Rounded.Edit,
                contentDescription = stringResource(R.string.detail_edit_title),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(top = 6.dp)
                    .size(18.dp)
            )
        }
    }
}

@Composable
private fun TagsRow(
    tags: List<String>,
    accent: Color,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    onOpenTag: (String) -> Unit
) {
    var input by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    var fieldFocused by remember { mutableStateOf(false) }
    // People don't always press enter — commit a typed-but-un-entered tag when
    // the field loses focus or the screen is torn down. addTag runs in
    // viewModelScope and the crossref insert IGNOREs duplicates, so a pending
    // tag lands exactly once even on back-navigation.
    val latestInput = rememberUpdatedState(input)
    val latestAdd = rememberUpdatedState(onAdd)
    DisposableEffect(Unit) {
        onDispose {
            val pending = latestInput.value.trim()
            if (pending.isNotEmpty()) latestAdd.value(pending)
        }
    }
    Column {
        Text(stringResource(R.string.detail_tags), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        if (tags.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(tags, key = { it }) { tag ->
                    // The previous chip swallowed every tap into onRemove,
                    // which made tags read like buttons that destroy
                    // themselves. Splitting the body from the trailing
                    // "✕" lets a tap on the chip navigate to the tag's
                    // drill — discovering other saves with the same tag —
                    // while keeping a small explicit remove affordance.
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(accent.copy(alpha = 0.14f))
                    ) {
                        Text(
                            "#$tag",
                            style = MaterialTheme.typography.labelLarge,
                            color = accent,
                            modifier = Modifier
                                .clickable { onOpenTag(tag) }
                                .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                        )
                        Text(
                            "✕",
                            style = MaterialTheme.typography.labelSmall,
                            color = accent.copy(alpha = 0.85f),
                            modifier = Modifier
                                .clickable { onRemove(tag) }
                                .padding(start = 2.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        androidx.compose.material3.OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            placeholder = { Text(stringResource(R.string.detail_add_tag)) },
            singleLine = true,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { fs ->
                    if (fieldFocused && !fs.isFocused) {
                        val pending = input.trim()
                        if (pending.isNotEmpty()) {
                            onAdd(pending)
                            input = ""
                        }
                    }
                    fieldFocused = fs.isFocused
                },
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                onDone = {
                    onAdd(input)
                    input = ""
                }
            ),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                imeAction = androidx.compose.ui.text.input.ImeAction.Done
            )
        )
    }
}

@Composable
private fun NotesEditor(initial: String, onCommit: (old: String, new: String) -> Unit) {
    var text by remember(initial) { mutableStateOf(initial) }
    Column {
        Text(stringResource(R.string.detail_note), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = { Text(stringResource(R.string.detail_add_thought_reminder_why_saved)) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 100.dp)
                .commitFieldOnExit(text, initial, onCommit),
            shape = RoundedCornerShape(20.dp)
        )
    }
}

/** Outlined "search collections" chip that opens the collection picker. */
@Composable
private fun CollectionFinderChip(label: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(CircleShape)
            .background(scheme.surface)
            .border(1.5.dp, scheme.primary, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp)
    ) {
        Icon(Icons.Rounded.Search, null, tint = scheme.primary, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = scheme.primary)
    }
}

/** "Edited on 2 devices": the version shown, the other one(s), and a way to pick. */
@Composable
private fun ConflictCard(conflict: SyncConflict, onUse: (String) -> Unit, onKeep: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(scheme.tertiaryContainer.copy(alpha = 0.45f))
            .padding(14.dp)
    ) {
        Text(
            stringResource(conflict.label),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = scheme.onSurface
        )
        Text(
            stringResource(R.string.detail_both_versions_were_kept_pick),
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))
        ConflictVersion(label = stringResource(R.string.detail_shown_now), value = conflict.shown.orEmpty(), action = stringResource(R.string.detail_keep), onClick = onKeep)
        conflict.others.forEach { other ->
            Spacer(Modifier.height(8.dp))
            ConflictVersion(label = stringResource(R.string.detail_other_version), value = other, action = stringResource(R.string.detail_use), onClick = { onUse(other) })
        }
    }
}

@Composable
private fun ConflictVersion(label: String, value: String, action: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                value.ifBlank { stringResource(R.string.detail_empty) },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 4,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
        TextButton(onClick = onClick) { Text(action, fontWeight = FontWeight.Bold) }
    }
}
