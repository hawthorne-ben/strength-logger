package com.strengthlogger.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What is usual until there are [LEARN_FROM] nights in [LEARN_DAYS] days to go by, in minutes. */
const val USUAL_SLEEP = 460
const val LEARN_FROM = 14
private const val LEARN_DAYS = 30L

/** However little you sleep, that isn't what is usual, or weeks of it would hide the debt. */
private const val LEAST_USUAL = 435

/** Last night matters from so many minutes under usual, and is as bad as it gets at the second. */
private const val UNDER_FROM = 70
private const val UNDER_MOST = 160

/** The same for the debt of the last [DEBT_DAYS] days. */
private const val DEBT_FROM = 120
private const val DEBT_MOST = 300
private const val DEBT_DAYS = 7L

/** The severity from which it is [SleepLevel.Short]. */
private const val SHORT = 1 / 3.0

/** Nights to show, and how many of them it takes to say how steady they are. */
const val SLEEP_SHOWN = 14
const val STEADY_FROM = 7

/** Pieces of sleep no further apart than this are one, in seconds. */
private const val GAP = 3600L
private const val NIGHT = 180 * 60L
private const val SHORT_NIGHT = 90 * 60L
private const val NAP = 20 * 60L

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
    val naps = blocks.filter { it !== night }.map { it.length() }.filter { it >= NAP }.sum()
    if (night == null && naps == 0L) return@mapNotNull null
    SleepNight(
        "$day", night?.first()?.from, night?.maxOf { it.to }, night?.let { (it.length() / 60).toInt() }, (naps / 60).toInt(),
        night?.mapNotNull { it.still }?.ifEmpty { null }?.let { (it.flatten().length() / 60).toInt() }, longest.last().offsetSec, source,
    )
}.sortedBy { it.day }

val SleepNight.date: LocalDate get() = LocalDate.parse(day)

/** Minutes after 6 PM the evening before, on the clock where you were. Goes on past midnight, so it can be averaged. */
private fun SleepNight.clock(at: Long) = ((at + offsetSec - date.minusDays(1).atTime(18, 0).toEpochSecond(ZoneOffset.UTC)) / 60).toInt()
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

/** When something usually is, as minutes after 6 PM, and how much that varies. */
data class Steady(val at: Int, val give: Int)

class SleepLog(all: List<SleepNight> = emptyList()) {
    val nights = all.sortedBy { it.day }
    private val byDay = all.associateBy { it.date }

    operator fun get(day: LocalDate) = byDay[day]

    /** Those up to [day], without days that only had naps. */
    private fun before(day: LocalDate, days: Long) = (0 until days).mapNotNull { byDay[day.minusDays(it)] }.filter { it.minutes != null }

    fun learned(day: LocalDate) = before(day, LEARN_DAYS).size >= LEARN_FROM

    /** The night in the middle of the last 30 days, to 5 minutes. */
    fun usual(day: LocalDate): Int {
        val known = before(day, LEARN_DAYS).map { it.minutes!! }.sorted()
        if (known.size < LEARN_FROM) return USUAL_SLEEP
        val middle = (known[(known.size - 1) / 2] + known[known.size / 2]) / 2.0
        return maxOf(LEAST_USUAL, (middle / 5).roundToInt() * 5)
    }

    /** Null if there is nothing from the week before it. */
    fun on(day: LocalDate): SleepState? {
        val week = (DEBT_DAYS - 1 downTo 0).mapNotNull { byDay[day.minusDays(it)] }.ifEmpty { return null }
        val usual = usual(day)
        // A long night pays back what was short before it, but not what is short after it.
        val debt = week.fold(0) { debt, one -> maxOf(0, debt + (one.minutes?.let { usual - it } ?: 0) - one.napMinutes) }
        return SleepState(byDay[day]?.minutes, byDay[day]?.napMinutes ?: 0, usual, debt)
    }

    /** Of the nights from [from] to [to], without naps. */
    fun average(from: LocalDate, to: LocalDate): Int? =
        nights.filter { it.date in from..to }.mapNotNull { it.minutes }.ifEmpty { null }?.average()?.roundToInt()

    private fun steady(day: LocalDate, clock: (SleepNight) -> Int?): Steady? {
        val all = before(day, SLEEP_SHOWN.toLong()).mapNotNull(clock)
        if (all.size < STEADY_FROM) return null
        val mean = all.average()
        return Steady(mean.roundToInt(), sqrt(all.sumOf { (it - mean) * (it - mean) } / (all.size - 1)).roundToInt())
    }
    fun bedtime(day: LocalDate) = steady(day) { it.bedClock }
    fun waking(day: LocalDate) = steady(day) { it.wakeClock }

    override fun equals(other: Any?) = other is SleepLog && other.nights == nights
    override fun hashCode() = nights.hashCode()
}
