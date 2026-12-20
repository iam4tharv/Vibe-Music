package com.music.vibe.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.music.vibe.R
import com.music.vibe.data.audiobook.Audiobook
import com.music.vibe.data.model.CARD_ART_PX
import com.music.vibe.data.model.UiState
import com.music.vibe.ui.components.MessageState
import com.music.vibe.ui.components.PAGE_GUTTER
import com.music.vibe.ui.components.SearchField
import com.music.vibe.ui.components.rememberSizedArtworkRequest

/**
 * LibriVox public-domain audiobooks catalogue & search screen.
 */
@Composable
fun AudiobooksScreen(
    state: UiState<List<Audiobook>>,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenBook: (Audiobook) -> Unit,
    onRetry: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(contentPadding),
    ) {
        Text(
            text = stringResource(R.string.audiobooks),
            style = MaterialTheme.typography.displayLarge,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(
                start = PAGE_GUTTER,
                end = PAGE_GUTTER,
                top = 8.dp,
                bottom = 10.dp,
            ),
        )
        Text(
            text = stringResource(R.string.audiobooks_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = PAGE_GUTTER),
        )
        SearchField(
            query = query,
            onQueryChange = onQueryChange,
            onSubmit = onRetry,
            placeholder = stringResource(R.string.audiobooks_search_hint),
            modifier = Modifier.padding(horizontal = PAGE_GUTTER, vertical = 12.dp),
        )

        when (state) {
            UiState.Loading -> MessageState(stringResource(R.string.audiobooks_loading))
            is UiState.Error -> MessageState(
                state.message,
                actionLabel = stringResource(R.string.retry),
                onAction = onRetry,
            )
            is UiState.Success -> {
                if (state.data.isEmpty()) {
                    MessageState(stringResource(R.string.audiobooks_empty))
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        items(
                            items = state.data,
                            key = { it.id },
                            contentType = { "audiobook_row" },
                        ) { book ->
                            AudiobookRow(book = book, onClick = { onOpenBook(book) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AudiobookRow(book: Audiobook, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = PAGE_GUTTER, vertical = 8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(RoundedCornerShape(10.dp)),
        ) {
            AsyncImage(
                model = rememberSizedArtworkRequest(book.coverUrl, CARD_ART_PX),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = book.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (book.author.isNotBlank()) {
                Text(
                    text = book.author,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val meta = listOfNotNull(
                book.language?.takeIf { it.isNotBlank() },
                book.totalSeconds?.let { formatRuntime(it) },
                book.sectionCount.takeIf { it > 0 }?.let { stringResource(R.string.audiobook_chapter_count, it) },
            ).joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

internal fun formatRuntime(seconds: Long): String {
    val hours = seconds / 3_600
    val minutes = seconds % 3_600 / 60
    return when {
        hours > 0 -> "${hours}h ${minutes}m"
        minutes > 0 -> "${minutes}m"
        else -> "${seconds}s"
    }
}
