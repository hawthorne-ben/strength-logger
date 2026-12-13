package com.strengthlogger.app.data

import androidx.room.withTransaction
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

data class ActiveWorkout(val session: Session, val sets: List<SessionSet>)

class WorkoutRepository(
    private val db: AppDatabase,
    private val nowSec: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private val dao = db.dao()

    val templates: Flow<List<TemplateWithSets>> = dao.templates()
    val customExercises = dao.customExercises()

    val stats: Flow<Stats> = dao.finished().distinctUntilChanged().map { rows ->
        Stats(rows.map { (s, sets) -> PastSession(s, sets.filter { !it.removed }.sortedBy { it.position }) })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val active: Flow<ActiveWorkout?> = dao.activeSession().distinctUntilChanged().flatMapLatest { session ->
        if (session == null) flowOf(null)
        else dao.sets(session.id).map { ActiveWorkout(session, it) }
    }.distinctUntilChanged()

    suspend fun activeNow(): ActiveWorkout? =
        dao.activeSessionNow()?.let { ActiveWorkout(it, dao.setsNow(it.id)) }

    // ---- Templates and exercises ----

    suspend fun template(id: String) = dao.template(id)

    suspend fun saveTemplate(id: String, name: String, sets: List<SessionSet>) = db.withTransaction {
        dao.upsert(Template(id, name))
        dao.clearTemplateSets(id)
        dao.insertTemplateSets(sets.mapIndexed { i, s -> s.toTemplateSet(id, i) })
    }

    suspend fun deleteTemplate(id: String) = dao.deleteTemplate(id)

    suspend fun addCustomExercise(name: String, muscle: String) = dao.upsert(CustomExercise(name, muscle))

    // ---- Session ----

    /** Starts a workout, unless one is already in progress. */
    suspend fun start(templateId: String?): Unit = db.withTransaction {
        if (dao.activeSessionNow() != null) return@withTransaction
        val template = templateId?.let { dao.template(it) }
        val session = Session(
            name = template?.template?.name ?: "Workout", startedAt = nowSec(), templateId = template?.template?.id,
        )
        dao.insert(session)
        val groups = HashMap<String, String>()
        dao.insertSets(template?.sets.orEmpty().mapIndexed { i, s ->
            s.copy(
                id = newId(), sessionId = session.id, position = i,
                groupId = groups.getOrPut(s.groupId) { newId() },
            )
        })
    }

    /** Starts a set, which also ends the rest before it. Does nothing if it is already done. */
    suspend fun startSet(setId: String, at: Long = nowSec()): Unit = db.withTransaction {
        dao.clearOtherStarts(setId)
        dao.setStart(setId, at)
    }

    /** Takes back a start, so the rest before it carries on. */
    suspend fun cancelStart(setId: String) = dao.setStart(setId, null)

    /**
     * Changes a set still to do, in any workout, and the sets that follow it. Does
     * nothing once it is done, so a message sent twice can't undo a later correction.
     */
    suspend fun setNumbers(setId: String, weightLb: Double, reps: Int): Unit = db.withTransaction {
        val set = dao.setNow(setId)?.takeIf { !it.done } ?: return@withTransaction
        val before = if (set.removed) listOf(set) else dao.setsNow(set.sessionId)
        dao.updateSets(before.withNumbers(setId, weightLb, reps).filter { it !in before })
    }

    /**
     * Marks a set done, which starts the rest after it. [startedAt] fills in a start we
     * never heard about. [reps] is what was managed, so unlike a new plan, later sets don't follow it.
     */
    suspend fun complete(setId: String, at: Long = nowSec(), startedAt: Long? = null, reps: Int? = null) {
        dao.complete(setId, at, startedAt?.takeIf { it <= at }, reps)
    }

    suspend fun uncomplete(setId: String) = dao.uncomplete(setId)

    suspend fun finish(): Unit = db.withTransaction {
        dao.activeSessionNow()?.let { dao.update(it.copy(finishedAt = nowSec())) }
    }

    suspend fun discard(): Unit = db.withTransaction {
        dao.activeSessionNow()?.let { dao.deleteSession(it.id) }
    }

    suspend fun deleteSession(id: String) = dao.deleteSession(id)

    /** Applies [change] to the active workout's sets and saves only what differs. */
    suspend fun edit(change: (List<SessionSet>) -> List<SessionSet>): Unit = db.withTransaction {
        val session = dao.activeSessionNow() ?: return@withTransaction
        val before = dao.setsNow(session.id)
        val after = change(before).mapIndexed { i, s -> s.copy(sessionId = session.id, position = i) }
        val old = before.associateBy { it.id }
        val kept = after.mapTo(HashSet()) { it.id }
        dao.insertSets(after.filter { it.id !in old })
        dao.updateSets(
            after.filter { it.id in old && it != old[it.id] } +
                before.filter { it.id !in kept }.map { it.copy(removed = true) }
        )
    }
}
