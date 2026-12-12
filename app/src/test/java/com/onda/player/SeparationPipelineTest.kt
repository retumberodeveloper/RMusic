package com.onda.player

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

class SeparationPipelineTest {
    /** Mezcla sintetica en memoria: voz (centro, 600 Hz con vibrato) + base (tonos a los lados). */
    private class MemMix(val left: FloatArray, val right: FloatArray) : MixSource {
        override val frameCount: Long get() = left.size.toLong()
        override fun readFrames(startFrame: Long, count: Int): StereoSamples {
            val l = FloatArray(count); val r = FloatArray(count)
            val s = maxOf(0L, startFrame); val e = min(frameCount, startFrame + count)
            if (e <= s) return StereoSamples(l, r)
            val off = (s - startFrame).toInt(); val n = (e - s).toInt()
            System.arraycopy(left, s.toInt(), l, off, n); System.arraycopy(right, s.toInt(), r, off, n)
            return StereoSamples(l, r)
        }
    }

    /** Red falsa pero DETERMINISTA y no trivial: atenua el espectro de forma distinta segun la posicion. */
    private class FakeEngine : ChunkEngine {
        var calls = 0
        private val out = FloatArray(4 * 3072 * 256)
        override fun separateSpectrogram(input: FloatArray): FloatArray {
            calls++
            for (i in input.indices) out[i] = input[i] * (0.35f + 0.3f * ((i % 97) / 97f))
            return out
        }
        override fun close() {}
    }

    private class Collect : StemSink {
        val vl = ArrayList<Float>(); val vr = ArrayList<Float>(); val il = ArrayList<Float>(); val ir = ArrayList<Float>()
        override fun write(vocalLeft: FloatArray, vocalRight: FloatArray, instLeft: FloatArray, instRight: FloatArray, count: Int) {
            for (i in 0 until count) { vl.add(vocalLeft[i]); vr.add(vocalRight[i]); il.add(instLeft[i]); ir.add(instRight[i]) }
        }
    }

    private fun song(seconds: Double): MemMix {
        val n = (44100 * seconds).toInt()
        val l = FloatArray(n) { (0.30 * sin(2 * PI * 600 * it / 44100.0) + 0.15 * sin(2 * PI * 220 * it / 44100.0)).toFloat() }
        val r = FloatArray(n) { (0.30 * sin(2 * PI * 600 * it / 44100.0) + 0.15 * sin(2 * PI * 330 * it / 44100.0)).toFloat() }
        return MemMix(l, r)
    }

    /** Camino normal, en serie, con el ensamblador nuevo. */
    private fun runSerial(mix: MemMix): Collect {
        val plan = ChunkPlan(mix.frameCount); val sink = Collect(); val asm = ChunkAssembler(plan, mix, sink)
        val dsp = Mdx9482Dsp(); val eng = FakeEngine()
        for (i in 0 until plan.chunkCount) asm.accept(i, computeChunk(plan, i, mix, dsp, eng))
        asm.finish(); return sink
    }

    /** COPIA LITERAL del bucle original de separateWithMdx (solo cambia donde escribe), como referencia. */
    private fun runOriginalLoop(mix: MemMix): Collect {
        val sink = Collect(); val dsp = Mdx9482Dsp(); val engine = FakeEngine(); val frameCount = mix.frameCount
        val chunkSize = MDX_CHUNK; val genSize = chunkSize - 2 * MDX_TRIM
        val stride = (genSize * (1.0 - MDX_OVERLAP)).roundToInt().coerceIn(1, genSize)
        val overlap = genSize - stride
        val chunkCount = if (frameCount <= genSize) 1 else kotlin.math.ceil((frameCount - genSize).toDouble() / stride).toInt() + 1
        val rampUp = FloatArray(overlap) { index -> (index + 1f) / (overlap + 1f) }
        var pendingLeft = FloatArray(overlap); var pendingRight = FloatArray(overlap); var outputCursor = 0L
        fun emit(blockLeft: FloatArray, blockRight: FloatArray) {
            val available = (frameCount - outputCursor).coerceAtLeast(0L)
            val count = min(blockLeft.size.toLong(), available).toInt()
            if (count <= 0) return
            val original = mix.readFrames(outputCursor, count)
            val instrumentalLeft = FloatArray(count); val instrumentalRight = FloatArray(count)
            for (index in 0 until count) {
                val vocalL = (blockLeft[index] * MDX_OUTPUT_GAIN).coerceIn(-1f, 1f)
                val vocalR = (blockRight[index] * MDX_OUTPUT_GAIN).coerceIn(-1f, 1f)
                instrumentalLeft[index] = ((original.left[index] - vocalL) * MDX_OUTPUT_GAIN).coerceIn(-1f, 1f)
                instrumentalRight[index] = ((original.right[index] - vocalR) * MDX_OUTPUT_GAIN).coerceIn(-1f, 1f)
                blockLeft[index] = vocalL; blockRight[index] = vocalR
            }
            sink.write(blockLeft, blockRight, instrumentalLeft, instrumentalRight, count); outputCursor += count
        }
        for (chunkIndex in 0 until chunkCount) {
            val sourceStart = chunkIndex.toLong() * stride - MDX_TRIM
            val inputSamples = mix.readFrames(sourceStart, chunkSize)
            val prediction = engine.separateSpectrogram(dsp.stft(inputSamples))
            val reconstructed = dsp.istft(prediction)
            val generatedLeft = reconstructed.left.copyOfRange(MDX_TRIM, MDX_TRIM + genSize)
            val generatedRight = reconstructed.right.copyOfRange(MDX_TRIM, MDX_TRIM + genSize)
            if (chunkIndex == 0) {
                emit(generatedLeft.copyOfRange(0, stride), generatedRight.copyOfRange(0, stride))
            } else {
                val mixedLeft = FloatArray(overlap); val mixedRight = FloatArray(overlap)
                for (index in 0 until overlap) {
                    val weightIn = rampUp[index]; val weightOut = 1f - weightIn
                    val denominator = (weightIn + weightOut).coerceAtLeast(1e-6f)
                    mixedLeft[index] = (pendingLeft[index] * weightOut + generatedLeft[index] * weightIn) / denominator
                    mixedRight[index] = (pendingRight[index] * weightOut + generatedRight[index] * weightIn) / denominator
                }
                emit(mixedLeft, mixedRight)
                if (stride > overlap) emit(generatedLeft.copyOfRange(overlap, stride), generatedRight.copyOfRange(overlap, stride))
            }
            pendingLeft = generatedLeft.copyOfRange(stride, genSize); pendingRight = generatedRight.copyOfRange(stride, genSize)
        }
        if (pendingLeft.isNotEmpty()) emit(pendingLeft, pendingRight)
        check(outputCursor == frameCount)
        return sink
    }

    private fun assertSame(a: Collect, b: Collect) {
        assertEquals(a.vl.size, b.vl.size)
        assertArrayEquals(a.vl.toFloatArray(), b.vl.toFloatArray(), 0f); assertArrayEquals(a.vr.toFloatArray(), b.vr.toFloatArray(), 0f)
        assertArrayEquals(a.il.toFloatArray(), b.il.toFloatArray(), 0f); assertArrayEquals(a.ir.toFloatArray(), b.ir.toFloatArray(), 0f)
    }

    @Test fun elEnsambladorNuevo_daExactamenteLoMismoQueElBucleOriginal() {
        val mix = song(16.0)       // ~4 trozos, con solape real entre ellos
        assertSame(runOriginalLoop(mix), runSerial(mix))
    }

    @Test fun cancionMasCortaQueUnTrozo_tambienCoincide() {
        val mix = song(3.0)
        assertSame(runOriginalLoop(mix), runSerial(mix))
    }

    @Test fun laSalidaTieneLaMismaDuracionQueLaEntrada() {
        val mix = song(14.0); val out = runSerial(mix)
        assertEquals(mix.frameCount.toInt(), out.vl.size)
    }

    @Test fun unTrozoFueraDeOrden_seRechaza() {
        val mix = song(14.0); val plan = ChunkPlan(mix.frameCount); val asm = ChunkAssembler(plan, mix, Collect())
        val dsp = Mdx9482Dsp(); val eng = FakeEngine()
        val c1 = computeChunk(plan, 1, mix, dsp, eng)
        var fallo = false
        try { asm.accept(1, c1) } catch (e: IllegalStateException) { fallo = true }
        assertTrue("debia rechazar el trozo 1 antes del 0", fallo)
    }
}

class SeparationParallelTest {
    private class SlowEngine(val delayMs: Long, val id: Int = 0) : ChunkEngine {
        private val out = FloatArray(4 * 3072 * 256)
        @Volatile var used = 0
        override fun separateSpectrogram(input: FloatArray): FloatArray {
            used++; if (delayMs > 0) Thread.sleep(delayMs)
            for (i in input.indices) out[i] = input[i] * (0.35f + 0.3f * ((i % 97) / 97f))
            return out
        }
        override fun close() {}
    }
    private class FailingEngine(val failAt: Int) : ChunkEngine {
        var n = 0; private val out = FloatArray(4 * 3072 * 256)
        override fun separateSpectrogram(input: FloatArray): FloatArray { if (++n == failAt) error("fallo simulado"); return out }
        override fun close() {}
    }
    private class Mem(val l: FloatArray, val r: FloatArray) : MixSource {
        override val frameCount get() = l.size.toLong()
        override fun readFrames(startFrame: Long, count: Int): StereoSamples {
            val a = FloatArray(count); val b = FloatArray(count)
            val s = maxOf(0L, startFrame); val e = minOf(frameCount, startFrame + count)
            if (e > s) { val off = (s - startFrame).toInt(); val n = (e - s).toInt(); System.arraycopy(l, s.toInt(), a, off, n); System.arraycopy(r, s.toInt(), b, off, n) }
            return StereoSamples(a, b)
        }
    }
    private class Collect : StemSink {
        val v = ArrayList<Float>(); val i = ArrayList<Float>()
        override fun write(vocalLeft: FloatArray, vocalRight: FloatArray, instLeft: FloatArray, instRight: FloatArray, count: Int) {
            for (k in 0 until count) { v.add(vocalLeft[k]); v.add(vocalRight[k]); i.add(instLeft[k]); i.add(instRight[k]) }
        }
    }
    private fun song(sec: Double): Mem { val n = (44100 * sec).toInt()
        return Mem(FloatArray(n) { (0.3 * Math.sin(2 * Math.PI * 600 * it / 44100.0) + 0.1 * Math.sin(2 * Math.PI * 90 * it / 44100.0)).toFloat() },
                   FloatArray(n) { (0.3 * Math.sin(2 * Math.PI * 600 * it / 44100.0) + 0.1 * Math.sin(2 * Math.PI * 140 * it / 44100.0)).toFloat() }) }

    private fun serial(mix: Mem): Collect { val plan = ChunkPlan(mix.frameCount); val c = Collect(); val a = ChunkAssembler(plan, mix, c)
        val d = Mdx9482Dsp(); val e = SlowEngine(0); for (i in 0 until plan.chunkCount) a.accept(i, computeChunk(plan, i, mix, d, e)); a.finish(); return c }

    private fun parallel(mix: Mem, engines: List<ChunkEngine>, inFlight: Int): Collect { val plan = ChunkPlan(mix.frameCount); val c = Collect(); val a = ChunkAssembler(plan, mix, c)
        runParallel(plan, mix, a, engines, inFlight); a.finish(); return c }

    private fun same(a: Collect, b: Collect) { assertEquals(a.v.size, b.v.size)
        assertArrayEquals(a.v.toFloatArray(), b.v.toFloatArray(), 0f); assertArrayEquals(a.i.toFloatArray(), b.i.toFloatArray(), 0f) }

    @Test fun conCualquierNumeroDeTrabajadores_elResultadoEsIdenticoAlSerial() {
        val mix = song(30.0); val ref = serial(mix)      // ~6 trozos
        for (n in intArrayOf(1, 2, 4)) same(ref, parallel(mix, List(n) { SlowEngine(0) }, inFlight = 3))
    }

    @Test fun conTrabajadoresMuyDistintosEnVelocidad_elOrdenYElResultadoSeConservan() {
        // Determinista: el trabajador lento se queda parado en una compuerta hasta que el rapido haya hecho al menos
        // 3 trozos mientras el lento tiene uno tomado. No depende de relojes ni de la carga de la maquina.
        val mix = song(30.0); val ref = serial(mix)
        val gate = java.util.concurrent.CountDownLatch(1)
        val fastDone = java.util.concurrent.atomic.AtomicInteger(0)
        val lowUsed = java.util.concurrent.atomic.AtomicInteger(0)
        val fast = object : ChunkEngine { val o = FloatArray(4 * 3072 * 256)
            override fun separateSpectrogram(input: FloatArray): FloatArray {
                for (i in input.indices) o[i] = input[i] * (0.35f + 0.3f * ((i % 97) / 97f))
                if (fastDone.incrementAndGet() >= 3) gate.countDown()
                return o }
            override fun close() {} }
        val slow = object : ChunkEngine { val o = FloatArray(4 * 3072 * 256)
            override fun separateSpectrogram(input: FloatArray): FloatArray {
                lowUsed.incrementAndGet(); gate.await(20, java.util.concurrent.TimeUnit.SECONDS)
                for (i in input.indices) o[i] = input[i] * (0.35f + 0.3f * ((i % 97) / 97f))
                return o }
            override fun close() {} }
        same(ref, parallel(mix, listOf(fast, slow), inFlight = 6))
        assertTrue("el rapido debia hacer mas trabajo que el lento (rapido=${fastDone.get()} lento=${lowUsed.get()})", fastDone.get() > lowUsed.get())
    }

    @Test fun unTrabajadorQueFalla_propagaElErrorYNoSeCuelga() {
        val mix = song(30.0); val plan = ChunkPlan(mix.frameCount); val a = ChunkAssembler(plan, mix, Collect())
        var msg: String? = null
        val t0 = System.currentTimeMillis()
        try { runParallel(plan, mix, a, listOf(FailingEngine(2), SlowEngine(2)), 3) } catch (e: Throwable) { msg = e.message }
        assertEquals("fallo simulado", msg)
        assertTrue("tardo demasiado: no deberia colgarse", System.currentTimeMillis() - t0 < 8_000)
    }

    @Test fun cancelarAMitad_paraSinColgarse() {
        val mix = song(40.0); val plan = ChunkPlan(mix.frameCount); val a = ChunkAssembler(plan, mix, Collect())
        var done = 0; var cancelled = false
        val t0 = System.currentTimeMillis()
        try { runParallel(plan, mix, a, listOf(SlowEngine(20), SlowEngine(20)), 3, isCancelled = { done >= 2 }, onChunkDone = { done = it }) }
        catch (e: java.util.concurrent.CancellationException) { cancelled = true }
        assertTrue("debia cancelarse", cancelled)
        assertTrue("tardo demasiado", System.currentTimeMillis() - t0 < 8_000)
    }

    @Test fun losTrozosAdelantadosNuncaSuperanElLimite_deMemoria() {
        // Se mide de verdad: cuantos trozos estan tomados por los trabajadores pero aun no ensamblados. El ensamblador
        // se hace lento a proposito para que los trabajadores intenten adelantarse todo lo que puedan.
        val mix = song(60.0); val plan = ChunkPlan(mix.frameCount)
        val taken = java.util.concurrent.atomic.AtomicInteger(0)      // trozos cuya red ya arranco
        val assembled = java.util.concurrent.atomic.AtomicInteger(0)
        var maxAhead = 0
        val limit = 4
        val sink = object : StemSink { override fun write(vocalLeft: FloatArray, vocalRight: FloatArray, instLeft: FloatArray, instRight: FloatArray, count: Int) { Thread.sleep(8) } }
        val a = ChunkAssembler(plan, mix, sink)
        val engines = List(4) { object : ChunkEngine { val o = FloatArray(4 * 3072 * 256)
            override fun separateSpectrogram(input: FloatArray): FloatArray {
                val ahead = taken.incrementAndGet() - assembled.get()
                synchronized(this@SeparationParallelTest) { if (ahead > maxAhead) maxAhead = ahead }
                return o }
            override fun close() {} } }
        runParallel(plan, mix, a, engines, maxInFlight = limit, onChunkDone = { assembled.set(it) })
        assertTrue("llego a haber $maxAhead trozos adelantados con limite $limit", maxAhead <= limit)
        assertTrue("el limite debia usarse de verdad (maxAhead=$maxAhead)", maxAhead >= 2)
        assertEquals(plan.chunkCount, assembled.get())
    }
}
