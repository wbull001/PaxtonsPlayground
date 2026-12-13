package com.nuvio.tv.data.local

import androidx.annotation.Keep
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.nuvio.tv.core.profile.ProfileManager
import java.lang.reflect.Type
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

/** Paxton's Playground: a "Remind me" a profile turned on for a movie or a show. */
@Keep
data class PpReminder(
    val title: SavedTitle = SavedTitle(),
    val setAt: Long = 0L,
    /** Shows only: the newest episode date already known, so only later episodes count as new. */
    val lastAirDate: String? = null
)

/** Something a reminder found, waiting to be shown in the pop-up on Home. */
@Keep
data class PpReminderNews(
    val title: SavedTitle = SavedTitle(),
    /** [KIND_MOVIE]: the movie can be streamed now. [KIND_EPISODE]: a show has a new episode. */
    val kind: String = "",
    val season: Int? = null,
    val episode: Int? = null,
    val foundAt: Long = 0L
) {
    companion object {
        const val KIND_MOVIE = "movie"
        const val KIND_EPISODE = "episode"
    }
}

/**
 * Paxton's Playground: each profile's reminders and the news they found. Kept with the profile's
 * favorites and watchlist, so they follow the profile to every TV like the rest of its lists.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class PpReminderStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    private val gson = Gson()
    private val remindersKey = stringPreferencesKey("pp_reminders")
    private val newsKey = stringPreferencesKey("pp_reminder_news")
    private val remindersType: Type = object : TypeToken<List<PpReminder>>() {}.type
    private val newsType: Type = object : TypeToken<List<PpReminderNews>>() {}.type

    private fun store(profileId: Int) = factory.get(profileId, PersonalCollectionsStore.FEATURE)

    private val activeProfileId: Int get() = profileManager.activeProfileId.value

    /** The active profile's reminders. */
    fun reminders(): Flow<List<PpReminder>> =
        profileManager.activeProfileId.flatMapLatest { profileId ->
            store(profileId).data.map { prefs -> parseReminders(prefs[remindersKey]) }
        }.distinctUntilChanged()

    fun isSet(type: String, id: String): Flow<Boolean> {
        val key = PersonalCollectionsStore.keyOf(type, id)
        return reminders().map { list -> list.any { it.title.key == key } }.distinctUntilChanged()
    }

    suspend fun remindersFor(profileId: Int): List<PpReminder> =
        parseReminders(store(profileId).data.first()[remindersKey])

    suspend fun set(reminder: PpReminder, profileId: Int = activeProfileId) {
        if (reminder.title.id.isBlank()) return
        updateReminders(profileId) { list ->
            listOf(reminder) + list.filterNot { it.title.key == reminder.title.key }
        }
    }

    suspend fun remove(type: String, id: String, profileId: Int = activeProfileId) {
        val key = PersonalCollectionsStore.keyOf(type, id)
        updateReminders(profileId) { list -> list.filterNot { it.title.key == key } }
    }

    suspend fun updateReminders(profileId: Int, transform: (List<PpReminder>) -> List<PpReminder>) {
        store(profileId).edit { prefs ->
            prefs[remindersKey] = gson.toJson(transform(parseReminders(prefs[remindersKey])))
        }
    }

    /** News waiting for the active profile. */
    fun news(): Flow<List<PpReminderNews>> =
        profileManager.activeProfileId.flatMapLatest { profileId ->
            store(profileId).data.map { prefs -> parseNews(prefs[newsKey]) }
        }.distinctUntilChanged()

    suspend fun addNews(profileId: Int, items: List<PpReminderNews>) {
        if (items.isEmpty()) return
        store(profileId).edit { prefs ->
            val current = parseNews(prefs[newsKey])
            val fresh = items.filterNot { item ->
                current.any { it.title.key == item.title.key && it.kind == item.kind && it.season == item.season && it.episode == item.episode }
            }
            prefs[newsKey] = gson.toJson((fresh + current).take(MAX_NEWS))
        }
    }

    suspend fun clearNews(profileId: Int = activeProfileId) {
        store(profileId).edit { prefs -> prefs[newsKey] = "[]" }
    }

    private fun parseReminders(json: String?): List<PpReminder> =
        parse<PpReminder>(json, remindersType).filter { hasTitle(it.title) }

    private fun parseNews(json: String?): List<PpReminderNews> =
        parse<PpReminderNews>(json, newsType).filter { hasTitle(it.title) }

    // Gson can leave a field null even though Kotlin says it can't be, when the saved text has none.
    @Suppress("SENSELESS_COMPARISON")
    private fun hasTitle(title: SavedTitle?): Boolean = title != null && title.id.isNotBlank()

    private fun <T : Any> parse(json: String?, type: Type): List<T> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching { gson.fromJson<List<T?>>(json, type) }.getOrNull().orEmpty().filterNotNull()
    }

    private companion object {
        const val MAX_NEWS = 20
    }
}
