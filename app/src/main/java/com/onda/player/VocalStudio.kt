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

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.onda.player

import android.content.ContentValues
import android.content.Context
import android.net.NetworkCapabilities
import android.net.ConnectivityManager
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu

import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors
import org.jtransforms.fft.FloatFFT_1D
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal object VocalModelStore {
    private const val MODEL_NAME = "uvr_mdx_voc_ft_fp32.tflite"
    private const val MODEL_SHA256 = "218e299ee7f6f7a07031bcc5c965808653d1bf625a8b13f056ab2cb6f370293b"
    private const val MODEL_URL = "https://huggingface.co/skytrix/kirexa-mdx-tflite/resolve/4eae6425da792a6b046a1ee46b5ab52504af3fc2/uvr_mdx_voc_ft_fp32.tflite"

    fun modelFile(context: Context): File = File(File(context.filesDir, "models"), MODEL_NAME)
    fun isInstalled(context: Context): Boolean = modelFile(context).let { it.exists() && it.length() > 10L * 1024L * 1024L }

    suspend fun ensureDownloaded(context: Context, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val target = modelFile(context)
        target.parentFile?.mkdirs()
        if (target.exists()) {
            if (sha256(target).equals(MODEL_SHA256, true)) return@withContext target
            target.delete()
        }
        val temp = File(target.parentFile, "$MODEL_NAME.part")
        temp.delete()
        val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 25_000
            readTimeout = 90_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "RMusic/1.30.0")
        }
        try {
            connection.connect()
            val code = connection.responseCode
            check(code in 200..299) { "El servidor del modelo respondió HTTP $code." }
            val total = connection.contentLengthLong
            BufferedInputStream(connection.inputStream).use { input ->
                BufferedOutputStream(FileOutputStream(temp)).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    var count: Int
                    var written = 0L
                    while (input.read(buffer).also { count = it } >= 0) {
                        currentCoroutineContext().ensureActive()
                        if (count == 0) continue
                        output.write(buffer, 0, count)
                        written += count
                        if (total > 0L) onProgress((written.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            check(temp.length() > 10L * 1024L * 1024L) { "La descarga del modelo quedó incompleta." }
            check(sha256(temp).equals(MODEL_SHA256, true)) { "La verificación SHA-256 del modelo falló. La descarga se descartó." }
            if (target.exists()) target.delete()
            check(temp.renameTo(target)) { "No se pudo instalar el modelo en el almacenamiento interno." }
            onProgress(1f)
            target
        } catch (t: Throwable) {
            temp.delete()
            throw t
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

internal data class VocalStemResult(
    val title: String,
    val vocalsUri: Uri,
    val instrumentalUri: Uri,
    val durationMs: Long,
)

internal data class StereoSamples(val left: FloatArray, val right: FloatArray)

private class RawFloatPcmWriter(file: File) : Closeable {
    private val output = BufferedOutputStream(FileOutputStream(file), 128 * 1024)
    private val bytes = ByteBuffer.allocate(64 * 1024).order(ByteOrder.LITTLE_ENDIAN)

    fun write(left: Float, right: Float) {
        if (bytes.remaining() < 8) flushBuffer()
        bytes.putFloat(left.coerceIn(-1f, 1f))
        bytes.putFloat(right.coerceIn(-1f, 1f))
    }

    private fun flushBuffer() {
        val count = bytes.position()
        if (count > 0) output.write(bytes.array(), 0, count)
        bytes.clear()
    }

    override fun close() {
        flushBuffer()
        output.flush()
        output.close()
    }
}

private class StreamingResampler(
    sourceRate: Int,
    private val writer: RawFloatPcmWriter,
) {
    private val ratio = sourceRate.toDouble().coerceAtLeast(8000.0) / MDX_RATE
    private var sourceIndex = -1L
    private var nextOutputPosition = 0.0
    private var previousLeft = 0f
    private var previousRight = 0f

    fun accept(left: Float, right: Float) {
        sourceIndex++
        if (sourceIndex == 0L) {
            previousLeft = left
            previousRight = right
            while (nextOutputPosition <= 0.0) {
                writer.write(left, right)
                nextOutputPosition += ratio
            }
            return
        }
        while (nextOutputPosition <= sourceIndex.toDouble()) {
            val fraction = (nextOutputPosition - (sourceIndex - 1L)).toFloat().coerceIn(0f, 1f)
            val outL = previousLeft + (left - previousLeft) * fraction
            val outR = previousRight + (right - previousRight) * fraction
            writer.write(outL, outR)
            nextOutputPosition += ratio
        }
        previousLeft = left
        previousRight = right
    }
}

private suspend fun decodeToRawPcm(
    context: Context,
    source: Uri,
    rawFile: File,
    sourceDurationMs: Long,
    progress: (Float) -> Unit,
): Long {
    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    var codecStarted = false
    val writer = RawFloatPcmWriter(rawFile)
    try {
        extractor.setDataSource(context, source, null)
        var audioTrack = -1
        var selectedFormat: MediaFormat? = null
        for (index in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(index)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) {
                audioTrack = index
                selectedFormat = format
                break
            }
        }
        val inputFormat = selectedFormat ?: error("No se encontró una pista de audio decodificable.")
        val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: error("Formato de audio desconocido.")
        extractor.selectTrack(audioTrack)
        codec = MediaCodec.createDecoderByType(mime)
        codec.configure(inputFormat, null, null, 0)
        codec.start()
        codecStarted = true

        var sampleRate = inputFormat.getIntegerOr(MediaFormat.KEY_SAMPLE_RATE, 44_100).coerceAtLeast(8_000)
        var channels = inputFormat.getIntegerOr(MediaFormat.KEY_CHANNEL_COUNT, 2).coerceIn(1, 8)
        var encoding = AudioFormat.ENCODING_PCM_16BIT
        var resampler: StreamingResampler? = null
        var inputDone = false
        var outputDone = false
        var idleLoops = 0
        var lastProgress = -1
        val info = MediaCodec.BufferInfo()
        val coroutineContext = currentCoroutineContext()
        var channelScratch = FloatArray(channels)

        while (!outputDone) {
            coroutineContext.ensureActive()
            var didWork = false
            if (!inputDone) {
                val inputIndex = codec.dequeueInputBuffer(10_000)
                if (inputIndex >= 0) {
                    val inputBuffer = codec.getInputBuffer(inputIndex) ?: error("No se pudo leer el búfer de entrada del decodificador.")
                    inputBuffer.clear()
                    val size = extractor.readSampleData(inputBuffer, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime.coerceAtLeast(0L), extractor.sampleFlags)
                        extractor.advance()
                    }
                    didWork = true
                }
            }

            val outputIndex = codec.dequeueOutputBuffer(info, 10_000)
            when {
                outputIndex >= 0 -> {
                    didWork = true
                    if (info.size > 0) {
                        val outputBuffer = codec.getOutputBuffer(outputIndex)
                            ?: error("El decodificador devolvió un búfer de salida vacío.")
                        val data = outputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                        val safeStart = info.offset.coerceIn(0, data.capacity())
                        val safeEnd = (info.offset.toLong() + info.size).coerceIn(safeStart.toLong(), data.capacity().toLong()).toInt()
                        data.position(safeStart)
                        data.limit(safeEnd)
                        val bytesPerSample = when (encoding) {
                            AudioFormat.ENCODING_PCM_FLOAT -> 4
                            AudioFormat.ENCODING_PCM_8BIT -> 1
                            AudioFormat.ENCODING_PCM_16BIT -> 2
                            else -> error("El dispositivo decodificó un formato PCM no compatible: $encoding")
                        }
                        val frameBytes = channels * bytesPerSample
                        val frameCount = data.remaining() / frameBytes
                        if (resampler == null) resampler = StreamingResampler(sampleRate, writer)
                        if (channelScratch.size != channels) channelScratch = FloatArray(channels)
                        for (frame in 0 until frameCount) {
                            if ((frame and 0x3ff) == 0) coroutineContext.ensureActive()
                            for (channel in 0 until channels) {
                                val value = when (encoding) {
                                    AudioFormat.ENCODING_PCM_FLOAT -> data.float
                                    AudioFormat.ENCODING_PCM_8BIT -> ((data.get().toInt() and 0xff) - 128) / 128f
                                    else -> data.short / 32768f
                                }
                                channelScratch[channel] = value.coerceIn(-1f, 1f)
                            }
                            val left = channelScratch[0]
                            val right = if (channels > 1) channelScratch[1] else left
                            resampler.accept(left, right)
                        }
                        if (sourceDurationMs > 0L) {
                            val percent = ((info.presentationTimeUs / 1000L).toFloat() / sourceDurationMs).coerceIn(0f, 1f)
                            val bucket = (percent * 100).toInt()
                            if (bucket != lastProgress) {
                                lastProgress = bucket
                                progress(percent)
                            }
                        }
                    }
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                    codec.releaseOutputBuffer(outputIndex, false)
                }
                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val format = codec.outputFormat
                    sampleRate = format.getIntegerOr(MediaFormat.KEY_SAMPLE_RATE, sampleRate).coerceAtLeast(8_000)
                    channels = format.getIntegerOr(MediaFormat.KEY_CHANNEL_COUNT, channels).coerceIn(1, 8)
                    encoding = format.getIntegerOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    check(encoding == AudioFormat.ENCODING_PCM_16BIT || encoding == AudioFormat.ENCODING_PCM_FLOAT || encoding == AudioFormat.ENCODING_PCM_8BIT) {
                        "PCM de salida no compatible con RMusic Vocal Studio: $encoding"
                    }
                    if (resampler != null) error("El formato PCM cambió después de iniciar la decodificación.")
                    channelScratch = FloatArray(channels)
                    didWork = true
                }
            }
            idleLoops = if (didWork) 0 else idleLoops + 1
            check(idleLoops < 12_000) { "El decodificador dejó de entregar audio. Prueba con otro archivo." }
        }
    } finally {
        runCatching { writer.close() }
        if (codecStarted) runCatching { codec?.stop() }
        runCatching { codec?.release() }
        runCatching { extractor.release() }
    }
    val frames = rawFile.length() / 8L
    check(frames > MDX_CHUNK / 8) { "La canción es demasiado corta o no contiene audio válido." }
    return frames
}

private fun MediaFormat.getIntegerOr(key: String, fallback: Int): Int =
    runCatching { if (containsKey(key)) getInteger(key) else fallback }.getOrDefault(fallback)

private class RawFloatPcmReader(private val file: File, val frameCount: Long) : Closeable {
    private val random = RandomAccessFile(file, "r")

    fun readFrames(startFrame: Long, count: Int): StereoSamples {
        val left = FloatArray(count)
        val right = FloatArray(count)
        val validStart = max(0L, startFrame)
        val validEnd = min(frameCount, startFrame + count)
        if (validEnd <= validStart) return StereoSamples(left, right)
        val validCount = (validEnd - validStart).toInt()
        val destinationOffset = (validStart - startFrame).toInt()
        val bytes = ByteArray(validCount * 8)
        random.seek(validStart * 8L)
        random.readFully(bytes)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        repeat(validCount) { index ->
            left[destinationOffset + index] = buffer.float
            right[destinationOffset + index] = buffer.float
        }
        return StereoSamples(left, right)
    }

    override fun close() = random.close()
}

private class Pcm16WavWriter(private val file: File) : Closeable {
    private val output = BufferedOutputStream(FileOutputStream(file), 128 * 1024)
    private var dataBytes = 0L

    init { output.write(ByteArray(44)) }

    fun write(left: FloatArray, right: FloatArray, count: Int) {
        if (count <= 0) return
        val bytes = ByteArray(count * 4)
        var offset = 0
        for (index in 0 until count) {
            val l = (left[index].coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
            val r = (right[index].coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
            bytes[offset++] = (l and 0xff).toByte()
            bytes[offset++] = ((l shr 8) and 0xff).toByte()
            bytes[offset++] = (r and 0xff).toByte()
            bytes[offset++] = ((r shr 8) and 0xff).toByte()
        }
        output.write(bytes)
        dataBytes += bytes.size
    }

    override fun close() {
        output.flush()
        output.close()
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.writeBytes("RIFF")
            writeLeInt(raf, (dataBytes + 36L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            raf.writeBytes("WAVE")
            raf.writeBytes("fmt ")
            writeLeInt(raf, 16)
            writeLeShort(raf, 1)
            writeLeShort(raf, 2)
            writeLeInt(raf, MDX_RATE)
            writeLeInt(raf, MDX_RATE * 4)
            writeLeShort(raf, 4)
            writeLeShort(raf, 16)
            raf.writeBytes("data")
            writeLeInt(raf, dataBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        }
    }

    private fun writeLeShort(file: RandomAccessFile, value: Int) {
        file.write(value and 0xff)
        file.write((value ushr 8) and 0xff)
    }

    private fun writeLeInt(file: RandomAccessFile, value: Int) {
        file.write(value and 0xff)
        file.write((value ushr 8) and 0xff)
        file.write((value ushr 16) and 0xff)
        file.write((value ushr 24) and 0xff)
    }
}

/** Cuanto falta, a partir de lo que tardaron los trozos ya hechos. Devuelve null hasta tener una medida fiable. */
internal fun estimateRemainingMs(doneChunks: Int, totalChunks: Int, elapsedMs: Long): Long? {
    if (doneChunks <= 0 || totalChunks <= 0 || elapsedMs <= 0L) return null
    val remaining = (totalChunks - doneChunks).coerceAtLeast(0)
    return elapsedMs * remaining / doneChunks
}

/**
 * Igual que [estimateRemainingMs] pero sin contar el primer trozo, que puede incluir la comparacion GPU/CPU y tardar mucho mas.
 * Con un solo trozo hecho no hay medida fiable todavia y devuelve null ("calculando...").
 */
internal fun estimateRemainingSkippingFirst(doneChunks: Int, totalChunks: Int, firstChunkMs: Long, elapsedMs: Long): Long? {
    if (doneChunks < 2) return null
    val restDone = doneChunks - 1
    val restMs = (elapsedMs - firstChunkMs).coerceAtLeast(1L)
    val remaining = (totalChunks - doneChunks).coerceAtLeast(0)
    return restMs * remaining / restDone
}

/** "unos 3 min", "unos 40 s", "menos de 10 s": un numero que la persona pueda leer de un vistazo. */
internal fun formatRemaining(ms: Long): String {
    val s = (ms / 1000L).coerceAtLeast(0L)
    return when {
        s < 10L -> "menos de 10 s"
        s < 60L -> "unos ${(s + 5L) / 10L * 10L} s"
        else -> {
            val min = (s + 30L) / 60L
            if (min < 60L) "unos $min min" else "mas de 1 h"
        }
    }
}

/** Recuerda por telefono si la GPU funciona con este modelo: 1 = verificada, -1 = fallo (no insistir), 0 = sin probar. */
internal object GpuVerdict {
    private const val KEY = "mdx_gpu_verdict_v1"
    private fun prefs(context: Context) = context.getSharedPreferences("vocal_studio", Context.MODE_PRIVATE)
    fun read(context: Context): Int = prefs(context).getInt(KEY, 0)
    fun write(context: Context, value: Int) { prefs(context).edit().putInt(KEY, value).apply() }
    fun reset(context: Context) { prefs(context).edit().remove(KEY).apply() }
}

/** Donde corre el modelo: la GPU si el telefono la soporta y la prueba salio bien, y si no la CPU. */
internal enum class MdxBackend(val etiqueta: String) { GPU("GPU"), CPU("procesador") }

/**
 * Decide si la salida de la GPU es de fiar comparandola con la de la CPU para la misma entrada.
 * Una GPU defectuosa suele fallar en silencio (ceros, NaN o ruido), asi que no basta con que "no de error".
 */
internal fun gpuOutputMatchesCpu(gpu: FloatArray, cpu: FloatArray): Boolean {
    if (gpu.size != cpu.size || cpu.isEmpty()) return false
    var errEnergy = 0.0
    var refEnergy = 0.0
    for (i in cpu.indices) {
        val g = gpu[i]
        if (!g.isFinite()) return false
        val d = (g - cpu[i]).toDouble()
        errEnergy += d * d
        refEnergy += cpu[i].toDouble() * cpu[i].toDouble()
    }
    if (refEnergy <= 1e-12) return errEnergy <= 1e-12
    // La GPU calcula en media precision: se tolera ruido pequeno (error relativo de energia menor del 2 %).
    return errEnergy / refEnergy < 0.02
}

/** Que hacer con un trozo calculado en GPU, segun lo que se sabe de ella. Es pura para poder probarla sin TFLite. */
internal enum class GpuChunkAction {
    /** Usar el resultado de la GPU tal cual (ya verificada en otra ocasion). */
    UseGpu,
    /** Calcular el mismo trozo en CPU y compararlos (primera vez en este telefono). */
    CompareWithCpu,
    /** La GPU fallo al ejecutar: seguir con el procesador. */
    FallBackToCpu,
}

internal fun decideGpuChunk(gpuRan: Boolean, alreadyVerified: Boolean): GpuChunkAction = when {
    !gpuRan -> GpuChunkAction.FallBackToCpu
    alreadyVerified -> GpuChunkAction.UseGpu
    else -> GpuChunkAction.CompareWithCpu
}

/** Veredicto tras comparar: la GPU se queda solo si su salida se parece a la de la CPU. */
internal fun gpuVerdictAfterCompare(gpu: FloatArray, cpu: FloatArray): Int = if (gpuOutputMatchesCpu(gpu, cpu)) 1 else -1

internal class Mdx9482Engine(private val modelFile: File, preferGpu: Boolean = true, private var gpuVerified: Boolean = false, private val cpuThreads: Int = 0) : Closeable, ChunkEngine {
    private val inputFloatCount = 4 * MDX_DIM_F * MDX_DIM_T
    private val inputBuffer = ByteBuffer.allocateDirect(inputFloatCount * 4).order(ByteOrder.nativeOrder())
    private val outputBuffer = ByteBuffer.allocateDirect(inputFloatCount * 4).order(ByteOrder.nativeOrder())
    private val outputFloats = FloatArray(inputFloatCount)
    private var interpreter: Interpreter
    private var gpuDelegate: AutoCloseable? = null
    /** Donde corre ahora. Puede pasar de GPU a procesador si la verificacion del primer trozo falla. */
    var backend: MdxBackend
        private set
    /** true si en esta apertura se comparo la GPU con la CPU y salio bien (para recordarlo y no repetir la prueba). */
    var gpuJustVerified: Boolean = false
        private set
    /** true si hubo que descartar la GPU porque su salida no coincidia con la de la CPU o fallo al ejecutar. */
    var gpuRejected: Boolean = false
        private set

    init {
        var built: Interpreter? = null
        if (preferGpu) {
            // Throwable a proposito: un UnsatisfiedLinkError (falta la libreria nativa) o un fallo del driver no deben tumbar la separacion.
            built = try { buildGpuInterpreter(modelFile) } catch (t: Throwable) { null }
        }
        backend = if (built != null) MdxBackend.GPU else MdxBackend.CPU
        if (built == null) built = buildCpuInterpreter(modelFile)
        interpreter = built
        validateShapes(interpreter)
    }

    private fun buildCpuInterpreter(modelFile: File): Interpreter {
        val options = Interpreter.Options()
        options.setNumThreads(if (cpuThreads > 0) cpuThreads else Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
        val it = Interpreter(modelFile, options)
        it.allocateTensors()
        return it
    }

    private fun run(it: Interpreter, input: FloatArray, out: FloatArray) {
        inputBuffer.clear(); inputBuffer.asFloatBuffer().put(input); inputBuffer.position(0)
        outputBuffer.clear()
        it.run(inputBuffer, outputBuffer)
        outputBuffer.position(0); outputBuffer.asFloatBuffer().get(out)
    }

    /** Crea el delegado de GPU. NO ejecuta nada: la comparacion con la CPU se hace con el primer trozo real. */
    private fun buildGpuInterpreter(modelFile: File): Interpreter? {
        val compat = org.tensorflow.lite.gpu.CompatibilityList()
        if (!compat.isDelegateSupportedOnThisDevice) return null
        val delegate = org.tensorflow.lite.gpu.GpuDelegate(compat.bestOptionsForThisDevice)
        var gpu: Interpreter? = null
        try {
            gpu = Interpreter(modelFile, Interpreter.Options().addDelegate(delegate))
            gpu.allocateTensors()
            gpuDelegate = delegate
            return gpu
        } catch (t: Throwable) {
            runCatching { gpu?.close() }
            runCatching { delegate.close() }
            return null
        }
    }

    private fun validateShapes(interp: Interpreter) {
        val inputShape = interp.getInputTensor(0).shape()
        val outputShape = interp.getOutputTensor(0).shape()
        check(inputShape.contentEquals(intArrayOf(1, 4, MDX_DIM_F, MDX_DIM_T))) {
            "La forma de entrada del modelo no coincide con el esperado: ${inputShape.joinToString()}"
        }
        check(outputShape.contentEquals(inputShape)) { "La forma de salida del modelo no coincide con su entrada." }
        check(interp.getInputTensor(0).dataType() == DataType.FLOAT32) { "La entrada del modelo no usa tensores float32." }
        check(interp.getOutputTensor(0).dataType() == DataType.FLOAT32) { "La salida del modelo no usa tensores float32." }
    }

    /** Pasa de la GPU al procesador a mitad de trabajo, sin perder lo ya hecho. */
    private fun fallBackToCpu() {
        runCatching { interpreter.close() }
        runCatching { gpuDelegate?.close() }
        gpuDelegate = null
        interpreter = buildCpuInterpreter(modelFile)
        backend = MdxBackend.CPU
        gpuRejected = true
    }

    /**
     * Separa un trozo. Si corre en GPU y aun no esta verificada, el PRIMER trozo se calcula tambien en CPU: se comparan
     * y se usa el resultado de la CPU. Asi la comprobacion no cuesta un trozo extra (ese trozo ya habia que calcularlo)
     * y una GPU que falla en silencio (ceros, NaN, ruido) se descarta antes de estropear la cancion.
     * Los dos interpretes conviven durante la comparacion: no se recrea la GPU (compilar sus shaders es lento).
     */
    override fun separateSpectrogram(input: FloatArray): FloatArray {
        if (backend == MdxBackend.GPU) {
            val gpuOk = try { run(interpreter, input, outputFloats); true } catch (t: Throwable) { false }
            val action = decideGpuChunk(gpuOk, gpuVerified)
            if (action == GpuChunkAction.FallBackToCpu) { fallBackToCpu() }   // la GPU fallo al ejecutar: se sigue con el procesador
            else if (action == GpuChunkAction.UseGpu) return outputFloats      // ya verificada en otra ocasion: sin comparar
            else {
                val gpuOut = outputFloats.copyOf()
                val cpu = buildCpuInterpreter(modelFile)
                try { run(cpu, input, outputFloats) } catch (t: Throwable) { runCatching { cpu.close() }; return gpuOut.also { gpuOut.copyInto(outputFloats) } }
                if (gpuVerdictAfterCompare(gpuOut, outputFloats) == 1) {
                    runCatching { cpu.close() }                  // la GPU es de fiar: se queda y la CPU sobra
                    gpuVerified = true; gpuJustVerified = true
                } else {
                    runCatching { interpreter.close() }; runCatching { gpuDelegate?.close() }; gpuDelegate = null
                    interpreter = cpu; backend = MdxBackend.CPU; gpuRejected = true
                }
                return outputFloats                              // aqui ya esta la salida de la CPU, la de referencia
            }
        }
        run(interpreter, input, outputFloats)
        return outputFloats
    }

    override fun close() {
        runCatching { interpreter.close() }
        runCatching { gpuDelegate?.close() }
    }
}

internal class Mdx9482Dsp {
    private val fft = FloatFFT_1D(MDX_N_FFT.toLong())
    private val window = FloatArray(MDX_N_FFT) { index ->
        (0.5 - 0.5 * cos(2.0 * PI * index / MDX_N_FFT)).toFloat()
    }
    private val leftFft = FloatArray(MDX_N_FFT * 2)
    private val rightFft = FloatArray(MDX_N_FFT * 2)
    private val packed = FloatArray(4 * MDX_DIM_F * MDX_DIM_T)
    private val synthesisLeft = FloatArray(MDX_CHUNK + MDX_N_FFT)
    private val synthesisRight = FloatArray(MDX_CHUNK + MDX_N_FFT)
    private val envelope = FloatArray(MDX_CHUNK + MDX_N_FFT)

    fun stft(samples: StereoSamples): FloatArray {
        packed.fill(0f)
        for (frame in 0 until MDX_DIM_T) {
            val frameStart = frame * MDX_HOP - MDX_TRIM
            for (sampleIndex in 0 until MDX_N_FFT) {
                val sourceIndex = reflectIndex(frameStart + sampleIndex, MDX_CHUNK)
                leftFft[sampleIndex * 2] = samples.left[sourceIndex] * window[sampleIndex]
                leftFft[sampleIndex * 2 + 1] = 0f
                rightFft[sampleIndex * 2] = samples.right[sourceIndex] * window[sampleIndex]
                rightFft[sampleIndex * 2 + 1] = 0f
            }
            fft.complexForward(leftFft)
            fft.complexForward(rightFft)
            for (bin in 0 until MDX_DIM_F) {
                val leftBase = (bin * MDX_DIM_T) + frame
                val rightBase = ((2 * MDX_DIM_F + bin) * MDX_DIM_T) + frame
                packed[leftBase] = leftFft[bin * 2]
                packed[(MDX_DIM_F * MDX_DIM_T) + leftBase] = leftFft[bin * 2 + 1]
                packed[rightBase] = rightFft[bin * 2]
                packed[(3 * MDX_DIM_F * MDX_DIM_T) + leftBase] = rightFft[bin * 2 + 1]
            }
        }
        return packed
    }

    fun istft(prediction: FloatArray): StereoSamples {
        synthesisLeft.fill(0f)
        synthesisRight.fill(0f)
        envelope.fill(0f)
        for (frame in 0 until MDX_DIM_T) {
            fillComplex(prediction, frame, 0, leftFft)
            fillComplex(prediction, frame, 1, rightFft)
            fft.complexInverse(leftFft, true)
            fft.complexInverse(rightFft, true)
            val start = frame * MDX_HOP
            for (sampleIndex in 0 until MDX_N_FFT) {
                val win = window[sampleIndex]
                val target = start + sampleIndex
                synthesisLeft[target] += leftFft[sampleIndex * 2] * win
                synthesisRight[target] += rightFft[sampleIndex * 2] * win
                envelope[target] += win * win
            }
        }
        val left = FloatArray(MDX_CHUNK)
        val right = FloatArray(MDX_CHUNK)
        for (index in 0 until MDX_CHUNK) {
            val sourceIndex = index + MDX_TRIM
            val norm = envelope[sourceIndex]
            if (norm > 1e-8f) {
                left[index] = synthesisLeft[sourceIndex] / norm
                right[index] = synthesisRight[sourceIndex] / norm
            }
        }
        return StereoSamples(left, right)
    }

    private fun fillComplex(values: FloatArray, frame: Int, channel: Int, destination: FloatArray) {
        destination.fill(0f)
        val realPlane = channel * 2
        val imagPlane = realPlane + 1
        for (bin in 0 until MDX_DIM_F) {
            val index = ((realPlane * MDX_DIM_F + bin) * MDX_DIM_T) + frame
            val imagIndex = ((imagPlane * MDX_DIM_F + bin) * MDX_DIM_T) + frame
            val real = values[index]
            val imag = if (bin == 0) 0f else values[imagIndex]
            destination[2 * bin] = real
            destination[2 * bin + 1] = imag
            if (bin > 0) {
                val mirror = MDX_N_FFT - bin
                destination[2 * mirror] = real
                destination[2 * mirror + 1] = -imag
            }
        }
        // The Nyquist bin is intentionally zero: the model tensor ends before that bin.
    }

    private fun reflectIndex(index: Int, length: Int): Int {
        if (index < 0) return (-index).coerceIn(0, length - 1)
        if (index >= length) return (2 * length - 2 - index).coerceIn(0, length - 1)
        return index
    }
}

internal suspend fun separateWithMdx(
    context: Context,
    sourceUri: Uri,
    title: String,
    sourceDurationMs: Long,
    modelFile: File,
    ultra: Boolean = false,
    onProgress: (Float, String) -> Unit,
): VocalStemResult = withContext(Dispatchers.IO) {
    val tempDir = File(context.cacheDir, "vocal_studio").apply { mkdirs() }
    val stamp = System.currentTimeMillis()
    val rawFile = File(tempDir, "source_$stamp.f32")
    val vocalFile = File(tempDir, "vocals_$stamp.wav")
    val instrumentalFile = File(tempDir, "instrumental_$stamp.wav")
    try {
        currentCoroutineContext().ensureActive()
        onProgress(0.01f, "Decodificando y convirtiendo a 44,1 kHz…")
        val frameCount = decodeToRawPcm(context, sourceUri, rawFile, sourceDurationMs) { value ->
            onProgress(0.02f + value * 0.13f, "Preparando audio… ${(value * 100).toInt()}%")
        }
        currentCoroutineContext().ensureActive()
        onProgress(0.16f, "Cargando el separador neuronal…")
        // El delegado de GPU exige crearse y ejecutarse en el MISMO hilo: Dispatchers.IO puede reanudar la corrutina en otro.
        // Por eso todo el motor (crear, inferir, cerrar) vive en un unico hilo dedicado.
        val engineThread = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "rmusic-separador").apply { priority = Thread.NORM_PRIORITY } }
        val engineDispatcher = engineThread.asCoroutineDispatcher()
        try {
        // Aunque llegue pedido el modo ultra, en un telefono no compatible se hace la separacion normal: nunca se fuerza.
        if (ultra && ultraSupportOf(context) is UltraSupport.Supported) {
            separateUltra(context, rawFile, frameCount, vocalFile, instrumentalFile, modelFile, onProgress)
        } else
        withContext(engineDispatcher) {
        val verdict = GpuVerdict.read(context)
        // -1: la GPU ya fallo en este telefono, no se vuelve a intentar. 1: ya verificada, se usa sin repetir la comparacion.
        val engine = Mdx9482Engine(modelFile, preferGpu = verdict >= 0, gpuVerified = verdict == 1)
        // Si ya se sabe que la GPU no sirve en este telefono (o no existe), se registra de una vez.
        if (verdict == 0 && engine.backend == MdxBackend.CPU) GpuVerdict.write(context, -1)
        onProgress(0.18f, "Preparando el primer trozo con ${engine.backend.etiqueta}…")
        try {
            RawFloatPcmReader(rawFile, frameCount).use { mixReader ->
                RawFloatPcmReader(rawFile, frameCount).use { residualReader ->
                    Pcm16WavWriter(vocalFile).use { vocalWriter ->
                        Pcm16WavWriter(instrumentalFile).use { instrumentalWriter ->
                            val dsp = Mdx9482Dsp()
                            val chunkSize = MDX_CHUNK
                            val genSize = chunkSize - 2 * MDX_TRIM
                            val stride = (genSize * (1.0 - MDX_OVERLAP)).roundToInt().coerceIn(1, genSize)
                            val overlap = genSize - stride
                            val chunkCount = if (frameCount <= genSize) 1 else ceil((frameCount - genSize).toDouble() / stride).toInt() + 1
                            // Trapecio de referencia: rampa de entrada positiva y rampa de salida complementaria.
                            val rampUp = FloatArray(overlap) { index -> (index + 1f) / (overlap + 1f) }
                            var pendingLeft = FloatArray(overlap)
                            var pendingRight = FloatArray(overlap)
                            var outputCursor = 0L

                            fun emit(blockLeft: FloatArray, blockRight: FloatArray) {
                                val available = (frameCount - outputCursor).coerceAtLeast(0L)
                                val count = min(blockLeft.size.toLong(), available).toInt()
                                if (count <= 0) return
                                val original = residualReader.readFrames(outputCursor, count)
                                val instrumentalLeft = FloatArray(count)
                                val instrumentalRight = FloatArray(count)
                                for (index in 0 until count) {
                                    val vocalL = (blockLeft[index] * MDX_OUTPUT_GAIN).coerceIn(-1f, 1f)
                                    val vocalR = (blockRight[index] * MDX_OUTPUT_GAIN).coerceIn(-1f, 1f)
                                    instrumentalLeft[index] = ((original.left[index] - vocalL) * MDX_OUTPUT_GAIN).coerceIn(-1f, 1f)
                                    instrumentalRight[index] = ((original.right[index] - vocalR) * MDX_OUTPUT_GAIN).coerceIn(-1f, 1f)
                                    blockLeft[index] = vocalL
                                    blockRight[index] = vocalR
                                }
                                vocalWriter.write(blockLeft, blockRight, count)
                                instrumentalWriter.write(instrumentalLeft, instrumentalRight, count)
                                outputCursor += count
                            }

                            val inferenceStart = System.nanoTime()
                            var firstChunkMs = 0L
                            for (chunkIndex in 0 until chunkCount) {
                                currentCoroutineContext().ensureActive()
                                val sourceStart = chunkIndex.toLong() * stride - MDX_TRIM
                                val inputSamples = mixReader.readFrames(sourceStart, chunkSize)
                                val spectrogram = dsp.stft(inputSamples)
                                val prediction = engine.separateSpectrogram(spectrogram)
                                if (chunkIndex == 0) {
                                    // El primer trozo ya paso por la comparacion GPU contra CPU: se recuerda el veredicto.
                                    when {
                                        engine.gpuJustVerified -> GpuVerdict.write(context, 1)
                                        engine.gpuRejected -> GpuVerdict.write(context, -1)
                                    }
                                }
                                val reconstructed = dsp.istft(prediction)
                                val generatedLeft = reconstructed.left.copyOfRange(MDX_TRIM, MDX_TRIM + genSize)
                                val generatedRight = reconstructed.right.copyOfRange(MDX_TRIM, MDX_TRIM + genSize)

                                if (chunkIndex == 0) {
                                    emit(generatedLeft.copyOfRange(0, stride), generatedRight.copyOfRange(0, stride))
                                } else {
                                    val mixedLeft = FloatArray(overlap)
                                    val mixedRight = FloatArray(overlap)
                                    for (index in 0 until overlap) {
                                        val weightIn = rampUp[index]
                                        val weightOut = 1f - weightIn
                                        val denominator = (weightIn + weightOut).coerceAtLeast(1e-6f)
                                        mixedLeft[index] = (pendingLeft[index] * weightOut + generatedLeft[index] * weightIn) / denominator
                                        mixedRight[index] = (pendingRight[index] * weightOut + generatedRight[index] * weightIn) / denominator
                                    }
                                    emit(mixedLeft, mixedRight)
                                    if (stride > overlap) {
                                        emit(
                                            generatedLeft.copyOfRange(overlap, stride),
                                            generatedRight.copyOfRange(overlap, stride)
                                        )
                                    }
                                }
                                pendingLeft = generatedLeft.copyOfRange(stride, genSize)
                                pendingRight = generatedRight.copyOfRange(stride, genSize)
                                val value = (chunkIndex + 1f) / chunkCount
                                val elapsedMs = (System.nanoTime() - inferenceStart) / 1_000_000L
                                if (chunkIndex == 0) firstChunkMs = elapsedMs
                                val faltan = estimateRemainingSkippingFirst(chunkIndex + 1, chunkCount, firstChunkMs, elapsedMs)
                                val resto = when {
                                    chunkIndex + 1 >= chunkCount -> ""
                                    faltan != null -> " · faltan ${formatRemaining(faltan)}"
                                    else -> " · calculando el tiempo…"
                                }
                                onProgress(0.16f + value * 0.78f, "Separando con ${engine.backend.etiqueta}… ${(value * 100).toInt()}%$resto")
                            }
                            if (pendingLeft.isNotEmpty()) emit(pendingLeft, pendingRight)
                            check(outputCursor == frameCount) { "La separación generó una duración distinta al audio original." }
                        }
                    }
                }
            }
        } finally {
            engine.close()
        }
        }
        } finally {
            engineThread.shutdown()
        }
        currentCoroutineContext().ensureActive()
        onProgress(0.96f, "Guardando las dos pistas…")
                var vocalUri: Uri? = null
        try {
            val firstUri = publishStem(context, vocalFile, vocalStemName(title))
            vocalUri = firstUri
            val instrumentalUri = publishStem(context, instrumentalFile, instrumentalStemName(title))
            onProgress(1f, "Separación terminada")
            VocalStemResult(title, firstUri, instrumentalUri, frameCount * 1000L / MDX_RATE)
        } catch (t: Throwable) {
            // Si no se pueden guardar las dos pistas, no dejar una sola salida huérfana.
            vocalUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
            throw t
        }
    } finally {
        rawFile.delete()
        vocalFile.delete()
        instrumentalFile.delete()
    }
}

private fun publishStem(context: Context, source: File, displayName: String): Uri {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, "audio/wav")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/$STEMS_FOLDER")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val destination = context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Android no permitió crear el archivo en Music/RMusic Stems.")
        try {
            context.contentResolver.openOutputStream(destination, "w")?.use { output ->
                FileInputStream(source).use { input -> input.copyTo(output, 128 * 1024) }
            } ?: error("No se pudo escribir la pista separada.")
            val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            context.contentResolver.update(destination, ready, null, null)
            return destination
        } catch (t: Throwable) {
            context.contentResolver.delete(destination, null, null)
            throw t
        }
    }
    val music = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir, "RMusic Stems")
    music.mkdirs()
    val destination = File(music, displayName)
    FileInputStream(source).use { input -> FileOutputStream(destination).use { output -> input.copyTo(output, 128 * 1024) } }
    return Uri.fromFile(destination)
}

@Composable
internal fun VocalStudioSection(tracks: List<Track>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var search by remember { mutableStateOf("") }
    var selectedTrack by remember(tracks) { mutableStateOf(tracks.firstOrNull()) }
    var menuOpen by remember { mutableStateOf(false) }
    var modelReady by remember { mutableStateOf(VocalModelStore.isInstalled(context)) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var status by remember { mutableStateOf(if (modelReady) "Modelo listo. La separación funciona sin subir audio a la nube." else "Necesita internet la primera vez: el modelo neuronal se descarga una sola vez (~$VOCAL_MODEL_MB MB). Después funciona sin conexión.") }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<VocalStemResult?>(null) }
    val filtered = remember(tracks, search) {
        val q = search.trim()
        if (q.isBlank()) tracks.take(80) else tracks.filter { it.title.contains(q, true) || it.artist.contains(q, true) }.take(80)
    }

    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = Fg, modifier = Modifier.size(21.dp))
            Spacer(Modifier.width(9.dp))
            Text("Vocal Studio", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        }
        Text(
            "Separa una canción en dos pistas: voz y acompañamiento instrumental. El modelo se ejecuta en este teléfono; el audio original no se envía a servidores. Las dos salidas se guardan como WAV estéreo en Music/RMusic Stems.",
            color = Tx2, fontSize = 13.sp
        )
        Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(22.dp), strong = true).padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Canción para separar", fontWeight = FontWeight.SemiBold)
            Text(selectedTrack?.let { "${it.title} · ${it.artist}" } ?: "No hay canciones disponibles", color = Tx2, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            OutlinedTextField(
                value = search,
                onValueChange = { search = it; menuOpen = true },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Filtrar biblioteca") }
            )
            OutlinedButton(onClick = { menuOpen = true }, enabled = tracks.isNotEmpty() && !busy, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.MusicNote, null)
                Spacer(Modifier.width(7.dp))
                Text("Elegir canción")
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                filtered.forEach { track ->
                    OMenuItem(
                        text = {
                            Column {
                                Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(track.artist, color = Tx2, fontSize = 11.sp)
                            }
                        },
                        onClick = { selectedTrack = track; result = null; error = null; menuOpen = false }
                    )
                }
            }
            if (!modelReady) {
                Button(
                    enabled = !busy && tracks.isNotEmpty(),
                    onClick = {
                        busy = true
                        error = null
                        progress = 0f
                        scope.launch {
                            try {
                                VocalModelStore.ensureDownloaded(context) { value ->
                                    scope.launch(Dispatchers.Main) {
                                        progress = value
                                        status = "Descargando modelo neuronal… ${(value * 100).toInt()}%"
                                    }
                                }
                                modelReady = true
                                status = "Modelo instalado y verificado. Ya puedes separar sin conexión."
                            } catch (t: Throwable) {
                                if (t is CancellationException) throw t
                                error = t.message ?: "No se pudo descargar el modelo."
                            } finally {
                                busy = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.SaveAlt, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Descargar modelo (~$VOCAL_MODEL_MB MB)")
                }
            } else {
                Button(
                    enabled = !busy && selectedTrack != null,
                    onClick = {
                        val track = selectedTrack ?: return@Button
                        busy = true
                        error = null
                        result = null
                        progress = 0f
                        scope.launch {
                            try {
                                val modelFile = VocalModelStore.ensureDownloaded(context) { }
                                val separated = separateWithMdx(context, track.uri, track.title, track.durationMs, modelFile) { value, message ->
                                    scope.launch(Dispatchers.Main) { progress = value; status = message }
                                }
                                result = separated
                                status = "Separación terminada. Las dos pistas están guardadas en Music/RMusic Stems."
                            } catch (t: Throwable) {
                                if (t is CancellationException) throw t
                                error = t.message ?: "No se pudo separar esta canción."
                                status = "La separación no terminó."
                            } finally {
                                busy = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Mic, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (busy) "Procesando…" else "Separar voz + instrumental")
                }
            }
            if (busy) {
                LinearProgressIndicator(progress = progress.coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth())
                Text(status, color = Tx2, fontSize = 12.sp)
            } else {
                Text(status, color = Tx2, fontSize = 12.sp)
            }
            Text("La primera separación puede tardar varios minutos y necesita espacio libre para dos WAV. Entrega 2 pistas (voz e instrumental); todavía no separa bajo, batería ni instrumentos individuales.", color = Tx2, fontSize = 11.sp)
            error?.let { Text(it, color = Fg, fontSize = 12.sp) }
        }
        result?.let { StemPreview(context, it) }
    }
}

@Composable
private fun StemPreview(context: Context, result: VocalStemResult) {
    val vocalPlayer = remember(result.vocalsUri) { MediaPlayer() }
    val instrumentalPlayer = remember(result.instrumentalUri) { MediaPlayer() }
    var readyCount by remember(result) { mutableIntStateOf(0) }
    var failed by remember(result) { mutableStateOf(false) }
    var playing by remember(result) { mutableStateOf(false) }
    var positionMs by remember(result) { mutableIntStateOf(0) }
    var vocalVolume by remember(result) { mutableStateOf(1f) }
    var instrumentalVolume by remember(result) { mutableStateOf(1f) }
    val duration = result.durationMs.coerceAtLeast(1L).toInt()

    DisposableEffect(result) {
        vocalPlayer.setOnPreparedListener {
            readyCount = (readyCount + 1).coerceAtMost(2)
            vocalPlayer.setVolume(vocalVolume, vocalVolume)
        }
        instrumentalPlayer.setOnPreparedListener {
            readyCount = (readyCount + 1).coerceAtMost(2)
            instrumentalPlayer.setVolume(instrumentalVolume, instrumentalVolume)
        }
        vocalPlayer.setOnErrorListener { _, _, _ -> failed = true; true }
        instrumentalPlayer.setOnErrorListener { _, _, _ -> failed = true; true }
        vocalPlayer.setOnCompletionListener {
            runCatching { if (instrumentalPlayer.isPlaying) instrumentalPlayer.pause() }
            playing = false
            positionMs = 0
            runCatching { vocalPlayer.seekTo(0); instrumentalPlayer.seekTo(0) }
        }
        runCatching { vocalPlayer.setDataSource(context, result.vocalsUri); vocalPlayer.prepareAsync() }.onFailure { failed = true }
        runCatching { instrumentalPlayer.setDataSource(context, result.instrumentalUri); instrumentalPlayer.prepareAsync() }.onFailure { failed = true }
        onDispose {
            runCatching { if (vocalPlayer.isPlaying) vocalPlayer.stop() }
            runCatching { if (instrumentalPlayer.isPlaying) instrumentalPlayer.stop() }
            runCatching { vocalPlayer.release() }
            runCatching { instrumentalPlayer.release() }
        }
    }

    LaunchedEffect(playing, readyCount) {
        while (playing && readyCount == 2) {
            val vocalPosition = runCatching { vocalPlayer.currentPosition }.getOrDefault(positionMs).coerceIn(0, duration)
            val instrumentalPosition = runCatching { instrumentalPlayer.currentPosition }.getOrDefault(vocalPosition)
            // Mantener ambas pistas cerca del mismo punto sin estar buscando en cada fotograma.
            if (abs(vocalPosition - instrumentalPosition) > 180) {
                runCatching { instrumentalPlayer.seekTo(vocalPosition) }
            }
            positionMs = vocalPosition
            if (!runCatching { vocalPlayer.isPlaying }.getOrDefault(false) && positionMs >= duration - 300) playing = false
            delay(180)
        }
    }

    Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(22.dp), strong = true).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Pistas separadas", fontWeight = FontWeight.Bold)
        Text(result.title, color = Tx2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Mic, null)
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text("Voz", fontWeight = FontWeight.SemiBold)
                Text("${result.title}_Voz.wav", color = Tx2, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text("Volumen de voz · ${(vocalVolume * 100).roundToInt()}%", color = Tx2, fontSize = 11.sp)
        Slider(value = vocalVolume, onValueChange = { vocalVolume = it; runCatching { vocalPlayer.setVolume(it, it) } }, enabled = readyCount == 2)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.MusicNote, null)
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text("Instrumental", fontWeight = FontWeight.SemiBold)
                Text("${result.title}_Instrumental.wav", color = Tx2, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text("Volumen instrumental · ${(instrumentalVolume * 100).roundToInt()}%", color = Tx2, fontSize = 11.sp)
        Slider(value = instrumentalVolume, onValueChange = { instrumentalVolume = it; runCatching { instrumentalPlayer.setVolume(it, it) } }, enabled = readyCount == 2)
        Slider(
            value = (positionMs.toFloat() / duration).coerceIn(0f, 1f),
            onValueChange = {
                positionMs = (it * duration).roundToInt()
                if (readyCount == 2) {
                    runCatching { vocalPlayer.seekTo(positionMs) }
                    runCatching { instrumentalPlayer.seekTo(positionMs) }
                }
            },
            enabled = readyCount == 2,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatStemTime(positionMs.toLong()), color = Tx2, fontSize = 11.sp)
            Text(formatStemTime(result.durationMs), color = Tx2, fontSize = 11.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = readyCount == 2 && !failed,
                onClick = {
                    if (playing) {
                        runCatching { vocalPlayer.pause() }
                        runCatching { instrumentalPlayer.pause() }
                        playing = false
                    } else {
                        try {
                            vocalPlayer.seekTo(positionMs)
                            instrumentalPlayer.seekTo(positionMs)
                            vocalPlayer.start()
                            instrumentalPlayer.start()
                            playing = true
                        } catch (_: Throwable) {
                            runCatching { vocalPlayer.pause() }
                            runCatching { instrumentalPlayer.pause() }
                            playing = false
                            failed = true
                        }
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null)
                Spacer(Modifier.width(6.dp))
                Text(if (playing) "Pausar ambas" else if (readyCount == 2) "Escuchar ambas" else "Preparando…")
            }
            OutlinedButton(
                enabled = readyCount == 2,
                onClick = {
                    runCatching { vocalPlayer.seekTo(0); instrumentalPlayer.seekTo(0) }
                    positionMs = 0
                }
            ) { Text("Reiniciar") }
        }
        if (failed) Text("No se pudieron abrir las pistas. Están guardadas en Music/RMusic Stems.", color = Tx2, fontSize = 11.sp)
    }
}

private fun formatStemTime(ms: Long): String {
    val seconds = (ms / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(seconds / 60L, seconds % 60L)
}

private val Danger = androidx.compose.ui.graphics.Color(0xFFFF5A52)

internal const val MDX_RATE = 44_100
private const val MDX_N_FFT = 6_144
private const val MDX_DIM_F = 3_072
private const val MDX_DIM_T = 256
private const val MDX_HOP = 1_024
internal const val MDX_TRIM = MDX_N_FFT / 2
internal const val MDX_CHUNK = MDX_HOP * (MDX_DIM_T - 1)
internal const val MDX_OVERLAP = 0.10
internal const val MDX_OUTPUT_GAIN = 1f // Sin normalización adicional: conserva la ganancia de la separación.


/** Los pasos reales de la separacion, con el modelo, el motor y el guardado de verdad. */
internal class RealSeparationSteps(private val context: Context, private val track: Track, private val ultra: Boolean = false) : SeparationSteps {
    private var modelFile: File? = null
    override fun hasInternet(): Boolean = hasInternet(context)
    override fun modelInstalled(): Boolean = VocalModelStore.isInstalled(context)
    override suspend fun ensureModel(onProgress: (Float) -> Unit) {
        modelFile = VocalModelStore.ensureDownloaded(context, onProgress)
    }
    override suspend fun separate(onProgress: (Float, String) -> Unit): Pair<Uri, Uri> {
        val file = modelFile ?: error("El modelo no esta listo.")
        val r = separateWithMdx(context, track.uri, track.title, track.durationMs, file, ultra, onProgress)
        return r.vocalsUri to r.instrumentalUri
    }
}

/** ¿Hay una red con salida a internet ahora mismo? (Solo hace falta para bajar el modelo la primera vez.) */
internal fun hasInternet(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

/** Tamaño aproximado del modelo que se descarga una sola vez, en MB, para avisar antes de bajarlo. */
internal const val VOCAL_MODEL_MB = 64

/**
 * Hoja del menu "⋯" del reproductor: separa voz e instrumental de la cancion que suena.
 * Necesita internet SOLO la primera vez (baja el modelo, ~64 MB, una sola vez); despues funciona sin conexion.
 * El audio de la cancion nunca sale del telefono.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun SeparateCurrentSheet(track: Track, onDismiss: () -> Unit) {
    val context = LocalContext.current
    OBottomSheet(onDismiss) {
        SeparateCurrentContent(
            track,
            onStart = { SeparationService.start(context, track) },
            onStartUltra = { SeparationService.start(context, track, ultra = true) },
            onCancel = { SeparationService.cancel(context) },
        )
    }
}

/** Contenido de la hoja, aparte de su ventana para poder probarlo sin ella. */
@Composable
internal fun SeparateCurrentContent(track: Track, onStart: () -> Unit = {}, onCancel: () -> Unit = {}, onStartUltra: () -> Unit = {}) {
    val context = LocalContext.current
    val modelReady = VocalModelStore.isInstalled(context)
    // Todo sale del estado compartido: la separacion vive en el servicio, asi que al cerrar y volver a abrir esta hoja
    // (o cambiar de cancion y regresar) se ve el progreso real y no se empieza de cero.
    val job = SeparationState.jobFor(track.id)
    val phase = job?.phase
    val busy = phase is SeparationPhase.Running
    val otherBusy = SeparationState.isRunning && job == null
    var localError by remember { mutableStateOf<String?>(null) }
    // Dos pantallas antes de exportar en modo ultra: primero el aviso del modo, y despues la confirmacion final.
    var ultraStep by remember { mutableStateOf(0) }
    val ultraSupport = remember { ultraSupportOf(context) }
    val ultraOk = ultraSupport is UltraSupport.Supported
    val error = localError ?: (phase as? SeparationPhase.Failed)?.message?.takeIf { it != "Cancelado." }
    val status = when (phase) {
        is SeparationPhase.Running -> phase.message
        is SeparationPhase.Done -> "Listo. Las dos pistas están en Música/RMusic Stems."
        is SeparationPhase.Failed -> if (phase.message == "Cancelado.") "Cancelado." else ""
        else -> ""
    }
    val progress = (phase as? SeparationPhase.Running)?.progress ?: 0f
    // Lo que ya esta guardado en Musica/RMusic Stems de una vez anterior (aunque la app se haya reiniciado). Se vuelve a mirar
    // cuando termina un trabajo, para que el resultado recien creado tambien cuente.
    var recheck by remember { mutableStateOf(0) }
    val stored by produceState<VocalStemResult?>(null, track.id, track.title, track.durationMs, recheck) {
        value = withContext(Dispatchers.IO) { findExistingStems(context, track.title, track.durationMs) }
    }
    var forceAgain by remember(track.id) { mutableStateOf(false) }
    val finished = phase is SeparationPhase.Done
    LaunchedEffect(finished) { if (finished) recheck++ }
    val fresh = (phase as? SeparationPhase.Done)?.let { VocalStemResult(track.title, it.vocalUri, it.instrumentalUri, track.durationMs) }
    val result = fresh ?: stored.takeIf { !forceAgain && !busy }
    val alreadyDone = fresh == null && result != null

    run {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Separar voz e instrumental", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text("${track.title} · ${track.artist}", color = Tx2, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)

            if (!modelReady) {
                Row(
                    Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(18.dp), strong = true).padding(14.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(Icons.Rounded.CloudDownload, null, Modifier.size(22.dp), tint = Fg)
                    Spacer(Modifier.width(12.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Necesita internet la primera vez", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(
                            "Para separar se descarga un modelo de unos $VOCAL_MODEL_MB MB, una sola vez. Después funciona sin conexión y la canción no se envía a ningún servidor.",
                            color = Tx2, fontSize = 12.sp
                        )
                    }
                }
            } else {
                Text("Modelo instalado: la separación funciona sin internet y la canción no sale de tu teléfono.", color = Tx2, fontSize = 12.sp)
            }

            if (otherBusy) {
                Text("Ya se está separando otra canción (${SeparationState.job?.title}). Espera a que termine.", color = Tx2, fontSize = 12.sp)
            }

            // Quitar la voz mientras suena: sin esperar ni descargar nada, funciona en cualquier telefono.
            Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(18.dp), strong = true).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Quitar la voz en vivo", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text(if (Fx.vocalRemove == 0) "Apagado" else "${Fx.vocalRemove}%", color = Tx2, fontSize = 12.sp)
                }
                OSlider(Fx.vocalRemove / 100f, { Fx.setVocalRemove((it * 100).toInt()) }, Modifier.fillMaxWidth(), valueRange = 0f..1f, colors = sliderColors())
                Text(
                    "Suena ya, sin esperar, y sigue la velocidad que elijas. Es menos limpio que separar la canción completa: funciona con voces centradas en estéreo.",
                    color = Tx2, fontSize = 12.sp
                )
            }

            if (alreadyDone) {
                Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(18.dp), strong = true).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Esta canción ya está separada", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text("Las dos pistas están en Música/$STEMS_FOLDER. No hace falta exportarla otra vez.", color = Tx2, fontSize = 12.sp)
                    androidx.compose.material3.TextButton(onClick = { forceAgain = true }, enabled = !otherBusy) { Text("Separar de nuevo", color = Fg) }
                }
            }
            Button(
                enabled = !busy && result == null && !otherBusy,
                onClick = {
                    localError = null
                    if (!modelReady && !hasInternet(context)) {
                        localError = "Sin conexión a internet. Conéctate a una red para descargar el modelo (solo hace falta una vez)."
                        return@Button
                    }
                    onStart()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.Mic, null)
                Spacer(Modifier.width(8.dp))
                Text(if (busy) "Procesando…" else if (modelReady) "Separar esta canción" else "Descargar modelo y separar")
            }
            androidx.compose.material3.OutlinedButton(
                enabled = ultraOk && !busy && result == null && !otherBusy && modelReady,
                onClick = { localError = null; ultraStep = 1 },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.Speed, null)
                Spacer(Modifier.width(8.dp))
                Text("Exportación ultra rápida")
            }
            if (ultraSupport is UltraSupport.Unsupported) {
                Text("Esta función no es compatible con tu dispositivo: ${ultraSupport.reason}. La separación normal funciona igual.", color = Tx2, fontSize = 12.sp)
            } else if (!modelReady) Text("Disponible cuando el modelo esté instalado.", color = Tx2, fontSize = 12.sp)
            if (busy || status.isNotEmpty()) {
                if (busy) LinearProgressIndicator(progress = progress.coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth())
                Text(status, color = Tx2, fontSize = 12.sp)
                if (busy) {
                    Text("Sigue en segundo plano: puedes cerrar esto o cambiar de canción. Verás el avance en la notificación.", color = Tx2, fontSize = 12.sp)
                    androidx.compose.material3.TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancelar") }
                }
            }
            error?.let {
                Row(verticalAlignment = Alignment.Top) {
                    if (it.startsWith("Sin conexión")) { Icon(Icons.Rounded.WifiOff, null, Modifier.size(16.dp), tint = Fg); Spacer(Modifier.width(6.dp)) }
                    Text(it, color = Fg, fontSize = 12.sp)
                }
            }
            result?.let { StemPreview(context, it) }
        }
    }
    if (ultraStep == 1) OAlertDialog(
        onDismissRequest = { ultraStep = 0 },
        containerColor = PopBg, titleContentColor = Fg, textContentColor = Tx2,
        icon = { Icon(Icons.Rounded.Speed, null) },
        title = { Text("Modo ultra rápido") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Usa a la vez la GPU (si funciona bien en tu teléfono), varios núcleos del procesador y mucha memoria RAM para separar varios trozos de la canción al mismo tiempo.")
                Text("Recomendado en teléfonos de gama media-alta y alta. En gama baja puede ir igual de lento o cerrarse la aplicación por falta de memoria.")
                Text("El resultado es el mismo que en el modo normal; solo cambia el tiempo. Cuánto se acorta depende de tu teléfono y no está medido en este.")
            }
        },
        confirmButton = { TextButton({ ultraStep = 2 }) { Text("Continuar", color = Fg) } },
        dismissButton = { TextButton({ ultraStep = 0 }) { Text("Cancelar", color = Fg) } },
    )
    if (ultraStep == 2) OAlertDialog(
        onDismissRequest = { ultraStep = 0 },
        containerColor = PopBg, titleContentColor = Fg, textContentColor = Tx2,
        icon = { Icon(Icons.Rounded.Warning, null) },
        title = { Text("Antes de exportar") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Mientras dure, el teléfono puede sufrir ligeros tirones y fallos: la interfaz puede ir lenta, el audio puede cortarse y el aparato puede calentarse y gastar mucha batería.")
                Text("Se recomienda usarlo en gama media-alta o alta, con el teléfono cargando y sin otras aplicaciones pesadas abiertas. Puedes cancelar en cualquier momento desde esta hoja o la notificación.")
            }
        },
        confirmButton = { TextButton({ ultraStep = 0; onStartUltra() }) { Text("Exportar ahora", color = Danger) } },
        dismissButton = { TextButton({ ultraStep = 0 }) { Text("Cancelar", color = Fg) } },
    )
}

/** Lee de ESTE telefono lo que decide si puede usar la exportacion ultra rapida (ver [checkUltraSupport]). */
internal fun ultraSupportOf(context: Context): UltraSupport {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
    val info = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
    return checkUltraSupport(info.totalMem, Runtime.getRuntime().availableProcessors(), am.isLowRamDevice, am.memoryClass)
}

/** Escribe voz e instrumental en sus WAV; es el destino del ensamblador. */
private class WavStemSink(private val vocal: Pcm16WavWriter, private val instrumental: Pcm16WavWriter) : StemSink {
    override fun write(vocalLeft: FloatArray, vocalRight: FloatArray, instLeft: FloatArray, instRight: FloatArray, count: Int) {
        vocal.write(vocalLeft, vocalRight, count)
        instrumental.write(instLeft, instRight, count)
    }
}

/** Lee del archivo de audio decodificado. Cada trabajador usa su propio lector: RandomAccessFile no es seguro entre hilos. */
private class FileMixSource(private val file: File, override val frameCount: Long) : MixSource, Closeable {
    private val local = ThreadLocal<RawFloatPcmReader>()
    private val all = java.util.concurrent.CopyOnWriteArrayList<RawFloatPcmReader>()
    override fun readFrames(startFrame: Long, count: Int): StereoSamples {
        val reader = local.get() ?: RawFloatPcmReader(file, frameCount).also { local.set(it); all.add(it) }
        return reader.readFrames(startFrame, count)
    }
    override fun close() { all.forEach { runCatching { it.close() } } }
}

/**
 * Exportacion ultra rapida: reparte los trozos entre la GPU y varios trabajadores de CPU a la vez, cada uno con su propia red.
 * El resultado es identico al del modo normal (se comprueba en las pruebas): solo cambia cuantos trozos se calculan a la vez.
 * Usa mucha memoria y todos los nucleos menos uno, y puede dar tirones en el resto del telefono.
 */
private suspend fun separateUltra(
    context: Context,
    rawFile: File,
    frameCount: Long,
    vocalFile: File,
    instrumentalFile: File,
    modelFile: File,
    onProgress: (Float, String) -> Unit,
) {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
    val info = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
    val verdict = GpuVerdict.read(context)
    val cores = Runtime.getRuntime().availableProcessors()
    // La GPU solo entra si ya se verifico en este telefono: la primera comparacion GPU/CPU se hace en el modo normal.
    // Montón Java realmente libre: lo que Android permite a esta aplicación menos lo que ya usa.
    val rt = Runtime.getRuntime()
    val heapFree = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())
    val plan = chooseUltraPlan(cores, info.availMem, gpuAllowed = verdict == 1, heapFreeBytes = heapFree)
    onProgress(0.18f, "Modo ultra rápido: ${plan.cpuWorkers} CPU${if (plan.useGpu) " + GPU" else ""}…")
    val engines = ArrayList<Mdx9482Engine>()
    val chunkPlan = ChunkPlan(frameCount)
    val started = System.nanoTime()
    // El delegado de GPU debe crearse y usarse siempre desde el mismo hilo: cada trabajador de runParallel es un hilo propio y
    // fijo, asi que la red se crea de forma perezosa DENTRO de su hilo y no aqui.
    class LazyEngine(val gpu: Boolean) : ChunkEngine {
        private var real: Mdx9482Engine? = null
        override fun separateSpectrogram(input: FloatArray): FloatArray {
            val e = real ?: Mdx9482Engine(modelFile, preferGpu = gpu, gpuVerified = gpu, cpuThreads = plan.threadsPerCpuWorker).also { real = it; synchronized(engines) { engines.add(it) } }
            return e.separateSpectrogram(input)
        }
        override fun close() { real?.close() }
    }
    val workers = buildList<ChunkEngine> {
        if (plan.useGpu) add(LazyEngine(gpu = true))
        repeat(plan.cpuWorkers) { add(LazyEngine(gpu = false)) }
        if (isEmpty()) add(LazyEngine(gpu = false))
    }
    val ctx = currentCoroutineContext()
    FileMixSource(rawFile, frameCount).use { mix ->
        Pcm16WavWriter(vocalFile).use { vocalWriter ->
            Pcm16WavWriter(instrumentalFile).use { instrumentalWriter ->
                val assembler = ChunkAssembler(chunkPlan, mix, WavStemSink(vocalWriter, instrumentalWriter))
                try {
                    runParallel(chunkPlan, mix, assembler, workers, plan.maxInFlight, isCancelled = { ctx[kotlinx.coroutines.Job]?.isActive == false }) { done ->
                        val value = done.toFloat() / chunkPlan.chunkCount
                        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
                        val faltan = estimateRemainingMs(done, chunkPlan.chunkCount, elapsedMs)
                        val resto = if (done >= chunkPlan.chunkCount) "" else if (faltan != null && done >= 2) " · faltan ${formatRemaining(faltan)}" else " · calculando el tiempo…"
                        onProgress(0.16f + value * 0.78f, "Ultra rápido… ${(value * 100).toInt()}%$resto")
                    }
                    assembler.finish()
                } finally {
                    workers.forEach { runCatching { it.close() } }
                }
            }
        }
    }
}
