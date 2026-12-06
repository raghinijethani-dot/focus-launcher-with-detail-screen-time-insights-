package com.focus.launcher.ui.review

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.focus.launcher.Graph
import com.focus.launcher.data.DayPeriod
import com.focus.launcher.data.DayUsage
import com.focus.launcher.data.Settings
import com.focus.launcher.data.TimeFormat
import com.focus.launcher.data.UsageSpan
import com.focus.launcher.data.hourList
import com.focus.launcher.data.phrase
import com.focus.launcher.ui.components.Hairline
import com.focus.launcher.ui.components.Label
import com.focus.launcher.ui.components.T
import com.focus.launcher.ui.components.VSpace
import com.focus.launcher.ui.home.HourScale
import com.focus.launcher.ui.home.currentLocale
import com.focus.launcher.ui.theme.LocalFocusColors
import com.focus.launcher.util.formatDuration
import com.focus.launcher.util.formatHour
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * A page opened from the screen-time tabs. Pages stack: Morning -> an app -> back to Morning.
 * [span] is the day, week or month the page was opened from; [title] names it.
 */
internal sealed interface Drill {
    val span: UsageSpan
    val title: String

    /** The apps used in one part of the day, and the hours of it. */
    class Period(override val span: UsageSpan, override val title: String, val period: DayPeriod) : Drill

    /**
     * One app, hour by hour. [within] are hours that were asked about (a part of the day or a picked
     * time range) and [withinPhrase] says them in a sentence ("in the morning", "between 2 PM and 5 PM").
     */
    class App(
        override val span: UsageSpan,
        override val title: String,
        val pkg: String,
        val within: List<Int>? = null,
        val withinPhrase: String? = null,
    ) : Drill
}

// ---- small helpers -----------------------------------------------------------------------------

@Composable
internal fun rememberUse24h(settings: Settings): Boolean {
    val context = LocalContext.current
    return when (settings.timeFormat) {
        TimeFormat.SYSTEM -> DateFormat.is24HourFormat(context)
        TimeFormat.H24 -> true
        TimeFormat.H12 -> false
    }
}

/** "2 PM – 5 PM". [toExclusive] may be 24 (midnight). */
internal fun hourSpan(from: Int, toExclusive: Int, use24h: Boolean): String =
    "${formatHour(from, use24h)} – ${formatHour(toExclusive, use24h)}"

/** Minutes as people say them: "23 min", "<1 min", and hours once it is more than an hour. */
internal fun minutesLabel(ms: Long): String = when {
    ms <= 0L -> "0 min"
    ms < 60_000L -> "<1 min"
    ms <= DayUsage.HOUR_MS -> "${ms / 60_000L} min"
    else -> formatDuration(ms)
}

private fun percentOf(part: Long, whole: Long): Int = if (whole > 0) (part * 100f / whole).roundToInt() else 0

private fun slotOf(x: Float, width: Int, n: Int): Int =
    if (width <= 0 || n <= 0) 0 else ((x / width) * n).toInt().coerceIn(0, n - 1)

// ---- the bar chart with a pop-up ---------------------------------------------------------------

/**
 * Bars you can touch. Tap a bar, or slide a finger along them, and a small pop-up above the chart
 * names that slot and its time. With [onRange] set the chart picks a range instead: tap one bar or
 * drag across several, and the callback receives the first and last bar (inclusive).
 * Only horizontal drags are taken, so the page still scrolls when you start on the chart.
 */
@Composable
internal fun SlotChart(
    values: List<Long>,
    tipTitle: (Int) -> String,
    tipValue: (Int) -> String,
    modifier: Modifier = Modifier,
    tipNote: ((Int) -> String)? = null,
    height: Dp = 110.dp,
    gap: Dp = 2.dp,
    highlight: Set<Int>? = null,
    onRange: ((Int, Int) -> Unit)? = null,
    hint: String = "Tap a bar to see the exact time",
    axis: (@Composable () -> Unit)? = null,
) {
    val c = LocalFocusColors.current
    val n = values.size
    var selected by remember { mutableStateOf<Int?>(null) }
    val sel = selected?.takeIf { it in 0 until n }
    val pick = onRange
    val maxValue = (values.maxOrNull() ?: 0L).coerceAtLeast(1L)

    Column(modifier.fillMaxWidth()) {
        // The pop-up lives in its own row, so showing it never moves the chart.
        BoxWithConstraints(Modifier.fillMaxWidth().height(58.dp)) {
            if (sel == null || pick != null) {
                T(hint, Modifier.align(Alignment.CenterStart), size = 12.sp, color = c.faint, maxLines = 1)
            } else {
                val tipWidth = 150.dp
                val slot = maxWidth / n
                val x = (slot * sel + slot / 2 - tipWidth / 2).coerceIn(0.dp, (maxWidth - tipWidth).coerceAtLeast(0.dp))
                Column(
                    Modifier.offset(x = x).width(tipWidth).border(1.dp, c.dim).background(c.bg)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    T(tipTitle(sel), size = 11.sp, color = c.dim, maxLines = 1)
                    T(tipValue(sel), size = 15.sp, weight = FontWeight.Medium, maxLines = 1)
                    if (tipNote != null) T(tipNote(sel), size = 11.sp, color = c.dim, maxLines = 1)
                }
            }
        }

        Canvas(
            Modifier.fillMaxWidth().height(height)
                .pointerInput(n, pick != null) {
                    detectTapGestures { o ->
                        val i = slotOf(o.x, size.width, n)
                        if (pick != null) {
                            pick(i, i)
                        } else {
                            selected = if (selected == i) null else i
                        }
                    }
                }
                .pointerInput(n, pick != null) {
                    var anchor = 0
                    detectHorizontalDragGestures(
                        onDragStart = { o ->
                            anchor = slotOf(o.x, size.width, n)
                            if (pick != null) {
                                pick(anchor, anchor)
                            } else {
                                selected = anchor
                            }
                        },
                    ) { change, _ ->
                        val i = slotOf(change.position.x, size.width, n)
                        if (pick != null) {
                            pick(minOf(anchor, i), maxOf(anchor, i))
                        } else {
                            selected = i
                        }
                    }
                },
        ) {
            val g = gap.toPx()
            val cell = (size.width - g * (n - 1)) / n
            val onColor = if (pick != null) c.fg else c.dim
            for (i in 0 until n) {
                val x = i * (cell + g)
                val v = values[i]
                if (v <= 0L) {
                    drawRect(c.line, Offset(x, size.height - 1.dp.toPx()), Size(cell, 1.dp.toPx()))
                    continue
                }
                val on = highlight == null || i in highlight
                val color = when {
                    i == sel -> c.fg
                    on -> onColor
                    else -> c.faint
                }
                val barHeight = (v.toFloat() / maxValue * size.height).coerceAtLeast(2.dp.toPx())
                drawRect(color, Offset(x, size.height - barHeight), Size(cell, barHeight))
            }
        }
        if (axis != null) {
            VSpace(2.dp)
            axis()
        }
    }
}

/** One number under each bar; for charts that show only a few hours. */
@Composable
private fun SlotLabels(labels: List<String>) {
    val c = LocalFocusColors.current
    Row(Modifier.fillMaxWidth()) {
        for (l in labels) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { T(l, size = 10.sp, color = c.faint, maxLines = 1) }
        }
    }
}

/**
 * Time per hour of the day. [hours] picks which hours to draw: all 24, or just those of a part of
 * the day. Over several days the bars are totals, and the pop-up adds the average per day.
 */
@Composable
internal fun HourChart(
    perHour: LongArray,
    hours: List<Int>,
    daysCounted: Int,
    use24h: Boolean,
    highlight: Set<Int>? = null,
    onRange: ((Int, Int) -> Unit)? = null,
    height: Dp = 110.dp,
) {
    val full = hours.size == 24
    SlotChart(
        values = hours.map { perHour[it] },
        tipTitle = { i -> hourSpan(hours[i], hours[i] + 1, use24h) },
        tipValue = { i -> minutesLabel(perHour[hours[i]]) },
        tipNote = if (daysCounted > 1) ({ i -> "${minutesLabel(perHour[hours[i]] / daysCounted)} a day" }) else null,
        height = height,
        gap = if (full) 2.dp else 6.dp,
        highlight = highlight,
        onRange = onRange,
        hint = if (onRange != null) "Drag across the bars to choose hours" else "Tap an hour to see the minutes",
        axis = { if (full) HourScale() else SlotLabels(hours.map { it.toString() }) },
    )
}

// ---- rows and sections used by the tabs --------------------------------------------------------

/** Morning, Afternoon, Evening, Night with their time and share; tap one to see its apps. */
@Composable
internal fun PeriodRows(span: UsageSpan, title: String, onOpen: (Drill) -> Unit) {
    val totals = DayPeriod.entries.associateWith { span.totalIn(it.hourList()) }
    val biggest = totals.values.max().coerceAtLeast(1L)
    val peak = if (span.total > 0) totals.maxByOrNull { it.value }?.key else null
    for (p in DayPeriod.entries) {
        val ms = totals[p] ?: 0L
        UsageRow(
            label = p.label,
            value = "${formatDuration(ms)}  ·  ${percentOf(ms, span.total)}%",
            fraction = ms.toFloat() / biggest,
            note = p.hours,
            strong = p == peak,
            onClick = { onOpen(Drill.Period(span, title, p)) },
        )
    }
}

/**
 * "Pick a time range": two steppers and a chart you can drag across. Shows what the phone was used
 * for in those hours, app by app. Over a week or a month it adds up the same hours of every day.
 * The data is kept by the hour, so a range starts and ends on the hour.
 */
@Composable
internal fun TimeRangeSection(span: UsageSpan, title: String, settings: Settings, onOpen: (Drill) -> Unit) {
    val c = LocalFocusColors.current
    val use24h = rememberUse24h(settings)
    var from by rememberSaveable { mutableIntStateOf(14) }
    var to by rememberSaveable { mutableIntStateOf(17) }
    val hours = (from until to).toList()
    val total = span.totalIn(hours)
    val apps = remember(span, from, to) { span.appsIn(hours) }

    Label("Pick a time range")
    VSpace(8.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Stepper("From", formatHour(from, use24h), Modifier.weight(1f), { if (from > 0) from-- }) { if (from < to - 1) from++ }
        Stepper("To", formatHour(to, use24h), Modifier.weight(1f), { if (to > from + 1) to-- }) { if (to < 24) to++ }
    }
    VSpace(6.dp)
    HourChart(
        perHour = span.perHour,
        hours = (0 until 24).toList(),
        daysCounted = span.daysCounted,
        use24h = use24h,
        highlight = hours.toSet(),
        onRange = { a, b -> from = a; to = b + 1 },
        height = 84.dp,
    )
    VSpace(14.dp)
    T(formatDuration(total), size = 40.sp, weight = FontWeight.Light, maxLines = 1)
    T(
        buildString {
            append("between ${hourSpan(from, to, use24h)}")
            if (span.days.size > 1) append(", all ${span.noun}")
            if (span.total > 0) append("  ·  ${percentOf(total, span.total)}% of this ${span.noun}'s screen time")
        },
        size = 14.sp, color = c.dim, lineHeight = 20.sp,
    )
    VSpace(8.dp)
    if (apps.isEmpty()) {
        T("No app was used in these hours.", Modifier.padding(vertical = 10.dp), size = 16.sp, color = c.dim)
    } else {
        val biggest = apps.first().second
        val phrase = "between ${formatHour(from, use24h)} and ${formatHour(to, use24h)}"
        for ((pkg, ms) in apps.take(15)) {
            UsageRow(
                label = Graph.apps.labelForPackage(pkg),
                value = "${formatDuration(ms)}  ·  ${percentOf(ms, total)}%",
                fraction = ms.toFloat() / biggest,
                note = null,
                onClick = { onOpen(Drill.App(span, title, pkg, hours, phrase)) },
            )
        }
        if (apps.size > 15) T("and ${apps.size - 15} more apps.", Modifier.padding(top = 6.dp), size = 13.sp, color = c.dim)
    }
}

@Composable
private fun Stepper(label: String, value: String, modifier: Modifier, onMinus: () -> Unit, onPlus: () -> Unit) {
    val c = LocalFocusColors.current
    Column(modifier) {
        T(label, size = 12.sp, color = c.dim)
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("‹", Modifier.clickable(onClick = onMinus).padding(end = 12.dp, top = 4.dp, bottom = 4.dp), size = 26.sp, color = c.dim)
            T(value, size = 18.sp, weight = FontWeight.Medium, maxLines = 1)
            T("›", Modifier.clickable(onClick = onPlus).padding(start = 12.dp, top = 4.dp, bottom = 4.dp), size = 26.sp, color = c.dim)
        }
    }
}

// ---- the pages that open on top of the tabs ----------------------------------------------------

/** Full-screen page above the tabs (the tabs underneath keep their place). */
@Composable
internal fun DrillHost(drill: Drill, settings: Settings, onOpen: (Drill) -> Unit, onBack: () -> Unit) {
    val c = LocalFocusColors.current
    val heading = when (drill) {
        is Drill.Period -> drill.period.label
        is Drill.App -> Graph.apps.labelForPackage(drill.pkg)
    }
    Column(
        Modifier.fillMaxSize().background(c.bg)
            // Taps must not fall through to the tabs underneath.
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 24.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            T("←", Modifier.clickable(onClick = onBack).padding(horizontal = 12.dp, vertical = 10.dp), size = 22.sp)
            T(heading, Modifier.weight(1f).padding(start = 4.dp), size = 22.sp, weight = FontWeight.Medium, maxLines = 1)
        }
        Hairline()
        when (drill) {
            is Drill.Period -> PeriodPage(drill, settings, onOpen)
            is Drill.App -> AppPage(drill, settings)
        }
    }
}

@Composable
private fun PeriodPage(d: Drill.Period, settings: Settings, onOpen: (Drill) -> Unit) {
    val c = LocalFocusColors.current
    val use24h = rememberUse24h(settings)
    val span = d.span
    val hours = remember(d.period) { d.period.hourList() }
    val total = span.totalIn(hours)
    val apps = remember(span, d.period) { span.appsIn(hours) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
        VSpace(22.dp)
        Label(d.title)
        VSpace(6.dp)
        T(formatDuration(total), size = 54.sp, weight = FontWeight.Light, maxLines = 1)
        T(
            "${percentOf(total, span.total)}% of this ${span.noun}'s screen time  ·  ${hourSpan(hours.first(), hours.last() + 1, use24h)}",
            size = 14.sp, color = c.dim, lineHeight = 20.sp,
        )
        if (span.days.size > 1) {
            VSpace(2.dp)
            T("${formatDuration(total / span.daysCounted)} a day on average", size = 14.sp, color = c.dim)
        }

        VSpace(28.dp)
        Label("Hour by hour")
        VSpace(4.dp)
        HourChart(span.perHour, hours, span.daysCounted, use24h)

        VSpace(28.dp)
        Label(if (d.period == DayPeriod.NIGHT) "Apps at night" else "Apps in the ${d.period.label.lowercase()}")
        VSpace(8.dp)
        if (apps.isEmpty()) {
            T("Nothing was used then.", Modifier.padding(vertical = 10.dp), size = 16.sp, color = c.dim)
        } else {
            val biggest = apps.first().second
            for ((pkg, ms) in apps) {
                UsageRow(
                    label = Graph.apps.labelForPackage(pkg),
                    value = "${formatDuration(ms)}  ·  ${percentOf(ms, total)}%",
                    fraction = ms.toFloat() / biggest,
                    note = null,
                    onClick = { onOpen(Drill.App(span, d.title, pkg, hours, d.period.phrase())) },
                )
            }
        }
        VSpace(48.dp)
    }
}

@Composable
private fun AppPage(d: Drill.App, settings: Settings) {
    val c = LocalFocusColors.current
    val use24h = rememberUse24h(settings)
    val locale = currentLocale()
    val span = d.span
    val values = remember(span, d.pkg) { span.hoursOf(d.pkg) }
    val total = values.sum()
    val within = d.within

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
        VSpace(22.dp)
        Label(d.title)
        VSpace(6.dp)
        T(formatDuration(total), size = 54.sp, weight = FontWeight.Light, maxLines = 1)
        if (span.days.size > 1) {
            T(
                "${formatDuration(total / span.daysCounted)} a day  ·  used on ${span.daysUsed(d.pkg)} of ${span.daysCounted} days",
                size = 14.sp, color = c.dim, lineHeight = 20.sp,
            )
        }
        if (span.total > 0) {
            T("${percentOf(total, span.total)}% of this ${span.noun}'s screen time", size = 14.sp, color = c.dim)
        }
        if (within != null && d.withinPhrase != null) {
            VSpace(6.dp)
            T("Of that, ${formatDuration(within.sumOf { values[it] })} ${d.withinPhrase}.", size = 15.sp, lineHeight = 22.sp)
        }

        VSpace(28.dp)
        Label("Hour by hour")
        VSpace(4.dp)
        HourChart(values, (0 until 24).toList(), span.daysCounted, use24h, highlight = within?.toSet())
        if (total > 0) {
            val busiest = values.indices.maxByOrNull { values[it] } ?: 0
            VSpace(10.dp)
            T("Busiest hour: ${hourSpan(busiest, busiest + 1, use24h)} (${minutesLabel(values[busiest])}).", size = 14.sp, color = c.dim)
        }

        VSpace(28.dp)
        Label("Time of day")
        VSpace(8.dp)
        val parts = DayPeriod.entries.associateWith { p -> p.hourList().sumOf { values[it] } }
        val biggest = parts.values.max().coerceAtLeast(1L)
        for (p in DayPeriod.entries) {
            val ms = parts[p] ?: 0L
            UsageRow(
                label = p.label,
                value = "${formatDuration(ms)}  ·  ${percentOf(ms, total)}%",
                fraction = ms.toFloat() / biggest,
                note = p.hours,
                strong = ms == biggest && ms > 0,
            )
        }

        if (span.days.size > 1) {
            VSpace(28.dp)
            Label("Day by day")
            VSpace(8.dp)
            val daily = span.perDay(d.pkg).filter { it.second > 0 }
            val most = daily.maxOfOrNull { it.second } ?: 1L
            val pattern = DateTimeFormatter.ofPattern("EEE, d MMM", locale)
            for ((date, ms) in daily) {
                UsageRow(label = date.format(pattern), value = formatDuration(ms), fraction = ms.toFloat() / most, note = null)
            }
        }
        VSpace(48.dp)
    }
}
