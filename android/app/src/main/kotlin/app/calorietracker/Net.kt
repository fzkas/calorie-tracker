package app.calorietracker

import app.calorietracker.core.offUserAgent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Why a request failed: no connection (or timeout), or the server answered with an error. */
class NetException(
    val offline: Boolean,
) : Exception()

/**
 * The app's only network code: a plain HTTPS GET to Open Food Facts (Android's built-in client, no library).
 * Returns the response body. Throws [NetException].
 */
suspend fun httpGet(url: String): String =
    withContext(Dispatchers.IO) {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8_000
            conn.readTimeout = 12_000
            conn.setRequestProperty("User-Agent", offUserAgent())
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            // OFF answers 404 with a JSON body for unknown products; that is a normal answer.
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            if (code !in 200..299 && code != 404) throw NetException(offline = false)
            stream?.bufferedReader()?.use { it.readText() } ?: throw NetException(offline = false)
        } catch (e: IOException) {
            throw NetException(offline = true)
        } finally {
            conn.disconnect()
        }
    }
