package com.focus.launcher.data

import java.time.LocalDate

/**
 * The hours of the day that belong to this part of the day, in the order they happen.
 * Night runs over midnight, so it reads 21, 22, 23, 0, 1, 2, 3, 4.
 */
fun DayPeriod.hourList(): List<Int> {
    val hours = (0 until 24).filter { DayPeriod.ofHour(it) == this }
    return if (this == DayPeriod.NIGHT) hours.filter { it >= 12 } + hours.filter { it < 12 } else hours
}

/** "in the morning", "at night": how a part of the day reads inside a sentence. */
fun DayPeriod.phrase(): String = if (this == DayPeriod.NIGHT) "at night" else "in the ${label.lowercase()}"

/**
 * Screen time of one day, one week or one month, ready to be cut by hour, by part of the day or by app.
 * Every number is a sum of the per-app, per-hour milliseconds that [DayUsage] already holds, so the
 * Today, Week and Month screens (and the pages they open) all read the same data.
 *
 * @param days the days that make up the span, in order (future days are simply empty).
 * @param daysCounted how many of them have begun; the divisor for "a day on average".
 * @param noun "day", "week" or "month": used in sentences such as "of this week's screen time".
 */
class UsageSpan(val days: List<DayUsage>, daysCounted: Int, val noun: String) {
    val daysCounted: Int = daysCounted.coerceAtLeast(1)

    /** package -> milliseconds in each of the 24 hours, summed over the span. */
    private val perApp: Map<String, LongArray> = HashMap<String, LongArray>().also { out ->
        for (day in days) for ((pkg, hours) in day.appHours) {
            val acc = out.getOrPut(pkg) { LongArray(24) }
            for (i in 0 until 24) acc[i] += hours[i]
        }
    }

    /** The whole phone, per hour of the day, summed over the span. */
    val perHour: LongArray = LongArray(24).also { out ->
        for (day in days) for (i in 0 until 24) out[i] += day.perHour[i]
    }

    val total: Long = perHour.sum()

    val unlocks: Int = days.sumOf { it.unlocks }

    /** One app's milliseconds in each of the 24 hours, summed over the span. */
    fun hoursOf(pkg: String): LongArray = perApp[pkg] ?: LongArray(24)

    /** The whole phone's time inside the given hours of the day. */
    fun totalIn(hours: Collection<Int>): Long = hours.sumOf { perHour[it] }

    /** Apps with time inside the given hours of the day, the biggest first. */
    fun appsIn(hours: Collection<Int>, minMs: Long = 1000L): List<Pair<String, Long>> =
        perApp.entries
            .map { (pkg, arr) -> pkg to hours.sumOf { arr[it] } }
            .filter { it.second >= minMs }
            .sortedByDescending { it.second }

    /** On how many days of the span the app was used for at least a minute. */
    fun daysUsed(pkg: String): Int = days.count { (it.appHours[pkg]?.sum() ?: 0L) >= 60_000L }

    /** The app's total for each day of the span. */
    fun perDay(pkg: String): List<Pair<LocalDate, Long>> = days.map { it.date to (it.appHours[pkg]?.sum() ?: 0L) }

    /** The part of the day in which the app is used the most. */
    fun peakPeriod(pkg: String): DayPeriod {
        val hours = hoursOf(pkg)
        return DayPeriod.entries.maxByOrNull { p -> p.hourList().sumOf { h -> hours[h] } } ?: DayPeriod.EVENING
    }
}
