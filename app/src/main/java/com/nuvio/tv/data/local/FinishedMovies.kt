package com.nuvio.tv.data.local

import com.nuvio.tv.domain.model.WatchProgress
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.Collections

/**
 * Paxton's Playground: reports when a profile finishes a movie, so the UI can take it off that
 * profile's Watchlist and ask for a rating. Reported once per movie and profile per app session.
 */
object FinishedMovies {

    /**
     * [fromPlayer] is true only when the player itself just finished the movie. [isEpisode] marks
     * an episode of a show; [title] is then the show, and only the activity log uses it.
     */
    data class Event(
        val title: SavedTitle,
        val profileId: Int,
        val fromPlayer: Boolean = false,
        val isEpisode: Boolean = false
    )

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 16)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    private val reported = Collections.synchronizedSet(HashSet<String>())

    fun report(progress: WatchProgress, profileId: Int, fromPlayer: Boolean = false) {
        val isEpisode = progress.season != null || progress.episode != null ||
            !PersonalCollectionsStore.isMovie(progress.contentType)
        val title = SavedTitle(
            id = progress.contentId,
            type = progress.contentType,
            name = progress.name,
            poster = progress.poster,
            background = progress.backdrop,
            logo = progress.logo
        )
        if (title.id.isBlank()) return
        if (reported.add("$profileId|${title.key}|$fromPlayer")) {
            _events.tryEmit(Event(title, profileId, fromPlayer, isEpisode))
        }
    }
}
