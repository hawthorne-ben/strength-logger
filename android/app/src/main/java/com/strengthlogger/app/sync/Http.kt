package com.strengthlogger.app.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** The service answered, but not with what we wanted. */
class ApiError(val code: Int, message: String) : IOException(message) {
    val temporary get() = code == 408 || code == 429 || code >= 500
}

/** The user has to connect the account again. */
class SignInNeeded(message: String) : IOException(message)

class Reply(val code: Int, val bytes: ByteArray) {
    val text get() = bytes.decodeToString()
    fun json() = JSONObject(text)
    fun list() = JSONArray(text).objects()
    fun orThrow() = if (code in 200..299) this else throw ApiError(code, "$code: ${text.take(200)}")
}

fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }

class Body(val type: String, val bytes: ByteArray) {
    companion object {
        fun json(value: JSONObject) = Body("application/json; charset=UTF-8", value.toString().toByteArray())

        fun form(vararg fields: Pair<String, Any>) = Body(
            "application/x-www-form-urlencoded",
            fields.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode("$v", "UTF-8")}" }.toByteArray(),
        )

        /** Each part is its headers and its content. */
        fun multipart(kind: String, parts: List<Pair<String, ByteArray>>): Body {
            val boundary = "strength-logger-7d91b4c2"
            val out = ByteArrayOutputStream()
            for ((headers, content) in parts) {
                out.write("--$boundary\r\n$headers\r\n\r\n".toByteArray())
                out.write(content)
                out.write("\r\n".toByteArray())
            }
            out.write("--$boundary--\r\n".toByteArray())
            return Body("multipart/$kind; boundary=$boundary", out.toByteArray())
        }
    }
}

suspend fun request(method: String, url: String, body: Body? = null, vararg headers: Pair<String, String>): Reply =
    withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", body.type)
                connection.setFixedLengthStreamingMode(body.bytes.size)
                connection.outputStream.use { it.write(body.bytes) }
            }
            val code = connection.responseCode
            val stream = if (code >= 400) connection.errorStream else connection.inputStream
            Reply(code, stream?.use { it.readBytes() } ?: ByteArray(0))
        } finally {
            connection.disconnect()
        }
    }
