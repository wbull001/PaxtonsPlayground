package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.tmdb.PpMovieFacts
import com.nuvio.tv.core.tmdb.PpMovieFactsService
import com.nuvio.tv.data.local.PersonalCollectionsStore
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Paxton's Playground extras shown on top of the player:
 * - a heads-up when a movie has a scene during or after the credits
 * - a "Not available yet" screen when the "movie" is really a trailer or a clip
 */
data class PpPlayerExtras(
    val afterCreditsAlertVisible: Boolean = false,
    val creditsSceneIsDuring: Boolean = false,
    val notAvailable: PpNotAvailable? = null
)

data class PpNotAvailable(
    val fileMinutes: Int,
    val runtimeMinutes: Int,
    val digitalRelease: LocalDate?,
    val comingLater: Boolean
)

/** A file this much shorter than the real runtime is not the movie (extended cuts run longer). */
private const val PP_SHORT_FILE_MARGIN_MINUTES = 15
/** Nothing under this length is ever the full movie. */
private const val PP_NEVER_A_MOVIE_MINUTES = 10
/** Short films are left alone: the check only runs for features at least this long. */
private const val PP_MIN_RUNTIME_TO_CHECK_MINUTES = 40
private const val PP_CREDITS_ALERT_SHOW_MS = 12_000L
private const val PP_AFTER_CREDITS_LEAD_MS = 7L * 60L * 1000L
private const val PP_DURING_CREDITS_LEAD_MS = 9L * 60L * 1000L

private fun PlayerRuntimeController.ppIsMovie(): Boolean =
    currentSeason == null && currentEpisode == null &&
        PersonalCollectionsStore.isMovie(contentType.orEmpty())

/** Called from both progress loops (ExoPlayer and libmpv) on every tick. */
internal fun PlayerRuntimeController.ppOnProgressTick(positionMs: Long, durationMs: Long) {
    val streamKey = currentStreamUrl
    if (ppExtrasStreamKey != streamKey) {
        // A new source: check it again from scratch.
        ppExtrasStreamKey = streamKey
        ppAfterCreditsAlertShown = false
        ppShortFileChecked = false
        ppExtras.value = PpPlayerExtras()
    }
    if (!ppIsMovie() || _playbackTimeline.value.isLive) return

    val facts = ppFacts
    if (facts == null) {
        ppLoadFacts()
        return
    }

    if (!ppShortFileChecked && hasRenderedFirstFrame && durationMs > 0L && positionMs >= 1_500L) {
        ppShortFileChecked = true
        ppCheckShortFile(facts, maxOf(durationMs, lastKnownDuration))
    }

    if (facts.hasCreditsScene && !ppAfterCreditsAlertShown && durationMs > 0L &&
        ppExtras.value.notAvailable == null
    ) {
        val remaining = durationMs - positionMs
        val lead = if (facts.hasDuringCreditsScene) PP_DURING_CREDITS_LEAD_MS else PP_AFTER_CREDITS_LEAD_MS
        val creditsRolling = _uiState.value.activeSkipInterval?.type?.trim()?.lowercase()
            ?.let { it.contains("credit") || it == "outro" || it == "ed" } == true
        if (creditsRolling || remaining in 1L..lead) {
            ppAfterCreditsAlertShown = true
            ppShowCreditsAlert(during = facts.hasDuringCreditsScene && !facts.hasAfterCreditsScene)
        }
    }
}

private fun PlayerRuntimeController.ppLoadFacts() {
    if (ppFactsJob?.isActive == true || ppFactsLoaded) return
    val service = PpMovieFactsService.instance ?: return
    val id = contentId?.takeIf { it.isNotBlank() } ?: return
    ppFactsJob = scope.launch {
        ppFacts = runCatching { service.factsFor(id) }.getOrNull()
        // Even a failed lookup counts, so a missing TMDB entry isn't retried every tick.
        ppFactsLoaded = true
    }
}

private fun PlayerRuntimeController.ppCheckShortFile(facts: PpMovieFacts, durationMs: Long) {
    val runtime = facts.runtimeMinutes ?: return
    if (runtime < PP_MIN_RUNTIME_TO_CHECK_MINUTES) return
    val fileMinutes = (durationMs / 60_000L).toInt()
    val tooShort = fileMinutes < PP_NEVER_A_MOVIE_MINUTES ||
        fileMinutes < runtime - PP_SHORT_FILE_MARGIN_MINUTES
    if (!tooShort) return

    // Stop it before it saves progress or counts as watched.
    stopWatchProgressSaving()
    setPlaybackPaused(true)
    _uiState.update { it.copy(showControls = false) }
    ppExtras.update {
        it.copy(
            afterCreditsAlertVisible = false,
            notAvailable = PpNotAvailable(
                fileMinutes = fileMinutes,
                runtimeMinutes = runtime,
                digitalRelease = facts.digitalRelease,
                comingLater = facts.isComingLater()
            )
        )
    }
}

private fun PlayerRuntimeController.ppShowCreditsAlert(during: Boolean) {
    ppExtras.update { it.copy(afterCreditsAlertVisible = true, creditsSceneIsDuring = during) }
    scope.launch {
        delay(PP_CREDITS_ALERT_SHOW_MS)
        ppExtras.update { it.copy(afterCreditsAlertVisible = false) }
    }
}

/** The viewer chose another source from the "Not available yet" screen. */
internal fun PlayerRuntimeController.ppDismissNotAvailable() {
    ppExtras.update { it.copy(notAvailable = null) }
}
