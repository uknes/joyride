package inc.`fun`.joyride.plan

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * Transport for official Sign in with ChatGPT OSS plan usage.
 * Intentionally independent of the legacy SkyDive login and signaling.
 * Uses a dedicated SIWC grant.
 * No action execution or legacy token fallback exists here.
 */
internal class PlanResponses(private val credential: () -> Grant) {
    internal class Grant(private val accessToken: String, scopes: Set<String>) {
        init {
            require(accessToken.isNotBlank())
            require("chatgpt.tokens.use.direct" in scopes && "resource.invoke" in scopes)
        }
        internal fun authorization() = "Bearer $accessToken"
    }
    data class Model(val slug: String, val displayName: String)
    internal class HttpError(val status: Int) : IOException("ChatGPT plan request failed (HTTP $status)")

    @Volatile private var active: HttpsURLConnection? = null
    fun cancel() { active?.disconnect() }
    private fun connect(path: String, method: String): HttpsURLConnection =
        (URL("https://api.openai.com/v1/$path").openConnection() as HttpsURLConnection).apply {
            active = this
            requestMethod = method
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 120_000
            setRequestProperty("Authorization", credential().authorization())
            setRequestProperty("Accept", if (method == "POST") "text/event-stream" else "application/json")
        }

    /** Server-defined ordering and visibility; never hardcode entitlement to an Instant model. */
    fun models(): List<Model> {
        val c = connect("models", "GET")
        try {
            if (c.responseCode != 200) throw HttpError(c.responseCode)
            val body = c.inputStream.bufferedReader().use { JSONObject(it.readText()) }
            return parseModels(body)
        } finally {
            c.disconnect()
        }
    }

    /** Blocking IO. Call from an IO dispatcher. Conversation state belongs to the client. */
    fun respond(model: String, input: JSONArray, onDelta: (String) -> Unit): String {
        val c = connect("responses", "POST")
        try {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            val payload = request(model, input).put("instructions", Phone.prompt).toString().toByteArray(Charsets.UTF_8)
            c.setFixedLengthStreamingMode(payload.size)
            c.outputStream.use { it.write(payload) }
            if (c.responseCode != 200) throw HttpError(c.responseCode)
            return c.inputStream.bufferedReader(Charsets.UTF_8).use { readResponse(it, onDelta) }
        } finally {
            c.disconnect()
        }
    }

    companion object {
        internal fun parseModels(body: JSONObject): List<Model> = buildList {
            val items = body.getJSONArray("models")
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                if (item.optString("visibility") == "list") add(Model(item.getString("slug"), item.getString("display_name")))
            }
        }

        internal fun request(model: String, input: JSONArray): JSONObject {
            require(model.isNotBlank())
            require(input.length() > 0)
            return JSONObject().put("model", model).put("input", input)
                .put("store", false).put("stream", true)
        }

        /** Accept success only after the terminal completed event, not partial streamed text. */
        internal fun readResponse(reader: BufferedReader, onDelta: (String) -> Unit): String {
            val answer = StringBuilder()
            val data = StringBuilder()
            fun dispatch(): Boolean {
                if (data.isEmpty()) return false
                val raw = data.toString()
                data.setLength(0)
                if (raw == "[DONE]") return false
                val event = JSONObject(raw)
                when (event.optString("type")) {
                    "response.output_text.delta" -> {
                        val delta = event.getString("delta")
                        answer.append(delta)
                        onDelta(delta)
                    }
                    "response.completed" -> return true
                    "response.failed", "response.incomplete", "error" ->
                        throw IOException(if (event.toString().contains("usage_limit")) "ChatGPT plan limit reached" else "Response interrupted")
                }
                return false
            }
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) {
                    if (dispatch()) return answer.toString()
                } else if (line.startsWith("data:")) {
                    if (data.isNotEmpty()) data.append('\n')
                    data.append(line.removePrefix("data:").removePrefix(" "))
                    if (data.length > 2_000_000) throw IOException("Response event too large")
                }
            }
            if (dispatch()) return answer.toString()
            throw IOException("ChatGPT response stream ended before completion")
        }
    }
}
