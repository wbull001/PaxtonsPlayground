package com.nuvio.tv.ui.screens.collections

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import kotlinx.coroutines.flow.flowOf
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.R
import com.nuvio.tv.data.local.PersonalCollection
import com.nuvio.tv.data.local.ProfileRecommendation
import com.nuvio.tv.data.local.SavedTitle
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.components.GridContentCard
import com.nuvio.tv.ui.components.screenBackground
import com.nuvio.tv.ui.theme.NuvioTheme

private val FavoriteRed = Color(0xFFD7262E)
private val WatchlistGold = Color(0xFFFACC15)

/**
 * Paxton's Playground: the Favorites and Watchlist tabs.
 * Each shows the active profile's saved titles in a Movies row and a TV Shows row, with the
 * profile's own 1-10 rating on the poster. Long-press a poster to take it off the list.
 */
@Composable
fun PersonalCollectionScreen(
    collection: PersonalCollection,
    onNavigateToDetail: (itemId: String, itemType: String, addonBaseUrl: String?) -> Unit,
    viewModel: PersonalCollectionsViewModel = hiltViewModel()
) {
    val items by remember(collection) { viewModel.items(collection) }.collectAsState(initial = emptyList())
    val ratings by viewModel.ratings.collectAsState()
    val recommendations by remember(collection) {
        if (collection == PersonalCollection.WATCHLIST) viewModel.recommendations
        else flowOf(emptyList<ProfileRecommendation>())
    }.collectAsState(initial = emptyList())
    // Paxton's Playground: the Favorites tab also shows family activity, your ratings and family favorites.
    val isFavorites = collection == PersonalCollection.FAVORITES
    val myRated by remember(collection) {
        if (isFavorites) viewModel.myRatedTitles else flowOf(emptyList<Pair<SavedTitle, Int>>())
    }.collectAsState(initial = emptyList())
    val family by remember(collection) {
        if (isFavorites) viewModel.family else flowOf(emptyList<com.nuvio.tv.data.local.FamilyMember>())
    }.collectAsState(initial = emptyList())
    val familyActivity by remember(collection) {
        if (isFavorites) viewModel.familyActivity else flowOf(emptyList<com.nuvio.tv.data.local.FamilyActivityItem>())
    }.collectAsState(initial = emptyList())
    val movies = remember(items) { items.filter { it.isMovie } }
    val shows = remember(items) { items.filterNot { it.isMovie } }
    val contentFocusRequester = LocalContentFocusRequester.current
    val accent = if (collection == PersonalCollection.FAVORITES) FavoriteRed else WatchlistGold
    val title = stringResource(
        if (collection == PersonalCollection.FAVORITES) R.string.pp_favorites else R.string.pp_watchlist
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(screenBackground())
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 36.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp)
        ) {
            item(key = "header") {
                CollectionHeader(title = title, accent = accent, count = items.size)
            }
            if (recommendations.isNotEmpty()) {
                item(key = "recommended") {
                    RecommendationRow(
                        recommendations = recommendations,
                        firstFocusRequester = contentFocusRequester,
                        onOpen = onNavigateToDetail,
                        onAdd = { viewModel.addToWatchlist(it) }
                    )
                }
            }
            if (items.isEmpty()) {
                item(key = "empty") {
                    EmptyCollectionCard(
                        collection = collection,
                        modifier = if (recommendations.isEmpty()) {
                            Modifier.focusRequester(contentFocusRequester)
                        } else {
                            Modifier
                        }
                    )
                }
            } else {
                if (movies.isNotEmpty()) {
                    item(key = "movies") {
                        CollectionRow(
                            label = stringResource(R.string.pp_movies),
                            titles = movies,
                            ratings = ratings,
                            firstFocusRequester = if (recommendations.isEmpty()) contentFocusRequester else null,
                            onOpen = onNavigateToDetail,
                            onRemove = { viewModel.remove(collection, it) }
                        )
                    }
                }
                if (shows.isNotEmpty()) {
                    item(key = "shows") {
                        CollectionRow(
                            label = stringResource(R.string.pp_tv_shows),
                            titles = shows,
                            ratings = ratings,
                            firstFocusRequester = if (movies.isEmpty() && recommendations.isEmpty()) {
                                contentFocusRequester
                            } else {
                                null
                            },
                            onOpen = onNavigateToDetail,
                            onRemove = { viewModel.remove(collection, it) }
                        )
                    }
                }
                item(key = "hint") {
                    Text(
                        text = stringResource(R.string.pp_long_press_to_remove),
                        style = MaterialTheme.typography.bodySmall,
                        color = NuvioTheme.colors.TextSecondary
                    )
                }
            }
            if (isFavorites) {
                if (familyActivity.isNotEmpty()) {
                    item(key = "family_activity") {
                        FamilyActivityRow(
                            activity = familyActivity,
                            onOpen = onNavigateToDetail,
                            onAdd = { viewModel.addToWatchlist(it) }
                        )
                    }
                }
                if (myRated.isNotEmpty()) {
                    item(key = "my_ratings") {
                        CollectionRow(
                            label = stringResource(R.string.pp_your_ratings),
                            titles = myRated.map { it.first },
                            ratings = ratings,
                            firstFocusRequester = null,
                            onOpen = onNavigateToDetail,
                            onRemove = {}
                        )
                    }
                }
                family.filter { it.favorites.isNotEmpty() }.forEach { member ->
                    item(key = "family_fav_${member.profileId}") {
                        CollectionRow(
                            label = stringResource(R.string.pp_family_favorites, member.name),
                            titles = member.favorites,
                            ratings = member.ratings,
                            firstFocusRequester = null,
                            onOpen = onNavigateToDetail,
                            // Long-press a family member's favorite to add it to your Watchlist.
                            onRemove = { viewModel.addToWatchlist(it) }
                        )
                    }
                }
                if (familyActivity.isNotEmpty() || family.any { it.favorites.isNotEmpty() }) {
                    item(key = "family_hint") {
                        Text(
                            text = stringResource(R.string.pp_long_press_to_add),
                            style = MaterialTheme.typography.bodySmall,
                            color = NuvioTheme.colors.TextSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionHeader(title: String, accent: Color, count: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .width(6.dp)
                .height(34.dp)
                .background(accent, RoundedCornerShape(3.dp))
        )
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = NuvioTheme.colors.TextPrimary
        )
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.titleMedium,
            color = NuvioTheme.colors.TextSecondary
        )
    }
}

@Composable
private fun CollectionRow(
    label: String,
    titles: List<SavedTitle>,
    ratings: Map<String, Int>,
    firstFocusRequester: FocusRequester?,
    onOpen: (itemId: String, itemType: String, addonBaseUrl: String?) -> Unit,
    onRemove: (SavedTitle) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "$label  ·  ${titles.size}",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = NuvioTheme.colors.TextPrimary
        )
        Spacer(modifier = Modifier.height(12.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            contentPadding = PaddingValues(vertical = 10.dp)
        ) {
            items(titles, key = { it.key }) { saved ->
                val isFirst = saved.key == titles.first().key
                Box {
                    GridContentCard(
                        item = saved.toPreview(),
                        onClick = { onOpen(saved.id, saved.type, saved.addonBaseUrl) },
                        showLabel = true,
                        focusRequester = if (isFirst) firstFocusRequester else null,
                        onLongPress = { onRemove(saved) }
                    )
                    ratings[saved.key]?.let { rating ->
                        RatingBadge(
                            rating = rating,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                        )
                    }
                }
            }
        }
    }
}

/** Other profiles' 8+ rated titles. Click to open, long-press to add to this profile's Watchlist. */
@Composable
private fun RecommendationRow(
    recommendations: List<ProfileRecommendation>,
    firstFocusRequester: FocusRequester?,
    onOpen: (itemId: String, itemType: String, addonBaseUrl: String?) -> Unit,
    onAdd: (SavedTitle) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.pp_loved_by_others),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = NuvioTheme.colors.TextPrimary
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.pp_long_press_to_add),
            style = MaterialTheme.typography.bodySmall,
            color = NuvioTheme.colors.TextSecondary
        )
        Spacer(modifier = Modifier.height(12.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            contentPadding = PaddingValues(vertical = 10.dp)
        ) {
            items(recommendations, key = { "rec:" + it.title.key }) { rec ->
                val saved = rec.title
                val isFirst = saved.key == recommendations.first().title.key
                Box {
                    GridContentCard(
                        item = saved.toPreview(),
                        onClick = { onOpen(saved.id, saved.type, saved.addonBaseUrl) },
                        showLabel = true,
                        focusRequester = if (isFirst) firstFocusRequester else null,
                        onLongPress = { onAdd(saved) }
                    )
                    RecommendedByBadge(
                        rating = rec.rating,
                        names = rec.ratedBy,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                    )
                }
            }
        }
    }
}

/** "★ 9 · Wes" (plus a count when several profiles loved it). */
@Composable
private fun RecommendedByBadge(rating: Int, names: List<String>, modifier: Modifier = Modifier) {
    val who = when {
        names.isEmpty() -> ""
        names.size == 1 -> names.first()
        else -> "${names.first()} +${names.size - 1}"
    }
    Row(
        modifier = modifier
            .background(Color(0xE60B0D16), RoundedCornerShape(50))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = "\u2605", color = WatchlistGold, fontSize = 14.sp)
        Spacer(modifier = Modifier.width(4.dp))
        Text(text = rating.toString(), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        if (who.isNotEmpty()) {
            Spacer(modifier = Modifier.width(6.dp))
            Text(text = who, color = Color(0xFFD1D5DB), fontSize = 13.sp, maxLines = 1)
        }
    }
}

/** Paxton's Playground: what the family has been watching, newest first. */
@Composable
private fun FamilyActivityRow(
    activity: List<com.nuvio.tv.data.local.FamilyActivityItem>,
    onOpen: (itemId: String, itemType: String, addonBaseUrl: String?) -> Unit,
    onAdd: (SavedTitle) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.pp_family_activity),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = NuvioTheme.colors.TextPrimary
        )
        Spacer(modifier = Modifier.height(12.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            contentPadding = PaddingValues(vertical = 10.dp)
        ) {
            items(activity, key = { "act:" + it.who + ":" + it.entry.kind + ":" + it.entry.title.key }) { item ->
                val saved = item.entry.title
                Box {
                    GridContentCard(
                        item = saved.toPreview(),
                        onClick = { onOpen(saved.id, saved.type, saved.addonBaseUrl) },
                        showLabel = true,
                        onLongPress = { onAdd(saved) }
                    )
                    ActivityBadge(
                        item = item,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                    )
                }
            }
        }
    }
}

/** "Mom · ★ 9", "Mom · Finished" or "Mom · Watching". */
@Composable
private fun ActivityBadge(item: com.nuvio.tv.data.local.FamilyActivityItem, modifier: Modifier = Modifier) {
    val rating = item.entry.rating
    val action = when (item.entry.kind) {
        com.nuvio.tv.data.local.ActivityEntry.FINISHED -> stringResource(R.string.pp_activity_finished)
        com.nuvio.tv.data.local.ActivityEntry.WATCHED -> stringResource(R.string.pp_activity_watching)
        else -> null
    }
    Row(
        modifier = modifier
            .background(Color(0xE60B0D16), RoundedCornerShape(50))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = item.who, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Spacer(modifier = Modifier.width(6.dp))
        if (rating != null) {
            Text(text = "\u2605", color = WatchlistGold, fontSize = 13.sp)
            Spacer(modifier = Modifier.width(3.dp))
            Text(text = rating.toString(), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        } else if (action != null) {
            Text(text = action, color = Color(0xFFD1D5DB), fontSize = 13.sp, maxLines = 1)
        }
    }
}

/** Gold star with the profile's own rating, drawn on the poster's top corner. */
@Composable
private fun RatingBadge(rating: Int, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .background(Color(0xE60B0D16), RoundedCornerShape(50))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = "★", color = WatchlistGold, fontSize = 15.sp)
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = rating.toString(),
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun EmptyCollectionCard(collection: PersonalCollection, modifier: Modifier = Modifier) {
    Surface(
        onClick = {},
        modifier = modifier.fillMaxWidth(0.6f),
        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x1FFFFFFF),
            focusedContainerColor = Color(0x33FFFFFF),
            contentColor = NuvioTheme.colors.TextPrimary,
            focusedContentColor = NuvioTheme.colors.TextPrimary
        )
    ) {
        Column(modifier = Modifier.padding(24.dp)) {
            Text(
                text = stringResource(R.string.pp_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(
                    if (collection == PersonalCollection.FAVORITES) R.string.pp_empty_favorites
                    else R.string.pp_empty_watchlist
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = NuvioTheme.colors.TextSecondary
            )
        }
    }
}

internal fun SavedTitle.toPreview(): MetaPreview = MetaPreview(
    id = id,
    type = ContentType.fromString(type),
    rawType = type,
    name = name,
    poster = poster,
    posterShape = PosterShape.POSTER,
    background = background,
    logo = logo,
    description = null,
    releaseInfo = releaseInfo,
    imdbRating = null,
    genres = emptyList()
)
