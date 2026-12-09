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

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import kotlin.math.abs

/** A chorus timestamp returned by Songle's public, documented music-structure API. */
internal data class OnlineBestPart(
    val startMs: Long,
    val endMs: Long,
    val sourceUrl: String,
    val provider: String = "Songle",
)

/**
 * Resolves a Best Part from an online song catalogue. This class never opens, decodes,
 * fingerprints or analyses the user's local audio. It searches Songle by track metadata,
 * then reads the chorus/repeat annotations already stored for the matching source URL.
 */
internal object SongleBestPartFinder {
    private const val BASE = "https://widget.songle.jp/api/v1"
    private const val SEARCH_TIMEOUT_MS = 8_000
    private const val CHORUS_TIMEOUT_MS = 8_000
    private const val MAX_DURATION_DELTA_MS = 18_000L
    private const val MIN_START_MS = 12_000L
    private const val MIN_SEGMENT_MS = 8_000L

    private data class SongCandidate(
        val title: String,
        val artist: String,
        val url: String,
        val durationMs: Long,
        val score: Double,
    )

    private data class SegmentCandidate(
        val startMs: Long,
        val durationMs: Long,
        val repeatCount: Int,
        val isChorus: Boolean,
    )

    fun find(track: Track): OnlineBestPart? {
        if (track.title.isBlank() || track.artist.isBlank() || track.artist == UNKNOWN || track.durationMs <= 0L) return null
        val query = listOf(clean(track.title), clean(firstArtist(track.artist)), track.albumName.takeIf { it.isNotBlank() && it != "Sin álbum" })
            .filterNotNull().filter { it.isNotBlank() }.joinToString(" ")
        val searchJson = requestJson("$BASE/songs/search.json?q=${encode(query)}", SEARCH_TIMEOUT_MS)
        val preciseMatch = searchJson?.let { collectSongCandidates(it).mapNotNull { json -> candidateFrom(json, track) }.maxByOrNull { it.score } }
        val selected = preciseMatch ?: run {
            if (normalize(query) == normalize(clean(track.title))) return null
            val titleOnly = requestJson("$BASE/songs/search.json?q=${encode(clean(track.title))}", SEARCH_TIMEOUT_MS) ?: return null
            collectSongCandidates(titleOnly).mapNotNull { candidateFrom(it, track) }.maxByOrNull { it.score }
        } ?: return null

        val chorusJson = requestJson("$BASE/song/chorus.json?url=${encode(selected.url)}", CHORUS_TIMEOUT_MS)
        val start = chorusJson?.let { selectBestPartStart(it, track.durationMs) }
            ?: return null
        val end = (start + 15_000L).coerceAtMost(track.durationMs)
        return OnlineBestPart(start, end, selected.url)
    }

    /** Public for fixture-based tests. Songle's documented times are milliseconds; seconds are accepted defensively. */
    internal fun selectBestPartStart(root: JSONObject, trackDurationMs: Long): Long? {
        if (trackDurationMs < 20_000L) return null
        fun candidatesFrom(groups: List<JSONObject>): List<SegmentCandidate> = groups.flatMap { group ->
            val repeats = group.optJSONArray("repeats")
            val groupDuration = timeValueMs(group.opt("duration"), trackDurationMs)
            if (repeats != null && repeats.length() > 0) {
                (0 until repeats.length()).mapNotNull { index ->
                    val repeat = repeats.optJSONObject(index) ?: return@mapNotNull null
                    val start = timeValueMs(repeat.opt("start"), trackDurationMs)
                    val duration = timeValueMs(repeat.opt("duration"), trackDurationMs).takeIf { it > 0L } ?: groupDuration
                    if (!validSegment(start, duration, trackDurationMs)) null
                    else SegmentCandidate(start, duration, repeats.length(), group.optBoolean("__songle_chorus"))
                }
            } else {
                val start = timeValueMs(group.opt("start"), trackDurationMs)
                if (validSegment(start, groupDuration, trackDurationMs)) {
                    listOf(SegmentCandidate(start, groupDuration, 1, group.optBoolean("__songle_chorus")))
                } else emptyList()
            }
        }
        val chorusCandidates = candidatesFrom(collectSegmentGroups(root, "chorusSegments", isChorus = true))
        val candidates = chorusCandidates.ifEmpty {
            candidatesFrom(collectSegmentGroups(root, "repeatSegments", isChorus = false))
        }
        if (candidates.isEmpty()) return null

        // A chorus that Songle identifies as recurring outranks an isolated repeat.
        // Within the strongest annotated group, jump to its first usable occurrence.
        val winner = candidates
            .sortedWith(
                compareByDescending<SegmentCandidate> { it.isChorus }
                    .thenByDescending { it.repeatCount }
                    .thenByDescending { it.durationMs.coerceAtMost(45_000L) }
                    .thenBy { it.startMs }
            )
            .firstOrNull() ?: return null
        return winner.startMs
    }

    private fun validSegment(startMs: Long, durationMs: Long, trackDurationMs: Long): Boolean =
        startMs >= MIN_START_MS && startMs < trackDurationMs - MIN_SEGMENT_MS &&
            (durationMs <= 0L || durationMs >= MIN_SEGMENT_MS)

    private fun timeValueMs(value: Any?, trackDurationMs: Long): Long {
        if (value == null || value == JSONObject.NULL) return -1L
        if (value is JSONObject) {
            val millis = value.optLong("milliseconds", -1L)
            if (millis >= 0L) return millis
            val seconds = value.optDouble("seconds", Double.NaN)
            if (seconds.isFinite() && seconds >= 0.0) return (seconds * 1000.0).toLong()
            return -1L
        }
        val number = when (value) {
            is Number -> value.toDouble()
            is String -> value.toDoubleOrNull() ?: return -1L
            else -> return -1L
        }
        if (!number.isFinite() || number < 0.0) return -1L
        // Values that fit a normal track's seconds range are seconds; larger values are ms.
        val trackSeconds = trackDurationMs / 1000.0
        return if (number <= trackSeconds + 30.0) (number * 1000.0).toLong() else number.toLong()
    }

    private fun collectSegmentGroups(root: JSONObject, property: String, isChorus: Boolean): List<JSONObject> {
        val result = ArrayList<JSONObject>()
        fun visit(value: Any?) {
            when (value) {
                is JSONObject -> {
                    val keys = value.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val child = value.opt(key)
                        if (key == property && child is JSONArray) {
                            for (i in 0 until child.length()) {
                                val group = child.optJSONObject(i) ?: continue
                                result += JSONObject(group.toString()).put("__songle_chorus", isChorus)
                            }
                        } else if (child is JSONObject || child is JSONArray) visit(child)
                    }
                }
                is JSONArray -> for (i in 0 until value.length()) visit(value.opt(i))
            }
        }
        visit(root)
        return result
    }

    private fun collectSongCandidates(root: JSONObject): List<JSONObject> {
        val result = ArrayList<JSONObject>()
        fun visit(value: Any?) {
            when (value) {
                is JSONObject -> {
                    val title = firstString(value, "title", "name", "track_title")
                    val url = sourceUrl(value)
                    if (title.isNotBlank() && url.isNotBlank()) result += value
                    val keys = value.keys()
                    while (keys.hasNext()) {
                        val child = value.opt(keys.next())
                        if (child is JSONObject || child is JSONArray) visit(child)
                    }
                }
                is JSONArray -> for (i in 0 until value.length()) visit(value.opt(i))
            }
        }
        visit(root)
        return result.distinctBy { sourceUrl(it) }
    }

    private fun candidateFrom(json: JSONObject, track: Track): SongCandidate? {
        val title = firstString(json, "title", "name", "track_title")
        val artist = artistName(json.opt("artist")).ifBlank { firstString(json, "artist_name", "author", "creator") }
        val url = sourceUrl(json)
        if (title.isBlank() || url.isBlank()) return null

        val localTitle = normalize(track.title)
        val remoteTitle = normalize(title)
        val titleScore = when {
            localTitle == remoteTitle -> 1.0
            localTitle.isNotEmpty() && remoteTitle.isNotEmpty() && (localTitle.contains(remoteTitle) || remoteTitle.contains(localTitle)) -> 0.86
            else -> return null
        }
        val localArtist = normalize(firstArtist(track.artist))
        val remoteArtist = normalize(artist)
        val artistScore = when {
            localArtist.isEmpty() || remoteArtist.isEmpty() -> 0.35
            localArtist == remoteArtist -> 1.0
            localArtist.contains(remoteArtist) || remoteArtist.contains(localArtist) -> 0.82
            else -> return null
        }
        val remoteDuration = durationMs(json.opt("duration"))
        val durationDelta = if (remoteDuration > 0L) abs(remoteDuration - track.durationMs) else 0L
        if (remoteDuration > 0L && durationDelta > MAX_DURATION_DELTA_MS) return null
        val durationScore = if (remoteDuration > 0L) 1.0 - (durationDelta.toDouble() / MAX_DURATION_DELTA_MS).coerceIn(0.0, 1.0) else 0.25
        val score = titleScore * 5.0 + artistScore * 3.0 + durationScore * 2.0
        return SongCandidate(title, artist, url, remoteDuration, score)
    }

    private fun sourceUrl(json: JSONObject): String {
        for (key in listOf("url", "source_url", "original_url", "video_url", "youtube_url", "media_url")) {
            val value = json.opt(key)
            if (value is String) normalizeSourceUrl(value)?.let { return it }
            if (value is JSONObject) {
                val nested = firstString(value, "url", "href", "original")
                normalizeSourceUrl(nested)?.let { return it }
            }
        }
        return ""
    }

    private fun normalizeSourceUrl(raw: String): String? {
        val value = raw.trim()
        if (value.startsWith("https://", true) || value.startsWith("http://", true)) return value
        // Songle's own examples sometimes omit the scheme (www.youtube.com/watch?v=...).
        if (value.startsWith("www.youtube.com/", true) || value.startsWith("youtube.com/", true) ||
            value.startsWith("youtu.be/", true) || value.startsWith("www.nicovideo.jp/", true) ||
            value.startsWith("nicovideo.jp/", true) || value.startsWith("soundcloud.com/", true)) {
            return "https://$value"
        }
        return null
    }

    private fun artistName(value: Any?): String = when (value) {
        is String -> value
        is JSONObject -> firstString(value, "name", "title", "artist_name")
        is JSONArray -> (0 until value.length()).mapNotNull { index ->
            val item = value.opt(index)
            when (item) {
                is String -> item
                is JSONObject -> firstString(item, "name", "title")
                else -> null
            }
        }.joinToString(" ")
        else -> ""
    }

    private fun durationMs(value: Any?): Long {
        if (value is JSONObject) {
            val ms = value.optLong("milliseconds", -1L)
            if (ms > 0L) return ms
            val sec = value.optDouble("seconds", Double.NaN)
            if (sec.isFinite() && sec > 0.0) return (sec * 1000.0).toLong()
        }
        val number = when (value) {
            is Number -> value.toDouble()
            is String -> value.toDoubleOrNull() ?: return -1L
            else -> return -1L
        }
        if (!number.isFinite() || number <= 0.0) return -1L
        return if (number < 10_000.0) (number * 1000.0).toLong() else number.toLong()
    }

    private fun firstString(json: JSONObject, vararg names: String): String {
        for (name in names) {
            val value = json.opt(name)
            if (value is String && value.isNotBlank()) return value.trim()
            if (value is JSONObject) {
                val nested = firstString(value, "name", "title", "url")
                if (nested.isNotBlank()) return nested
            }
        }
        return ""
    }

    private fun normalize(value: String): String = Normalizer.normalize(value.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .replace(Regex("[^\\p{L}\\p{N}]"), "")

    private fun clean(value: String): String = value
        .replace(Regex("\\s*[\\(\\[](feat|ft|with|prod|remaster|remastered|live|version|deluxe)[^\\)\\]]*[\\)\\]]", RegexOption.IGNORE_CASE), "")
        .trim()

    private fun firstArtist(value: String): String = value.split(",", "&", " feat.", " ft.", " x ").first().trim()

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun requestJson(address: String, timeoutMs: Int): JSONObject? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(address).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "RMusic/1.32.50 (https://retum.app)")
                setRequestProperty("Accept", "application/json")
            }
            if (connection.responseCode !in 200..299) return null
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (body.trimStart().startsWith("[")) JSONObject().put("results", JSONArray(body)) else JSONObject(body)
        } catch (error: Exception) {
            throw java.io.IOException("No se pudo consultar Songle", error)
        } finally {
            connection?.disconnect()
        }
    }
}
