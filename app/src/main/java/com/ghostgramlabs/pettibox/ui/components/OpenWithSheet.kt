package com.ghostgramlabs.pettibox.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.ghostgramlabs.pettibox.R
import com.ghostgramlabs.pettibox.util.OpenWith

/**
 * Pick the app a saved link or file opens in, and optionally remember it —
 * per website for links, per file type for files. The remember box starts
 * ticked: asking every time is what people asked us to stop doing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenWithSheet(
    request: OpenWith.Request,
    onPick: (target: OpenWith.Target, remember: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var remember by rememberSaveable { mutableStateOf(true) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = scheme.background,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        LazyColumn(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
        ) {
            item {
                Text(
                    stringResource(R.string.detail_open_2),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                    color = scheme.onBackground
                )
                request.subject?.let { subject ->
                    Spacer(Modifier.height(4.dp))
                    Text(
                        subject,
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(10.dp))
            }
            items(request.targets, key = { it.component.flattenToString() }) { target ->
                val bitmap = remember(target.component) {
                    runCatching { target.icon?.toBitmap(96, 96)?.asImageBitmap() }.getOrNull()
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onPick(target, remember && request.key != null) }
                        .padding(vertical = 10.dp, horizontal = 4.dp)
                ) {
                    if (bitmap != null) {
                        Image(bitmap, contentDescription = null, modifier = Modifier.size(36.dp))
                    } else {
                        Spacer(Modifier.size(36.dp))
                    }
                    Spacer(Modifier.width(14.dp))
                    Text(
                        target.label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = scheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            if (request.key != null) {
                item {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { remember = !remember }
                            .padding(vertical = 2.dp)
                    ) {
                        Checkbox(checked = remember, onCheckedChange = { remember = it })
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (request.isLink) stringResource(R.string.open_with_remember_site, request.subject.orEmpty())
                                else stringResource(R.string.open_with_remember_type),
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurface
                            )
                            Text(
                                stringResource(R.string.open_with_change_later),
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}
