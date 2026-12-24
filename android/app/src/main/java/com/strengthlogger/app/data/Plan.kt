package com.strengthlogger.app.data

import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Why a ride should be an easy one. */
enum class EasyBecause { Load, Sleep, Legs, LastRide, BigRide, LastRides }

/** A sport with a goal, as a candidate for today. */
data class SportUp(
    val goal: SportGoal,
    /** Since the last time. Null if it isn't known to have been done. */
    val days: Long?,
    /** In the last 7 days: hours or times. */
    val done: Double,
    val easy: EasyBecause? = null,
    /** To start it with, for climbing. */
    val template: NextUp? = null,
    /** As [days], or since your first workout if it has never been done. */
    val waited: Long? = days,
) {
    val due get() = waited != null && waited >= goal.maxGapDays
}

sealed interface Proposal {
    data class Lift(val next: NextUp) : Proposal
    data class Sport(val up: SportUp) : Proposal
    /** Or something easy: a ride if you [ride], and [yoga] unless you've done that today. */
    data class Rest(val ride: Boolean, val why: RestBecause, val yoga: Boolean = true) : Proposal
}

/** Why to take it easy. With [Tired], nothing you train is rested. */
enum class RestBecause { Load, Sleep, Tired }

data class TodayPlan(
    /** Null if there is nothing to go by. */
    val first: Proposal?,
    /** Only if it isn't a workout from a template: those are in [others]. */
    val second: Proposal?,
    /** The templates that aren't proposed first, the best one first. */
    val others: List<NextUp>,
    /** What has tired your legs, if something other than lifting did. */
    val strain: Activity?,
    /** How you slept, if that was short enough to go by it. */
    val sleep: SleepState? = null,
    /** When lifting last tired your legs, if they still are. */
    val legDay: LocalDate? = null,
    /** What the last days came to, if that was a lot. */
    val heavy: Load? = null,
)

/** How far back rides say something about the next one. */
private const val HARD_DAYS = 2L
private const val RIDES = 3

/** What a ride needs rested to be more than an easy one. */
private val LIFTED_LEGS = setOf("Quads", "Glutes")
private const val RIDES_DAYS = 14L

/** The muscles that these have tired. */
fun List<Activity>.strainedOn(today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Set<String> = flatMapTo(HashSet()) { it.strainOn(today, zone) }

/**
 * What to do today. Lifting comes first, as in [nextUp], with another sport next to it. The sport comes
 * first once it has been as long as your goal allows, or if everything you lift is still tired. Not if it would only
 * be an easy ride because of your legs, though, while there is something to lift with the rest of you.
 * One you have never done counts from your first workout, and comes after others that are due. From the day before climbing is due, workouts that
 * would tire what it needs come after the others.
 *
 * After a lot in the last three days there is something easy or a rest day instead of a sport. Short sleep makes
 * rides easy, and leaves out other sports until they are due. After very little there is only something easy.
 * [activities] are those from [withOwn].
 */
fun Stats.todayPlan(
    templates: List<TemplateWithSets>, exercises: List<Exercise>, goals: Map<String, Goal>, activities: List<Activity>, sports: Sports,
    today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault(),
    sleep: SleepLog = SleepLog(),
): TodayPlan {
    val slept = sleep.on(today)
    val short = slept != null && slept.level >= SleepLevel.Short
    val strains = activities.map { it to it.strainOn(today, zone) }.filter { it.second.isNotEmpty() }
    val strained = activities.strainedOn(today, zone)
    fun last(sport: Kind) = (activities.filter { it.kind == sport && it.isTraining }.map { it.date(zone) } + sessions.filter { it.had(sport) }.map { it.session.day(zone) })
        .filter { it <= today }.maxOrNull()
    val began = sessions.map { it.session.day(zone) }.filter { it <= today }.minOrNull()
    // Without anything from Strava there is no telling if you did the others.
    fun waited(sport: Kind) = (last(sport) ?: began.takeIf { sport.byTimes || activities.isNotEmpty() })?.let { ChronoUnit.DAYS.between(it, today) }
    val climbSoon = sports.goals[Kind.Climb]?.let { goal -> waited(Kind.Climb)?.let { it >= goal.maxGapDays - 1 } } == true
    val ranked = nextUp(templates, exercises, goals, today, zone, strained, slept?.severity ?: 0.0, if (climbSoon) CLIMBING_MUSCLES else emptySet())
    val resting = justTrained(exercises, today, zone) + strained
    val load = load(activities, exercises, sports.ftp, today, zone)
    val heavy = load.state == LoadState.High

    val rides = activities.filter { it.kind == Kind.Ride && it.isTraining && it.date(zone) <= today }.sortedByDescending { it.startedAt }
    fun ago(one: Activity) = ChronoUnit.DAYS.between(one.date(zone), today)
    fun easyRide(): EasyBecause? {
        val last = rides.firstOrNull()?.takeIf { ago(it) <= HARD_DAYS }
        val efforts = rides.filter { ago(it) <= RIDES_DAYS }.mapNotNull { it.effort(sports.ftp) }.take(RIDES)
        return when {
            heavy -> EasyBecause.Load
            short -> EasyBecause.Sleep
            LIFTED_LEGS.any { it in resting } -> EasyBecause.Legs
            last?.effort(sports.ftp) == Effort.Hard -> if (last.knowsEffort(sports.ftp)) EasyBecause.LastRide else EasyBecause.BigRide
            efforts.size == RIDES && Effort.Easy !in efforts -> EasyBecause.LastRides
            else -> null
        }
    }
    val candidates = sports.goals.values.mapNotNull { goal ->
        val sport = goal.sport
        val last = last(sport)
        val rested = when (sport) {
            Kind.Ride, Kind.Yoga -> true  // there are easy ones
            Kind.Climb -> !heavy && CLIMBING_MUSCLES.none { it in resting }
            else -> !heavy && "Quads" !in resting && "Calves" !in resting
        }
        val up = SportUp(
            goal, last?.let { ChronoUnit.DAYS.between(it, today) }, amountOf(sport, sessions, activities, today.minusDays(6), today, zone),
            if (sport == Kind.Ride) easyRide() else null, when (sport) {
                Kind.Climb -> ranked.filter { it.template.isClimbing }.minByOrNull { it.lastUsed ?: 0 }
                Kind.Yoga -> ranked.filter { it.template.isYoga }.minByOrNull { it.lastUsed ?: 0 }
                else -> null
            }, waited(sport),
        )
        up.takeIf { last != today && rested && (it.due || it.done < goal.amount && (!short || it.easy != null || sport == Kind.Yoga)) }
    }.sortedWith(compareBy({ !it.due }, { short && it.goal.sport != Kind.Yoga }, { -(it.days ?: 0) / it.goal.maxGapDays.toDouble() }))

    val sport = candidates.firstOrNull()
    val lift = ranked.firstOrNull()?.takeIf { !it.tired && it.template.isLifting }
    val rest = Proposal.Rest(
        Kind.Ride in sports.goals && rides.firstOrNull()?.date(zone) != today,
        if (slept?.level == SleepLevel.Severe) RestBecause.Sleep else if (heavy) RestBecause.Load else if (short) RestBecause.Sleep else RestBecause.Tired,
        yoga = sessions.none { it.isYoga && it.session.day(zone) == today } && activities.none { it.kind == Kind.Yoga && it.date(zone) == today },
    )
    val (first, second) = when {
        slept?.level == SleepLevel.Severe -> rest to null
        sport?.due == true && !(sport.easy == EasyBecause.Legs && lift != null && lift.need > 0) -> Proposal.Sport(sport) to null
        lift != null -> Proposal.Lift(lift) to if (heavy) rest else sport?.let { Proposal.Sport(it) } ?: rest.takeIf { short }
        sport != null && !heavy -> Proposal.Sport(sport) to null
        heavy || sports.goals.isNotEmpty() && ranked.isNotEmpty() -> rest to null
        else -> ranked.firstOrNull()?.let { Proposal.Lift(it) } to null
    }
    val used = listOfNotNull(first, second).map { (it as? Proposal.Lift)?.next ?: (it as? Proposal.Sport)?.up?.template }
    val legDay = listOf(today, today.minusDays(1)).find { day ->
        sessions.filter { it.session.day(zone) == day }.credits(exercises).let { did -> LIFTED_LEGS.any { did[it].total().hard > 0 } }
    }?.takeIf { LIFTED_LEGS.any { it in justTrained(exercises, today, zone) } }
    return TodayPlan(first, second, ranked.filter { it !in used }, strains.maxByOrNull { it.first.startedAt }?.first, slept?.takeIf { short }, legDay, load.takeIf { heavy })
}
