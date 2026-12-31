package com.teest.filebrowser.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import com.teest.filebrowser.kit.Kit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

class AiError(message: String) : Exception(message)

/** NVIDIA's OpenAI-compatible API (build.nvidia.com) with the user's own key. Nothing is sent unless a key is set. */
object Ai {
    const val ENDPOINT = "https://integrate.api.nvidia.com/v1/chat/completions"
    const val DEFAULT_VISION = "meta/llama-3.2-11b-vision-instruct"
    const val DEFAULT_TEXT = "meta/llama-3.1-70b-instruct"

    private fun prefs() = Kit.app.getSharedPreferences("ai", Context.MODE_PRIVATE)

    fun key(): String = prefs().getString("key", "")?.trim().orEmpty()
    fun setKey(v: String) { prefs().edit().putString("key", v.trim()).apply() }
    fun visionModel(): String = prefs().getString("vision", null)?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_VISION
    fun setVisionModel(v: String) { prefs().edit().putString("vision", v.trim()).apply() }
    fun textModel(): String = prefs().getString("text", null)?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_TEXT
    fun setTextModel(v: String) { prefs().edit().putString("text", v.trim()).apply() }
    /** the user agreed that pictures of the index are sent to the cloud */
    fun indexConsent(): Boolean = prefs().getBoolean("indexConsent", false)
    fun setIndexConsent(v: Boolean) { prefs().edit().putBoolean("indexConsent", v).apply() }

    fun ready(): Boolean = key().isNotEmpty()

    // the free API allows only a few requests per minute: one at a time, with a pause in between
    private val gate = Mutex()
    private var lastCall = 0L

    /** JPEG as a data URI, small enough for the API's inline limit (about 180 000 characters). */
    private fun encode(src: Bitmap): String {
        var scale = minOf(1f, 1280f / maxOf(src.width, src.height))
        var q = 78
        while (true) {
            val w = (src.width * scale).toInt().coerceAtLeast(32); val h = (src.height * scale).toInt().coerceAtLeast(32)
            val b = if (scale < 1f) Bitmap.createScaledBitmap(src, w, h, true) else src
            val bo = ByteArrayOutputStream()
            b.compress(Bitmap.CompressFormat.JPEG, q, bo)
            if (b !== src) b.recycle()
            val s = Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP)
            if (s.length <= 170_000 || (scale < 0.25f && q <= 45)) return "data:image/jpeg;base64,$s"
            scale *= 0.8f; q = (q - 8).coerceAtLeast(45)
        }
    }

    /** Asks the model. With [image] the vision model is used, otherwise the text model. Throws [AiError] with a readable message. */
    suspend fun ask(prompt: String, image: Bitmap? = null, maxTokens: Int = 700, temperature: Float = 0.2f): String {
        val key = key()
        if (key.isEmpty()) throw AiError("Kein NVIDIA-Key eingetragen.")
        val model = if (image != null) visionModel() else textModel()
        val content: Any = if (image == null) prompt else JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", withContext(Dispatchers.Default) { encode(image) })))
        val body = JSONObject().put("model", model).put("max_tokens", maxTokens).put("temperature", temperature.toDouble()).put("stream", false)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content))).toString()
        return gate.withLock {
            var attempt = 0
            var result: String? = null
            while (result == null) {
                val wait = 1700L - (System.currentTimeMillis() - lastCall)
                if (wait > 0) delay(wait)
                val r = withContext(Dispatchers.IO) { post(key, body) }
                lastCall = System.currentTimeMillis()
                if (r.first == 429 && attempt < 2) { attempt++; delay(4000L * attempt); continue }
                result = parse(r.first, r.second, model)
            }
            result!!
        }
    }

    private fun post(key: String, body: String): Pair<Int, String> = try {
        val c = URL(ENDPOINT).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 20_000; c.readTimeout = 90_000; c.doOutput = true
        c.setRequestProperty("Authorization", "Bearer $key")
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("Accept", "application/json")
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        code to text
    } catch (e: java.io.IOException) {
        -1 to (e.message ?: "")
    }

    private fun parse(code: Int, text: String, model: String): String {
        if (code in 200..299) {
            return runCatching {
                JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
            }.getOrElse { throw AiError("Unerwartete Antwort der API.") }
        }
        val detail = runCatching { JSONObject(text).let { it.optString("detail").ifBlank { it.optJSONObject("error")?.optString("message").orEmpty() } } }.getOrDefault("").take(160)
        throw AiError(when (code) {
            -1 -> "Keine Verbindung zur NVIDIA-API. Ist das Gerät online?"
            401, 403 -> "Der NVIDIA-Key wurde abgelehnt. Prüfe den Key in diesem Plugin."
            404 -> "Das Modell „$model“ wurde nicht gefunden. Prüfe den Namen."
            422 -> "Die API hat die Anfrage abgelehnt" + if (detail.isNotEmpty()) ": $detail" else "."
            429 -> "Zu viele Anfragen. Warte kurz und versuche es noch einmal."
            else -> "API-Fehler $code" + if (detail.isNotEmpty()) ": $detail" else ""
        })
    }
}
