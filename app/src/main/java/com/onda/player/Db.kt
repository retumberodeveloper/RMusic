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
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction

@Entity(tableName = "favorites")
data class FavEntity(@PrimaryKey val trackId: Long)

@Entity(tableName = "playlists")
data class PlaylistEntity(@PrimaryKey val id: String, val name: String, val created: Long)

@Entity(tableName = "playlist_items", primaryKeys = ["playlistId", "trackId"])
data class PlaylistItemEntity(val playlistId: String, val trackId: Long, val position: Int)

@Entity(tableName = "history")
data class HistoryEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val trackId: Long, val playedAt: Long)

@Entity(tableName = "play_counts")
data class PlayCountEntity(@PrimaryKey val trackId: Long, val count: Int)

@Entity(tableName = "eq_presets")
data class EqPresetEntity(@PrimaryKey val name: String, val levels: String)

@Entity(tableName = "session")
data class SessionEntity(@PrimaryKey val id: Int = 0, val queue: String, val currentId: Long, val position: Long)

/** Puntos de reanudación manuales, útiles para audiolibros, podcasts y mezclas largas. */
@Entity(tableName = "bookmarks")
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: Long,
    val positionMs: Long,
    val label: String,
    val createdAt: Long,
)

/** Canciones que el usuario ocultó a mano (se guardan por id; sobreviven a reinicios). */
@Entity(tableName = "hidden_tracks")
data class HiddenEntity(@PrimaryKey val trackId: Long)

/** Grupos de duplicados que el usuario decidió omitir ("firma" del grupo), para no volver a avisar. */
@Entity(tableName = "dup_skipped")
data class DupSkipEntity(@PrimaryKey val sig: String)

/** Calidad técnica ya medida de cada archivo. Se guarda para no volver a leer el audio en cada arranque. */
@Entity(tableName = "track_quality")
data class QualityEntity(
    @PrimaryKey val trackId: Long,
    val size: Long,          // si el archivo cambia de tamaño, el dato se descarta y se vuelve a medir
    val lossless: Boolean,
    val bits: Int,
    val sampleRate: Int,
    val hiRes: Boolean,
)

/** Carpetas adicionales elegidas por el usuario (Storage Access Framework). */
@Entity(tableName = "folders")
data class FolderEntity(@PrimaryKey val uri: String, val name: String)

/** Metadatos ya leídos de los archivos de las carpetas adicionales (evita releerlos en cada inicio). */
@Entity(tableName = "music_videos")
data class MusicVideoEntity(
    @PrimaryKey val trackId: Long,
    val uri: String,
    val addedAt: Long,
)

@Entity(tableName = "ext_tracks")
data class ExtTrackEntity(
    @PrimaryKey val uri: String,
    val treeUri: String,
    val treeName: String,
    val relPath: String,
    val title: String,
    val artist: String,
    val album: String,
    val genre: String,
    val year: Int,
    val durationMs: Long,
    val size: Long,
    val added: Long,
)

@Dao
abstract class OndaDao {
    // Favoritos
    @Query("SELECT trackId FROM favorites") abstract suspend fun favs(): List<Long>
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun addFavs(list: List<FavEntity>)
    @Query("DELETE FROM favorites WHERE trackId = :id") abstract suspend fun removeFav(id: Long)
    @Query("DELETE FROM favorites") abstract suspend fun clearFavorites()

    // Listas de reproducción (con orden)
    @Query("SELECT * FROM playlists ORDER BY created") abstract suspend fun playlists(): List<PlaylistEntity>
    @Query("SELECT * FROM playlist_items ORDER BY playlistId, position") abstract suspend fun items(): List<PlaylistItemEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun upsertPlaylist(p: PlaylistEntity)
    @Query("DELETE FROM playlist_items WHERE playlistId = :id") abstract suspend fun clearItems(id: String)
    @Query("DELETE FROM playlists WHERE id = :id") abstract suspend fun deletePlaylistRow(id: String)
    @Query("DELETE FROM playlists") abstract suspend fun clearAllPlaylists()
    @Query("DELETE FROM playlist_items") abstract suspend fun clearAllPlaylistItems()
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun insertItems(list: List<PlaylistItemEntity>)

    @Transaction
    open suspend fun savePlaylist(p: PlaylistEntity, ids: List<Long>) {
        upsertPlaylist(p)
        clearItems(p.id)
        insertItems(ids.mapIndexed { i, t -> PlaylistItemEntity(p.id, t, i) })
    }

    @Transaction
    open suspend fun deletePlaylist(id: String) {
        clearItems(id)
        deletePlaylistRow(id)
    }

    // Historial y estadísticas
    @Query("SELECT * FROM history ORDER BY playedAt DESC LIMIT 300") abstract suspend fun history(): List<HistoryEntity>
    @Insert abstract suspend fun addHistory(h: HistoryEntity)
    @Query("DELETE FROM history") abstract suspend fun clearHistory()
    @Insert abstract suspend fun insertHistoryList(h: List<HistoryEntity>)
    @Query("DELETE FROM history WHERE id NOT IN (SELECT id FROM history ORDER BY playedAt DESC LIMIT 300)")
    abstract suspend fun trimHistory()
    @Query("SELECT * FROM play_counts") abstract suspend fun counts(): List<PlayCountEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun setCount(c: PlayCountEntity)
    @Query("DELETE FROM play_counts") abstract suspend fun clearPlayCounts()

    // Preajustes del ecualizador
    @Query("SELECT * FROM eq_presets ORDER BY name") abstract suspend fun eqPresets(): List<EqPresetEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun saveEq(e: EqPresetEntity)
    @Query("DELETE FROM eq_presets WHERE name = :n") abstract suspend fun deleteEq(n: String)
    @Query("DELETE FROM eq_presets") abstract suspend fun clearEqPresets()

    // Última sesión
    @Query("SELECT * FROM session WHERE id = 0") abstract suspend fun session(): SessionEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun saveSession(s: SessionEntity)
    @Query("DELETE FROM session") abstract suspend fun clearSession()

    // Marcadores de escucha / audiolibros
    @Query("SELECT * FROM bookmarks ORDER BY createdAt DESC") abstract suspend fun bookmarks(): List<BookmarkEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun addBookmark(bookmark: BookmarkEntity): Long
    @Query("DELETE FROM bookmarks WHERE id = :id") abstract suspend fun deleteBookmark(id: Long)
    @Query("DELETE FROM bookmarks") abstract suspend fun clearBookmarks()

    // Índice de calidad (Hi-Res)
    @Query("SELECT * FROM track_quality") abstract suspend fun qualities(): List<QualityEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun putQualities(list: List<QualityEntity>)
    @Query("DELETE FROM track_quality WHERE trackId NOT IN (:keep)") abstract suspend fun pruneQualities(keep: List<Long>)

    // Ocultas y duplicados omitidos
    @Query("SELECT trackId FROM hidden_tracks") abstract suspend fun hiddenIds(): List<Long>
    @Query("DELETE FROM hidden_tracks") abstract suspend fun clearHidden()
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun hide(list: List<HiddenEntity>)
    @Query("DELETE FROM hidden_tracks WHERE trackId IN (:ids)") abstract suspend fun unhide(ids: List<Long>)
    @Query("SELECT sig FROM dup_skipped") abstract suspend fun skippedDups(): List<String>
    @Query("DELETE FROM dup_skipped") abstract suspend fun clearSkippedDuplicates()
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun skipDups(list: List<DupSkipEntity>)

    // Carpetas adicionales
    @Query("SELECT * FROM folders ORDER BY name") abstract suspend fun folders(): List<FolderEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun addFolder(f: FolderEntity)
    @Query("DELETE FROM folders WHERE uri = :uri") abstract suspend fun removeFolder(uri: String)
    @Query("SELECT * FROM ext_tracks") abstract suspend fun extTracks(): List<ExtTrackEntity>
    @Query("SELECT uri FROM ext_tracks WHERE treeUri = :tree") abstract suspend fun extUris(tree: String): List<String>
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun insertExt(list: List<ExtTrackEntity>)
    @Query("DELETE FROM ext_tracks WHERE uri IN (:uris)") abstract suspend fun deleteExt(uris: List<String>)
    @Query("DELETE FROM ext_tracks WHERE treeUri = :tree") abstract suspend fun deleteExtTree(tree: String)

    // Vídeos musicales asociados a canciones. El URI se conserva con permiso persistente del Storage Access Framework.
    @Query("SELECT * FROM music_videos") abstract suspend fun musicVideos(): List<MusicVideoEntity>
    @Query("SELECT uri FROM music_videos WHERE trackId = :trackId LIMIT 1") abstract suspend fun musicVideo(trackId: Long): String?
    @Query("SELECT COUNT(*) FROM music_videos WHERE uri = :uri") abstract suspend fun countMusicVideosUsingUri(uri: String): Int
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun saveMusicVideo(video: MusicVideoEntity)
    @Query("DELETE FROM music_videos WHERE trackId = :trackId") abstract suspend fun deleteMusicVideo(trackId: Long)
}

@Database(
    entities = [
        FavEntity::class, PlaylistEntity::class, PlaylistItemEntity::class, HistoryEntity::class,
        PlayCountEntity::class, EqPresetEntity::class, SessionEntity::class,
        FolderEntity::class, ExtTrackEntity::class, HiddenEntity::class, DupSkipEntity::class, QualityEntity::class, BookmarkEntity::class, MusicVideoEntity::class,
    ],
    version = 5, exportSchema = false
)
abstract class OndaDb : RoomDatabase() {
    abstract fun dao(): OndaDao

    companion object {
        @Volatile private var inst: OndaDb? = null
        fun get(ctx: Context): OndaDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(ctx.applicationContext, OndaDb::class.java, "onda.db")
                .addMigrations(object : androidx.room.migration.Migration(2, 3) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS track_quality (trackId INTEGER NOT NULL, size INTEGER NOT NULL, lossless INTEGER NOT NULL, bits INTEGER NOT NULL, sampleRate INTEGER NOT NULL, hiRes INTEGER NOT NULL, PRIMARY KEY(trackId))")
                    }
                }, object : androidx.room.migration.Migration(3, 4) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS bookmarks (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, trackId INTEGER NOT NULL, positionMs INTEGER NOT NULL, label TEXT NOT NULL, createdAt INTEGER NOT NULL)")
                    }
                }, object : androidx.room.migration.Migration(4, 5) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS music_videos (trackId INTEGER NOT NULL, uri TEXT NOT NULL, addedAt INTEGER NOT NULL, PRIMARY KEY(trackId))")
                    }
                }, object : androidx.room.migration.Migration(1, 2) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS hidden_tracks (trackId INTEGER NOT NULL, PRIMARY KEY(trackId))")
                        db.execSQL("CREATE TABLE IF NOT EXISTS dup_skipped (sig TEXT NOT NULL, PRIMARY KEY(sig))")
                    }
                }).build().also { inst = it }
        }
    }
}
