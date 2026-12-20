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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Idiomas que se pueden elegir para traducir la letra. */
enum class TranslateLang(val code: String, val label: String) {
    ES("es", "Español"),
    EN("en", "Inglés"),
    PT("pt", "Portugués"),
    FR("fr", "Francés"),
    IT("it", "Italiano"),
    DE("de", "Alemán");

    companion object {
        fun of(code: String): TranslateLang = values().firstOrNull { it.code == code } ?: ES
        /** Los idiomas de origen que se ofrecen (el destino usa la misma lista). */
        fun labels(): List<String> = values().map { it.label }
    }
}

/**
 * Traducción de la letra con el servicio de traducción del teléfono (ML Kit).
 *
 * La primera vez que se usa un idioma se descarga su paquete (unos 30 MB, hace falta internet);
 * después la traducción funciona sin conexión. El resultado se guarda en memoria por canción e idioma,
 * así cambiar de canción y volver no vuelve a traducir.
 */
object LyricsTranslate {
    /** Estado del panel de traducción. */
    enum class Phase { IDLE, DOWNLOADING, TRANSLATING, DONE, ERROR }

    var phase by mutableStateOf(Phase.IDLE); private set
    var message by mutableStateOf<String?>(null); private set
    var from by mutableStateOf(TranslateLang.EN); private set
    var to by mutableStateOf(TranslateLang.ES); private set
    /** Canción cuya traducción se está mostrando (null = sin traducción visible). */
    var showingFor by mutableStateOf<Long?>(null); private set

    private val cache = HashMap<String, List<String>>()

    @JvmName("elegirOrigen")
    fun setFrom(l: TranslateLang) { from = l }

    @JvmName("elegirDestino")
    fun setTo(l: TranslateLang) { to = l }

    /** Clave del caché: canción + par de idiomas. */
    fun cacheKey(trackId: Long, from: String, to: String): String = "$trackId|$from|$to"

    fun cached(trackId: Long): List<String>? = cache[cacheKey(trackId, from.code, to.code)]

    /** La traducción ya hecha de una canción para el par de idiomas elegido, si existe. */
    fun cached(trackId: Long, fromCode: String, toCode: String): List<String>? = cache[cacheKey(trackId, fromCode, toCode)]

    fun hide() { showingFor = null; phase = Phase.IDLE; message = null }

    fun show(trackId: Long) { showingFor = trackId }

    /**
     * Traduce las líneas que tienen texto y deja el resultado listo para pintarlo.
     * Devuelve la lista alineada con [lines] (misma cantidad, con "" donde no había nada que traducir).
     */
    suspend fun translate(trackId: Long, lines: List<LrcLine>, fromLang: TranslateLang, toLang: TranslateLang): List<String>? {
        if (lines.isEmpty()) return null
        val key = cacheKey(trackId, fromLang.code, toLang.code)
        cache[key]?.let { return it }
        phase = Phase.DOWNLOADING; message = null
        return try {
            withContext(Dispatchers.IO) {
                val translator = Translation.getClient(
                    TranslatorOptions.Builder()
                        .setSourceLanguage(fromLang.code)
                        .setTargetLanguage(toLang.code)
                        .build()
                )
                try {
                    // Descarga el idioma si aún no está; sin internet y sin paquete, aquí falla.
                    translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).awaitTask()
                    phase = Phase.TRANSLATING
                    val out = ArrayList<String>(lines.size)
                    for (l in lines) {
                        val texto = splitEcho(l.text).first
                        out += if (texto.isBlank()) "" else runCatching { translator.translate(texto).awaitTask() }.getOrDefault("")
                    }
                    cache[key] = out
                    from = fromLang; to = toLang; showingFor = trackId
                    phase = Phase.DONE
                    out
                } finally {
                    runCatching { translator.close() }
                }
            }
        } catch (e: Throwable) {
            phase = Phase.ERROR
            message = friendlyError(e)
            null
        }
    }

    /** Mensaje claro para el usuario según el fallo real. */
    fun friendlyError(e: Throwable): String {
        val t = (e.message ?: "").lowercase()
        return when {
            t.contains("network") || t.contains("internet") || t.contains("unavailable") ->
                "No se pudo descargar el idioma. Conecta a internet una vez para descargarlo y después funcionará sin conexión."
            t.contains("play") || t.contains("gms") ->
                "Este teléfono no tiene los servicios de traducción de Google activos."
            else -> "No se pudo traducir la letra: ${e.message ?: "error desconocido"}"
        }
    }

    /** Cierto si la traducción se puede ofrecer (hay letra y no es el mismo idioma). */
    fun canTranslate(lines: List<LrcLine>, fromLang: TranslateLang, toLang: TranslateLang): Boolean =
        fromLang != toLang && lines.any { it.text.isNotBlank() }

    /** Solo para pruebas: limpia el caché en memoria. */
    fun clearCache() { cache.clear() }
}

/** Espera a una tarea de Google Play Services dentro de una corrutina. */
private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { if (cont.isActive) cont.resume(it) }
    addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
    addOnCanceledListener { if (cont.isActive) cont.cancel() }
}
