package com.sidra.fox.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Free SearXNG client. Discovers public instances when no custom endpoint is configured. */
class FreeWebSearch {
    data class Result(val title: String, val url: String, val content: String)

    @Volatile private var discovered: List<String> = emptyList()
    @Volatile private var discoveryAt: Long = 0L

    suspend fun search(baseUrl: String, query: String): List<Result> = withContext(Dispatchers.IO) {
        require(query.isNotBlank() && query.length <= 500) { "عبارة البحث غير صالحة." }
        val custom = baseUrl.trim().trimEnd('/')
        if (custom.isNotEmpty()) {
            require(custom.startsWith("https://", true)) { "عنوان خادم البحث يجب أن يبدأ بـ https://" }
        }

        // Try the user's preferred endpoint first, but never let one dead public server block search.
        val candidates = (listOf(custom).filter { it.isNotBlank() } + discoverInstances())
            .distinct().take(9)
        if (candidates.isEmpty()) throw IllegalStateException("تعذر العثور على مصدر بحث مجاني متاح حالياً.")
        var lastError: Exception? = null
        for (candidate in candidates) {
            try {
                val results = searchInstance(candidate, query)
                if (results.isNotEmpty()) return@withContext results
            } catch (error: Exception) {
                lastError = error
            }
        }
        throw IllegalStateException(
            if (lastError != null) "مصادر البحث المجانية غير متاحة حالياً. حاول لاحقاً أو تحقق من اتصال الإنترنت."
            else "لم تُرجع مصادر البحث نتائج لهذا السؤال."
        )
    }

    private fun discoverInstances(): List<String> {
        val now = System.currentTimeMillis()
        if (discovered.isNotEmpty() && now - discoveryAt < 30 * 60 * 1000L) return discovered
        val found = LinkedHashSet<String>()
        runCatching {
            val connection = (URL("https://searx.space/data/instances.json").openConnection() as HttpURLConnection).apply {
                connectTimeout = 4_500
                readTimeout = 5_500
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
                instanceFollowRedirects = true
            }
            try {
                if (connection.responseCode in 200..299) {
                    val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    if (body.length <= 3_000_000) {
                        val instances = JSONObject(body).optJSONObject("instances")
                        if (instances != null) {
                            val ranked = instances.keys().asSequence().mapNotNull { host ->
                                val item = instances.optJSONObject(host) ?: return@mapNotNull null
                                val url = item.optJSONObject("http")?.optString("url").orEmpty().trimEnd('/')
                                val network = item.optString("network_type", "")
                                val error = item.optString("error", "")
                                if (url.startsWith("https://") && network.equals("normal", true) && error.isBlank()) url else null
                            }.take(30).toList()
                            found.addAll(ranked)
                        }
                    }
                }
            } finally { connection.disconnect() }
        }
        // Conservative public fallbacks; discovery is preferred and the list is rotated by availability.
        found.addAll(listOf(
            "https://search.sapti.me",
            "https://searx.tiekoetter.com",
            "https://search.bus-hit.me",
            "https://search.ononoki.org"
        ))
        discovered = found.toList()
        discoveryAt = now
        return discovered
    }

    private fun searchInstance(base: String, query: String): List<Result> {
        val normalized = URL(base)
        require(normalized.protocol == "https" && normalized.host.isNotBlank()) { "عنوان مصدر البحث غير صالح." }
        val encoded = URLEncoder.encode(query.take(300), Charsets.UTF_8.name())
        val endpoint = URL(base.trimEnd('/') + "/search?q=" + encoded + "&format=json&language=ar")
        val connection = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5_000
            readTimeout = 8_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "SidraFox/2.2.0 (Android; privacy-respecting public search client)")
            instanceFollowRedirects = true
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            require(body.length <= 1_500_000) { "استجابة البحث تجاوزت الحد الآمن." }
            val array = JSONObject(body).optJSONArray("results") ?: return emptyList()
            val output = ArrayList<Result>(6)
            val seen = HashSet<String>()
            for (index in 0 until minOf(array.length(), 30)) {
                val item = array.optJSONObject(index) ?: continue
                val title = item.optString("title").trim().take(180)
                val link = item.optString("url").trim()
                val snippet = item.optString("content").trim().take(500)
                val parsed = runCatching { URL(link) }.getOrNull() ?: continue
                if (parsed.protocol != "https" || title.isBlank() || !seen.add(link)) continue
                output += Result(title, link, snippet)
                if (output.size == 6) break
            }
            return output
        } finally { connection.disconnect() }
    }
}
