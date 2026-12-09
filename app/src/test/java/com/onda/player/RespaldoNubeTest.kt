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
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Ida y vuelta del respaldo (el mismo JSON que viaja a Drive): lo que se exporta es lo que se restaura. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RespaldoNubeTest {
    private lateinit var ctx: Context

    @Before fun setUp() = runBlocking {
        ctx = ApplicationProvider.getApplicationContext()
        val dao = OndaDb.get(ctx).dao()
        dao.clearFavorites(); dao.clearAllPlaylists(); dao.clearAllPlaylistItems(); dao.clearHistory(); dao.clearBookmarks()
        dao.clearPlayCounts(); dao.clearEqPresets(); dao.clearSession(); dao.clearHidden(); dao.clearSkippedDuplicates()
        ctx.getSharedPreferences("onda_settings", Context.MODE_PRIVATE).edit().clear().apply()
        ctx.getSharedPreferences("rmusic_cloud", Context.MODE_PRIVATE).edit().clear().apply()
    }

    @After fun tearDown() { ctx.getSharedPreferences("rmusic_cloud", Context.MODE_PRIVATE).edit().clear().apply() }

    private suspend fun sembrar() {
        val dao = OndaDb.get(ctx).dao()
        dao.addFavs(listOf(FavEntity(11), FavEntity(22), FavEntity(33)))
        dao.savePlaylist(PlaylistEntity("p1", "Para correr", 1000L), listOf(5L, 6L, 7L))
        dao.savePlaylist(PlaylistEntity("p2", "Noche", 2000L), listOf(9L))
        dao.addBookmark(BookmarkEntity(trackId = 5, positionMs = 61_000, label = "Estribillo", createdAt = 3000L))
        ctx.getSharedPreferences("onda_settings", Context.MODE_PRIVATE).edit()
            .putBoolean("dark", true).putInt("homeLayout", 1).putString("tema", "ñandú ♪").apply()
    }

    @Test fun exportarYRestaurarDevuelveExactamenteLosMismosDatos() = runBlocking {
        sembrar()
        val json = DataBackup.toJson(ctx)

        // el teléfono "nuevo": todo vacío y con ajustes distintos
        val dao = OndaDb.get(ctx).dao()
        dao.clearFavorites(); dao.clearAllPlaylists(); dao.clearAllPlaylistItems(); dao.clearBookmarks()
        ctx.getSharedPreferences("onda_settings", Context.MODE_PRIVATE).edit().clear().putInt("homeLayout", 0).apply()
        assertTrue(dao.favs().isEmpty()); assertTrue(dao.playlists().isEmpty())

        DataBackup.restoreFromJson(ctx, json)

        assertEquals(setOf(11L, 22L, 33L), dao.favs().toSet())
        val listas = dao.playlists().associateBy { it.id }
        assertEquals("Para correr", listas.getValue("p1").name); assertEquals("Noche", listas.getValue("p2").name)
        val items = dao.items().groupBy { it.playlistId }
        assertEquals(listOf(5L, 6L, 7L), items.getValue("p1").sortedBy { it.position }.map { it.trackId })
        assertEquals(listOf(9L), items.getValue("p2").map { it.trackId })
        val marcador = dao.bookmarks().single()
        assertEquals("Estribillo", marcador.label); assertEquals(61_000L, marcador.positionMs)
        val p = ctx.getSharedPreferences("onda_settings", Context.MODE_PRIVATE)
        assertTrue(p.getBoolean("dark", false)); assertEquals(1, p.getInt("homeLayout", 0)); assertEquals("ñandú ♪", p.getString("tema", null))
    }

    @Test fun restaurarReemplazaLoQueHabiaEnVezDeMezclarlo() = runBlocking {
        sembrar()
        val json = DataBackup.toJson(ctx)
        val dao = OndaDb.get(ctx).dao()
        dao.addFavs(listOf(FavEntity(999)))                      // algo que no estaba en el respaldo
        dao.savePlaylist(PlaylistEntity("extra", "Sobra", 5L), listOf(1L))

        DataBackup.restoreFromJson(ctx, json)

        assertFalse(999L in dao.favs()); assertEquals(setOf("p1", "p2"), dao.playlists().map { it.id }.toSet())
    }

    @Test fun laSesionDeGoogleNuncaViajaEnElRespaldo() = runBlocking {
        ctx.getSharedPreferences("rmusic_cloud", Context.MODE_PRIVATE).edit()
            .putBoolean("signedIn", true).putString("email", "secreto@gmail.com").putString("name", "Persona Secreta").putString("driveFolderId", "FOLDER-SECRETO").apply()
        sembrar()
        val json = DataBackup.toJson(ctx)
        assertFalse(json, json.contains("secreto@gmail.com")); assertFalse(json, json.contains("Persona Secreta")); assertFalse(json, json.contains("FOLDER-SECRETO"))
        assertFalse(json, json.contains("rmusic_cloud"))
    }

    @Test fun restaurarNoTocaLaSesionDeGoogleDeEsteTelefono() = runBlocking {
        sembrar()
        val json = DataBackup.toJson(ctx)
        ctx.getSharedPreferences("rmusic_cloud", Context.MODE_PRIVATE).edit().putBoolean("signedIn", true).putString("email", "yo@gmail.com").putString("driveFolderId", "MI-CARPETA").apply()
        DataBackup.restoreFromJson(ctx, json)
        val c = ctx.getSharedPreferences("rmusic_cloud", Context.MODE_PRIVATE)
        assertTrue(c.getBoolean("signedIn", false)); assertEquals("yo@gmail.com", c.getString("email", null)); assertEquals("MI-CARPETA", c.getString("driveFolderId", null))
    }

    @Test fun unArchivoQueNoEsUnRespaldoSeRechazaSinTocarNada() = runBlocking {
        sembrar()
        val dao = OndaDb.get(ctx).dao()
        val mala = runCatching { DataBackup.restoreFromJson(ctx, """{"format":"otra-cosa","version":2}""") }
        assertTrue(mala.isFailure)
        val futura = runCatching { DataBackup.restoreFromJson(ctx, """{"format":"rmusic-backup","version":99}""") }
        assertTrue(futura.isFailure)
        val rota = runCatching { DataBackup.restoreFromJson(ctx, "esto no es json") }
        assertTrue(rota.isFailure)
        assertEquals(setOf(11L, 22L, 33L), dao.favs().toSet())   // nada se borró
    }

    @Test fun elRespaldoTieneElFormatoYVersionEsperados() = runBlocking {
        sembrar()
        val o = JSONObject(DataBackup.toJson(ctx))
        assertEquals("rmusic-backup", o.getString("format")); assertEquals(2, o.getInt("version"))
        assertEquals(3, o.getJSONArray("favorites").length()); assertEquals(2, o.getJSONArray("playlists").length())
    }
}
