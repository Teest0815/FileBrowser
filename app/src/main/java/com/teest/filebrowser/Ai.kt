package com.teest.filebrowser

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

class AiError(message: String) : Exception(message)

/**
 * The cloud AI of the app: NVIDIA's OpenAI-compatible API (build.nvidia.com). The user enters his own key in the settings.
 * Nothing is sent unless a key is set and a feature that needs it is used.
 */
object Ai {
    const val ENDPOINT = "https://integrate.api.nvidia.com/v1/chat/completions"
    const val DEFAULT_VISION = "meta/llama-3.2-11b-vision-instruct"
    const val DEFAULT_TEXT = "meta/llama-3.1-70b-instruct"

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("ai", Context.MODE_PRIVATE)

    fun key(ctx: Context): String = prefs(ctx).getString("key", "")?.trim().orEmpty()
    fun setKey(ctx: Context, v: String) { prefs(ctx).edit().putString("key", v.trim()).apply() }
    fun visionModel(ctx: Context): String = prefs(ctx).getString("vision", null)?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_VISION
    fun setVisionModel(ctx: Context, v: String) { prefs(ctx).edit().putString("vision", v.trim()).apply() }
    fun textModel(ctx: Context): String = prefs(ctx).getString("text", null)?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_TEXT
    fun setTextModel(ctx: Context, v: String) { prefs(ctx).edit().putString("text", v.trim()).apply() }
    /** the user agreed that pictures of the index are sent to the cloud */
    fun indexConsent(ctx: Context): Boolean = prefs(ctx).getBoolean("indexConsent", false)
    fun setIndexConsent(ctx: Context, v: Boolean) { prefs(ctx).edit().putBoolean("indexConsent", v).apply() }

    fun ready(ctx: Context): Boolean = key(ctx).isNotEmpty()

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
    suspend fun ask(ctx: Context, prompt: String, image: Bitmap? = null, maxTokens: Int = 700, temperature: Float = 0.2f): String {
        val key = key(ctx)
        if (key.isEmpty()) throw AiError("Kein NVIDIA-Key eingetragen (Einstellungen → KI).")
        val model = if (image != null) visionModel(ctx) else textModel(ctx)
        val content: Any = if (image == null) prompt else JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", withContext(Dispatchers.Default) { encode(image) })))
        val body = JSONObject().put("model", model).put("max_tokens", maxTokens).put("temperature", temperature.toDouble()).put("stream", false)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content))).toString()
        return gate.withLock {
            var attempt = 0
            while (true) {
                val wait = 1700L - (System.currentTimeMillis() - lastCall)
                if (wait > 0) delay(wait)
                val r = withContext(Dispatchers.IO) { post(key, body, model) }
                lastCall = System.currentTimeMillis()
                if (r.first == 429 && attempt < 2) { attempt++; delay(4000L * attempt); continue }
                return@withLock parse(r.first, r.second, model)
            }
            @Suppress("UNREACHABLE_CODE") ""
        }
    }

    private fun post(key: String, body: String, model: String): Pair<Int, String> = try {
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
            401, 403 -> "Der NVIDIA-Key wurde abgelehnt. Prüfe den Key in den Einstellungen."
            404 -> "Das Modell „$model“ wurde nicht gefunden. Prüfe den Namen in den Einstellungen."
            422 -> "Die API hat die Anfrage abgelehnt" + if (detail.isNotEmpty()) ": $detail" else "."
            429 -> "Zu viele Anfragen. Warte kurz und versuche es noch einmal."
            else -> "API-Fehler $code" + if (detail.isNotEmpty()) ": $detail" else ""
        })
    }
}

/** The settings block for the key and the models. */
@Composable
fun AiSettings() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf(Ai.key(ctx)) }
    var vision by remember { mutableStateOf(Ai.visionModel(ctx)) }
    var text by remember { mutableStateOf(Ai.textModel(ctx)) }
    var show by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Bildsuche, Übersetzen, Auto-Benennen und das Lesen von Scans laufen über deinen NVIDIA-Key (build.nvidia.com). " +
            "Dafür werden Texte und verkleinerte Bilder an NVIDIA gesendet, nur wenn du eine dieser Funktionen benutzt.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(key, { key = it.trim(); Ai.setKey(ctx, key) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("NVIDIA API-Key (nvapi-…)") },
            visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ show = !show }) { Text(if (show) "Verbergen" else "Anzeigen") }
            OutlinedButton({
                busy = true; status = "Teste …"
                scope.launch {
                    status = try {
                        val a = Ai.ask(ctx, "Antworte nur mit dem Wort OK.", maxTokens = 8)
                        val b = Ai.ask(ctx, "Antworte nur mit dem Wort OK.", Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).also { it.eraseColor(android.graphics.Color.WHITE) }, maxTokens = 8)
                        "Funktioniert. Textmodell: ${a.take(20)}, Bildmodell: ${b.take(20)}"
                    } catch (e: AiError) { e.message ?: "Fehler" } catch (e: Exception) { "Fehler: " + (e.message ?: e.javaClass.simpleName) }
                    busy = false
                }
            }, enabled = key.isNotEmpty() && !busy) { Text("Verbindung testen") }
        }
        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall,
            color = if (status.startsWith("Funktioniert")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(vision, { vision = it; Ai.setVisionModel(ctx, it) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Bildmodell") },
            supportingText = { Text("Standard: ${Ai.DEFAULT_VISION}") })
        OutlinedTextField(text, { text = it; Ai.setTextModel(ctx, it) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Textmodell") },
            supportingText = { Text("Standard: ${Ai.DEFAULT_TEXT}") })
    }
}
