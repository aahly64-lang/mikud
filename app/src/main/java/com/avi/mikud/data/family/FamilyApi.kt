package com.avi.mikud.data.family

import com.avi.mikud.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/** Result of a call to the family server. [error] is a short code ("offline", "auth", "bad_code", …). */
data class FamilyResult(val body: JsonObject?, val error: String?) {
    val ok get() = error == null && body != null
    fun str(key: String): String? = (body?.get(key) as? JsonPrimitive)?.contentOrNull
    fun obj(key: String): JsonObject? = body?.get(key) as? JsonObject
}

/**
 * The parent-mode server: a Google Apps Script web app (backend/Code.gs) in the parent's Google account.
 * Plain HTTPS + JSON; Apps Script answers a POST with a redirect to the result, which is followed.
 */
@Singleton
class FamilyApi @Inject constructor() {
    val configured: Boolean get() = BuildConfig.FAMILY_URL.isNotBlank()

    suspend fun call(op: String, vararg args: Pair<String, Any?>): FamilyResult = withContext(Dispatchers.IO) {
        if (!configured) return@withContext FamilyResult(null, "not_configured")
        val payload = buildJsonObject {
            put("op", JsonPrimitive(op))
            for ((k, v) in args) when (v) {
                null -> {}
                is JsonElement -> put(k, v)
                is Number -> put(k, JsonPrimitive(v))
                is Boolean -> put(k, JsonPrimitive(v))
                else -> put(k, JsonPrimitive(v.toString()))
            }
        }.toString()
        runCatching {
            val c = (URL(BuildConfig.FAMILY_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; doOutput = true; instanceFollowRedirects = true
                connectTimeout = 15_000; readTimeout = 30_000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            c.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            var conn = c
            // Apps Script replies 302 → script.googleusercontent.com; follow it with a GET if the platform didn't.
            var hops = 0
            while (conn.responseCode in 301..303 && hops++ < 3) {
                val next = conn.getHeaderField("Location") ?: break
                conn = (URL(next).openConnection() as HttpURLConnection).apply { connectTimeout = 15_000; readTimeout = 30_000 }
            }
            val text = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            val json = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
                ?: return@runCatching FamilyResult(null, "server")
            val err = json["error"]?.jsonPrimitive?.contentOrNull
            FamilyResult(json, err)
        }.getOrElse { e -> android.util.Log.w("MikudFamily", "$op failed", e); FamilyResult(null, "offline") }
    }
}
