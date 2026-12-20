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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.Node

/** Una palabra con su tiempo de inicio/fin (ms). Solo existe si la fuente trae sincronía por palabra. */
data class LrcWord(val startMs: Long, val endMs: Long, val text: String)

/** Una línea de letra. ms = -1 si la letra no tiene tiempos. */
data class LrcLine(val ms: Long, val text: String, val endMs: Long = -1L, val words: List<LrcWord> = emptyList())

/**
 * Separa los ecos o adlibs que van entre paréntesis (o corchetes): "Por ahí se dice que ni mi sueño
 * logré (lo logré)" queda como "Por ahí se dice que ni mi sueño logré" y el eco "lo logré".
 * Devuelve el texto principal ya limpio y la lista de ecos, en el orden en que aparecen.
 */
fun splitEcho(text: String): Pair<String, List<String>> {
    if (!text.contains('(') && !text.contains('[')) return text to emptyList()
    val principal = StringBuilder()
    val ecos = ArrayList<String>()
    var i = 0
    while (i < text.length) {
        val cierre = when (text[i]) { '(' -> ')'; '[' -> ']'; else -> null }
        if (cierre != null) {
            val fin = text.indexOf(cierre, i + 1)
            if (fin > i) {
                val eco = text.substring(i + 1, fin).trim()
                if (eco.isNotEmpty()) ecos += eco
                i = fin + 1
                continue
            }
        }
        principal.append(text[i]); i++
    }
    val limpio = principal.toString().replace(Regex("\\s+"), " ").trim()
    return limpio to ecos
}

/**
 * Las palabras del verso sin los ecos ni adlibs entre paréntesis. Así el karaoke no mete un "(okey)"
 * en medio de la frase: el eco se pinta aparte, debajo del verso, cuando le toca.
 */
fun palabrasSinEcos(words: List<LrcWord>): List<LrcWord> {
    if (words.none { it.text.contains('(') || it.text.contains('[') || it.text.contains(')') || it.text.contains(']') }) return words
    val out = ArrayList<LrcWord>(words.size)
    var dentro = false
    for (w in words) {
        val abre = w.text.count { it == '(' || it == '[' }
        val cierra = w.text.count { it == ')' || it == ']' }
        if (dentro) { if (cierra >= abre) dentro = false; continue }
        if (abre > 0) { if (cierra < abre) dentro = true; continue }
        if (cierra > 0) continue
        out += w
    }
    return out
}

/**
 * Reparte la línea traducida sobre el tiempo del verso original: cada palabra traducida recibe su tramo
 * (proporcional a su longitud) dentro de la ventana del verso, así la traducción avanza palabra por palabra
 * igual que la canción. La traducción llega entera, sin tiempos propios, por eso se calculan aquí.
 */
fun tiemposTraducidos(original: List<LrcWord>, texto: String, inicioMs: Long, finMs: Long): List<LrcWord> {
    val partes = texto.split(Regex("\\s+")).filter { it.isNotBlank() }
    if (partes.isEmpty()) return emptyList()
    val ini = original.firstOrNull { it.startMs >= 0 }?.startMs ?: inicioMs.coerceAtLeast(0L)
    val finReal = original.lastOrNull { it.endMs > ini }?.endMs ?: finMs
    val fin = if (finReal > ini) finReal else ini + 3_000L
    val total = (fin - ini).coerceAtLeast(1L)
    val pesos = partes.map { it.length.coerceAtLeast(1) }
    val suma = pesos.sum().toFloat().coerceAtLeast(1f)
    var acum = 0f
    return partes.mapIndexed { i, w ->
        val desde = ini + (total * (acum / suma)).toLong()
        acum += pesos[i]
        val hasta = ini + (total * (acum / suma)).toLong()
        LrcWord(desde, hasta.coerceAtLeast(desde + 60L), w)
    }
}

/** Índice de la línea que suena en [eff]: -1 si la letra no tiene tiempos o todavía no empieza. */
fun currentLineIndex(lines: List<LrcLine>, eff: Long): Int {
    if (lines.isEmpty()) return -1
    if (lines.none { it.ms >= 0 }) return -1
    return lines.indexOfLast { it.ms in 0..eff }
}

/** Resultado de una búsqueda de letra, con la fuente que la entregó. */
data class LyricsResult(val lines: List<LrcLine>, val source: String)

/** Proveedores de letras en línea, en el orden por defecto. */
enum class LyricsProvider(val id: String, val label: String, val homepage: String, val description: String) {
    BINI("bini", "Fuente 1", "https://lrc.red", "Palabra por palabra"),
    BETTER("better", "Fuente 2", "https://boidu.dev", "Palabra por palabra (TTML)"),
    LRCLIB("lrclib", "Fuente 3", "https://lrclib.net", "Por línea, y por palabra cuando existe"),
    NETEASE("netease", "Fuente 4", "https://music.163.com", "Por línea · catálogo enorme"),
    KUGOU("kugou", "Fuente 5", "https://www.kugou.com", "Por línea · buen respaldo para éxitos recientes"),
    QQ("qq", "Fuente 6", "https://y.qq.com", "Por línea · catálogo amplio"),
    LYRICS_OVH("lyrics_ovh", "Fuente 7", "https://api.lyrics.ovh", "Texto sin tiempos · muy rápido"),
    LYRICS_COM("lyrics_com", "Fuente 8", "https://www.lyrics.com", "Texto · catálogo occidental grande"),
    MUSICA_COM("musica_com", "Fuente 9", "https://www.musica.com", "Texto · catálogo en español"),
    GENIUS("genius", "Fuente 10", "https://genius.com", "Texto · anotaciones y artistas nuevos"),
    MUSIXMATCH("musixmatch", "Fuente 11", "https://www.musixmatch.com", "Texto · catálogo mundial"),
    AZLYRICS("azlyrics", "Fuente 12", "https://www.azlyrics.com", "Texto · letras completas"),
    SONGLYRICS("songlyrics", "Fuente 13", "https://www.songlyrics.com", "Texto · respaldo clásico"),
    LRCGC("lrcgc", "Fuente 14", "https://www.lrcgc.com", "Por línea · letras LRC en chino"),
    FIVE_ND("5nd", "Fuente 15", "https://www.5nd.com", "Por línea · respaldo LRC en chino"),
    MOJIM("mojim", "Fuente 16", "https://mojim.com", "Por línea · catálogo asiático"),
    KUWO("kuwo", "Fuente 17", "https://www.kuwo.cn", "Por línea · respaldo en chino"),
    MIGU("migu", "Fuente 18", "https://music.migu.cn", "Por línea · catálogo chino"),
    LETRAS("letras", "Fuente 19", "https://www.letras.com", "Texto · catálogo en español y portugués"),
    VAGALUME("vagalume", "Fuente 20", "https://www.vagalume.com.br", "Texto · catálogo brasileño");
}

/**
 * Letras:
 *  1) .lrc junto al audio, 2) letra incrustada (ID3 USLT),
 *  3) en línea (si hay internet): varias fuentes con respaldo entre ellas.
 */
object Lyrics {
    private val stamp = Regex("""\[(\d+):(\d+)(?:[.:](\d+))?]""")
    private const val UA = "RMusic/1.32.44 (https://retum.app)"
    // Las fuentes son externas. Se serializan las peticiones y se respeta Retry-After cuando un servicio responde 429.
    private val requestLock = Any()
    private var nextRequestAt = 0L

    private fun waitForRequestSlot() {
        synchronized(requestLock) {
            val now = android.os.SystemClock.elapsedRealtime()
            val wait = (nextRequestAt - now).coerceAtLeast(0L)
            if (wait > 0L) try { Thread.sleep(wait) } catch (e: InterruptedException) { Thread.currentThread().interrupt(); return }
            nextRequestAt = android.os.SystemClock.elapsedRealtime() + 300L
        }
    }

    // ───────────── LRC / texto ─────────────

    fun parse(text: String): List<LrcLine>? {
        val out = ArrayList<LrcLine>()
        text.lines().forEach { line ->
            val stamps = stamp.findAll(line).toList()
            val t = stamp.replace(line, "").trim()
            if (stamps.isEmpty()) {
                if (t.isNotEmpty() && !t.startsWith("[")) out.add(LrcLine(-1L, t))
            } else {
                stamps.forEach { m ->
                    val min = m.groupValues[1].toLong()
                    val sec = m.groupValues[2].toLong()
                    val frac = m.groupValues[3].ifEmpty { "0" }.padEnd(3, '0').take(3).toLong()
                    out.add(LrcLine(min * 60000 + sec * 1000 + frac, t))
                }
            }
        }
        val synced = out.filter { it.ms >= 0 }.sortedBy { it.ms }
        return (if (synced.isNotEmpty()) synced else out).takeIf { it.isNotEmpty() }
    }

    // ───────────── TTML ─────────────

    /** Convierte "1.953", "2:56.965" o "1:02:03.5" a milisegundos. */
    private fun clock(s: String?): Long {
        if (s.isNullOrBlank()) return -1L
        val v = s.trim().removeSuffix("s")
        return try {
            val parts = v.split(":")
            var sec = 0.0
            for (p in parts) sec = sec * 60 + p.toDouble()
            (sec * 1000).toLong()
        } catch (e: Exception) { -1L }
    }

    private fun children(e: Element): List<Node> = (0 until e.childNodes.length).map { e.childNodes.item(it) }

    /** Lee un documento TTML y devuelve líneas con palabras sincronizadas (o solo líneas si no hay <span>). */
    fun parseTtml(xml: String): List<LrcLine>? {
        return try {
            val f = DocumentBuilderFactory.newInstance()
            f.isNamespaceAware = false
            try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } catch (e: Exception) { }
            val doc = f.newDocumentBuilder().parse(xml.byteInputStream(Charsets.UTF_8))
            val ps = doc.getElementsByTagName("p")
            val out = ArrayList<LrcLine>()
            for (i in 0 until ps.length) {
                val p = ps.item(i) as? Element ?: continue
                val begin = clock(p.getAttribute("begin"))
                val end = clock(p.getAttribute("end"))
                val words = ArrayList<LrcWord>()
                val sb = StringBuilder()
                var pendingSpace = false
                for (n in children(p)) {
                    when {
                        n.nodeType == Node.TEXT_NODE -> if (n.textContent.isNotEmpty()) pendingSpace = true
                        n is Element && n.tagName == "span" -> {
                            // Los <span> anidados (fondo/ad-libs) se aplanan a su texto.
                            val role = n.getAttribute("ttm:role")
                            val t = n.textContent
                            if (t.isBlank()) continue
                            val ws = clock(n.getAttribute("begin")); val we = clock(n.getAttribute("end"))
                            if (sb.isNotEmpty() && (pendingSpace || role == "x-bg")) sb.append(' ')
                            pendingSpace = false
                            val txt = t.trim()
                            sb.append(txt)
                            if (ws >= 0) words.add(LrcWord(ws, if (we >= ws) we else ws, txt))
                        }
                    }
                }
                val text = (if (sb.isNotEmpty()) sb.toString() else p.textContent).trim()
                if (text.isEmpty() || begin < 0) continue
                out.add(LrcLine(begin, text, end, words))
            }
            out.sortBy { it.ms }
            out.takeIf { it.isNotEmpty() }
        } catch (e: Exception) { null }
    }

    // ───────────── Red ─────────────

    private fun http(url: String, timeoutMs: Int = 9000, referer: String? = null): String? {
        var c: HttpURLConnection? = null
        return try {
            waitForRequestSlot()
            c = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs; readTimeout = timeoutMs
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", if (referer != null) "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124 Mobile Safari/537.36" else UA)
                setRequestProperty("Accept", "application/json, application/xml, text/plain, */*")
                if (referer != null) setRequestProperty("Referer", referer)
            }
            val code = c.responseCode
            if (code == 429) {
                val retrySeconds = c.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
                if (retrySeconds != null && retrySeconds > 0L) synchronized(requestLock) {
                    val retryAt = android.os.SystemClock.elapsedRealtime() + retrySeconds.coerceAtMost(3600L) * 1000L
                    nextRequestAt = maxOf(nextRequestAt, retryAt)
                }
                null
            } else if (code !in 200..299) null
            else c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: Exception) { null } finally { c?.disconnect() }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** Quita sufijos que estorban en la búsqueda: "(feat. X)", "- Remastered", etc. */
    private fun clean(s: String) = s
        .replace(Regex("""\s*[\(\[](feat|ft|with|prod|remaster|remastered|live|version|deluxe)[^)\]]*[\)\]]""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\s+-\s+(remaster|remastered|live|single|version|radio edit).*$""", RegexOption.IGNORE_CASE), "")
        .trim()

    private fun firstArtist(a: String) = a.split(",", "&", " feat.", " ft.", " x ").first().trim()

    private fun fromBini(t: Track): List<LrcLine>? {
        val q = "https://lyrics-api.binimum.org/?track=${enc(clean(t.title))}&artist=${enc(firstArtist(t.artist))}" +
            "&duration=${t.durationMs / 1000}" + (if (t.album.isNotBlank() && t.albumName != "Sin álbum") "&album=${enc(t.albumName)}" else "")
        val body = http(q) ?: return null
        val results = JSONObject(body).optJSONArray("results") ?: return null
        // Elegir el resultado cuya duración más se acerca (máx. 4 s de diferencia).
        var best: JSONObject? = null; var bestDiff = Long.MAX_VALUE
        for (i in 0 until results.length()) {
            val r = results.optJSONObject(i) ?: continue
            if (r.optString("lyricsUrl").isEmpty()) continue
            val d = Math.abs(r.optLong("duration") * 1000 - t.durationMs)
            if (d < bestDiff) { bestDiff = d; best = r }
        }
        if (best == null || bestDiff > 4000) return null
        val ttml = http(best.getString("lyricsUrl")) ?: return null
        return parseTtml(ttml)
    }

    private fun fromBetter(t: Track): List<LrcLine>? {
        val q = "https://lyrics-api.boidu.dev/getLyrics?s=${enc(clean(t.title))}&a=${enc(firstArtist(t.artist))}" +
            "&d=${t.durationMs / 1000}" + (if (t.album.isNotBlank() && t.albumName != "Sin álbum") "&al=${enc(t.albumName)}" else "")
        val body = http(q) ?: return null
        val ttml = JSONObject(body).optString("ttml").takeIf { it.isNotEmpty() } ?: return null
        return parseTtml(ttml)
    }

    private fun fromLrclib(t: Track): List<LrcLine>? {
        val q = "https://lrclib.net/api/get?track_name=${enc(clean(t.title))}&artist_name=${enc(firstArtist(t.artist))}" +
            "&duration=${t.durationMs / 1000}" + (if (t.album.isNotBlank() && t.albumName != "Sin álbum") "&album_name=${enc(t.albumName)}" else "")
        var body = http(q)
        if (body == null) {
            // Respaldo: búsqueda libre
            val s = http("https://lrclib.net/api/search?q=${enc(clean(t.title) + " " + firstArtist(t.artist))}") ?: return null
            val arr = JSONArray(s)
            var pick: JSONObject? = null; var bd = Long.MAX_VALUE
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                if (r.optString("syncedLyrics").isEmpty() || r.isNull("syncedLyrics")) continue
                val d = Math.abs((r.optDouble("duration") * 1000).toLong() - t.durationMs)
                if (d < bd) { bd = d; pick = r }
            }
            if (pick == null || bd > 4000) return null
            body = pick.toString()
        }
        val o = JSONObject(body)
        val synced = if (o.isNull("syncedLyrics")) "" else o.optString("syncedLyrics")
        if (synced.isNotEmpty()) {
            val base = parse(synced)
            // Algunas fuentes traen sincronía por palabra en el campo lyricsfile (YAML).
            val words = if (o.optBoolean("hasWordSync")) lyricsfileWords(o.optString("lyricsfile")) else null
            return mergeWords(base, words) ?: base
        }
        val plain = if (o.isNull("plainLyrics")) "" else o.optString("plainLyrics")
        return if (plain.isNotEmpty()) parse(plain) else null
    }

    /** Lector mínimo del YAML "lyricsfile": lines[].{text,start_ms,end_ms,words[].{text,start_ms}}. */
    private fun lyricsfileWords(y: String): List<LrcLine>? {
        if (y.isBlank()) return null
        return try {
            val lines = ArrayList<LrcLine>()
            var curText: String? = null; var curStart = -1L; var curEnd = -1L
            var words = ArrayList<LrcWord>()
            var wText: String? = null
            fun unq(s: String): String {
                var v = s.trim()
                if (v.length >= 2 && v.startsWith("'") && v.endsWith("'")) v = v.substring(1, v.length - 1).replace("''", "'")
                else if (v.length >= 2 && v.startsWith("\"") && v.endsWith("\"")) v = v.substring(1, v.length - 1)
                return v
            }
            fun flush() {
                val tx = curText
                if (tx != null && curStart >= 0 && tx.isNotBlank()) {
                    val w = words.mapIndexed { i, x ->
                        LrcWord(x.startMs, if (i < words.lastIndex) words[i + 1].startMs else (if (curEnd > x.startMs) curEnd else x.startMs + 400), x.text.trim())
                    }.filter { it.text.isNotEmpty() }
                    lines.add(LrcLine(curStart, tx.trim(), curEnd, w))
                }
                curText = null; curStart = -1; curEnd = -1; words = ArrayList(); wText = null
            }
            var inLines = false; var inWords = false
            for (raw in y.lines()) {
                if (raw.startsWith("lines:")) { inLines = true; continue }
                if (!inLines) continue
                val l = raw.trimEnd()
                val t = l.trim()
                when {
                    l.startsWith("- text:") -> { flush(); inWords = false; curText = unq(l.removePrefix("- text:")) }
                    t == "words:" -> inWords = true
                    inWords && t.startsWith("- text:") -> wText = unq(t.removePrefix("- text:"))
                    inWords && t.startsWith("start_ms:") && wText != null -> { words.add(LrcWord(t.removePrefix("start_ms:").trim().toLongOrNull() ?: 0, 0, wText!!)); wText = null }
                    !inWords && t.startsWith("start_ms:") -> curStart = t.removePrefix("start_ms:").trim().toLongOrNull() ?: -1
                    !inWords && t.startsWith("end_ms:") -> curEnd = t.removePrefix("end_ms:").trim().toLongOrNull() ?: -1
                }
            }
            flush()
            lines.takeIf { it.isNotEmpty() }
        } catch (e: Exception) { null }
    }

    /** Si hay palabras, las usa; si no, devuelve null para quedarse con el LRC por línea. */
    private fun mergeWords(base: List<LrcLine>?, words: List<LrcLine>?): List<LrcLine>? {
        if (words == null || words.none { it.words.isNotEmpty() }) return null
        return words
    }


    // ───────────── Proveedores adicionales (LRC por línea) ─────────────

    /** ¿El título/artista del resultado se parece a lo que buscamos? Evita letras de otra canción. */
    private fun sameSong(t: Track, title: String, artists: String): Boolean {
        fun n(x: String) = x.lowercase().replace(Regex("""[^\p{L}\p{N}]"""), "")
        val wt = n(clean(t.title)); val rt = n(clean(title))
        val titleOk = wt.isNotEmpty() && rt.isNotEmpty() && (rt.contains(wt) || wt.contains(rt))
        val wa = n(firstArtist(t.artist)); val ra = n(artists)
        val artistOk = wa.isEmpty() || ra.contains(wa) || wa.contains(ra)
        return titleOk && artistOk
    }

    private fun lrcOrNull(txt: String?): List<LrcLine>? {
        if (txt.isNullOrBlank()) return null
        val lines = parse(txt) ?: return null
        // Descarta letras sin marcas de tiempo (no sirven para sincronizar).
        return lines.takeIf { l -> l.count { it.ms >= 0 } >= 4 }
    }

    private fun fromNetease(t: Track): List<LrcLine>? {
        val q = "${clean(t.title)} ${firstArtist(t.artist)}"
        val body = http("https://music.163.com/api/search/get?s=${enc(q)}&type=1&limit=8", referer = "https://music.163.com") ?: return null
        val songs = JSONObject(body).optJSONObject("result")?.optJSONArray("songs") ?: return null
        // Mejores candidatos primero: duración parecida (máx. 4 s) y título/artista coherentes.
        val cands = (0 until songs.length()).mapNotNull { songs.optJSONObject(it) }.filter {
            val d = Math.abs(it.optLong("duration") - t.durationMs)
            val ar = it.optJSONArray("artists")?.let { a -> (0 until a.length()).joinToString(" ") { i -> a.optJSONObject(i)?.optString("name").orEmpty() } }.orEmpty()
            d <= 4000 && sameSong(t, it.optString("name"), ar)
        }.sortedBy { Math.abs(it.optLong("duration") - t.durationMs) }
        for (c in cands.take(4)) {
            val l = http("https://music.163.com/api/song/lyric?id=${c.optLong("id")}&lv=1&kv=1&tv=-1", referer = "https://music.163.com") ?: continue
            val r = lrcOrNull(JSONObject(l).optJSONObject("lrc")?.optString("lyric"))
            if (r != null) return r
        }
        return null
    }

    private fun fromKugou(t: Track): List<LrcLine>? {
        val q = "${clean(t.title)} ${firstArtist(t.artist)}"
        val body = http("https://mobileservice.kugou.com/api/v3/search/song?format=json&keyword=${enc(q)}&page=1&pagesize=8") ?: return null
        val info = JSONObject(body).optJSONObject("data")?.optJSONArray("info") ?: return null
        val cands = (0 until info.length()).mapNotNull { info.optJSONObject(it) }.filter {
            Math.abs(it.optLong("duration") * 1000 - t.durationMs) <= 4000 && sameSong(t, it.optString("songname"), it.optString("singername"))
        }.sortedBy { Math.abs(it.optLong("duration") * 1000 - t.durationMs) }
        for (c in cands.take(3)) {
            val sr = http("https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=${enc(q)}&duration=${c.optLong("duration") * 1000}&hash=${c.optString("hash")}") ?: continue
            val arr = JSONObject(sr).optJSONArray("candidates") ?: continue
            for (i in 0 until minOf(arr.length(), 2)) {
                val k = arr.optJSONObject(i) ?: continue
                val dl = http("https://lyrics.kugou.com/download?ver=1&client=pc&id=${k.optString("id")}&accesskey=${k.optString("accesskey")}&fmt=lrc&charset=utf8") ?: continue
                val b64 = JSONObject(dl).optString("content")
                if (b64.isEmpty()) continue
                val txt = String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT), Charsets.UTF_8).removePrefix("\uFEFF")
                val r = lrcOrNull(txt)
                if (r != null) return r
            }
        }
        return null
    }

    private fun fromQq(t: Track): List<LrcLine>? {
        val q = "${clean(t.title)} ${firstArtist(t.artist)}"
        val body = http("https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w=${enc(q)}&format=json&n=8", referer = "https://y.qq.com") ?: return null
        val list = JSONObject(body).optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list") ?: return null
        val cands = (0 until list.length()).mapNotNull { list.optJSONObject(it) }.filter {
            val ar = it.optJSONArray("singer")?.let { a -> (0 until a.length()).joinToString(" ") { i -> a.optJSONObject(i)?.optString("name").orEmpty() } }.orEmpty()
            Math.abs(it.optLong("interval") * 1000 - t.durationMs) <= 4000 && sameSong(t, it.optString("songname"), ar)
        }.sortedBy { Math.abs(it.optLong("interval") * 1000 - t.durationMs) }
        for (c in cands.take(3)) {
            val l = http("https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=${c.optString("songmid")}&format=json&nobase64=1", referer = "https://y.qq.com") ?: continue
            val r = lrcOrNull(JSONObject(l).optString("lyric"))
            if (r != null) return r
        }
        return null
    }


    // ───────────── Fuentes web (texto o LRC) ─────────────

    /**
     * Una fuente web se describe con datos: dónde buscar, cómo reconocer los enlaces de las canciones y, si el sitio
     * tiene un contenedor fijo, dónde está la letra. Así agregar un servicio nuevo no duplica código.
     */
    private class WebSpec(
        val searchUrl: (title: String, artist: String) -> String,
        val linkRegex: Regex,
        val base: String,
        val textHint: Regex? = null,
    )

    private fun stripHtml(raw: String): String {
        val conSaltos = raw.replace(Regex("(?i)<br\\s*/?>"), "\n").replace(Regex("(?i)</p>"), "\n")
        val sinEtiquetas = conSaltos.replace(Regex("(?s)<[^>]+>"), "")
        return sinEtiquetas
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&aacute;", "á").replace("&eacute;", "é")
            .replace("&iacute;", "í").replace("&oacute;", "ó").replace("&uacute;", "ú").replace("&ntilde;", "ñ")
            .lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
    }

    /** Saca la letra de una página: primero por la pista del sitio y, si no, por el bloque con más saltos de línea. */
    private fun lyricTextFrom(html: String, hint: Regex?): String? {
        if (hint != null) {
            hint.find(html)?.let { m ->
                val txt = stripHtml(m.groupValues.getOrElse(1) { "" })
                if (txt.length >= 60) return txt
            }
        }
        // Sin pista: el trozo con más <br> suele ser la letra.
        val bloques = Regex("(?is)<div[^>]*>(.*?)</div>").findAll(html)
            .map { it.groupValues[1] }
            .filter { it.length in 200..40_000 }
            .maxByOrNull { Regex("(?i)<br").findAll(it).count() }
            ?: return null
        val txt = stripHtml(bloques)
        return txt.takeIf { it.length >= 60 }
    }

    private fun webLyrics(t: Track, spec: WebSpec): List<LrcLine>? {
        val title = clean(t.title)
        val artist = firstArtist(t.artist)
        val html = http(spec.searchUrl(title, artist)) ?: return null
        val enlaces = spec.linkRegex.findAll(html).map { it.groupValues[1] }.distinct().take(3).toList()
        for (rel in enlaces) {
            val url = if (rel.startsWith("http")) rel else spec.base + rel
            val page = http(url) ?: continue
            val texto = lyricTextFrom(page, spec.textHint) ?: continue
            val lineas = parse(texto) ?: continue
            if (lineas.size >= 4) return lineas
        }
        return null
    }

    private fun fromLyricsOvh(t: Track): List<LrcLine>? {
        val body = http("https://api.lyrics.ovh/v1/${enc(firstArtist(t.artist))}/${enc(clean(t.title))}") ?: return null
        val txt = JSONObject(body).optString("lyrics")
        if (txt.isBlank()) return null
        return parse(txt.replace(Regex("\\r"), ""))
    }

    private fun fromLyricsCom(t: Track) = webLyrics(t, WebSpec(
        searchUrl = { ti, ar -> "https://www.lyrics.com/serp.php?st=${enc("$ti $ar")}&qtype=2" },
        linkRegex = Regex("""href="(/lyric/[^"]+)""""),
        base = "https://www.lyrics.com",
        textHint = Regex("""(?is)id="lyric-body-text"[^>]*>(.*?)</pre>"""),
    ))

    private fun fromMusicaCom(t: Track) = webLyrics(t, WebSpec(
        searchUrl = { ti, ar -> "https://www.musica.com/buscar.asp?q=${enc("$ti $ar")}" },
        linkRegex = Regex("""href="(/letras/[^"]+)""""),
        base = "https://www.musica.com",
        textHint = Regex("""(?is)id="letra"[^>]*>(.*?)</div>"""),
    ))

    private fun fromGenius(t: Track): List<LrcLine>? {
        val body = http("https://genius.com/api/search/multi?q=${enc("${clean(t.title)} ${firstArtist(t.artist)}")}") ?: return null
        val hits = JSONObject(body).optJSONObject("response")?.optJSONArray("sections") ?: return null
        for (i in 0 until hits.length()) {
            val sec = hits.optJSONObject(i) ?: continue
            if (sec.optString("type") != "song") continue
            val list = sec.optJSONArray("hits") ?: continue
            for (h in 0 until list.length().coerceAtMost(2)) {
                val url = list.optJSONObject(h)?.optJSONObject("result")?.optString("url") ?: continue
                val page = http(url) ?: continue
                val bloque = Regex("""(?is)data-lyrics-container="true"[^>]*>(.*?)</div>""").findAll(page)
                    .map { it.groupValues[1] }.joinToString("\n")
                val lineas = parse(stripHtml(bloque)) ?: continue
                if (lineas.size >= 4) return lineas
            }
        }
        return null
    }

    private fun fromMusixmatch(t: Track) = webLyrics(t, WebSpec(
        searchUrl = { ti, ar -> "https://www.musixmatch.com/search/${enc("$ti $ar")}" },
        linkRegex = Regex("""href="(/lyrics/[^"]+)""""),
        base = "https://www.musixmatch.com",
        textHint = Regex("""(?is)class="mxm-lyrics__content[^"]*"[^>]*>(.*?)</span>"""),
    ))

    private fun fromAzLyrics(t: Track) = webLyrics(t, WebSpec(
        searchUrl = { ti, ar -> "https://search.azlyrics.com/search.php?q=${enc("$ti $ar")}" },
        linkRegex = Regex("""href="(https://www\.azlyrics\.com/lyrics/[^"]+)""""),
        base = "",
        textHint = Regex("""(?is)<!-- Usage of azlyrics\.com.*?-->(.*?)</div>"""),
    ))

    private fun fromSonglyrics(t: Track) = webLyrics(t, WebSpec(
        searchUrl = { ti, ar -> "https://www.songlyrics.com/index.php?section=search&searchW=${enc("$ti $ar")}&submit=Search" },
        linkRegex = Regex("""href="(https://www\.songlyrics\.com/[^"]*-lyrics/)""""),
        base = "",
        textHint = Regex("""(?is)id="songLyricsDiv"[^>]*>(.*?)</p>"""),
    ))

    private fun fromLrcgc(t: Track) = webLyrics(t, WebSpec(
        searchUrl = { ti, ar -> "https://www.lrcgc.com/search?keyword=${enc("$ti $ar")}" },
        linkRegex = Regex("""href="(/lyric/[^"]+)""""),
        base = "https://www.lrcgc.com",
    ))

    private fun from5nd(t: Track) = webLyrics(t, WebSpec(
        searchUrl = { ti, ar -> "https://www.5nd.com/search.php?keyword=${enc("$ti $ar")}" },
        linkRegex = Regex("""href="(/geci/[^"]+\.htm)""""),
        base = "https://www.5nd.com",
    ))

    private fun fromMojim(t: Track) = webLyrics(t, WebSpec(
        searchUrl = { ti, ar -> "https://mojim.com/${enc(ti)}.html?t3" },
        linkRegex = Regex("""href="(/[a-z0-9]+\.htm)""""),
        base = "https://mojim.com",
    ))

    private fun fromKuwo(t: Track): List<LrcLine>? {
        val q = "https://search.kuwo.cn/r.s?all=${enc("${clean(t.title)} ${firstArtist(t.artist)}")}&ft=music&itemset=web_2013&client=kt&pn=0&rn=1&rformat=json&encoding=utf8"
        val body = http(q) ?: return null
        val id = Regex("""\"musicrid\":\"(?:MUSIC_)?(\d+)""").find(body)?.groupValues?.get(1) ?: return null
        val lyric = http("https://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=$id") ?: return null
        return lrcOrNull(JSONObject(lyric).optJSONObject("data")?.optJSONArray("lrclist")?.let { arr ->
            (0 until arr.length()).joinToString("\n") { i ->
                val o = arr.optJSONObject(i) ?: return@joinToString ""
                val s = o.optString("time").toDoubleOrNull() ?: 0.0
                val m = (s / 60).toInt(); val sec = s - m * 60
                "[%02d:%05.2f]%s".format(m, sec, o.optString("lineLyric"))
            }
        })
    }

    private fun fromMigu(t: Track): List<LrcLine>? {
        val search = http("https://music.migu.cn/v3/api/search/song?keyword=${enc("${clean(t.title)} ${firstArtist(t.artist)}")}&pageSize=1") ?: return null
        val cid = Regex("""\"copyrightId\":\"(\d+)""").find(search)?.groupValues?.get(1) ?: return null
        val body = http("https://music.migu.cn/v3/api/music/audioPlayer/getLyric?copyrightId=$cid") ?: return null
        return lrcOrNull(JSONObject(body).optString("lyrics"))
    }

    private fun fromLetras(t: Track) = webLyrics(t, WebSpec(
        searchUrl = { ti, ar -> "https://www.letras.com/${enc(ti).replace("+", "-").lowercase()}/" },
        linkRegex = Regex("""href="(/[a-z0-9\-]+/[a-z0-9\-]+/)""""),
        base = "https://www.letras.com",
        textHint = Regex("""(?is)class="lyric-original[^"]*"[^>]*>(.*?)</div>"""),
    ))

    private fun fromVagalume(t: Track): List<LrcLine>? {
        val body = http("https://api.vagalume.com.br/search.php?art=${enc(firstArtist(t.artist))}&mus=${enc(clean(t.title))}") ?: return null
        val txt = JSONObject(body).optJSONArray("mus")?.optJSONObject(0)?.optString("text") ?: return null
        if (txt.isBlank()) return null
        return parse(txt)
    }

    /** Con 20 fuentes una búsqueda no puede quedarse media hora: se limita el número y el tiempo total. */
    private const val MAX_PROVIDERS_PER_SEARCH = 12
    private const val SEARCH_BUDGET_MS = 20_000L
    /** Fuentes que acaban de fallar por red: no se insiste con ellas en cada canción. */
    private const val FAIL_COOLDOWN_MS = 5 * 60_000L
    private val failedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun recentlyFailed(p: LyricsProvider): Boolean {
        val at = failedAt[p.id] ?: return false
        return System.currentTimeMillis() - at < FAIL_COOLDOWN_MS
    }

    /** Busca en línea, probando los proveedores en orden. Devuelve la primera letra encontrada. */
    fun fetchOnline(t: Track, order: List<LyricsProvider>): LyricsResult? {
        if (t.durationMs < 5000 || t.artist == UNKNOWN || t.title.isBlank()) return null
        val inicio = System.currentTimeMillis()
        var probados = 0
        for (p in order) {
            if (probados >= MAX_PROVIDERS_PER_SEARCH) break
            if (System.currentTimeMillis() - inicio > SEARCH_BUDGET_MS) break
            if (recentlyFailed(p)) continue
            probados++
            val r = try {
                when (p) {
                    LyricsProvider.BINI -> fromBini(t)
                    LyricsProvider.BETTER -> fromBetter(t)
                    LyricsProvider.LRCLIB -> fromLrclib(t)
                    LyricsProvider.NETEASE -> fromNetease(t)
                    LyricsProvider.KUGOU -> fromKugou(t)
                    LyricsProvider.QQ -> fromQq(t)
                    LyricsProvider.LYRICS_OVH -> fromLyricsOvh(t)
                    LyricsProvider.LYRICS_COM -> fromLyricsCom(t)
                    LyricsProvider.MUSICA_COM -> fromMusicaCom(t)
                    LyricsProvider.GENIUS -> fromGenius(t)
                    LyricsProvider.MUSIXMATCH -> fromMusixmatch(t)
                    LyricsProvider.AZLYRICS -> fromAzLyrics(t)
                    LyricsProvider.SONGLYRICS -> fromSonglyrics(t)
                    LyricsProvider.LRCGC -> fromLrcgc(t)
                    LyricsProvider.FIVE_ND -> from5nd(t)
                    LyricsProvider.MOJIM -> fromMojim(t)
                    LyricsProvider.KUWO -> fromKuwo(t)
                    LyricsProvider.MIGU -> fromMigu(t)
                    LyricsProvider.LETRAS -> fromLetras(t)
                    LyricsProvider.VAGALUME -> fromVagalume(t)
                }
            } catch (e: Exception) {
                // Error de red o del servicio: se deja descansar un rato en vez de repetirlo con cada canción.
                failedAt[p.id] = System.currentTimeMillis()
                null
            }
            if (r != null && r.isNotEmpty()) {
                failedAt.remove(p.id)
                return LyricsResult(r, p.label)
            }
        }
        return null
    }

    // ───────────── Local ─────────────

    /** Letra local: .lrc junto al audio o incrustada. */
    fun loadLocal(ctx: Context, t: Track): List<LrcLine>? {
        try {
            val f = File(t.path.substringBeforeLast('.') + ".lrc")
            if (f.exists() && f.canRead()) parse(f.readText())?.let { return it }
        } catch (e: Exception) { }
        return embedded(ctx, t)?.let { parse(it) }
    }

    /** Compatibilidad: letra local. */
    fun load(ctx: Context, t: Track): List<LrcLine>? = loadLocal(ctx, t)

    // Caché en disco para no repetir peticiones (y funcionar sin internet para canciones ya vistas).
    private fun cacheFile(ctx: Context, t: Track) = File(File(ctx.cacheDir, "lyrics").apply { mkdirs() }, "${t.id}.json")

    private fun save(ctx: Context, t: Track, r: LyricsResult) {
        try {
            val arr = JSONArray()
            r.lines.forEach { l ->
                val o = JSONObject().put("m", l.ms).put("t", l.text).put("e", l.endMs)
                if (l.words.isNotEmpty()) o.put("w", JSONArray().also { wa -> l.words.forEach { w -> wa.put(JSONArray().put(w.startMs).put(w.endMs).put(w.text)) } })
                arr.put(o)
            }
            cacheFile(ctx, t).writeText(JSONObject().put("src", r.source).put("lines", arr).toString())
        } catch (e: Exception) { }
    }

    private fun readCache(ctx: Context, t: Track): LyricsResult? = try {
        val f = cacheFile(ctx, t)
        if (!f.exists()) null else {
            val o = JSONObject(f.readText())
            val arr = o.getJSONArray("lines")
            val lines = (0 until arr.length()).map { i ->
                val l = arr.getJSONObject(i)
                val wa = l.optJSONArray("w")
                val words = if (wa == null) emptyList() else (0 until wa.length()).map { j ->
                    val w = wa.getJSONArray(j); LrcWord(w.getLong(0), w.getLong(1), w.getString(2))
                }
                LrcLine(l.getLong("m"), l.getString("t"), l.optLong("e", -1L), words)
            }
            if (lines.isEmpty()) null else LyricsResult(lines, o.optString("src", "Caché"))
        }
    } catch (e: Exception) { null }

    fun clearCache(ctx: Context) { try { File(ctx.cacheDir, "lyrics").deleteRecursively() } catch (e: Exception) { } }

    /**
     * Resolución completa. Con "online" activado se prefiere la letra en línea si trae tiempos por palabra
     * y la local no; si no hay internet cae a la local sin esperar.
     */
    fun resolve(ctx: Context, t: Track, online: Boolean, order: List<LyricsProvider>): LyricsResult? {
        val local = loadLocal(ctx, t)
        val localSynced = local?.any { it.ms >= 0 } == true
        if (localSynced && local != null) return LyricsResult(local, "Archivo local")
        if (online) {
            readCache(ctx, t)?.let { return it }
            fetchOnline(t, order)?.let { save(ctx, t, it); return it }
        }
        return local?.let { LyricsResult(it, "Archivo local") }
    }

    // ───────────── ID3 USLT ─────────────

    private fun synch(b: ByteArray, o: Int) =
        ((b[o].toInt() and 0x7f) shl 21) or ((b[o + 1].toInt() and 0x7f) shl 14) or ((b[o + 2].toInt() and 0x7f) shl 7) or (b[o + 3].toInt() and 0x7f)

    private fun be(b: ByteArray, o: Int) =
        ((b[o].toInt() and 0xff) shl 24) or ((b[o + 1].toInt() and 0xff) shl 16) or ((b[o + 2].toInt() and 0xff) shl 8) or (b[o + 3].toInt() and 0xff)

    /** Lee el frame USLT de la etiqueta ID3v2 del MP3 (funciona también con archivos de carpetas adicionales). */
    private fun embedded(ctx: Context, t: Track): String? = try {
        ctx.contentResolver.openInputStream(t.uri)?.use { ins ->
            val head = ByteArray(10)
            if (ins.read(head) < 10 || head[0] != 'I'.code.toByte() || head[1] != 'D'.code.toByte() || head[2] != '3'.code.toByte()) return@use null
            val ver = head[3].toInt()
            if (ver < 3) return@use null
            val size = minOf(synch(head, 6), 4_000_000)
            val d = ByteArray(size)
            var off = 0
            while (off < size) { val r = ins.read(d, off, size - off); if (r < 0) break; off += r }
            var p = 0
            while (p + 10 <= off) {
                val id = String(d, p, 4, Charsets.ISO_8859_1)
                if (!id.all { it.isUpperCase() || it.isDigit() }) break
                val n = if (ver == 4) synch(d, p + 4) else be(d, p + 4)
                if (n <= 0 || p + 10 + n > off) break
                if (id == "USLT") {
                    val enc = d[p + 10].toInt()
                    var i = p + 10 + 4
                    val end = p + 10 + n
                    if (enc == 1 || enc == 2) { while (i + 1 < end && !(d[i].toInt() == 0 && d[i + 1].toInt() == 0)) i += 2; i += 2 }
                    else { while (i < end && d[i].toInt() != 0) i++; i++ }
                    if (i >= end) return@use null
                    val cs = when (enc) { 1 -> Charsets.UTF_16; 2 -> Charsets.UTF_16BE; 3 -> Charsets.UTF_8; else -> Charsets.ISO_8859_1 }
                    return@use String(d, i, end - i, cs).trim().takeIf { it.isNotEmpty() }
                }
                p += 10 + n
            }
            null
        }
    } catch (e: Exception) { null }
}
