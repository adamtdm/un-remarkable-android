package com.unremarkable.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.unremarkable.core.cloud.CompanionSearchResult
import com.unremarkable.core.model.DocumentItem

data class SnippetSegment(
    val text: String,
    val highlighted: Boolean
)

/**
 * Splits a companion search snippet containing `<mark>…</mark>` tags into plain and highlighted segments.
 */
fun parseMarkedSnippetSegments(snippet: String): List<SnippetSegment> {
    if (snippet.isEmpty()) return emptyList()
    val regex = Regex("<mark>(.*?)</mark>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    val segments = mutableListOf<SnippetSegment>()
    var cursor = 0
    for (match in regex.findAll(snippet)) {
        if (match.range.first > cursor) {
            segments.add(SnippetSegment(snippet.substring(cursor, match.range.first), highlighted = false))
        }
        val inner = match.groupValues[1]
        if (inner.isNotEmpty()) {
            segments.add(SnippetSegment(inner, highlighted = true))
        }
        cursor = match.range.last + 1
    }
    if (cursor < snippet.length) {
        segments.add(SnippetSegment(snippet.substring(cursor), highlighted = false))
    }
    return segments
}

fun buildHighlightedSnippet(
    snippet: String,
    highlightBackground: Color,
    highlightForeground: Color
): AnnotatedString = buildAnnotatedString {
    val clean = snippet.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
    for (seg in parseMarkedSnippetSegments(clean)) {
        if (seg.highlighted) {
            withStyle(
                SpanStyle(
                    background = highlightBackground,
                    color = highlightForeground,
                    fontWeight = FontWeight.SemiBold
                )
            ) {
                append(seg.text)
            }
        } else {
            append(seg.text)
        }
    }
}

@Composable
fun CompanionSearchResultsList(
    query: String,
    results: List<CompanionSearchResult>,
    isSearching: Boolean,
    errorMessage: String?,
    unreachableBanner: String?,
    docsById: Map<String, DocumentItem>,
    onOpenResult: (CompanionSearchResult, DocumentItem?) -> Unit,
    modifier: Modifier = Modifier
) {
    val highlightBg = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
    val highlightFg = MaterialTheme.colorScheme.onSurface

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (!unreachableBanner.isNullOrBlank()) {
            item(key = "unreachable_banner") {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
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
        }

        item(key = "header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isSearching) "Searching companion..." else "Full-text results (${results.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (isSearching) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                }
            }
        }

        if (!errorMessage.isNullOrBlank() && results.isEmpty() && !isSearching) {
            item(key = "error") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else if (results.isEmpty() && !isSearching) {
            item(key = "empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = "No full-text matches for \"$query\"",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Try another keyword across titles, typed text, PDFs, or converted handwriting.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            itemsIndexed(
                items = results,
                key = { idx, item -> "${item.docId}:${item.pageIdx}:$idx" }
            ) { _, item ->
                val matchedDoc = docsById[item.docId]
                val annotatedSnippet = remember(item.snippet, highlightBg, highlightFg) {
                    buildHighlightedSnippet(item.snippet, highlightBg, highlightFg)
                }
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenResult(item, matchedDoc) }
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = item.title.ifBlank { matchedDoc?.visibleName ?: "Untitled" },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "p. ${item.pageIdx + 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                            if (matchedDoc != null) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = "Open at page",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        if (annotatedSnippet.isNotEmpty()) {
                            Text(
                                text = annotatedSnippet,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        val subtitleParts = buildList {
                            if (item.fileType.isNotBlank()) add(item.fileType.uppercase())
                            if (matchedDoc == null) add("Not synced locally")
                        }
                        if (subtitleParts.isNotEmpty()) {
                            Text(
                                text = subtitleParts.joinToString(" • "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                            )
                        }
                    }
                }
            }
        }
    }
}
