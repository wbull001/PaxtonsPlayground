package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

/** Paxton's Playground: the few settings each person controls for themselves. */
data class PersonalPlaybackSettings(
    val bannerTrailerEnabled: Boolean = true,
    val bannerTrailerDelayMs: Int = PersonalPlaybackSettingsStore.DEFAULT_BANNER_DELAY_MS,
    val autoSkipIntros: Boolean = true,
    val askToRate: Boolean = true
)

/**
 * Per-profile store for [PersonalPlaybackSettings]. It is synced to the server with the rest of
 * the profile, and it is never overwritten by the main profile's settings.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class PersonalPlaybackSettingsStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    companion object {
        const val FEATURE = "pp_personal_settings"
        const val DEFAULT_BANNER_DELAY_MS = 1_500
        /** Wait-time choices in milliseconds: 1.5, 3, 5, 8 and 10 seconds. */
        val BANNER_DELAY_CHOICES_MS = listOf(1_500, 3_000, 5_000, 8_000, 10_000)

        /** The app-wide instance, for code the dependency graph does not reach (the player). */
        @Volatile
        var instance: PersonalPlaybackSettingsStore? = null
            private set
    }

    init {
        instance = this
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bannerTrailerEnabledKey = booleanPreferencesKey("banner_trailer_enabled")
    // Milliseconds. (The old whole-seconds key is no longer read, so everyone starts at 1.5 s.)
    private val bannerTrailerDelayKey = intPreferencesKey("banner_trailer_delay_ms")
    private val autoSkipIntrosKey = booleanPreferencesKey("auto_skip_intros")
    private val askToRateKey = booleanPreferencesKey("ask_to_rate")

    private fun store() = factory.get(profileManager.activeProfileId.value, FEATURE)

    /** The active profile's settings. Kept hot so the player can read them right away. */
    val settings: StateFlow<PersonalPlaybackSettings> =
        profileManager.activeProfileId.flatMapLatest { profileId ->
            factory.get(profileId, FEATURE).data.map { prefs ->
                PersonalPlaybackSettings(
                    bannerTrailerEnabled = prefs[bannerTrailerEnabledKey] ?: true,
                    bannerTrailerDelayMs = (prefs[bannerTrailerDelayKey] ?: DEFAULT_BANNER_DELAY_MS)
                        .coerceIn(500, 60_000),
                    autoSkipIntros = prefs[autoSkipIntrosKey] ?: true,
                    askToRate = prefs[askToRateKey] ?: true
                )
            }
        }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, PersonalPlaybackSettings())

    suspend fun setBannerTrailerEnabled(enabled: Boolean) {
        store().edit { it[bannerTrailerEnabledKey] = enabled }
    }

    suspend fun setBannerTrailerDelayMs(ms: Int) {
        store().edit { it[bannerTrailerDelayKey] = ms.coerceIn(500, 60_000) }
    }

    suspend fun setAutoSkipIntros(enabled: Boolean) {
        store().edit { it[autoSkipIntrosKey] = enabled }
    }

    suspend fun setAskToRate(enabled: Boolean) {
        store().edit { it[askToRateKey] = enabled }
    }
}
