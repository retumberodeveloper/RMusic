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

import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/** Una red que convierte el espectrograma de un trozo en el de su voz. Cada hilo usa la suya: no es segura entre hilos. */
internal interface ChunkEngine : AutoCloseable {
    fun separateSpectrogram(input: FloatArray): FloatArray
}

/** De donde salen las muestras de la mezcla original. */
internal interface MixSource {
    val frameCount: Long
    fun readFrames(startFrame: Long, count: Int): StereoSamples
}

/** A donde van la voz y el instrumental ya calculados. */
internal interface StemSink {
    fun write(vocalLeft: FloatArray, vocalRight: FloatArray, instLeft: FloatArray, instRight: FloatArray, count: Int)
}

/** Reparto del audio en trozos con solape. Es la misma cuenta que usaba el bucle original. */
internal class ChunkPlan(val frameCount: Long) {
    val chunkSize = MDX_CHUNK
    val genSize = chunkSize - 2 * MDX_TRIM
    val stride = (genSize * (1.0 - MDX_OVERLAP)).roundToInt().coerceIn(1, genSize)
    val overlap = genSize - stride
    val chunkCount = if (frameCount <= genSize) 1 else ceil((frameCount - genSize).toDouble() / stride).toInt() + 1
    fun sourceStart(index: Int): Long = index.toLong() * stride - MDX_TRIM
}

/**
 * Calcula UN trozo: lee su audio, lo pasa a espectrograma, por la red y de vuelta a audio.
 * Devuelve las [ChunkPlan.genSize] muestras utiles de la voz. No toca ningun estado compartido, asi que se puede llamar
 * desde varios hilos a la vez siempre que cada uno tenga su propio [engine] y su propio [dsp].
 */
internal fun computeChunk(plan: ChunkPlan, index: Int, mix: MixSource, dsp: Mdx9482Dsp, engine: ChunkEngine): StereoSamples {
    val inputSamples = mix.readFrames(plan.sourceStart(index), plan.chunkSize)
    val prediction = engine.separateSpectrogram(dsp.stft(inputSamples))
    val reconstructed = dsp.istft(prediction)
    return StereoSamples(
        reconstructed.left.copyOfRange(MDX_TRIM, MDX_TRIM + plan.genSize),
        reconstructed.right.copyOfRange(MDX_TRIM, MDX_TRIM + plan.genSize),
    )
}

/**
 * Une los trozos EN ORDEN (0, 1, 2...) con la rampa de solape y emite la voz y el instrumental. Es la parte del bucle original
 * que decide el resultado final; esta aparte para poder probarla sin la red.
 */
internal class ChunkAssembler(private val plan: ChunkPlan, private val mix: MixSource, private val sink: StemSink) {
    private val rampUp = FloatArray(plan.overlap) { index -> (index + 1f) / (plan.overlap + 1f) }
    private var pendingLeft = FloatArray(plan.overlap)
    private var pendingRight = FloatArray(plan.overlap)
    private var outputCursor = 0L
    private var nextIndex = 0

    /** Debe llamarse con los trozos en orden. Un orden distinto cambiaria el audio, asi que se comprueba. */
    fun accept(index: Int, generated: StereoSamples) {
        check(index == nextIndex) { "El trozo $index llego fuera de orden (se esperaba el $nextIndex)." }
        nextIndex++
        val generatedLeft = generated.left
        val generatedRight = generated.right
        val stride = plan.stride
        val overlap = plan.overlap
        if (index == 0) {
            emit(generatedLeft.copyOfRange(0, stride), generatedRight.copyOfRange(0, stride))
        } else {
            val mixedLeft = FloatArray(overlap)
            val mixedRight = FloatArray(overlap)
            for (i in 0 until overlap) {
                val weightIn = rampUp[i]
                val weightOut = 1f - weightIn
                val denominator = (weightIn + weightOut).coerceAtLeast(1e-6f)
                mixedLeft[i] = (pendingLeft[i] * weightOut + generatedLeft[i] * weightIn) / denominator
                mixedRight[i] = (pendingRight[i] * weightOut + generatedRight[i] * weightIn) / denominator
            }
            emit(mixedLeft, mixedRight)
            if (stride > overlap) emit(generatedLeft.copyOfRange(overlap, stride), generatedRight.copyOfRange(overlap, stride))
        }
        pendingLeft = generatedLeft.copyOfRange(stride, plan.genSize)
        pendingRight = generatedRight.copyOfRange(stride, plan.genSize)
    }

    /** Cierra: emite lo que quedaba pendiente y comprueba que la duracion coincide con la del original. */
    fun finish() {
        if (pendingLeft.isNotEmpty()) emit(pendingLeft, pendingRight)
        check(outputCursor == plan.frameCount) { "La separación generó una duración distinta al audio original." }
    }

    private fun emit(blockLeft: FloatArray, blockRight: FloatArray) {
        val available = (plan.frameCount - outputCursor).coerceAtLeast(0L)
        val count = min(blockLeft.size.toLong(), available).toInt()
        if (count <= 0) return
        val original = mix.readFrames(outputCursor, count)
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
        sink.write(blockLeft, blockRight, instrumentalLeft, instrumentalRight, count)
        outputCursor += count
    }
}

/**
 * Reparte los trozos entre varios trabajadores (cada uno con su propia red) y los entrega al ensamblador EN ORDEN.
 *
 * - Cada trabajador toma el siguiente trozo pendiente de una cola comun: el mas rapido (la GPU, por ejemplo) hace mas
 *   trabajo sin repartir a ciegas.
 * - [maxInFlight] limita cuantos trozos hay calculados o en calculo sin consumir: acota la memoria usada.
 * - El resultado es identico al del camino en serie: los trozos son independientes y se ensamblan en el mismo orden.
 *
 * [engines] son las redes, una por trabajador; cada una se usa solo desde su hilo. El llamador las crea y las cierra.
 */
internal fun runParallel(
    plan: ChunkPlan,
    mix: MixSource,
    assembler: ChunkAssembler,
    engines: List<ChunkEngine>,
    maxInFlight: Int,
    isCancelled: () -> Boolean = { false },
    onChunkDone: (doneInOrder: Int) -> Unit = {},
) {
    require(engines.isNotEmpty()) { "Hace falta al menos una red." }
    val window = maxInFlight.coerceAtLeast(engines.size)
    val lock = Object()
    val ready = HashMap<Int, StereoSamples>()
    var nextToTake = 0                 // siguiente trozo que nadie ha tomado
    var nextToAssemble = 0             // siguiente trozo que toca ensamblar
    var failure: Throwable? = null     // primer error real de un trabajador
    var stop = false                   // hay que parar (fin, error o cancelacion); no es un error por si mismo

    fun workerLoop(engine: ChunkEngine) {
        val dsp = Mdx9482Dsp()
        while (true) {
            var index = -1
            synchronized(lock) {
                // Espera si ya hay demasiados trozos adelantados respecto al que toca ensamblar (acota la memoria).
                while (!stop && !isCancelled() && nextToTake < plan.chunkCount && nextToTake - nextToAssemble >= window) lock.wait(50)
                if (!stop && !isCancelled() && nextToTake < plan.chunkCount) index = nextToTake++
            }
            if (index < 0) return
            val chunk = computeChunk(plan, index, mix, dsp, engine)
            synchronized(lock) { ready[index] = chunk; lock.notifyAll() }
        }
    }

    val workers = engines.mapIndexed { n, engine ->
        Thread({
            try { workerLoop(engine) }
            catch (t: Throwable) { synchronized(lock) { if (failure == null) failure = t; stop = true; lock.notifyAll() } }
        }, "rmusic-separador-$n").apply { isDaemon = true; start() }
    }

    try {
        while (nextToAssemble < plan.chunkCount) {
            var chunk: StereoSamples? = null
            synchronized(lock) {
                while (failure == null && !isCancelled() && !ready.containsKey(nextToAssemble)) lock.wait(50)
                failure?.let { throw it }
                if (isCancelled()) throw java.util.concurrent.CancellationException("Cancelado.")
                chunk = ready.remove(nextToAssemble)
            }
            assembler.accept(nextToAssemble, chunk!!)
            synchronized(lock) { nextToAssemble++; lock.notifyAll() }
            onChunkDone(nextToAssemble)
        }
    } finally {
        synchronized(lock) { stop = true; lock.notifyAll() }
        workers.forEach { it.join(10_000) }
    }
}

/** Que recursos usa la exportacion ultra rapida en este telefono. */
internal data class UltraPlan(
    /** Trabajadores en CPU, cada uno con su propia red. */
    val cpuWorkers: Int,
    /** Hilos que usa cada red de CPU. */
    val threadsPerCpuWorker: Int,
    /** true si ademas de la CPU se usa un trabajador con GPU. */
    val useGpu: Boolean,
    /** Trozos que pueden estar calculados o en calculo sin ensamblar (acota la memoria). */
    val maxInFlight: Int,
)

/**
 * Elige cuantos trabajadores usar segun los nucleos y la memoria libre REAL del telefono. Es una funcion pura para poder
 * probarla: la memoria disponible y los nucleos entran como datos.
 *
 * El coste por trabajador es [BYTES_PER_WORKER] (buffers de entrada/salida, DSP y lectura), mas un margen para las
 * activaciones internas de la red, que dependen del telefono. Se deja siempre [RESERVE_BYTES] libres para el sistema y el
 * reproductor, y un tope duro [MAX_WORKERS]: usar "todo" sin limite cierra la aplicacion por falta de memoria.
 */
internal fun chooseUltraPlan(cores: Int, availableBytes: Long, gpuAllowed: Boolean, heapFreeBytes: Long = Long.MAX_VALUE): UltraPlan {
    val usable = (availableBytes - RESERVE_BYTES).coerceAtLeast(0L)
    // Segundo limite, independiente del primero: cada trabajador guarda sus matrices de trabajo en el monton de la aplicacion, que
    // Android limita (a menudo a 256 MB) sin importar cuanta RAM libre tenga el telefono. Sin esto, un telefono con mucha RAM
    // libre pedia seis trabajadores y el monton se agotaba antes de empezar, tambien para el reproductor.
    val heapUsable = if (heapFreeBytes == Long.MAX_VALUE) Long.MAX_VALUE else (heapFreeBytes - HEAP_RESERVE_BYTES).coerceAtLeast(0L)
    val byHeap = if (heapUsable == Long.MAX_VALUE) Int.MAX_VALUE else (heapUsable / HEAP_BYTES_PER_WORKER).toInt()
    val byMemory = minOf((usable / BYTES_PER_WORKER).toInt(), byHeap)
    val gpuWorkers = if (gpuAllowed && byMemory >= 1) 1 else 0
    val cpuByMemory = (byMemory - gpuWorkers).coerceAtLeast(0)
    // Un nucleo se deja libre para el sistema y la escritura; con 1-2 nucleos la CPU solo ayuda si no hay GPU.
    val cpuByCores = (cores - 1).coerceAtLeast(1)
    var cpuWorkers = minOf(cpuByMemory, cpuByCores, MAX_WORKERS - gpuWorkers)
    if (cpuWorkers < 1 && gpuWorkers == 0 && byMemory >= 1) cpuWorkers = 1
    cpuWorkers = cpuWorkers.coerceAtLeast(0)
    val threads = if (cpuWorkers <= 0) 1 else (cores / cpuWorkers).coerceIn(1, 4)
    val total = (cpuWorkers + gpuWorkers).coerceAtLeast(1)
    return UltraPlan(cpuWorkers, threads, gpuWorkers == 1, maxInFlight = (total + 2).coerceAtMost(MAX_WORKERS + 2))
}

internal const val BYTES_PER_WORKER = 160L * 1024 * 1024   // 53 MB medidos + margen de activaciones sin medir
internal const val RESERVE_BYTES = 700L * 1024 * 1024      // lo que se deja libre al sistema y al reproductor
internal const val MAX_WORKERS = 6
/** Montón Java que ocupa cada trabajador: dos matrices de 12 MB (espectrograma y salida de la red) y los búferes del DSP. */
internal const val HEAP_BYTES_PER_WORKER = 28L * 1024 * 1024
/** Montón que se deja libre al reproductor, la biblioteca, las carátulas y la interfaz mientras se exporta. */
internal const val HEAP_RESERVE_BYTES = 96L * 1024 * 1024

/** Resultado de comprobar si este telefono puede usar la exportacion ultra rapida. */
internal sealed class UltraSupport {
    object Supported : UltraSupport()
    /** [reason] es el dato concreto que lo descarta, para poder mostrarlo y para las pruebas. */
    data class Unsupported(val reason: String) : UltraSupport()
}

/**
 * Decide si el telefono es de gama suficiente para la exportacion ultra rapida. Se mira SOLO lo que se puede medir en el
 * propio aparato (RAM, nucleos, la marca de "poca RAM" que pone Android); nunca marca ni modelo, para no depender de listas
 * de telefonos concretos.
 *
 * Los umbrales dejan fuera la gama baja y aceptan media, media-alta y alta:
 *  - 3 GB de RAM total: por debajo, cada trabajador (unos 160 MB) mas el sistema no caben sin que Android cierre la app.
 *  - 6 nucleos: con 4 queda uno libre para el sistema y apenas se gana sobre el modo normal.
 *  - 192 MB de memoria por app: el tope que Android da a una aplicacion; mas bajo indica un equipo muy justo.
 */
internal fun checkUltraSupport(totalRamBytes: Long, cores: Int, isLowRamFlag: Boolean, memoryClassMb: Int): UltraSupport = when {
    isLowRamFlag -> UltraSupport.Unsupported("Android lo marca como dispositivo de poca memoria")
    totalRamBytes < ULTRA_MIN_RAM_BYTES -> UltraSupport.Unsupported("tiene ${"%.1f".format(totalRamBytes / 1_073_741_824.0)} GB de RAM y hacen falta al menos 3 GB")
    cores < ULTRA_MIN_CORES -> UltraSupport.Unsupported("tiene $cores núcleos y hacen falta al menos $ULTRA_MIN_CORES")
    memoryClassMb < ULTRA_MIN_MEMORY_CLASS_MB -> UltraSupport.Unsupported("la memoria por aplicación es de $memoryClassMb MB y hacen falta al menos $ULTRA_MIN_MEMORY_CLASS_MB MB")
    else -> UltraSupport.Supported
}

internal const val ULTRA_MIN_RAM_BYTES = 3L * 1024 * 1024 * 1024 - 256L * 1024 * 1024   // 3 GB nominales: Android reporta algo menos
internal const val ULTRA_MIN_CORES = 6
internal const val ULTRA_MIN_MEMORY_CLASS_MB = 192
