package com.saulhdev.feeder.ui.components

import android.content.Intent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.saulhdev.feeder.R
import com.saulhdev.feeder.data.db.models.FeedItem
import com.saulhdev.feeder.utils.RelativeTimeHelper
import com.saulhdev.feeder.utils.textDirectionFor
import kotlinx.coroutines.launch

/**
 * Discover-style card: a wide hero image, a large headline, a two-line snippet, category pills and
 * a source line. The card takes its layout direction from its own headline, so Arabic and Latin
 * articles can sit in the same list and each one reads the right way round.
 */
@Composable
fun ArticleItem(
    article: FeedItem,
    onBookmark: suspend (Boolean) -> Unit,
    onClick: () -> Unit
) {
    val content = article.toStoryCardContent()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val isRead by remember(article.article.isRead) {
        mutableStateOf(article.article.isRead)
    }
    val backgroundColor by animateColorAsState(
        targetValue = if (isRead) MaterialTheme.colorScheme.surfaceContainer
        else MaterialTheme.colorScheme.surfaceContainerHighest,
        label = "backgroundColor"
    )
    val contentColor by animateColorAsState(
        targetValue = if (isRead) MaterialTheme.colorScheme.onSurfaceVariant
        else MaterialTheme.colorScheme.onSurface,
        label = "contentColor"
    )

    val snippet = remember(article.id) {
        article.article.plainSnippet.ifBlank { plainText(article.article.description) }
    }
    val categories = remember(article.id) { article.article.categories.take(2) }
    val direction = remember(content.title, snippet) {
        textDirectionFor(content.title.ifBlank { snippet })
    }
    val hasImage = content.backgroundUrl.isNotEmpty() && !content.backgroundUrl.contains(".rss")

    CompositionLocalProvider(LocalLayoutDirection provides direction) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(
                containerColor = backgroundColor,
                contentColor = contentColor,
            ),
            onClick = onClick,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (hasImage) {
                    AsyncImage(
                        model = ImageRequest.Builder(LocalContext.current)
                            .data(content.backgroundUrl)
                            .crossfade(true)
                            .crossfade(500)
                            .build(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)),
                        contentScale = ContentScale.Crop,
                        contentDescription = ""
                    )
                }

                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = content.title,
                            modifier = Modifier.weight(1f, false),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!isRead) Badge(
                            modifier = Modifier.padding(top = 6.dp),
                        ) {
                            Text(text = stringResource(R.string.label_new))
                        }
                    }

                    if (snippet.isNotBlank()) {
                        Text(
                            text = snippet,
                            modifier = Modifier.padding(top = 6.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    if (categories.isNotEmpty()) {
                        Row(
                            modifier = Modifier.padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            categories.forEach { category ->
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    shape = RoundedCornerShape(50),
                                ) {
                                    Text(
                                        text = category,
                                        modifier = Modifier.padding(
                                            horizontal = 10.dp,
                                            vertical = 3.dp,
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(2f)
                        ) {
                            Text(
                                text = content.source.title,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = RelativeTimeHelper.getDateFormattedRelative(
                                    LocalContext.current,
                                    (article.timeMillis / 1000) - 1000
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row {
                            var bookmarked by remember(article.bookmarked) {
                                mutableStateOf(article.bookmarked)
                            }

                            FavoriteButton(bookmarked = bookmarked) {
                                scope.launch {
                                    onBookmark(!bookmarked)
                                    bookmarked = !bookmarked
                                }
                            }

                            Spacer(modifier = Modifier.size(8.dp))

                            ShareButton {
                                val intent = Intent.createChooser(
                                    Intent(Intent.ACTION_SEND).apply {
                                        putExtra(Intent.EXTRA_TEXT, content.link)
                                        putExtra(Intent.EXTRA_TITLE, content.title)
                                        type = "text/plain"
                                    },
                                    null,
                                )
                                context.startActivity(intent)
                            }
                        }
                    }
                }
            }
        }
    }
}

private val tagRegex = Regex("<[^>]*>")
private val spaceRegex = Regex("\\s+")

/** Strips markup from a feed's description when the parser gave us no plain snippet. */
private fun plainText(html: String): String =
    tagRegex.replace(html, " ").let { spaceRegex.replace(it, " ") }.trim()
