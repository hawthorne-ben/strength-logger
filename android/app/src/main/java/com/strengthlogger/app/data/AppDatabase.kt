package com.strengthlogger.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Database(
    entities = [Template::class, TemplateSet::class, Session::class, SessionSet::class, CustomExercise::class, StravaUpload::class, Bodyweight::class, MuscleGoal::class, OwnShares::class, OwnSide::class, OwnMost::class,
        SportGoal::class, Cardio::class, OwnCommute::class, Setting::class, SleepNight::class, NotNap::class],
    version = 16,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): WorkoutDao

    companion object {
        fun builder(context: Context, name: String) = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16)

        /** When naps were, and which weren't any. */
        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE SleepNight ADD COLUMN naps TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE TABLE NotNap (startedAt INTEGER NOT NULL, endedAt INTEGER NOT NULL, PRIMARY KEY(startedAt))")
            }
        }

        /** Machines that don't go any heavier. */
        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) = db.execSQL("CREATE TABLE OwnMost (exercise TEXT NOT NULL, weightLb REAL NOT NULL, PRIMARY KEY(exercise))")
        }

        /** How hard a climb was no longer says whether it was a send. A fall was a real try. */
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE SessionSet SET climbEffort = 'Hard', climbProgressPct = COALESCE(climbProgressPct, 50) WHERE climbEffort = 'Fell'")
            }
        }

        /** No more warm-up sets. Those there were become sets with more than 3 reps left, which don't count as hard either. */
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE SessionSet SET repsLeft = 4 WHERE warmup = 1 AND completedAt IS NOT NULL")
                // Android 11 can't drop a column yet.
                fun rebuild(table: String, columns: String, keys: String, vararg indices: String) {
                    val names = columns.split(", ").joinToString { it.substringBefore(' ') }
                    db.execSQL("CREATE TABLE New ($columns, PRIMARY KEY(id), $keys)")
                    db.execSQL("INSERT INTO New ($names) SELECT $names FROM $table")
                    db.execSQL("DROP TABLE $table")
                    db.execSQL("ALTER TABLE New RENAME TO $table")
                    for (index in indices) db.execSQL("CREATE INDEX index_${table}_$index ON $table ($index)")
                }
                rebuild(
                    "SessionSet", "id TEXT NOT NULL, sessionId TEXT NOT NULL, groupId TEXT NOT NULL, position INTEGER NOT NULL, exercise TEXT NOT NULL, " +
                        "reps INTEGER NOT NULL, weightLb REAL NOT NULL, startedAt INTEGER, completedAt INTEGER, removed INTEGER NOT NULL, repsLeft INTEGER, " +
                        "eachSide INTEGER NOT NULL DEFAULT 0, grade TEXT, climbEffort TEXT, climbProgressPct INTEGER, effort TEXT",
                    "FOREIGN KEY(sessionId) REFERENCES Session(id) ON UPDATE NO ACTION ON DELETE CASCADE", "sessionId", "exercise",
                )
                rebuild(
                    "TemplateSet", "id TEXT NOT NULL, templateId TEXT NOT NULL, groupId TEXT NOT NULL, position INTEGER NOT NULL, exercise TEXT NOT NULL, " +
                        "reps INTEGER NOT NULL, weightLb REAL NOT NULL, eachSide INTEGER NOT NULL DEFAULT 0, grade TEXT",
                    "FOREIGN KEY(templateId) REFERENCES Template(id) ON UPDATE NO ACTION ON DELETE CASCADE", "templateId",
                )
            }
        }

        /** Yoga, and sleep. */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE SessionSet ADD COLUMN effort TEXT")
                db.execSQL(
                    "CREATE TABLE SleepNight (day TEXT NOT NULL, bedAt INTEGER, wokeAt INTEGER, minutes INTEGER, napMinutes INTEGER NOT NULL, " +
                        "stillMinutes INTEGER, offsetSec INTEGER NOT NULL, source TEXT NOT NULL, PRIMARY KEY(day))"
                )
            }
        }

        /** Other sports. Their first goals are here rather than in the app, so a new install starts without. */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE SportGoal (sport TEXT NOT NULL, amount REAL NOT NULL, maxGapDays INTEGER NOT NULL, PRIMARY KEY(sport))")
                db.execSQL("INSERT INTO SportGoal VALUES ('Ride', 4.0, 4), ('Climb', 1.0, 7)")
                db.execSQL(
                    "CREATE TABLE Cardio (id TEXT NOT NULL, kind TEXT NOT NULL, indoor INTEGER NOT NULL, startedAt INTEGER NOT NULL, minutes INTEGER NOT NULL, " +
                        "effort TEXT NOT NULL, toStrava INTEGER NOT NULL, activityId INTEGER, error TEXT, PRIMARY KEY(id))"
                )
                db.execSQL("CREATE TABLE OwnCommute (activityId INTEGER NOT NULL, `commute` INTEGER NOT NULL, PRIMARY KEY(activityId))")
                db.execSQL("CREATE TABLE Setting (name TEXT NOT NULL, number INTEGER NOT NULL, PRIMARY KEY(name))")
            }
        }

        /** Climbs. */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE SessionSet ADD COLUMN grade TEXT")
                db.execSQL("ALTER TABLE SessionSet ADD COLUMN climbEffort TEXT")
                db.execSQL("ALTER TABLE SessionSet ADD COLUMN climbProgressPct INTEGER")
                db.execSQL("ALTER TABLE TemplateSet ADD COLUMN grade TEXT")
            }
        }

        /**
         * Back becomes lats, upper back and lower back. The first two take over its goal. Shares that
         * were changed go to what the exercise works most, and half to the other one for pulls.
         */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Written out, as a migration must keep doing the same when the library changes.
                val lats = "Lat Pulldown, Close-Grip Lat Pulldown, Pull-Up, Chin-Up, Assisted Pull-Up, Straight-Arm Pulldown, Single-Arm Lat Pulldown, Dumbbell Pullover".split(", ").toSet()
                val rows = "Barbell Row, Pendlay Row, Dumbbell Row, Chest-Supported Row, T-Bar Row, Seated Cable Row, Machine Row, Inverted Row, Meadows Row, Seal Row".split(", ").toSet()
                val lower = ("Deadlift, Rack Pull, Back Extension, Deficit Deadlift, Snatch-Grip Deadlift, Romanian Deadlift, Dumbbell Romanian Deadlift, " +
                    "Stiff-Leg Deadlift, Good Morning, Single-Leg Romanian Deadlift, Deficit RDL, 45-Degree Hip Extension, Sumo Deadlift, Trap Bar Deadlift, Kettlebell Swing").split(", ").toSet()
                fun main(like: String?) = when (like) { in lats -> "Lats"; in lower -> "Lower back"; else -> "Upper back" }
                fun SupportSQLiteDatabase.pairs(sql: String) = query(sql).use { c -> buildList { while (c.moveToNext()) add(c.getString(0) to c.getString(1)) } }

                for (muscle in listOf("Lats", "Upper back")) {
                    db.execSQL("INSERT OR IGNORE INTO MuscleGoal (muscle, goal) SELECT '$muscle', goal FROM MuscleGoal WHERE muscle = 'Back'")
                }
                db.execSQL("DELETE FROM MuscleGoal WHERE muscle = 'Back'")
                val like = db.pairs("SELECT name, similarTo FROM CustomExercise").toMap()
                for ((exercise, shares) in db.pairs("SELECT exercise, shares FROM OwnShares")) {
                    val builtIn = like[exercise] ?: exercise
                    val new = shares.split(',').flatMap { part ->
                        val share = part.removePrefix("Back=").takeIf { it != part }?.toDoubleOrNull() ?: return@flatMap listOf(part)
                        val other = when (builtIn) { in lats -> "Upper back"; in rows -> "Lats"; else -> null }?.takeIf { share >= 0.5 }
                        listOfNotNull("${main(builtIn)}=$share", other?.let { "$it=${share / 2}" })
                    }.joinToString(",")
                    if (new != shares) db.execSQL("UPDATE OwnShares SET shares = ? WHERE exercise = ?", arrayOf(new, exercise))
                }
                for ((name, similarTo) in db.pairs("SELECT name, similarTo FROM CustomExercise WHERE muscle = 'Back'")) {
                    db.execSQL("UPDATE CustomExercise SET muscle = ? WHERE name = ?", arrayOf(main(similarTo), name))
                }
            }
        }

        /** The exercises done one side at a time when version 8 came out. */
        private const val ONE_SIDED_IN_8 = "Dumbbell Row, Meadows Row, Single-Arm Lat Pulldown, Cable Lateral Raise, Behind-Back Cable Raise, Concentration Curl, Triceps Kickback, Cross-Body Extension, Split Squat, Bulgarian Split Squat, Deficit Split Squat, Walking Lunge, Reverse Lunge, Step-Up, Lateral Step-Up, Curtsy Lunge, Cossack Squat, Single-Leg Romanian Deadlift, B-Stance Hip Thrust, Cable Kickback, Single-Leg Calf Raise, Copenhagen Plank, Cable Hip Adduction, Cable Hip Abduction, Side-Lying Hip Raise, Pallof Press, Cable Woodchop"

        /**
         * Reps can be for each side. Tibialis raises were logged as both sides together, and become
         * reps for each. Other exercises already in use keep counting as they did.
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE OwnSide (exercise TEXT NOT NULL, eachSide INTEGER NOT NULL, PRIMARY KEY(exercise))")
                for (table in listOf("SessionSet", "TemplateSet")) {
                    db.execSQL("ALTER TABLE $table ADD COLUMN eachSide INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("UPDATE $table SET eachSide = 1, reps = (reps + 1) / 2 WHERE exercise = 'Tibialis Raise'")
                    db.execSQL("INSERT OR IGNORE INTO OwnSide SELECT DISTINCT exercise, 1 FROM $table WHERE exercise = 'Tibialis Raise'")
                    val names = ONE_SIDED_IN_8.split(", ").joinToString { "'$it'" }
                    db.execSQL("INSERT OR IGNORE INTO OwnSide SELECT DISTINCT exercise, 0 FROM $table WHERE exercise IN ($names)")
                }
            }
        }

        /** Shoulders become front, side and rear delts, which each take over the goal. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE OwnShares (exercise TEXT NOT NULL, shares TEXT NOT NULL, PRIMARY KEY(exercise))")
                for (muscle in listOf("Front delts", "Side delts", "Rear delts")) {
                    db.execSQL("INSERT INTO MuscleGoal (muscle, goal) SELECT '$muscle', goal FROM MuscleGoal WHERE muscle = 'Shoulders'")
                }
                db.execSQL("DELETE FROM MuscleGoal WHERE muscle = 'Shoulders'")
                db.execSQL(
                    "UPDATE CustomExercise SET muscle = CASE similarTo WHEN 'Overhead Press' THEN 'Front delts' " +
                        "WHEN 'Rear Delt Fly' THEN 'Rear delts' ELSE 'Side delts' END WHERE muscle = 'Shoulders'"
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) = db.execSQL("ALTER TABLE CustomExercise ADD COLUMN similarTo TEXT")
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE Session ADD COLUMN condition TEXT")
                db.execSQL("CREATE TABLE Bodyweight (day TEXT NOT NULL, weightLb REAL NOT NULL, PRIMARY KEY(day))")
                db.execSQL("CREATE TABLE MuscleGoal (muscle TEXT NOT NULL, goal TEXT NOT NULL, PRIMARY KEY(muscle))")
                // A custom exercise that is the built-in one in the plural, which split its history in two.
                db.execSQL("UPDATE SessionSet SET exercise = 'Tibialis Raise' WHERE exercise = 'Tibialis Raises'")
                db.execSQL("UPDATE TemplateSet SET exercise = 'Tibialis Raise' WHERE exercise = 'Tibialis Raises'")
                db.execSQL("DELETE FROM CustomExercise WHERE name = 'Tibialis Raises'")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) = db.execSQL("ALTER TABLE SessionSet ADD COLUMN repsLeft INTEGER")
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE StravaUpload (sessionId TEXT NOT NULL, uploadId INTEGER, activityId INTEGER, " +
                        "finished INTEGER NOT NULL, error TEXT, PRIMARY KEY(sessionId), " +
                        "FOREIGN KEY(sessionId) REFERENCES Session(id) ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
            }
        }

        /** Templates go from "3 sets of 8" to one row per set. Sets gain warm-ups and a start time, and lose their fixed rest. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE Session ADD COLUMN templateId TEXT")
                db.execSQL(
                    "CREATE TABLE NewSet (id TEXT NOT NULL, sessionId TEXT NOT NULL, groupId TEXT NOT NULL, " +
                        "position INTEGER NOT NULL, exercise TEXT NOT NULL, reps INTEGER NOT NULL, " +
                        "weightLb REAL NOT NULL, startedAt INTEGER, completedAt INTEGER, removed INTEGER NOT NULL, " +
                        "warmup INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(id), " +
                        "FOREIGN KEY(sessionId) REFERENCES Session(id) ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "INSERT INTO NewSet (id, sessionId, groupId, position, exercise, reps, weightLb, completedAt, removed) " +
                        "SELECT id, sessionId, groupId, position, exercise, reps, weightLb, completedAt, removed FROM SessionSet"
                )
                db.execSQL("DROP TABLE SessionSet")
                db.execSQL("ALTER TABLE NewSet RENAME TO SessionSet")
                db.execSQL("CREATE INDEX index_SessionSet_sessionId ON SessionSet (sessionId)")
                db.execSQL("CREATE INDEX index_SessionSet_exercise ON SessionSet (exercise)")
                db.execSQL(
                    "CREATE TABLE CustomExercise (name TEXT NOT NULL, muscle TEXT NOT NULL, PRIMARY KEY(name))"
                )
                db.execSQL(
                    "CREATE TABLE TemplateSet (id TEXT NOT NULL, templateId TEXT NOT NULL, groupId TEXT NOT NULL, " +
                        "position INTEGER NOT NULL, exercise TEXT NOT NULL, reps INTEGER NOT NULL, " +
                        "weightLb REAL NOT NULL, warmup INTEGER NOT NULL, PRIMARY KEY(id), " +
                        "FOREIGN KEY(templateId) REFERENCES Template(id) ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL("CREATE INDEX index_TemplateSet_templateId ON TemplateSet (templateId)")
                db.execSQL(
                    "WITH RECURSIVE n(i) AS (SELECT 0 UNION ALL SELECT i + 1 FROM n WHERE i < 19) " +
                        "INSERT INTO TemplateSet SELECT e.id || '-' || n.i, e.templateId, e.id, " +
                        "e.position * 20 + n.i, e.name, e.reps, e.weightLb, 0 " +
                        "FROM TemplateExercise e JOIN n ON n.i < e.sets"
                )
                db.execSQL("DROP TABLE TemplateExercise")
            }
        }
    }
}

data class SessionWithSets(
    @Embedded val session: Session,
    @Relation(parentColumn = "id", entityColumn = "sessionId") val sets: List<SessionSet>,
)

data class TemplateWithSets(
    @Embedded val template: Template,
    @Relation(parentColumn = "id", entityColumn = "templateId") val rows: List<TemplateSet>,
) {
    val sets get() = rows.sortedBy { it.position }.map { it.toSet() }
}

@Dao
interface WorkoutDao {
    @Transaction
    @Query("SELECT * FROM Template ORDER BY name COLLATE NOCASE")
    fun templates(): Flow<List<TemplateWithSets>>

    @Transaction
    @Query("SELECT * FROM Template WHERE id = :id")
    suspend fun template(id: String): TemplateWithSets?

    @Upsert suspend fun upsert(template: Template)
    @Insert suspend fun insertTemplateSets(sets: List<TemplateSet>)

    @Query("UPDATE TemplateSet SET weightLb = :weightLb, reps = :reps WHERE id = :id")
    suspend fun setTemplateNumbers(id: String, weightLb: Double, reps: Int)

    @Query("DELETE FROM TemplateSet WHERE templateId = :templateId")
    suspend fun clearTemplateSets(templateId: String)

    @Query("DELETE FROM Template WHERE id = :id")
    suspend fun deleteTemplate(id: String)

    @Query("SELECT * FROM CustomExercise")
    fun customExercises(): Flow<List<CustomExercise>>

    @Upsert suspend fun upsert(exercise: CustomExercise)

    @Query("SELECT * FROM Bodyweight ORDER BY day")
    fun bodyweights(): Flow<List<Bodyweight>>

    @Query("SELECT * FROM Bodyweight ORDER BY day")
    suspend fun bodyweightsNow(): List<Bodyweight>

    @Upsert suspend fun upsert(weight: Bodyweight)

    @Query("DELETE FROM Bodyweight WHERE day = :day")
    suspend fun deleteBodyweight(day: String)

    @Query("SELECT * FROM MuscleGoal")
    fun goals(): Flow<List<MuscleGoal>>

    @Upsert suspend fun upsert(goal: MuscleGoal)

    @Query("DELETE FROM MuscleGoal WHERE muscle = :muscle")
    suspend fun clearGoal(muscle: String)

    @Query("SELECT * FROM OwnShares")
    fun ownShares(): Flow<List<OwnShares>>

    @Upsert suspend fun upsert(shares: OwnShares)

    @Query("DELETE FROM OwnShares WHERE exercise = :exercise")
    suspend fun clearShares(exercise: String)

    @Query("SELECT * FROM OwnSide")
    fun ownSides(): Flow<List<OwnSide>>

    @Query("SELECT * FROM OwnSide")
    suspend fun ownSidesNow(): List<OwnSide>

    @Upsert suspend fun upsert(side: OwnSide)

    @Query("SELECT * FROM OwnMost") fun ownMost(): Flow<List<OwnMost>>
    @Query("SELECT * FROM OwnMost") suspend fun ownMostNow(): List<OwnMost>
    @Upsert suspend fun upsert(most: OwnMost)
    @Query("DELETE FROM OwnMost WHERE exercise = :exercise") suspend fun clearMost(exercise: String)

    @Query("UPDATE SessionSet SET eachSide = :eachSide WHERE exercise = :exercise")
    suspend fun setSessionSides(exercise: String, eachSide: Boolean)

    @Query("UPDATE TemplateSet SET eachSide = :eachSide WHERE exercise = :exercise")
    suspend fun setTemplateSides(exercise: String, eachSide: Boolean)

    @Query("UPDATE Session SET condition = :condition WHERE id = :id")
    suspend fun setCondition(id: String, condition: Condition?)

    @Query("SELECT * FROM Session WHERE finishedAt IS NULL ORDER BY startedAt DESC LIMIT 1")
    fun activeSession(): Flow<Session?>

    @Query("SELECT * FROM Session WHERE finishedAt IS NULL ORDER BY startedAt DESC LIMIT 1")
    suspend fun activeSessionNow(): Session?

    @Query("SELECT * FROM SessionSet WHERE sessionId = :sessionId AND NOT removed ORDER BY position")
    fun sets(sessionId: String): Flow<List<SessionSet>>

    @Query("SELECT * FROM SessionSet WHERE sessionId = :sessionId AND NOT removed ORDER BY position")
    suspend fun setsNow(sessionId: String): List<SessionSet>

    @Query("SELECT * FROM SessionSet WHERE id = :id")
    suspend fun setNow(id: String): SessionSet?

    @Query(
        "SELECT SessionSet.* FROM SessionSet JOIN Session ON Session.id = sessionId " +
            "WHERE exercise IN (:exercises) AND finishedAt IS NOT NULL AND completedAt IS NOT NULL AND NOT removed"
    )
    suspend fun pastSets(exercises: Set<String>): List<SessionSet>

    @Transaction
    @Query("SELECT * FROM Session WHERE finishedAt IS NOT NULL ORDER BY startedAt DESC")
    fun finished(): Flow<List<SessionWithSets>>

    @Transaction
    @Query("SELECT * FROM Session WHERE finishedAt IS NOT NULL ORDER BY startedAt DESC LIMIT :count")
    suspend fun recent(count: Int): List<SessionWithSets>

    @Insert suspend fun insert(session: Session)
    @Update suspend fun update(session: Session)
    @Insert suspend fun insertSets(sets: List<SessionSet>)
    @Update suspend fun updateSets(sets: List<SessionSet>)

    /** Does nothing if the set is already done, so a resent message is harmless. */
    @Query(
        "UPDATE SessionSet SET startedAt = COALESCE(:startedAt, startedAt), completedAt = :at, " +
            "reps = COALESCE(:reps, reps), repsLeft = COALESCE(:repsLeft, repsLeft), removed = 0 " +
            "WHERE id = :setId AND completedAt IS NULL"
    )
    suspend fun complete(setId: String, at: Long, startedAt: Long?, reps: Int?, repsLeft: Int?): Int

    @Query("UPDATE SessionSet SET startedAt = :at WHERE id = :setId AND completedAt IS NULL")
    suspend fun setStart(setId: String, at: Long?)

    /** Only one set can be under way. */
    @Query(
        "UPDATE SessionSet SET startedAt = NULL WHERE completedAt IS NULL AND id != :setId " +
            "AND sessionId = (SELECT sessionId FROM SessionSet WHERE id = :setId)"
    )
    suspend fun clearOtherStarts(setId: String)

    @Query("UPDATE SessionSet SET startedAt = NULL, completedAt = NULL WHERE id = :setId")
    suspend fun uncomplete(setId: String)

    // ---- Other sports ----

    @Query("SELECT * FROM SportGoal") fun sportGoals(): Flow<List<SportGoal>>
    @Upsert suspend fun upsert(goal: SportGoal)
    @Query("DELETE FROM SportGoal WHERE sport = :sport") suspend fun clearSportGoal(sport: Kind)

    @Query("SELECT * FROM Cardio ORDER BY startedAt DESC") fun cardio(): Flow<List<Cardio>>
    @Query("SELECT * FROM Cardio WHERE toStrava") suspend fun waitingCardio(): List<Cardio>
    @Query("UPDATE Cardio SET toStrava = 0 WHERE toStrava") suspend fun clearWaitingCardio()
    @Insert suspend fun insert(cardio: Cardio)
    /** Does nothing if it has been deleted meanwhile. */
    @Update suspend fun update(cardio: Cardio)
    @Query("DELETE FROM Cardio WHERE id = :id") suspend fun deleteCardio(id: String)

    @Query("SELECT * FROM OwnCommute") fun ownCommutes(): Flow<List<OwnCommute>>
    @Upsert suspend fun upsert(commute: OwnCommute)

    @Query("SELECT * FROM Setting") fun settings(): Flow<List<Setting>>
    @Upsert suspend fun upsert(setting: Setting)
    @Query("DELETE FROM Setting WHERE name = :name") suspend fun clearSetting(name: String)

    // ---- Sleep ----

    @Query("SELECT * FROM SleepNight ORDER BY day") fun nights(): Flow<List<SleepNight>>
    @Query("SELECT * FROM SleepNight") suspend fun allNights(): List<SleepNight>
    @Upsert suspend fun upsertNights(nights: List<SleepNight>)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertNewNights(nights: List<SleepNight>)
    @Query("SELECT * FROM NotNap") fun notNaps(): Flow<List<NotNap>>
    @Query("SELECT * FROM NotNap") suspend fun allNotNaps(): List<NotNap>
    @Upsert suspend fun upsert(nap: NotNap)
    @Query("DELETE FROM NotNap WHERE startedAt < :to AND endedAt > :from") suspend fun clearNotNaps(from: Long, to: Long)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertNew(nap: NotNap): Long

    // ---- Strava ----

    @Query("SELECT * FROM StravaUpload") fun uploads(): Flow<List<StravaUpload>>
    @Query("SELECT * FROM StravaUpload WHERE sessionId = :sessionId") suspend fun upload(sessionId: String): StravaUpload?
    @Query("SELECT * FROM StravaUpload WHERE NOT finished") suspend fun waitingUploads(): List<StravaUpload>
    @Query("DELETE FROM StravaUpload WHERE NOT finished") suspend fun clearWaitingUploads()
    @Upsert suspend fun upsert(upload: StravaUpload)
    /** Does nothing if the workout has been deleted meanwhile. */
    @Update suspend fun update(upload: StravaUpload)

    @Transaction
    @Query("SELECT * FROM Session WHERE id = :id AND finishedAt IS NOT NULL")
    suspend fun finishedNow(id: String): SessionWithSets?

    // ---- Restoring a backup. Returns -1 for rows that are already there. ----

    @Transaction @Query("SELECT * FROM Template") suspend fun allTemplates(): List<TemplateWithSets>
    @Transaction @Query("SELECT * FROM Session WHERE finishedAt IS NOT NULL") suspend fun allFinished(): List<SessionWithSets>
    @Query("SELECT * FROM CustomExercise") suspend fun allCustomExercises(): List<CustomExercise>
    @Query("SELECT * FROM StravaUpload WHERE finished") suspend fun allFinishedUploads(): List<StravaUpload>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertNew(template: Template): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertNew(session: Session): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertNew(exercise: CustomExercise): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertNew(upload: StravaUpload): Long

    @Query("SELECT * FROM MuscleGoal") suspend fun allGoals(): List<MuscleGoal>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertNew(weight: Bodyweight): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertNew(goal: MuscleGoal): Long
    @Query("SELECT * FROM OwnShares") suspend fun allShares(): List<OwnShares>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertNew(shares: OwnShares): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertNew(side: OwnSide): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertNew(most: OwnMost): Long

    @Query("SELECT * FROM SportGoal") suspend fun allSportGoals(): List<SportGoal>
    @Query("SELECT * FROM Cardio") suspend fun allCardio(): List<Cardio>
    @Query("SELECT * FROM OwnCommute") suspend fun allCommutes(): List<OwnCommute>
    @Query("SELECT * FROM Setting") suspend fun allSettings(): List<Setting>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertNew(goal: SportGoal): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertNew(cardio: Cardio): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertNew(commute: OwnCommute): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertNew(setting: Setting): Long

    @Query("DELETE FROM Session WHERE id = :id")
    suspend fun deleteSession(id: String)
}
