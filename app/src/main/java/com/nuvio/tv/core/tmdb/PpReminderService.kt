package com.nuvio.tv.core.tmdb

import android.util.Log
import com.nuvio.tv.data.local.PersonalCollection
import com.nuvio.tv.data.local.PersonalCollectionsStore
import com.nuvio.tv.data.local.PpReminderNews
import com.nuvio.tv.data.local.PpReminderStore
import com.nuvio.tv.data.remote.api.TmdbApi
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What the reminders need to know about a show: whether it is over and its newest aired episode. */
data class PpShowInfo(
    val ended: Boolean,
    val latestAired: LocalDate?,
    val latestSeason: Int?,
    val latestEpisode: Int?
)

/**
 * Paxton's Playground: checks a profile's "Remind me" list.
 * - A movie is ready when it can be streamed (the same date that turns its Play button on).
 * - A show is ready when an episode newer than the last one it knew about has aired.
 * Each find goes on the profile's Watchlist and into the pop-up on Home. Movie reminders end once
 * they fire; show reminders stay on for the next episode until the profile turns them off.
 */
@Singleton
class PpReminderService @Inject constructor(
    private val store: PpReminderStore,
    private val collections: PersonalCollectionsStore,
    private val factsService: PpMovieFactsService,
    private val tmdbApi: TmdbApi,
    private val tmdbService: TmdbService
) {
    private val showCache = ConcurrentHashMap<String, Pair<PpShowInfo, Long>>()
    private val checkLock = Mutex()

    /** The show's status by its IMDb id (tt…) or TMDB id (tmdb:123), or null if it can't be looked up. */
    suspend fun showInfo(showId: String): PpShowInfo? {
        val id = showId.trim()
        if (id.isEmpty()) return null
        showCache[id]?.let { (info, fetchedAt) ->
            if (System.currentTimeMillis() - fetchedAt < SHOW_CACHE_MS) return info
        }
        val apiKey = tmdbService.apiKey()
        if (apiKey.isBlank()) return null
        val tmdbId = resolveShowTmdbId(id) ?: return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val details = tmdbApi.getTvDetails(tmdbId, apiKey).body() ?: return@runCatching null
                val today = LocalDate.now()
                val last = details.lastEpisodeToAir
                val lastDate = parseDate(last?.airDate) ?: parseDate(details.lastAirDate)
                val aired = lastDate?.takeIf { !it.isAfter(today) }
                val status = details.status.orEmpty().lowercase()
                PpShowInfo(
                    ended = status == "ended" || status == "canceled" || status == "cancelled",
                    latestAired = aired,
                    latestSeason = last?.seasonNumber?.takeIf { aired != null },
                    latestEpisode = last?.episodeNumber?.takeIf { aired != null }
                )
            }.onFailure { Log.w(TAG, "Show lookup failed for $id", it) }
                .getOrNull()
                ?.also { showCache[id] = it to System.currentTimeMillis() }
        }
    }

    /** Checks one profile's reminders. Returns how many new things it found. */
    suspend fun check(profileId: Int): Int = checkLock.withLock {
        val reminders = store.remindersFor(profileId)
        if (reminders.isEmpty()) return@withLock 0
        val today = LocalDate.now()
        val now = System.currentTimeMillis()
        val news = mutableListOf<PpReminderNews>()
        val finishedMovies = mutableSetOf<String>()
        val newAirDates = mutableMapOf<String, String>()

        for (reminder in reminders) {
            val title = reminder.title
            if (PersonalCollectionsStore.isMovie(title.type)) {
                val facts = runCatching { factsService.factsFor(title.id) }.getOrNull() ?: continue
                if (facts.streamingLock(today) == null) {
                    news += PpReminderNews(title = title, kind = PpReminderNews.KIND_MOVIE, foundAt = now)
                    finishedMovies += title.key
                }
            } else {
                showCache.remove(title.id.trim())
                val info = showInfo(title.id) ?: continue
                val latest = info.latestAired ?: continue
                val known = parseDate(reminder.lastAirDate)
                when {
                    // Set before anything had aired, or the date couldn't be read then: start from now.
                    known == null -> newAirDates[title.key] = latest.toString()
                    latest.isAfter(known) -> {
                        news += PpReminderNews(
                            title = title,
                            kind = PpReminderNews.KIND_EPISODE,
                            season = info.latestSeason,
                            episode = info.latestEpisode,
                            foundAt = now
                        )
                        newAirDates[title.key] = latest.toString()
                    }
                }
            }
        }

        if (finishedMovies.isNotEmpty() || newAirDates.isNotEmpty()) {
            store.updateReminders(profileId) { list ->
                list.filterNot { it.title.key in finishedMovies }
                    .map { reminder -> newAirDates[reminder.title.key]?.let { reminder.copy(lastAirDate = it) } ?: reminder }
            }
        }
        if (news.isNotEmpty()) {
            news.forEach { item ->
                runCatching { collections.add(PersonalCollection.WATCHLIST, item.title, profileId) }
            }
            store.addNews(profileId, news)
        }
        news.size
    }

    private suspend fun resolveShowTmdbId(id: String): Int? {
        val bare = id.substringAfter("tmdb:", id).substringBefore(':')
        bare.toIntOrNull()?.let { return it }
        if (bare.startsWith("tt")) return tmdbService.imdbToTmdb(bare, "tv")
        return null
    }

    private fun parseDate(value: String?): LocalDate? =
        value?.trim()?.take(10)?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    private companion object {
        const val TAG = "PpReminderService"
        const val SHOW_CACHE_MS = 60L * 60L * 1000L
    }
}
