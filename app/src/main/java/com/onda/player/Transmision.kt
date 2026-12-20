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

    /** Quién está escuchando la página ahora mismo y qué suena en cada equipo. */
    fun sesiones(): List<SesionWeb> = servidor?.sesiones() ?: emptyList()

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
    private val obreros = Executors.newFixedThreadPool(8)   // el teléfono del invitado también pide audio aqui
    private val porId: Map<Long, Track> = pistas.associateBy { it.id }
    private val portadas = HashMap<Long, ByteArray?>()
    private val sesiones = java.util.concurrent.ConcurrentHashMap<String, SesionWeb>()

    /** Equipos que están escuchando ahora (se cae el que lleva 45 s sin dar señales). */
    fun sesiones(): List<SesionWeb> {
        val ahora = System.currentTimeMillis()
        sesiones.entries.removeAll { !it.value.viva(ahora) }
        return sesiones.values.sortedBy { it.nombre }
    }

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
            val consulta = parametros(ruta.substringAfter('?', ""))
            when {
                limpia == "/" || limpia == "/index.html" -> {
                    val html = pagina().toByteArray(Charsets.UTF_8)
                    responder(salida, 200, "text/html; charset=utf-8", if (soloCabeceras) ByteArray(0) else html, html.size.toLong())
                }
                limpia.startsWith("/a/") -> audio(salida, limpia.removePrefix("/a/").toLongOrNull(), rango, soloCabeceras)
                limpia.startsWith("/c/") -> portada(salida, limpia.removePrefix("/c/").toLongOrNull(), soloCabeceras)
                limpia == "/api/estado" -> responder(salida, 200, "application/json; charset=utf-8", estadoDe(consulta, sock), soloCabeceras = soloCabeceras)
                limpia == "/api/salir" -> responder(salida, 200, "application/json; charset=utf-8", salir(consulta), soloCabeceras = soloCabeceras)
                limpia == "/api/sesiones" -> responder(salida, 200, "application/json; charset=utf-8", jsonSesiones(sesiones()).toByteArray(), soloCabeceras = soloCabeceras)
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

    // ---------------------------------------------------------------- sesiones

    /** La página avisa cada pocos segundos qué está sonando en ese equipo. */
    private fun estadoDe(q: Map<String, String>, sock: Socket): ByteArray {
        val id = (q["id"] ?: "").take(64).ifBlank { return "{\"ok\":false}".toByteArray() }
        val anterior = sesiones[id]
        sesiones[id] = SesionWeb(
            id = id,
            nombre = (q["n"] ?: anterior?.nombre ?: "Dispositivo").take(60).ifBlank { "Dispositivo" },
            ip = sock.inetAddress?.hostAddress ?: anterior?.ip ?: "",
            titulo = (q["t"] ?: "").take(120),
            artista = (q["a"] ?: "").take(120),
            ms = q["ms"]?.toLongOrNull()?.coerceAtLeast(0) ?: 0,
            sonando = q["p"] == "1",
            visto = System.currentTimeMillis()
        )
        return "{\"ok\":true,\"dispositivos\":${sesiones().size}}".toByteArray()
    }

    private fun salir(q: Map<String, String>): ByteArray {
        q["id"]?.let { sesiones.remove(it.take(64)) }
        return "{\"ok\":true}".toByteArray()
    }

    // ---------------------------------------------------------------- página

    /** Página de la biblioteca. Se arma a mano: sin internet, sin librerías y sin nada externo. */
    fun pagina(): String {
        val filas = pistas.sortedWith(compareBy({ it.title.lowercase() })).joinToString("\n") { t ->
            """
            <li class="fila" data-busca="${esc("${t.title} ${t.artist} ${t.album}".lowercase())}">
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
<meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<meta name="theme-color" content="#0a0a10">
<title>${texto("titulo")}</title>
<style>
:root{color-scheme:dark;--tx:#fff;--tx2:rgba(255,255,255,.66);--glass:rgba(255,255,255,.11);--borde:rgba(255,255,255,.20)}
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
html,body{height:100%}
body{margin:0;font-family:system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;background:#08080d;color:var(--tx);overflow-x:hidden}
#fondo,#velo{position:fixed;inset:0;pointer-events:none}
#fondo{background:#12121a center/cover no-repeat;filter:blur(64px) saturate(1.5) brightness(.85);transform:scale(1.25);opacity:.75;transition:background-image .8s ease}
#velo{background:radial-gradient(120% 80% at 50% 0%,rgba(255,255,255,.10),transparent 60%),linear-gradient(180deg,rgba(8,8,13,.45),rgba(8,8,13,.86))}
.glass{background:linear-gradient(158deg,rgba(255,255,255,.17),rgba(255,255,255,.055));border:1px solid var(--borde);backdrop-filter:blur(24px) saturate(1.4);-webkit-backdrop-filter:blur(24px) saturate(1.4);box-shadow:0 18px 48px rgba(0,0,0,.45),inset 0 1px 0 rgba(255,255,255,.32)}
main{position:relative;z-index:2;max-width:820px;margin:0 auto;padding:calc(14px + env(safe-area-inset-top)) 14px 210px}
header{position:sticky;top:calc(8px + env(safe-area-inset-top));z-index:3;border-radius:24px;padding:14px 16px;margin-bottom:14px}
.tapa{display:flex;align-items:center;gap:10px;margin-bottom:10px}
h1{margin:0;font-size:16px;font-weight:650;letter-spacing:.2px;flex:1}
#cuenta{font-size:12px;color:var(--tx2);border-radius:999px;padding:5px 10px;border:1px solid var(--borde);background:rgba(255,255,255,.07);white-space:nowrap}
#q{width:100%;padding:11px 14px;border-radius:15px;border:1px solid rgba(255,255,255,.16);background:rgba(255,255,255,.08);color:#fff;font-size:15px;outline:none;backdrop-filter:blur(8px)}
#q::placeholder{color:rgba(255,255,255,.45)}
#q:focus{border-color:rgba(140,150,255,.75);background:rgba(255,255,255,.12)}
ul{list-style:none;margin:0;padding:0;display:flex;flex-direction:column;gap:6px}
.fila{display:flex;align-items:center;gap:12px;padding:8px;border-radius:18px;border:1px solid transparent;transition:background .18s,border-color .18s,transform .18s}
.fila:hover{background:rgba(255,255,255,.08);border-color:rgba(255,255,255,.14)}
.fila.sonando{background:linear-gradient(120deg,rgba(255,255,255,.20),rgba(255,255,255,.07));border-color:rgba(255,255,255,.28)}
.fila img{width:48px;height:48px;border-radius:13px;object-fit:cover;background:rgba(255,255,255,.08);flex:0 0 auto;box-shadow:0 6px 18px rgba(0,0,0,.4)}
.fila button{flex:1;min-width:0;display:flex;flex-direction:column;gap:2px;text-align:left;background:none;border:0;color:inherit;font:inherit;padding:0;cursor:pointer}
.fila b{font-weight:600;font-size:15px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.fila span{color:var(--tx2);font-size:13px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.fila em{color:rgba(255,255,255,.5);font-size:12px;font-style:normal;flex:0 0 auto;padding-right:6px}
#barra{position:fixed;left:10px;right:10px;bottom:calc(10px + env(safe-area-inset-bottom));z-index:4;border-radius:28px;padding:12px 14px 14px;max-width:820px;margin:0 auto}
.arriba{display:flex;align-items:center;gap:12px}
#mini{width:52px;height:52px;border-radius:16px;object-fit:cover;background:rgba(255,255,255,.08);box-shadow:0 8px 22px rgba(0,0,0,.45)}
.textos{flex:1;min-width:0}
#ahora{margin:0;font-size:14px;font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
#quien{margin:2px 0 0;font-size:12px;color:var(--tx2);overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.botones{display:flex;align-items:center;gap:6px}
button.icono{width:44px;height:44px;border-radius:50%;border:1px solid rgba(255,255,255,.16);background:rgba(255,255,255,.10);color:#fff;display:grid;place-items:center;cursor:pointer;transition:transform .15s,background .15s}
button.icono:hover{background:rgba(255,255,255,.18)}
button.icono:active{transform:scale(.92)}
button.icono svg{width:20px;height:20px;fill:currentColor}
#play{width:52px;height:52px;background:rgba(255,255,255,.92);color:#0b0b12;border-color:transparent}
#play svg{width:24px;height:24px}
#play:hover{background:#fff}
.linea{display:flex;align-items:center;gap:10px;margin-top:10px}
#pos,#vol{flex:1;-webkit-appearance:none;appearance:none;height:5px;border-radius:99px;background:rgba(255,255,255,.22);outline:none}
#pos::-webkit-slider-thumb,#vol::-webkit-slider-thumb{-webkit-appearance:none;width:14px;height:14px;border-radius:50%;background:#fff;box-shadow:0 2px 8px rgba(0,0,0,.5);cursor:pointer}
#pos::-moz-range-thumb,#vol::-moz-range-thumb{width:14px;height:14px;border:0;border-radius:50%;background:#fff}
.t{font-size:11px;color:var(--tx2);min-width:38px;text-align:center;font-variant-numeric:tabular-nums}
#vol{max-width:110px;flex:0 0 110px}
.vacio{color:var(--tx2);font-size:13px;text-align:center;padding:20px}
@media(max-width:520px){#vol{display:none}.fila em{display:none}}
</style></head><body>
<div id="fondo"></div><div id="velo"></div>
<main>
  <header class="glass">
    <div class="tapa"><h1>${texto("titulo")}</h1><span id="cuenta">1 ${texto("equipo")}</span></div>
    <input id="q" placeholder="${texto("buscar")}" oninput="filtrar()" autocomplete="off">
  </header>
  <ul id="lista">$filas</ul>
  <div id="vacio" class="vacio" style="display:none">${texto("sinResultados")}</div>
</main>
<div id="barra" class="glass">
  <div class="arriba">
    <img id="mini" alt="">
    <div class="textos"><p id="ahora">${texto("nada")}</p><p id="quien"></p></div>
    <div class="botones">
      <button class="icono" onclick="salta(-1)" aria-label="${texto("anterior")}"><svg viewBox="0 0 24 24"><path d="M6 5h2v14H6zM20 5v14l-11-7z"/></svg></button>
      <button class="icono" id="play" onclick="alternar()" aria-label="${texto("reproducir")}"></button>
      <button class="icono" onclick="salta(1)" aria-label="${texto("siguiente")}"><svg viewBox="0 0 24 24"><path d="M16 5h2v14h-2zM4 5l11 7-11 7z"/></svg></button>
    </div>
  </div>
  <div class="linea"><span class="t" id="t0">0:00</span><input id="pos" type="range" min="0" max="1000" value="0" oninput="mover(this.value)"><span class="t" id="t1">0:00</span></div>
  <div class="linea"><svg viewBox="0 0 24 24" style="width:16px;height:16px;fill:rgba(255,255,255,.6)"><path d="M3 10v4h4l5 4V6L7 10H3zm13.5 2a4.5 4.5 0 0 0-2-3.7v7.4a4.5 4.5 0 0 0 2-3.7z"/></svg><input id="vol" type="range" min="0" max="100" value="100" oninput="A.volume=this.value/100"></div>
</div>
<audio id="r" preload="none"></audio>
<script>
var A=document.getElementById('r'),cur=null,lista=[],id=null,enviando=0;
var ICONO_PLAY='<svg viewBox="0 0 24 24"><path d="M8 5l12 7-12 7z"/></svg>';
var ICONO_PAUSA='<svg viewBox="0 0 24 24"><path d="M7 5h4v14H7zM13 5h4v14h-4z"/></svg>';
function esc(s){return String(s||'').replace(/[&<>"]/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]})}
function fmt(s){if(!isFinite(s)||s<0)s=0;s=Math.floor(s);var m=Math.floor(s/60),r=s%60;return m+':'+(r<10?'0':'')+r}
function pintar(){
  document.getElementById('play').innerHTML=A.paused?ICONO_PLAY:ICONO_PAUSA;
  var d=A.duration||0,p=A.currentTime||0;
  document.getElementById('t0').textContent=fmt(p);
  document.getElementById('t1').textContent=fmt(d);
  if(d>0&&!arrastrando)document.getElementById('pos').value=Math.round(p/d*1000);
}
var arrastrando=false;
document.getElementById('pos').addEventListener('pointerdown',function(){arrastrando=true});
document.getElementById('pos').addEventListener('pointerup',function(){arrastrando=false});
function mover(v){if(A.duration)A.currentTime=A.duration*v/1000;pintar()}
function poner(n,el){
  cur={id:n,t:el.dataset.t||'',a:el.dataset.a||''};
  A.src='/a/'+n;A.play();
  document.getElementById('ahora').textContent=cur.t;
  document.getElementById('quien').textContent=cur.a;
  document.getElementById('mini').src='/c/'+n;
  document.getElementById('fondo').style.backgroundImage="url('/c/'+n+')";
  document.querySelectorAll('.fila').forEach(function(l){l.classList.remove('sonando')});
  if(el.closest)el.closest('.fila').classList.add('sonando');
  avisar();
}
function salta(paso){
  lista=[].slice.call(document.querySelectorAll('#lista .fila')).filter(function(l){return l.style.display!=='none'});
  var i=cur?lista.findIndex(function(l){return l.querySelector('button').getAttribute('onclick').indexOf('poner('+cur.id+',')===0}):-1;
  if(i<0)i=0;var j=Math.min(Math.max(i+paso,0),lista.length-1);
  if(lista[j])lista[j].querySelector('button').click();
}
function alternar(){if(!cur){var p=document.querySelector('#lista .fila button');if(p)return p.click();return}A.paused?A.play():A.pause()}
function filtrar(){var q=document.getElementById('q').value.toLowerCase(),vistos=0;
  document.querySelectorAll('#lista .fila').forEach(function(l){var ok=l.dataset.busca.indexOf(q)>=0;l.style.display=ok?'flex':'none';if(ok)vistos++});
  document.getElementById('vacio').style.display=vistos?'none':'block';}
function aparato(){
  var u=navigator.userAgent,n='Navegador';
  if(/iPhone|iPad|iPod/i.test(u))n='iPhone';else if(/Android/i.test(u))n='Android';
  else if(/Macintosh/i.test(u))n='Mac';else if(/Windows/i.test(u))n='Windows';
  else if(/SmartTV|TV|BRAVIA|Web0S/i.test(u))n='Tele';else if(/Linux/i.test(u))n='Linux';
  if(/Chrome/i.test(u))n+=' · Chrome';else if(/Firefox/i.test(u))n+=' · Firefox';else if(/Safari/i.test(u))n+=' · Safari';
  return n;
}
function identificador(){
  try{var v=localStorage.getItem('rmusic-web-id');if(!v){v=(crypto.randomUUID?(crypto.randomUUID()):'w'+Date.now()+Math.random().toString(16).slice(2));localStorage.setItem('rmusic-web-id',v)}return v}catch(e){return 'w'+Date.now()}
}
id=identificador();
function avisar(){
  if(!id)return;
  var p='/api/estado?id='+encodeURIComponent(id)+'&n='+encodeURIComponent(aparato())+
    '&t='+encodeURIComponent(cur?cur.t:'')+'&a='+encodeURIComponent(cur?cur.a:'')+
    '&ms='+Math.round((A.currentTime||0)*1000)+'&p='+(A.paused?0:1)+'&r='+Date.now();
  fetch(p,{cache:'no-store'}).then(function(r){return r.json()}).then(function(d){
    if(d&&typeof d.dispositivos==='number'){var c=document.getElementById('cuenta');
      c.textContent=d.dispositivos+' '+(d.dispositivos===1?'${texto("equipo")}':'${texto("equipos")}')}
  }).catch(function(){});
}
A.addEventListener('timeupdate',pintar);A.addEventListener('durationchange',pintar);
A.addEventListener('play',function(){pintar();avisar()});A.addEventListener('pause',function(){pintar();avisar()});
A.addEventListener('ended',function(){salta(1)});
setInterval(avisar,4000);avisar();pintar();
window.addEventListener('pagehide',function(){try{navigator.sendBeacon('/api/salir?id='+encodeURIComponent(id))}catch(e){}});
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
            "equipo" -> if (es) "equipo" else "device"
            "equipos" -> if (es) "equipos" else "devices"
            "sinResultados" -> if (es) "No hay canciones con ese nombre" else "No songs match that name"
            "anterior" -> if (es) "Anterior" else "Previous"
            "siguiente" -> if (es) "Siguiente" else "Next"
            "reproducir" -> if (es) "Reproducir" else "Play"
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

// ---------------------------------------------------------------- sesiones y JSON

/** Un equipo que está escuchando la página: quién es, qué suena y desde cuándo no avisa. */
data class SesionWeb(
    val id: String,
    val nombre: String,
    val ip: String,
    val titulo: String,
    val artista: String,
    val ms: Long,
    val sonando: Boolean,
    val visto: Long,
) {
    /** Sigue conectado si avisó en los últimos 45 segundos. */
    fun viva(ahora: Long, limiteMs: Long = 45_000L): Boolean = ahora - visto <= limiteMs
}

/** Parámetros de la URL: "a=1&b=hola%20mundo" -> mapa ya decodificado. */
fun parametros(consulta: String): Map<String, String> {
    if (consulta.isBlank()) return emptyMap()
    return consulta.split("&").mapNotNull { trozo ->
        if (trozo.isBlank()) return@mapNotNull null
        val clave = trozo.substringBefore('=')
        val valor = trozo.substringAfter('=', "")
        runCatching { URLDecoder.decode(clave, "UTF-8") to URLDecoder.decode(valor, "UTF-8") }.getOrNull()
    }.toMap()
}

/** Texto listo para meter entre comillas de un JSON. */
fun jsonEsc(s: String): String {
    val sb = StringBuilder(s.length + 8)
    for (c in s) when {
        c == '"' -> sb.append("\\\"")
        c == '\\' -> sb.append("\\\\")
        c == '\n' -> sb.append("\\n")
        c == '\r' -> sb.append("\\r")
        c == '\t' -> sb.append("\\t")
        c < ' ' -> sb.append(" ")
        else -> sb.append(c)
    }
    return sb.toString()
}

/** Lista de equipos conectados en JSON, para la pantalla del teléfono. */
fun jsonSesiones(lista: List<SesionWeb>): String = buildString {
    append("{\"dispositivos\":[")
    lista.forEachIndexed { i, s ->
        if (i > 0) append(',')
        append("{\"id\":\"").append(jsonEsc(s.id)).append("\"")
        append(",\"nombre\":\"").append(jsonEsc(s.nombre)).append("\"")
        append(",\"ip\":\"").append(jsonEsc(s.ip)).append("\"")
        append(",\"titulo\":\"").append(jsonEsc(s.titulo)).append("\"")
        append(",\"artista\":\"").append(jsonEsc(s.artista)).append("\"")
        append(",\"ms\":").append(s.ms)
        append(",\"sonando\":").append(s.sonando)
        append('}')
    }
    append("]}")
}
