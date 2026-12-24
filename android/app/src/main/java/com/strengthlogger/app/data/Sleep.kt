package com.strengthlogger.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What is usual until there are [LEARN_FROM] nights in [LEARN_DAYS] days to go by, in minutes. */
private const val USUAL_SLEEP = 450
private const val LEARN_FROM = 14
private const val LEARN_DAYS = 30L

/** However little you sleep, that isn't what is usual, or weeks of it would make a short night look fine. Nor is sleeping in. */
private val USUAL_WITHIN = 450..480

/**
 * A night's sleep that neither adds to debt nor pays it back, in minutes. Not learned: how much you
 * usually sleep doesn't say how much you need, and sleeping badly for long enough would make it enough.
 */
val ENOUGH = 450..480

/** Last night matters from so many minutes under usual, and is as bad as it gets at the second. */
private const val UNDER_FROM = 60
private const val UNDER_MOST = 150

/** The same for the debt. */
private const val DEBT_FROM = 120
private const val DEBT_MOST = 300

/**
 * What is left of debt a day later. Recent nights matter most, and fade with a time constant of a week in the
 * model of Ramakrishnan et al. (Sleep 2016), which fits performance after short nights in several labs.
 */
private val FADE = exp(-1 / 7.0)

/** How far back debt goes, when next to nothing is left of it, and how recent the last night has to be to say anything. */
private const val DEBT_DAYS = 30L
private const val DEBT_KNOWN = 7L

/** Less than this, in minutes, is none. */
private const val NO_DEBT = 10

/** The severity from which it is [SleepLevel.Short]. */
private const val SHORT = 1 / 3.0

/** Nights to show and average, and with all of them: four whole weeks, so that every day of the week counts the same. */
const val SLEEP_SHOWN = 7
const val SLEEP_ALL = 28

/** How many nights it takes to average a week, and to say more about four weeks than about the last one. */
private const val AVERAGE_FROM = 5
private const val ALL_FROM = 10

/** What [SleepLog.tonight] goes by. Longer than what is shown, so that a late weekend hardly moves it. */
private const val TONIGHT_DAYS = 14
private const val TONIGHT_FROM = 7

/** Pieces of sleep no further apart than this are one, in seconds. */
private const val GAP = 3600L
private const val NIGHT = 180 * 60L
private const val SHORT_NIGHT = 90 * 60L
private const val NAP = 20 * 60L

/** Being awake for longer than this makes two naps of it, so that one of them can be wrong. */
private const val NAP_GAP = 600L

/** One stretch of sleep as an app recorded it, in epoch seconds. [asleep] leaves out being awake in between. */
data class Slumber(val from: Long, val to: Long, val asleep: List<LongRange>, val still: List<LongRange>?, val offsetSec: Int, val source: String) {
    private fun local(at: Long) = Instant.ofEpochSecond(at).atOffset(ZoneOffset.ofTotalSeconds(offsetSec))

    /** Going to bed from 6 PM on is for the next day, whichever side of midnight that is. */
    val day: LocalDate get() = local(from).let { if (it.hour >= 18) it.toLocalDate().plusDays(1) else local(to).toLocalDate() }

    /** Dozing off in the evening isn't a night. */
    val lastsIntoMorning get() = local(to).let { it.toLocalDate() == day && it.hour in 3..13 } && local(from).hour.let { it >= 18 || it < 6 }
}

/** The seconds in these, counting what overlaps once. */
private fun List<LongRange>.length(): Long {
    var sum = 0L
    var end = Long.MIN_VALUE
    for (one in sortedBy { it.first }) {
        sum += maxOf(0, one.last - maxOf(one.first, end))
        end = maxOf(end, one.last)
    }
    return sum
}

/** What was asleep, in pieces with no more than [NAP_GAP] between them. */
private fun List<Slumber>.naps(): List<Nap> = flatMap { it.asleep }.sortedBy { it.first }.fold(emptyList<List<LongRange>>()) { done, one ->
    val last = done.lastOrNull()
    if (last != null && one.first - last.maxOf { it.last } <= NAP_GAP) done.dropLast(1) + listOf(last + listOf(one)) else done + listOf(listOf(one))
}.map { piece -> Nap(piece.first().first, piece.maxOf { it.last }, (piece.length() / 60).toInt()) }

/** One nap, in epoch seconds, and how many [minutes] of it were asleep. */
data class Nap(val from: Long, val to: Long, val minutes: Int, val counts: Boolean = true)

/** Empty for those saved before it was known when they were. */
val SleepNight.napList get() = naps.split(',').mapNotNull { one ->
    one.split('-').mapNotNull { it.toLongOrNull() }.takeIf { it.size == 3 }?.let { (from, to, minutes) -> Nap(from, to, minutes.toInt()) }
}

/**
 * Makes nights out of what was recorded. Of each day, the longest sleep is the night if it is three
 * hours or more, or half that and it lasted into the morning. The rest are naps, and so is all of it
 * if there is no night: then the watch was off, and how you slept isn't known. Only one app counts
 * for a day: one of [preferred], or else the one that saw the most.
 */
fun nights(recorded: List<Slumber>, preferred: Set<String> = emptySet()): List<SleepNight> = recorded.groupBy { it.day }.mapNotNull { (day, all) ->
    val (source, pieces) = all.groupBy { it.source }.entries.maxWith(compareBy({ it.key in preferred }, { it.value.flatMap { one -> one.asleep }.length() }))
    val blocks = pieces.sortedBy { it.from }.fold(emptyList<List<Slumber>>()) { done, one ->
        val last = done.lastOrNull()
        if (last != null && one.from - last.maxOf { it.to } <= GAP) done.dropLast(1) + listOf(last + one) else done + listOf(listOf(one))
    }
    fun List<Slumber>.length() = flatMap { it.asleep }.length()
    val longest = blocks.maxBy { it.length() }
    val night = longest.takeIf { one -> one.length() >= NIGHT || one.length() >= SHORT_NIGHT && one.any { it.lastsIntoMorning } }
    val others = blocks.filter { it !== night && it.length() >= NAP }
    val naps = others.sumOf { it.length() }
    if (night == null && naps == 0L) return@mapNotNull null
    SleepNight(
        "$day", night?.first()?.from, night?.maxOf { it.to }, night?.let { (it.length() / 60).toInt() }, (naps / 60).toInt(),
        night?.mapNotNull { it.still }?.ifEmpty { null }?.let { (it.flatten().length() / 60).toInt() }, longest.last().offsetSec, source,
        others.flatMap { it.naps() }.joinToString(",") { "${it.from}-${it.to}-${it.minutes}" },
    )
}.sortedBy { it.day }

val SleepNight.date: LocalDate get() = LocalDate.parse(day)

/** Minutes after 6 PM the evening before, on the clock where you were. Goes on past midnight, so it can be averaged. */
internal fun SleepNight.clock(at: Long) = ((at + offsetSec - date.minusDays(1).atTime(18, 0).toEpochSecond(ZoneOffset.UTC)) / 60).toInt()
val SleepNight.bedClock get() = bedAt?.let(::clock)
val SleepNight.wakeClock get() = wokeAt?.let(::clock)

enum class SleepLevel { Fine, Mild, Short, Severe }

/** How you slept up to some day, next to what is [usual]. All in minutes. */
data class SleepState(
    /** Null if it isn't known. */
    val night: Int?,
    val nap: Int,
    val usual: Int,
    val debt: Int,
) {
    /** How far under usual, which naps make up for. */
    val under get() = night?.let { usual - it - nap } ?: 0
    private val ofNight = ((under - UNDER_FROM) / (UNDER_MOST - UNDER_FROM).toDouble()).coerceIn(0.0, 1.0)
    private val ofDebt = ((debt - DEBT_FROM) / (DEBT_MOST - DEBT_FROM).toDouble()).coerceIn(0.0, 1.0)

    /** From 0 to 1. */
    val severity = maxOf(ofNight, ofDebt)

    /** Whether the debt is what is worse, rather than last night. */
    val byDebt = ofDebt > ofNight
    val level = when {
        severity >= 1 -> SleepLevel.Severe
        severity >= SHORT - 1e-9 -> SleepLevel.Short
        severity > 0 -> SleepLevel.Mild
        else -> SleepLevel.Fine
    }
    val nightIsShort get() = under >= UNDER_FROM
    val debtIsHigh get() = debt >= DEBT_FROM + SHORT * (DEBT_MOST - DEBT_FROM)
}

/**
 * How much the times of going to bed should vary at most, as a standard deviation in minutes, and from where it is
 * a lot. From Huang et al. (JACC 2020), where those within 30 had the least heart disease and it went up with every half hour.
 */
const val STEADY_WITHIN = 30
private const val IRREGULAR_OVER = 60

/** When something usually is, as minutes after 6 PM, and how much that varies. */
data class Steady(val at: Int, val give: Int) {
    val isSteady get() = give <= STEADY_WITHIN
    val isIrregular get() = give > IRREGULAR_OVER
}

/** How much earlier to go to bed at most while there is debt, in minutes. More would make bedtimes irregular. */
private const val EARLIER_MOST = 30

/** When to go to bed, as minutes after 6 PM: any time from [from] to [to]. [earlier] is how much of that is for debt. */
data class Tonight(val from: Int, val to: Int, val earlier: Int, val bigDay: Boolean)

/** An average night of the 7 days up to [to], times as minutes after 6 PM. Null with too few nights, and so is [change], from the week before. */
data class SleepWeek(val from: LocalDate, val to: LocalDate, val minutes: Int?, val bed: Int?, val wake: Int?, val change: Int?)

/** What it takes to call it a trend, in minutes. */
private const val TREND_FROM = 20
private const val DEBT_TREND_FROM = 60

class SleepLog(all: List<SleepNight> = emptyList(), private val notNaps: List<NotNap> = emptyList()) {
    /** Their nap minutes are without what wasn't a nap. */
    val nights = all.map { night -> naps(night).let { naps -> if (naps.all { it.counts }) night else night.copy(napMinutes = naps.filter { it.counts }.sumOf { it.minutes }) } }.sortedBy { it.day }
    private val byDay = nights.associateBy { it.date }

    /** One doesn't count if most of it was said not to be a nap. When it was can still change a little when it is read again. */
    fun naps(night: SleepNight): List<Nap> = night.napList.map { nap ->
        nap.copy(counts = notNaps.none { 2 * (minOf(it.endedAt, nap.to) - maxOf(it.startedAt, nap.from)) > nap.to - nap.from })
    }

    operator fun get(day: LocalDate) = byDay[day]

    /** Those up to [day], without days that only had naps. */
    private fun before(day: LocalDate, days: Long) = (0 until days).mapNotNull { byDay[day.minusDays(it)] }.filter { it.minutes != null }

    /** How many more nights it takes to know the averages of [SLEEP_SHOWN] days. */
    fun untilAverage(day: LocalDate) = maxOf(0, AVERAGE_FROM - before(day, SLEEP_SHOWN.toLong()).size)

    /** The night in the middle of the last 30 days, to 5 minutes. */
    fun usual(day: LocalDate): Int {
        val known = before(day, LEARN_DAYS).map { it.minutes!! }.sorted()
        if (known.size < LEARN_FROM) return USUAL_SLEEP
        val middle = (known[(known.size - 1) / 2] + known[known.size / 2]) / 2.0
        return ((middle / 5).roundToInt() * 5).coerceIn(USUAL_WITHIN)
    }

    /** Null if there is nothing from the week before it. */
    fun on(day: LocalDate): SleepState? {
        if ((0 until DEBT_KNOWN).none { day.minusDays(it) in byDay }) return null
        val debt = (DEBT_DAYS - 1 downTo 0).fold(0.0) { before, ago ->
            val one = byDay[day.minusDays(ago)]
            // A night that isn't known was probably enough.
            val slept = (one?.minutes ?: ((ENOUGH.first + ENOUGH.last) / 2)) + (one?.napMinutes ?: 0)
            // Never paid back ahead of time.
            maxOf(0.0, before * FADE + maxOf(0, ENOUGH.first - slept) - maxOf(0, slept - ENOUGH.last))
        }.roundToInt()
        return SleepState(byDay[day]?.minutes, byDay[day]?.napMinutes ?: 0, usual(day), if (debt < NO_DEBT) 0 else debt)
    }

    /** Of the nights from [from] to [to], without naps. */
    fun average(from: LocalDate, to: LocalDate): Int? =
        nights.filter { it.date in from..to }.mapNotNull { it.minutes }.ifEmpty { null }?.average()?.roundToInt()

    private fun steady(day: LocalDate, days: Int, from: Int = if (days == SLEEP_ALL) ALL_FROM else AVERAGE_FROM, value: (SleepNight) -> Int?): Steady? {
        val all = before(day, days.toLong()).mapNotNull(value)
        if (all.size < from) return null
        val mean = all.average()
        return Steady(mean.roundToInt(), sqrt(all.sumOf { (it - mean) * (it - mean) } / (all.size - 1)).roundToInt())
    }
    fun usually(day: LocalDate, days: Int = SLEEP_SHOWN) = steady(day, days) { it.minutes }?.at
    fun bedtime(day: LocalDate, days: Int = SLEEP_SHOWN) = steady(day, days) { it.bedClock }
    fun waking(day: LocalDate, days: Int = SLEEP_SHOWN) = steady(day, days) { it.wakeClock }

    /** The four weeks up to [day], the last one first. */
    fun weeks(day: LocalDate): List<SleepWeek> = (0 until SLEEP_ALL step 7).map { ago ->
        val to = day.minusDays(ago.toLong())
        val minutes = usually(to)
        SleepWeek(to.minusDays(6), to, minutes, bedtime(to)?.at, waking(to)?.at, minutes?.let { now -> usually(to.minusDays(7))?.let { now - it } })
    }

    /**
     * Counted back from when you usually wake up, so that there is time for [ENOUGH] sleep and for being awake as long as
     * usual. After a [bigDay] it is only the early end: how much more sleep strain takes isn't known, so there is no
     * number for it. Null without [TONIGHT_FROM] nights in [TONIGHT_DAYS].
     */
    fun tonight(day: LocalDate, bigDay: Boolean): Tonight? {
        val wake = steady(day, TONIGHT_DAYS, TONIGHT_FROM) { it.wakeClock }?.at ?: return null
        val awake = before(day, TONIGHT_DAYS.toLong()).mapNotNull { one -> one.wakeClock?.let { it - one.bedClock!! - one.minutes!! } }.sorted().let { it[it.size / 2] }.coerceIn(0, 60)
        val earlier = minOf(EARLIER_MOST, on(day)?.debt ?: 0).toFives()
        fun leaving(sleep: Int) = (wake - awake - sleep).toFives() - earlier
        val from = leaving(ENOUGH.last)
        return Tonight(from, if (bigDay) from else leaving(ENOUGH.first), earlier, bigDay)
    }

    /**
     * How the last 7 nights differ from the 21 before them, if that is more than the usual ups and downs: at least
     * [TREND_FROM] minutes, and twice the standard error. It takes 5 nights of both.
     */
    fun trend(day: LocalDate, value: (SleepNight) -> Int?): Int? {
        val now = before(day, 7).mapNotNull(value)
        val then = before(day.minusDays(7), 21).mapNotNull(value)
        if (now.size < 5 || then.size < 5) return null
        fun error(all: List<Int>) = all.average().let { mean -> all.sumOf { (it - mean) * (it - mean) } / (all.size - 1) / all.size }
        val by = now.average() - then.average()
        return by.roundToInt().takeIf { abs(by) >= TREND_FROM && abs(by) >= 2 * sqrt(error(now) + error(then)) }
    }

    /** How much more debt there is than a week ago, if that is a lot. It takes 5 nights of both weeks. */
    fun debtTrend(day: LocalDate): Int? {
        if (listOf(day, day.minusDays(7)).any { before(it, 7).size < 5 }) return null
        return ((on(day)?.debt ?: return null) - (on(day.minusDays(7))?.debt ?: return null)).takeIf { abs(it) >= DEBT_TREND_FROM }
    }

    /** From the first known night in the last four weeks, with null for those that aren't. */
    fun course(day: LocalDate, value: (LocalDate) -> Int?): List<Pair<LocalDate, Int?>> =
        (SLEEP_ALL - 1L downTo 0).map { day.minusDays(it) }.dropWhile { byDay[it]?.minutes == null }.map { it to value(it) }

    private fun Int.toFives() = (this / 5.0).roundToInt() * 5

    override fun equals(other: Any?) = other is SleepLog && other.nights == nights && other.notNaps == notNaps
    override fun hashCode() = nights.hashCode()
}
