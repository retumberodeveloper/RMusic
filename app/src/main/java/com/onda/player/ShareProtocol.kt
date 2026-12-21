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

import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/*
 * RMusic Share: pasar canciones de un RMusic a otro por la red local (misma Wi-Fi), sin internet.
 *
 * El que envía elige canciones y abre una sesión con un CÓDIGO de 6 caracteres. El que recibe escribe el código, la app
 * lo busca por la red (multidifusión UDP) y descarga lo elegido. El código es el secreto: sin él el servidor no entrega
 * nada, y solo se comparte lo que se eligió, nunca toda la biblioteca.
 *
 * Este archivo es el núcleo del protocolo y NO depende de Android: se prueba con sockets de verdad.
 */

/** Una canción ofrecida: lo mínimo para mostrarla y descargarla. */
data class OfertaShare(
    val id: Int,
    val titulo: String,
    val artista: String,
    val album: String,
    val duracionMs: Long,
    val bytes: Long,
    val extension: String,
    val tieneLetra: Boolean = false,
    val tienePortada: Boolean = false,
)

/** Dónde está el archivo de cada canción ofrecida (solo el servidor lo conoce). */
class FuenteShare(
    val oferta: OfertaShare,
    val archivo: File,
    val letra: File? = null,
    val portada: ByteArray? = null,
)

/** Código de sesión: 6 caracteres sin los que se confunden (0/O, 1/I/L). */
object CodigoShare {
    private const val ALFABETO = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    private val azar = SecureRandom()

    fun nuevo(): String = buildString { repeat(6) { append(ALFABETO[azar.nextInt(ALFABETO.length)]) } }

    /**
     * Normaliza lo que escribe la gente: mayúsculas, sin espacios ni guiones. Como el alfabeto no tiene 0, 1, O, I ni L,
     * esos se leen por lo que casi seguro quisieron decir: 0→O no existe, así que 0 y O valen «Q»? No: se descartan por
     * ambiguos y el código sale inválido, que es mejor que adivinar y conectar con otra sesión.
     */
    fun normalizar(crudo: String): String = crudo.uppercase().filter { it.isLetterOrDigit() }.take(6)

    fun valido(c: String): Boolean = c.length == 6 && c.all { it in ALFABETO }

    /** Huella corta del código para anunciar en la red SIN revelar el código. */
    fun huella(codigo: String): String {
        val h = MessageDigest.getInstance("SHA-256").digest(("rmusic-share:" + codigo).toByteArray())
        return h.take(6).joinToString("") { "%02x".format(it) }
    }

    /** Clave de acceso derivada del código: es lo que viaja en cada petición. */
    fun clave(codigo: String): String {
        val h = MessageDigest.getInstance("SHA-256").digest(("rmusic-acceso:" + codigo).toByteArray())
        return h.take(12).joinToString("") { "%02x".format(it) }
    }
}

/** Servidor HTTP mínimo que ofrece SOLO las canciones elegidas, protegido por la clave del código. */
class ServidorShare(
    private val codigo: String,
    private val fuentes: List<FuenteShare>,
    private val nombreEquipo: String,
    private val puertoPedido: Int = 0,
) {
    private var socket: ServerSocket? = null
    private val obreros = Executors.newFixedThreadPool(6)
    private val porId = fuentes.associateBy { it.oferta.id }
    private val clave = CodigoShare.clave(codigo)
    private val abierto = AtomicBoolean(false)

    /** Bytes ya entregados por canción: la pantalla del que envía muestra el avance. */
    val entregado = ConcurrentHashMap<Int, AtomicLong>()
    val intentosFallidos = AtomicLong(0)

    val puerto: Int get() = socket?.localPort ?: -1
    val equiposConectados = ConcurrentHashMap<String, Long>()

    fun abrir(): Int {
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(puertoPedido))
        socket = s; abierto.set(true)
        val t = Thread {
            while (abierto.get() && !s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                obreros.execute { runCatching { atender(c) } }
            }
        }
        t.isDaemon = true; t.name = "RMusic-share"; t.start()
        return s.localPort
    }

    fun cerrar() {
        abierto.set(false)
        runCatching { socket?.close() }
        socket = null
        obreros.shutdownNow()
    }

    private fun atender(c: Socket) {
        c.use { sock ->
            sock.soTimeout = 15_000
            val entrada = BufferedInputStream(sock.getInputStream())
            val salida = sock.getOutputStream()
            val linea = leerLinea(entrada) ?: return
            val partes = linea.split(" ")
            if (partes.size < 2) return responder(salida, 400, "text/plain", "peticion invalida".toByteArray())
            val cabeceras = HashMap<String, String>()
            while (true) {
                val l = leerLinea(entrada) ?: break
                if (l.isEmpty()) break
                val i = l.indexOf(':'); if (i > 0) cabeceras[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
            }
            val metodo = partes[0]
            val url = partes[1]
            val ruta = url.substringBefore('?')
            val q = url.substringAfter('?', "").split('&').filter { it.contains('=') }
                .associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }

            // Todo exige la clave derivada del código. Sin ella no se entrega ni la lista.
            if (!comparacionConstante(q["k"].orEmpty(), clave)) {
                intentosFallidos.incrementAndGet()
                return responder(salida, 403, "text/plain", "codigo incorrecto".toByteArray())
            }
            q["q"]?.takeIf { it.isNotBlank() }?.let { equiposConectados[it.take(40)] = System.currentTimeMillis() }
            val soloCabeceras = metodo == "HEAD"

            when {
                ruta == "/share/lista" -> responder(salida, 200, "application/json; charset=utf-8", listaJson().toByteArray(), soloCabeceras = soloCabeceras)
                ruta.startsWith("/share/audio/") -> entregar(salida, porId[ruta.substringAfterLast('/').toIntOrNull()], cabeceras["range"], soloCabeceras)
                ruta.startsWith("/share/letra/") -> {
                    val f = porId[ruta.substringAfterLast('/').toIntOrNull()]?.letra
                    if (f != null && f.exists()) responder(salida, 200, "text/plain; charset=utf-8", f.readBytes(), soloCabeceras = soloCabeceras)
                    else responder(salida, 404, "text/plain", "sin letra".toByteArray())
                }
                ruta.startsWith("/share/portada/") -> {
                    val b = porId[ruta.substringAfterLast('/').toIntOrNull()]?.portada
                    if (b != null) responder(salida, 200, "image/jpeg", b, soloCabeceras = soloCabeceras)
                    else responder(salida, 404, "text/plain", "sin portada".toByteArray())
                }
                else -> responder(salida, 404, "text/plain", "no existe".toByteArray())
            }
        }
    }

    private fun entregar(salida: OutputStream, f: FuenteShare?, rango: String?, soloCabeceras: Boolean) {
        if (f == null || !f.archivo.exists()) return responder(salida, 404, "text/plain", "no existe".toByteArray())
        val total = f.archivo.length()
        val (desde, hasta) = tramoShare(rango, total)
        if (desde > hasta || desde >= total) return responder(salida, 416, "text/plain", "rango no valido".toByteArray())
        val largo = hasta - desde + 1
        val parcial = rango != null
        val cab = StringBuilder()
        cab.append(if (parcial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
        cab.append("Content-Type: application/octet-stream\r\n")
        cab.append("Accept-Ranges: bytes\r\n")
        cab.append("Content-Length: $largo\r\n")
        if (parcial) cab.append("Content-Range: bytes $desde-$hasta/$total\r\n")
        cab.append("Connection: close\r\n\r\n")
        salida.write(cab.toString().toByteArray()); salida.flush()
        if (soloCabeceras) return
        val contador = entregado.getOrPut(f.oferta.id) { AtomicLong(0) }
        f.archivo.inputStream().use { ins ->
            ins.skip(desde)
            val buf = ByteArray(64 * 1024)
            var falta = largo
            while (falta > 0) {
                val n = ins.read(buf, 0, minOf(buf.size.toLong(), falta).toInt())
                if (n <= 0) break
                salida.write(buf, 0, n); falta -= n
                contador.addAndGet(n.toLong())
            }
            salida.flush()
        }
    }

    private fun listaJson(): String = buildString {
        append("{\"equipo\":\"").append(jsonEscShare(nombreEquipo)).append("\",\"canciones\":[")
        fuentes.forEachIndexed { i, f ->
            val o = f.oferta
            if (i > 0) append(',')
            append("{\"id\":").append(o.id)
            append(",\"titulo\":\"").append(jsonEscShare(o.titulo)).append('"')
            append(",\"artista\":\"").append(jsonEscShare(o.artista)).append('"')
            append(",\"album\":\"").append(jsonEscShare(o.album)).append('"')
            append(",\"duracionMs\":").append(o.duracionMs)
            append(",\"bytes\":").append(o.bytes)
            append(",\"ext\":\"").append(jsonEscShare(o.extension)).append('"')
            append(",\"letra\":").append(o.tieneLetra)
            append(",\"portada\":").append(o.tienePortada).append('}')
        }
        append("]}")
    }

    private fun responder(salida: OutputStream, codigo: Int, tipo: String, cuerpo: ByteArray, soloCabeceras: Boolean = false) {
        val estado = when (codigo) { 200 -> "OK"; 400 -> "Bad Request"; 403 -> "Forbidden"; 404 -> "Not Found"; 416 -> "Range Not Satisfiable"; else -> "OK" }
        salida.write("HTTP/1.1 $codigo $estado\r\nContent-Type: $tipo\r\nContent-Length: ${cuerpo.size}\r\nConnection: close\r\n\r\n".toByteArray())
        if (!soloCabeceras) salida.write(cuerpo)
        salida.flush()
    }

    private fun leerLinea(e: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = e.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length > 8192) return null
            sb.append(b.toChar())
        }
    }
}

/** Compara dos cadenas sin que el tiempo delate cuántos caracteres coinciden. */
internal fun comparacionConstante(a: String, b: String): Boolean {
    var r = a.length xor b.length
    val n = minOf(a.length, b.length)
    for (i in 0 until n) r = r or (a[i].code xor b[i].code)
    return r == 0
}

/** Rango HTTP «bytes=a-b». Devuelve (desde, hasta) inclusivos; sin cabecera, todo el archivo. */
internal fun tramoShare(cabecera: String?, total: Long): Pair<Long, Long> {
    if (total <= 0L) return 0L to -1L
    if (cabecera == null || !cabecera.startsWith("bytes=")) return 0L to total - 1
    val r = cabecera.removePrefix("bytes=").substringBefore(',').trim()
    val a = r.substringBefore('-').trim()
    val b = r.substringAfter('-', "").trim()
    return when {
        a.isEmpty() && b.isNotEmpty() -> { val n = b.toLongOrNull() ?: return 0L to total - 1; maxOf(0L, total - n) to total - 1 }
        a.isNotEmpty() -> { val d = a.toLongOrNull() ?: return 0L to total - 1; d to (b.toLongOrNull()?.coerceAtMost(total - 1) ?: (total - 1)) }
        else -> 0L to total - 1
    }
}

internal fun jsonEscShare(s: String): String = buildString {
    for (ch in s) when (ch) {
        '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
        else -> if (ch < ' ') append("\\u%04x".format(ch.code)) else append(ch)
    }
}

// ------------------------------------------------------------------------------------------------ descubrimiento

/**
 * Anuncio por la red local: el que envía repite cada segundo «hay una sesión con esta huella en este puerto». La huella
 * es un hash del código, así que alguien que escuche la red NO puede sacar el código de ella.
 */
object DescubrimientoShare {
    const val PUERTO_UDP = 45871
    private const val MARCA = "RMUSIC-SHARE1"

    fun anuncio(huella: String, puertoHttp: Int, equipo: String): ByteArray =
        "$MARCA|$huella|$puertoHttp|${equipo.replace('|', ' ').take(40)}".toByteArray()

    data class Hallazgo(val ip: String, val puerto: Int, val equipo: String)

    fun leer(datos: ByteArray, largo: Int, origen: String, huellaBuscada: String): Hallazgo? {
        val partes = String(datos, 0, largo).split('|')
        if (partes.size < 4 || partes[0] != MARCA || partes[1] != huellaBuscada) return null
        val p = partes[2].toIntOrNull() ?: return null
        if (p !in 1..65535) return null
        return Hallazgo(origen, p, partes[3])
    }

    /** Emite el anuncio hasta que [seguir] devuelva false. Pensado para un hilo propio. */
    fun emitir(huella: String, puertoHttp: Int, equipo: String, destino: InetAddress, puertoUdp: Int = PUERTO_UDP, seguir: () -> Boolean) {
        DatagramSocket().use { s ->
            s.broadcast = true
            val d = anuncio(huella, puertoHttp, equipo)
            while (seguir()) {
                runCatching { s.send(DatagramPacket(d, d.size, destino, puertoUdp)) }
                try { Thread.sleep(1_000) } catch (_: InterruptedException) { return }
            }
        }
    }

    /** Escucha hasta [esperaMs] por un anuncio con la huella buscada. null si no apareció. */
    fun buscar(huella: String, esperaMs: Long, puertoUdp: Int = PUERTO_UDP): Hallazgo? {
        val fin = System.currentTimeMillis() + esperaMs
        DatagramSocket(null).use { s ->
            s.reuseAddress = true
            s.bind(InetSocketAddress(puertoUdp))
            val buf = ByteArray(512)
            while (System.currentTimeMillis() < fin) {
                s.soTimeout = (fin - System.currentTimeMillis()).coerceIn(50L, 1_000L).toInt()
                val p = DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (_: SocketTimeoutException) { continue }
                leer(buf, p.length, p.address.hostAddress ?: continue, huella)?.let { return it }
            }
        }
        return null
    }
}

// ------------------------------------------------------------------------------------------------ cliente

/** Lo que baja el que recibe: habla con el servidor del que envía. */
class ClienteShare(private val ip: String, private val puerto: Int, private val codigo: String, private val equipo: String = "RMusic") {
    private val clave = CodigoShare.clave(codigo)

    class CodigoIncorrecto : Exception("El código no es el de esa sesión")

    private fun abrirConexion(ruta: String, rango: String? = null): Pair<Socket, BufferedInputStream> {
        val s = Socket()
        s.connect(InetSocketAddress(ip, puerto), 5_000)
        s.soTimeout = 20_000
        val q = "k=$clave&q=" + java.net.URLEncoder.encode(equipo, "UTF-8")
        val peticion = StringBuilder("GET $ruta?$q HTTP/1.1\r\nHost: $ip\r\nConnection: close\r\n")
        if (rango != null) peticion.append("Range: $rango\r\n")
        peticion.append("\r\n")
        s.getOutputStream().write(peticion.toString().toByteArray()); s.getOutputStream().flush()
        return s to BufferedInputStream(s.getInputStream())
    }

    private data class Cabecera(val codigo: Int, val largo: Long)

    private fun leerCabecera(e: InputStream): Cabecera {
        fun linea(): String? {
            val sb = StringBuilder()
            while (true) { val b = e.read(); if (b < 0) return if (sb.isEmpty()) null else sb.toString(); if (b == '\n'.code) return sb.toString().trimEnd('\r'); sb.append(b.toChar()) }
        }
        val estado = linea() ?: throw java.io.IOException("sin respuesta")
        val codigo = estado.split(' ').getOrNull(1)?.toIntOrNull() ?: throw java.io.IOException("respuesta rara: $estado")
        var largo = -1L
        while (true) { val l = linea() ?: break; if (l.isEmpty()) break; if (l.lowercase().startsWith("content-length:")) largo = l.substringAfter(':').trim().toLongOrNull() ?: -1L }
        return Cabecera(codigo, largo)
    }

    /** La lista de lo que ofrece el otro equipo. */
    fun lista(): Pair<String, List<OfertaShare>> {
        val (s, e) = abrirConexion("/share/lista")
        s.use {
            val cab = leerCabecera(e)
            if (cab.codigo == 403) throw CodigoIncorrecto()
            if (cab.codigo != 200) throw java.io.IOException("el otro equipo respondió ${cab.codigo}")
            val cuerpo = String(e.readBytes(), Charsets.UTF_8)
            return parsearLista(cuerpo)
        }
    }

    /**
     * Baja una canción a [destino] reanudando si el archivo ya tiene una parte (por si se cayó la Wi-Fi a medias).
     * [progreso] recibe (bytes bajados, bytes totales). Devuelve los bytes del archivo final.
     */
    fun descargar(o: OfertaShare, destino: File, cancelado: () -> Boolean = { false }, progreso: (Long, Long) -> Unit = { _, _ -> }): Long {
        val ya = if (destino.exists() && destino.length() < o.bytes) destino.length() else 0L
        if (destino.exists() && destino.length() == o.bytes) { progreso(o.bytes, o.bytes); return o.bytes }
        val (s, e) = abrirConexion("/share/audio/${o.id}", if (ya > 0) "bytes=$ya-" else null)
        s.use {
            val cab = leerCabecera(e)
            if (cab.codigo == 403) throw CodigoIncorrecto()
            if (cab.codigo != 200 && cab.codigo != 206) throw java.io.IOException("el otro equipo respondió ${cab.codigo}")
            val empezarDeCero = cab.codigo == 200
            destino.parentFile?.mkdirs()
            java.io.FileOutputStream(destino, !empezarDeCero && ya > 0).use { out ->
                var bajado = if (empezarDeCero) 0L else ya
                val buf = ByteArray(64 * 1024)
                while (true) {
                    if (cancelado()) throw java.io.InterruptedIOException("cancelado")
                    val n = e.read(buf); if (n < 0) break
                    out.write(buf, 0, n); bajado += n
                    progreso(bajado, o.bytes)
                }
            }
        }
        if (destino.length() != o.bytes) throw java.io.IOException("el archivo llegó incompleto (${destino.length()} de ${o.bytes} bytes)")
        return destino.length()
    }

    fun letra(o: OfertaShare): String? = runCatching {
        val (s, e) = abrirConexion("/share/letra/${o.id}")
        s.use { val c = leerCabecera(e); if (c.codigo == 200) String(e.readBytes(), Charsets.UTF_8) else null }
    }.getOrNull()

    fun portada(o: OfertaShare): ByteArray? = runCatching {
        val (s, e) = abrirConexion("/share/portada/${o.id}")
        s.use { val c = leerCabecera(e); if (c.codigo == 200) e.readBytes() else null }
    }.getOrNull()

    companion object {
        /**
         * Lector propio de la lista. La respuesta es plana y la genera este mismo código, así que basta un lector
         * pequeño; además se puede probar en la JVM, donde org.json de Android es un molde vacío.
         */
        fun parsearLista(json: String): Pair<String, List<OfertaShare>> {
            val lector = LectorJsonShare(json)
            @Suppress("UNCHECKED_CAST")
            val raiz = lector.leer() as? Map<String, Any?> ?: throw java.io.IOException("lista ilegible")
            val equipo = raiz["equipo"] as? String ?: "RMusic"
            val arr = raiz["canciones"] as? List<*> ?: throw java.io.IOException("la lista no trae canciones")
            val lista = arr.mapNotNull { it as? Map<*, *> }.map { c ->
                fun num(k: String) = (c[k] as? Number)?.toLong() ?: 0L
                OfertaShare(
                    id = num("id").toInt(), titulo = c["titulo"] as? String ?: "", artista = c["artista"] as? String ?: "",
                    album = c["album"] as? String ?: "", duracionMs = num("duracionMs"), bytes = num("bytes"),
                    extension = (c["ext"] as? String)?.ifBlank { null } ?: "mp3",
                    tieneLetra = c["letra"] == true, tienePortada = c["portada"] == true,
                )
            }
            return equipo to lista
        }
    }
}

/** Lector de JSON mínimo (objetos, listas, textos, números, booleanos y null). Sin dependencias. */
internal class LectorJsonShare(private val t: String) {
    private var i = 0
    fun leer(): Any? { val v = valor(); espacios(); return v }
    private fun espacios() { while (i < t.length && t[i].isWhitespace()) i++ }
    private fun valor(): Any? {
        espacios()
        if (i >= t.length) throw java.io.IOException("json cortado")
        return when (t[i]) {
            '{' -> objeto(); '[' -> lista(); '"' -> texto()
            't' -> { i += 4; true }; 'f' -> { i += 5; false }; 'n' -> { i += 4; null }
            else -> numero()
        }
    }
    private fun objeto(): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>(); i++; espacios()
        if (t[i] == '}') { i++; return m }
        while (true) {
            espacios(); val k = texto(); espacios()
            if (t[i++] != ':') throw java.io.IOException("json mal formado")
            m[k] = valor(); espacios()
            when (t[i++]) { ',' -> continue; '}' -> return m; else -> throw java.io.IOException("json mal formado") }
        }
    }
    private fun lista(): List<Any?> {
        val l = ArrayList<Any?>(); i++; espacios()
        if (t[i] == ']') { i++; return l }
        while (true) {
            l += valor(); espacios()
            when (t[i++]) { ',' -> continue; ']' -> return l; else -> throw java.io.IOException("json mal formado") }
        }
    }
    private fun texto(): String {
        if (t[i] != '"') throw java.io.IOException("json mal formado")
        i++; val sb = StringBuilder()
        while (true) {
            val c = t[i++]
            when (c) {
                '"' -> return sb.toString()
                '\\' -> when (val e = t[i++]) {
                    'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t'); 'b' -> sb.append('\b'); 'f' -> sb.append('\u000c')
                    'u' -> { sb.append(t.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                    else -> sb.append(e)
                }
                else -> sb.append(c)
            }
        }
    }
    private fun numero(): Number {
        val ini = i
        while (i < t.length && (t[i].isDigit() || t[i] in "+-.eE")) i++
        val s = t.substring(ini, i)
        return s.toLongOrNull() ?: s.toDoubleOrNull() ?: throw java.io.IOException("número ilegible: $s")
    }
}

/** Nombre de archivo seguro y legible: «Artista - Título.ext», sin caracteres que el sistema de archivos rechace. */
fun nombreArchivoShare(o: OfertaShare): String {
    val base = (o.artista.trim().ifBlank { "Desconocido" } + " - " + o.titulo.trim().ifBlank { "Sin título" })
        .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").replace(Regex("\\.{2,}"), ".").replace(Regex("\\s+"), " ").trim().trim('.')
        .take(100).ifBlank { "cancion" }
    val ext = o.extension.lowercase().filter { it.isLetterOrDigit() }.take(5).ifBlank { "mp3" }
    return "$base.$ext"
}
