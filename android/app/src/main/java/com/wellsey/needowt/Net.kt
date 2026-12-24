package com.wellsey.needowt

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Something to show the person as it is. [code] is the server's answer, or 0 when it couldn't be reached. */
class NetException(message: String, val code: Int = 0) : IOException(message)

/** Talks to the server. Blocking: call it off the main thread. */
object Net {
    const val NO_ANSWER = "Can't reach the server. Check your connection and the server's address."

    private fun open(server: String, token: String?, method: String, path: String, read: Int): HttpURLConnection =
        (URL(server + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = read
            // The sign-in only ever goes to the address you gave
            instanceFollowRedirects = false
            useCaches = false
            token?.let { setRequestProperty("Authorization", "Bearer $it") }
        }

    fun call(server: String, token: String?, method: String, path: String, body: JSONObject? = null): JSONObject {
        val c = try { open(server, token, method, path, 20_000) } catch (e: Exception) { throw NetException("That address doesn't look right.") }
        try {
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            val o = try { JSONObject(text) } catch (e: Exception) { null }
            if (code in 200..299 && o != null) return o
            if (code in 300..399) throw NetException("That address sends you somewhere else. Try it with https:// at the front.", code)
            if (code >= 502 || o == null) throw NetException(if (code in 200..299 || code == 404) "That isn't a Need Owt? server." else "The server isn't answering. Try again in a minute.", if (code >= 500) 0 else code)
            throw NetException(o.optString("error", "Something went wrong."), code)
        } catch (e: NetException) {
            throw e
        } catch (e: IOException) {
            throw NetException(NO_ANSWER)
        } finally {
            c.disconnect()
        }
    }

    /** Stays connected and calls [heard] with the server's revision each time something changes. Returns when the line drops. */
    fun listen(server: String, token: String, started: (HttpURLConnection) -> Unit, heard: (Long) -> Unit) {
        // The server says it's still there every 25 seconds, so a minute of nothing means the line's gone
        val c = open(server, token, "GET", "/api/events", 60_000)
        try {
            started(c)
            val code = c.responseCode
            if (code != 200) throw NetException("", code)
            c.inputStream.bufferedReader().use { r ->
                while (true) {
                    val line = r.readLine() ?: return
                    if (line.startsWith("data: ")) line.substring(6).trim().toLongOrNull()?.let(heard)
                }
            }
        } finally {
            c.disconnect()
        }
    }

    /** What someone typed as the server's address, made whole. Home network addresses rarely have https. */
    fun address(typed: String): String {
        val s = typed.trim().trimEnd('/')
        if (s.isEmpty()) return ""
        val whole = if (s.contains("://")) s else {
            val host = s.substringBefore('/').substringBefore(':')
            val home = host.matches(Regex("[\\d.]+")) || !host.contains('.') || host.endsWith(".local") || host.endsWith(".lan")
            (if (home) "http://" else "https://") + s
        }
        val u = try { URL(whole) } catch (e: Exception) { return "" }
        if (u.protocol != "http" && u.protocol != "https" || u.host.isEmpty()) return ""
        return "${u.protocol}://${u.host}" + if (u.port > 0) ":${u.port}" else ""
    }
}
