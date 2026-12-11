package com.nuvio.tv.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.nuvio.tv.core.player.PlayerWindowBackdrop
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/*
 * Paxton's Playground: a living night sky behind the UI.
 *
 * Twinkling stars drift slowly in three depth layers over a soft nebula glow, with the
 * occasional shooting star. The clock ticks at about 30 fps and is only read inside the
 * Canvas draw block, so each tick redraws the sky without recomposing any screen.
 * Nothing is drawn while the video player is up.
 */

/** Shared switch for the app-wide starfield. */
object StarfieldVisibility {
    /** False while the video player route is showing. MainActivity keeps this in sync. */
    var routeAllowed by mutableStateOf(true)

    /** Screens on display that paint their own full-screen backdrop and hide the sky. */
    var coveringScreens by mutableIntStateOf(0)
}

/**
 * Call from a screen that covers the whole sky with its own backdrop (Modern home), so the
 * background starfield stops drawing underneath it while it is on screen.
 */
@Composable
fun CoverStarfield() {
    DisposableEffect(Unit) {
        StarfieldVisibility.coveringScreens++
        onDispose {
            StarfieldVisibility.coveringScreens = (StarfieldVisibility.coveringScreens - 1).coerceAtLeast(0)
        }
    }
}

/** True while the app-wide starfield is drawn behind the screens. */
@Composable
fun starfieldActive(): Boolean =
    StarfieldVisibility.routeAllowed &&
        StarfieldVisibility.coveringScreens == 0 &&
        !PlayerWindowBackdrop.isTransparentRequested

/**
 * Background for a full-screen root: transparent while the starfield shows through it,
 * otherwise the normal theme background.
 */
@Composable
fun screenBackground(): Color =
    if (starfieldActive()) Color.Transparent else NuvioTheme.colors.Background

/** Draws the app-wide starfield when it is active. Place it first inside the root container. */
@Composable
fun StarfieldHost() {
    if (starfieldActive()) {
        StarfieldBackground(modifier = Modifier.fillMaxSize())
    }
}

/** Full sky: theme background, nebula glow, stars and shooting stars. */
@Composable
fun StarfieldBackground(modifier: Modifier = Modifier) {
    val stars = remember { makeStars(STAR_COUNT, seed = 7) }
    val clock = rememberStarClock()
    val base = NuvioTheme.colors.Background
    Canvas(modifier = modifier) {
        val t = clock.floatValue
        drawRect(color = base)
        drawNebula(t)
        drawStars(stars, t, null)
        drawShootingStar(t, null)
    }
}

/**
 * Stars only, for layering over the Modern home hero artwork. They fade out over the
 * artwork and show where the hero fades into the background (left side and bottom).
 */
@Composable
fun HeroStarfieldOverlay(modifier: Modifier = Modifier) {
    val stars = remember { makeStars(HERO_STAR_COUNT, seed = 11) }
    val clock = rememberStarClock()
    Canvas(modifier = modifier) {
        val t = clock.floatValue
        drawStars(stars, t, ::heroMask)
        drawShootingStar(t, ::heroMask)
    }
}

private const val STAR_COUNT = 170
private const val HERO_STAR_COUNT = 110
private const val FRAME_DELAY_MS = 33L
private const val SHOOT_INTERVAL_S = 9f
private const val SHOOT_DURATION_S = 1.1f
private val TWO_PI = (2.0 * PI).toFloat()
private val DEG_TO_RAD = (PI / 180.0).toFloat()

private val StarWhite = Color(0xFFFFFFFF)
private val StarBlue = Color(0xFFCFE0FF)
private val StarWarm = Color(0xFFFFE7C2)
private val NebulaViolet = Color(0xFF3A1F8F)
private val NebulaRed = Color(0xFFD7262E)
private val NebulaGold = Color(0xFFFACC15)

private class Star(
    val x: Float,
    val y: Float,
    val radius: Float,
    val baseAlpha: Float,
    val twinklePeriod: Float,
    val phase: Float,
    val drift: Float,
    val color: Color,
    val glow: Boolean
)

private fun makeStars(count: Int, seed: Int): List<Star> {
    val r = Random(seed)
    return List(count) {
        val layer = r.nextInt(3) // 0 = far away, 2 = close
        val roll = r.nextFloat()
        Star(
            x = r.nextFloat(),
            y = r.nextFloat(),
            radius = when (layer) {
                0 -> 0.6f + r.nextFloat() * 0.5f
                1 -> 0.9f + r.nextFloat() * 0.7f
                else -> 1.3f + r.nextFloat() * 1.0f
            },
            baseAlpha = when (layer) {
                0 -> 0.35f
                1 -> 0.55f
                else -> 0.80f
            } + r.nextFloat() * 0.2f,
            twinklePeriod = 2.5f + r.nextFloat() * 5.5f,
            phase = r.nextFloat(),
            // screen widths per second: far stars barely move, close ones cross in ~3 minutes
            drift = when (layer) {
                0 -> 0.0015f
                1 -> 0.0030f
                else -> 0.0055f
            },
            color = when {
                roll < 0.70f -> StarWhite
                roll < 0.86f -> StarBlue
                else -> StarWarm
            },
            glow = layer == 2 && r.nextFloat() < 0.35f
        )
    }
}

/** Seconds since the sky appeared, updated about 30 times a second. */
@Composable
private fun rememberStarClock(): MutableFloatState {
    val seconds = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val offset = seconds.floatValue
        var start = -1L
        while (true) {
            withFrameMillis { now ->
                if (start < 0L) start = now
                seconds.floatValue = offset + (now - start) / 1000f
            }
            delay(FRAME_DELAY_MS)
        }
    }
    return seconds
}

private fun smooth(v: Float): Float {
    val c = v.coerceIn(0f, 1f)
    return c * c * (3f - 2f * c)
}

/** 1 where the Modern home hero fades into the background, 0 over the artwork. */
private fun heroMask(x: Float, y: Float): Float {
    val left = smooth((0.62f - x) / 0.47f)
    val bottom = smooth((y - 0.50f) / 0.40f)
    return max(left, bottom)
}

private fun DrawScope.drawNebula(t: Float) {
    val w = size.width
    val h = size.height
    val r = max(w, h)
    val a = TWO_PI * (t / 90f)
    val b = TWO_PI * (t / 120f) + 1.7f
    val c1 = Offset(w * (0.18f + 0.05f * sin(a)), h * (0.82f + 0.04f * cos(a)))
    val c2 = Offset(w * (0.86f + 0.04f * sin(b)), h * (0.18f + 0.05f * cos(b)))
    val c3 = Offset(w * (0.55f + 0.06f * cos(b * 0.7f)), h * (0.55f + 0.05f * sin(a * 0.8f)))
    drawCircle(
        brush = Brush.radialGradient(listOf(NebulaViolet.copy(alpha = 0.22f), Color.Transparent), center = c1, radius = r * 0.45f),
        radius = r * 0.45f,
        center = c1
    )
    drawCircle(
        brush = Brush.radialGradient(listOf(NebulaRed.copy(alpha = 0.10f), Color.Transparent), center = c2, radius = r * 0.38f),
        radius = r * 0.38f,
        center = c2
    )
    drawCircle(
        brush = Brush.radialGradient(listOf(NebulaGold.copy(alpha = 0.035f), Color.Transparent), center = c3, radius = r * 0.30f),
        radius = r * 0.30f,
        center = c3
    )
}

private fun DrawScope.drawStars(stars: List<Star>, t: Float, mask: ((Float, Float) -> Float)?) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val scale = min(w, h) / 1080f * 1.25f
    for (s in stars) {
        var x = (s.x - s.drift * t) % 1f
        if (x < 0f) x += 1f
        val m = mask?.invoke(x, s.y) ?: 1f
        if (m <= 0.01f) continue
        val twinkle = 0.5f + 0.5f * sin(TWO_PI * (t / s.twinklePeriod + s.phase))
        val alpha = (s.baseAlpha * (0.30f + 0.70f * twinkle) * m).coerceIn(0f, 1f)
        val center = Offset(x * w, s.y * h)
        val radius = s.radius * scale
        if (s.glow) {
            drawCircle(color = s.color, radius = radius * 3.2f, center = center, alpha = alpha * 0.12f)
        }
        drawCircle(color = s.color, radius = radius, center = center, alpha = alpha)
    }
}

private fun DrawScope.drawShootingStar(t: Float, mask: ((Float, Float) -> Float)?) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val slot = floor(t / SHOOT_INTERVAL_S).toInt()
    val local = t - slot * SHOOT_INTERVAL_S
    if (local > SHOOT_DURATION_S) return
    val rnd = Random(slot * 7919 + 17)
    if (rnd.nextFloat() < 0.35f) return // skip some windows so they feel random
    val p = local / SHOOT_DURATION_S
    val angle = (155f + rnd.nextFloat() * 30f) * DEG_TO_RAD // heading down and to the left
    val dir = Offset(cos(angle), sin(angle))
    val start = Offset((0.30f + rnd.nextFloat() * 0.65f) * w, rnd.nextFloat() * 0.35f * h)
    val travel = (0.35f + rnd.nextFloat() * 0.20f) * w
    val head = start + dir * (travel * p)
    val tail = head - dir * (w * 0.12f * min(1f, p * 3f))
    val fade = when {
        p < 0.15f -> p / 0.15f
        p > 0.75f -> (1f - p) / 0.25f
        else -> 1f
    }
    val m = mask?.invoke(head.x / w, head.y / h) ?: 1f
    val a = (fade * m).coerceIn(0f, 1f)
    if (a <= 0.01f) return
    val scale = min(w, h) / 1080f
    drawLine(
        brush = Brush.linearGradient(listOf(Color.Transparent, StarWhite.copy(alpha = 0.9f * a)), start = tail, end = head),
        start = tail,
        end = head,
        strokeWidth = 2.4f * scale,
        cap = StrokeCap.Round
    )
    drawCircle(color = StarWhite, radius = 7f * scale, center = head, alpha = a * 0.15f)
    drawCircle(color = StarWhite, radius = 2.4f * scale, center = head, alpha = a)
}
