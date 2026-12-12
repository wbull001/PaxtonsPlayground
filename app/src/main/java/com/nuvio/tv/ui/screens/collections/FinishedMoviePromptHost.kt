package com.nuvio.tv.ui.screens.collections

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import com.nuvio.tv.R
import com.nuvio.tv.core.player.PlayerWindowBackdrop
import com.nuvio.tv.core.tracking.buildTrackingMediaReference
import com.nuvio.tv.data.local.FinishedMovies
import com.nuvio.tv.data.local.SavedTitle
import com.nuvio.tv.ui.components.StarfieldVisibility
import com.nuvio.tv.ui.screens.detail.RatingDialog
import com.nuvio.tv.ui.screens.detail.rememberRatingState

/**
 * Paxton's Playground: when a movie finishes, take it off the profile's Watchlist and, once the
 * player has closed, ask how the profile would rate it. Place once in the activity's root.
 */
@Composable
fun FinishedMoviePromptHost(viewModel: PersonalCollectionsViewModel = hiltViewModel()) {
    var pending by remember { mutableStateOf<SavedTitle?>(null) }

    LaunchedEffect(Unit) {
        FinishedMovies.events.collect { event ->
            viewModel.recordFinished(event)
            // Episodes only go to the activity log: no Watchlist change, no rating question.
            if (event.isEpisode) return@collect
            viewModel.onMovieFinished(event)
            // Only ask about movies the player just finished, not ones a sync marked watched.
            if (event.fromPlayer && viewModel.shouldAskForRating(event)) {
                pending = event.title
            }
        }
    }

    val title = pending ?: return
    // Wait until the player has closed before showing the question.
    if (!StarfieldVisibility.routeAllowed || PlayerWindowBackdrop.isTransparentRequested) return

    val media = remember(title.key) {
        buildTrackingMediaReference(
            contentType = title.type,
            parentMetaId = title.id,
            title = title.name,
            releaseInfo = title.releaseInfo
        ).copy(posterUrl = title.poster)
    }
    val state by rememberRatingState(media)
    RatingDialog(
        media = media,
        title = title.name,
        state = state,
        onDismiss = { pending = null },
        subtitle = stringResource(R.string.pp_finished_movie_subtitle)
    )
}
