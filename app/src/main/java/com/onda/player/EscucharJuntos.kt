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
import org.eclipse.paho.client.mqttv3.MqttClient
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
        "wss://broker.hivemq.com:8884/mqtt",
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

    val activo: Boolean get() = sala.isNotBlank()
    var nombrePublico: String = "Yo"

    private var cliente: MqttClient? = null
    private val obrero = Executors.newSingleThreadExecutor()
    private val vistos = HashMap<String, Long>()
    private var ultimoEstado: EstadoSala? = null

    /** PlayerVM se engancha aquí: estado que llega de la sala y canción que pide el otro. */
    var alRecibir: ((EstadoSala) -> Unit)? = null
    var alPedir: ((titulo: String, artista: String) -> Unit)? = null

    // ------------------------------------------------------------------ entrar y salir

    /** Abre una sala nueva y devuelve el código para pasarle al otro. */
    fun crear(inicial: EstadoSala, nombre: String = nombrePublico): String {
        salir()
        nombrePublico = nombre
        sala = nuevaSala()
        anfitrion = true
        aviso = null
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
        val c = cliente
        cliente = null
        runCatching {
            if (c != null && c.isConnected) {
                runCatching { mandar(mapOf("tipo" to "salir", "quien" to nombrePublico)) }
                c.disconnect()
            }
        }
        conectado = false; sala = ""; anfitrion = false
        gente = emptyList(); desfaseMs = 0; ultimoEstado = null; ultimaCorreccion = ""
    }

    // ------------------------------------------------------------------ mensajes

    /** El que manda avisa qué suena. */
    fun publicar(e: EstadoSala) {
        if (!activo) return
        ultimoEstado = e
        if (!conectado) return
        mandar(
            mapOf(
                "tipo" to "estado", "quien" to nombrePublico,
                "k" to e.clave, "t" to e.titulo, "a" to e.artista,
                "p" to e.ms.toString(), "s" to if (e.sonando) "1" else "0",
                "ts" to e.enviado.toString(),
            )
        )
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

    private fun mandar(m: Map<String, String>) {
        val c = cliente ?: return
        runCatching {
            if (c.isConnected) c.publish("$RAIZ$sala/msg", codificarMensaje(m).toByteArray(), 0, false)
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
                val opciones = MqttConnectOptions().apply {
                    isAutomaticReconnect = true
                    isCleanSession = true
                    connectionTimeout = 5
                    keepAliveInterval = 20
                }
                c.connect(opciones)
                c.subscribe("$RAIZ$sala/msg") { _, msg -> atender(String(msg.payload)) }
                cliente = c
                servidor = i
                servidorUsado = url.substringAfter("//").substringBefore(":")
                conectado = true
                true
            }.getOrDefault(false)
            if (listo) return true
        }
        conectado = false
        aviso = "No se pudo conectar. Revisa el internet e inténtalo otra vez."
        return false
    }

    private fun atender(texto: String) {
        val m = mensaje(texto)
        val tipo = m["tipo"] ?: return
        val quien = m["quien"].orEmpty()
        if (quien.isNotBlank() && quien != nombrePublico) {
            val ahora = System.currentTimeMillis()
            vistos[quien] = ahora
            gente = vistos.filterValues { ahora - it < 20_000 }.keys.sorted()
        }
        when (tipo) {
            "estado" -> {
                if (anfitrion) return              // el que manda no obedece a nadie
                val e = estadoDe(m)
                if (e.clave.isNotBlank()) alRecibir?.invoke(e)
            }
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

/** Dónde debería ir el que manda, contando lo que tardó el mensaje en llegar. */
fun posicionEsperada(estado: EstadoSala, ahora: Long): Long {
    if (!estado.sonando) return estado.ms.coerceAtLeast(0)
    val tarde = (ahora - estado.enviado).coerceIn(0, 5_000)     // si el reloj del otro está raro, no inventar
    return (estado.ms + tarde).coerceAtLeast(0)
}

/**
 * Qué tan desalineados vamos. Menos de 120 ms no se nota; hasta 600 ms se arregla apurando o frenando
 * (nadie lo oye); más de eso ya se salta al segundo exacto.
 */
fun correccion(desfaseMs: Long, umbralSalto: Long = 600, umbralNada: Long = 120): Correccion = when {
    abs(desfaseMs) >= umbralSalto -> Correccion.SALTAR
    desfaseMs > umbralNada -> Correccion.FRENAR        // vamos adelantados: hay que esperar al otro
    desfaseMs < -umbralNada -> Correccion.ACELERAR     // vamos atrasados: hay que apurar
    else -> Correccion.NADA
}

/** Velocidad para alcanzar sin que se note (3 % arriba o abajo). */
fun velocidadPara(c: Correccion, base: Float): Float = when (c) {
    Correccion.ACELERAR -> base * 1.03f
    Correccion.FRENAR -> base * 0.97f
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
)

private fun escaparUrl(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")
