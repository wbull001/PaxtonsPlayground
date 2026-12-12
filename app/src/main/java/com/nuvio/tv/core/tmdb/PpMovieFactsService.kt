package com.nuvio.tv.core.tmdb

import com.nuvio.tv.data.remote.api.TmdbApi
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Paxton's Playground: a few facts about a movie that the player and the details page use.
 * - runtime, to spot a "movie" file that is really a trailer or a clip
 * - the digital release date, to say when it will really be out
 * - whether there is a scene during or after the credits
 */
data class PpMovieFacts(
    val runtimeMinutes: Int?,
    val digitalRelease: LocalDate?,
    val hasAfterCreditsScene: Boolean,
    val hasDuringCreditsScene: Boolean,
    val theatricalRelease: LocalDate? = null
) {
    val hasCreditsScene: Boolean get() = hasAfterCreditsScene || hasDuringCreditsScene

    /** True when the digital release is still in the future. */
    fun isComingLater(today: LocalDate = LocalDate.now()): Boolean =
        digitalRelease != null && digitalRelease.isAfter(today)

    /**
     * Whether streams for this movie should be locked [today], and until when. The lock always
     * has an end date, so the Play button comes back by itself:
     * - a known digital release date in the future: locked until that date
     * - no digital date yet, but in theaters (or coming to theaters): locked until
     *   [NO_DIGITAL_DATE_LOCK_DAYS] days after the theatrical release, the usual window
     * - anything else (already out, or no dates on TMDB): not locked
     */
    fun streamingLock(today: LocalDate = LocalDate.now()): PpStreamingLock? {
        if (digitalRelease != null) {
            return if (digitalRelease.isAfter(today)) {
                PpStreamingLock(digitalRelease, theatricalRelease, unlocksOn = digitalRelease)
            } else {
                null
            }
        }
        val theatrical = theatricalRelease ?: return null
        val unlocksOn = theatrical.plusDays(NO_DIGITAL_DATE_LOCK_DAYS)
        return if (today.isBefore(unlocksOn)) {
            PpStreamingLock(digitalRelease = null, theatricalRelease = theatrical, unlocksOn = unlocksOn)
        } else {
            null
        }
    }

    companion object {
        /** Movies usually reach digital within about this many days of opening in theaters. */
        const val NO_DIGITAL_DATE_LOCK_DAYS = 45L
    }
}

/** Streams are locked until [unlocksOn] (that whole day counts as available). */
data class PpStreamingLock(
    val digitalRelease: LocalDate?,
    val theatricalRelease: LocalDate?,
    val unlocksOn: LocalDate
)

@Singleton
class PpMovieFactsService @Inject constructor(
    private val tmdbApi: TmdbApi,
    private val tmdbService: TmdbService
) {
    private val cache = ConcurrentHashMap<String, Pair<PpMovieFacts, Long>>()

    init {
        instance = this
    }

    /**
     * Facts for a movie by its IMDb id (tt…) or TMDB id (tmdb:123 or 123). Returns null for
     * anything it can't look up; callers then do nothing special.
     */
    suspend fun factsFor(movieId: String): PpMovieFacts? {
        val id = movieId.trim()
        if (id.isEmpty()) return null
        cache[id]?.let { (facts, fetchedAt) ->
            // Release dates get added and moved, so look again every few hours.
            if (System.currentTimeMillis() - fetchedAt < CACHE_TTL_MS) return facts
        }
        val tmdbId = resolveTmdbId(id) ?: return null
        val apiKey = tmdbService.apiKey()
        if (apiKey.isBlank()) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                coroutineScope {
                    val details = async { tmdbApi.getMovieDetails(tmdbId, apiKey).body() }
                    val keywords = async { tmdbApi.getMovieKeywords(tmdbId, apiKey).body() }
                    val releases = async { tmdbApi.getMovieReleaseDates(tmdbId, apiKey).body() }
                    val names = keywords.await()?.keywords.orEmpty()
                        .mapNotNull { it.name?.lowercase(Locale.US)?.replace(" ", "") }
                        .toSet()
                    val releaseDates = releases.await()
                    PpMovieFacts(
                        runtimeMinutes = details.await()?.runtime?.takeIf { it > 0 },
                        digitalRelease = pickRelease(releaseDates, DIGITAL_RELEASE_TYPES),
                        hasAfterCreditsScene = "aftercreditsstinger" in names,
                        hasDuringCreditsScene = "duringcreditsstinger" in names,
                        theatricalRelease = pickRelease(releaseDates, THEATRICAL_RELEASE_TYPES)
                    )
                }
            }.getOrNull()?.also { cache[id] = it to System.currentTimeMillis() }
        }
    }

    private suspend fun resolveTmdbId(id: String): Int? {
        val bare = id.substringAfter("tmdb:", id).substringBefore(':')
        bare.toIntOrNull()?.let { return it }
        if (bare.startsWith("tt")) return tmdbService.imdbToTmdb(bare, "movie")
        return null
    }

    /** The US date of the given release types, or the earliest one anywhere if the US has none. */
    private fun pickRelease(
        response: com.nuvio.tv.data.remote.api.TmdbMovieReleaseDatesResponse?,
        types: Set<Int>
    ): LocalDate? {
        val countries = response?.results.orEmpty()
        fun dates(country: String?): List<LocalDate> = countries
            .filter { country == null || it.iso31661.equals(country, ignoreCase = true) }
            .flatMap { it.releaseDates.orEmpty() }
            .filter { it.type in types }
            .mapNotNull { item -> item.releaseDate?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } }
        return dates("US").minOrNull() ?: dates(null).minOrNull()
    }

    companion object {
        /** TMDB release types: 2 limited theatrical, 3 theatrical, 4 digital. */
        private val DIGITAL_RELEASE_TYPES = setOf(4)
        private val THEATRICAL_RELEASE_TYPES = setOf(2, 3)
        private const val CACHE_TTL_MS = 6L * 60L * 60L * 1000L

        /** The app-wide instance, for code the dependency graph does not reach (the player). */
        @Volatile
        var instance: PpMovieFactsService? = null
            private set

        /** "Jan 14, 2027" in the TV's language. */
        fun formatDate(date: LocalDate): String =
            date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
    }
}
