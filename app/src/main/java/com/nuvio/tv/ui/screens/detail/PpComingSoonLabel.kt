package com.nuvio.tv.ui.screens.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.tmdb.PpMovieFacts
import com.nuvio.tv.core.tmdb.PpMovieFactsService
import com.nuvio.tv.core.tmdb.PpStreamingLock
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Paxton's Playground: looks up a movie's release dates for its details page. */
@HiltViewModel
class PpComingSoonViewModel @Inject constructor(
    private val factsService: PpMovieFactsService
) : ViewModel() {
    private val _facts = MutableStateFlow<PpMovieFacts?>(null)
    val facts: StateFlow<PpMovieFacts?> = _facts
    private var loadedFor: String? = null

    fun load(movieId: String) {
        if (loadedFor == movieId) return
        loadedFor = movieId
        _facts.value = null
        viewModelScope.launch {
            _facts.value = runCatching { factsService.factsFor(movieId) }.getOrNull()
        }
    }
}

/**
 * The movie's streaming lock for today, or null when it can be played. Re-checks at every
 * midnight while the page is open, so the Play button turns back on by itself on the release
 * date (and on reopening the page on a later day).
 */
@Composable
internal fun rememberPpStreamingLock(meta: Meta): PpStreamingLock? {
    if (meta.type != ContentType.MOVIE) return null
    val viewModel: PpComingSoonViewModel = hiltViewModel()
    LaunchedEffect(meta.id) { viewModel.load(meta.id) }
    val facts by viewModel.facts.collectAsState()
    var today by remember { mutableStateOf(LocalDate.now()) }
    val lock = facts?.streamingLock(today)
    LaunchedEffect(lock?.unlocksOn) {
        if (lock == null) return@LaunchedEffect
        while (true) {
            val now = ZonedDateTime.now()
            val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
            delay(Duration.between(now, nextMidnight).toMillis().coerceAtLeast(1_000L) + 1_000L)
            today = LocalDate.now()
        }
    }
    return lock
}

/** "Streams for this will be available on Jan 14, 2027." shown under the buttons. */
@Composable
internal fun PpStreamingLockMessage(lock: PpStreamingLock, modifier: Modifier = Modifier) {
    val today = LocalDate.now()
    val digital = lock.digitalRelease
    val theatrical = lock.theatricalRelease
    val text = when {
        digital != null ->
            stringResource(R.string.pp_streams_available_on, PpMovieFactsService.formatDate(digital))
        theatrical != null && theatrical.isAfter(today) ->
            stringResource(R.string.pp_streams_not_released, PpMovieFactsService.formatDate(theatrical))
        theatrical != null ->
            stringResource(R.string.pp_streams_in_theaters, PpMovieFactsService.formatDate(theatrical))
        else -> stringResource(R.string.pp_release_unknown)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .padding(top = 14.dp)
            .widthIn(max = 620.dp)
            .background(Color(0xE68A5A00), RoundedCornerShape(10.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Icon(
            imageVector = Icons.Filled.Schedule,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = Color.White
        )
    }
}
