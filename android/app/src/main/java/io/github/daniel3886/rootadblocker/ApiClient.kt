package io.github.daniel3886.rootadblocker

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Talks to the backend's REST API on this device. */
class ApiClient(private val port: Int) {

    class ApiException(message: String) : IOException(message)

    data class Stats(val blocklistSize: Int, val totalQueries: Long, val blocked: Long)

    data class QueryEntry(val domain: String, val clientIp: String, val blocked: Boolean, val timestamp: String)

    data class Rule(val id: Long, val domain: String, val type: String) {
        val isBlock: Boolean get() = type == "BLOCK"
    }

    suspend fun stats(): Stats = request("GET", "/api/stats") { body ->
        val o = JSONObject(body)
        Stats(o.getInt("staticBlocklistSize"), o.getLong("totalQueriesLogged"), o.getLong("totalBlocked"))
    }

    suspend fun logs(): List<QueryEntry> = request("GET", "/api/logs") { body ->
        JSONArray(body).objects().map {
            QueryEntry(
                domain = it.optString("domain"),
                clientIp = it.optString("clientIp"),
                blocked = it.optBoolean("blocked"),
                timestamp = it.opt("timestamp")?.toString().orEmpty(),
            )
        }
    }

    suspend fun rules(): List<Rule> = request("GET", "/api/rules") { body ->
        JSONArray(body).objects().map(::parseRule).sortedBy { it.domain }
    }

    suspend fun addRule(domain: String, block: Boolean): Rule {
        val path = if (block) "/api/rules/block" else "/api/rules/allow"
        return request("POST", path, JSONObject().put("domain", domain).toString()) { parseRule(JSONObject(it)) }
    }

    suspend fun deleteRule(id: Long) {
        request("DELETE", "/api/rules/$id") { }
    }

    suspend fun reloadBlocklist(): Int = request("POST", "/api/blocklist/reload") {
        JSONObject(it).getInt("staticBlocklistSize")
    }

    private fun parseRule(o: JSONObject) = Rule(o.getLong("id"), o.getString("domain"), o.getString("type"))

    private suspend fun <T> request(
        method: String,
        path: String,
        body: String? = null,
        parse: (String) -> T,
    ): T = withContext(Dispatchers.IO) {
        val conn = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 2_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw ApiException(errorMessage(code, text))
            try {
                parse(text)
            } catch (e: JSONException) {
                throw ApiException("Unexpected response from $path: ${e.message}")
            }
        } finally {
            conn.disconnect()
        }
    }

    /** Errors come back as problem details; show their "detail" when there is one. */
    private fun errorMessage(code: Int, body: String): String {
        val detail = try {
            JSONObject(body).optString("detail")
        } catch (e: JSONException) {
            ""
        }
        return detail.ifBlank { "HTTP $code" }
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
}
