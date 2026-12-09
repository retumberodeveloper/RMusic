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
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Registros de la app (errores y eventos importantes), guardados CIFRADOS en una carpeta que crea la propia app.
 *
 *  - Carpeta: <almacenamiento de la app>/RMusic/Registros  (se crea sola, sin permisos extra).
 *  - Cada línea se cifra con AES-256-GCM. La clave sale de la contraseña con PBKDF2 (sal propia del archivo).
 *  - Sin la contraseña el archivo es ilegible; para leerlo hay que introducirla en Ajustes > Registros.
 *
 * Nada de lo que se registra incluye contenido personal: solo etiqueta, mensaje técnico y la traza del error.
 */
object AppLog {
    /** Contraseña pedida por el dueño de la app. Se usa para derivar la clave; no se guarda ningún "hash" en claro. */
    private const val PASSWORD = "12/02/14"
    private const val DIR = "RMusic/Registros"
    private const val FILE = "registro.rmlog"
    private const val MAX_BYTES = 1_500_000L          // al pasar de ~1,5 MB se archiva el viejo y se empieza otro
    private const val ITER = 120_000
    private val MAGIC = "RMLOG1".toByteArray()

    private var dir: File? = null
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "applog").apply { priority = Thread.MIN_PRIORITY } }
    private val rnd = SecureRandom()
    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    @Volatile private var key: SecretKeySpec? = null
    @Volatile private var salt: ByteArray? = null

    /** Crea la carpeta y activa la captura de errores no controlados. Llamar una vez al abrir la app. */
    fun init(ctx: Context) {
        val base = ctx.getExternalFilesDir(null) ?: ctx.filesDir        // sin almacenamiento externo: carpeta interna
        dir = File(base, DIR).apply { mkdirs() }
        io.execute { try { openFile() } catch (e: Exception) { } }
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            // Un cierre inesperado se guarda ANTES de que el proceso muera (de forma síncrona).
            try { writeNow("FATAL", "Cierre inesperado en el hilo ${t.name}", e) } catch (x: Exception) { }
            prev?.uncaughtException(t, e)
        }
        i("App", "Inicio de RMusic · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MODEL}")
    }

    fun i(tag: String, msg: String) = add("INFO", tag, msg, null)
    fun w(tag: String, msg: String, e: Throwable? = null) = add("AVISO", tag, msg, e)
    fun e(tag: String, msg: String, e: Throwable? = null) = add("ERROR", tag, msg, e)

    private fun add(level: String, tag: String, msg: String, e: Throwable?) {
        if (dir == null) return
        io.execute { try { writeNow(level, "[$tag] $msg", e) } catch (x: Exception) { } }
    }

    // ───────────── Cifrado ─────────────

    private fun file(): File? { val d = dir ?: return null; return File(d, FILE) }

    private fun deriveKey(salt: ByteArray): SecretKeySpec {
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val k = f.generateSecret(PBEKeySpec(PASSWORD.toCharArray(), salt, ITER, 256)).encoded
        return SecretKeySpec(k, "AES")
    }

    /** Lee la sal del archivo (o la crea si es nuevo) y prepara la clave. */
    private fun openFile() {
        val f = file() ?: return
        if (f.exists() && f.length() > MAGIC.size + 16) {
            f.inputStream().use { s ->
                val head = ByteArray(MAGIC.size); s.read(head)
                if (head.contentEquals(MAGIC)) { val sl = ByteArray(16); s.read(sl); salt = sl; key = deriveKey(sl); return }
            }
        }
        val sl = ByteArray(16).also { rnd.nextBytes(it) }
        f.parentFile?.mkdirs()
        f.outputStream().use { it.write(MAGIC); it.write(sl) }
        salt = sl; key = deriveKey(sl)
    }

    @Synchronized
    private fun writeNow(level: String, msg: String, e: Throwable?) {
        val f = file() ?: return
        if (key == null) openFile()
        val k = key ?: return
        if (f.length() > MAX_BYTES) rotate(f)
        val body = buildString {
            append(stamp.format(Date())).append("  ").append(level).append("  ").append(msg)
            if (e != null) append("\n").append(android.util.Log.getStackTraceString(e))
        }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(128, iv)) }
        val enc = c.doFinal(body.toByteArray(Charsets.UTF_8))
        // Formato de cada entrada: [largo (4 bytes)] [iv (12)] [datos cifrados + etiqueta]
        java.io.FileOutputStream(f, true).use { o ->
            val len = iv.size + enc.size
            o.write(byteArrayOf((len ushr 24).toByte(), (len ushr 16).toByte(), (len ushr 8).toByte(), len.toByte()))
            o.write(iv); o.write(enc)
        }
    }

    /** Archiva el registro lleno (queda cifrado igual) y empieza uno nuevo; solo se conservan los 3 últimos. */
    private fun rotate(f: File) {
        val d = f.parentFile ?: return
        f.renameTo(File(d, "registro_${System.currentTimeMillis()}.rmlog"))
        d.listFiles { x -> x.name.startsWith("registro_") }?.sortedByDescending { it.name }?.drop(3)?.forEach { it.delete() }
        salt = null; key = null; openFile()
    }

    // ───────────── Lectura protegida ─────────────

    /** ¿La contraseña escrita es la correcta? Se compara en tiempo constante. */
    fun checkPassword(input: String): Boolean {
        val a = input.toByteArray(); val b = PASSWORD.toByteArray()
        var diff = a.size xor b.size
        for (i in 0 until minOf(a.size, b.size)) diff = diff or (a[i].toInt() xor b[i].toInt())
        return diff == 0
    }

    /** Descifra y devuelve el registro (más reciente al final). Solo se llama tras validar la contraseña. */
    fun read(): String {
        val f = file() ?: return "No hay registros todavía."
        if (!f.exists()) return "No hay registros todavía."
        val out = StringBuilder()
        f.inputStream().buffered().use { s ->
            val head = ByteArray(MAGIC.size); if (s.read(head) < MAGIC.size || !head.contentEquals(MAGIC)) return "El archivo de registros no es válido."
            val sl = ByteArray(16); s.read(sl)
            val k = deriveKey(sl)
            val lenB = ByteArray(4)
            while (s.read(lenB) == 4) {
                val len = ((lenB[0].toInt() and 0xFF) shl 24) or ((lenB[1].toInt() and 0xFF) shl 16) or ((lenB[2].toInt() and 0xFF) shl 8) or (lenB[3].toInt() and 0xFF)
                if (len < 28 || len > 1_000_000) break
                val buf = ByteArray(len); var got = 0
                while (got < len) { val n = s.read(buf, got, len - got); if (n < 0) break; got += n }
                if (got < len) break
                try {
                    val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, buf.copyOfRange(0, 12))) }
                    out.append(String(c.doFinal(buf, 12, len - 12), Charsets.UTF_8)).append("\n")
                } catch (e: Exception) { out.append("(entrada dañada)\n") }
            }
        }
        return if (out.isEmpty()) "No hay registros todavía." else out.toString()
    }

    fun folderPath(): String = dir?.absolutePath ?: "(aún sin crear)"
    fun clear() { io.execute { dir?.listFiles()?.forEach { it.delete() }; salt = null; key = null; try { openFile() } catch (e: Exception) { } } }
}
