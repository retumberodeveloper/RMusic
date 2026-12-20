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
import android.media.MediaMetadataRetriever
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * Modo «transmitir audio»: el teléfono abre una página en la red local y cualquier compu, tele o
 * tablet de la misma Wi-Fi reproduce la música desde el navegador o desde VLC.
 *
 * Solo se sirven las canciones de la biblioteca (se busca por id, nunca por ruta), así que la
 * página no puede pedir archivos que no estén en la lista.
 */
object Transmision {
    var activo by mutableStateOf(false); private set
    var direccion by mutableStateOf(""); private set     // p. ej. http://192.168.0.12:8080
    var puerto by mutableIntStateOf(8080); private set
    private var servidor: ServidorLocal? = null

    /** Abre el servidor. Devuelve la dirección para abrir en el otro dispositivo, o null si falló. */
    fun iniciar(ctx: Context, pistas: List<Track>): String? {
        detener()
        val s = ServidorLocal(pistas, idioma = Idioma.actual)
        val p = runCatching { s.abrir() }.getOrNull() ?: return null
        servidor = s; puerto = p
        val ip = ipLocal() ?: "127.0.0.1"
        direccion = "http://$ip:$p"
        activo = true
        return direccion
    }

    fun detener() {
        servidor?.cerrar(); servidor = null
        activo = false; direccion = ""
    }

    /** IP de la red local (la primera IPv4 que no sea la de loopback ni una interfaz apagada). */
    fun ipLocal(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.asSequence() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
            ?.hostAddress
    }.getOrNull()
}

/** Servidor HTTP mínimo: lista de la biblioteca, audio con saltos (Range) y portadas. */
class ServidorLocal(
    private val pistas: List<Track>,
    private val idioma: String = "es",
    private val puertoPedido: Int = 0,
) {
    private var socket: ServerSocket? = null
    private var hilo: Thread? = null
    private val obreros = Executors.newFixedThreadPool(4)
    private val porId: Map<Long, Track> = pistas.associateBy { it.id }
    private val portadas = HashMap<Long, ByteArray?>()

    /** Arranca y devuelve el puerto real (0 = uno libre que elige Android). */
    fun abrir(): Int {
        val s = ServerSocket(puertoPedido)
        socket = s
        val t = Thread {
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                obreros.execute { runCatching { atender(c) } }
            }
        }
        t.isDaemon = true; t.name = "RMusic-transmision"; t.start(); hilo = t
        return s.localPort
    }

    fun cerrar() {
        runCatching { socket?.close() }
        socket = null
        obreros.shutdownNow()
        hilo = null
    }

    // ---------------------------------------------------------------- peticiones

    private fun atender(c: Socket) {
        c.use { sock ->
            sock.soTimeout = 15_000
            val entrada = BufferedInputStream(sock.getInputStream())
            val linea = leerLinea(entrada) ?: return
            val partes = linea.split(" ")
            if (partes.size < 2) return responder(sock.getOutputStream(), 400, "text/plain", "Petición inválida".toByteArray())
            val metodo = partes[0].uppercase()
            val ruta = partes[1]
            var rango: String? = null
            while (true) {
                val h = leerLinea(entrada) ?: break
                if (h.isEmpty()) break
                if (h.startsWith("Range:", true)) rango = h.substringAfter(':').trim()
            }
            if (metodo != "GET" && metodo != "HEAD") {
                return responder(sock.getOutputStream(), 405, "text/plain", "Solo GET".toByteArray())
            }
            val salida = sock.getOutputStream()
            val soloCabeceras = metodo == "HEAD"
            val limpia = URLDecoder.decode(ruta.substringBefore('?'), "UTF-8")
            when {
                limpia == "/" || limpia == "/index.html" -> {
                    val html = pagina().toByteArray(Charsets.UTF_8)
                    responder(salida, 200, "text/html; charset=utf-8", if (soloCabeceras) ByteArray(0) else html, html.size.toLong())
                }
                limpia.startsWith("/a/") -> audio(salida, limpia.removePrefix("/a/").toLongOrNull(), rango, soloCabeceras)
                limpia.startsWith("/c/") -> portada(salida, limpia.removePrefix("/c/").toLongOrNull(), soloCabeceras)
                else -> responder(salida, 404, "text/plain; charset=utf-8", texto("noExiste").toByteArray(), soloCabeceras = soloCabeceras)
            }
        }
    }

    private fun audio(salida: OutputStream, id: Long?, rango: String?, soloCabeceras: Boolean) {
        val t = id?.let { porId[it] } ?: return responder(salida, 404, "text/plain", texto("noExiste").toByteArray())
        val f = File(t.path)
        if (!f.isFile) return responder(salida, 404, "text/plain", texto("noExiste").toByteArray())
        val total = f.length()
        val (desde, hasta) = tramo(rango, total)
        val largo = hasta - desde + 1
        if (desde < 0 || largo <= 0) {
            salida.write(
                ("HTTP/1.1 416 Rango no válido\r\nContent-Range: bytes */$total\r\nConnection: close\r\n\r\n").toByteArray()
            )
            return
        }
        val cabeceras = buildString {
            append(if (rango == null) "HTTP/1.1 200 OK\r\n" else "HTTP/1.1 206 Partial Content\r\n")
            append("Content-Type: ${tipoAudio(t.path)}\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: $largo\r\n")
            if (rango != null) append("Content-Range: bytes $desde-$hasta/$total\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        salida.write(cabeceras.toByteArray())
        if (soloCabeceras) return
        f.inputStream().use { fin ->
            fin.skip(desde)
            val buf = ByteArray(64 * 1024)
            var quedan = largo
            while (quedan > 0) {
                val n = fin.read(buf, 0, minOf(buf.size.toLong(), quedan).toInt())
                if (n <= 0) break
                salida.write(buf, 0, n); quedan -= n
            }
        }
        salida.flush()
    }

    private fun portada(salida: OutputStream, id: Long?, soloCabeceras: Boolean) {
        val t = id?.let { porId[it] } ?: return responder(salida, 404, "text/plain", texto("noExiste").toByteArray())
        val jpg = portadas.getOrPut(t.id) { portadaDe(t) }
            ?: return responder(salida, 404, "text/plain", texto("sinPortada").toByteArray())
        responder(salida, 200, "image/jpeg", if (soloCabeceras) ByteArray(0) else jpg, jpg.size.toLong())
    }

    private fun portadaDe(t: Track): ByteArray? = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(t.path)
            val bytes = r.embeddedPicture ?: return null
            // Se reescala para que la página cargue rápido: la lista es larga.
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return bytes
            val lado = 160
            val chico = Bitmap.createScaledBitmap(bmp, lado, lado, true)
            java.io.ByteArrayOutputStream().use { out ->
                chico.compress(Bitmap.CompressFormat.JPEG, 82, out)
                out.toByteArray()
            }
        } finally { runCatching { r.release() } }
    }.getOrNull()

    private fun responder(salida: OutputStream, codigo: Int, tipo: String, cuerpo: ByteArray, largo: Long = -1, soloCabeceras: Boolean = false) {
        val motivo = when (codigo) { 200 -> "OK"; 206 -> "Partial Content"; 400 -> "Bad Request"; 404 -> "No encontrado"; 405 -> "Método no permitido"; else -> "Error" }
        val tam = if (largo >= 0) largo else cuerpo.size.toLong()
        val cab = "HTTP/1.1 $codigo $motivo\r\nContent-Type: $tipo\r\nContent-Length: $tam\r\nConnection: close\r\n\r\n"
        salida.write(cab.toByteArray())
        if (!soloCabeceras && cuerpo.isNotEmpty()) salida.write(cuerpo)
        salida.flush()
    }

    private fun leerLinea(entrada: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = entrada.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length > 4096) return sb.toString()
            sb.append(b.toChar())
        }
    }

    // ---------------------------------------------------------------- página

    /** Página de la biblioteca. Se arma a mano: sin internet, sin librerías y sin nada externo. */
    fun pagina(): String {
        val filas = pistas.sortedWith(compareBy({ it.title.lowercase() })).joinToString("\n") { t ->
            """
            <li data-busca="${esc("${t.title} ${t.artist} ${t.album}".lowercase())}">
              <img src="/c/${t.id}" alt="" loading="lazy" onerror="this.style.visibility='hidden'">
              <button onclick="poner(${t.id}, this)" data-t="${esc(t.title)}" data-a="${esc(t.artist)}">
                <b>${esc(t.title)}</b><span>${esc(t.artist)}${if (t.album.isNotBlank()) " · ${esc(t.album)}" else ""}</span>
              </button>
              <em>${dur(t.durationMs)}</em>
            </li>
            """
        }
        return """<!DOCTYPE html>
<html lang="$idioma"><head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>${texto("titulo")}</title>
<style>
:root{color-scheme:dark}
*{box-sizing:border-box}
body{margin:0;font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;background:#0b0b0f;color:#f2f2f7}
header{position:sticky;top:0;padding:14px 16px 10px;background:linear-gradient(#0b0b0f,#0b0b0fee);backdrop-filter:blur(10px);z-index:2}
h1{margin:0 0 10px;font-size:17px;font-weight:600;letter-spacing:.2px}
input{width:100%;padding:11px 14px;border-radius:14px;border:1px solid #2a2a33;background:#15151c;color:#fff;font-size:15px;outline:none}
input:focus{border-color:#5a5aff}
ul{list-style:none;margin:0;padding:0 10px 120px}
li{display:flex;align-items:center;gap:12px;padding:8px 6px;border-radius:14px}
li:hover{background:#15151c}
img{width:46px;height:46px;border-radius:10px;object-fit:cover;background:#1d1d26;flex:0 0 auto}
li button{flex:1;min-width:0;display:flex;flex-direction:column;gap:2px;text-align:left;background:none;border:0;color:inherit;font:inherit;padding:0;cursor:pointer}
li b{font-weight:600;font-size:15px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
li span{color:#a0a0ad;font-size:13px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
li em{color:#7a7a88;font-size:12px;font-style:normal;flex:0 0 auto}
#barra{position:fixed;left:0;right:0;bottom:0;padding:10px 14px 16px;background:#15151ce8;backdrop-filter:blur(14px);border-top:1px solid #23232c}
#ahora{font-size:13px;color:#c9c9d4;margin-bottom:6px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
audio{width:100%}
</style></head><body>
<header><h1>${texto("titulo")}</h1><input id="q" placeholder="${texto("buscar")}" oninput="filtrar()"></header>
<ul id="lista">$filas</ul>
<div id="barra"><div id="ahora">${texto("nada")}</div><audio id="reproductor" controls preload="none"></audio></div>
<script>
var r=document.getElementById('reproductor');
function poner(id,b){r.src='/a/'+id;r.play();document.getElementById('ahora').textContent=b.dataset.t+' · '+b.dataset.a;
 document.querySelectorAll('li').forEach(function(l){l.style.background=''});b.closest('li').style.background='#1c1c26';}
function filtrar(){var q=document.getElementById('q').value.toLowerCase();
 document.querySelectorAll('#lista li').forEach(function(l){l.style.display=l.dataset.busca.indexOf(q)<0?'none':'flex';});}
</script></body></html>"""
    }

    private fun texto(clave: String): String {
        val es = idioma != "en"
        return when (clave) {
            "titulo" -> if (es) "Tu música en RMusic" else "Your music in RMusic"
            "buscar" -> if (es) "Buscar canción, artista o álbum" else "Search song, artist or album"
            "nada" -> if (es) "Elige una canción para empezar" else "Pick a song to start"
            "noExiste" -> if (es) "Esa canción no está en la biblioteca" else "That song is not in the library"
            "sinPortada" -> if (es) "Sin portada" else "No artwork"
            else -> clave
        }
    }
}

// ---------------------------------------------------------------- utilidades puras (con pruebas)

/** Tipo de contenido según la extensión del archivo. */
fun tipoAudio(ruta: String): String = when (ruta.substringAfterLast('.', "").lowercase()) {
    "mp3" -> "audio/mpeg"
    "m4a", "aac", "mp4" -> "audio/mp4"
    "flac" -> "audio/flac"
    "wav", "wave" -> "audio/wav"
    "ogg", "oga", "opus" -> "audio/ogg"
    "wma" -> "audio/x-ms-wma"
    "ape" -> "audio/x-ape"
    "aiff", "aif" -> "audio/aiff"
    else -> "application/octet-stream"
}

/**
 * Interpreta el encabezado Range de la petición. Devuelve el tramo pedido en bytes, ya recortado al
 * tamaño del archivo. Sin Range devuelve el archivo completo.
 */
fun tramo(cabecera: String?, total: Long): Pair<Long, Long> {
    if (cabecera == null || !cabecera.startsWith("bytes=", true)) return 0L to (total - 1).coerceAtLeast(-1L)
    val parte = cabecera.substringAfter('=').substringBefore(',').trim()
    val desdeTxt = parte.substringBefore('-').trim()
    val hastaTxt = parte.substringAfter('-', "").trim()
    // "bytes=-500": los últimos 500 bytes
    if (desdeTxt.isEmpty()) {
        val n = hastaTxt.toLongOrNull() ?: return 0L to (total - 1).coerceAtLeast(-1L)
        val desde = (total - n).coerceAtLeast(0L)
        return desde to (total - 1)
    }
    val desde = desdeTxt.toLongOrNull() ?: return 0L to (total - 1).coerceAtLeast(-1L)
    if (desde >= total) return desde to (desde - 1)          // fuera de rango: 416
    val hasta = hastaTxt.toLongOrNull()?.coerceAtMost(total - 1) ?: (total - 1)
    return desde to hasta
}

/** Escapa el texto para que un título con <, >, & o comillas no rompa la página. */
fun esc(s: String): String = s
    .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    .replace("\"", "&quot;").replace("'", "&#39;")

/** Duración legible: 3:07. */
fun dur(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}
