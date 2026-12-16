package com.strengthlogger.app.sync

import android.content.SharedPreferences
import android.net.Uri
import androidx.core.content.edit
import com.strengthlogger.app.data.Activity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

/** Strava's API, as far as it is needed to send workouts and to read activities. https://developers.strava.com/docs */
class Strava(
    private val prefs: SharedPreferences,
    private val clientId: String,
    private val clientSecret: String,
    private val site: String = "https://www.strava.com",
) {
    // Moves to https://api-v3.strava.com some time after January 4, 2027.
    private val api = "$site/api/v3"
    private val lock = Mutex()

    val configured get() = clientId.isNotBlank() && clientSecret.isNotBlank()
    val connected get() = configured && prefs.contains(REFRESH) && granted(prefs.getString(GRANTED, null))

    private fun granted(scopes: String?) = scopes.orEmpty().split(",", " ").containsAll(SCOPES)

    /** Opens in the Strava app if it is installed, otherwise in the browser. */
    fun authorizeUrl(): String {
        val state = UUID.randomUUID().toString()
        prefs.edit { putString(STATE, state) }
        return Uri.parse("$site/oauth/mobile/authorize").buildUpon()
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", REDIRECT)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("approval_prompt", "auto")
            .appendQueryParameter("scope", "read,${SCOPES.joinToString(",")}")
            .appendQueryParameter("state", state)
            .build().toString()
    }

    /** Finishes connecting, with the address Strava sent the user back to. */
    suspend fun finishConnecting(redirect: Uri) {
        val expected = prefs.getString(STATE, null)
        // Any app can open our link, so only accept an answer to something we asked.
        if (expected == null || redirect.getQueryParameter("state") != expected) return
        prefs.edit { remove(STATE) }
        val code = redirect.getQueryParameter("code") ?: throw SignInNeeded("Strava wasn't connected.")
        val scopes = redirect.getQueryParameter("scope")
        if (!granted(scopes)) {
            throw SignInNeeded("Strava needs all the boxes ticked: to upload workouts, and to find them again to keep them out of feeds.")
        }
        lock.withLock {
            prefs.edit { putString(GRANTED, scopes) }
            save(tokenRequest("grant_type" to "authorization_code", "code" to code).orThrow().json())
        }
    }

    suspend fun disconnect() {
        val token = prefs.getString(REFRESH, null)
        prefs.edit { clear() }
        if (token == null) return
        val basic = android.util.Base64.encodeToString("$clientId:$clientSecret".toByteArray(), android.util.Base64.NO_WRAP)
        runCatching { request("POST", "$site/oauth/revoke", Body.form("token" to token), "Authorization" to "Basic $basic") }
    }

    /** Returns the upload's id. Strava then takes a second or two to turn it into an activity. */
    suspend fun upload(sessionId: String, name: String, description: String, json: JSONObject): Long {
        fun field(key: String, value: String) = "Content-Disposition: form-data; name=\"$key\"" to value.toByteArray()
        val body = Body.multipart(
            "form-data",
            listOf(
                field("data_type", "json"), field("sport_type", SPORT), field("external_id", sessionId),
                field("name", name), field("description", description), field("visibility", VISIBILITY),
                "Content-Disposition: form-data; name=\"file\"; filename=\"$sessionId.json\"\r\nContent-Type: application/json" to
                    json.toString().toByteArray(),
            ),
        )
        return call("POST", "/uploads", body).json().getLong("id")
    }

    /** [activityId] is null while it is being worked on, or if there is an [error]. */
    class UploadStatus(val activityId: Long?, val error: String?)

    suspend fun uploadStatus(uploadId: Long): UploadStatus {
        val reply = try {
            call("GET", "/uploads/$uploadId").json()
        } catch (e: ApiError) {
            if (e.code != 404) throw e
            return UploadStatus(null, null)  // so new that Strava can't find it yet
        }
        return UploadStatus(
            reply.optLong("activity_id").takeIf { it > 0 },
            if (reply.isNull("error")) null else reply.getString("error"),
        )
    }

    /** An activity typed in by hand, without the individual sets. */
    suspend fun create(sport: String, name: String, description: String, startLocal: String, elapsedSec: Long, indoor: Boolean = false): Long = call(
        "POST", "/activities",
        Body.form(
            "name" to name, "sport_type" to sport, "start_date_local" to startLocal, "elapsed_time" to elapsedSec,
            "description" to description, "visibility" to VISIBILITY,
            *(if (indoor) arrayOf<Pair<String, Any>>("trainer" to 1) else emptyArray()),
        ),
    ).json().getLong("id")

    /** Keeps it out of followers' feeds. It still counts towards streaks, which "only me" would not. */
    suspend fun mute(activityId: Long) {
        try {
            call("PUT", "/activities/$activityId", Body.form("hide_from_home" to true, "visibility" to VISIBILITY))
        } catch (e: ApiError) {
            if (e.code !in listOf(400, 403, 422)) throw e
            // Visibility can only be narrowed, and the user's own default may be narrower already.
            call("PUT", "/activities/$activityId", Body.form("hide_from_home" to true))
        }
    }

    /** Everything that started after [after], which is in epoch seconds. */
    suspend fun activities(after: Long): List<Activity> {
        val all = LinkedHashMap<Long, Activity>()
        for (page in 1..MOST_PAGES) {
            // A page can have fewer than it might, so only an empty one is the end.
            val rows = call("GET", "/athlete/activities?after=$after&per_page=200&page=$page").list()
            if (rows.isEmpty()) break
            for (row in rows) all[row.getLong("id")] = Activity(
                id = row.getLong("id"), sport = row.getString("sport_type"), name = row.optString("name"),
                startedAt = Instant.parse(row.getString("start_date")).epochSecond, movingSec = row.optInt("moving_time"),
                meters = row.optDouble("distance", 0.0), climbMeters = row.optDouble("total_elevation_gain", 0.0),
                kilojoules = row.optDouble("kilojoules").takeIf { !it.isNaN() && row.optBoolean("device_watts") },
                externalId = if (row.isNull("external_id")) null else row.getString("external_id"),
                watts = row.optInt("weighted_average_watts").takeIf { it > 0 && row.optBoolean("device_watts") },
                indoor = row.optBoolean("trainer") || row.getString("sport_type") == "VirtualRide", commute = row.optBoolean("commute"),
            )
        }
        return all.values.toList()
    }

    private suspend fun call(method: String, path: String, body: Body? = null): Reply {
        val token = accessToken()
        var reply = request(method, "$api$path", body, "Authorization" to "Bearer $token")
        if (reply.code == 401) {
            reply = request(method, "$api$path", body, "Authorization" to "Bearer ${accessToken(not = token)}")
            if (reply.code == 401) signedOut()
        }
        return reply.orThrow()
    }

    /** Refresh tokens work once, so refreshing is done one at a time and saved at once. */
    private suspend fun accessToken(not: String? = null): String = lock.withLock {
        val saved = prefs.getString(ACCESS, null)
        val fresh = prefs.getLong(EXPIRES, 0) > System.currentTimeMillis() / 1000 + 300
        if (saved != null && saved != not && fresh) return@withLock saved
        val refresh = prefs.getString(REFRESH, null) ?: signedOut()
        val reply = tokenRequest("grant_type" to "refresh_token", "refresh_token" to refresh)
        if (reply.code == 400 || reply.code == 401) signedOut()
        save(reply.orThrow().json())
        prefs.getString(ACCESS, null)!!
    }

    private suspend fun tokenRequest(vararg fields: Pair<String, Any>) =
        request("POST", "$site/oauth/token", Body.form("client_id" to clientId, "client_secret" to clientSecret, *fields))

    private fun save(reply: JSONObject) = prefs.edit(commit = true) {
        putString(ACCESS, reply.getString("access_token"))
        putString(REFRESH, reply.getString("refresh_token"))
        putLong(EXPIRES, reply.getLong("expires_at"))
    }

    private fun signedOut(): Nothing {
        prefs.edit { clear() }
        throw SignInNeeded("Strava was disconnected. Connect it again to send workouts and see your activities.")
    }

    companion object {
        /** Strava allows any link on localhost. Must match the intent filter in the manifest. */
        const val REDIRECT = "strengthlogger://localhost/strava"
        /** An app can only edit activities it can see, and without reading it can't see its own unless they are public. */
        private val SCOPES = listOf("activity:write", "activity:read_all")
        private const val MOST_PAGES = 10
        private const val GRANTED = "granted"
        private const val SPORT = "WeightTraining"
        private const val VISIBILITY = "followers_only"
        private const val ACCESS = "access"
        private const val REFRESH = "refresh"
        private const val EXPIRES = "expires"
        private const val STATE = "state"
    }
}
