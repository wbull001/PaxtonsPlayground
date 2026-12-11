package com.nuvio.tv.data.local

import androidx.annotation.Keep
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.nuvio.tv.core.profile.ProfileManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

/** The two personal lists each profile keeps. */
enum class PersonalCollection {
    FAVORITES,
    WATCHLIST
}

/** A movie or show saved to a personal list. Stored as JSON, so every field must stay nullable-safe. */
@Keep
data class SavedTitle(
    val id: String = "",
    val type: String = "",
    val name: String = "",
    val poster: String? = null,
    val background: String? = null,
    val logo: String? = null,
    val releaseInfo: String? = null,
    val addonBaseUrl: String? = null,
    val addedAt: Long = 0L
) {
    val key: String
        get() = PersonalCollectionsStore.keyOf(type, id)

    val isMovie: Boolean
        get() = PersonalCollectionsStore.isMovie(type)
}

/** A title another profile rated highly, with the names of everyone who did. */
data class ProfileRecommendation(
    val title: SavedTitle,
    val rating: Int,
    val ratedBy: List<String>
)

/**
 * Paxton's Playground: favorites, watchlist and personal 1-10 ratings.
 *
 * Everything lives in a per-profile DataStore, the same way the app keeps library and watch
 * history per profile, so each person who picks their profile at launch sees only their own.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class PersonalCollectionsStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    companion object {
        private const val FEATURE = "personal_collections"
        const val MIN_RATING = 1
        const val MAX_RATING = 10
        /** Ratings at or above this from another profile count as a recommendation. */
        const val RECOMMEND_MIN_RATING = 8

        /** Same shape as the rating key built from a title's catalog type and id. */
        fun keyOf(type: String, id: String): String = "${type.trim().lowercase()}:${id.trim()}"

        fun isMovie(type: String): Boolean = type.trim().equals("movie", ignoreCase = true)
    }

    private val gson = Gson()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val favoritesKey = stringPreferencesKey("favorites")
    private val watchlistKey = stringPreferencesKey("watchlist")
    private val ratingsKey = stringPreferencesKey("ratings")
    private val ratedTitlesKey = stringPreferencesKey("rated_titles")
    private val titlesType = object : TypeToken<List<SavedTitle>>() {}.type
    private val ratingsType = object : TypeToken<Map<String, Int>>() {}.type
    private val ratedTitlesType = object : TypeToken<Map<String, SavedTitle>>() {}.type

    private fun store(profileId: Int = profileManager.activeProfileId.value) =
        factory.get(profileId, FEATURE)

    private fun listKey(collection: PersonalCollection) = when (collection) {
        PersonalCollection.FAVORITES -> favoritesKey
        PersonalCollection.WATCHLIST -> watchlistKey
    }

    /** Saved titles for the active profile, newest first. */
    fun items(collection: PersonalCollection): Flow<List<SavedTitle>> =
        profileManager.activeProfileId.flatMapLatest { profileId ->
            factory.get(profileId, FEATURE).data.map { prefs -> parseTitles(prefs[listKey(collection)]) }
        }.distinctUntilChanged()

    fun contains(collection: PersonalCollection, type: String, id: String): Flow<Boolean> {
        val key = keyOf(type, id)
        return items(collection).map { list -> list.any { it.key == key } }.distinctUntilChanged()
    }

    /** The active profile's ratings, keyed by [keyOf]. Kept hot so ratings can be read synchronously. */
    val ratings: StateFlow<Map<String, Int>> =
        profileManager.activeProfileId.flatMapLatest { profileId ->
            factory.get(profileId, FEATURE).data.map { prefs -> parseRatings(prefs[ratingsKey]) }
        }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** Adds the title if it is missing, removes it if it is already there. */
    suspend fun toggle(collection: PersonalCollection, title: SavedTitle) {
        if (title.id.isBlank()) return
        val key = listKey(collection)
        store().edit { prefs ->
            val current = parseTitles(prefs[key])
            val updated = if (current.any { it.key == title.key }) {
                current.filterNot { it.key == title.key }
            } else {
                listOf(title.copy(addedAt = System.currentTimeMillis())) + current
            }
            prefs[key] = gson.toJson(updated)
        }
    }

    /** Adds the title if it is not already on the list. */
    suspend fun add(collection: PersonalCollection, title: SavedTitle) {
        if (title.id.isBlank()) return
        val key = listKey(collection)
        store().edit { prefs ->
            val current = parseTitles(prefs[key])
            if (current.none { it.key == title.key }) {
                prefs[key] = gson.toJson(listOf(title.copy(addedAt = System.currentTimeMillis())) + current)
            }
        }
    }

    suspend fun remove(
        collection: PersonalCollection,
        type: String,
        id: String,
        profileId: Int = profileManager.activeProfileId.value
    ) {
        val target = keyOf(type, id)
        val key = listKey(collection)
        store(profileId).edit { prefs ->
            prefs[key] = gson.toJson(parseTitles(prefs[key]).filterNot { it.key == target })
        }
    }

    /**
     * Saves a 1-10 rating, or clears it when [rating] is null. [title] keeps the name and poster
     * so other profiles can be shown the title as a recommendation.
     */
    suspend fun setRating(key: String, rating: Int?, title: SavedTitle? = null) {
        store().edit { prefs ->
            val updated = parseRatings(prefs[ratingsKey]).toMutableMap()
            val titles = parseRatedTitles(prefs[ratedTitlesKey]).toMutableMap()
            if (rating == null) {
                updated.remove(key)
                titles.remove(key)
            } else {
                updated[key] = rating.coerceIn(MIN_RATING, MAX_RATING)
                if (title != null && title.id.isNotBlank()) titles[key] = title
            }
            prefs[ratingsKey] = gson.toJson(updated)
            prefs[ratedTitlesKey] = gson.toJson(titles)
        }
    }

    /**
     * Titles other profiles on this TV rated [minRating] or higher, that the active profile has
     * not rated or saved yet. Best-rated first; each lists everyone who rated it that highly.
     */
    fun recommendationsFromOtherProfiles(
        minRating: Int = RECOMMEND_MIN_RATING
    ): Flow<List<ProfileRecommendation>> =
        combine(profileManager.profiles, profileManager.activeProfileId) { profiles, active ->
            profiles to active
        }.flatMapLatest { (profiles, active) ->
            val others = profiles.filter { it.id != active }
            if (others.isEmpty()) {
                flowOf(emptyList<ProfileRecommendation>())
            } else {
                val theirs = others.map { profile ->
                    factory.get(profile.id, FEATURE).data.map { prefs ->
                        val titles = parseRatedTitles(prefs[ratedTitlesKey])
                        parseRatings(prefs[ratingsKey]).mapNotNull { (key, rating) ->
                            val title = titles[key]
                            if (title == null || rating < minRating) {
                                null
                            } else {
                                ProfileRecommendation(title, rating, listOf(profile.name))
                            }
                        }
                    }
                }
                val alreadyMine = factory.get(active, FEATURE).data.map { prefs ->
                    parseRatings(prefs[ratingsKey]).keys +
                        parseTitles(prefs[favoritesKey]).map { it.key } +
                        parseTitles(prefs[watchlistKey]).map { it.key }
                }
                combine(theirs) { perProfile -> perProfile.toList().flatten() }
                    .combine(alreadyMine) { all, mine ->
                        all.filter { it.title.key !in mine }
                            .groupBy { it.title.key }
                            .map { (_, picks) ->
                                val best = picks.maxBy { it.rating }
                                best.copy(
                                    ratedBy = picks.sortedByDescending { it.rating }
                                        .flatMap { it.ratedBy }
                                        .distinct()
                                )
                            }
                            .sortedWith(compareByDescending<ProfileRecommendation> { it.rating }.thenBy { it.title.name })
                    }
            }
        }.distinctUntilChanged()

    private fun parseTitles(json: String?): List<SavedTitle> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching { gson.fromJson<List<SavedTitle>>(json, titlesType) }
            .getOrNull()
            .orEmpty()
            .filter { !it.id.isNullOrBlank() && !it.type.isNullOrBlank() }
            // Gson can leave a missing field null even though the property is non-null.
            .map { title -> if ((title.name as String?) == null) title.copy(name = "") else title }
    }

    private fun parseRatedTitles(json: String?): Map<String, SavedTitle> {
        if (json.isNullOrBlank()) return emptyMap()
        return runCatching { gson.fromJson<Map<String, SavedTitle>>(json, ratedTitlesType) }
            .getOrNull()
            .orEmpty()
            .filterValues { !it.id.isNullOrBlank() && !it.type.isNullOrBlank() }
            .mapValues { (_, title) -> if ((title.name as String?) == null) title.copy(name = "") else title }
    }

    private fun parseRatings(json: String?): Map<String, Int> {
        if (json.isNullOrBlank()) return emptyMap()
        return runCatching { gson.fromJson<Map<String, Int>>(json, ratingsType) }
            .getOrNull()
            .orEmpty()
    }
}
