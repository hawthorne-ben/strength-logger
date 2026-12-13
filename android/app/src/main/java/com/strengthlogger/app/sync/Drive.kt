package com.strengthlogger.app.sync

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant
import java.util.concurrent.ExecutionException

interface DriveAuth {
    /** [consent] has to be shown to the user first if there is no [token]. */
    class Answer(val token: String?, val consent: PendingIntent?)

    suspend fun ask(): Answer
    suspend fun forget(token: String)
}

/** Play services remembers the user's consent, so there are no keys to store. */
class GoogleAuth(private val context: Context) : DriveAuth {
    // Only gives access to files this app made itself.
    private val scopes = listOf(Scope("https://www.googleapis.com/auth/drive.file"))

    override suspend fun ask(): DriveAuth.Answer {
        val request = AuthorizationRequest.builder().setRequestedScopes(scopes).build()
        val result = Identity.getAuthorizationClient(context).authorize(request).result()
        return if (result.hasResolution()) DriveAuth.Answer(null, result.pendingIntent) else DriveAuth.Answer(result.accessToken, null)
    }

    override suspend fun forget(token: String) {
        Identity.getAuthorizationClient(context).clearToken(ClearTokenRequest.builder().setToken(token).build()).result()
    }

    private suspend fun <T> Task<T>.result(): T = withContext(Dispatchers.IO) {
        try {
            Tasks.await(this@result)
        } catch (e: ExecutionException) {
            val code = (e.cause as? ApiException)?.statusCode
            throw when (code) {
                CommonStatusCodes.DEVELOPER_ERROR -> SignInNeeded(NOT_REGISTERED)
                null, CommonStatusCodes.NETWORK_ERROR, CommonStatusCodes.TIMEOUT -> IOException("Couldn't reach Google.", e)
                else -> SignInNeeded("Google sign-in failed (${CommonStatusCodes.getStatusCodeString(code)}).")
            }
        }
    }

    companion object {
        private const val NOT_REGISTERED =
            "Google doesn't recognise this app. See “Connecting Strava and Google Drive” in the README."

        /** Why Google's own screen came back without a yes. Going back and an unknown app look the same without this. */
        fun failure(context: Context, data: Intent?): String = try {
            Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
            "Google Drive wasn't connected."
        } catch (e: ApiException) {
            when {
                e.statusCode == CommonStatusCodes.DEVELOPER_ERROR || "UNREGISTERED" in e.message.orEmpty() -> NOT_REGISTERED
                data == null || e.statusCode == CommonStatusCodes.CANCELED -> "Google Drive wasn't connected."
                else -> "Google Drive wasn't connected (${e.message}). If this is the first time, check the setup in the README."
            }
        }
    }
}

/** The few Drive calls needed to keep one file up to date. https://developers.google.com/workspace/drive/api/reference/rest/v3 */
class Drive(private val auth: DriveAuth, private val site: String = "https://www.googleapis.com") {
    class Found(val id: String, val modifiedAt: Long)

    /** The newest backup this app has made, on this phone or an earlier one. */
    suspend fun find(): Found? {
        val query = URLEncoder.encode("name = '$FILE' and trashed = false", "UTF-8")
        val files = call("GET", "/drive/v3/files?q=$query&orderBy=modifiedTime%20desc&pageSize=1&fields=files(id,modifiedTime)")
            .json().getJSONArray("files")
        return files.optJSONObject(0)?.let { Found(it.getString("id"), Instant.parse(it.getString("modifiedTime")).epochSecond) }
    }

    /** Puts a new file in a folder of its own, and returns its id. */
    suspend fun create(content: ByteArray): String {
        val folder = call(
            "POST", "/drive/v3/files?fields=id",
            Body.json(JSONObject().put("name", FOLDER).put("mimeType", "application/vnd.google-apps.folder")),
        ).json().getString("id")
        val about = JSONObject().put("name", FILE).put("parents", JSONArray(listOf(folder)))
        val body = Body.multipart(
            "related",
            listOf(
                "Content-Type: application/json; charset=UTF-8" to about.toString().toByteArray(),
                "Content-Type: $TYPE" to content,
            ),
        )
        return call("POST", "/upload/drive/v3/files?uploadType=multipart&fields=id", body).json().getString("id")
    }

    /** Drive keeps the earlier versions for a while. Returns false if the file has been deleted. */
    suspend fun update(id: String, content: ByteArray): Boolean = try {
        // Sent as a POST because Java's own HTTP client, which the tests use, has no PATCH.
        val path = "/upload/drive/v3/files/$id?uploadType=media&fields=id,trashed"
        !call("POST", path, Body(TYPE, content), "X-HTTP-Method-Override" to "PATCH").json().optBoolean("trashed")
    } catch (e: ApiError) {
        if (e.code == 404) false else throw e
    }

    suspend fun download(id: String): ByteArray = call("GET", "/drive/v3/files/$id?alt=media").bytes

    private suspend fun call(method: String, path: String, body: Body? = null, vararg headers: Pair<String, String>): Reply {
        suspend fun send(token: String) = request(method, "$site$path", body, "Authorization" to "Bearer $token", *headers)
        val token = token()
        val reply = send(token)
        if (reply.code != 401) return reply.orThrow()
        auth.forget(token)
        return send(token()).orThrow()
    }

    private suspend fun token() = auth.ask().token ?: throw SignInNeeded("Google Drive was disconnected. Connect it again to keep backing up.")

    private companion object {
        const val FOLDER = "Strength Logger"
        const val FILE = "strength.db"
        const val TYPE = "application/vnd.sqlite3"
    }
}
