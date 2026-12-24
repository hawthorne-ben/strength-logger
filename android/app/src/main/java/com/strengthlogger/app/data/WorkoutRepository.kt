package com.strengthlogger.app.data

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

data class ActiveWorkout(
    val session: Session,
    val sets: List<SessionSet>,
    /** Every set done of the same exercises in finished workouts. */
    val history: List<SessionSet> = emptyList(),
    val usualWarmupSec: Int? = null,
    val bodyLb: Double? = null,
)

/** Starts yoga, for [WorkoutRepository.start], in place of a template. */
const val YOGA = "yoga"

private const val UNNAMED = "Workout"

class WorkoutRepository(
    private val db: AppDatabase,
    /** Whether workouts should go to Strava once they are finished. */
    private val toStrava: () -> Boolean = { false },
    private val nowSec: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private val dao = db.dao()

    val templates: Flow<List<TemplateWithSets>> = dao.templates()
    val customExercises = dao.customExercises()

    /** The shares you changed, by exercise. */
    val ownShares: Flow<Map<String, Map<String, Double>>> = dao.ownShares().distinctUntilChanged().map { rows -> rows.associate { it.exercise to it.map() } }

    /** Whether reps are for each side, where you changed that, by exercise. */
    val ownSides: Flow<Map<String, Boolean>> = dao.ownSides().distinctUntilChanged().map { rows -> rows.associate { it.exercise to it.eachSide } }

    val goals: Flow<Map<String, Goal>> = dao.goals().distinctUntilChanged().map { rows -> rows.associate { it.muscle to it.goal } }

    val stats: Flow<Stats> = combine(dao.finished().distinctUntilChanged(), dao.bodyweights().distinctUntilChanged(), dao.ownMost().distinctUntilChanged()) { rows, weights, most ->
        val body = BodyweightLog(weights)
        Stats(rows.map { it.past(body) }, body, most.associate { it.exercise to it.weightLb })
    }

    private fun SessionWithSets.past(body: BodyweightLog = BodyweightLog()) =
        PastSession(session, sets.filter { !it.removed }.sortedBy { it.position }, body.at(session.startedAt))

    @OptIn(ExperimentalCoroutinesApi::class)
    val active: Flow<ActiveWorkout?> = dao.activeSession().distinctUntilChanged().flatMapLatest { session ->
        if (session == null) flowOf(null)
        else dao.sets(session.id).map { withHistory(session, it) }
    }.distinctUntilChanged()

    suspend fun activeNow(): ActiveWorkout? =
        dao.activeSessionNow()?.let { withHistory(it, dao.setsNow(it.id)) }

    private suspend fun withHistory(session: Session, sets: List<SessionSet>) =
        ActiveWorkout(
            session, sets, dao.pastSets(sets.mapTo(HashSet()) { it.exercise }),
            usualWarmupSec = dao.recent(10).map { it.past() }.usualWarmupSec(),
            bodyLb = BodyweightLog(dao.bodyweightsNow()).at(session.startedAt),
        )

    // ---- Templates and exercises ----

    suspend fun template(id: String) = dao.template(id)
    suspend fun templatesNow() = dao.allTemplates()

    suspend fun saveTemplate(id: String, name: String, sets: List<SessionSet>) = db.withTransaction {
        dao.upsert(Template(id, name))
        dao.clearTemplateSets(id)
        dao.insertTemplateSets(sets.withSides().mapIndexed { i, s -> s.toTemplateSet(id, i) })
    }

    /** Changes one planned set. */
    suspend fun setTemplateNumbers(setId: String, weightLb: Double, reps: Int) = dao.setTemplateNumbers(setId, weightLb, reps)

    suspend fun deleteTemplate(id: String) = dao.deleteTemplate(id)

    suspend fun addMissingExercise(exercise: CustomExercise) { dao.insertNew(exercise) }

    suspend fun addCustomExercise(exercise: CustomExercise) = dao.upsert(exercise)

    /** Null to go back to what the app says. */
    suspend fun setShares(exercise: String, shares: Map<String, Double>?) =
        if (shares == null) dao.clearShares(exercise) else dao.upsert(OwnShares(exercise, shares))

    /** Changes what the reps mean, also of sets already logged. The numbers stay as they are. */
    suspend fun setEachSide(exercise: String, eachSide: Boolean): Unit = db.withTransaction {
        dao.upsert(OwnSide(exercise, eachSide))
        dao.setSessionSides(exercise, eachSide)
        dao.setTemplateSides(exercise, eachSide)
    }

    /** Null if it goes heavier after all. */
    suspend fun setMost(exercise: String, weightLb: Double?) = if (weightLb == null) dao.clearMost(exercise) else dao.upsert(OwnMost(exercise, weightLb))

    private suspend fun List<SessionSet>.withSides(): List<SessionSet> {
        val own = dao.ownSidesNow().associate { it.exercise to it.eachSide }
        return map { it.copy(eachSide = own[it.exercise] ?: (it.exercise in ExerciseLibrary.oneSided)) }
    }

    // ---- Body weight and goals ----

    suspend fun saveBodyweight(weight: Bodyweight) = dao.upsert(weight)
    suspend fun deleteBodyweight(day: String) = dao.deleteBodyweight(day)

    /** Null for no goal. */
    suspend fun setGoal(muscle: String, goal: Goal?) =
        if (goal == null) dao.clearGoal(muscle) else dao.upsert(MuscleGoal(muscle, goal))

    // ---- Other sports ----

    val sports: Flow<Sports> = combine(dao.sportGoals(), dao.cardio(), dao.ownCommutes(), dao.settings()) { goals, cardio, commutes, settings ->
        Sports(goals.associateBy { it.sport }, cardio, commutes.associate { it.activityId to it.commute }, settings.find { it.name == FTP }?.number)
    }.distinctUntilChanged()

    /** Null for no goal. */
    suspend fun setSportGoal(sport: Kind, goal: SportGoal?) = if (goal == null) dao.clearSportGoal(sport) else dao.upsert(goal)

    suspend fun setCommute(activityId: Long, commute: Boolean) = dao.upsert(OwnCommute(activityId, commute))
    suspend fun setFtp(watts: Int?) = if (watts == null) dao.clearSetting(FTP) else dao.upsert(Setting(FTP, watts))

    suspend fun addCardio(cardio: Cardio) = dao.insert(cardio)
    suspend fun saveCardio(cardio: Cardio) = dao.update(cardio)
    suspend fun deleteCardio(id: String) = dao.deleteCardio(id)
    suspend fun waitingCardio() = dao.waitingCardio()

    // ---- Sleep ----

    val sleep: Flow<SleepLog> = combine(dao.nights(), dao.notNaps(), ::SleepLog).distinctUntilChanged()

    /** What is read again replaces what there was. */
    suspend fun saveNights(nights: List<SleepNight>) = dao.upsertNights(nights)

    /** Whether [nap] was one. Kept apart from the nights, which are read again. */
    suspend fun setNap(nap: Nap, was: Boolean) = if (was) dao.clearNotNaps(nap.from, nap.to) else dao.upsert(NotNap(nap.from, nap.to))

    // ---- Session ----

    /** Starts a workout, unless one is already in progress. Yoga needs no warm-up, so if that comes first it is under way at once. */
    suspend fun start(templateId: String?): Unit = db.withTransaction {
        if (dao.activeSessionNow() != null) return@withTransaction
        val template = templateId?.takeIf { it != YOGA }?.let { dao.template(it) }
        val plan = if (templateId == YOGA) newExercise(Yoga.NAME, dao.pastSets(setOf(Yoga.NAME)).sortedBy { it.completedAt }) else template?.sets.orEmpty()
        begin(Session(
            name = template?.template?.name ?: if (templateId == YOGA) Yoga.NAME else UNNAMED, startedAt = nowSec(), templateId = template?.template?.id,
        ), plan)
    }

    /** Starts a workout with these sets, which are in no template. */
    suspend fun startWith(name: String, sets: List<SessionSet>): Unit = db.withTransaction {
        if (dao.activeSessionNow() == null) begin(Session(name = name.trim().ifEmpty { UNNAMED }, startedAt = nowSec()), sets)
    }

    private suspend fun begin(session: Session, plan: List<SessionSet>) {
        dao.insert(session)
        val groups = HashMap<String, String>()
        dao.insertSets(plan.withSides().mapIndexed { i, s ->
            s.copy(
                id = newId(), sessionId = session.id, position = i,
                groupId = groups.getOrPut(s.groupId) { newId() }, startedAt = session.startedAt.takeIf { i == 0 && s.isYoga },
            )
        })
    }

    /**
     * Starts a set, which also ends the rest before it. Does nothing if it is already done or was
     * removed, as a late message from the watch would otherwise stop the set under way.
     */
    suspend fun startSet(setId: String, at: Long = nowSec()): Unit = db.withTransaction {
        if (dao.setNow(setId)?.takeIf { !it.done && !it.removed } == null) return@withTransaction
        dao.clearOtherStarts(setId)
        dao.setStart(setId, at)
    }

    /** Takes back a start, so the rest before it carries on. */
    suspend fun cancelStart(setId: String) = dao.setStart(setId, null)

    /**
     * Changes a set still to do, in any workout. For a climb, [reps] is the rank of its grade. Does nothing once it is done, so a
     * message sent twice can't undo a later correction.
     */
    suspend fun setNumbers(setId: String, weightLb: Double, reps: Int): Unit = db.withTransaction {
        val set = dao.setNow(setId)?.takeIf { !it.done } ?: return@withTransaction
        dao.updateSets(listOf(if (set.isClimb) set.copy(grade = Climbing.scale(set.exercise).grade(reps)) else set.copy(weightLb = weightLb, reps = reps)))
    }

    /**
     * Marks a set done, which starts the rest after it. [startedAt] fills in a start we
     * never heard about. [reps] is what was managed, if it was corrected. For a climb that is the
     * rank of its grade, and [repsLeft] one of [Climbing.answers]. Of yoga it is one of [Yoga.answers], and the minutes are from the clock.
     */
    suspend fun complete(setId: String, at: Long = nowSec(), startedAt: Long? = null, reps: Int? = null, repsLeft: Int? = null): Unit = db.withTransaction {
        val set = dao.setNow(setId) ?: return@withTransaction
        val start = startedAt?.takeIf { it <= at }
        if (set.isYoga) {
            if (set.done) return@withTransaction
            val began = start ?: set.startedAt
            dao.updateSets(listOf(set.copy(
                startedAt = began, completedAt = at, removed = false, reps = set.practiced(began, at),
                effort = repsLeft?.let { Yoga.answers.getOrNull(it) } ?: set.effort ?: Yoga.usual,
            )))
        } else if (!set.isClimb) {
            dao.complete(setId, at, start, reps, repsLeft?.coerceIn(0, MORE_REPS_LEFT))
        } else if (!set.done) {
            val answer = repsLeft?.let { Climbing.answers.getOrNull(it) } ?: ((set.climbEffort ?: set.guessEffort((dao.setsNow(set.sessionId) + dao.pastSets(setOf(set.exercise))).limit(set.exercise, at))) to set.climbProgressPct)
            val done = set.copy(
                startedAt = start ?: set.startedAt, completedAt = at, removed = false, climbEffort = answer.first, climbProgressPct = answer.second,
                grade = reps?.let { Climbing.scale(set.exercise).grade(it) } ?: set.grade,
            )
            dao.updateSets(listOf(done))
            addClimbAfter(done)
        }
    }

    /** There is always another climb, until you say there isn't. */
    private suspend fun addClimbAfter(done: SessionSet) {
        val sets = dao.setsNow(done.sessionId)
        if (sets.any { it.groupId == done.groupId && !it.done }) return
        val id = Climbing.nextId(done.id)
        val old = dao.setNow(id)
        val next = done.copy(id = if (old?.done == true) newId() else id, startedAt = null, completedAt = null, climbEffort = null, climbProgressPct = null)
        val after = sets.toMutableList().apply { add(indexOfLast { it.groupId == done.groupId } + 1, next) }.mapIndexed { i, set -> set.copy(position = i) }
        if (old == null || old.done) dao.insertSets(after.filter { it.id == next.id }) else dao.updateSets(after.filter { it.id == next.id })
        dao.updateSets(after.filter { it.id != next.id })
    }

    suspend fun uncomplete(setId: String): Unit = db.withTransaction {
        dao.uncomplete(setId)
        val set = dao.setNow(setId)?.takeIf { it.isClimb } ?: return@withTransaction
        // This is the one to do next again, rather than the one that was added after it.
        dao.setNow(Climbing.nextId(set.id))?.takeIf { !it.done && it.startedAt == null && it.groupId == set.groupId }?.let { dao.updateSets(listOf(it.copy(removed = true))) }
    }

    suspend fun finish(): Unit = db.withTransaction {
        dao.activeSessionNow()?.let { finish(it, nowSec()) }
    }

    /**
     * Finishes the workout that was started at [startedAt], as the watch asks. Does nothing if it
     * is another one by now, or if there are sets to do again.
     */
    suspend fun finishFromWatch(startedAt: Long, at: Long): Unit = db.withTransaction {
        val session = dao.activeSessionNow()?.takeIf { it.startedAt == startedAt } ?: return@withTransaction
        val sets = dao.setsNow(session.id)
        if (sets.isEmpty() || sets.any { !it.done }) return@withTransaction
        finish(session, maxOf(minOf(at, nowSec()), sets.maxOf { it.completedAt!! }))
    }

    private suspend fun finish(session: Session, at: Long) {
        val done = dao.setsNow(session.id).filter { it.done }
        // Only climbs or yoga, without a template to name it after.
        val name = if (session.name == UNNAMED && done.isNotEmpty() && done.none { it.isLift }) done.map { it.exercise }.distinct().joinToString(" and ") else session.name
        dao.update(session.copy(name = name, finishedAt = at))
        if (toStrava() && done.isNotEmpty()) dao.upsert(StravaUpload(session.id))
    }

    suspend fun discard(): Unit = db.withTransaction {
        dao.activeSessionNow()?.let { dao.deleteSession(it.id) }
    }

    suspend fun deleteSession(id: String) = dao.deleteSession(id)

    suspend fun setCondition(id: String, condition: Condition?) = dao.setCondition(id, condition)

    /** Applies [change] to the active workout's sets and saves only what differs. */
    suspend fun edit(change: (List<SessionSet>) -> List<SessionSet>): Unit = db.withTransaction {
        val session = dao.activeSessionNow() ?: return@withTransaction
        val before = dao.setsNow(session.id)
        val after = change(before).withSides().mapIndexed { i, s -> s.copy(sessionId = session.id, position = i) }
        val old = before.associateBy { it.id }
        val kept = after.mapTo(HashSet()) { it.id }
        dao.insertSets(after.filter { it.id !in old })
        dao.updateSets(
            after.filter { it.id in old && it != old[it.id] } +
                before.filter { it.id !in kept }.map { it.copy(removed = true) }
        )
    }

    // ---- Strava ----

    val uploads: Flow<List<StravaUpload>> = dao.uploads().distinctUntilChanged()

    suspend fun past(sessionId: String): PastSession? = dao.finishedNow(sessionId)?.past()
    suspend fun upload(sessionId: String) = dao.upload(sessionId)
    suspend fun waitingUploads() = dao.waitingUploads()
    suspend fun clearWaitingUploads() {
        dao.clearWaitingUploads()
        dao.clearWaitingCardio()
    }
    suspend fun saveUpload(upload: StravaUpload) = dao.update(upload)

    /** Carries on from where it failed, if it did. Does nothing if it is on its way or has arrived. */
    suspend fun queueUpload(sessionId: String): Unit = db.withTransaction {
        val old = dao.upload(sessionId)
        if (old == null) dao.upsert(StravaUpload(sessionId))
        else if (old.error != null) dao.update(old.copy(finished = false, error = null))
    }

    // ---- Backup ----

    /** Writes a complete copy of the database, whatever else is going on. */
    suspend fun copyTo(file: File) = withContext(Dispatchers.IO) {
        file.delete()
        db.openHelper.writableDatabase.execSQL("VACUUM INTO ?", arrayOf(file.path))
    }

    /**
     * Adds whatever is in [backup] and not on the phone. Nothing on the phone is changed or
     * removed, except templates that are [replaceable].
     */
    suspend fun restore(context: Context, backup: ByteArray, replaceable: (TemplateWithSets) -> Boolean = { false }) = withContext(Dispatchers.IO) {
        require(backup.decodeToString(0, minOf(15, backup.size)) == "SQLite format 3") { "that isn't a backup" }
        val name = "restore.db"
        context.deleteDatabase(name)
        context.getDatabasePath(name).apply { parentFile!!.mkdirs() }.writeBytes(backup)
        val from = AppDatabase.builder(context, name).build()  // which also brings an older backup up to date
        try {
            val old = from.dao()
            val templates = old.allTemplates()
            val sessions = old.allFinished()
            val exercises = old.allCustomExercises()
            val uploads = old.allFinishedUploads()
            val weights = old.bodyweightsNow()
            val goals = old.allGoals()
            val shares = old.allShares()
            val sides = old.ownSidesNow()
            val most = old.ownMostNow()
            val sportGoals = old.allSportGoals()
            val cardio = old.allCardio()
            val commutes = old.allCommutes()
            val settings = old.allSettings()
            val nights = old.allNights()
            val notNaps = old.allNotNaps()
            db.withTransaction {
                templates.forEach {
                    dao.template(it.template.id)?.takeIf(replaceable)?.let { mine -> dao.deleteTemplate(mine.template.id) }
                    if (dao.insertNew(it.template) >= 0) dao.insertTemplateSets(it.rows)
                }
                sessions.forEach { if (dao.insertNew(it.session) >= 0) dao.insertSets(it.sets) }
                exercises.forEach { dao.insertNew(it) }
                uploads.forEach { dao.insertNew(it) }
                weights.forEach { dao.insertNew(it) }
                goals.forEach { dao.insertNew(it) }
                shares.forEach { dao.insertNew(it) }
                sides.forEach { dao.insertNew(it) }
                most.forEach { dao.insertNew(it) }
                sportGoals.forEach { dao.insertNew(it) }
                // It may have been sent since the backup was made.
                cardio.forEach { dao.insertNew(it.copy(toStrava = false)) }
                commutes.forEach { dao.insertNew(it) }
                settings.forEach { dao.insertNew(it) }
                dao.insertNewNights(nights)
                notNaps.forEach { dao.insertNew(it) }
                // What was just added goes by the settings on the phone.
                dao.ownSidesNow().forEach { setEachSide(it.exercise, it.eachSide) }
            }
        } finally {
            from.close()
            context.deleteDatabase(name)
        }
    }
}
