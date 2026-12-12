package com.onda.player

import org.junit.Assert.*
import org.junit.Test

/** Orden y visibilidad de las piezas del reproductor: nunca debe perder una pieza ni dejar sin controles de reproduccion. */
class PlayerBlocksTest {
    private val todas = PlayerBlock.values().toSet()

    @Test fun pordefectoSeVeTodoEnElOrdenDeSiempre() {
        val l = PlayerBlockLayout()
        assertEquals(PlayerBlock.values().toList(), l.visible)
        assertTrue(l.isDefault)
    }
    @Test fun ocultarQuitaLaPiezaDeLasVisibles() {
        val l = PlayerBlockLayout().withVisible(PlayerBlock.Volume, false)
        assertFalse(PlayerBlock.Volume in l.visible)
        assertFalse(l.isVisible(PlayerBlock.Volume))
        assertFalse(l.isDefault)
    }
    @Test fun mostrarDeNuevoLaRestaura() {
        val l = PlayerBlockLayout().withVisible(PlayerBlock.Queue, false).withVisible(PlayerBlock.Queue, true)
        assertTrue(l.isDefault)
    }
    @Test fun losControlesDeReproduccionNoSePuedenOcultar() {
        val l = PlayerBlockLayout().withVisible(PlayerBlock.Controls, false)
        assertTrue(PlayerBlock.Controls in l.visible)
        assertFalse(PlayerBlock.Controls.canHide)
    }
    @Test fun moverCambiaElOrdenYNoPierdeNada() {
        val l = PlayerBlockLayout().moved(PlayerBlock.Volume, -1)
        assertEquals(todas, l.order.toSet())
        assertEquals(PlayerBlock.values().size, l.order.size)
        assertTrue(l.order.indexOf(PlayerBlock.Volume) < l.order.indexOf(PlayerBlock.Controls))
    }
    @Test fun moverEnElBordeNoHaceNada() {
        val l = PlayerBlockLayout()
        assertSame(l, l.moved(PlayerBlock.Seek, -1))
        assertSame(l, l.moved(PlayerBlock.VocalRemover, 1))     // el ultimo boton de la fila
        assertFalse(l.canMove(PlayerBlock.Seek, -1))
        assertFalse(l.canMove(PlayerBlock.VocalRemover, 1))
        assertTrue(l.canMove(PlayerBlock.Seek, 1))
    }
    @Test fun subirYBajarVuelveAlOrigen() {
        val l = PlayerBlockLayout().moved(PlayerBlock.Specs, 1).moved(PlayerBlock.Specs, -1)
        assertTrue(l.isDefault)
    }
    @Test fun guardarYLeerDevuelveLoMismo() {
        val l = PlayerBlockLayout().moved(PlayerBlock.Queue, -3).withVisible(PlayerBlock.Specs, false).withVisible(PlayerBlock.Lyrics, false)
        assertEquals(l, PlayerBlockLayout.decode(l.encode()))
    }
    @Test fun sinNadaGuardadoUsaElOrdenDeSiempre() {
        assertTrue(PlayerBlockLayout.decode(null).isDefault)
        assertTrue(PlayerBlockLayout.decode("").isDefault)
        assertTrue(PlayerBlockLayout.decode("   ").isDefault)
    }
    @Test fun datosCorruptosNoRompenNiPierdenPiezas() {
        val l = PlayerBlockLayout.decode("???,,volume,volume,xx|zzz,,")
        assertEquals(todas, l.order.toSet())
        assertEquals(PlayerBlock.values().size, l.order.size)
        assertEquals(PlayerBlock.Volume, l.order.first())
        assertTrue(l.hidden.isEmpty())
    }
    @Test fun unaPiezaNuevaDeUnaVersionFuturaSeAnadeAlFinal() {
        val l = PlayerBlockLayout.decode("controls,seek|")
        assertEquals(PlayerBlock.Controls, l.order[0])
        assertEquals(PlayerBlock.Seek, l.order[1])
        assertEquals(todas, l.order.toSet())
    }
    @Test fun unGuardadoQueOcultaLosControlesSeIgnora() {
        val l = PlayerBlockLayout.decode("seek,specs,controls,volume,lyrics,eq,queue|controls,volume")
        assertTrue(PlayerBlock.Controls in l.visible)
        assertFalse(PlayerBlock.Volume in l.visible)
    }
    @Test fun ocultarTodoLoOcultableDejaSoloLosControles() {
        var l = PlayerBlockLayout()
        PlayerBlock.values().forEach { l = l.withVisible(it, false) }
        assertEquals(listOf(PlayerBlock.Controls), l.visible)
    }

    @Test fun unBloqueNuncaSaltaAlGrupoDeBotones() {
        val l = PlayerBlockLayout()
        assertFalse(l.canMove(PlayerBlock.Volume, 1))          // debajo del volumen solo hay botones
        assertSame(l, l.moved(PlayerBlock.Volume, 1))
        assertFalse(l.canMove(PlayerBlock.Lyrics, -1))         // encima de la letra solo hay bloques
        assertSame(l, l.moved(PlayerBlock.Lyrics, -1))
    }
    @Test fun losBotonesSeReordenanEntreSi() {
        val l = PlayerBlockLayout().moved(PlayerBlock.Queue, -1)
        assertEquals(listOf(PlayerBlock.Lyrics, PlayerBlock.Queue, PlayerBlock.Equalizer, PlayerBlock.VocalRemover), l.visibleButtons)
        assertEquals(PlayerBlockLayout().visibleBlocks, l.visibleBlocks)
    }
    @Test fun losBloquesSeReordenanEntreSi() {
        // Se sube de uno en uno, como en la pantalla: volumen sube un puesto y pasa por encima de los controles.
        val l = PlayerBlockLayout().moved(PlayerBlock.Volume, -1)
        assertEquals(listOf(PlayerBlock.Seek, PlayerBlock.Specs, PlayerBlock.Volume, PlayerBlock.Controls), l.visibleBlocks)
        val dos = l.moved(PlayerBlock.Volume, -1)
        assertEquals(listOf(PlayerBlock.Seek, PlayerBlock.Volume, PlayerBlock.Specs, PlayerBlock.Controls), dos.visibleBlocks)
        assertEquals(PlayerBlockLayout().visibleButtons, l.visibleButtons)
    }
    @Test fun ocultarUnBotonNoAfectaALosBloques() {
        val l = PlayerBlockLayout().withVisible(PlayerBlock.Equalizer, false)
        assertEquals(listOf(PlayerBlock.Lyrics, PlayerBlock.Queue, PlayerBlock.VocalRemover), l.visibleButtons)
        assertEquals(4, l.visibleBlocks.size)
    }

    @Test fun unOrdenGuardadoAntesDelQuitavoz_sigueIntactoYElBotonNuevoApareceAlFinal() {
        val guardadoAntiguo = "seek,specs,controls,volume,queue,eq,lyrics|"   // sin el codigo "vocal"
        val l = PlayerBlockLayout.decode(guardadoAntiguo)
        assertEquals(listOf(PlayerBlock.Queue, PlayerBlock.Equalizer, PlayerBlock.Lyrics, PlayerBlock.VocalRemover), l.visibleButtons)
        assertTrue(l.isVisible(PlayerBlock.VocalRemover))
    }

    @Test fun elQuitavozEsUnBotonDeLaFilaInferior_yPuedeOcultarseYMoverse() {
        assertTrue(PlayerBlock.VocalRemover.isButton)
        val l = PlayerBlockLayout().withVisible(PlayerBlock.VocalRemover, false)
        assertTrue(PlayerBlock.VocalRemover !in l.visibleButtons)
        val m = PlayerBlockLayout().moved(PlayerBlock.VocalRemover, -1)
        assertEquals(PlayerBlock.VocalRemover, m.visibleButtons[2])
    }

    @Test fun guardarYLeerConElQuitavozConservaTodo() {
        val l = PlayerBlockLayout().moved(PlayerBlock.VocalRemover, -2).withVisible(PlayerBlock.Lyrics, false)
        assertEquals(l, PlayerBlockLayout.decode(l.encode()))
    }
}
