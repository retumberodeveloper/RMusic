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

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import java.io.File
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean

/** Estado de RMusic Share que ve la pantalla. Vive fuera del servicio para que la pantalla se pueda abrir y cerrar. */
object ShareState {
    enum class Modo { NADA, ENVIANDO, BUSCANDO, RECIBIENDO, TERMINADO }

    var modo by mutableStateOf(Modo.NADA)
    var codigo by mutableStateOf("")
    var mensaje by mutableStateOf("")
    var error by mutableStateOf<String?>(null)

    // --- el que envía
    var enviando = mutableStateListOf<OfertaShare>()
    var equiposConectados by mutableStateOf(0)
    var bytesEntregados by mutableStateOf(0L)
    var bytesTotales by mutableStateOf(0L)

    // --- el que recibe
    var equipoOrigen by mutableStateOf("")
    var ofrecidas = mutableStateListOf<OfertaShare>()
    var elegidas = mutableStateListOf<Int>()
    var progresoCancion = mutableStateListOf<Float>()      // 0..1 por canción de [ofrecidas]
    var hechas by mutableStateOf(0)
    var fallidas by mutableStateOf(0)
    var guardadas = mutableStateListOf<String>()

    fun reiniciar() {
        modo = Modo.NADA; codigo = ""; mensaje = ""; error = null
        enviando.clear(); equiposConectados = 0; bytesEntregados = 0; bytesTotales = 0
        equipoOrigen = ""; ofrecidas.clear(); elegidas.clear(); progresoCancion.clear(); hechas = 0; fallidas = 0; guardadas.clear()
    }
}

/**
 * Mantiene viva la sesión de RMusic Share (enviar o recibir) con la pantalla apagada. Es un servicio en primer plano con
 * notificación y un bloqueo de Wi-Fi: sin él Android duerme la red y la transferencia se corta.
 */
class ShareService : Service() {
    @Volatile private var servidor: ServidorShare? = null
    private val vivo = AtomicBoolean(false)
    @Volatile private var cancelado = false
    private var hilo: Thread? = null
    private var wifi: WifiManager.WifiLock? = null
    private var difusion: WifiManager.MulticastLock? = null
    private var cpu: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { terminar(); return START_NOT_STICKY }
            ACTION_SEND -> {
                val ids = intent.getLongArrayExtra(K_IDS) ?: LongArray(0)
                val pistas = ShareHost.pistasPendientes.filter { it.id in ids }
                if (pistas.isEmpty()) { stopSelf(); return START_NOT_STICKY }
                entrarEnPrimerPlano("Compartiendo ${pistas.size} canciones", "Esperando al otro equipo…")
                bloquear()
                empezarEnvio(pistas)
            }
            ACTION_RECEIVE -> {
                val codigo = intent.getStringExtra(K_CODIGO).orEmpty()
                entrarEnPrimerPlano("RMusic Share", "Buscando el equipo…")
                bloquear()
                empezarRecepcion(codigo)
            }
            else -> { stopSelf(); return START_NOT_STICKY }
        }
        return START_NOT_STICKY
    }

    // ---------------------------------------------------------------- enviar

    private fun empezarEnvio(pistas: List<Track>) {
        terminarTrabajo()
        cancelado = false; vivo.set(true)
        ShareState.reiniciar()
        ShareState.modo = ShareState.Modo.ENVIANDO
        val codigo = CodigoShare.nuevo()
        ShareState.codigo = codigo
        hilo = Thread {
            try {
                val ctx = applicationContext
                val fuentes = pistas.mapIndexedNotNull { i, t -> fuenteDe(ctx, i + 1, t) }
                if (fuentes.isEmpty()) { ShareState.error = "No se pudo leer ninguna de las canciones elegidas."; ShareState.modo = ShareState.Modo.TERMINADO; return@Thread }
                val s = ServidorShare(codigo, fuentes, nombreDelEquipo())
                val puerto = s.abrir(); servidor = s
                ShareState.enviando.clear(); ShareState.enviando.addAll(fuentes.map { it.oferta })
                ShareState.bytesTotales = fuentes.sumOf { it.oferta.bytes }
                ShareState.mensaje = "Dile al otro equipo que abra RMusic › RMusic Share › Recibir y escriba este código."
                avisar("Compartiendo ${fuentes.size} canciones · código $codigo", "Esperando al otro equipo…")

                val huella = CodigoShare.huella(codigo)
                val destinos = direccionesDeDifusion()
                val anunciador = Thread {
                    java.net.DatagramSocket().use { u ->
                        u.broadcast = true
                        val d = DescubrimientoShare.anuncio(huella, puerto, nombreDelEquipo())
                        while (vivo.get() && !cancelado) {
                            destinos.forEach { dst -> runCatching { u.send(java.net.DatagramPacket(d, d.size, dst, DescubrimientoShare.PUERTO_UDP)) } }
                            try { Thread.sleep(1_000) } catch (_: InterruptedException) { return@Thread }
                        }
                    }
                }.also { it.isDaemon = true; it.name = "RMusic-share-anuncio"; it.start() }

                var ultimoAviso = 0L
                while (vivo.get() && !cancelado) {
                    ShareState.equiposConectados = s.equiposConectados.count { System.currentTimeMillis() - it.value < 60_000L }
                    ShareState.bytesEntregados = s.entregado.values.sumOf { it.get() }
                    val ahora = System.currentTimeMillis()
                    if (ahora - ultimoAviso > 1_500) {
                        ultimoAviso = ahora
                        val pct = if (ShareState.bytesTotales > 0) (ShareState.bytesEntregados * 100 / ShareState.bytesTotales).toInt() else 0
                        avisar("Compartiendo · código $codigo", if (ShareState.equiposConectados == 0) "Esperando al otro equipo…" else "${ShareState.equiposConectados} equipo(s) · $pct %")
                    }
                    try { Thread.sleep(400) } catch (_: InterruptedException) { break }
                }
                anunciador.interrupt()
            } catch (e: Exception) {
                AppLog.e("Share", "falló el envío", e)
                ShareState.error = e.message ?: "No se pudo abrir la sesión."
            } finally {
                servidor?.cerrar(); servidor = null
                if (ShareState.modo == ShareState.Modo.ENVIANDO) ShareState.modo = ShareState.Modo.TERMINADO
                soltar(); stopSelf()
            }
        }.also { it.name = "RMusic-share-envio"; it.start() }
    }

    /** Prepara una canción para ofrecerla: lee su archivo, su letra de al lado y su portada. */
    private fun fuenteDe(ctx: Context, n: Int, t: Track): FuenteShare? {
        val archivo = File(t.path).takeIf { it.exists() && it.canRead() } ?: copiaLegible(ctx, t) ?: return null
        val letra = File(t.path.substringBeforeLast('.') + ".lrc").takeIf { it.exists() && it.canRead() }
        val portada = portadaPara(t)
        val ext = t.path.substringAfterLast('.', "mp3").ifBlank { "mp3" }
        return FuenteShare(
            OfertaShare(n, t.title, t.artist, t.album, t.durationMs, archivo.length(), ext, tieneLetra = letra != null, tienePortada = portada != null),
            archivo, letra, portada,
        )
    }

    /** Si Android no deja leer la ruta directa, se copia a la caché para poder servirla con saltos (Range). */
    private fun copiaLegible(ctx: Context, t: Track): File? = runCatching {
        val dst = File(ctx.cacheDir, "share-envio").apply { mkdirs() }.let { File(it, "${t.id}.${t.path.substringAfterLast('.', "mp3")}") }
        if (!dst.exists() || dst.length() == 0L) ctx.contentResolver.openInputStream(t.uri)?.use { i -> dst.outputStream().use { o -> i.copyTo(o, 128 * 1024) } }
        dst.takeIf { it.length() > 0 }
    }.getOrNull()

    private fun portadaPara(t: Track): ByteArray? = runCatching {
        val r = MediaMetadataRetriever()
        try { r.setDataSource(t.path); r.embeddedPicture } finally { runCatching { r.release() } }
    }.getOrNull()

    // ---------------------------------------------------------------- recibir

    private fun empezarRecepcion(codigoCrudo: String) {
        terminarTrabajo()
        cancelado = false; vivo.set(true)
        ShareState.reiniciar()
        ShareState.modo = ShareState.Modo.BUSCANDO
        val codigo = CodigoShare.normalizar(codigoCrudo)
        ShareState.codigo = codigo
        hilo = Thread {
            try {
                if (!CodigoShare.valido(codigo)) { ShareState.error = "El código tiene que ser de 6 letras y números."; ShareState.modo = ShareState.Modo.NADA; return@Thread }
                ShareState.mensaje = "Buscando el equipo en tu red Wi-Fi…"
                val hallazgo = DescubrimientoShare.buscar(CodigoShare.huella(codigo), 12_000)
                if (hallazgo == null || cancelado) {
                    if (!cancelado) ShareState.error = "No encontré ese código en tu red. Revisa que los dos equipos estén en la misma Wi-Fi y que el código sea el que muestra el otro."
                    ShareState.modo = ShareState.Modo.NADA; return@Thread
                }
                val cliente = ClienteShare(hallazgo.ip, hallazgo.puerto, codigo, nombreDelEquipo())
                val (equipo, lista) = try { cliente.lista() } catch (e: ClienteShare.CodigoIncorrecto) {
                    ShareState.error = "Ese código no coincide con la sesión."; ShareState.modo = ShareState.Modo.NADA; return@Thread
                }
                ShareState.equipoOrigen = equipo
                ShareState.ofrecidas.clear(); ShareState.ofrecidas.addAll(lista)
                ShareState.progresoCancion.clear(); lista.forEach { ShareState.progresoCancion.add(0f) }
                ShareState.elegidas.clear(); ShareState.elegidas.addAll(lista.map { it.id })
                ShareState.modo = ShareState.Modo.RECIBIENDO
                ShareState.mensaje = "$equipo te ofrece ${lista.size} canciones."
                avisar("RMusic Share", "$equipo ofrece ${lista.size} canciones")

                // Se espera a que el usuario elija qué bajar y pulse «Descargar».
                while (vivo.get() && !cancelado && !ShareHost.descargaPedida) { try { Thread.sleep(200) } catch (_: InterruptedException) { return@Thread } }
                if (cancelado || !vivo.get()) return@Thread
                ShareHost.descargaPedida = false

                val aBajar = lista.filter { it.id in ShareState.elegidas }
                val tmp = File(applicationContext.cacheDir, "share-recibo").apply { mkdirs() }
                aBajar.forEachIndexed { n, o ->
                    if (cancelado) return@forEachIndexed
                    val idx = lista.indexOf(o)
                    avisar("Recibiendo ${n + 1} de ${aBajar.size}", "${o.artista} - ${o.titulo}")
                    try {
                        val parcial = File(tmp, "${o.id}.part")
                        cliente.descargar(o, parcial, { cancelado }) { b, t -> if (t > 0) ShareState.progresoCancion[idx] = (b.toFloat() / t).coerceIn(0f, 1f) }
                        val letra = if (o.tieneLetra) cliente.letra(o) else null
                        val nombre = nombreArchivoShare(o)
                        val ok = guardarEnMusica(applicationContext, parcial, nombre, o)
                        if (ok != null) {
                            if (letra != null) guardarLetra(applicationContext, nombre, letra)
                            ShareState.guardadas.add(nombre); ShareState.hechas++
                            ShareState.progresoCancion[idx] = 1f
                        } else { ShareState.fallidas++ }
                        parcial.delete()
                    } catch (e: java.io.InterruptedIOException) { return@forEachIndexed
                    } catch (e: Exception) {
                        AppLog.e("Share", "falló ${o.titulo}", e); ShareState.fallidas++
                    }
                }
                ShareState.mensaje = if (ShareState.fallidas == 0) "Listo: ${ShareState.hechas} canciones en Música › RMusic Share."
                else "Terminó con ${ShareState.fallidas} fallo(s): ${ShareState.hechas} canciones guardadas."
            } catch (e: Exception) {
                AppLog.e("Share", "falló la recepción", e)
                ShareState.error = e.message ?: "Se cortó la conexión."
            } finally {
                if (ShareState.modo == ShareState.Modo.RECIBIENDO || ShareState.modo == ShareState.Modo.BUSCANDO) ShareState.modo = ShareState.Modo.TERMINADO
                soltar(); stopSelf()
            }
        }.also { it.name = "RMusic-share-recibo"; it.start() }
    }

    // ---------------------------------------------------------------- utilidades

    private fun nombreDelEquipo(): String = (Build.MODEL ?: "Android").take(30)

    /** Direcciones de difusión de cada red Wi-Fi/Ethernet activa, más la general: así llega aunque haya varias interfaces. */
    private fun direccionesDeDifusion(): List<InetAddress> = buildList {
        runCatching {
            java.net.NetworkInterface.getNetworkInterfaces().asSequence().filter { it.isUp && !it.isLoopback }
                .flatMap { it.interfaceAddresses.asSequence() }.mapNotNull { it.broadcast }.forEach { add(it) }
        }
        add(InetAddress.getByName("255.255.255.255"))
    }.distinct()

    private fun terminarTrabajo() { vivo.set(false); cancelado = true; hilo?.interrupt(); servidor?.cerrar(); servidor = null }

    private fun terminar() {
        ShareHost.descargaPedida = false
        terminarTrabajo()
        if (ShareState.modo != ShareState.Modo.TERMINADO) ShareState.modo = ShareState.Modo.NADA
        soltar(); stopSelf()
    }

    private fun bloquear() {
        runCatching {
            val w = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wifi = w.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "rmusic:share").apply { setReferenceCounted(false); acquire() }
            // Sin este bloqueo muchos teléfonos descartan los paquetes UDP de difusión y el receptor nunca vería el anuncio.
            difusion = w.createMulticastLock("rmusic:share-udp").apply { setReferenceCounted(false); acquire() }
        }
        runCatching {
            val p = getSystemService(Context.POWER_SERVICE) as PowerManager
            cpu = p.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rmusic:share").apply { setReferenceCounted(false); acquire(2 * 60 * 60 * 1000L) }
        }
    }

    private fun soltar() {
        runCatching { if (wifi?.isHeld == true) wifi?.release() }
        runCatching { if (difusion?.isHeld == true) difusion?.release() }
        runCatching { if (cpu?.isHeld == true) cpu?.release() }
        wifi = null; cpu = null; difusion = null
    }

    override fun onDestroy() { terminarTrabajo(); soltar(); super.onDestroy() }

    private fun entrarEnPrimerPlano(titulo: String, texto: String) {
        val n = notificacion(titulo, texto)
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTI_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(NOTI_ID, n)
    }

    private fun avisar(titulo: String, texto: String) {
        runCatching { (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTI_ID, notificacion(titulo, texto)) }
    }

    private fun notificacion(titulo: String, texto: String): Notification {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CANAL) == null)
            nm.createNotificationChannel(NotificationChannel(CANAL, "RMusic Share", NotificationManager.IMPORTANCE_LOW))
        val parar = PendingIntent.getService(this, 1, Intent(this, ShareService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done).setContentTitle(titulo).setContentText(texto)
            .setOngoing(true).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .addAction(0, "Detener", parar).build()
    }

    companion object {
        const val ACTION_SEND = "com.onda.player.SHARE_SEND"
        const val ACTION_RECEIVE = "com.onda.player.SHARE_RECEIVE"
        const val ACTION_STOP = "com.onda.player.SHARE_STOP"
        private const val K_IDS = "ids"
        private const val K_CODIGO = "codigo"
        private const val CANAL = "rmusic_share"
        private const val NOTI_ID = 4711

        fun enviar(ctx: Context, pistas: List<Track>) {
            ShareHost.pistasPendientes = pistas
            val i = Intent(ctx, ShareService::class.java).setAction(ACTION_SEND).putExtra(K_IDS, pistas.map { it.id }.toLongArray())
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun recibir(ctx: Context, codigo: String) {
            val i = Intent(ctx, ShareService::class.java).setAction(ACTION_RECEIVE).putExtra(K_CODIGO, codigo)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun parar(ctx: Context) { ctx.startService(Intent(ctx, ShareService::class.java).setAction(ACTION_STOP)) }

        /** El usuario eligió qué bajar y pulsó «Descargar». */
        fun descargar() { ShareHost.descargaPedida = true }

        const val CARPETA = "RMusic Share"
    }
}

/** Puente entre la pantalla y el servicio (el Intent no puede llevar objetos Track enteros). */
object ShareHost {
    @Volatile var pistasPendientes: List<Track> = emptyList()
    @Volatile var descargaPedida: Boolean = false
}

/** Guarda lo recibido en Música › RMusic Share para que aparezca en la biblioteca. No duplica si ya estaba. */
internal fun guardarEnMusica(ctx: Context, origen: File, nombre: String, o: OfertaShare): Uri? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val rel = "${Environment.DIRECTORY_MUSIC}/${ShareService.CARPETA}"
        val coll = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val ya = ctx.contentResolver.query(coll, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf(nombre, "$rel%"), null)
            ?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(coll, c.getLong(0)) else null }
        if (ya != null) return@runCatching ya
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, nombre)
            put(MediaStore.MediaColumns.MIME_TYPE, tipoAudio(nombre).takeIf { it.startsWith("audio/") } ?: "audio/mpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, rel)
            put(MediaStore.Audio.Media.TITLE, o.titulo); put(MediaStore.Audio.Media.ARTIST, o.artista); put(MediaStore.Audio.Media.ALBUM, o.album)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val dest = ctx.contentResolver.insert(coll, v) ?: return@runCatching null
        try {
            ctx.contentResolver.openOutputStream(dest, "w")?.use { out -> origen.inputStream().use { it.copyTo(out, 128 * 1024) } } ?: run { ctx.contentResolver.delete(dest, null, null); return@runCatching null }
            ctx.contentResolver.update(dest, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            dest
        } catch (t: Throwable) { ctx.contentResolver.delete(dest, null, null); throw t }
    } else {
        val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: ctx.filesDir, ShareService.CARPETA).apply { mkdirs() }
        val dest = File(dir, nombre)
        if (!dest.exists()) origen.copyTo(dest)
        Uri.fromFile(dest)
    }
}.getOrNull()

/** La letra recibida se guarda junto al audio como .lrc, que es donde RMusic la busca primero. */
internal fun guardarLetra(ctx: Context, nombreAudio: String, letra: String) {
    runCatching {
        val nombre = nombreAudio.substringBeforeLast('.') + ".lrc"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rel = "${Environment.DIRECTORY_MUSIC}/${ShareService.CARPETA}"
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, nombre)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                put(MediaStore.MediaColumns.RELATIVE_PATH, rel)
            }
            val dest = ctx.contentResolver.insert(MediaStore.Files.getContentUri("external"), v) ?: return
            ctx.contentResolver.openOutputStream(dest, "w")?.use { it.write(letra.toByteArray(Charsets.UTF_8)) }
        } else {
            val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: ctx.filesDir, ShareService.CARPETA).apply { mkdirs() }
            File(dir, nombre).writeText(letra)
        }
    }
}
