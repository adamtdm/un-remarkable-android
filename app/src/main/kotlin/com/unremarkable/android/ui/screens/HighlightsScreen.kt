package com.unremarkable.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.unremarkable.core.cloud.CompanionHighlight
import com.unremarkable.core.cloud.CompanionHighlightBook
import com.unremarkable.core.model.DocumentItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HighlightsScreen(
    books: List<CompanionHighlightBook>,
    documents: List<DocumentItem>,
    isRefreshing: Boolean,
    unreachableBanner: String? = null,
    hasSideRail: Boolean = false,
    onRefresh: () -> Unit,
    onOpenDocumentAtPage: (DocumentItem, Int) -> Unit,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }

    var filterQuery by remember { mutableStateOf("") }
    val docsById = remember(documents) { documents.associateBy { it.id } }

    val filteredBooks = remember(books, filterQuery) {
        val q = filterQuery.trim()
        if (q.isEmpty()) {
            books.filter { it.highlights.isNotEmpty() }
        } else {
            books.mapNotNull { book ->
                val titleMatches = book.title.contains(q, ignoreCase = true)
                val matchedHighlights = if (titleMatches) {
                    book.highlights
                } else {
                    book.highlights.filter { it.text.contains(q, ignoreCase = true) }
                }
                if (matchedHighlights.isEmpty()) null else book.copy(highlights = matchedHighlights)
            }
        }
    }

    val totalHighlights = remember(filteredBooks) { filteredBooks.sumOf { it.highlights.size } }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                title = {
                    Column {
                        Text(
                            text = "Highlights",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "$totalHighlights highlights across ${filteredBooks.size} ${if (filteredBooks.size == 1) "book" else "books"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onRefresh, enabled = !isRefreshing) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh highlights")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                ),
                windowInsets = if (hasSideRail) WindowInsets.statusBars else TopAppBarDefaults.windowInsets
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
        modifier = modifier
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (!unreachableBanner.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = unreachableBanner,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            OutlinedTextField(
                value = filterQuery,
                onValueChange = { filterQuery = it },
                placeholder = { Text("Filter highlights or book titles...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (filterQuery.isNotEmpty()) {
                        IconButton(onClick = { filterQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear filter")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )

            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                if (filteredBooks.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.FormatQuote,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier.size(40.dp)
                            )
                            Text(
                                text = if (filterQuery.isNotBlank()) "No matching highlights" else "No highlights yet",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = if (filterQuery.isNotBlank()) {
                                    "Try clearing your filter."
                                } else {
                                    "Highlights from your companion library will appear here."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(filteredBooks, key = { it.docId }) { book ->
                            val matchedDoc = docsById[book.docId]
                            HighlightBookCard(
                                book = book,
                                matchedDoc = matchedDoc,
                                onOpenHighlight = { highlight ->
                                    if (matchedDoc != null) {
                                        onOpenDocumentAtPage(matchedDoc, highlight.resolvedPageIndex)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HighlightBookCard(
    book: CompanionHighlightBook,
    matchedDoc: DocumentItem?,
    onOpenHighlight: (CompanionHighlight) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.MenuBook,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = book.title.ifBlank { matchedDoc?.visibleName ?: "Untitled" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${book.highlights.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            book.highlights.forEachIndexed { idx, hl ->
                if (idx > 0) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                        modifier = Modifier.padding(horizontal = 14.dp)
                    )
                }
                val stripeColor = remember(hl.color) { parseHighlightColor(hl.color) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = matchedDoc != null) { onOpenHighlight(hl) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Box(
                        modifier = Modifier
                            .width(4.dp)
                            .heightIn(min = 24.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(stripeColor)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = hl.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "p. ${hl.resolvedPageIndex + 1}${if (matchedDoc != null) " ↗" else ""}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                            if (matchedDoc == null) {
                                Text(
                                    text = "Not synced locally",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun parseHighlightColor(raw: String): Color {
    val trimmed = raw.trim().lowercase()
    val rgbaMatch = Regex("""rgba?\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)""").find(trimmed)
    if (rgbaMatch != null) {
        val r = rgbaMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 255) ?: 250
        val g = rgbaMatch.groupValues[2].toIntOrNull()?.coerceIn(0, 255) ?: 204
        val b = rgbaMatch.groupValues[3].toIntOrNull()?.coerceIn(0, 255) ?: 21
        return Color(r, g, b)
    }
    return when {
        trimmed.contains("pink") || trimmed.contains("magenta") -> Color(0xFFF472B6)
        trimmed.contains("green") -> Color(0xFF4ADE80)
        trimmed.contains("blue") || trimmed.contains("cyan") -> Color(0xFF60A5FA)
        trimmed.contains("orange") || trimmed.contains("red") -> Color(0xFFFB923C)
        else -> Color(0xFFFACC15)
    }
}
