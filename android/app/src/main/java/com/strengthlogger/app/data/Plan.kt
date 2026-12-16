package com.strengthlogger.app.data

import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Why a ride should be an easy one. */
enum class EasyBecause { Load, Legs, LastRide, LastRides }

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
) {
    val due get() = days != null && days >= goal.maxGapDays
}

sealed interface Proposal {
    data class Lift(val next: NextUp) : Proposal
    data class Sport(val up: SportUp) : Proposal
    /** Or an easy ride, if you ride. [heavy] if that is because of the last days, rather than because nothing is rested. */
    data class Rest(val ride: Boolean, val heavy: Boolean) : Proposal
}

data class TodayPlan(
    /** Null if there is nothing to go by. */
    val first: Proposal?,
    /** Only if it isn't a workout from a template: those are in [others]. */
    val second: Proposal?,
    /** The templates that aren't proposed first, the best one first. */
    val others: List<NextUp>,
    /** What has tired your legs, if something other than lifting did. */
    val strain: Activity?,
)

/** How far back rides say something about the next one. */
private const val HARD_DAYS = 2L
private const val RIDES = 3
private const val RIDES_DAYS = 14L

/**
 * What to do today. Lifting comes first, as in [nextUp], with another sport next to it. The sport comes
 * first once it has been as long as your goal allows, or if everything you lift is still tired.
 *
 * After a lot in the last three days there is an easy ride or a rest day instead of a sport.
 * [activities] are those from [withOwn].
 */
fun Stats.todayPlan(
    templates: List<TemplateWithSets>, exercises: List<Exercise>, goals: Map<String, Goal>, activities: List<Activity>, sports: Sports,
    today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault(),
): TodayPlan {
    val strains = activities.map { it to it.strainOn(today, zone) }.filter { it.second.isNotEmpty() }
    val strained = strains.flatMapTo(HashSet()) { it.second }
    val ranked = nextUp(templates, exercises, goals, today, zone, strained)
    val resting = justTrained(exercises, today, zone) + strained
    val heavy = load(activities, exercises, sports.ftp, today, zone).state == LoadState.Heavy

    val rides = activities.filter { it.kind == Kind.Ride && it.isTraining && it.date(zone) <= today }.sortedByDescending { it.startedAt }
    fun ago(one: Activity) = ChronoUnit.DAYS.between(one.date(zone), today)
    fun easyRide(): EasyBecause? {
        val last = rides.firstOrNull()?.takeIf { ago(it) <= HARD_DAYS }
        val efforts = rides.filter { ago(it) <= RIDES_DAYS }.mapNotNull { it.effort(sports.ftp) }.take(RIDES)
        return when {
            heavy -> EasyBecause.Load
            "Quads" in resting || "Glutes" in resting -> EasyBecause.Legs
            last?.effort(sports.ftp) == Effort.Hard -> EasyBecause.LastRide
            efforts.size == RIDES && Effort.Easy !in efforts -> EasyBecause.LastRides
            else -> null
        }
    }
    val candidates = sports.goals.values.mapNotNull { goal ->
        val sport = goal.sport
        val last = (activities.filter { it.kind == sport && it.isTraining }.map { it.date(zone) } + if (sport == Kind.Climb) sessions.filter { it.isClimbing }.map { it.session.day(zone) } else emptyList())
            .filter { it <= today }.maxOrNull()
        val rested = when (sport) {
            Kind.Ride -> true  // there are easy ones
            Kind.Climb -> !heavy && CLIMBING_MUSCLES.none { it in resting }
            else -> !heavy && "Quads" !in resting && "Calves" !in resting
        }
        val up = SportUp(
            goal, last?.let { ChronoUnit.DAYS.between(it, today) }, amountOf(sport, sessions, activities, today.minusDays(6), today, zone),
            if (sport == Kind.Ride) easyRide() else null, if (sport == Kind.Climb) ranked.filter { it.template.isClimbing }.minByOrNull { it.lastUsed ?: 0 } else null,
        )
        up.takeIf { last != today && rested && (it.due || it.done < goal.amount) }
    }.sortedWith(compareBy({ !it.due }, { -(it.days ?: 0) / it.goal.maxGapDays.toDouble() }))

    val sport = candidates.firstOrNull()
    val lift = ranked.firstOrNull()?.takeIf { !it.tired && !it.template.isClimbing }
    val rest = Proposal.Rest(Kind.Ride in sports.goals && rides.firstOrNull()?.date(zone) != today, heavy)
    val (first, second) = when {
        sport?.due == true -> Proposal.Sport(sport) to null
        lift != null -> Proposal.Lift(lift) to if (heavy) rest else sport?.let { Proposal.Sport(it) }
        sport != null && !heavy -> Proposal.Sport(sport) to null
        heavy || sports.goals.isNotEmpty() && ranked.isNotEmpty() -> rest to null
        else -> ranked.firstOrNull()?.let { Proposal.Lift(it) } to null
    }
    val used = listOfNotNull(first, second).map { (it as? Proposal.Lift)?.next ?: (it as? Proposal.Sport)?.up?.template }
    return TodayPlan(first, second, ranked.filter { it !in used }, strains.maxByOrNull { it.first.startedAt }?.first)
}
