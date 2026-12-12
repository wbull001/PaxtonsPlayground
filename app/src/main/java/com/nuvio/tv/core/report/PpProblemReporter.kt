package com.nuvio.tv.core.report

import android.os.Build
import com.nuvio.tv.BuildConfig
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Paxton's Playground: "Report a problem" sends a push notification to the owner's phone
 * through ntfy (https://ntfy.sh, or a self-hosted ntfy server).
 *
 * The topic address comes from PP_REPORT_NTFY_URL in local.properties, so it never lands in
 * the public repo. Reports never include stream links: those carry debrid keys.
 */
object PpProblemReporter {

    data class Report(
        val profileName: String?,
        val title: String,
        val problem: String,
        val errorCode: String?,
        val sourceName: String?,
        val addonName: String?,
        val playerEngine: String?,
        val positionMs: Long?,
        val durationMs: Long?
    )

    private val topicUrl: String
        get() = BuildConfig.PP_REPORT_NTFY_URL.trim()

    val isConfigured: Boolean
        get() = topicUrl.startsWith("https://") || topicUrl.startsWith("http://")

    /** Sends the report; the result is a short id the viewer can read out if asked. */
    suspend fun send(report: Report): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            check(isConfigured) { "Reports are not set up" }
            val who = report.profileName?.takeIf { it.isNotBlank() } ?: "Someone"
            val notificationTitle = "$who: problem with ${report.title}".take(120)
            val body = buildString {
                appendLine(report.problem)
                report.errorCode?.let { appendLine("Error code: $it") }
                report.sourceName?.takeIf { it.isNotBlank() }?.let { appendLine("Source: ${it.lineSequence().first().take(80)}") }
                report.addonName?.takeIf { it.isNotBlank() }?.let { appendLine("Addon: $it") }
                report.playerEngine?.let { appendLine("Player: $it") }
                if (report.positionMs != null && report.durationMs != null && report.durationMs > 0L) {
                    appendLine("At ${formatTime(report.positionMs)} of ${formatTime(report.durationMs)}")
                }
                appendLine("TV: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})")
                append("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            }
            val query = listOf(
                "title" to notificationTitle,
                "tags" to "tv,warning",
                "priority" to "4"
            ).joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
            val separator = if (topicUrl.contains('?')) "&" else "?"
            val connection = URL("$topicUrl$separator$query").openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "POST"
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "text/plain; charset=utf-8")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                if (status !in 200..299) error("Report server answered $status")
                val response = connection.inputStream.bufferedReader().use { it.readText() }
                runCatching { JSONObject(response).optString("id") }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?.take(8)
                    ?: "sent"
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun formatTime(ms: Long): String {
        val totalSeconds = ms / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds)
        else "%d:%02d".format(minutes, seconds)
    }
}
