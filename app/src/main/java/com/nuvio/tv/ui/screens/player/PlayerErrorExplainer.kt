package com.nuvio.tv.ui.screens.player

import androidx.annotation.StringRes
import com.nuvio.tv.R

/**
 * Paxton's Playground: turns the player's technical error text into one plain sentence for the
 * error screen, plus a short code to pass along when reporting a problem. Display only: the
 * player's own retry and fallback logic still reads the original text.
 */
internal object PlayerErrorExplainer {

    data class Explanation(@StringRes val textRes: Int, val code: String?)

    private val exoCodePattern = Regex("""\[(ERROR_CODE_[A-Z0-9_]+)]""")
    private val httpPattern = Regex("""\bHTTP(?: error)? (\d{3})\b""", RegexOption.IGNORE_CASE)
    private val mpvCodePattern = Regex("""\b(MPV_ERROR_[A-Z_]+)\b""")

    fun explain(message: String?): Explanation? {
        if (message.isNullOrBlank()) return null
        val httpCode = httpPattern.find(message)?.groupValues?.get(1)?.toIntOrNull()
        val exoName = exoCodePattern.find(message)?.groupValues?.get(1)
        val mpvName = mpvCodePattern.find(message)?.groupValues?.get(1)

        if (httpCode != null) {
            return Explanation(httpText(httpCode), "HTTP $httpCode")
        }
        if (exoName != null) {
            val text = exoText(exoName.removePrefix("ERROR_CODE_")) ?: return null
            return Explanation(text, exoName.removePrefix("ERROR_CODE_"))
        }
        val text = mpvText(mpvName, message.lowercase()) ?: return null
        return Explanation(text, mpvName?.removePrefix("MPV_ERROR_")?.let { "MPV $it" })
    }

    @StringRes
    private fun httpText(code: Int): Int = when (code) {
        401, 410 -> R.string.pp_err_link_expired
        403 -> R.string.pp_err_blocked
        404 -> R.string.pp_err_link_gone
        429 -> R.string.pp_err_rate_limited
        in 500..599 -> R.string.pp_err_server_down
        else -> R.string.pp_err_blocked
    }

    @StringRes
    private fun exoText(name: String): Int? = when {
        name == "DECODING_FORMAT_EXCEEDS_CAPABILITIES" -> R.string.pp_err_too_demanding
        name == "DECODER_INIT_FAILED" ||
            name == "DECODER_QUERY_FAILED" ||
            name == "DECODING_FORMAT_UNSUPPORTED" ||
            name == "PARSING_CONTAINER_UNSUPPORTED" ||
            name == "VIDEO_FRAME_PROCESSOR_INIT_FAILED" -> R.string.pp_err_format_unsupported
        name == "DECODING_FAILED" ||
            name == "VIDEO_FRAME_PROCESSING_FAILED" -> R.string.pp_err_damaged
        name == "DECODING_RESOURCES_RECLAIMED" -> R.string.pp_err_resources
        name.startsWith("AUDIO_TRACK_") -> R.string.pp_err_audio
        name == "IO_NETWORK_CONNECTION_FAILED" -> R.string.pp_err_no_connection
        name == "IO_NETWORK_CONNECTION_TIMEOUT" || name == "TIMEOUT" -> R.string.pp_err_timeout
        name == "IO_INVALID_HTTP_CONTENT_TYPE" ||
            name == "PARSING_CONTAINER_MALFORMED" ||
            name == "PARSING_MANIFEST_MALFORMED" ||
            name == "PARSING_MANIFEST_UNSUPPORTED" -> R.string.pp_err_not_video
        name == "IO_FILE_NOT_FOUND" -> R.string.pp_err_link_gone
        name == "IO_NO_PERMISSION" || name == "IO_CLEARTEXT_NOT_PERMITTED" -> R.string.pp_err_not_allowed
        name == "IO_READ_POSITION_OUT_OF_RANGE" -> R.string.pp_err_ended_early
        name == "BEHIND_LIVE_WINDOW" -> R.string.pp_err_live_behind
        name.startsWith("DRM_") -> R.string.pp_err_protected
        name == "IO_BAD_HTTP_STATUS" -> R.string.pp_err_blocked
        name.startsWith("IO_") -> R.string.pp_err_loading
        else -> R.string.pp_err_generic
    }

    @StringRes
    private fun mpvText(name: String?, lower: String): Int? = when {
        name == "MPV_ERROR_UNKNOWN_FORMAT" ||
            lower.contains("failed to recognize file format") ||
            lower.contains("unrecognized file format") -> R.string.pp_err_not_video
        name == "MPV_ERROR_AO_INIT_FAILED" ||
            lower.contains("could not open audio") ||
            lower.contains("audio output") -> R.string.pp_err_audio
        name == "MPV_ERROR_VO_INIT_FAILED" ||
            lower.contains("video output") ||
            lower.contains("no decoder") ||
            lower.contains("codec not supported") -> R.string.pp_err_format_unsupported
        name == "MPV_ERROR_NOTHING_TO_PLAY" ||
            lower.contains("no video or audio") -> R.string.pp_err_no_media
        name == "MPV_ERROR_LOADING_FAILED" ||
            lower.contains("loading failed") ||
            lower.contains("failed to open") -> R.string.pp_err_loading
        lower.contains("timed out") || lower.contains("timeout") -> R.string.pp_err_timeout
        name != null -> R.string.pp_err_generic
        else -> null
    }
}
