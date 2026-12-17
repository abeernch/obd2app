package com.abeernch.civicobd.core

import java.util.Calendar

/** One month of driving, beside the month before, for the monthly fuel report. */
data class MonthReport(
    val startMs: Long,
    val endMs: Long,
    val now: MonthFigures,
    val before: MonthFigures,
    val best: TripRow?,       // highest km/L among recorded drives of 3 km or more
    val worst: TripRow?,
    val fills: List<Fillup>,
) {
    val empty: Boolean get() = now.drives == 0 && fills.isEmpty()

    /** Change from the month before, as a fraction (0.08 = 8 % more), or null without both months. */
    fun change(now: Double?, before: Double?): Double? =
        if (now == null || before == null || before == 0.0) null else (now - before) / before
}

data class MonthFigures(
    val drives: Int,
    val km: Double,
    val litres: Double,
    val cost: Double,
    val shared: Double,
    val kmPerL: Double?,      // recorded drives only: hand-added drives have no measured fuel
) {
    val net: Double get() = cost - shared
    val costPerKm: Double? get() = if (km > 0.5) net / km else null

    companion object {
        fun of(trips: List<TripRow>): MonthFigures {
            val measured = trips.filter { !it.manual && it.fuelL > 0.01 }
            val mKm = measured.sumOf { it.distanceKm }
            val mL = measured.sumOf { it.fuelL }
            return MonthFigures(
                drives = trips.size,
                km = trips.sumOf { it.distanceKm },
                litres = trips.sumOf { it.fuelL },
                cost = trips.sumOf { it.cost },
                shared = trips.sumOf { it.shared },
                kmPerL = if (mL > 0.05 && mKm > 0.5) mKm / mL else null,
            )
        }
    }
}

object MonthReports {

    /** Start of the month [back] months before the one holding [now] (0 = this month), and the start of the next. */
    fun bounds(now: Long, back: Int): Pair<Long, Long> {
        val c = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            add(Calendar.MONTH, -back)
        }
        val start = c.timeInMillis
        c.add(Calendar.MONTH, 1)
        return start to c.timeInMillis
    }

    /** The report for the month starting at [start] (ending at [end]), from every drive and fill-up. */
    fun of(start: Long, end: Long, trips: List<TripRow>, fills: List<Fillup>): MonthReport {
        val prevStart = Calendar.getInstance().apply { timeInMillis = start; add(Calendar.MONTH, -1) }.timeInMillis
        val inMonth = trips.filter { it.startMs in start until end }
        val inPrev = trips.filter { it.startMs in prevStart until start }
        val ranked = inMonth.filter { !it.manual && it.distanceKm >= 3.0 && it.fuelL > 0.05 }.sortedBy { it.distanceKm / it.fuelL }
        return MonthReport(
            startMs = start, endMs = end,
            now = MonthFigures.of(inMonth), before = MonthFigures.of(inPrev),
            best = ranked.lastOrNull(),
            worst = ranked.firstOrNull()?.takeIf { ranked.size >= 2 },
            fills = fills.filter { it.timeMs in start until end }.sortedBy { it.timeMs },
        )
    }

    /** "2026-11": which month a report was last announced for, so each is announced once. */
    fun key(ms: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = ms }
        return "%04d-%02d".format(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1)
    }
}
