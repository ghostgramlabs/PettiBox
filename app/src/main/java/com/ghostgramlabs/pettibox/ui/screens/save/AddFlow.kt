package com.ghostgramlabs.pettibox.ui.screens.save

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghostgramlabs.pettibox.R
import com.ghostgramlabs.pettibox.ui.theme.isLightTheme

/**
 * What the in-app "+" is showing. Opened from inside a collection it carries
 * that collection's id, so the Save sheet starts with it already picked.
 */
class AddFlowState internal constructor(
    pendingShare: MutableState<IncomingShare?>,
    categoryId: MutableState<String?>
) {
    internal var pendingShare by pendingShare
    internal var categoryId by categoryId
    internal var showChooser by mutableStateOf(false)
    internal var showLink by mutableStateOf(false)

    fun openChooser(categoryId: String? = null) {
        this.categoryId = categoryId
        showChooser = true
    }

    fun openNote() {
        categoryId = null
        pendingShare = IncomingShare()
    }

    fun openLink() {
        categoryId = null
        showLink = true
    }

    internal fun share(share: IncomingShare) {
        pendingShare = share.copy(categoryId = categoryId)
    }
}

@Composable
fun rememberAddFlowState(): AddFlowState {
    // Saveable so an open Save sheet survives rotation instead of vanishing,
    // and the collection is still known when a photo or file picker returns.
    val pendingShare = rememberSaveable(stateSaver = IncomingShare.Saver) { mutableStateOf<IncomingShare?>(null) }
    val categoryId = rememberSaveable { mutableStateOf<String?>(null) }
    return remember { AddFlowState(pendingShare, categoryId) }
}

/**
 * Manual add: the chooser, the link sheet, the system pickers and the Save
 * sheet they all end in. Keep it composed for as long as the screen is, or a
 * picker's result has nowhere to land. [chooserTitle] null = "Add to your shelf".
 */
@Composable
fun AddFlow(
    state: AddFlowState,
    onOpenItem: (Long) -> Unit,
    chooserTitle: String? = null
) {
    val ctx = LocalContext.current
    val pickImages = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = 10)
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) state.share(IncomingShare(imageUris = uris, mimeType = "image/*"))
    }
    // Several files at once (e.g. a batch of PDFs) become one save; the
    // Save sheet types each file from the file itself.
    val pickFile = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            // Take a persistable read grant so SaveSheet can ingest the files
            // even if the user navigates away first.
            uris.forEach { uri ->
                runCatching {
                    ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            val mime = if (uris.size == 1) ctx.contentResolver.getType(uris.first()) else null
            state.share(IncomingShare(fileUris = uris, mimeType = mime))
        }
    }

    state.pendingShare?.let { share ->
        SaveSheet(
            incoming = share,
            onDismiss = { state.pendingShare = null },
            onSaved = { state.pendingShare = null },
            onOpenExisting = { id ->
                state.pendingShare = null
                onOpenItem(id)
            }
        )
    }

    if (state.showChooser) {
        AddChooserSheet(
            title = chooserTitle ?: stringResource(R.string.home_add_shelf_2),
            onDismiss = { state.showChooser = false },
            onPickNote = {
                state.showChooser = false
                state.share(IncomingShare())
            },
            onPickLink = {
                state.showChooser = false
                state.showLink = true
            },
            onPickPaste = {
                state.showChooser = false
                // Manual one-tap "direct copy to PettiBox": read the
                // primary clip, route URLs to a LINK save and anything
                // else to a NOTE — both via the existing SaveSheet so
                // the user can still tweak title/category before
                // committing. Reading happens on tap, not on chooser
                // open, so we don't trigger the Android 12+ "pasted
                // from clipboard" toast for users who didn't pick this.
                val text = readClipboardText(ctx)?.trim().orEmpty()
                if (text.isBlank()) {
                    Toast.makeText(ctx, ctx.getString(R.string.home_nothing_clipboard_save), Toast.LENGTH_SHORT).show()
                } else {
                    val isUrl = text.startsWith("http://", ignoreCase = true) ||
                        text.startsWith("https://", ignoreCase = true)
                    state.share(
                        IncomingShare(
                            text = text,
                            urls = if (isUrl) listOf(text) else emptyList(),
                            mimeType = "text/plain"
                        )
                    )
                }
            },
            onPickImage = {
                state.showChooser = false
                pickImages.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onPickFile = {
                state.showChooser = false
                pickFile.launch(arrayOf("*/*"))
            }
        )
    }

    if (state.showLink) {
        AddLinkSheet(
            initial = clipboardUrl(ctx).orEmpty(),
            onDismiss = { state.showLink = false },
            onConfirm = { url ->
                state.showLink = false
                state.share(IncomingShare(text = url, urls = listOf(url), mimeType = "text/plain"))
            }
        )
    }
}

/** The persimmon "+", the same on Home and inside a collection. */
@Composable
fun AddFab(contentDescription: String, onClick: () -> Unit) {
    // Squircle shape is SHARED across both themes (same geometry
    // rule as the nav dock) so they match. Only the lift differs as
    // per-mode treatment: a flat 3 dp paper-cut in light, the
    // floatier default 6 dp in dark. Persimmon identity kept.
    val light = isLightTheme()
    FloatingActionButton(
        onClick = onClick,
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shape = RoundedCornerShape(20.dp),
        elevation = FloatingActionButtonDefaults.elevation(
            defaultElevation = if (light) 3.dp else 6.dp,
            pressedElevation = if (light) 6.dp else 12.dp
        )
    ) { Icon(Icons.Rounded.Add, contentDescription = contentDescription) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddChooserSheet(
    title: String,
    onDismiss: () -> Unit,
    onPickNote: () -> Unit,
    onPickLink: () -> Unit,
    onPickPaste: () -> Unit,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        // Was Color.Transparent, which left the title + rows floating on the
        // dimmed app with no panel behind them. A solid paper panel (matching
        // the other sheets) makes it read as one cohesive popup; the rows use
        // the brighter `surface` so they still lift off it.
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 4.dp, bottom = 20.dp)
                .navigationBarsPadding()
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.home_pick_what_youre_saving),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
            ChooserRow(
                icon = Icons.Rounded.EditNote,
                title = stringResource(R.string.content_note),
                subtitle = stringResource(R.string.home_jot_quick_thought),
                onClick = onPickNote
            )
            Spacer(Modifier.height(8.dp))
            ChooserRow(
                icon = Icons.Rounded.Link,
                title = stringResource(R.string.content_link),
                subtitle = stringResource(R.string.home_paste_url_well_fetch_title),
                onClick = onPickLink
            )
            Spacer(Modifier.height(8.dp))
            // One-tap clipboard import — sits next to Link/Note since it
            // routes to whichever fits what's on the clipboard. Saves a
            // detour through the Link dialog or the Note paste-keyboard
            // dance, and is the manual replacement for the auto-capture
            // flow that was removed.
            ChooserRow(
                icon = Icons.Rounded.ContentPaste,
                title = stringResource(R.string.home_paste),
                subtitle = stringResource(R.string.home_save_whatevers_clipboard),
                onClick = onPickPaste
            )
            Spacer(Modifier.height(8.dp))
            ChooserRow(
                icon = Icons.Rounded.Image,
                title = stringResource(R.string.home_picture),
                subtitle = stringResource(R.string.home_gallery),
                onClick = onPickImage
            )
            Spacer(Modifier.height(8.dp))
            ChooserRow(
                icon = Icons.Rounded.AttachFile,
                title = stringResource(R.string.content_file),
                subtitle = stringResource(R.string.home_pdf_document_anything),
                onClick = onPickFile
            )
        }
    }
}

@Composable
private fun ChooserRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(scheme.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp)
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(scheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = scheme.onSurface
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddLinkSheet(
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember { mutableStateOf(initial) }
    val trimmed = text.trim()
    val isValid = trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 4.dp, bottom = 20.dp)
                .navigationBarsPadding()
        ) {
            Text(
                stringResource(R.string.shortcut_link_long),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.home_paste_url_well_fetch_title_2),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text("https://...") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            )
            if (initial.isNotBlank() && initial == text) {
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.home_pulled_clipboard),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(20.dp))
            Row(
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) }
                Spacer(Modifier.width(8.dp))
                Button(
                    enabled = isValid,
                    onClick = { onConfirm(trimmed) },
                    shape = RoundedCornerShape(12.dp)
                ) { Text(stringResource(R.string.settings_save), fontWeight = FontWeight.Bold) }
            }
        }
    }
}

private fun clipboardUrl(ctx: Context): String? {
    val text = readClipboardText(ctx)?.trim().orEmpty()
    if (text.isBlank()) return null
    val starts = text.startsWith("http://", ignoreCase = true) ||
        text.startsWith("https://", ignoreCase = true)
    return if (starts) text else null
}

/**
 * One-shot read of the primary clip, used by the manual Add-Link sheet
 * to pre-fill the URL field. Triggers the Android 12+ system "PettiBox
 * pasted from clipboard" toast — fine here because the user just
 * actively opened the link-add flow themselves.
 */
private fun readClipboardText(ctx: Context): String? {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager ?: return null
    return runCatching {
        cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
    }.getOrNull()
}
