package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.R
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.AudioLanguageOption
import com.nuvio.tv.data.local.PersonalPlaybackSettings
import com.nuvio.tv.data.local.PersonalPlaybackSettingsStore
import com.nuvio.tv.data.local.ProfileDataStore
import com.nuvio.tv.data.local.SubtitleLanguageOption
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Paxton's Playground: the main profile. Every other profile is a family profile. */
private const val PP_MAIN_PROFILE_ID = 1

/** Paxton's Playground: subtitle sizes offered to family profiles, as a percentage. */
private val PP_SUBTITLE_SIZES = listOf(90, 120, 150, 180)

@HiltViewModel
class FamilySettingsViewModel @Inject constructor(
    private val personalStore: PersonalPlaybackSettingsStore,
    private val profileDataStore: ProfileDataStore,
    profileManager: ProfileManager
) : ViewModel() {

    val isFamilyProfile: StateFlow<Boolean> = profileManager.activeProfileId
        .map { it != PP_MAIN_PROFILE_ID }
        .stateIn(viewModelScope, SharingStarted.Eagerly, profileManager.activeProfileId.value != PP_MAIN_PROFILE_ID)

    val personal: StateFlow<PersonalPlaybackSettings> = personalStore.settings

    val rememberLastProfile: Flow<Boolean> = profileDataStore.rememberLastProfileEnabled

    fun setBannerTrailerEnabled(enabled: Boolean) {
        viewModelScope.launch { personalStore.setBannerTrailerEnabled(enabled) }
    }

    /** Moves to the next delay choice, wrapping around. */
    fun cycleBannerDelay(currentMs: Int) {
        val choices = PersonalPlaybackSettingsStore.BANNER_DELAY_CHOICES_MS
        val next = choices.firstOrNull { it > currentMs } ?: choices.first()
        viewModelScope.launch { personalStore.setBannerTrailerDelayMs(next) }
    }

    fun setAutoSkipIntros(enabled: Boolean) {
        viewModelScope.launch { personalStore.setAutoSkipIntros(enabled) }
    }

    fun setAskToRate(enabled: Boolean) {
        viewModelScope.launch { personalStore.setAskToRate(enabled) }
    }

    fun setRememberLastProfile(enabled: Boolean) {
        viewModelScope.launch { profileDataStore.setRememberLastProfileEnabled(enabled) }
    }
}

/** True while a family profile (any profile but the main one) is active. */
@Composable
internal fun rememberIsFamilyProfile(viewModel: FamilySettingsViewModel = hiltViewModel()): Boolean {
    val isFamily by viewModel.isFamilyProfile.collectAsStateWithLifecycle()
    return isFamily
}

@Composable
private fun subtitleSizeLabel(size: Int): String {
    val nearest = PP_SUBTITLE_SIZES.minBy { kotlin.math.abs(it - size) }
    return when (nearest) {
        90 -> stringResource(R.string.pp_size_small)
        120 -> stringResource(R.string.pp_size_medium)
        150 -> stringResource(R.string.pp_size_large)
        else -> stringResource(R.string.pp_size_xlarge)
    }
}

/**
 * Paxton's Playground: the whole Settings page for family profiles. Only things that cannot
 * break playback; everything else follows the main profile automatically.
 */
@Composable
fun FamilySettingsContent(
    initialFocusRequester: FocusRequester? = null,
    viewModel: FamilySettingsViewModel = hiltViewModel(),
    playbackViewModel: PlaybackSettingsViewModel = hiltViewModel()
) {
    val personal by viewModel.personal.collectAsStateWithLifecycle()
    val rememberProfile by viewModel.rememberLastProfile.collectAsStateWithLifecycle(initialValue = false)
    val playerSettings by playbackViewModel.playerSettings.collectAsStateWithLifecycle(initialValue = null)
    val coroutineScope = rememberCoroutineScope()
    var showSubtitleLanguageDialog by remember { mutableStateOf(false) }
    var showAudioLanguageDialog by remember { mutableStateOf(false) }
    val settings = playerSettings
    val listState = rememberLazyListState()

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            item(key = "header") {
                SettingsDetailHeader(
                    title = stringResource(R.string.pp_my_settings_title),
                    subtitle = stringResource(R.string.pp_my_settings_subtitle)
                )
            }
            item(key = "home") {
                SettingsGroupCard(modifier = Modifier.fillMaxWidth(), title = stringResource(R.string.pp_group_home)) {
                    SettingsToggleRow(
                        title = stringResource(R.string.pp_banner_trailers),
                        subtitle = stringResource(R.string.pp_banner_trailers_sub),
                        checked = personal.bannerTrailerEnabled,
                        onToggle = { viewModel.setBannerTrailerEnabled(!personal.bannerTrailerEnabled) },
                        modifier = if (initialFocusRequester != null) {
                            Modifier.focusRequester(initialFocusRequester)
                        } else {
                            Modifier
                        }
                    )
                    SettingsActionRow(
                        title = stringResource(R.string.pp_banner_delay),
                        subtitle = stringResource(R.string.pp_banner_delay_sub),
                        value = stringResource(R.string.pp_seconds_value, formatSeconds(personal.bannerTrailerDelayMs)),
                        onClick = { viewModel.cycleBannerDelay(personal.bannerTrailerDelayMs) },
                        enabled = personal.bannerTrailerEnabled
                    )
                }
            }
            item(key = "watching") {
                SettingsGroupCard(modifier = Modifier.fillMaxWidth(), title = stringResource(R.string.pp_group_watching)) {
                    SettingsToggleRow(
                        title = stringResource(R.string.essential_autoplay_next_episode),
                        subtitle = stringResource(R.string.essential_autoplay_next_episode_subtitle),
                        checked = settings?.streamAutoPlayNextEpisodeEnabled == true,
                        onToggle = {
                            val current = settings ?: return@SettingsToggleRow
                            coroutineScope.launch {
                                playbackViewModel.setStreamAutoPlayNextEpisodeEnabled(!current.streamAutoPlayNextEpisodeEnabled)
                            }
                        },
                        enabled = settings != null
                    )
                    SettingsToggleRow(
                        title = stringResource(R.string.pp_auto_skip),
                        subtitle = stringResource(R.string.pp_auto_skip_sub),
                        checked = personal.autoSkipIntros,
                        onToggle = { viewModel.setAutoSkipIntros(!personal.autoSkipIntros) }
                    )
                    SettingsToggleRow(
                        title = stringResource(R.string.pp_ask_to_rate),
                        subtitle = stringResource(R.string.pp_ask_to_rate_sub),
                        checked = personal.askToRate,
                        onToggle = { viewModel.setAskToRate(!personal.askToRate) }
                    )
                }
            }
            item(key = "subtitles_audio") {
                SettingsGroupCard(modifier = Modifier.fillMaxWidth(), title = stringResource(R.string.essential_subtitles_and_audio)) {
                    SettingsActionRow(
                        title = stringResource(R.string.essential_subtitle_language),
                        subtitle = stringResource(R.string.essential_subtitle_language_subtitle),
                        value = settings?.let { subtitleLanguageLabel(it.subtitleStyle) },
                        onClick = { showSubtitleLanguageDialog = true },
                        enabled = settings != null
                    )
                    SettingsActionRow(
                        title = stringResource(R.string.pp_subtitle_size),
                        subtitle = null,
                        value = settings?.let { subtitleSizeLabel(it.subtitleStyle.size) },
                        onClick = {
                            val current = settings ?: return@SettingsActionRow
                            val size = current.subtitleStyle.size
                            val next = PP_SUBTITLE_SIZES.firstOrNull { it > size } ?: PP_SUBTITLE_SIZES.first()
                            coroutineScope.launch { playbackViewModel.setSubtitleSize(next) }
                        },
                        enabled = settings != null
                    )
                    SettingsActionRow(
                        title = stringResource(R.string.essential_audio_language),
                        subtitle = null,
                        value = settings?.let { audioLanguageLabel(it.preferredAudioLanguage) },
                        onClick = { showAudioLanguageDialog = true },
                        enabled = settings != null
                    )
                }
            }
            item(key = "this_tv") {
                SettingsGroupCard(modifier = Modifier.fillMaxWidth(), title = stringResource(R.string.pp_group_this_tv)) {
                    SettingsToggleRow(
                        title = stringResource(R.string.pp_remember_profile),
                        subtitle = stringResource(R.string.pp_remember_profile_sub),
                        checked = rememberProfile,
                        onToggle = { viewModel.setRememberLastProfile(!rememberProfile) }
                    )
                }
            }
        }
    }

    if (showSubtitleLanguageDialog && settings != null) {
        LanguageSelectionDialog(
            title = stringResource(R.string.essential_subtitle_language),
            selectedLanguage = when {
                settings.subtitleStyle.preferredLanguage == "none" -> null
                settings.subtitleStyle.isPreferredLanguageSystemDefault -> SubtitleLanguageOption.DEVICE
                else -> settings.subtitleStyle.preferredLanguage
            },
            showNoneOption = true,
            extraOptions = listOf(SubtitleLanguageOption.DEVICE to stringResource(R.string.appearance_language_system)),
            onLanguageSelected = { language ->
                coroutineScope.launch { playbackViewModel.setSubtitlePreferredLanguage(language ?: "none") }
                showSubtitleLanguageDialog = false
            },
            onDismiss = { showSubtitleLanguageDialog = false }
        )
    }
    if (showAudioLanguageDialog && settings != null) {
        LanguageSelectionDialog(
            title = stringResource(R.string.essential_audio_language),
            selectedLanguage = settings.preferredAudioLanguage,
            showNoneOption = false,
            extraOptions = listOf(
                AudioLanguageOption.DEFAULT to stringResource(R.string.audio_lang_media_default),
                AudioLanguageOption.DEVICE to stringResource(R.string.audio_lang_device),
                AudioLanguageOption.ORIGINAL to stringResource(R.string.audio_lang_original)
            ),
            onLanguageSelected = { language ->
                if (language != null) {
                    coroutineScope.launch { playbackViewModel.setPreferredAudioLanguage(language) }
                }
                showAudioLanguageDialog = false
            },
            onDismiss = { showAudioLanguageDialog = false }
        )
    }
}

/** 1500 -> "1.5", 3000 -> "3". */
private fun formatSeconds(ms: Int): String =
    if (ms % 1000 == 0) (ms / 1000).toString()
    else String.format(java.util.Locale.getDefault(), "%.1f", ms / 1000f)
