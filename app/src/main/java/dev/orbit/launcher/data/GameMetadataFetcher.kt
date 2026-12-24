package dev.orbit.launcher.data

import android.text.Html
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Steam's public store endpoints provide descriptions and screenshots without an API key.
 * Search results are accepted only for an exact normalized title match to avoid wrong-game data.
 */
class GameMetadataFetcher {
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun lookup(game: Game): GameMetadata? = withContext(Dispatchers.IO) {
        try {
            val appId = appId(game) ?: searchSteam(game.title) ?: return@withContext null
            val response = get("https://store.steampowered.com/api/appdetails?appids=$appId&cc=us&l=en")
            val entry = json.parseToJsonElement(response).jsonObject[appId.toString()]?.jsonObject
                ?: return@withContext null
            if (entry["success"]?.jsonPrimitive?.contentOrNull != "true") return@withContext null
            val data = entry["data"]?.jsonObject ?: return@withContext null
            GameMetadata(
                description = cleanHtml(
                    data["short_description"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        ?: data["detailed_description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                ).take(MAX_DESCRIPTION_CHARS),
                screenshots = data["screenshots"]?.jsonArray.orEmpty().mapNotNull { item ->
                    val shot = item.jsonObject
                    shot["path_thumbnail"]?.jsonPrimitive?.contentOrNull
                        ?: shot["path_full"]?.jsonPrimitive?.contentOrNull
                }.distinct().take(MAX_SCREENSHOTS),
                genres = data["genres"]?.jsonArray.strings("description").take(MAX_GENRES),
                developer = data["developers"]?.jsonArray.strings().take(MAX_DEVELOPERS).joinToString(", "),
                releaseDate = data["release_date"]?.jsonObject?.get("date")?.jsonPrimitive?.contentOrNull.orEmpty(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Steam metadata lookup failed for ${game.id}", e)
            null
        }
    }

    private fun appId(game: Game): Int? {
        game.steamAppId?.let { return it }
        val path = game.path?.takeIf { it.endsWith(".steam", ignoreCase = true) } ?: return null
        return runCatching { File(path).readText().trim().toInt() }.getOrNull()
    }

    private fun searchSteam(title: String): Int? {
        val term = URLEncoder.encode(title, StandardCharsets.UTF_8.name())
        val response = get("https://store.steampowered.com/api/storesearch/?term=$term&l=en&cc=us")
        val results = json.parseToJsonElement(response).jsonObject["items"]?.jsonArray ?: return null
        val wanted = normalize(title)
        return results.asSequence().mapNotNull { item ->
            val result = item.jsonObject
            val name = result["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            if (normalize(name) != wanted) return@mapNotNull null
            result["id"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        }.firstOrNull()
    }

    private fun get(url: String): String {
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Steam returned HTTP ${response.code}")
            return response.body?.string() ?: error("Steam returned an empty response")
        }
    }

    private fun cleanHtml(value: String): String =
        Html.fromHtml(value, Html.FROM_HTML_MODE_COMPACT).toString()
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun normalize(value: String): String =
        value.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")

    private fun JsonArray?.strings(key: String? = null): List<String> = this.orEmpty().mapNotNull { item ->
        val value = if (key == null) item else (item as? JsonObject)?.get(key)
        value?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    }

    private companion object {
        const val TAG = "OrbitGameMetadata"
        const val MAX_DESCRIPTION_CHARS = 1200
        const val MAX_SCREENSHOTS = 8
        const val MAX_GENRES = 5
        const val MAX_DEVELOPERS = 3
    }
}
