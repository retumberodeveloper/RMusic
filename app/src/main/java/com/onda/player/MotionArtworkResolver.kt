/*
 * RMusic - reproductor de musica para Android
 * Copyright (C) 2026 Retumbero
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.onda.player

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

internal data class MotionArtworkResult(
    val videoUrl: String,
    val provider: String
)

/**
 * Resuelve Apple Motion Artwork por artista y álbum.
 * Esta versión utiliza únicamente Apple Motion Artwork; no mantiene integración Spotify.
 * Solo se conserva temporalmente el índice de metadatos (URL/resultado por álbum); el vídeo
 * siempre se reproduce en streaming y no se guarda como archivo local.
 */
internal object MotionArtworkResolver {
    private const val CACHE_NAME = "rmusic_motion_artwork_cache"
    private const val APPLE_STORE_FRONT = "us"
    private const val SUCCESS_TTL_MS = 12L * 60L * 60L * 1000L
    private const val MISS_TTL_MS = 3L * 60L * 60L * 1000L
    private const val MAX_CACHED_ALBUMS = 400

    private val assetRegex = Regex("""(/assets/[^"']+\.js)""")
    private val jwtRegex = Regex("""["'](eyJ[A-Za-z0-9_=-]+\.[A-Za-z0-9_=-]+\.[A-Za-z0-9_=-]+)["']""")
    private val qualifierRegex = Regex("""\s*[\(\[][^)\]]*[\)\]]""")
    private val releaseSuffixRegex = Regex("""(?i)\s+-\s+(single|ep)$""")

    @Volatile private var appleDeveloperToken: String? = null
    @Volatile private var appleTokenFetchedAt = 0L

    suspend fun resolve(context: Context, track: Track): MotionArtworkResult? = withContext(Dispatchers.IO) {
        if (track.title.isBlank() || track.artist.isBlank() ||
            track.album.isBlank() || track.album.equals("Sin álbum", ignoreCase = true)
        ) return@withContext null

        val app = context.applicationContext
        val prefs = app.getSharedPreferences(CACHE_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        pruneAlbumMetadataCache(prefs, now)
        val albumKey = albumCacheKey(track)
        val timestampKey = "a_t_$albumKey"
        val urlKey = "a_u_$albumKey"
        val cachedAt = prefs.getLong(timestampKey, 0L)
        val cachedUrl = prefs.getString(urlKey, null)
        val ttl = if (cachedUrl.isNullOrBlank()) MISS_TTL_MS else SUCCESS_TTL_MS

        if (cachedAt > 0L && now - cachedAt < ttl) {
            // LRU por último uso: recordamos más álbumes reproducidos recientemente.
            prefs.edit().putLong(timestampKey, now).apply()
            return@withContext cachedUrl?.takeIf { it.isNotBlank() }
                ?.let { MotionArtworkResult(it, "Apple Music") }
        }

        val appleUrl = runCatching { findAppleMotionArtwork(track) }
            .onFailure { Log.w("RMusicMotion", "Apple Motion Artwork no disponible: ${it.message}") }
            .getOrNull()
        prefs.edit().putString(urlKey, appleUrl.orEmpty()).putLong(timestampKey, now).apply()
        pruneAlbumMetadataCache(prefs, now)
        appleUrl?.let { MotionArtworkResult(it, "Apple Music") }
    }

    /**
     * Conserva solo referencias de metadatos de álbumes reproducidos recientemente.
     * No descarga ni almacena los archivos MP4/HLS: Media3 los transmite desde Apple Music.
     */
    private fun pruneAlbumMetadataCache(
        prefs: android.content.SharedPreferences,
        now: Long
    ) {
        val timestamps = prefs.all.entries
            .filter { it.key.startsWith("a_t_") && it.value is Long }
            .mapNotNull { entry ->
                val key = entry.key.removePrefix("a_t_")
                val timestamp = entry.value as? Long ?: return@mapNotNull null
                key to timestamp
            }
        val edit = prefs.edit()
        val expired = timestamps.filter { (key, timestamp) ->
            val cachedUrl = prefs.getString("a_u_$key", null)
            val ttl = if (cachedUrl.isNullOrBlank()) MISS_TTL_MS else SUCCESS_TTL_MS
            now - timestamp > ttl
        }
        expired.forEach { (key, _) ->
            edit.remove("a_t_$key")
            edit.remove("a_u_$key")
        }
        val remaining = timestamps.filterNot { it in expired }.sortedByDescending { it.second }
        remaining.drop(MAX_CACHED_ALBUMS).forEach { (key, _) ->
            edit.remove("a_t_$key")
            edit.remove("a_u_$key")
        }
        edit.apply()
    }

    fun invalidate(context: Context, track: Track) {
        val albumKey = albumCacheKey(track)
        context.applicationContext.getSharedPreferences(CACHE_NAME, Context.MODE_PRIVATE)
            .edit().remove("a_u_$albumKey").remove("a_t_$albumKey")
            .apply()
    }

    private fun albumCacheKey(track: Track): String = sha256(
        normalizeMotionText(track.artist) + "|" + normalizeMotionText(track.album)
    )


    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun findAppleMotionArtwork(track: Track): String? {
        val token = getAppleDeveloperToken() ?: return null
        val term = URLEncoder.encode("${track.artist} ${track.album}", "UTF-8")
        val url = "https://amp-api.music.apple.com/v1/catalog/$APPLE_STORE_FRONT/search?term=$term&types=albums&limit=10&extend=editorialVideo"
        var body = httpRequest(url, "GET", headers = mapOf(
            "Authorization" to "Bearer $token",
            "Origin" to "https://music.apple.com",
            "Accept" to "application/json"
        )) ?: return null
        if (body.status == 401) {
            synchronized(this) { appleDeveloperToken = null; appleTokenFetchedAt = 0L }
            val refreshed = getAppleDeveloperToken() ?: return null
            body = httpRequest(url, "GET", headers = mapOf(
                "Authorization" to "Bearer $refreshed",
                "Origin" to "https://music.apple.com",
                "Accept" to "application/json"
            )) ?: return null
        }
        if (body.status != 200) return null
        val data = JSONObject(body.text).optJSONObject("results")
            ?.optJSONObject("albums")?.optJSONArray("data") ?: return null

        var bestUrl: String? = null
        var bestRank = -1
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val attrs = item.optJSONObject("attributes") ?: continue
            val remoteArtist = attrs.optString("artistName")
            val remoteAlbum = attrs.optString("name")
            if (!artistNamesMatch(track.artist, remoteArtist)) continue
            val score = albumNameScore(track.album, remoteAlbum)
            if (score == 0) continue

            val editorial = attrs.optJSONObject("editorialVideo") ?: continue
            val square = editorial.optJSONObject("motionDetailSquare")?.optString("video").orEmpty()
            val tall = editorial.optJSONObject("motionDetailTall")?.optString("video").orEmpty()
            val candidate = square.ifBlank { tall }
            if (candidate.isBlank() || !candidate.startsWith("https://", true)) continue
            val rank = score * 2 + if (square.isNotBlank()) 1 else 0
            if (rank > bestRank) { bestRank = rank; bestUrl = candidate }
        }
        return bestUrl
    }

    private fun getAppleDeveloperToken(): String? {
        val now = System.currentTimeMillis()
        appleDeveloperToken?.let { if (now - appleTokenFetchedAt < 12L * 60L * 60L * 1000L) return it }
        synchronized(this) {
            appleDeveloperToken?.let { if (now - appleTokenFetchedAt < 12L * 60L * 60L * 1000L) return it }
            val page = httpRequest("https://music.apple.com/us/browse", "GET")?.takeIf { it.status == 200 }?.text ?: return null
            jwtRegex.find(page)?.groupValues?.getOrNull(1)?.let { token ->
                appleDeveloperToken = token
                appleTokenFetchedAt = now
                return token
            }
            val assets = assetRegex.findAll(page).map { it.groupValues[1] }
                .filter { path ->
                    val lower = path.lowercase(Locale.ROOT)
                    lower.contains("index") || lower.contains("web-client") || lower.contains("apple-music")
                }.distinct().take(12)
            for (asset in assets) {
                val js = httpRequest("https://music.apple.com$asset", "GET")?.takeIf { it.status == 200 }?.text ?: continue
                val token = jwtRegex.find(js)?.groupValues?.getOrNull(1) ?: continue
                appleDeveloperToken = token
                appleTokenFetchedAt = now
                return token
            }
            return null
        }
    }

    internal data class HttpBody(val status: Int, val text: String)

    internal fun httpRequest(
        address: String,
        method: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        contentType: String? = null
    ): HttpBody? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(address).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 8_000
                readTimeout = 10_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                headers.forEach { (key, value) -> setRequestProperty(key, value) }
                if (body != null) {
                    doOutput = true
                    if (contentType != null) setRequestProperty("Content-Type", contentType)
                }
            }
            if (body != null) connection.outputStream.use { it.write(body) }
            val status = connection.responseCode
            val stream = if (status in 200..399) connection.inputStream else connection.errorStream
            val text = stream?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > 12 * 1024 * 1024) throw IllegalStateException("Respuesta demasiado grande")
                    out.write(buffer, 0, read)
                }
                out.toString(Charsets.UTF_8.name())
            }.orEmpty()
            HttpBody(status, text)
        } catch (error: Exception) {
            Log.d("RMusicMotion", "Solicitud de Motion Artwork falló: ${error.message}")
            null
        } finally {
            connection?.disconnect()
        }
    }

    internal fun normalizeMotionText(value: String): String {
        val noAccents = Normalizer.normalize(value.lowercase(Locale.ROOT).replace("&", " and "), Normalizer.Form.NFD)
        val out = StringBuilder()
        var pendingSpace = false
        noAccents.codePoints().forEach { cp ->
            val type = Character.getType(cp)
            if (type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt()) {
                // Elimina marcas diacríticas latinas. Conserva otras escrituras sin alterarlas.
                if (out.isNotEmpty() && out.last().code in 0x61..0x7A) return@forEach
            }
            if (Character.isLetterOrDigit(cp)) {
                if (pendingSpace && out.isNotEmpty()) out.append(' ')
                out.appendCodePoint(cp)
                pendingSpace = false
            } else pendingSpace = true
        }
        return out.toString().trim()
    }

    internal fun artistNamesMatch(local: String, remote: String): Boolean {
        val a = normalizeMotionText(local).removePrefix("the ")
        val b = normalizeMotionText(remote).removePrefix("the ")
        if (a.isBlank() || b.isBlank()) return false
        return a == b || " $a ".contains(" $b ") || " $b ".contains(" $a ")
    }

    internal fun albumNameScore(local: String, remote: String): Int {
        val a = normalizeMotionText(local)
        val b = normalizeMotionText(remote)
        if (a.isNotBlank() && a == b) return 2
        fun strip(value: String): String = releaseSuffixRegex.replace(
            qualifierRegex.replace(value.trim(), ""), ""
        ).trim()
        val strippedA = normalizeMotionText(strip(local))
        val strippedB = normalizeMotionText(strip(remote))
        return if (strippedA.isNotBlank() && strippedA == strippedB) 1 else 0
    }
}

