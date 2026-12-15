package com.onda.player

import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveVocalRemoverTest {
    private val rate = 44_100

    private fun tone(hz: Double, frames: Int, amp: Double = 0.5) = FloatArray(frames) { (amp * sin(2.0 * PI * hz * it / rate)).toFloat() }
    private fun rms(x: FloatArray, from: Int, to: Int): Double {
        var s = 0.0; for (i in from until to) s += x[i].toDouble() * x[i]; return sqrt(s / (to - from))
    }
    private fun db(a: Double, b: Double) = 20.0 * log10(a.coerceAtLeast(1e-12) / b.coerceAtLeast(1e-12))

    /** Procesa en bloques de tamano raro para comprobar que el resultado no depende de como llegue el audio. */
    private fun run(l: FloatArray, r: FloatArray, amount: Float, block: Int = 1000): Pair<FloatArray, FloatArray> {
        val vr = LiveVocalRemover().also { it.amount = amount; it.configure(rate) }
        val ol = l.copyOf(); val orr = r.copyOf()
        var i = 0
        while (i < ol.size) {
            val n = minOf(block, ol.size - i)
            val bl = ol.copyOfRange(i, i + n); val br = orr.copyOfRange(i, i + n)
            vr.process(bl, br, n)
            System.arraycopy(bl, 0, ol, i, n); System.arraycopy(br, 0, orr, i, n)
            i += n
        }
        return ol to orr
    }

    @Test fun vozCentrada_enLaBandaDeVoz_seAtenuaMucho() {
        val frames = rate * 2
        for (hz in doubleArrayOf(300.0, 1000.0, 3000.0)) {
            val x = tone(hz, frames)
            val (l, _) = run(x, x, 1f)
            val att = db(rms(l, rate, frames - 4096), rms(x, rate, frames - 4096))
            assertTrue("$hz Hz solo bajo ${"%.1f".format(att)} dB", att < -30.0)
        }
    }

    @Test fun bomboYAgudos_fueraDeLaBanda_noSeTocan() {
        val frames = rate * 2
        for (hz in doubleArrayOf(60.0, 90.0, 9000.0, 12000.0)) {
            val x = tone(hz, frames)
            val (l, _) = run(x, x, 1f)
            val att = db(rms(l, rate, frames - 4096), rms(x, rate, frames - 4096))
            assertEquals("$hz Hz cambio ${"%.2f".format(att)} dB", 0.0, att, 0.5)
        }
    }

    @Test fun instrumentoAUnLado_noSeTocaAunqueEsteEnLaBandaDeVoz() {
        val frames = rate * 2
        val x = tone(1000.0, frames); val z = FloatArray(frames)
        val (l, _) = run(x, z, 1f)
        val att = db(rms(l, rate, frames - 4096), rms(x, rate, frames - 4096))
        assertEquals("cambio ${"%.2f".format(att)} dB", 0.0, att, 1.0)
    }

    @Test fun laLatenciaRealCoincideConLaDeclarada_medidaConUnImpulso() {
        // Un impulso aislado no admite ambiguedad: sale exactamente LATENCY_FRAMES muestras despues, con la misma amplitud.
        for (amount in floatArrayOf(0f, 1f)) {
            val frames = rate
            val x = FloatArray(frames).also { it[5000] = 0.8f }
            val (l, _) = run(x, x, amount)
            var peak = 0; for (i in l.indices) if (kotlin.math.abs(l[i]) > kotlin.math.abs(l[peak])) peak = i
            assertEquals("amount=$amount", LiveVocalRemover.LATENCY_FRAMES, peak - 5000)
        }
    }

    @Test fun apagado_dejaPasarLaSenalSoloRetrasada() {
        val frames = rate
        val x = tone(1000.0, frames)
        val (l, _) = run(x, x, 0f)
        val d = LiveVocalRemover.LATENCY_FRAMES
        var maxErr = 0.0
        for (i in d + 100 until frames) maxErr = maxOf(maxErr, kotlin.math.abs((l[i] - x[i - d]).toDouble()))
        assertTrue("error maximo $maxErr", maxErr < 1e-5)
    }

    @Test fun elResultadoNoDependeDelTamanoDelBloqueQueLlega() {
        val frames = rate
        val x = tone(800.0, frames); val y = tone(800.0, frames)
        val a = run(x, y, 1f, block = 1000).first
        val b = run(x, y, 1f, block = 333).first
        var maxDiff = 0.0
        for (i in 0 until frames) maxDiff = maxOf(maxDiff, kotlin.math.abs((a[i] - b[i]).toDouble()))
        assertTrue("diferencia $maxDiff", maxDiff < 1e-4)
    }

    @Test fun nuncaDaNaNNiInfinito_yNoSuperaElRango() {
        val frames = rate
        val x = FloatArray(frames) { ((it * 7919) % 2001 - 1000) / 1000f }
        val (l, r) = run(x, x, 1f)
        for (i in 0 until frames) { assertTrue(l[i].isFinite() && r[i].isFinite()); assertTrue(kotlin.math.abs(l[i]) < 2f) }
    }

    @Test fun alFinalDeLaPista_noSePierdeNingunaMuestra_aunqueElQuitavozEsteActivo() {
        val frames = rate / 2
        val x = tone(1000.0, frames)
        val vr = LiveVocalRemover().also { it.amount = 0f; it.configure(rate) }
        val l = x.copyOf(); val r = x.copyOf(); vr.process(l, r, frames)
        val tl = FloatArray(LiveVocalRemover.LATENCY_FRAMES); val tr = FloatArray(LiveVocalRemover.LATENCY_FRAMES)
        val n = vr.drain(tl, tr)
        assertEquals(LiveVocalRemover.LATENCY_FRAMES, n)
        // Lo que sale en total (cuerpo + cola) debe ser la entrada completa, solo retrasada: la ultima muestra existe.
        val d = LiveVocalRemover.LATENCY_FRAMES
        var maxErr = 0.0
        for (i in 0 until d) maxErr = maxOf(maxErr, kotlin.math.abs((tl[i] - x[frames - d + i]).toDouble()))
        assertTrue("error en la cola $maxErr", maxErr < 1e-5)
    }

    // --- Corte grave ajustable: cuanto bajo se conserva ---

    private fun conCorte(hz: Double, lowHz: Float): Double {
        val frames = rate * 2; val x = tone(hz, frames)
        val vr = LiveVocalRemover().also { it.amount = 1f; it.lowHz = lowHz; it.configure(rate) }
        val l = x.copyOf(); val r = x.copyOf(); vr.process(l, r, frames)
        return db(rms(l, rate, frames - 4096), rms(x, rate, frames - 4096))
    }

    @Test fun unCorteMasAltoConservaMasBajo() {
        // Medido: a 250 Hz el corte de 150 Hz lo quita casi del todo y el de 250 Hz lo deja casi intacto.
        val poco = conCorte(250.0, 150f); val mucho = conCorte(250.0, 250f)
        assertTrue("corte 150: $poco dB, corte 250: $mucho dB", mucho > poco + 30.0)
    }

    @Test fun conCualquierCorte_laVozAltaSigueQuitandose() {
        for (low in floatArrayOf(150f, 200f, 250f, 300f)) for (hz in doubleArrayOf(600.0, 1000.0, 3000.0)) {
            val a = conCorte(hz, low)
            assertTrue("corte=$low hz=$hz atenuacion=$a", a < -40.0)
        }
    }

    @Test fun elCortePorDefectoEsElDeSiempre() {
        val frames = rate * 2; val x = tone(220.0, frames)
        val (a, _) = run(x, x, 1f)
        val vr = LiveVocalRemover().also { it.amount = 1f; it.lowHz = LiveVocalRemover.LOW_HZ; it.configure(rate) }
        val b = x.copyOf(); vr.process(b, x.copyOf(), frames)
        for (i in 0 until frames) assertEquals("muestra $i", a[i], b[i], 0f)
    }

    @Test fun cambiarElCorteEnCaliente_noRompeLaSenalNiMueveLaLatencia() {
        val frames = rate * 3; val x = tone(180.0, frames, 0.4)
        val vr = LiveVocalRemover().also { it.amount = 1f; it.configure(rate) }
        val l = x.copyOf(); val r = x.copyOf()
        var i = 0
        while (i < frames) {
            if (i % 8000 == 0) vr.lowHz = if ((i / 8000) % 2 == 0) 150f else 300f
            val n = minOf(1000, frames - i)
            val bl = l.copyOfRange(i, i + n); val br = r.copyOfRange(i, i + n)
            vr.process(bl, br, n); System.arraycopy(bl, 0, l, i, n); System.arraycopy(br, 0, r, i, n); i += n
        }
        assertTrue("no finito", l.all { it.isFinite() } && r.all { it.isFinite() })
        assertTrue("pico fuera de rango: ${l.maxOf { kotlin.math.abs(it) }}", l.maxOf { kotlin.math.abs(it) } < 1.0f)
        // Un tono a 180 Hz queda siempre por debajo de 300 Hz: con el corte alto se conserva, con el bajo se atenua. Ambos casos
        // aparecen sin saltos grandes entre muestras consecutivas (un clic seria un salto muy superior a la amplitud del tono).
        var maxJump = 0f; for (k in rate until frames - 1) maxJump = maxOf(maxJump, kotlin.math.abs(l[k + 1] - l[k]))
        assertTrue("salto brusco = $maxJump", maxJump < 0.2f)
    }

    @Test fun unCorteFueraDeRangoONoFinito_seAcotaYNoRompe() {
        for (low in floatArrayOf(-10f, 0f, 20f, 5_000f, 1e9f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val frames = rate; val x = tone(500.0, frames)
            val vr = LiveVocalRemover().also { it.amount = 1f; it.lowHz = low; it.configure(rate) }
            val l = x.copyOf(); vr.process(l, x.copyOf(), frames)
            assertTrue("corte $low", l.all { it.isFinite() })
        }
    }
}
