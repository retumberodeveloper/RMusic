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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar

class MusicMemoriesTest {
    @Test fun countsTodayWeekMonthAndLifetimeFromLocalHistory() {
        val now = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 30, 14, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val today = now - 60_000L
        val threeDays = now - 3L * 24 * 60 * 60 * 1000
        val twentyDays = now - 20L * 24 * 60 * 60 * 1000
        val fortyDays = now - 40L * 24 * 60 * 60 * 1000
        val history = listOf(1L to today, 1L to today, 2L to threeDays, 2L to twentyDays, 3L to fortyDays)
        val stats = MusicMemories.calculate(history, mapOf(1L to 5, 2L to 3), now)
        assertEquals(2, stats.todayPlays)
        assertEquals(3, stats.last7DaysPlays)
        assertEquals(4, stats.last30DaysPlays)
        assertEquals(8, stats.lifetimePlays)
        assertEquals(3, stats.activeDays30)
        assertEquals(1L to 2, stats.topTrackIds30.first())
    }

    @Test fun emptyHistoryHasNoBusiestHour() {
        val stats = MusicMemories.calculate(emptyList(), emptyMap(), 1_800_000_000_000L)
        assertEquals(0, stats.last30DaysPlays)
        assertNull(stats.busiestHour)
    }
}
