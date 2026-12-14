package com.strengthlogger.app.data

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

data class ActiveWorkout(val session: Session, val sets: List<SessionSet>)

class WorkoutRepository(
    private val db: AppDatabase,
    /** Whether workouts should go to Strava once they are finished. */
    private val toStrava: () -> Boolean = { false },
    private val nowSec: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private val dao = db.dao()

    val templates: Flow<List<TemplateWithSets>> = dao.templates()
    val customExercises = dao.customExercises()

    val stats: Flow<Stats> = dao.finished().distinctUntilChanged().map { rows -> Stats(rows.map { it.past() }) }

    private fun SessionWithSets.past() = PastSession(session, sets.filter { !it.removed }.sortedBy { it.position })

    @OptIn(ExperimentalCoroutinesApi::class)
    val active: Flow<ActiveWorkout?> = dao.activeSession().distinctUntilChanged().flatMapLatest { session ->
        if (session == null) flowOf(null)
        else dao.sets(session.id).map { ActiveWorkout(session, it) }
    }.distinctUntilChanged()

    suspend fun activeNow(): ActiveWorkout? =
        dao.activeSessionNow()?.let { ActiveWorkout(it, dao.setsNow(it.id)) }

    /** Every set done of these exercises in finished workouts. */
    suspend fun pastSets(exercises: Set<String>) = dao.pastSets(exercises)

    // ---- Templates and exercises ----

    suspend fun template(id: String) = dao.template(id)
    suspend fun templatesNow() = dao.allTemplates()

    suspend fun saveTemplate(id: String, name: String, sets: List<SessionSet>) = db.withTransaction {
        dao.upsert(Template(id, name))
        dao.clearTemplateSets(id)
        dao.insertTemplateSets(sets.mapIndexed { i, s -> s.toTemplateSet(id, i) })
    }

    suspend fun deleteTemplate(id: String) = dao.deleteTemplate(id)

    suspend fun addMissingExercise(exercise: CustomExercise) { dao.insertNew(exercise) }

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
     * Changes a set still to do, in any workout. Does nothing once it is done, so a
     * message sent twice can't undo a later correction.
     */
    suspend fun setNumbers(setId: String, weightLb: Double, reps: Int): Unit = db.withTransaction {
        val set = dao.setNow(setId)?.takeIf { !it.done } ?: return@withTransaction
        dao.updateSets(listOf(set.copy(weightLb = weightLb, reps = reps)))
    }

    /**
     * Marks a set done, which starts the rest after it. [startedAt] fills in a start we
     * never heard about. [reps] is what was managed, if it was corrected.
     */
    suspend fun complete(setId: String, at: Long = nowSec(), startedAt: Long? = null, reps: Int? = null, repsLeft: Int? = null) {
        dao.complete(setId, at, startedAt?.takeIf { it <= at }, reps, repsLeft?.coerceIn(0, MORE_REPS_LEFT))
    }

    suspend fun uncomplete(setId: String) = dao.uncomplete(setId)

    suspend fun finish(): Unit = db.withTransaction {
        val session = dao.activeSessionNow() ?: return@withTransaction
        dao.update(session.copy(finishedAt = nowSec()))
        if (toStrava() && dao.setsNow(session.id).any { it.done }) dao.upsert(StravaUpload(session.id))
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

    // ---- Strava ----

    val uploads: Flow<List<StravaUpload>> = dao.uploads().distinctUntilChanged()

    suspend fun past(sessionId: String): PastSession? = dao.finishedNow(sessionId)?.past()
    suspend fun upload(sessionId: String) = dao.upload(sessionId)
    suspend fun waitingUploads() = dao.waitingUploads()
    suspend fun clearWaitingUploads() = dao.clearWaitingUploads()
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
            db.withTransaction {
                templates.forEach {
                    dao.template(it.template.id)?.takeIf(replaceable)?.let { mine -> dao.deleteTemplate(mine.template.id) }
                    if (dao.insertNew(it.template) >= 0) dao.insertTemplateSets(it.rows)
                }
                sessions.forEach { if (dao.insertNew(it.session) >= 0) dao.insertSets(it.sets) }
                exercises.forEach { dao.insertNew(it) }
                uploads.forEach { dao.insertNew(it) }
            }
        } finally {
            from.close()
            context.deleteDatabase(name)
        }
    }
}
