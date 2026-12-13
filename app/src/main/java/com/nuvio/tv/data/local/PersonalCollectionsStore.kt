package com.nuvio.tv.data.local

import androidx.annotation.Keep
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.ProfileSettingsSyncService
import dagger.Lazy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

/** Something a profile did with a title: finished it, watched an episode of it, or rated it. */
@Keep
data class ActivityEntry(
    val title: SavedTitle = SavedTitle(),
    val kind: String = "",
    val rating: Int? = null,
    val at: Long = 0L
) {
    companion object {
        const val FINISHED = "finished"
        const val WATCHED = "watched"
        const val RATED = "rated"
    }
}

/** Another profile on this account, with their saved lists, ratings and recent activity. */
data class FamilyMember(
    val profileId: Int,
    val name: String,
    val favorites: List<SavedTitle>,
    val ratings: Map<String, Int>,
    val ratedTitles: Map<String, SavedTitle>,
    val activity: List<ActivityEntry>
)

/** One line of the family activity row: who did what. */
data class FamilyActivityItem(
    val entry: ActivityEntry,
    val who: String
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
    private val profileManager: ProfileManager,
    private val settingsSync: Lazy<ProfileSettingsSyncService>
) {
    companion object {
        const val FEATURE = "personal_collections"
        private const val MAX_ACTIVITY = 30
        private const val FAMILY_REFRESH_TTL_MS = 2 * 60_000L

        /** The app-wide instance, for code the dependency graph does not reach (the player). */
        @Volatile
        var instance: PersonalCollectionsStore? = null
            private set
        const val MIN_RATING = 1
        const val MAX_RATING = 10
        /** Ratings at or above this from another profile count as a recommendation. */
        const val RECOMMEND_MIN_RATING = 8

        /** Same shape as the rating key built from a title's catalog type and id. */
        fun keyOf(type: String, id: String): String = "${type.trim().lowercase()}:${id.trim()}"

        fun isMovie(type: String): Boolean = type.trim().equals("movie", ignoreCase = true)
    }

    init {
        instance = this
    }

    private val gson = Gson()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val favoritesKey = stringPreferencesKey("favorites")
    private val watchlistKey = stringPreferencesKey("watchlist")
    private val ratingsKey = stringPreferencesKey("ratings")
    private val ratedTitlesKey = stringPreferencesKey("rated_titles")
    private val activityKey = stringPreferencesKey("activity")
    private val activityType = object : TypeToken<List<ActivityEntry>>() {}.type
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
    suspend fun add(
        collection: PersonalCollection,
        title: SavedTitle,
        profileId: Int = profileManager.activeProfileId.value
    ) {
        if (title.id.isBlank()) return
        val key = listKey(collection)
        store(profileId).edit { prefs ->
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
            if (rating != null && title != null && title.id.isNotBlank()) {
                prefs[activityKey] = gson.toJson(
                    withActivity(
                        parseActivity(prefs[activityKey]),
                        ActivityEntry(title, ActivityEntry.RATED, rating.coerceIn(MIN_RATING, MAX_RATING), System.currentTimeMillis())
                    )
                )
            }
        }
    }

    /** The display name of a profile on this account, for reports and badges. */
    fun profileName(profileId: Int): String? =
        profileManager.profiles.value.firstOrNull { it.id == profileId }?.name

    /** When the active profile last finished, watched or rated [titleKey], or null if never. */
    suspend fun lastActivityAt(titleKey: String): Long? =
        parseActivity(store().data.first()[activityKey])
            .filter { it.title.key == titleKey }
            .maxOfOrNull { it.at }

    /** Records that [profileId] finished a movie or watched an episode of a show. */
    suspend fun recordActivity(
        title: SavedTitle,
        kind: String,
        profileId: Int = profileManager.activeProfileId.value
    ) {
        if (title.id.isBlank()) return
        store(profileId).edit { prefs ->
            prefs[activityKey] = gson.toJson(
                withActivity(parseActivity(prefs[activityKey]), ActivityEntry(title, kind, null, System.currentTimeMillis()))
            )
        }
    }

    /** Newest first; one entry per title and kind, so rewatching does not flood the list. */
    private fun withActivity(current: List<ActivityEntry>, entry: ActivityEntry): List<ActivityEntry> =
        (listOf(entry) + current.filterNot { it.title.key == entry.title.key && it.kind == entry.kind })
            .take(MAX_ACTIVITY)

    /** The active profile's rated titles with their scores, highest first. */
    val myRatedTitles: Flow<List<Pair<SavedTitle, Int>>> =
        profileManager.activeProfileId.flatMapLatest { profileId ->
            factory.get(profileId, FEATURE).data.map { prefs ->
                val titles = parseRatedTitles(prefs[ratedTitlesKey])
                parseRatings(prefs[ratingsKey]).mapNotNull { (key, rating) ->
                    titles[key]?.let { it to rating }
                }.sortedWith(compareByDescending<Pair<SavedTitle, Int>> { it.second }.thenBy { it.first.name })
            }
        }.distinctUntilChanged()

    // ---- Other profiles on this account ----

    private data class FamilyData(
        val favorites: List<SavedTitle>,
        val ratings: Map<String, Int>,
        val ratedTitles: Map<String, SavedTitle>,
        val activity: List<ActivityEntry>
    )

    /** Other profiles' data as last read from the server, by profile id. */
    private val remoteFamily = MutableStateFlow<Map<Int, FamilyData>>(emptyMap())
    private val refreshMutex = Mutex()
    private var lastFamilyRefreshAtMs = 0L

    private fun familyDataFrom(read: (String) -> String?) = FamilyData(
        favorites = parseTitles(read(favoritesKey.name)),
        ratings = parseRatings(read(ratingsKey.name)),
        ratedTitles = parseRatedTitles(read(ratedTitlesKey.name)),
        activity = parseActivity(read(activityKey.name))
    )

    /**
     * Fetches every other profile's lists from your server, so profiles used on other TVs show up
     * too. Cheap to call often: it skips the network for two minutes after a refresh.
     */
    suspend fun refreshFamily(force: Boolean = false) {
        refreshMutex.withLock {
            val now = System.currentTimeMillis()
            if (!force && now - lastFamilyRefreshAtMs < FAMILY_REFRESH_TTL_MS) return
            val active = profileManager.activeProfileId.value
            val others = profileManager.profiles.value.filter { it.id != active }
            val fetched = HashMap<Int, FamilyData>()
            others.forEach { profile ->
                val strings = runCatching {
                    settingsSync.get().pullRemoteFeatureStrings(profile.id, FEATURE)
                }.getOrNull() ?: return@forEach
                fetched[profile.id] = familyDataFrom { strings[it] }
            }
            if (fetched.isNotEmpty()) remoteFamily.value = remoteFamily.value + fetched
            lastFamilyRefreshAtMs = now
        }
    }

    /** Every other profile, using the server copy when there is one and this TV's copy otherwise. */
    val family: Flow<List<FamilyMember>> =
        combine(profileManager.profiles, profileManager.activeProfileId, remoteFamily) { profiles, active, remote ->
            Triple(profiles, active, remote)
        }.flatMapLatest { (profiles, active, remote) ->
            val others = profiles.filter { it.id != active }
            if (others.isEmpty()) {
                flowOf(emptyList())
            } else {
                val flows: List<Flow<FamilyMember>> = others.map { profile ->
                    factory.get(profile.id, FEATURE).data.map { prefs ->
                        val data = remote[profile.id] ?: familyDataFrom { name -> prefs[stringPreferencesKey(name)] }
                        FamilyMember(profile.id, profile.name, data.favorites, data.ratings, data.ratedTitles, data.activity)
                    }
                }
                combine(flows) { members -> members.toList() }
            }
        }.distinctUntilChanged()

    /** What everyone else finished, watched or rated lately, newest first. */
    fun familyActivity(limit: Int = 20): Flow<List<FamilyActivityItem>> =
        family.map { members ->
            members.flatMap { member -> member.activity.map { FamilyActivityItem(it, member.name) } }
                .sortedByDescending { it.entry.at }
                .take(limit)
        }.distinctUntilChanged()

    /**
     * Titles other profiles rated [minRating] or higher, that the active profile has not rated or
     * saved yet. Best-rated first; each lists everyone who rated it that highly.
     */
    fun recommendationsFromOtherProfiles(
        minRating: Int = RECOMMEND_MIN_RATING
    ): Flow<List<ProfileRecommendation>> {
        val alreadyMine = profileManager.activeProfileId.flatMapLatest { active ->
            factory.get(active, FEATURE).data.map { prefs ->
                parseRatings(prefs[ratingsKey]).keys +
                    parseTitles(prefs[favoritesKey]).map { it.key } +
                    parseTitles(prefs[watchlistKey]).map { it.key }
            }
        }
        return family.combine(alreadyMine) { members, mine ->
            members.flatMap { member ->
                member.ratings.mapNotNull { (key, rating) ->
                    val title = member.ratedTitles[key]
                    if (title == null || rating < minRating) null
                    else ProfileRecommendation(title, rating, listOf(member.name))
                }
            }
                .filter { it.title.key !in mine }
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
        }.distinctUntilChanged()
    }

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

    private fun parseActivity(json: String?): List<ActivityEntry> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching { gson.fromJson<List<ActivityEntry>>(json, activityType) }
            .getOrNull()
            .orEmpty()
            .filter { entry -> (entry.title as SavedTitle?) != null && !entry.title.id.isNullOrBlank() }
            .map { entry ->
                val title = if ((entry.title.name as String?) == null) entry.title.copy(name = "") else entry.title
                entry.copy(title = title, kind = (entry.kind as String?) ?: "")
            }
    }
}
