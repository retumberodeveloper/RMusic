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
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import java.io.IOException
import androidx.compose.ui.graphics.asAndroidBitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.yield
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.math.max

/** Resultado de una captura: OCR editable y huellas visuales de sus posibles recortes cuadrados. */
data class VisionScan(
    val text: String,
    val preview: Bitmap?,
    val imageSignatures: List<VisualSignature>,
    /** OCR puede fallar aunque el análisis visual haya funcionado. No invalida la captura completa. */
    val ocrWarning: String? = null,
) {
    // Caché en memoria de las comparaciones costosas. Permite corregir el OCR sin volver a leer todas las portadas.
    @Volatile internal var cachedCoverLibraryKey: Int = 0
    @Volatile internal var cachedAlbumCoverScores: Map<String, Double>? = null
}

/** Firma visual ligera. No es Chromaprint ni identifica audio: compara imágenes de portadas. */
data class VisualSignature(val differenceHash: Long, val averageHash: Long)

data class VisionMatch(
    val track: Track,
    val confidence: Int,
    val textScore: Double,
    val coverScore: Double,
    val source: String
)

/**
 * RMusic Vision: procesa capturas localmente. Combina OCR (título/artista/álbum) con una
 * comparación perceptual de la portada frente a las carátulas de la biblioteca local.
 * No sube imágenes, texto, portadas ni nombres de archivos a ningún servidor.
 */
object RMusicVision {
    private const val MAX_IMAGE_SIDE = 1400
    private const val PREVIEW_SIDE = 420
    private const val COVER_MATCH_THRESHOLD = 0.765
    private const val COVER_CACHE_PREFS = "rmusic_vision_cover_signatures"

    fun scan(context: Context, imageUri: Uri): VisionScan {
        val source = try {
            decodeImage(context, imageUri)
        } catch (error: Exception) {
            // Algunos proveedores (nube, Photo Picker o HEIC) no permiten decodificar el bitmap,
            // pero ML Kit todavía puede leer el URI directamente. No descartamos esa posibilidad.
            val textOnly = runCatching { readText(context, imageUri) }.getOrDefault("")
            if (textOnly.isNotBlank()) {
                return VisionScan(
                    text = textOnly,
                    preview = null,
                    imageSignatures = emptyList(),
                    ocrWarning = "La portada no pudo convertirse a imagen; se buscó usando el texto detectado."
                )
            }
            throw IOException(
                "No se pudo abrir esta imagen. Prueba una captura JPG o PNG guardada en el teléfono.",
                error
            )
        }
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        var text = ""
        var ocrWarning: String? = null
        try {
            text = try {
                Tasks.await(
                    recognizer.process(InputImage.fromBitmap(source, 0)),
                    45,
                    TimeUnit.SECONDS
                ).text
            } catch (error: Exception) {
                // El OCR es una pista adicional: si falla, mantenemos la búsqueda visual por portada.
                ocrWarning = "No se pudo leer el texto de la captura; intentaré reconocer la portada."
                ""
            }
        } finally {
            recognizer.close()
        }
        return try {
            val signatures = candidateSignatures(source)
            val preview = scaledPreview(source)
            VisionScan(text, preview, signatures, ocrWarning)
        } finally {
            if (!source.isRecycled) source.recycle()
        }
    }

    /** Compatibilidad con llamadas antiguas: OCR aislado. */
    fun readText(context: Context, imageUri: Uri): String {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            Tasks.await(
                recognizer.process(InputImage.fromFilePath(context, imageUri)),
                45,
                TimeUnit.SECONDS
            ).text
        } finally {
            recognizer.close()
        }
    }

    /** Clasificación textual conservadora, conservada para pruebas y usos que no necesitan imagen. */
    fun findMatches(ocrText: String, library: List<Track>, limit: Int = 12): List<Track> =
        textScores(ocrText, library).entries.sortedByDescending { it.value }.take(limit).mapNotNull { e ->
            library.firstOrNull { it.id == e.key }
        }

    /** OCR + portada local. La carga de portadas se hace suspendida y fuera del hilo de interfaz. */
    suspend fun findMatches(
        context: Context,
        scan: VisionScan,
        library: List<Track>,
        ocrText: String = scan.text,
        limit: Int = 12
    ): List<VisionMatch> {
        if (library.isEmpty()) return emptyList()
        val textById = textScores(ocrText, library)
        val libraryKey = library.fold(1) { acc, track ->
            31 * acc + track.id.hashCode() + 7 * track.albumId.hashCode() + track.size.hashCode()
        }
        var bestCoverByAlbum = scan.cachedAlbumCoverScores.takeIf { scan.cachedCoverLibraryKey == libraryKey }
        if (bestCoverByAlbum == null && scan.imageSignatures.isNotEmpty()) {
            val scores = HashMap<String, Double>()
            val groups = library.groupBy { albumKey(it) }
            val prefs = context.getSharedPreferences(COVER_CACHE_PREFS, Context.MODE_PRIVATE)
            val cacheEditor = prefs.edit()
            var cacheChanged = false
            var processed = 0
            for ((key, group) in groups) {
                val representative = group.firstOrNull() ?: continue
                val signatureKey = cacheKey(representative)
                val rawCached = prefs.getString(signatureKey, null)
                val cached = rawCached?.takeIf { it != "none" }?.let { parseSignature(it) }
                val signature = when {
                    rawCached == "none" -> null
                    cached != null -> cached
                    else -> {
                        var found: VisualSignature? = null
                        // Un álbum puede contener canciones con y sin portada. Prueba hasta dos archivos.
                        for (candidate in group.take(2)) {
                            val image = runCatching { Covers.thumb(context, candidate).bitmap?.asAndroidBitmap() }.getOrNull()
                            if (image != null) {
                                found = signature(image)
                                break
                            }
                        }
                        val encoded = found?.let { encodeSignature(it) } ?: "none"
                        cacheEditor.putString(signatureKey, encoded)
                        cacheChanged = true
                        found
                    }
                }
                if (signature != null) {
                    var best = 0.0
                    for (candidate in scan.imageSignatures) {
                        val score = similarity(signature, candidate)
                        if (score > best) best = score
                    }
                    if (best >= COVER_MATCH_THRESHOLD) scores[key] = best
                }
                processed++
                if (processed % 8 == 0) yield()
            }
            if (cacheChanged) cacheEditor.apply()
            bestCoverByAlbum = scores.toMap()
            scan.cachedCoverLibraryKey = libraryKey
            scan.cachedAlbumCoverScores = bestCoverByAlbum
        }
        val coverScores = bestCoverByAlbum ?: emptyMap()

        return library.mapNotNull { track ->
            val text = textById[track.id] ?: 0.0
            val cover = coverScores[albumKey(track)] ?: 0.0
            if (text < 0.30 && cover < COVER_MATCH_THRESHOLD) return@mapNotNull null
            val score = when {
                cover >= COVER_MATCH_THRESHOLD && text >= 0.30 -> cover * 0.58 + text * 0.42
                cover >= COVER_MATCH_THRESHOLD -> cover
                else -> text
            }
            val source = when {
                cover >= COVER_MATCH_THRESHOLD && text >= 0.30 -> "Texto + portada"
                cover >= COVER_MATCH_THRESHOLD -> "Portada del álbum"
                else -> "Texto de la captura"
            }
            VisionMatch(track, (score * 100.0).toInt().coerceIn(1, 100), text, cover, source)
        }.sortedWith(compareByDescending<VisionMatch> { it.confidence }.thenByDescending { it.track.durationMs })
            .distinctBy { it.track.id }
            .take(limit)
    }

    private fun textScores(ocrText: String, library: List<Track>): Map<Long, Double> {
        val lines = ocrText.lines().map { SearchIndex.norm(it).trim() }.filter { it.length >= 2 }
        if (lines.isEmpty()) return emptyMap()
        val allText = SearchIndex.norm(ocrText)
        val tokens = allText.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 }.toSet()
        val ranked = HashMap<Long, Double>()
        for (track in library) {
            val title = SearchIndex.norm(track.title).trim()
            val artist = SearchIndex.norm(track.artist).trim()
            val album = SearchIndex.norm(track.albumName).trim()
            if (title.length < 3) continue
            val titleWords = title.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 }.toSet()
            val artistWords = artist.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 }.toSet()
            val titleCoverage = if (titleWords.isEmpty()) 0.0 else titleWords.count { it in tokens }.toDouble() / titleWords.size
            val artistCoverage = if (artistWords.isEmpty()) 0.0 else artistWords.count { it in tokens }.toDouble() / artistWords.size
            val titleExact = allText.contains(title) || lines.any { it == title || it.contains(title) }
            val artistExact = artist.length >= 3 && (allText.contains(artist) || lines.any { it.contains(artist) })
            val albumExact = album.length >= 4 && allText.contains(album)
            var score = titleCoverage * 0.58 + artistCoverage * 0.22
            if (titleExact) score += 0.28
            if (artistExact) score += 0.12
            if (albumExact) score += 0.08
            if (score >= 0.30) ranked[track.id] = score.coerceAtMost(1.0)
        }
        return ranked
    }

    private fun albumKey(track: Track): String =
        if (track.albumId > 0L) "album:${track.albumId}" else "track:${track.id}"

    private fun cacheKey(track: Track): String = "art_${track.id}_${track.size}_${track.albumId}"

    private fun parseSignature(raw: String): VisualSignature? {
        val pieces = raw.split(':')
        if (pieces.size != 2) return null
        return runCatching {
            VisualSignature(java.lang.Long.parseUnsignedLong(pieces[0], 16), java.lang.Long.parseUnsignedLong(pieces[1], 16))
        }.getOrNull()
    }

    private fun encodeSignature(signature: VisualSignature): String =
        java.lang.Long.toHexString(signature.differenceHash) + ":" + java.lang.Long.toHexString(signature.averageHash)

    /**
     * Decodificador tolerante con Photo Picker, SAF, proveedores cloud y formatos modernos.
     * ImageDecoder respeta la orientación EXIF y admite HEIF/WEBP en Android 9+; los dispositivos
     * Android 8.x usan BitmapFactory con un tamaño de muestra limitado.
     */
    private fun decodeImage(context: Context, uri: Uri): Bitmap {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= 28) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(resolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val width = info.size.width.coerceAtLeast(1)
                    val height = info.size.height.coerceAtLeast(1)
                    val scale = min(1f, MAX_IMAGE_SIDE.toFloat() / max(width, height).toFloat())
                    decoder.setTargetSize(
                        (width * scale).toInt().coerceAtLeast(1),
                        (height * scale).toInt().coerceAtLeast(1)
                    )
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.setMutableRequired(false)
                }
            }.getOrNull()
            if (decoded != null && decoded.width > 0 && decoded.height > 0) return decoded
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        } ?: throw IOException("El proveedor de archivos no abrió la captura")
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IOException("El archivo no contiene una imagen compatible")
        }

        val longest = max(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while ((longest + sample - 1) / sample > MAX_IMAGE_SIDE) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, options)
        } ?: throw IOException("No se pudo decodificar la captura; vuelve a seleccionarla")

        val orientation = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        return orientBitmap(bitmap, orientation)
    }

    private fun orientBitmap(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(270f); matrix.postScale(-1f, 1f) }
            else -> return bitmap
        }
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also { result ->
                if (result !== bitmap && !bitmap.isRecycled) bitmap.recycle()
            }
        } catch (_: Exception) {
            bitmap
        }
    }

    private fun scaledPreview(source: Bitmap): Bitmap {
        val factor = min(1f, PREVIEW_SIDE.toFloat() / maxOf(source.width, source.height))
        if (factor >= 0.999f) return source.copy(Bitmap.Config.ARGB_8888, false)
        return Bitmap.createScaledBitmap(
            source,
            (source.width * factor).toInt().coerceAtLeast(1),
            (source.height * factor).toInt().coerceAtLeast(1),
            true
        )
    }

    /** Genera candidatos cuadrados para encontrar portadas dentro de capturas verticales o apaisadas. */
    private fun candidateSignatures(bitmap: Bitmap): List<VisualSignature> {
        val shortest = min(bitmap.width, bitmap.height)
        if (shortest < 48) return listOf(signature(bitmap))
        val fractions = floatArrayOf(0.25f, 0.35f, 0.47f, 0.60f, 0.73f, 0.86f, 0.97f)
        val result = LinkedHashSet<VisualSignature>()
        for (fraction in fractions) {
            val size = (shortest * fraction).toInt().coerceAtLeast(48)
            val maxX = (bitmap.width - size).coerceAtLeast(0)
            val maxY = (bitmap.height - size).coerceAtLeast(0)
            val xs = evenlySpaced(maxX, 6)
            val ys = evenlySpaced(maxY, 8)
            for (y in ys) for (x in xs) {
                result.add(signature(bitmap, x, y, size))
            }
            // Una portada puede ocupar casi toda la captura.
            if (size == shortest) result.add(signature(bitmap, maxX / 2, maxY / 2, size))
        }
        return result.take(420)
    }

    private fun evenlySpaced(max: Int, maxPoints: Int): List<Int> {
        if (max <= 0) return listOf(0)
        val count = min(maxPoints, max(2, (max / 80) + 2))
        return (0 until count).map { i -> (max.toLong() * i / (count - 1)).toInt() }.distinct()
    }

    internal fun signature(bitmap: Bitmap): VisualSignature = signature(bitmap, 0, 0, min(bitmap.width, bitmap.height))

    private fun signature(bitmap: Bitmap, left: Int, top: Int, size: Int): VisualSignature {
        val gray = IntArray(9 * 8)
        var sum = 0L
        for (y in 0 until 8) {
            for (x in 0 until 9) {
                val sx = (left + ((x + 0.5f) * size / 9f).toInt()).coerceIn(0, bitmap.width - 1)
                val sy = (top + ((y + 0.5f) * size / 8f).toInt()).coerceIn(0, bitmap.height - 1)
                val pixel = bitmap.getPixel(sx, sy)
                val value = ((android.graphics.Color.red(pixel) * 299 + android.graphics.Color.green(pixel) * 587 + android.graphics.Color.blue(pixel) * 114) / 1000)
                gray[y * 9 + x] = value
                if (x < 8) sum += value
            }
        }
        var difference = 0L
        var bit = 0
        for (y in 0 until 8) for (x in 0 until 8) {
            if (gray[y * 9 + x] > gray[y * 9 + x + 1]) difference = difference or (1L shl bit)
            bit++
        }
        val average = (sum / 64L).toInt()
        var averageHash = 0L
        bit = 0
        for (y in 0 until 8) for (x in 0 until 8) {
            if (gray[y * 9 + x] >= average) averageHash = averageHash or (1L shl bit)
            bit++
        }
        return VisualSignature(difference, averageHash)
    }

    internal fun similarity(a: VisualSignature, b: VisualSignature): Double {
        val d = java.lang.Long.bitCount(a.differenceHash xor b.differenceHash)
        val avg = java.lang.Long.bitCount(a.averageHash xor b.averageHash)
        val dScore = 1.0 - d / 64.0
        val aScore = 1.0 - avg / 64.0
        return dScore * 0.55 + aScore * 0.45
    }
}
