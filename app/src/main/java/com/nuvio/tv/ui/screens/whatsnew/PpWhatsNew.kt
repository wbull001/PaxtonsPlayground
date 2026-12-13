package com.nuvio.tv.ui.screens.whatsnew

import android.content.Context
import android.view.KeyEvent
import androidx.compose.foundation.gestures.animateScrollBy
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalDensity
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
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.core.player.PlayerWindowBackdrop
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.remote.api.GitHubReleaseApi
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.StarfieldVisibility
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The current top-level route, kept in sync by MainActivity. */
object PpRouteState {
    var currentRoute by mutableStateOf<String?>(null)

    /** True while the "What's new" box is up, so the reminders pop-up waits its turn. */
    var whatsNewShowing by mutableStateOf(false)
}

/**
 * Paxton's Playground: "What's new" after an update, on the Home screen.
 *
 * - It pops up every time a profile opens the app (and after a profile switch).
 * - "OK" closes it until the next time the app is opened.
 * - "Don't show again" stops it for that profile, for this version only; the next update
 *   shows its own notes again.
 * - Someone who installs the app fresh doesn't get it for the version they installed.
 *
 * The notes come from the GitHub release for this version (the text written when publishing it),
 * with a built-in list as the backup when GitHub can't be reached.
 */
@HiltViewModel
class PpWhatsNewViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gitHubReleaseApi: GitHubReleaseApi,
    profileManager: ProfileManager
) : ViewModel() {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val version = BuildConfig.VERSION_NAME
    private val notes = MutableStateFlow<List<String>?>(null)

    /** Profiles that pressed OK since the app was opened. Cleared when the app is opened again. */
    private val closedThisVisit = MutableStateFlow<Set<Int>>(emptySet())

    /** Bumped when someone presses "Don't show again", so the choice is re-read. */
    private val dismissals = MutableStateFlow(0)
    private var leftAppAt: Long? = null

    /** The notes to show for the active profile right now, or null for nothing. */
    val visibleNotes: StateFlow<List<String>?> = combine(
        notes,
        profileManager.activeProfileId,
        closedThisVisit,
        dismissals
    ) { lines, profileId, closed, _ ->
        when {
            lines == null -> null
            profileId in closed -> null
            prefs.getString(dismissedKey(profileId), null) == version -> null
            else -> lines
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private var activeProfileId: Int = profileManager.activeProfileId.value

    init {
        viewModelScope.launch { profileManager.activeProfileId.collect { activeProfileId = it } }
        if (versionHasNews()) {
            viewModelScope.launch { notes.value = loadNotes() }
        }
    }

    /** False only for the version someone installed fresh: nothing is "new" to them. */
    private fun versionHasNews(): Boolean {
        if (!prefs.contains(KEY_FIRST_VERSION)) {
            prefs.edit().putString(KEY_FIRST_VERSION, if (isFreshInstall()) version else "").apply()
        }
        return prefs.getString(KEY_FIRST_VERSION, "") != version
    }

    private fun isFreshInstall(): Boolean = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.firstInstallTime == info.lastUpdateTime
    }.getOrDefault(false)

    private suspend fun loadNotes(): List<String>? {
        val fromGitHub = withTimeoutOrNull(6_000L) {
            runCatching {
                gitHubReleaseApi.getReleaseByTag(
                    owner = BuildConfig.GITHUB_OWNER,
                    repo = BuildConfig.GITHUB_REPO,
                    tag = "v$version"
                ).body()?.body
            }.getOrNull()
        }?.let(::toBullets)?.takeIf { it.isNotEmpty() }
        if (fromGitHub != null) return fromGitHub
        // Offline, or the release has no notes: use the built-in list for this version, if any.
        return if (version == BUNDLED_NOTES_VERSION) {
            context.resources.getStringArray(R.array.pp_whats_new_bundled).toList()
        } else {
            null
        }
    }

    /** Release text written in Markdown, turned into plain lines for the TV. */
    private fun toBullets(markdown: String): List<String> = markdown
        .lineSequence()
        .map { line ->
            line.trim()
                .trimStart('#', '-', '*', '•', ' ')
                .replace("**", "")
                .replace("__", "")
                .replace(Regex("\\[([^]]+)]\\([^)]*\\)"), "$1")
                .trim()
        }
        .filter { it.isNotEmpty() && !it.contains("http") && !it.startsWith("Full Changelog", ignoreCase = true) }
        .take(MAX_LINES)
        .toList()

    /** OK (or Back): close it until this profile opens the app again. */
    fun closeForNow() {
        closedThisVisit.update { it + activeProfileId }
    }

    /** "Don't show again": this profile never sees this version's notes again. */
    fun dontShowAgain() {
        prefs.edit().putString(dismissedKey(activeProfileId), version).apply()
        dismissals.update { it + 1 }
        closeForNow()
    }

    fun onAppLeft() {
        leftAppAt = System.currentTimeMillis()
    }

    /** Coming back after a while counts as opening the app again. */
    fun onAppReturned() {
        val left = leftAppAt ?: return
        leftAppAt = null
        if (System.currentTimeMillis() - left >= REOPEN_AFTER_MS) closedThisVisit.value = emptySet()
    }

    private fun dismissedKey(profileId: Int) = "dismissed_version_profile_$profileId"

    private companion object {
        const val PREFS = "pp_whats_new"
        const val KEY_FIRST_VERSION = "first_installed_version"
        const val BUNDLED_NOTES_VERSION = "1.3.3"
        const val MAX_LINES = 12
        /** Leaving the app for this long (TV turned off, another app) means it was reopened. */
        const val REOPEN_AFTER_MS = 30L * 60L * 1000L
    }
}

/** Place once in the activity's root; it shows itself only on the Home screen. */
@Composable
fun PpWhatsNewHost(viewModel: PpWhatsNewViewModel = hiltViewModel()) {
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

    val notes by viewModel.visibleNotes.collectAsState()
    val lines = notes ?: return
    val onHome = PpRouteState.currentRoute?.substringBefore('?')?.substringBefore('/') == "home"
    if (!onHome || !StarfieldVisibility.routeAllowed || PlayerWindowBackdrop.isTransparentRequested) return

    val okFocus = remember { FocusRequester() }
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    val scrollStepPx = with(LocalDensity.current) { 120.dp.toPx() }
    // Up/Down on the remote scroll the list from either button; Left/Right move between them.
    val scrollKeys = Modifier.onPreviewKeyEvent { event ->
        if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
        when (event.nativeKeyEvent.keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                scope.launch { scrollState.animateScrollBy(scrollStepPx) }
                true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                scope.launch { scrollState.animateScrollBy(-scrollStepPx) }
                true
            }
            else -> false
        }
    }

    DisposableEffect(Unit) {
        PpRouteState.whatsNewShowing = true
        onDispose { PpRouteState.whatsNewShowing = false }
    }

    NuvioDialog(
        onDismiss = viewModel::closeForNow,
        title = stringResource(R.string.pp_whats_new_title, BuildConfig.VERSION_NAME),
        width = 600.dp,
        usePlatformDefaultWidth = false
    ) {
        // A fixed-height window for the list keeps the box small; the rest scrolls into view.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 220.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                lines.forEach { line ->
                    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.bodyMedium,
                            color = NuvioTheme.colors.Secondary,
                            modifier = Modifier.padding(end = 10.dp)
                        )
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                            color = NuvioTheme.colors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
        if (scrollState.maxValue > 0) {
            Text(
                text = stringResource(
                    if (scrollState.value < scrollState.maxValue) R.string.pp_whats_new_scroll_hint
                    else R.string.pp_whats_new_end_hint
                ),
                style = MaterialTheme.typography.labelMedium,
                color = NuvioTheme.colors.TextSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            // The button labels must not fill the width: that squeezed the second button to
            // nothing and made the whole box huge.
            Button(
                onClick = viewModel::closeForNow,
                modifier = Modifier
                    .widthIn(min = 120.dp)
                    .focusRequester(okFocus)
                    .then(scrollKeys)
            ) {
                Text(
                    text = stringResource(R.string.pp_whats_new_ok),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1
                )
            }
            Button(
                onClick = viewModel::dontShowAgain,
                colors = ButtonDefaults.colors(
                    containerColor = Color(0x22FFFFFF),
                    contentColor = NuvioTheme.colors.TextSecondary
                ),
                modifier = Modifier.then(scrollKeys)
            ) {
                Text(
                    text = stringResource(R.string.pp_whats_new_dont_show),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1
                )
            }
        }
    }
    LaunchedEffect(Unit) {
        if (!okFocus.requestFocusAfterFrames(frames = 2)) okFocus.requestFocusAfterFrames(frames = 4)
    }
}
