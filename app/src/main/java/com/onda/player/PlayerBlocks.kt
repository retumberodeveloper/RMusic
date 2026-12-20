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

/** Piezas del reproductor que la persona puede mostrar, ocultar y reordenar. */
enum class PlayerBlock(val code: String, val label: String) {
    Seek("seek", "Barra de progreso"),
    Specs("specs", "Datos del audio"),
    Controls("controls", "Anterior, pausa y siguiente"),
    Volume("volume", "Volumen"),
    Lyrics("lyrics", "Letra"),
    Equalizer("eq", "Ecualizador y efectos"),
    Queue("queue", "Cola de reproduccion"),
    Transmitir("transmitir", "Transmitir");

    /** Los controles de reproduccion no se pueden ocultar: sin ellos no se podria pausar ni cambiar de cancion. */
    val canHide: Boolean get() = this != Controls

    /** Letra, ecualizador, cola y transmitir son botones pequenos de una misma fila; el resto son bloques que ocupan todo el ancho. */
    val isButton: Boolean get() = this == Lyrics || this == Equalizer || this == Queue || this == Transmitir
}

/** Orden y visibilidad de las piezas. Es un valor inmutable: cada cambio devuelve uno nuevo. */
data class PlayerBlockLayout(
    val order: List<PlayerBlock> = DEFAULT_ORDER,
    val hidden: Set<PlayerBlock> = emptySet(),
) {
    /** Piezas que se dibujan, en orden. */
    val visible: List<PlayerBlock> get() = order.filter { it !in hidden }

    /** Bloques de ancho completo (barra, datos, controles, volumen) visibles, en su orden. */
    val visibleBlocks: List<PlayerBlock> get() = visible.filter { !it.isButton }

    /** Botones de la fila inferior (letra, ecualizador, cola) visibles, en su orden. */
    val visibleButtons: List<PlayerBlock> get() = visible.filter { it.isButton }

    fun isVisible(block: PlayerBlock): Boolean = block !in hidden

    /** Muestra u oculta una pieza. Las que no se pueden ocultar se ignoran. */
    fun withVisible(block: PlayerBlock, visible: Boolean): PlayerBlockLayout {
        if (!block.canHide) return this
        val next = if (visible) hidden - block else hidden + block
        return copy(hidden = next)
    }

    /** Sube (-1) o baja (+1) una pieza una posicion. Si ya esta en el borde no hace nada. */
    fun moved(block: PlayerBlock, delta: Int): PlayerBlockLayout {
        val group = order.filter { it.isButton == block.isButton }
        val from = group.indexOf(block)
        if (from < 0) return this
        val to = (from + delta).coerceIn(0, group.lastIndex)
        if (to == from) return this
        // Se intercambian dos vecinos del mismo grupo, asi un bloque nunca salta por encima de un boton ni al reves.
        val a = group[from]; val b = group[to]
        val mutable = order.toMutableList()
        val ia = mutable.indexOf(a); val ib = mutable.indexOf(b)
        mutable[ia] = b; mutable[ib] = a
        return copy(order = mutable)
    }

    fun canMove(block: PlayerBlock, delta: Int): Boolean {
        val group = order.filter { it.isButton == block.isButton }
        val from = group.indexOf(block)
        return from >= 0 && (from + delta) in 0..group.lastIndex
    }

    val isDefault: Boolean get() = order == DEFAULT_ORDER && hidden.isEmpty()

    /** "seek,specs,controls|lyrics" -> primero el orden, despues (tras la barra) las ocultas. */
    fun encode(): String = order.joinToString(",") { it.code } + "|" + hidden.joinToString(",") { it.code }

    companion object {
        val DEFAULT_ORDER: List<PlayerBlock> = PlayerBlock.values().toList()

        /**
         * Lee lo guardado sin fiarse de ello: ignora codigos desconocidos y repetidos, y anade al final las piezas
         * que falten (por ejemplo, una pieza nueva de una version futura). Nunca devuelve una lista incompleta.
         */
        fun decode(raw: String?): PlayerBlockLayout {
            if (raw.isNullOrBlank()) return PlayerBlockLayout()
            val parts = raw.split("|")
            // «vocal» era el boton de quitar voz: ahora ese hueco lo ocupa Transmitir y las piezas guardadas siguen sirviendo.
            val byCode = PlayerBlock.values().associateBy { it.code } + mapOf("vocal" to PlayerBlock.Transmitir)
            val order = parts.getOrNull(0).orEmpty().split(",").mapNotNull { byCode[it.trim()] }.distinct().toMutableList()
            PlayerBlock.values().forEach { if (it !in order) order.add(it) }
            val hidden = parts.getOrNull(1).orEmpty().split(",").mapNotNull { byCode[it.trim()] }.filter { it.canHide }.toSet()
            return PlayerBlockLayout(order, hidden)
        }
    }
}
