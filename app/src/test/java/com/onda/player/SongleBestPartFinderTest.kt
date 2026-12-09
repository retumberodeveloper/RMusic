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

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.runner.RunWith
import org.junit.Test
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SongleBestPartFinderTest {
    @Test
    fun choosesFirstOccurrenceFromMostRepeatedChorusGroup() {
        val root = JSONObject().put(
            "song", JSONObject().put(
                "scene", JSONObject().put(
                    "chorusSegments", JSONArray()
                        .put(JSONObject().put("duration", 18_000).put("repeats", JSONArray()
                            .put(JSONObject().put("start", 45_000).put("duration", 18_000))
                            .put(JSONObject().put("start", 105_000).put("duration", 18_000))
                            .put(JSONObject().put("start", 165_000).put("duration", 18_000))
                        ))
                        .put(JSONObject().put("duration", 12_000).put("repeats", JSONArray()
                            .put(JSONObject().put("start", 28_000).put("duration", 12_000))
                            .put(JSONObject().put("start", 88_000).put("duration", 12_000))
                        ))
                )
            )
        )

        assertEquals(45_000L, SongleBestPartFinder.selectBestPartStart(root, 230_000L))
    }

    @Test
    fun supportsSongleSecondBasedRepeatTimes() {
        val root = JSONObject().put(
            "repeatSegments", JSONArray().put(
                JSONObject().put("duration", 16.0).put("repeats", JSONArray()
                    .put(JSONObject().put("start", 52.0).put("duration", 16.0))
                    .put(JSONObject().put("start", 112.0).put("duration", 16.0))
                )
            )
        )

        assertEquals(52_000L, SongleBestPartFinder.selectBestPartStart(root, 220_000L))
    }

    @Test
    fun rejectsMissingOrOutOfRangeMarkers() {
        val root = JSONObject().put(
            "chorusSegments", JSONArray().put(
                JSONObject().put("repeats", JSONArray()
                    .put(JSONObject().put("start", 225_000).put("duration", 10_000))
                )
            )
        )
        assertNull(SongleBestPartFinder.selectBestPartStart(root, 230_000L))
        assertNull(SongleBestPartFinder.selectBestPartStart(JSONObject(), 230_000L))
    }
}
