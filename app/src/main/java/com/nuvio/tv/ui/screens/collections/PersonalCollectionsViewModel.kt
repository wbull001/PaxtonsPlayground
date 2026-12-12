package com.nuvio.tv.ui.screens.collections

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.FinishedMovies
import com.nuvio.tv.data.local.PersonalCollection
import com.nuvio.tv.data.local.PersonalCollectionsStore
import com.nuvio.tv.data.local.ProfileRecommendation
import com.nuvio.tv.data.local.SavedTitle
import com.nuvio.tv.domain.model.Meta
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class PersonalCollectionsViewModel @Inject constructor(
    private val store: PersonalCollectionsStore,
    private val profileManager: ProfileManager,
    private val personalSettings: com.nuvio.tv.data.local.PersonalPlaybackSettingsStore
) : ViewModel() {

    val ratings: StateFlow<Map<String, Int>> = store.ratings

    /** Everything the active profile has rated, highest score first. */
    val myRatedTitles: Flow<List<Pair<SavedTitle, Int>>> = store.myRatedTitles

    /** Every other profile on the account, with their favorites. */
    val family: Flow<List<com.nuvio.tv.data.local.FamilyMember>> = store.family

    init {
        refreshFamily()
    }

    /** Pulls other profiles' lists from the server (skips the network if it did so recently). */
    fun refreshFamily(force: Boolean = false) {
        viewModelScope.launch { runCatching { store.refreshFamily(force) } }
    }

    fun items(collection: PersonalCollection): Flow<List<SavedTitle>> = store.items(collection)

    fun contains(collection: PersonalCollection, type: String, id: String): Flow<Boolean> =
        store.contains(collection, type, id)

    fun toggle(collection: PersonalCollection, meta: Meta) {
        val title = SavedTitle(
            id = meta.id,
            type = meta.apiType,
            name = meta.name,
            poster = meta.poster,
            background = meta.background,
            logo = meta.logo,
            releaseInfo = meta.releaseInfo
        )
        viewModelScope.launch { store.toggle(collection, title) }
    }

    fun remove(collection: PersonalCollection, title: SavedTitle) {
        viewModelScope.launch { store.remove(collection, title.type, title.id) }
    }

    /** Titles other profiles rated 8 or higher that this profile hasn't rated or saved. */
    val recommendations: Flow<List<ProfileRecommendation>> = store.recommendationsFromOtherProfiles()

    /** What everyone else finished, watched or rated lately. */
    val familyActivity: Flow<List<com.nuvio.tv.data.local.FamilyActivityItem>> = store.familyActivity()

    fun addToWatchlist(title: SavedTitle) {
        viewModelScope.launch { store.add(PersonalCollection.WATCHLIST, title) }
    }

    /** A finished movie leaves the Watchlist of the profile that watched it. */
    /** Paxton's Playground: logs a finished movie or a watched episode for the family activity row. */
    fun recordFinished(event: FinishedMovies.Event) {
        val kind = if (event.isEpisode) {
            com.nuvio.tv.data.local.ActivityEntry.WATCHED
        } else {
            com.nuvio.tv.data.local.ActivityEntry.FINISHED
        }
        viewModelScope.launch { store.recordActivity(event.title, kind, event.profileId) }
    }

    fun onMovieFinished(event: FinishedMovies.Event) {
        viewModelScope.launch {
            store.remove(PersonalCollection.WATCHLIST, event.title.type, event.title.id, event.profileId)
        }
    }

    /** Ask only the profile that is watching, and only if it hasn't rated the movie already. */
    fun shouldAskForRating(event: FinishedMovies.Event): Boolean =
        personalSettings.settings.value.askToRate &&
            event.profileId == profileManager.activeProfileId.value &&
            store.ratings.value[event.title.key] == null
}
