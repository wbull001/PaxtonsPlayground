package com.nuvio.tv.ui.screens.reminders

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.player.PlayerWindowBackdrop
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tmdb.PpReminderService
import com.nuvio.tv.data.local.PpReminder
import com.nuvio.tv.data.local.PpReminderNews
import com.nuvio.tv.data.local.PpReminderStore
import com.nuvio.tv.data.local.SavedTitle
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.StarfieldVisibility
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.whatsnew.PpRouteState
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Whether a details page shows the "Remind me" bell. */
enum class PpReminderAvailability { HIDDEN, AVAILABLE }

/** Paxton's Playground: the "Remind me" bell on a movie's or a show's details page. */
@HiltViewModel
class PpReminderButtonViewModel @Inject constructor(
    private val store: PpReminderStore,
    private val service: PpReminderService
) : ViewModel() {
    private val _showAvailability = MutableStateFlow(PpReminderAvailability.HIDDEN)

    /** Shows only: hidden for shows that are over or can't be looked up. */
    val showAvailability: StateFlow<PpReminderAvailability> = _showAvailability
    private var loadedFor: String? = null

    fun load(meta: Meta) {
        if (meta.type != ContentType.SERIES || loadedFor == meta.id) return
        loadedFor = meta.id
        _showAvailability.value = PpReminderAvailability.HIDDEN
        viewModelScope.launch {
            val info = runCatching { service.showInfo(meta.id) }.getOrNull()
            _showAvailability.value = if (info != null && !info.ended) {
                PpReminderAvailability.AVAILABLE
            } else {
                PpReminderAvailability.HIDDEN
            }
        }
    }

    fun isSet(meta: Meta): Flow<Boolean> = store.isSet(meta.apiType, meta.id)

    fun toggle(meta: Meta, currentlySet: Boolean) {
        viewModelScope.launch {
            if (currentlySet) {
                store.remove(meta.apiType, meta.id)
                return@launch
            }
            val lastAirDate = if (meta.type == ContentType.SERIES) {
                runCatching { service.showInfo(meta.id) }.getOrNull()?.latestAired?.toString()
            } else {
                null
            }
            store.set(
                PpReminder(
                    title = SavedTitle(
                        id = meta.id,
                        type = meta.apiType,
                        name = meta.name,
                        poster = meta.poster,
                        background = meta.background,
                        logo = meta.logo,
                        releaseInfo = meta.releaseInfo
                    ),
                    setAt = System.currentTimeMillis(),
                    lastAirDate = lastAirDate
                )
            )
        }
    }
}

/**
 * Paxton's Playground: runs the reminder check and shows what it found.
 * - Checks when a profile opens the app (and after a profile switch), at most every few hours.
 * - Coming back to the app after a while counts as opening it again.
 */
@HiltViewModel
class PpReminderHostViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val store: PpReminderStore,
    private val service: PpReminderService,
    profileManager: ProfileManager
) : ViewModel() {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private var activeProfileId: Int = profileManager.activeProfileId.value
    private var leftAppAt: Long? = null
    private var checkJob: Job? = null

    val news: StateFlow<List<PpReminderNews>> =
        store.news().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        viewModelScope.launch {
            profileManager.activeProfileId.collect { profileId ->
                activeProfileId = profileId
                checkSoon(profileId)
            }
        }
    }

    private fun checkSoon(profileId: Int) {
        checkJob?.cancel()
        checkJob = viewModelScope.launch {
            // Give the startup sync a moment to bring this profile's reminders down first.
            delay(START_DELAY_MS)
            if (profileId != activeProfileId) return@launch
            val key = "last_check_profile_$profileId"
            if (System.currentTimeMillis() - prefs.getLong(key, 0L) < CHECK_EVERY_MS) return@launch
            prefs.edit().putLong(key, System.currentTimeMillis()).apply()
            runCatching { service.check(profileId) }
        }
    }

    fun onAppLeft() {
        leftAppAt = System.currentTimeMillis()
    }

    fun onAppReturned() {
        val left = leftAppAt ?: return
        leftAppAt = null
        if (System.currentTimeMillis() - left >= REOPEN_AFTER_MS) checkSoon(activeProfileId)
    }

    fun dismiss() {
        val profileId = activeProfileId
        viewModelScope.launch { runCatching { store.clearNews(profileId) } }
    }

    private companion object {
        const val PREFS = "pp_reminders"
        const val START_DELAY_MS = 8_000L
        const val CHECK_EVERY_MS = 3L * 60L * 60L * 1000L
        const val REOPEN_AFTER_MS = 30L * 60L * 1000L
    }
}

/** Place once in the activity's root, after the "What's new" host; it shows itself only on Home. */
@Composable
fun PpReminderHost(viewModel: PpReminderHostViewModel = hiltViewModel()) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> viewModel.onAppLeft()
                Lifecycle.Event.ON_START -> viewModel.onAppReturned()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val news by viewModel.news.collectAsState()
    if (news.isEmpty()) return
    val onHome = PpRouteState.currentRoute?.substringBefore('?')?.substringBefore('/') == "home"
    // "What's new" goes first; this waits until it is closed.
    if (!onHome || PpRouteState.whatsNewShowing) return
    if (!StarfieldVisibility.routeAllowed || PlayerWindowBackdrop.isTransparentRequested) return

    val okFocus = remember { FocusRequester() }
    NuvioDialog(
        onDismiss = viewModel::dismiss,
        title = stringResource(R.string.pp_reminders_title),
        subtitle = stringResource(R.string.pp_reminders_added),
        width = 600.dp,
        usePlatformDefaultWidth = false
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 240.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                news.forEach { item ->
                    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.bodyMedium,
                            color = NuvioTheme.colors.Secondary,
                            modifier = Modifier.padding(end = 10.dp)
                        )
                        Text(
                            text = newsLine(item),
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                            color = NuvioTheme.colors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth()
        ) {
            Button(
                onClick = viewModel::dismiss,
                modifier = Modifier
                    .widthIn(min = 120.dp)
                    .focusRequester(okFocus)
            ) {
                Text(
                    text = stringResource(R.string.pp_whats_new_ok),
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )
            }
        }
    }
    LaunchedEffect(Unit) {
        if (!okFocus.requestFocusAfterFrames(frames = 2)) okFocus.requestFocusAfterFrames(frames = 4)
    }
}

@Composable
private fun newsLine(item: PpReminderNews): String {
    val name = item.title.name.ifBlank { item.title.id }
    return when {
        item.kind == PpReminderNews.KIND_MOVIE -> stringResource(R.string.pp_reminder_movie_ready, name)
        item.season != null && item.episode != null ->
            stringResource(R.string.pp_reminder_new_episode, name, item.season, item.episode)
        else -> stringResource(R.string.pp_reminder_new_episodes, name)
    }
}
