package com.strengthlogger.app

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.strengthlogger.app.data.*
import com.strengthlogger.app.sync.*
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Stands in for Strava and Google, going by their documentation. */
class FakeSites {
    class Call(val what: String, val query: String, val body: ByteArray, val auth: String, val override: String?) {
        val text = body.decodeToString()
        val form by lazy { text.split("&").associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") } }
    }

    val calls = CopyOnWriteArrayList<Call>()
    /** Answers by "METHOD /path", as a code and a body. Later ones are used once the earlier ones are gone. */
    val answers = HashMap<String, ArrayDeque<Pair<Int, ByteArray>>>()
    /** Called before each answer. */
    @Volatile var onCall: (Call) -> Unit = {}
    private var tokens = 0
    var driveFile: ByteArray? = null

    private val server = ServerSocket(0, 50, InetAddress.getByName("localhost"))
    val url = "http://localhost:${server.localPort}"

    init {
        thread(isDaemon = true) {
            while (true) {
                val socket = try { server.accept() } catch (_: SocketException) { break }
                socket.use { serve(it) }
            }
        }
    }

    private fun serve(socket: Socket) {
        val input = DataInputStream(socket.getInputStream().buffered())
        fun line() = buildString {
            while (true) {
                val c = input.read()
                if (c == -1 || c == '\n'.code) break
                if (c != '\r'.code) append(c.toChar())
            }
        }
        val (method, target) = line().split(" ").also { if (it.size < 3) return }
        val headers = generateSequence { line().ifEmpty { null } }
            .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val call = Call(
            "$method ${target.substringBefore('?')}", target.substringAfter('?', ""),
            ByteArray(headers["content-length"]?.toInt() ?: 0).also(input::readFully),
            headers["authorization"].orEmpty(), headers["x-http-method-override"],
        )
        calls += call
        onCall(call)
        val (code, body) = synchronized(answers) { answers[call.what]?.removeFirstOrNull() } ?: usual(call)
        socket.getOutputStream().apply {
            write("HTTP/1.1 $code -\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(body)
            flush()
        }
    }

    fun answer(what: String, code: Int, body: String = "{}") =
        synchronized(answers) { answers.getOrPut(what) { ArrayDeque() }.add(code to body.toByteArray()) }

    fun made(what: String) = calls.filter { it.what == what }
    fun stop() = server.close()

    private fun usual(call: Call): Pair<Int, ByteArray> {
        fun ok(text: String, code: Int = 200) = code to text.toByteArray()
        return when (call.what) {
            "POST /oauth/token" -> {
                val n = ++tokens
                ok("""{"access_token":"a$n","refresh_token":"r$n","expires_at":${System.currentTimeMillis() / 1000 + 21600}}""")
            }
            "POST /oauth/revoke" -> 200 to ByteArray(0)
            "POST /api/v3/uploads" -> ok("""{"id":7000000001,"error":null,"status":"Your activity is still being processed.","activity_id":null}""", 201)
            "GET /api/v3/uploads/7000000001" -> ok("""{"id":7000000001,"error":null,"status":"Your activity is ready.","activity_id":9000000001}""")
            "POST /api/v3/activities" -> ok("""{"id":9000000002}""", 201)
            "GET /drive/v3/files" -> ok(if (driveFile == null) """{"files":[]}""" else """{"files":[{"id":"old","modifiedTime":"2026-12-01T10:00:00.000Z"}]}""")
            "GET /drive/v3/files/old" -> 200 to driveFile!!
            "POST /drive/v3/files" -> ok("""{"id":"folder"}""")
            "POST /upload/drive/v3/files" -> ok("""{"id":"new"}""")
            else -> ok("{}")
        }
    }
}

class FakeAuth : DriveAuth {
    var token: String? = "g1"
    override suspend fun ask() = DriveAuth.Answer(token, null)
    override suspend fun forget(token: String) { this.token = "g2" }
}

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class SyncTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sites = FakeSites()
    private val auth = FakeAuth()
    private val strava = Strava(context.getSharedPreferences("strava", 0), "id", "secret", sites.url)
    private lateinit var db: AppDatabase
    private lateinit var repo: WorkoutRepository
    private lateinit var sync: Sync
    private val scheduled = CopyOnWriteArrayList<Long>()
    private var now = 1_800_000_000L

    @Before fun setUp() {
        context.deleteDatabase("sync.db")
        db = AppDatabase.builder(context, "sync.db").allowMainThreadQueries().build()
        repo = WorkoutRepository(db, { strava.connected }) { now }
        sync = Sync(context, repo, strava, Drive(auth, sites.url), auth, context.getSharedPreferences("drive", 0), scope, pollMs = 10) { scheduled += it }
    }

    @After fun tearDown() { scope.cancel(); db.close(); sites.stop() }

    private fun state(url: String) = Uri.parse(url).getQueryParameter("state")

    private suspend fun connect() =
        strava.finishConnecting(Uri.parse("${Strava.REDIRECT}?state=${state(strava.authorizeUrl())}&code=c&scope=read,activity:write,activity:read_all"))

    /** Two bench sets, a warm-up and an exercise of the user's own. Returns its id. */
    private suspend fun workout(): String {
        repo.start(null)
        repo.edit {
            newExercise("Bench Press", listOf(SessionSet(groupId = "", exercise = "", reps = 10, weightLb = 45.0, warmup = true), SessionSet(groupId = "", exercise = "", reps = 8, weightLb = 135.0))) +
                newExercise("Sled Drag", listOf(SessionSet(groupId = "", exercise = "", reps = 4, weightLb = 90.5)))
        }
        val workout = repo.activeNow()!!
        workout.sets.forEachIndexed { i, set -> repo.complete(set.id, now + 100 * i + 40, now + 100 * i) }
        now += 600
        repo.finish()
        return workout.session.id
    }

    @Test fun connectingToStrava() = runBlocking {
        val url = Uri.parse(strava.authorizeUrl())
        assertEquals("strengthlogger://localhost/strava", url.getQueryParameter("redirect_uri"))
        strava.finishConnecting(Uri.parse("${Strava.REDIRECT}?state=someone-else&code=c&scope=activity:write,activity:read_all"))
        assertFalse("not something we asked for", strava.connected)
        val refused = runCatching { strava.finishConnecting(Uri.parse("${Strava.REDIRECT}?state=${state("$url")}&code=c&scope=read,activity:write")) }
        assertTrue(refused.exceptionOrNull() is SignInNeeded)
        assertFalse(strava.connected)
        connect()
        assertTrue(strava.connected)
        sites.made("POST /oauth/token").single().form.let {
            assertEquals(listOf("id", "secret", "authorization_code", "c"), listOf("client_id", "client_secret", "grant_type", "code").map(it::get))
        }
        strava.disconnect()
        assertFalse(strava.connected)
        assertEquals("r1", sites.made("POST /oauth/revoke").single().form["token"])
    }

    @Test fun aWorkoutGoesToStravaOnceWithItsSets() = runBlocking {
        workout()
        connect()
        assertEquals("only what is finished after connecting", 0, repo.waitingUploads().size)
        val id = workout()
        sites.answer("GET /api/v3/uploads/7000000001", 200, """{"error":null,"activity_id":null}""")
        assertTrue(sync.run()); assertTrue(sync.run())
        val upload = sites.made("POST /api/v3/uploads").single()
        assertEquals("Bearer a1", upload.auth)
        for (part in listOf("name=\"data_type\"\r\n\r\njson\r\n", "name=\"sport_type\"\r\n\r\nWeightTraining\r\n", "name=\"external_id\"\r\n\r\n$id\r\n", "Sled Drag: 90.5 lb × 4"))
            assertTrue(part, part in upload.text)
        val json = JSONObject(upload.text.substring(upload.text.indexOf("{\""), upload.text.lastIndexOf("}") + 1))
        assertEquals(600, json.getInt("elapsed_time"))
        val sets = json.getJSONArray("sets")
        assertEquals("the user's own exercise is only in the description", 2, sets.length())
        assertEquals("BARBELL_BENCH_PRESS", sets.getJSONObject(1).getString("exercise_type"))
        assertEquals(61.23, sets.getJSONObject(1).getDouble("weight"), 0.001)
        val mute = sites.made("PUT /api/v3/activities/9000000001").single()
        assertEquals(mapOf("hide_from_home" to "true", "visibility" to "followers_only"), mute.form)
        assertEquals(StravaUpload(id, 7000000001, 9000000001, finished = true), repo.upload(id))
    }

    @Test fun stravaTroubles() = runBlocking {
        connect()
        var id = workout()
        sites.answer("POST /api/v3/uploads", 503)
        assertFalse("tried again later", sync.run())
        sites.answer("PUT /api/v3/activities/9000000001", 500)
        assertFalse(sync.run())
        assertTrue(sync.run())
        assertEquals("carries on where it stopped", 2, sites.made("POST /api/v3/uploads").size)
        assertTrue(repo.upload(id)!!.finished)

        id = workout()
        sites.answer("POST /api/v3/uploads", 400, """{"error":"json not allowed"}""")
        assertTrue(sync.run())
        val created = sites.made("POST /api/v3/activities").single().form
        assertTrue("spells the sets out instead", "Bench Press: 45 lb × 10 (warm-up), 135 lb × 8" in created["description"]!!)
        assertEquals(9000000002, repo.upload(id)!!.activityId)

        id = workout()
        sites.answer("GET /api/v3/uploads/7000000001", 200, """{"error":"x.json duplicate of activity 5","activity_id":null}""")
        assertTrue(sync.run())
        assertNotNull(repo.upload(id)!!.error)
        assertEquals("someone else's activity is left alone", 0, sites.made("PUT /api/v3/activities/5").size)
        repo.queueUpload(id)
        assertEquals(1, repo.waitingUploads().size)
        assertTrue(sync.run())

        id = workout()
        sites.answer("POST /api/v3/uploads", 401)
        assertTrue("a token that has stopped working is replaced", sync.run())
        assertEquals("r1", sites.made("POST /oauth/token").last().form["refresh_token"])
        assertEquals("Bearer a2", sites.made("POST /api/v3/uploads").last().auth)
        assertNull(repo.upload(id)!!.error)

        workout()
        sites.answer("POST /api/v3/uploads", 401); sites.answer("POST /oauth/token", 400)
        assertTrue("no use trying", sync.run())
        assertFalse(strava.connected)
        assertEquals("waits for the user to connect again", 1, repo.waitingUploads().size)
        val problem = withTimeout(5000) { sync.state.first { it.strava.problem != null } }
        assertFalse(problem.strava.connected)
    }

    @Test fun whatHappensDuringAnUpload() = runBlocking {
        connect()
        val id = workout()
        val next = workout()
        assertFalse(sync.hasRun)
        for (call in listOf("POST /api/v3/uploads", "POST /api/v3/activities")) sites.answer(call, 400)
        var waiting: Job? = null
        sites.onCall = {
            if (it.what == "POST /api/v3/activities" && waiting == null) runBlocking {
                repo.deleteSession(id)
                waiting = scope.launch { sync.enqueue() }
                delay(200)
                assertEquals("scheduling would cancel this one", 0, scheduled.size)
            }
        }
        assertTrue("a deleted workout that Strava refuses is forgotten", sync.run())
        assertTrue(sync.hasRun)
        assertNull(repo.upload(id))
        assertTrue("and the next is still sent", repo.upload(next)!!.finished)
        withTimeout(5000) { waiting!!.join() }
        assertEquals(listOf(120L), scheduled.toList())
    }

    @Test fun stravaNeedsAMomentToFindWhatItMade() = runBlocking {
        connect()
        val id = workout()
        val missing = """{"message":"Record Not Found"}"""
        sites.answer("GET /api/v3/uploads/7000000001", 404, missing)
        repeat(2) { sites.answer("PUT /api/v3/activities/9000000001", 404, missing) }
        assertTrue(sync.run())
        assertEquals(StravaUpload(id, 7000000001, 9000000001, finished = true), repo.upload(id))

        val stuck = workout()
        repeat(6) { sites.answer("PUT /api/v3/activities/9000000001", 404, missing) }
        assertTrue(sync.run())
        assertTrue(repo.upload(stuck)!!.error!!.startsWith("It's on Strava, but"))
        repo.queueUpload(stuck)
        assertTrue(sync.run())
        assertNull(repo.upload(stuck)!!.error)
        assertEquals("sent once each", 2, sites.made("POST /api/v3/uploads").size)
    }

    /** As saved by 0.2.0, which gave up at the first 404. */
    @Test fun finishesAnUploadThatWasGivenUpOn() = runBlocking {
        connect()
        val id = workout()
        repo.saveUpload(StravaUpload(id, uploadId = 7000000001, finished = true, error = "Strava said no: 404"))
        repo.queueUpload(id)
        assertTrue(sync.run())
        assertEquals(StravaUpload(id, 7000000001, 9000000001, finished = true), repo.upload(id))
        assertEquals(0, sites.made("POST /api/v3/uploads").size)
    }

    @Test fun everyBuiltInExerciseHasAStravaName() =
        assertEquals(ExerciseLibrary.builtIn.map { it.name }.toSet(), STRAVA_EXERCISES.keys)

    @Test fun aWorkoutLeftRunningEndsSoonAfterItsLastSet() = runBlocking {
        connect()
        val past = repo.past(workout())!!
        val late = past.copy(session = past.session.copy(finishedAt = past.session.startedAt + 40_000))
        val sent = StravaWorkout(late, ZoneId.of("America/Los_Angeles"))
        assertEquals(240L + MAX_REST_SEC, sent.elapsedSec)
        assertEquals("2027-01-15T00:00:00Z", sent.startLocal)
        assertEquals(-28800, sent.json!!.getInt("utc_offset"))
    }

    @Test fun sendingAnOlderWorkout() = runBlocking {
        val id = workout()
        sync.enqueue()
        assertEquals("nothing is connected", 0, scheduled.size)
        val back = "${Strava.REDIRECT}?state=${state(sync.stravaUrl())}&code=c&scope=read,activity:write,activity:read_all"
        sync.finishStrava(Uri.parse(back)).join()
        sync.send(id).join()
        assertEquals(listOf(0L, 0L), scheduled.toList())
        assertTrue(sync.run())
        assertTrue(repo.upload(id)!!.finished)
    }

    private suspend fun drive(test: (DriveState) -> Boolean) = withTimeout(5000) { sync.state.first { !it.drive.busy && test(it.drive) }.drive }

    @Test fun backsUpToDriveAndRestores() = runBlocking {
        repo.saveTemplate("t", "Push", newExercise("Bench Press", emptyList()))
        val id = workout()
        assertNull(sync.connectDrive())
        drive { it.lastBackup != null }
        val first = sites.made("POST /upload/drive/v3/files").single()
        assertTrue("\"parents\":[\"folder\"]" in first.text)
        val uploads = { sites.calls.count { it.what.startsWith("POST /upload") } }
        assertTrue(sync.run())
        assertEquals("nothing new, nothing sent", 1, uploads())

        workout()
        sites.answer("POST /upload/drive/v3/files/new", 401)
        assertTrue(sync.run())
        val second = sites.made("POST /upload/drive/v3/files/new").last()
        assertEquals("PATCH" to "Bearer g2", second.override to second.auth)
        assertTrue(second.text.startsWith("SQLite format 3"))

        // A new phone, with a workout of its own already.
        sites.driveFile = second.body
        sync.disconnectDrive()
        db.clearAllTables()
        val own = workout()
        val before = uploads()
        assertNull(sync.connectDrive())
        assertEquals(1796119200L, drive { it.found != null }.found)
        assertFalse("the old backup is safe until the user has chosen", sync.state.value.drive.on)
        assertTrue(sync.run())
        assertEquals(before, uploads())
        sync.restore()
        drive { it.on && it.lastBackup != null }
        val sessions = repo.stats.first().sessions
        assertEquals(3, sessions.size)
        assertTrue(sessions.any { it.session.id == own })
        assertEquals(3, sessions.single { it.session.id == id }.sets.size)
        assertEquals(3, repo.template("t")!!.sets.size)
        assertEquals("the same file is kept up to date", 1, sites.made("POST /upload/drive/v3/files/old").size)

        // Deleted from Drive, so it starts again.
        workout()
        sites.answer("POST /upload/drive/v3/files/old", 404)
        assertTrue(sync.run())
        assertEquals(2, sites.made("POST /upload/drive/v3/files").size)
        workout()
        auth.token = null
        assertTrue(sync.run())
        assertNotNull(drive { it.problem != null })
    }

    @Test fun refusesABackupThatIsNotOne() = runBlocking {
        val id = workout()
        sites.driveFile = "<html>".toByteArray()
        sync.connectDrive()
        drive { it.found != null }
        sync.restore()
        assertFalse(drive { it.problem != null }.on)
        assertEquals(id, repo.stats.first().sessions.single().session.id)
    }
}
