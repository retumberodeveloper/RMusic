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

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

const val UNKNOWN = "Artista desconocido"

@androidx.compose.runtime.Immutable
data class Track(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val durationMs: Long,
    val uri: Uri,
    val path: String,
    val added: Long,
    val genre: String,
    val year: Int,
    val size: Long,
) {
    val hue: Float get() = (Math.abs(title.hashCode()) % 360).toFloat()
    val dir: String get() = path.substringBeforeLast('/', "")
    val folderName: String get() = dir.substringAfterLast('/')
    val albumName: String get() = album.ifBlank { "Sin álbum" }
}

/** Reglas del filtro de música basura. Cada regla se activa o desactiva en Ajustes > Biblioteca. */
object MusicFilter {
    private val PLACEHOLDER = Regex(
        "^(sin t[ií]tulo|untitled|unknown|desconocid[oa]|<unknown>|audio|track|pista|sonido|recording|grabaci[oó]n|voice|nota de voz|" +
        "(audio|track|pista|aud|voice|rec|record|recording|grabaci[oó]n|sonido|vid|img)[ _\\-]*\\d+)$", RegexOption.IGNORE_CASE
    )

    /** ¿El título parece un nombre real de canción? Falso si está vacío, es genérico, solo números o símbolos. */
    fun hasRealTitle(t: Track): Boolean {
        val s = t.title.trim()
        if (s.isEmpty() || PLACEHOLDER.matches(s)) return false
        if (s.none { it.isLetter() }) return false                       // "0001", "---", "123"
        if (s.length == 1) return false
        // Título igual al nombre del archivo con aspecto de código (p. ej. "AUD-20240101-WA0012", "20240101_153000").
        if (Regex("^[A-Za-z]{2,5}[-_ ]?\\d{6,}.*$").matches(s)) return false
        return true
    }

    fun hasArtist(t: Track): Boolean = t.artist.isNotBlank() && t.artist != UNKNOWN && t.artist != "<unknown>"

    fun isLongEnough(t: Track): Boolean = t.durationMs >= 60_000L

    /** Devuelve verdadero si la canción debe ocultarse con los ajustes actuales. */
    fun hidden(t: Track): Boolean =
        (AppSettings.hideNoTitle && !hasRealTitle(t)) ||
        (AppSettings.hideNoArtist && !hasArtist(t)) ||
        (AppSettings.hideShort && !isLongEnough(t)) || excludedByFolder(t)

    private fun excludedByFolder(t: Track): Boolean {
        val rules = AppSettings.excludedFolderNames.lines().map { it.trim().lowercase() }.filter { it.isNotBlank() }
        if (rules.isEmpty()) return false
        val path = t.path.replace('\\', '/').lowercase()
        return rules.any { rule -> path.contains(rule) }
    }

    fun apply(list: List<Track>): List<Track> = list.filterNot { hidden(it) }
}

/** Grupo de canciones que parecen la misma: se conserva una y se pueden borrar las demás. */
data class DupGroup(val sig: String, val keep: Track, val extras: List<Track>)

object Duplicates {
    private fun norm(x: String) = SearchIndex.norm(x).replace(Regex("""[^\p{L}\p{N}]"""), "")

    /** Palabras que indican una VERSIÓN distinta: dos archivos así NO son la misma grabación aunque se llamen igual. */
    private val VERSION = Regex(
        """\b(live|en vivo|remix|remaster(ed)?|remasteriz\w*|acoustic|ac[uú]stic[oa]|instrumental|karaoke|demo|radio edit|extended|""" +
            """mono|stereo|deluxe|unplugged|acapella|a cappella|sped up|slowed|reverb|cover|version|versi[oó]n|mix)\b""", RegexOption.IGNORE_CASE
    )
    private fun versionTag(t: Track) = VERSION.findAll("${t.title} ${t.album}").map { it.value.lowercase() }.sorted().joinToString(",")

    /**
     * POSIBLES duplicados (no verificados): mismo título y artista normalizados, mismo álbum cuando ambos lo tienen,
     * duración casi igual (±1,5 s) y la misma "etiqueta de versión" (una versión en vivo o remix nunca se agrupa con la original).
     * Nada se borra por sí solo: el usuario ve la lista y confirma.
     */
    fun find(list: List<Track>, skipped: Set<String>, quality: (Track) -> Quality? = { null }): List<DupGroup> {
        val byKey = list.filter { it.title.isNotBlank() && it.artist != UNKNOWN }
            .groupBy { norm(clean(it.title)) + "|" + norm(it.artist) + "|" + versionTag(it) }
        val out = ArrayList<DupGroup>()
        for ((key, items) in byKey) {
            if (items.size < 2 || key.startsWith("|")) continue
            val sorted = items.sortedBy { it.durationMs }
            var cur = ArrayList<Track>()
            val clusters = ArrayList<List<Track>>()
            for (t in sorted) {
                if (cur.isNotEmpty() && t.durationMs - cur.first().durationMs > 1500) { clusters.add(cur); cur = ArrayList() }
                cur.add(t)
            }
            clusters.add(cur)
            for (c0 in clusters) {
                // Mismo álbum: si ambos lo tienen y es distinto, son ediciones distintas (single vs. álbum, recopilatorio...).
                val byAlbum = c0.groupBy { if (it.album.isBlank()) "" else norm(it.album) }
                val blank = byAlbum[""].orEmpty()
                for ((alb, grp) in byAlbum) {
                    if (alb.isEmpty()) continue
                    val c = grp + blank
                    if (c.size >= 2) emit(key, c, quality, skipped, out)
                }
                if (byAlbum.keys.all { it.isEmpty() } && blank.size >= 2) emit(key, blank, quality, skipped, out)
            }
        }
        return out.distinctBy { it.sig }.sortedBy { it.keep.title.lowercase() }
    }

    private fun emit(key: String, c: List<Track>, quality: (Track) -> Quality?, skipped: Set<String>, out: MutableList<DupGroup>) {
        // "Mejor" = calidad REAL primero (Hi-Res, luego sin pérdida, luego más bits y Hz), luego bitrate estimado, y solo al final el tamaño.
        fun score(t: Track): Double {
            val q = quality(t)
            val bitrate = if (t.durationMs > 0) t.size * 8.0 / (t.durationMs / 1000.0) else 0.0
            return (if (q?.hiRes == true) 4e9 else 0.0) + (if (q?.lossless == true) 2e9 else 0.0) +
                (q?.bits ?: 0) * 1e6 + (q?.sampleRate ?: 0) / 1000.0 * 1e3 + bitrate / 1000.0
        }
        val keep = c.sortedWith(compareByDescending<Track> { score(it) }.thenByDescending { it.size }.thenBy { it.added }).first()
        val extras = c.filter { it.id != keep.id }
        val sig = key + "|" + c.map { it.id }.sorted().joinToString(",")
        if (sig !in skipped) out.add(DupGroup(sig, keep, extras))
    }

    private fun clean(s: String) = s
        .replace(Regex("""\s*[\(\[](copy|copia|\d+)[\)\]]""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\s*-\s*copy$""", RegexOption.IGNORE_CASE), "").trim()
}

/** Lee todas las canciones del teléfono desde MediaStore (incluye tarjeta SD y otras unidades indexadas). */
object Library {
    private val ID3 = mapOf(
        0 to "Blues", 1 to "Classic Rock", 2 to "Country", 3 to "Dance", 4 to "Disco", 5 to "Funk",
        6 to "Grunge", 7 to "Hip-Hop", 8 to "Jazz", 9 to "Metal", 10 to "New Age", 11 to "Oldies",
        13 to "Pop", 14 to "R&B", 15 to "Rap", 16 to "Reggae", 17 to "Rock", 18 to "Techno",
        20 to "Alternative", 21 to "Ska", 32 to "Classical", 52 to "Electronic"
    )

    private fun cleanGenre(g: String?): String {
        val s = g?.trim().orEmpty()
        if (s.isEmpty() || s == "<unknown>") return ""
        val n = s.removePrefix("(").removeSuffix(")").toIntOrNull()
        return if (n != null) ID3[n] ?: "" else s
    }

    private fun legacyGenres(ctx: Context): Map<Long, String> {
        val m = HashMap<Long, String>()
        try {
            ctx.contentResolver.query(
                MediaStore.Audio.Genres.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Genres._ID, MediaStore.Audio.Genres.NAME), null, null, null
            )?.use { g ->
                while (g.moveToNext()) {
                    val gid = g.getLong(0)
                    val name = g.getString(1) ?: continue
                    ctx.contentResolver.query(
                        MediaStore.Audio.Genres.Members.getContentUri("external", gid),
                        arrayOf(MediaStore.Audio.Genres.Members.AUDIO_ID), null, null, null
                    )?.use { mm -> while (mm.moveToNext()) m[mm.getLong(0)] = name }
                }
            }
        } catch (e: Exception) { AppLog.w("Biblioteca", "No se pudieron leer los géneros", e) }
        return m
    }

    fun load(ctx: Context): List<Track> {
        val base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val list = ArrayList<Track>()
        val proj = mutableListOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.YEAR,
            MediaStore.Audio.Media.SIZE
        )
        val hasGenre = Build.VERSION.SDK_INT >= 30
        if (hasGenre) proj.add(MediaStore.Audio.AudioColumns.GENRE)
        val legacy = if (hasGenre) emptyMap() else legacyGenres(ctx)
        val sel = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= 5000"
        try {
            ctx.contentResolver.query(base, proj.toTypedArray(), sel, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    list.add(
                        Track(
                            id = id,
                            title = c.getString(1)?.takeIf { it.isNotBlank() } ?: "Sin título",
                            artist = c.getString(2)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: UNKNOWN,
                            album = c.getString(3)?.takeIf { it != "<unknown>" } ?: "",
                            albumId = c.getLong(4),
                            durationMs = c.getLong(5),
                            uri = ContentUris.withAppendedId(base, id),
                            path = c.getString(6) ?: "",
                            added = c.getLong(7),
                            year = c.getInt(8),
                            size = c.getLong(9),
                            genre = cleanGenre(if (hasGenre) c.getString(10) else legacy[id]),
                        )
                    )
                }
            }
        } catch (e: SecurityException) { }
        return list
    }
}

data class CoverData(val bitmap: ImageBitmap?, val color: Color?, val bytes: Int = 1)

/**
 * Portadas en dos niveles:
 *  - [thumb]: miniatura de 160 px para listas y cuadrículas. Barata, con caché propia y carga en pocos hilos,
 *    y cancelable: si la fila sale de pantalla antes de empezar, no se lee el archivo.
 *  - [get]: portada grande (hasta 700 px) con color dominante, solo para el reproductor.
 */
object Covers {
    private const val THUMB_PX = 160

    private val cache = object : LruCache<Long, CoverData>(20 * 1024 * 1024) {
        override fun sizeOf(key: Long, value: CoverData) = value.bytes.coerceAtLeast(1)
    }
    private val thumbs = object : LruCache<Long, CoverData>(28 * 1024 * 1024) {
        override fun sizeOf(key: Long, value: CoverData) = value.bytes.coerceAtLeast(1)
    }
    // Identidad real del archivo/metadata. MediaStore puede reutilizar un ID después de borrar y volver a importar
    // una pista; por eso el ID por sí solo no es una clave segura para una portada.
    internal fun cacheKey(t: Track): Long {
        val identity = listOf(t.id.toString(), t.uri.toString(), t.size.toString(), t.albumId.toString(),
            t.title, t.artist, t.album, t.path).joinToString("\u001f")
        var hash = -3750763034362895579L // FNV-1a 64-bit offset basis
        for (b in identity.toByteArray(Charsets.UTF_8)) {
            hash = (hash xor (b.toLong() and 0xffL)) * 1099511628211L
        }
        return hash
    }

    // Solo 3 lecturas de archivo a la vez: evita saturar disco y CPU al deslizar rápido.
    private val gate = kotlinx.coroutines.sync.Semaphore(Perf.coverSlots)
    // Canciones sin portada: no se vuelven a intentar en cada fila.
    private val none = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Long, Boolean>())
    private val NO_COVER = CoverData(null, null, 64)

    /** Portada grande ya en memoria, asociada a la identidad completa de esta pista. */
    fun peekBig(t: Track): CoverData? = cache.get(cacheKey(t))
    /** Color de fondo YA disponible sin tocar disco: solo usa caché de esta pista. */
    private val thumbColors = java.util.concurrent.ConcurrentHashMap<Long, Color>()
    fun peekColor(t: Track): Color? {
        val k = cacheKey(t)
        cache.get(k)?.color?.let { return it }
        thumbColors[k]?.let { return it }
        val bmp = thumbs.get(k)?.bitmap?.asAndroidBitmap() ?: return null
        return try {
            val small = Bitmap.createScaledBitmap(bmp.copy(Bitmap.Config.ARGB_8888, false), 48, 48, true)
            val p = Palette.from(small).generate()
            val rgb = p.vibrantSwatch?.rgb ?: p.dominantSwatch?.rgb
            rgb?.let { Color(it).also { c -> thumbColors[k] = c } }
        } catch (e: Exception) { null }
    }
    /** Lo mejor que haya YA en memoria: portada grande o miniatura de este archivo concreto. */
    fun peekAny(t: Track): CoverData? = cache.get(cacheKey(t)) ?: thumbs.get(cacheKey(t))
    /** Calienta la portada grande en segundo plano (p. ej. cuando empieza a sonar la canción). */
    suspend fun preload(ctx: Context, t: Track) { if (cache.get(cacheKey(t)) == null) get(ctx, t) }

    fun peekThumb(t: Track): CoverData? {
        val k = cacheKey(t)
        return thumbs.get(k) ?: if (k in none) NO_COVER else null
    }

    /** Tamaño de miniatura según la pantalla real del teléfono (dp -> px). Sin permisos: lo da el sistema. */
    @Volatile private var thumbPx = THUMB_PX
    fun measureScreen(ctx: Context) {
        val dm = ctx.resources.displayMetrics
        // La fila más grande (modo "Grande") mide 64 dp; con la densidad real se elige un tamaño nítido pero no excesivo.
        thumbPx = (64f * dm.density).toInt().coerceIn(120, 256)
    }
    private fun diskFile(ctx: Context, t: Track): java.io.File {
        val fingerprint = java.lang.Long.toUnsignedString(cacheKey(t), 16)
        return java.io.File(ctx.cacheDir, "covers/${t.id}_${t.size}_${fingerprint}_$thumbPx.jpg")
    }

    fun onDisk(ctx: Context, t: Track): Boolean = diskFile(ctx, t).exists()

    private const val DISK_QUOTA = 40L * 1024 * 1024

    /**
     * Mantiene la carpeta de miniaturas por debajo de la cuota. Borra primero las de otra resolución (obsoletas) y luego
     * las menos usadas recientemente (por fecha de último acceso/modificación) hasta bajar del 85 % de la cuota.
     * Es caché regenerable: borrar una miniatura solo obliga a volver a crearla si se necesita.
     */
    fun trimDisk(ctx: Context, liveIds: Set<Long>) {
        val dir = java.io.File(ctx.cacheDir, "covers")
        val files = dir.listFiles() ?: return
        var total = 0L
        val keep = ArrayList<java.io.File>(files.size)
        for (f in files) {
            val parts = f.nameWithoutExtension.split('_')
            val id = parts.getOrNull(0)?.toLongOrNull()
            val px = parts.lastOrNull()?.toIntOrNull()
            // El formato nuevo incluye huella de archivo. Elimina miniaturas antiguas que solo usaban ID+tamaño,
            // porque podían pertenecer a otra canción si MediaStore reutilizó el identificador.
            if (parts.size != 4 || px != thumbPx || (id != null && liveIds.isNotEmpty() && id !in liveIds)) { f.delete(); continue }
            total += f.length(); keep.add(f)
        }
        if (total <= DISK_QUOTA) return
        keep.sortBy { it.lastModified() }                              // las más antiguas primero
        val target = (DISK_QUOTA * 0.85).toLong()
        for (f in keep) { if (total <= target) break; total -= f.length(); f.delete() }
    }

    suspend fun thumb(ctx: Context, t: Track): CoverData {
        val k = cacheKey(t)
        peekThumb(t)?.let { return it }
        // 1) Disco: un JPEG pequeño ya guardado se decodifica en milisegundos (no se toca el archivo de audio).
        val f = diskFile(ctx, t)
        if (f.exists()) {
            val d = withContext(Dispatchers.IO) { try { BitmapFactory.decodeFile(f.path)?.let { CoverData(it.asImageBitmap(), null, it.byteCount) } } catch (e: Exception) { null } }
            if (d != null) { thumbs.put(k, d); if (System.currentTimeMillis() - f.lastModified() > 86_400_000L) f.setLastModified(System.currentTimeMillis()); return d }
        }
        // 2) Solo si no existe en disco: se lee del audio (con cupo limitado) y se guarda para siempre.
        return gate.withPermit {
            peekThumb(t)?.let { return@withPermit it }
            withContext(Dispatchers.IO) {
                val bmp = embedded(ctx, t, thumbPx) ?: thumbFromSystem(ctx, t, thumbPx)
                if (bmp == null) { none.add(k); NO_COVER }
                else {
                    try {
                        f.parentFile?.mkdirs()
                        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                    } catch (e: Exception) { }
                    CoverData(bmp.asImageBitmap(), null, bmp.byteCount).also { thumbs.put(k, it) }
                }
            }
        }
    }

    /** Rellena en segundo plano las miniaturas que faltan (de a pocas), para que la biblioteca ya las tenga al entrar. */
    fun prefetch(scope: kotlinx.coroutines.CoroutineScope, ctx: Context, tracks: List<Track>) {
        // Las miniaturas que faltan se reparten entre varios hilos (según los núcleos del teléfono). Cada trozo se
        // detiene mientras la interfaz está ocupada: nunca compite con un scroll o una animación.
        // No precargar toda una biblioteca de miles de pistas al abrir la app. Las filas visibles
        // cargan lo que necesitan al entrar; aquí solo calentamos el primer tramo de la lista.
        val warmup = tracks.take(72)
        val missing = warmup.filter { peekThumb(it) == null && cacheKey(it) !in none && !diskFile(ctx, it).exists() }
        if (missing.isEmpty()) return
        val parts = Perf.coverSlots
        for (p in 0 until parts) {
            scope.launch(Perf.bg) {
                var i = p
                while (i < missing.size) {
                    if (!isActive) return@launch
                    if (!AppForeground.isForeground) { kotlinx.coroutines.delay(3_000); continue }
                    Perf.yieldToUi()
                    thumb(ctx, missing[i])
                    i += parts
                    kotlinx.coroutines.yield()
                }
            }
        }
    }

    /** Portada grande + color dominante (reproductor, fondo y notificación). */
    suspend fun get(ctx: Context, t: Track): CoverData = withContext(Dispatchers.IO) {
        val k = cacheKey(t)
        cache.get(k)?.let { return@withContext it }
        val bmp = embedded(ctx, t, 700) ?: thumbFromSystem(ctx, t, 512)
        var color: Color? = null
        if (bmp != null) {
            try {
                val small = Bitmap.createScaledBitmap(bmp, 48, 48, true)
                val p = Palette.from(small).generate()
                val rgb = p.vibrantSwatch?.rgb ?: p.dominantSwatch?.rgb
                if (rgb != null) color = Color(rgb)
            } catch (e: Exception) { }
        }
        val data = CoverData(bmp?.asImageBitmap(), color, bmp?.byteCount ?: 64)
        cache.put(k, data)
        data
    }

    /** Portada para la notificación y la pantalla de bloqueo (embebida en el archivo o miniatura del sistema). */
    fun loadForNotification(ctx: Context, uri: Uri): Bitmap? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, uri)
            r.embeddedPicture?.let { decode(it, 700) }?.let { return it }
        } catch (e: Exception) {
        } finally {
            try { r.release() } catch (e: Exception) { }
        }

        // Fallback 1: MediaStore puede entregar una miniatura de audio aunque la portada
        // no esté incrustada en el archivo (por ejemplo, FLAC/MP3 con arte de álbum externo).
        if (Build.VERSION.SDK_INT >= 29) {
            try { ctx.contentResolver.loadThumbnail(uri, Size(512, 512), null)?.let { return it } }
            catch (e: Exception) { }
        }

        // Fallback 2: álbum de MediaStore para dispositivos/proveedores antiguos.
        return try {
            val projection = arrayOf(MediaStore.Audio.Media.ALBUM_ID)
            val albumId = ctx.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else 0L
            } ?: 0L
            if (albumId <= 0L) return null
            val albumArt = ContentUris.withAppendedId(
                Uri.parse("content://media/external/audio/albumart"), albumId
            )
            ctx.contentResolver.openInputStream(albumArt)?.use { decode(it.readBytes(), 700) }
        } catch (e: Exception) { null }
    }

    private fun embedded(ctx: Context, t: Track, maxPx: Int): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, t.uri)
            r.embeddedPicture?.let { decode(it, maxPx) }
        } catch (e: Exception) {
            null
        } finally {
            try { r.release() } catch (e: Exception) { }
        }
    }

    private fun thumbFromSystem(ctx: Context, t: Track, px: Int): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 29) {
            ctx.contentResolver.loadThumbnail(t.uri, Size(px, px), null)
        } else {
            val u = ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), t.albumId)
            ctx.contentResolver.openInputStream(u)?.use { decode(it.readBytes(), px) }
        }
    } catch (e: Exception) {
        null
    }

    /** Decodifica reduciendo al vuelo: nunca carga la imagen completa si solo hace falta una miniatura. */
    private fun decode(b: ByteArray, maxPx: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        var s = 1
        while (o.outWidth / (s * 2) >= maxPx && o.outHeight / (s * 2) >= maxPx) s *= 2
        return BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply {
            inSampleSize = s
            inPreferredConfig = Bitmap.Config.RGB_565.takeIf { maxPx <= 200 } ?: Bitmap.Config.ARGB_8888
        })
    }
}
