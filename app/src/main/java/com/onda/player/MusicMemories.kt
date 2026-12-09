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

import java.util.Calendar

/** Estadísticas locales basadas en el historial reciente y el contador acumulado de Room. */
internal data class MusicMemoryStats(
    val todayPlays: Int,
    val last7DaysPlays: Int,
    val last30DaysPlays: Int,
    val lifetimePlays: Int,
    val activeDays30: Int,
    val topTrackIds30: List<Pair<Long, Int>>,
    val busiestHour: Int?,
    val busiestHourCount: Int,
)

internal object MusicMemories {
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    fun calculate(
        history: List<Pair<Long, Long>>,
        lifetimeCounts: Map<Long, Int>,
        nowMs: Long = System.currentTimeMillis(),
    ): MusicMemoryStats {
        val todayStart = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val weekStart = nowMs - 7L * DAY_MS
        val monthStart = nowMs - 30L * DAY_MS
        val last7 = history.filter { it.second in weekStart..nowMs }
        val last30 = history.filter { it.second in monthStart..nowMs }
        val activeDays = last30.map { entry ->
            Calendar.getInstance().apply {
                timeInMillis = entry.second
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }.distinct().size
        val topTracks = last30.groupingBy { it.first }.eachCount().entries
            .sortedByDescending { it.value }.take(5).map { it.key to it.value }
        val hourCounts = last30.groupingBy { entry ->
            Calendar.getInstance().apply { timeInMillis = entry.second }.get(Calendar.HOUR_OF_DAY)
        }.eachCount()
        val busiest = hourCounts.maxByOrNull { it.value }

        return MusicMemoryStats(
            todayPlays = history.count { it.second in todayStart..nowMs },
            last7DaysPlays = last7.size,
            last30DaysPlays = last30.size,
            lifetimePlays = lifetimeCounts.values.sum(),
            activeDays30 = activeDays,
            topTrackIds30 = topTracks,
            busiestHour = busiest?.key,
            busiestHourCount = busiest?.value ?: 0,
        )
    }
}
