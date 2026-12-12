package com.nuvio.tv.ui.screens.player

import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.tmdb.PpMovieFactsService
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme

/** A small heads-up in the corner: "Stick around, there's a scene after the credits." */
@Composable
internal fun PpAfterCreditsBanner(
    visible: Boolean,
    during: Boolean,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically { -it / 2 },
        exit = fadeOut() + slideOutVertically { -it / 2 },
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .padding(top = 32.dp, end = 40.dp)
                .widthIn(max = 420.dp)
                .background(Color.Black.copy(alpha = 0.78f), RoundedCornerShape(14.dp))
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            Text(
                text = stringResource(R.string.pp_credits_scene_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White
            )
            Text(
                text = stringResource(
                    if (during) R.string.pp_credits_scene_during else R.string.pp_credits_scene_after
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.8f)
            )
        }
    }
}

/** Shown instead of a "movie" that turned out to be a trailer or a short clip. */
@Composable
internal fun PpNotAvailableOverlay(
    info: PpNotAvailable,
    onTryAnotherSource: () -> Unit,
    onBack: () -> Unit
) {
    val tryFocus = remember { FocusRequester() }
    LaunchedEffect(info) {
        if (!tryFocus.requestFocusAfterFrames(frames = 0)) tryFocus.requestFocusAfterFrames(frames = 2)
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.92f))
            .zIndex(4f)
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (native.action == KeyEvent.ACTION_UP && native.keyCode == KeyEvent.KEYCODE_BACK) {
                    onBack()
                    true
                } else {
                    false
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
            modifier = Modifier.padding(horizontal = NuvioTheme.spacing.xxl)
        ) {
            Text(
                text = stringResource(
                    if (info.comingLater || info.digitalRelease == null) R.string.pp_not_available_title
                    else R.string.pp_only_trailer_title
                ),
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White
            )
            Text(
                text = stringResource(R.string.pp_not_available_body, info.fileMinutes, info.runtimeMinutes),
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White.copy(alpha = 0.75f),
                textAlign = TextAlign.Center
            )
            val release = info.digitalRelease
            Text(
                text = when {
                    release != null && info.comingLater ->
                        stringResource(R.string.pp_coming_digital, PpMovieFactsService.formatDate(release))
                    release != null ->
                        stringResource(R.string.pp_out_try_other_source)
                    else -> stringResource(R.string.pp_release_unknown)
                },
                style = MaterialTheme.typography.titleMedium,
                color = NuvioTheme.colors.Secondary,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(NuvioTheme.spacing.md))
            Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)) {
                PlayerOverlayButton(
                    text = stringResource(R.string.pp_try_another_source),
                    onClick = onTryAnotherSource,
                    primary = true,
                    modifier = Modifier.focusRequester(tryFocus)
                )
                PlayerOverlayButton(
                    text = stringResource(R.string.pp_go_back),
                    onClick = onBack,
                    primary = false
                )
            }
        }
    }
}
