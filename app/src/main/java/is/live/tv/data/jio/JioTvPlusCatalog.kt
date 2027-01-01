package `is`.live.tv.data.jio

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class JioTvPlusEntry(
    val number: Int,
    val jioId: String,
    val contentId: String,
    val name: String,
    val language: String,
    val category: String,
    val isHd: Boolean,
    val isPremium: Boolean = false,
    val thumbnail: String = ""
)

class JioTvPlusCatalog(val entries: List<JioTvPlusEntry>) {
    private val byJioId: Map<String, JioTvPlusEntry>
    private val byNumber: Map<Int, JioTvPlusEntry>
    private val byCanonKey: Map<String, JioTvPlusEntry>
    private val byBaseKey: Map<String, JioTvPlusEntry>
    private val byBareKey: Map<String, JioTvPlusEntry>

    init {
        val idMap = HashMap<String, JioTvPlusEntry>(entries.size)
        val numMap = HashMap<Int, JioTvPlusEntry>(entries.size)
        val canonMap = HashMap<String, JioTvPlusEntry>(entries.size)
        val baseMap = HashMap<String, JioTvPlusEntry>(entries.size)
        val bareMap = HashMap<String, JioTvPlusEntry>(entries.size)

        for (e in entries.sortedBy { it.number }) {
            numMap.putIfAbsent(e.number, e)
            if (e.jioId.isNotBlank()) idMap.putIfAbsent(e.jioId, e)
            val ck = ChannelCatalogMerger.canonicalKey(e.name)
            if (ck.isNotEmpty()) {
                canonMap.putIfAbsent(ck, e)
                val bk = stripQualityKey(ck)
                if (bk.isNotEmpty()) {
                    baseMap.putIfAbsent(bk, e)
                    val bare = stripNetworkSuffixKey(bk)
                    if (bare.isNotEmpty()) {
                        bareMap.putIfAbsent(bare, e)
                    }
                }
            }
        }
        byJioId = idMap
        byNumber = numMap
        byCanonKey = canonMap
        byBaseKey = baseMap
        byBareKey = bareMap
    }

    fun isEmpty(): Boolean = entries.isEmpty()

    fun findByNumber(number: Int): JioTvPlusEntry? = byNumber[number]

    fun findByJioId(jioId: String): JioTvPlusEntry? {
        val trimmed = jioId.trim()
        if (trimmed.isEmpty() || !trimmed.all { it.isDigit() }) return null
        return byJioId[trimmed]
    }

    /**
     * Matches a channel against the official JioTV+ catalog in priority order:
     * 1. Exact numeric `jio_id` (`extId`)
     * 2. Exact canonical key (preserves SD vs HD when both exist in JioTV+)
     * 3. Quality-stripped base canonical key (maps e.g. "Sony MAX" SD -> "Sony MAX HD" 312,
     *    "Sony MAX 2 HD" -> "Sony MAX 2" 355 when JioTV+ only carries one tier)
     */
    fun match(jioChannelId: String, name: String): JioTvPlusEntry? {
        if (entries.isEmpty()) return null
        findByJioId(jioChannelId)?.let { return it }
        val ck = ChannelCatalogMerger.canonicalKey(name)
        if (ck.isEmpty()) return null
        byCanonKey[ck]?.let { return it }
        val bk = stripQualityKey(ck)
        if (bk.isNotEmpty()) {
            byBaseKey[bk]?.let { return it }
            val bare = stripNetworkSuffixKey(bk)
            if (bare.length >= 3) {
                // Only match bare key if we didn't confuse e.g. "SET" with "SET" or "DD" with "DD"
                byBareKey[bare]?.let { return it }
            }
        }
        return null
    }

    companion object {
        const val ASSET_FILE = "jiotvplus_channels.json"
        const val CACHE_FILE = "jiotvplus_channels_cache.json"
        const val REFRESH_INTERVAL_MS = 14L * 24L * 60L * 60L * 1000L // once every 14 days
        private const val MIN_VALID_CHANNEL_COUNT = 500

        private const val API_URL = "https://api-jiotvplus.media.jio.com/metadata/v2/livechannels"
        private const val HEADER_SIGNATURE = "h4031k04cf9"
        private const val HEADER_PAGE = "Metadata"
        private const val HEADER_FEATURE_CODE = "ce1eb674jdkc"
        private const val HEADER_PLATFORM = "smartandroidtv"

        private val TEST_ENTRY_REGEX = Regex("^(plus\\s*test\\s*\\d*(\\s*hd)?|test\\s*tv\\+?)$", RegexOption.IGNORE_CASE)
        private val QUALITY_KEY_SUFFIX_REGEX = Regex("(?:hdplus|uhd|fhd|hd|sd|4k)$")
        private val NETWORK_KEY_SUFFIX_REGEX = Regex("(?:channel|tv)$")

        val EMPTY = JioTvPlusCatalog(emptyList())

        @Volatile
        private var cached: JioTvPlusCatalog? = null

        fun stripQualityKey(canonicalKey: String): String =
            canonicalKey.replace(QUALITY_KEY_SUFFIX_REGEX, "").ifEmpty { canonicalKey }

        fun stripNetworkSuffixKey(baseKey: String): String =
            baseKey.replace(NETWORK_KEY_SUFFIX_REGEX, "").ifEmpty { baseKey }

        fun isTestChannelName(name: String): Boolean =
            TEST_ENTRY_REGEX.matches(name.trim())

        fun normalizeCategory(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return "Others"
            return if (trimmed.equals("Business News", ignoreCase = true)) "Business" else trimmed
        }

        fun normalizeLanguage(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return "Others"
            return if (trimmed.equals("Chattisgarhi", ignoreCase = true)) "Chhattisgarhi" else trimmed
        }

        fun getCachedOrLoad(context: Context): JioTvPlusCatalog {
            cached?.let { if (!it.isEmpty()) return it }
            return synchronized(this) {
                cached?.takeIf { !it.isEmpty() } ?: loadFromDiskOrAsset(
                    filesDir = context.filesDir,
                    openAsset = { context.assets.open(ASSET_FILE).bufferedReader(Charsets.UTF_8).use { it.readText() } }
                ).also { cached = it }
            }
        }

        fun loadFromDiskOrAsset(
            filesDir: File,
            openAsset: () -> String
        ): JioTvPlusCatalog {
            val cacheFile = File(filesDir, CACHE_FILE)
            if (cacheFile.exists() && cacheFile.length() > 1024L) {
                val fromCache = runCatching { parseCompactJson(cacheFile.readText(Charsets.UTF_8)) }.getOrNull()
                if (fromCache != null && fromCache.entries.size >= MIN_VALID_CHANNEL_COUNT) {
                    return fromCache
                }
            }
            val fromAsset = runCatching { parseCompactJson(openAsset()) }.getOrNull()
            return fromAsset ?: EMPTY
        }

        fun shouldRefresh(nowMs: Long, lastRefreshMs: Long): Boolean =
            lastRefreshMs <= 0L || (nowMs - lastRefreshMs) >= REFRESH_INTERVAL_MS

        /**
         * Refreshes the JioTV+ catalog from the public unauthenticated metadata endpoint.
         * Never attaches account tokens. Returns the newly parsed catalog on success, or null
         * on failure (leaving any existing cached/bundled file untouched).
         */
        fun refreshFromApi(filesDir: File, timeoutMs: Int = 20_000): JioTvPlusCatalog? {
            var conn: HttpURLConnection? = null
            return try {
                conn = (URL(API_URL).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = timeoutMs
                    instanceFollowRedirects = true
                    setRequestProperty("x-apisignatures", HEADER_SIGNATURE)
                    setRequestProperty("x-page", HEADER_PAGE)
                    setRequestProperty("x-feature-code", HEADER_FEATURE_CODE)
                    setRequestProperty("x-platform", HEADER_PLATFORM)
                    setRequestProperty("User-Agent", "LiveTV/1.0 (AndroidTV)")
                }
                if (conn.responseCode !in 200..299) return null
                val rawBody = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val parsed = parseApiResponse(rawBody) ?: return null
                if (parsed.entries.size < MIN_VALID_CHANNEL_COUNT) return null
                val cacheFile = File(filesDir, CACHE_FILE)
                ZeeRepository.writeFileAtomically(cacheFile, toCompactJson(parsed.entries))
                cached = parsed
                parsed
            } catch (_: Exception) {
                null
            } finally {
                conn?.disconnect()
            }
        }

        internal fun parseApiResponse(rawJson: String): JioTvPlusCatalog? {
            val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
            val data = root.optJSONObject("data") ?: return null
            val entries = ArrayList<JioTvPlusEntry>(data.length())
            val seenNums = HashSet<Int>(data.length())
            val keys = data.keys()
            while (keys.hasNext()) {
                val mapKey = keys.next()
                val obj = data.optJSONObject(mapKey) ?: continue
                val num = obj.optInt("channelNumber", 0)
                val name = obj.optString("name", "").trim()
                if (num !in 1..9999 || name.isEmpty() || isTestChannelName(name)) continue
                if (!seenNums.add(num)) continue
                val jioId = obj.optString("extId", "").trim()
                val contentId = obj.optString("contentId", mapKey).trim()
                val lang = normalizeLanguage(obj.optString("language", "Others"))
                val genres = obj.optJSONArray("genres")
                val catRaw = if (genres != null && genres.length() > 0) genres.optString(0, "Others") else "Others"
                val cat = normalizeCategory(catRaw)
                val quality = obj.optString("quality", "").trim()
                val isHd = quality.equals("HD", ignoreCase = true) || quality.equals("FHD", ignoreCase = true) ||
                    quality.equals("4K", ignoreCase = true)
                val isPrem = obj.optBoolean("isPremium", false)
                val thumb = obj.optString("thumbnail", "").ifBlank { obj.optString("logoUrl", "") }.trim()
                entries.add(
                    JioTvPlusEntry(
                        number = num,
                        jioId = jioId,
                        contentId = contentId,
                        name = name,
                        language = lang,
                        category = cat,
                        isHd = isHd,
                        isPremium = isPrem,
                        thumbnail = thumb
                    )
                )
            }
            if (entries.isEmpty()) return null
            return JioTvPlusCatalog(entries.sortedBy { it.number })
        }

        internal fun parseCompactJson(rawJson: String): JioTvPlusCatalog {
            val root = JSONObject(rawJson)
            val arr = root.optJSONArray("channels") ?: return EMPTY
            val entries = ArrayList<JioTvPlusEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val num = o.optInt("n", o.optInt("channel_number", 0))
                val name = o.optString("name", "").trim()
                if (num !in 1..9999 || name.isEmpty() || isTestChannelName(name)) continue
                val jioId = o.optString("id", o.optString("jio_id", "")).trim()
                val contentId = o.optString("cid", o.optString("content_id", "")).trim()
                val lang = normalizeLanguage(o.optString("lang", o.optString("language", "Others")))
                val rawCat = o.optString("cat", "").ifBlank {
                    val cats = o.optJSONArray("categories")
                    if (cats != null && cats.length() > 0) cats.optString(0, "Others") else "Others"
                }
                val cat = normalizeCategory(rawCat)
                val isHd = if (o.has("hd")) o.optBoolean("hd", false)
                else o.optString("quality", "").equals("HD", ignoreCase = true)
                val isPrem = o.optBoolean("prem", o.optBoolean("is_premium", false))
                val thumb = o.optString("img", o.optString("thumbnail", "")).trim()
                entries.add(
                    JioTvPlusEntry(
                        number = num,
                        jioId = jioId,
                        contentId = contentId,
                        name = name,
                        language = lang,
                        category = cat,
                        isHd = isHd,
                        isPremium = isPrem,
                        thumbnail = thumb
                    )
                )
            }
            return JioTvPlusCatalog(entries.sortedBy { it.number })
        }

        internal fun toCompactJson(entries: List<JioTvPlusEntry>): String {
            val arr = JSONArray()
            for (e in entries.sortedBy { it.number }) {
                arr.put(
                    JSONObject().apply {
                        put("n", e.number)
                        put("id", e.jioId)
                        put("cid", e.contentId)
                        put("name", e.name)
                        put("lang", e.language)
                        put("cat", e.category)
                        put("hd", e.isHd)
                        put("prem", e.isPremium)
                        if (e.thumbnail.isNotBlank()) put("img", e.thumbnail)
                    }
                )
            }
            return JSONObject()
                .put("fetched_at_ms", System.currentTimeMillis())
                .put("channels", arr)
                .toString()
        }
    }
}
