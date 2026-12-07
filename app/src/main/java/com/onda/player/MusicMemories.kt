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
