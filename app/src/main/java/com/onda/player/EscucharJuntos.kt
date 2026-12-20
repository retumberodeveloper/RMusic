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

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallback
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.random.Random

/**
 * «Escuchar juntos»: dos teléfonos en casas distintas oyen la misma canción, al mismo tiempo.
 *
 * El que crea la sala manda: avisa qué suena y en qué segundo va. El otro se pega a ese reloj y,
 * si se desalinea, RMusic lo corrige solo: primero apura o frena un poco la velocidad (no se nota),
 * y si el desfase es grande salta al segundo exacto.
 *
 * Los mensajes van por un servidor de mensajes público (MQTT) para que funcione por internet sin
 * abrir puertos ni tener cuenta. La sala es un código de seis letras: quien no lo sepa no entra.
 */
data class EstadoSala(
    val clave: String = "",          // artista + título en minúsculas: así se encuentra la misma canción en el otro teléfono
    val titulo: String = "",
    val artista: String = "",
    val ms: Long = 0,                // segundo en el que iba cuando se envió
    val sonando: Boolean = false,
    val enviado: Long = 0,           // reloj del que envía, en milisegundos
    val quien: String = "",
    val id: Long = 0,                // id de la pista en el teléfono que manda (para servirla por su página)
    val srv: String = "",            // dirección del servidor del que manda, si tiene el modo transmitir encendido
)

/** Qué hacer cuando el reloj de este teléfono no coincide con el de la sala. */
enum class Correccion { NADA, ACELERAR, FRENAR, SALTAR }

object Juntos {
    /**
     * Servidores públicos de mensajes: no hay cuentas ni permisos que pedir. Se prueban en orden
     * porque cada red deja salir por unos puertos y por otros no; el primero que responde se queda.
     */
    private val SERVIDORES = listOf(
        "tcp://broker.hivemq.com:1883",
        "tcp://broker.emqx.io:1883",
        "tcp://test.mosquitto.org:1883",
        "ssl://broker.hivemq.com:8883",
        "tcp://mqtt.eclipseprojects.io:1883",
    )
    private const val RAIZ = "rmusic/juntos/v1/"
    private var servidor = 0
    /** El servidor que quedó conectado, para poder decirlo en Ajustes. */
    var servidorUsado by mutableStateOf(""); private set

    var sala by mutableStateOf(""); private set
    var anfitrion by mutableStateOf(false); private set
    var conectado by mutableStateOf(false); private set
    var aviso by mutableStateOf<String?>(null); private set
    var gente by mutableStateOf<List<String>>(emptyList()); private set
    /** Cuánto va desalineado este teléfono respecto al que manda (negativo = va atrasado). */
    var desfaseMs by mutableLongStateOf(0L); private set
    var ultimaCorreccion by mutableStateOf(""); private set
    /** Cuánto tarda un mensaje en ir y volver, en milisegundos. */
    var latenciaMs by mutableLongStateOf(0L); private set

    val activo: Boolean get() = sala.isNotBlank()
    var nombrePublico: String = "Yo"

    private var cliente: MqttClient? = null
    private val obrero = Executors.newSingleThreadExecutor()
    private val vistos = HashMap<String, Long>()

    // Todo lo de la red pasa por el obrero: publicar desde el hilo de la pantalla congelaba la app
    // (y Android la cerraba) cuando la conexión se quedaba a medias.
    private val candado = Any()
    private val urgentes = ArrayDeque<ByteArray>()
    private var estadoPendiente: ByteArray? = null
    private var bombeando = false
    private var reconectando = false

    private var ultimoEstado: EstadoSala? = null
    /** Último estado que mandó el otro teléfono y la diferencia medida entre los dos relojes. */
    private var recibido: EstadoSala? = null
    private var desfaseReloj: Long? = null

    /** PlayerVM se engancha aquí: estado que llega de la sala, canción que pide el otro y eco del invitado. */
    var alRecibir: ((EstadoSala) -> Unit)? = null
    var alPedir: ((titulo: String, artista: String) -> Unit)? = null
    var alEco: ((posicion: Long, sonando: Boolean, quien: String) -> Unit)? = null

    // ------------------------------------------------------------------ entrar y salir

    /** Abre una sala nueva y devuelve el código para pasarle al otro. */
    fun crear(inicial: EstadoSala, nombre: String = nombrePublico): String {
        salir()
        nombrePublico = nombre
        sala = nuevaSala()
        anfitrion = true
        aviso = null
        ultimoEstado = inicial
        obrero.execute {
            if (conectar()) publicar(inicial)
        }
        return sala
    }

    /** Entra a la sala de alguien más con el código de seis letras. */
    fun unirse(codigo: String, nombre: String = nombrePublico): Boolean {
        val limpio = codigo.trim().uppercase().filter { it.isLetterOrDigit() }.take(8)
        if (limpio.length < 4) { aviso = "El código tiene que tener al menos 4 letras"; return false }
        salir()
        nombrePublico = nombre
        sala = limpio
        anfitrion = false
        aviso = null
        obrero.execute {
            if (conectar()) mandar(mapOf("tipo" to "aqui", "quien" to nombrePublico))
        }
        return true
    }

    fun salir() {
        val viejo = cliente
        cliente = null
        conectado = false
        sala = ""; anfitrion = false
        gente = emptyList(); desfaseMs = 0; ultimaCorreccion = ""; latenciaMs = 0
        ultimoEstado = null; recibido = null; desfaseReloj = null
        synchronized(candado) { urgentes.clear(); estadoPendiente = null }
        if (viejo != null) obrero.execute {
            runCatching { if (viejo.isConnected) viejo.disconnect() }
            runCatching { viejo.close() }
        }
    }

    // ------------------------------------------------------------------ mensajes

    /** El que manda avisa qué suena. No toca la red: deja el mensaje al obrero. */
    fun publicar(e: EstadoSala) {
        if (!activo) return
        ultimoEstado = e
        if (!conectado) return
        mandar(
            mapOf(
                "tipo" to "estado", "quien" to nombrePublico,
                "k" to e.clave, "t" to e.titulo, "a" to e.artista,
                "p" to e.ms.toString(), "s" to if (e.sonando) "1" else "0",
                "ts" to e.enviado.toString(), "id" to e.id.toString(), "srv" to e.srv,
            )
        )
    }

    /** El invitado dice por dónde va: así el que manda también ve el desfase en vivo. */
    fun eco(posicion: Long, sonando: Boolean) {
        if (!activo || anfitrion) return
        mandar(mapOf("tipo" to "eco", "quien" to nombrePublico, "p" to posicion.toString(), "s" to if (sonando) "1" else "0"))
    }

    /** El invitado pide una canción: se guarda y suena cuando termina la que está. */
    fun pedir(titulo: String, artista: String) {
        if (!activo) return
        mandar(mapOf("tipo" to "pedir", "quien" to nombrePublico, "t" to titulo, "a" to artista))
    }

    fun avisar(t: String) { aviso = t }

    fun anotarDesfase(ms: Long, correccion: Correccion = Correccion.NADA) {
        desfaseMs = ms
        ultimaCorreccion = when (correccion) {
            Correccion.NADA -> ""
            Correccion.ACELERAR -> "Apurando un poco para alcanzar"
            Correccion.FRENAR -> "Frenando un poco para esperar"
            Correccion.SALTAR -> "Alineado al segundo exacto"
        }
    }

    /** Lo último que mandó el otro teléfono, para recalcular el desfase sin esperar al siguiente mensaje. */
    fun estadoRecibido(): EstadoSala? = recibido

    /** Dónde debería ir el que manda en este instante, con los relojes ya corregidos. */
    fun posicionEsperadaAhora(ahora: Long = System.currentTimeMillis()): Long? =
        recibido?.let { posicionEsperada(it, ahora, desfaseReloj ?: 0L) }

    /** Desfase en vivo: la posición de este teléfono contra la que toca ahora mismo. */
    fun desfaseVivo(posicionLocal: Long, ahora: Long = System.currentTimeMillis()): Long? =
        posicionEsperadaAhora(ahora)?.let { posicionLocal - it }

    private fun mandar(m: Map<String, String>) {
        if (sala.isBlank()) return
        val datos = codificarMensaje(m).toByteArray()
        val tipo = m["tipo"]
        synchronized(candado) {
            // Los estados y los ecos se pisan (solo interesa el último); los avisos sueltos no se pierden.
            if (tipo == "estado" || tipo == "eco") estadoPendiente = datos else urgentes.addLast(datos)
        }
        arrancarBombeo()
    }

    /** Un solo hilo manda los mensajes, uno detrás de otro, sin bloquear la pantalla. */
    private fun arrancarBombeo() {
        synchronized(candado) {
            if (bombeando) return
            bombeando = true
        }
        obrero.execute {
            try {
                while (true) {
                    val siguiente = synchronized(candado) {
                        val u = urgentes.removeFirstOrNull() ?: estadoPendiente
                        if (u != null && u === estadoPendiente) estadoPendiente = null
                        u
                    } ?: break
                    val c = cliente ?: continue
                    val tema = "$RAIZ$sala/msg"
                    runCatching { if (c.isConnected) c.publish(tema, siguiente, 0, false) }
                }
            } finally {
                synchronized(candado) { bombeando = false }
            }
        }
    }

    /** Prueba los servidores en orden y se queda con el primero que conteste. */
    private fun conectar(): Boolean {
        val orden = (0 until SERVIDORES.size).map { (servidor + it) % SERVIDORES.size }
        for (i in orden) {
            val url = SERVIDORES[i]
            val listo = runCatching {
                val id = "rmusic" + Random.nextInt(100000, 999999)
                val c = MqttClient(url, id, MemoryPersistence())
                c.setCallback(object : MqttCallback {
                    override fun connectionLost(cause: Throwable?) {
                        conectado = false
                        programarReconexion()
                    }
                    override fun messageArrived(topic: String?, message: MqttMessage?) {
                        val cuerpo = message?.payload ?: return
                        runCatching { atender(String(cuerpo)) }
                    }
                    override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
                })
                val opciones = MqttConnectOptions().apply {
                    isAutomaticReconnect = false      // se reconecta este código, con espera creciente
                    isCleanSession = true
                    connectionTimeout = 6
                    keepAliveInterval = 20
                }
                c.connect(opciones)
                c.subscribe("$RAIZ$sala/msg")
                cliente = c
                servidor = i
                servidorUsado = url.substringAfter("//").substringBefore(":").substringBefore("/")
                conectado = true
                true
            }.getOrDefault(false)
            if (listo) return true
        }
        conectado = false
        aviso = "No se pudo conectar. Revisa el internet e inténtalo otra vez."
        return false
    }

    /** Si se cae la conexión, se reintenta sola con espera creciente hasta volver. */
    private fun programarReconexion() {
        if (reconectando) return
        val salaActual = sala
        if (salaActual.isBlank()) return
        reconectando = true
        obrero.execute {
            var espera = 1500L
            var listo = false
            while (!listo && sala.isNotBlank() && sala == salaActual && espera <= 20_000L) {
                Thread.sleep(espera)
                if (sala != salaActual) break
                listo = conectar()
                espera *= 2
            }
            reconectando = false
            if (listo) {
                if (anfitrion) ultimoEstado?.let { publicar(it) }
                else mandar(mapOf("tipo" to "aqui", "quien" to nombrePublico))
            } else if (sala == salaActual && sala.isNotBlank()) {
                aviso = "Se perdió la conexión con la sala. Sal y vuelve a entrar."
            }
        }
    }

    private fun atender(texto: String) {
        val m = mensaje(texto)
        val tipo = m["tipo"] ?: return
        val quien = m["quien"].orEmpty()
        val ahora = System.currentTimeMillis()
        if (quien.isNotBlank() && quien != nombrePublico) {
            vistos[quien] = ahora
            gente = vistos.filterValues { ahora - it < 20_000 }.keys.sorted()
        }
        when (tipo) {
            "estado" -> {
                if (anfitrion) return              // el que manda no obedece a nadie
                val e = estadoDe(m)
                if (e.enviado > 0) {
                    // El mensaje que llega más rápido marca la diferencia entre los dos relojes:
                    // a partir de ahí se calcula dónde debería ir el otro sin depender de la hora del teléfono.
                    val muestra = ahora - e.enviado
                    val previo = desfaseReloj
                    desfaseReloj = if (previo == null || muestra < previo) muestra else previo
                    latenciaMs = (muestra - (desfaseReloj ?: 0L)).coerceIn(0L, 3_000L)
                }
                recibido = e
                if (e.clave.isNotBlank()) alRecibir?.invoke(e)
            }
            "eco" -> if (anfitrion) alEco?.invoke(m["p"]?.toLongOrNull() ?: 0L, m["s"] == "1", quien)
            "aqui" -> if (anfitrion) ultimoEstado?.let { publicar(it) }   // alguien entró: que sepa qué suena
            "pedir" -> if (anfitrion) alPedir?.invoke(m["t"].orEmpty(), m["a"].orEmpty())
        }
    }
}


// ---------------------------------------------------------------- piezas puras (con pruebas)

/** Código de sala: seis letras y números sin los que se confunden (0/O, 1/I). */
fun nuevaSala(rnd: Random = Random.Default): String {
    val alfabeto = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    return (1..6).map { alfabeto[rnd.nextInt(alfabeto.length)] }.joinToString("")
}

/** La misma canción tiene que dar la misma clave en los dos teléfonos, aunque los ids no coincidan. */
fun clavePista(artista: String, titulo: String): String =
    (artista.trim().lowercase() + "|" + titulo.trim().lowercase())
        .replace(Regex("\\s+"), " ")

/** Mensaje a texto para viajar: todo va escapado, así los títulos con & o = no rompen nada. */
fun codificarMensaje(m: Map<String, String>): String =
    m.entries.joinToString("&") { (k, v) -> escaparUrl(k) + "=" + escaparUrl(v) }

fun mensaje(texto: String): Map<String, String> = parametros(texto)

/**
 * Dónde debería ir el que manda, contando lo que tardó el mensaje en llegar.
 * [desfaseReloj] es la diferencia entre los dos relojes (el mío menos el suyo): sin ella, dos teléfonos con
 * la hora mal puesta (aunque sea por segundos) calculaban un desfase enorme y nunca se alineaban.
 */
fun posicionEsperada(estado: EstadoSala, ahora: Long, desfaseReloj: Long = 0L): Long {
    if (!estado.sonando) return estado.ms.coerceAtLeast(0)
    val tarde = (ahora - estado.enviado - desfaseReloj).coerceIn(0, 5_000)   // si el mensaje es viejo, no inventar
    return (estado.ms + tarde).coerceAtLeast(0)
}

/**
 * Qué tan desalineados vamos. Menos de 120 ms no se nota; hasta 600 ms se arregla apurando o frenando
 * (nadie lo oye); más de eso ya se salta al segundo exacto.
 */
fun correccion(desfaseMs: Long, umbralSalto: Long = 400, umbralNada: Long = 120): Correccion = when {
    abs(desfaseMs) >= umbralSalto -> Correccion.SALTAR
    desfaseMs > umbralNada -> Correccion.FRENAR        // vamos adelantados: hay que esperar al otro
    desfaseMs < -umbralNada -> Correccion.ACELERAR     // vamos atrasados: hay que apurar
    else -> Correccion.NADA
}

/** Velocidad para alcanzar sin que se note (3 % arriba o abajo). */
fun velocidadPara(c: Correccion, base: Float): Float = when (c) {
    Correccion.ACELERAR -> base * 1.06f
    Correccion.FRENAR -> base * 0.94f
    else -> base
}

fun estadoDe(m: Map<String, String>): EstadoSala = EstadoSala(
    clave = m["k"].orEmpty(),
    titulo = m["t"].orEmpty(),
    artista = m["a"].orEmpty(),
    ms = m["p"]?.toLongOrNull()?.coerceAtLeast(0) ?: 0,
    sonando = m["s"] == "1",
    enviado = m["ts"]?.toLongOrNull() ?: 0,
    quien = m["quien"].orEmpty(),
    id = m["id"]?.toLongOrNull() ?: 0,
    srv = m["srv"].orEmpty(),
)

private fun escaparUrl(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")
