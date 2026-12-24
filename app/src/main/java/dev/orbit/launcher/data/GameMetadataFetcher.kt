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

    suspend fun lookup(game: Game, language: String = "en"): GameMetadata? = withContext(Dispatchers.IO) {
        try {
            val title = GameIdentity.canonicalTitle(game.title, game.packageName)
            val steamId = appId(game) ?: sourceOrNull("Steam search") { searchSteam(title) }
            val steam = steamId?.let { id -> sourceOrNull("Steam metadata") { steamMetadata(id, language) } }
            val wikipedia = sourceOrNull("Wikipedia metadata") { wikipediaMetadata(title, language) }
            val englishWikipedia = if (language != "en") sourceOrNull("English Wikipedia fallback") { wikipediaMetadata(title, "en") } else null
            steam?.takeIf { it.description.isNotBlank() || it.screenshots.isNotEmpty() } ?: wikipedia ?: englishWikipedia
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Steam metadata lookup failed for ${game.id}", e)
            null
        }
    }

    private fun appId(game: Game): Int? {
        game.metadataAppId?.let { return it }
        game.steamAppId?.let { return it }
        val path = game.path?.takeIf { it.endsWith(".steam", ignoreCase = true) } ?: return null
        return runCatching { File(path).readText().trim().toInt() }.getOrNull()
    }

    private fun steamMetadata(appId: Int, language: String): GameMetadata? {
        val response = get("https://store.steampowered.com/api/appdetails?appids=$appId&cc=${if (language == "ru") "ru" else "us"}&l=${if (language == "ru") "ru" else "en"}")
        val entry = json.parseToJsonElement(response).jsonObject[appId.toString()]?.jsonObject ?: return null
        if (entry["success"]?.jsonPrimitive?.contentOrNull != "true") return null
        val data = entry["data"]?.jsonObject ?: return null
        return GameMetadata(
            description = cleanHtml(
                data["detailed_description"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: data["short_description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            ),
            screenshots = data["screenshots"]?.jsonArray.orEmpty().mapNotNull { item ->
                val shot = item.jsonObject
                shot["path_thumbnail"]?.jsonPrimitive?.contentOrNull
                    ?: shot["path_full"]?.jsonPrimitive?.contentOrNull
            }.distinct().take(MAX_SCREENSHOTS),
            genres = data["genres"]?.jsonArray.strings("description").take(MAX_GENRES),
            developer = data["developers"]?.jsonArray.strings().take(MAX_DEVELOPERS).joinToString(", "),
            publisher = data["publishers"]?.jsonArray.strings().take(MAX_DEVELOPERS).joinToString(", "),
            releaseDate = data["release_date"]?.jsonObject?.get("date")?.jsonPrimitive?.contentOrNull.orEmpty(),
            features = data["categories"]?.jsonArray.strings("description").take(MAX_FEATURES),
        )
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

    private fun wikipediaMetadata(title: String, language: String): GameMetadata? {
        val term = URLEncoder.encode(title, StandardCharsets.UTF_8.name())
        val body = json.parseToJsonElement(
            get("https://${if (language == "ru") "ru" else "en"}.wikipedia.org/w/api.php?action=query&titles=$term&prop=extracts%7Cpageprops&exintro=1&explaintext=1&format=json"),
        ).jsonObject
        val page = body["query"]?.jsonObject?.get("pages")?.jsonObject?.values?.firstOrNull()?.jsonObject
            ?: return null
        val description = cleanHtml(page["extract"]?.jsonPrimitive?.contentOrNull.orEmpty()).take(MAX_DESCRIPTION_CHARS)
        val entityId = page["pageprops"]?.jsonObject?.get("wikibase_item")?.jsonPrimitive?.contentOrNull
        val properties = entityId?.let { wikidataProperties(it, language) }
        if (description.isBlank() && properties == null) return null
        return GameMetadata(
            description = description,
            genres = properties?.genres.orEmpty().take(MAX_GENRES),
            developer = properties?.developers.orEmpty().take(MAX_DEVELOPERS).joinToString(", "),
            releaseDate = properties?.releaseDate.orEmpty(),
        )
    }

    private data class WikidataProperties(
        val genres: List<String>,
        val developers: List<String>,
        val releaseDate: String,
    )

    private fun wikidataProperties(entityId: String, language: String): WikidataProperties? {
        val entity = json.parseToJsonElement(
            get("https://www.wikidata.org/wiki/Special:EntityData/$entityId.json"),
        ).jsonObject["entities"]?.jsonObject?.get(entityId)?.jsonObject ?: return null
        val claims = entity["claims"]?.jsonObject ?: return null
        fun ids(property: String): List<String> = claims[property]?.jsonArray.orEmpty().mapNotNull { claim ->
            claim.jsonObject["mainsnak"]?.jsonObject?.get("datavalue")?.jsonObject
                ?.get("value")?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
        }
        fun labels(property: String): List<String> {
            val wanted = ids(property).distinct().take(4)
            if (wanted.isEmpty()) return emptyList()
            val result = json.parseToJsonElement(
                get("https://www.wikidata.org/w/api.php?action=wbgetentities&ids=${wanted.joinToString("%7C")}&props=labels&languages=$language%7Cen&format=json"),
            ).jsonObject["entities"]?.jsonObject ?: return emptyList()
            return wanted.mapNotNull { id ->
                val labels = result[id]?.jsonObject?.get("labels")?.jsonObject ?: return@mapNotNull null
                (labels[language] ?: labels["en"])?.jsonObject
                    ?.get("value")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            }
        }
        val release = claims["P577"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("mainsnak")?.jsonObject?.get("datavalue")?.jsonObject?.get("value")
            ?.jsonObject?.get("time")?.jsonPrimitive?.contentOrNull
            ?.removePrefix("+")?.take(10).orEmpty()
        return WikidataProperties(labels("P136"), labels("P178"), release)
    }

    private fun get(url: String): String {
        val request = Request.Builder().url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "OrbitLauncher/0.8 (Android game metadata)")
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Steam returned HTTP ${response.code}")
            return response.body?.string() ?: error("Steam returned an empty response")
        }

    }

    private fun <T> sourceOrNull(source: String, block: () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "$source lookup failed", e)
        null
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
        const val MAX_SCREENSHOTS = 8
        const val MAX_GENRES = 5
        const val MAX_DEVELOPERS = 3
        const val MAX_FEATURES = 8
    }
}
