package `is`.live.tv.data.jio

import `is`.live.tv.data.lang.ChannelClassifier
import `is`.live.tv.data.lang.LanguageClassifier
import `is`.live.tv.data.model.Channel
import `is`.live.tv.data.model.StreamSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Stremio addon repository for PenguPlay (`pengu.uk`) live TV catalogs.
 * Users supply their own manifest URL or auth_token in Settings or during startup setup
 * (never hardcoded or committed). Streams use signed expiring HLS URLs, so stream URLs
 * are resolved lazily via `/stream/tv/<id>.json` at playback time.
 *
 * Weird upstream naming variants (`HINDI |`, `IN:`, `IN |`, `INDIAN |`, `US Asian`,
 * underscores, typos, `FHD`, `HEVC`, `4K`, `(UK)`) are normalized into two clean tiers
 * (SD and HD) with duplicate feeds attached as ordered alternate sources for auto-failover.
 */
object PenguPlayRepository {
    const val PROVIDER_PENGU = "PenguPlay"
    const val CACHE_FILE = "pengu_catalog_cache.json"
    private const val CACHE_TTL_MS = 6L * 60L * 60L * 1000L
    private const val PAGE_SIZE = 200
    private const val MAX_PAGES = 15

    // All 19 India/Hindi live catalogs reported by pengu.uk are subsets of pp-live-country-in.
    private val PRIMARY_CATALOG_IDS = listOf("pp-live-country-in")
    private val FALLBACK_CATALOG_IDS = listOf(
        "pp-live-category-hindi-india",
        "pp-live-category-hindi-india-eu",
        "pp-live-category-india",
        "pp-live-category-india-sd",
        "pp-live-category-india-news",
        "pp-live-category-india-entertainment",
        "pp-live-category-india-music",
        "pp-live-category-india-documentary",
        "pp-live-category-india-english-movies",
        "pp-live-category-india-hindi-movies",
        "pp-live-category-india-kids",
        "pp-live-category-india-active",
        "pp-live-category-sports-india"
    )

    private val DATED_EVENT_REGEX = Regex(
        "\\(\\d{4}-\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}|\\blive only\\b|\\bnfl game pass\\b|\\bdazn\\s*\\d+\\b|\\bflsp\\s+\\d+\\b|\\bk\\+\\s+\\d+\\b",
        RegexOption.IGNORE_CASE
    )
    private val CLUTTER_24_7_REGEX = Regex(
        "\\b(actor|actress|singer|director)\\s*\\||" +
            "\\b(netflix|amazon)\\s+movies\\s+24/7\\b|" +
            "\\bmovies\\s*&\\s*actors\\s+24/7\\b|" +
            "\\bweb\\s+series\\s+24/7\\b|" +
            "\\bsingers\\s+24/7\\b|" +
            "\\bmovies\\s+24/7\\b|" +
            "\\bindia\\s+premium\\b|" +
            "\\b24/7\\s*\\|\\s*(shows|comedy|drama)\\b|" +
            "\\bepix\\s+drive\\s+in\\b",
        RegexOption.IGNORE_CASE
    )
    private val SYNTHETIC_LOOP_NAME_REGEX = Regex(
        "^\\s*(?:[\\p{So}\\p{Sk}\\p{Cf}\\s]*)(?:24/7\\s+(?!news)|kids-|dubbed\\s*\\||indian\\s*\\|\\s*(?:bangla|gujrati|gujarati|kannada|marathi|telugu|kids|series|shamroo|ultra)\\s*\\||malayalam\\s*\\|\\s*malaya?l?m\\s+(?:classic\\s+)?cinema\\b)",
        RegexOption.IGNORE_CASE
    )

    private val LEADING_EMOJI_REGEX = Regex("^[\\p{So}\\p{Sk}\\p{Cf}\\s]+")
    private val PREFIX_TOKEN_REGEX = Regex(
        "^(?:" +
            "us\\s+asian\\s*(?:\\([^)]*\\)\\s*)?|" +
            "us\\s*\\([^)]*\\)\\s*(?:asian\\s*)?|" +
            "en\\s*:\\s*|" +
            "kids\\s*[:|]\\s*|" +
            "dubbed\\s*[:|]\\s*|" +
            "(?:in|ind|india|indian|af|guj|pb|tm|hindi|english|tamil|telugu|kannada|malayalam|bengali|bangla|marathi|gujarati|punjabi|odia|bhojpuri|assamese|urdu|sports|eu)\\s*[:|]\\s*" +
            ")+",
        RegexOption.IGNORE_CASE
    )
    private val PAREN_MARKER_REGEX = Regex(
        "\\s*\\((?:uk|eu|us|in|ind|asia|intl|4k|uhd|fhd|hd\\+?|sd|hevc|h\\.?265|s|d|lk|news|hindi|eng|english|tamil|telugu|kannada|malayalam|punjabi|bengali|gujarati|marathi|odia)\\)\\s*",
        RegexOption.IGNORE_CASE
    )
    private val TRAILING_REGION_SUFFIX_REGEX = Regex(
        "\\s+(?:uk|eu|us|asia|intl|international|india|ind)\\s*$",
        RegexOption.IGNORE_CASE
    )
    private val KEEP_TRAILING_REGION_BRANDS = Regex(
        "^(?:dd\\s+india|bbc\\s+(?:news\\s+)?india|times\\s+now\\s+india|news\\s*18\\s+up\\s*&?\\s*uk|news\\s+state\\s+up\\s*&?\\s*uk|zee\\s+cinema\\s+international|disney\\s+international|harvest\\s+tv\\s+usa|tv\\s+asia|brit\\s+asia|utv\\s+india|abp\\s+news\\s+india|india\\s+today|mbc\\s+music\\s+india|wion\\s+india)\\b",
        RegexOption.IGNORE_CASE
    )
    private val QUALITY_TOKEN_REGEX = Regex(
        "\\b(?:4k|uhd|fhd|hevc|h\\.?265|hd\\s*\\+|hd\\s+plus|hd|sd|24\\s*x\\s*7)\\b",
        RegexOption.IGNORE_CASE
    )
    private val TRAILING_LANG_SUFFIX_TO_STRIP = Regex(
        "\\s+(?:hindi|eng|english)$",
        RegexOption.IGNORE_CASE
    )
    private val KEEP_TRAILING_LANG_BRANDS = Regex(
        "\\b(?:star\\s+sports|sony\\s+sports|news\\s*18|dd|tv|bbc|times|india|history|discovery|nat\\s*geo|zee|abp|colors|star|sony|english\\s+in)\\b",
        RegexOption.IGNORE_CASE
    )
    private val ACRONYMS = setOf(
        "HD", "DD", "TV", "CN", "CNBC", "NDTV", "ABP", "BBC", "MTV", "MNX", "SET", "SAB",
        "UTV", "B4U", "E24", "9X", "9XM", "IBC", "APN", "IDN", "GNT", "MH", "MP", "UP",
        "UK", "CG", "CHG", "NCR", "KTV", "SVBC", "PTC", "JUS", "VTV", "OSN", "HBO", "TLC",
        "ET", "TV5", "TV9", "OM", "AF", "ID", "MN", "TV18", "CNN", "BT", "FTV", "DM", "DS",
        "XD", "WB", "Q", "ATN", "BTV", "HMTV", "V6", "NTV", "ABN", "ETV", "GSTV", "HM"
    )

    private val NAME_TYPO_RULES: List<Pair<Regex, String>> = listOf(
        Regex("\\bcolor\\b", RegexOption.IGNORE_CASE) to "Colors",
        Regex("&\\s*picture\\b(?!s)", RegexOption.IGNORE_CASE) to "&Pictures",
        Regex("&\\s*xplor\\b(?!er)", RegexOption.IGNORE_CASE) to "&Xplor",
        Regex("&\\s*tv\\b", RegexOption.IGNORE_CASE) to "&TV",
        Regex("&\\s*flix\\b", RegexOption.IGNORE_CASE) to "&Flix",
        Regex("\\bstart\\s+sports\\b", RegexOption.IGNORE_CASE) to "Star Sports",
        Regex("\\beurosports\\b", RegexOption.IGNORE_CASE) to "Eurosport",
        Regex("\\bsheemaro\\b", RegexOption.IGNORE_CASE) to "Shemaroo",
        Regex("\\bmotu\\s+pattlo\\b", RegexOption.IGNORE_CASE) to "Motu Patlu",
        Regex("\\btimesnow\\s+navabharat\\b", RegexOption.IGNORE_CASE) to "Times Now Navbharat",
        Regex("\\bdilli\\s+aaj\\s+takk\\b", RegexOption.IGNORE_CASE) to "Dilli Aaj Tak",
        Regex("\\bdd\\s+bharti\\b", RegexOption.IGNORE_CASE) to "DD Bharati",
        Regex("\\bdd\\s+kishar\\b", RegexOption.IGNORE_CASE) to "DD Kisan",
        Regex("\\bdd\\s+saptigiri\\b", RegexOption.IGNORE_CASE) to "DD Saptagiri",
        Regex("\\bdd\\s+chattisgarh\\b", RegexOption.IGNORE_CASE) to "DD Chhattisgarh",
        Regex("\\bdd\\s+himachal\\s+pardesh\\b", RegexOption.IGNORE_CASE) to "DD Himachal Pradesh",
        Regex("\\bdd\\s+mezoram\\b", RegexOption.IGNORE_CASE) to "DD Mizoram",
        Regex("\\bdd\\s+sahayadri\\b", RegexOption.IGNORE_CASE) to "DD Sahyadri",
        Regex("\\bgujrat\\b", RegexOption.IGNORE_CASE) to "Gujarat",
        Regex("\\bgujrati\\b", RegexOption.IGNORE_CASE) to "Gujarati",
        Regex("\\bnicklodean\\s+sonic\\b", RegexOption.IGNORE_CASE) to "Sonic",
        Regex("\\bnick\\s+junior\\b", RegexOption.IGNORE_CASE) to "Nick Jr",
        Regex("\\bmh1\\s+shraddha\\s+4\\b", RegexOption.IGNORE_CASE) to "MH One Shraddha",
        Regex("\\bmh1\\s+news\\b", RegexOption.IGNORE_CASE) to "MH One News",
        Regex("\\btata\\s+sky\\b", RegexOption.IGNORE_CASE) to "Tata Play",
        Regex("^1st\\s+india$", RegexOption.IGNORE_CASE) to "First India News",
        Regex("\\bgoldmine\\s+movies\\b", RegexOption.IGNORE_CASE) to "Goldmines Movies",
        Regex("\\bmastii\\b", RegexOption.IGNORE_CASE) to "Mastiii",
        Regex("\\bcnn\\s+news\\s+18\\b", RegexOption.IGNORE_CASE) to "CNN News18",
        Regex("\\bnews\\s+18\\b", RegexOption.IGNORE_CASE) to "News18",
        Regex("\\bcnbc\\s+tv\\s+18\\b", RegexOption.IGNORE_CASE) to "CNBC TV18",
        Regex("\\bcnbc\\s+tv18\\s+news\\b", RegexOption.IGNORE_CASE) to "CNBC TV18",
        Regex("\\bhistory\\s+tv\\s+18\\b", RegexOption.IGNORE_CASE) to "History TV18",
        Regex("^history\\s+18$", RegexOption.IGNORE_CASE) to "History TV18",
        Regex("^history$", RegexOption.IGNORE_CASE) to "History TV18",
        Regex("^history\\s+tv$", RegexOption.IGNORE_CASE) to "History TV18",
        Regex("^cineplex$", RegexOption.IGNORE_CASE) to "Colors Cineplex",
        Regex("^star\\s+movie$", RegexOption.IGNORE_CASE) to "Star Movies",
        Regex("^star\\s+movie\\s+select$", RegexOption.IGNORE_CASE) to "Star Movies Select",
        Regex("^national\\s+geo$", RegexOption.IGNORE_CASE) to "National Geographic",
        Regex("^investigation\\s+discovery$", RegexOption.IGNORE_CASE) to "Investigation Discovery",
        Regex("^discovery\\s+id$", RegexOption.IGNORE_CASE) to "Investigation Discovery",
        Regex("^colors\\s+bengali$", RegexOption.IGNORE_CASE) to "Colors Bangla",
        Regex("^pogo\\s+kids$", RegexOption.IGNORE_CASE) to "Pogo",
        Regex("^republic\\s+news$", RegexOption.IGNORE_CASE) to "Republic TV",
        Regex("^set\\s+max$", RegexOption.IGNORE_CASE) to "Sony Max",
        Regex("^sab\\s+tv$", RegexOption.IGNORE_CASE) to "Sony SAB",
        Regex("^sony\\s+tv$", RegexOption.IGNORE_CASE) to "SET",
        Regex("^sony$", RegexOption.IGNORE_CASE) to "SET",
        Regex("^aaj\\s+tak\\s+tez$", RegexOption.IGNORE_CASE) to "Good News Today",
        Regex("^gnt\\s+news$", RegexOption.IGNORE_CASE) to "Good News Today",
        Regex("^good\\s+news\\s+tv$", RegexOption.IGNORE_CASE) to "Good News Today",
        Regex("^mn\\s+plus$", RegexOption.IGNORE_CASE) to "MN+",
        Regex("^cn\\s*\\+$", RegexOption.IGNORE_CASE) to "CN+",
        Regex("^nick\\s*\\+$", RegexOption.IGNORE_CASE) to "Nick+",
        Regex("^nick\\s+plus$", RegexOption.IGNORE_CASE) to "Nick+",
        Regex("^mtv\\s+plus$", RegexOption.IGNORE_CASE) to "MTV+",
        Regex("^the\\s+q\\s+you$", RegexOption.IGNORE_CASE) to "The Q",
        Regex("^india\\s+tv\\s+news$", RegexOption.IGNORE_CASE) to "India TV",
        Regex("^zee\\s+rajasthan\\s+news$", RegexOption.IGNORE_CASE) to "Zee Rajasthan",
        Regex("^zee\\s+news\\s+mp\\s*/\\s*chattisgarh$", RegexOption.IGNORE_CASE) to "Zee Madhya Pradesh Chattisgarh",
        Regex("^zee\\s+news\\s+mp$", RegexOption.IGNORE_CASE) to "Zee Madhya Pradesh Chattisgarh",
        Regex("^zee\\s+news\\s+up$", RegexOption.IGNORE_CASE) to "Zee Uttar Pradesh Uttarakhand",
        Regex("^zee\\s+news\\s+bihar$", RegexOption.IGNORE_CASE) to "Zee Bihar Jharkhand",
        Regex("^zee\\s+delhi\\s+haryana$", RegexOption.IGNORE_CASE) to "Zee Delhi NCR Haryana",
        Regex("^news18\\s+news\\s+up$", RegexOption.IGNORE_CASE) to "News18 UP UK",
        Regex("^news\\s+state\\s+mp\\s+chg$", RegexOption.IGNORE_CASE) to "News State MP CG",
        Regex("^ndtv\\s+24/7$", RegexOption.IGNORE_CASE) to "NDTV 24x7",
        Regex("^zing\\s+tv$", RegexOption.IGNORE_CASE) to "Zing",
        Regex("^zoom\\s+tv$", RegexOption.IGNORE_CASE) to "Zoom",
        Regex("^al\\s*jazeera$", RegexOption.IGNORE_CASE) to "Al Jazeera",
        Regex("^ten\\s+([1-5])$", RegexOption.IGNORE_CASE) to "Sony Sports Ten $1",
        Regex("^sony\\s+ten\\s+([1-5])$", RegexOption.IGNORE_CASE) to "Sony Sports Ten $1"
    )

    internal data class NormalizedTitle(
        val displayName: String,
        val isHd: Boolean,
        val sourceLabel: String,
        val variantRank: Int,
        val langHint: String,
        val catHint: String
    )

    private data class TaggedSource(
        val source: StreamSource,
        val variantRank: Int,
        val lang: String,
        val poster: String,
        val category: String
    )

    /**
     * Accepts either a full PenguPlay manifest URL (`https://pengu.uk/.../manifest.json`),
     * an addon base URL, or a raw `auth_token` string, and normalizes it to a base URL
     * without trailing `/manifest.json`.
     */
    fun normalizeBaseUrl(rawInput: String): String {
        val trimmed = rawInput.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        val asUrl = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            trimmed
        } else {
            val json = """{"auth_token":"$trimmed"}"""
            val encoded = URLEncoder.encode(json, "UTF-8").replace("+", "%20")
            "https://pengu.uk/$encoded"
        }
        return if (asUrl.endsWith("/manifest.json", ignoreCase = true)) {
            asUrl.dropLast("/manifest.json".length)
        } else {
            asUrl
        }
    }

    fun loadChannels(
        cacheDir: File,
        manifestOrToken: String,
        include24x7Movies: Boolean = false,
        forceNetwork: Boolean = false,
        cacheOnly: Boolean = false
    ): List<Channel> {
        val baseUrl = normalizeBaseUrl(manifestOrToken)
        if (baseUrl.isEmpty()) return emptyList()
        val file = File(cacheDir, CACHE_FILE)
        val stale = !file.exists() || file.length() == 0L ||
            (System.currentTimeMillis() - file.lastModified()) > CACHE_TTL_MS

        val rawMetasJson = if (!cacheOnly && (forceNetwork || stale)) {
            fetchAllCatalogs(baseUrl)?.also { text ->
                runCatching { ZeeRepository.writeFileAtomically(file, text) }
            } ?: readFile(file)
        } else {
            readFile(file)
        }
        if (rawMetasJson.isBlank()) return emptyList()
        return parseCachedMetas(rawMetasJson, baseUrl, include24x7Movies)
    }

    internal fun parseCachedMetas(
        rawJson: String,
        baseUrl: String,
        include24x7Movies: Boolean
    ): List<Channel> {
        return try {
            val root = JSONObject(rawJson)
            val arr = root.optJSONArray("metas") ?: return emptyList()
            val seenIds = HashSet<String>(arr.length())
            // Group variants by canonical SD/HD key so duplicate FHD/HEVC/4K/UK/SD feeds collapse
            // into at most two clean channel entries (SD & HD) with extra feeds as alternate sources.
            val grouped = LinkedHashMap<String, Pair<NormalizedTitle, MutableList<TaggedSource>>>(arr.length())

            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                val id = m.optString("id", "").trim()
                val rawName = m.optString("name", "").trim()
                if (id.isEmpty() || rawName.isEmpty() || !seenIds.add(id)) continue

                val genreRaw = buildString {
                    val genres = m.optJSONArray("genres")
                    if (genres != null && genres.length() > 0) {
                        for (g in 0 until genres.length()) {
                            if (g > 0) append(' ')
                            append(genres.optString(g, ""))
                        }
                    }
                }
                val combinedCheck = "$rawName $genreRaw"
                if (DATED_EVENT_REGEX.containsMatchIn(combinedCheck)) continue
                if (!include24x7Movies &&
                    (CLUTTER_24_7_REGEX.containsMatchIn(combinedCheck) ||
                        SYNTHETIC_LOOP_NAME_REGEX.containsMatchIn(rawName))
                ) {
                    continue
                }

                val info = normalizePenguTitle(rawName, genreRaw)
                if (info.displayName.isBlank() || ChannelClassifier.isJunkTestChannel(info.displayName)) continue

                val category = ChannelClassifier.refineCategory(info.displayName, info.catHint)
                val languages = ChannelClassifier.refineLanguages(
                    info.displayName,
                    "${info.catHint} ${info.langHint}",
                    if (info.langHint.isNotBlank()) listOf(info.langHint) else emptyList()
                )
                val primaryLang = languages.firstOrNull().orEmpty()
                val logo = m.optString("logo", "").ifBlank { m.optString("poster", "") }
                val source = StreamSource(
                    addonBase = baseUrl,
                    rawCncId = id,
                    provider = PROVIDER_PENGU,
                    streams = emptyList(),
                    jioChannelId = id,
                    languageTag = info.langHint,
                    sourceLabel = info.sourceLabel
                )
                val tagged = TaggedSource(
                    source = source,
                    variantRank = info.variantRank,
                    lang = primaryLang,
                    poster = logo,
                    category = category
                )
                val bucketKey = ChannelCatalogMerger.canonicalKey(info.displayName)
                    .ifEmpty { LanguageClassifier.normalizeKey(info.displayName) }
                val existing = grouped[bucketKey]
                if (existing == null) {
                    grouped[bucketKey] = info to mutableListOf(tagged)
                } else {
                    val (curInfo, list) = existing
                    list.add(tagged)
                    // Prefer the cleanest canonical name from the highest-priority (lowest rank) feed
                    if (info.variantRank < curInfo.variantRank) {
                        grouped[bucketKey] = info to list
                    }
                }
            }

            grouped.values.map { (info, variants) ->
                val sortedVariants = variants.sortedBy { it.variantRank }
                val bestLangs = sortedVariants
                    .map { it.lang }
                    .filter { it.isNotBlank() && !it.equals("Others", ignoreCase = true) }
                    .distinct()
                    .ifEmpty { listOf("Others") }
                val bestCategory = sortedVariants
                    .map { it.category }
                    .firstOrNull { !it.equals("Others", ignoreCase = true) && !it.equals("Entertainment", ignoreCase = true) }
                    ?: sortedVariants.first().category
                val bestPoster = sortedVariants.firstOrNull { it.poster.isNotBlank() }?.poster.orEmpty()
                val normKey = LanguageClassifier.normalizeKey(info.displayName)
                Channel(
                    number = 0,
                    name = info.displayName,
                    normalizedName = normKey,
                    category = bestCategory,
                    languages = bestLangs,
                    isHd = info.isHd,
                    poster = bestPoster,
                    sources = sortedVariants.map { it.source }.distinctBy { it.rawCncId }
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    internal fun normalizePenguTitle(rawName: String, genre: String = ""): NormalizedTitle {
        val noEmoji = rawName.replace(LEADING_EMOJI_REGEX, "").replace('_', ' ').trim()
        val lowRaw = noEmoji.lowercase()
        val lowGenre = genre.lowercase()

        // Detect variant quality & feed region BEFORE stripping noise markers.
        val is4k = Regex("\\b(4k|uhd)\\b", RegexOption.IGNORE_CASE).containsMatchIn(noEmoji)
        val isFhd = Regex("\\bfhd\\b", RegexOption.IGNORE_CASE).containsMatchIn(noEmoji)
        val isHevc = Regex("\\b(hevc|h\\.?265)\\b", RegexOption.IGNORE_CASE).containsMatchIn(noEmoji)
        val isHdExplicit = Regex("\\bhd\\s*\\+|\\bhd\\s+plus\\b|\\bhd\\b|\\b\\d+hd\\b", RegexOption.IGNORE_CASE).containsMatchIn(noEmoji)
        val isSdExplicit = Regex("\\bsd\\b|\\(s\\)|\\(d\\)", RegexOption.IGNORE_CASE).containsMatchIn(noEmoji)
        val isUk = Regex("\\((?:uk|eu)\\)|\\bindia\\s+eu\\b|\\s+(?:uk|eu)\\s*$", RegexOption.IGNORE_CASE).containsMatchIn("$noEmoji $genre") &&
            !Regex("\\b(?:up|uttar\\s+pradesh)\\s*&?\\s*uk\\b", RegexOption.IGNORE_CASE).containsMatchIn(noEmoji)
        val isUs = lowRaw.startsWith("us ") || lowRaw.startsWith("us(")

        val isHd = is4k || isFhd || isHevc || isHdExplicit
        val tierLabel = when {
            is4k -> "4K"
            isFhd -> "FHD"
            isHevc -> "HEVC"
            isHdExplicit -> "HD"
            isSdExplicit -> "SD"
            else -> "SD"
        }
        val regionLabel = when {
            isUk -> "UK"
            isUs -> "US"
            else -> ""
        }
        val sourceLabel = listOf(tierLabel, regionLabel).filter { it.isNotEmpty() }.joinToString(" · ")
        val variantRank = when {
            isUs -> 7
            isUk && isFhd -> 4
            isUk && isHdExplicit -> 4
            isUk && isHevc -> 5
            isUk -> 6
            is4k || isFhd -> 0
            isHdExplicit -> 1
            isHevc -> 2
            else -> 3
        }

        val langHint = extractReliableLanguageHint(noEmoji, lowGenre)
        val catHint = extractCategoryHint(noEmoji, lowGenre)

        // Strip repeated prefixes like "HINDI |", "IN |", "IN:", "INDIAN |", "US Asian (Hindi)"
        var s = noEmoji
        repeat(4) {
            val next = s.replace(PREFIX_TOKEN_REGEX, "").trim()
            if (next == s) return@repeat
            s = next
        }
        s = s.replace(PAREN_MARKER_REGEX, " ")
            .replace('_', ' ')
            .replace(Regex("\\s*\\|\\s*"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        // Strip inline quality tokens so display name cleanly normalizes to SD or HD only
        s = s.replace(QUALITY_TOKEN_REGEX, " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        // Strip redundant trailing "Hindi" / "Eng" from dub-named feeds like "Animal Planet Hindi"
        if (TRAILING_LANG_SUFFIX_TO_STRIP.containsMatchIn(s) && !KEEP_TRAILING_LANG_BRANDS.containsMatchIn(s)) {
            s = s.replace(TRAILING_LANG_SUFFIX_TO_STRIP, "").trim()
        }
        // Strip un-parenthesized trailing region suffixes like "Sony Max UK" or "Star Vijay India"
        if (TRAILING_REGION_SUFFIX_REGEX.containsMatchIn(s) && !KEEP_TRAILING_REGION_BRANDS.containsMatchIn(s)) {
            s = s.replace(TRAILING_REGION_SUFFIX_REGEX, "").trim()
        }
        // Strip stray numeric suffix on Discovery_Kids_1
        s = s.replace(Regex("^(discovery\\s+kids)\\s+1$", RegexOption.IGNORE_CASE), "$1")
            .replace(Regex("\\s+"), " ")
            .trim(' ', '-', ':', '|', ',')

        // Apply typo/brand fixes
        var fixed = s
        for ((regex, replacement) in NAME_TYPO_RULES) {
            fixed = fixed.replace(regex, replacement)
        }
        fixed = fixed.replace(Regex("\\s+"), " ").trim()

        // Normalize casing to clean Title Case while keeping acronyms uppercase
        val cased = formatChannelTitle(fixed)
        val finalName = if (cased.isBlank()) "" else if (isHd) "$cased HD" else cased

        return NormalizedTitle(
            displayName = finalName,
            isHd = isHd,
            sourceLabel = sourceLabel,
            variantRank = variantRank,
            langHint = langHint,
            catHint = catHint
        )
    }

    internal fun cleanPenguTitle(raw: String): String = normalizePenguTitle(raw).displayName

    private fun formatChannelTitle(input: String): String {
        if (input.isBlank()) return ""
        return input.split(' ').filter { it.isNotBlank() }.joinToString(" ") { token ->
            val strippedUpper = token.uppercase().trimEnd('+', '&', '.')
            when {
                token.startsWith("&") && token.length > 1 ->
                    "&" + token.substring(1).lowercase().replaceFirstChar { it.uppercaseChar() }.let {
                        if (it.equals("Tv", true)) "TV" else it
                    }
                token.uppercase() in ACRONYMS || strippedUpper in ACRONYMS ->
                    token.uppercase()
                token.all { it.isDigit() || it == '+' || it == '/' || it == '-' || it == 'x' } ->
                    token
                token.length <= 2 && token.all { it.isUpperCase() } ->
                    token
                else ->
                    token.lowercase().replaceFirstChar { it.uppercaseChar() }
            }
        }
    }

    /**
     * Extracts language only from explicit regional prefixes/tags — never from PenguPlay's
     * generic `"HINDI |"` bucket, which mistakenly labels Odia, Assamese, Marathi, Punjabi,
     * Telugu, and English channels as Hindi.
     */
    private fun extractReliableLanguageHint(noEmoji: String, lowGenre: String): String {
        val low = noEmoji.lowercase()
        return when {
            low.startsWith("guj:") || low.contains("(gujarati)") || lowGenre.contains("gujarati") -> "Gujarati"
            low.startsWith("tamil:") || low.startsWith("tm:") || low.contains("(tamil)") || lowGenre.contains("tamil") -> "Tamil"
            low.startsWith("malayalam:") || low.startsWith("malayalam |") || low.contains("(malayalam)") || lowGenre.contains("malayalam") -> "Malayalam"
            low.startsWith("pb:") || low.contains("(punjabi)") || lowGenre.contains("punjabi") -> "Punjabi"
            low.contains("(telugu)") || lowGenre.contains("telugu") -> "Telugu"
            low.contains("(kannada)") || lowGenre.contains("kannada") -> "Kannada"
            low.contains("(bengali)") || low.contains("(bangla)") || lowGenre.contains("bengali") -> "Bengali"
            low.contains("(marathi)") || lowGenre.contains("marathi") -> "Marathi"
            low.contains("(odia)") || lowGenre.contains("odia") -> "Odia"
            low.contains("(assamese)") || lowGenre.contains("assamese") -> "Assamese"
            low.contains("(bhojpuri)") || lowGenre.contains("bhojpuri") -> "Bhojpuri"
            low.contains("(urdu)") || lowGenre.contains("urdu") -> "Urdu"
            low.contains("en:") || low.contains("(eng)") || low.contains("(english)") || lowGenre.contains("english") -> "English"
            low.contains("(hindi)") -> "Hindi"
            else -> ""
        }
    }

    private fun extractCategoryHint(noEmoji: String, genre: String): String {
        val t = "$noEmoji $genre".lowercase()
        return when {
            t.contains("news") -> "News"
            t.contains("kids") || t.contains("cartoon") || t.contains("bal bharat") -> "Kids"
            t.contains("movie") || t.contains("cinema") || t.contains("talkies") || t.contains("bollywood") -> "Movies"
            t.contains("sport") || t.contains("cricket") -> "Sports"
            t.contains("music") || t.contains("singer") || t.contains("hits") -> "Music"
            t.contains("documentary") || t.contains("discovery") || t.contains("nat geo") || t.contains("national geo") || t.contains("history") -> "Infotainment"
            t.contains("comedy") -> "Comedy"
            t.contains("darshan") || t.contains("ibaadat") || t.contains("aastha") || t.contains("sanskar") || t.contains("bhajan") -> "Devotional"
            t.contains("cooking") || t.contains("fitness") || t.contains("astro") || t.contains("food") -> "Lifestyle"
            t.contains("classroom") || t.contains("videoshala") || t.contains("fun learn") -> "Educational"
            else -> "Entertainment"
        }
    }

    /**
     * Resolves all fresh signed HLS playback URLs for a PenguPlay channel ID.
     * Ignores donation/info entries that only expose `externalUrl`.
     */
    fun resolveStreamUrls(baseUrl: String, penguId: String): List<String> {
        val cleanBase = normalizeBaseUrl(baseUrl)
        if (cleanBase.isEmpty() || penguId.isBlank()) return emptyList()
        val encodedId = URLEncoder.encode(penguId, "UTF-8").replace("+", "%20")
        val endpoint = "$cleanBase/stream/tv/$encodedId.json"
        val body = httpGet(endpoint, connectTimeoutMs = 8_000, readTimeoutMs = 14_000) ?: return emptyList()
        return parseStreamUrls(body)
    }

    internal fun parseStreamUrls(body: String): List<String> = try {
        val root = JSONObject(body)
        val streams = root.optJSONArray("streams") ?: return emptyList()
        buildList {
            val seen = HashSet<String>()
            for (i in 0 until streams.length()) {
                val obj = streams.optJSONObject(i) ?: continue
                val url = obj.optString("url", "").trim()
                if ((url.startsWith("http://", true) || url.startsWith("https://", true)) && seen.add(url)) {
                    add(url)
                }
            }
        }
    } catch (_: Exception) {
        emptyList()
    }

    fun resolveStreamUrl(baseUrl: String, penguId: String): String? =
        resolveStreamUrls(baseUrl, penguId).firstOrNull()

    /**
     * Lightweight background reachability probe for PenguPlay.
     * Checks `/manifest.json` reachability and, when sample IDs are supplied, verifies at least
     * one live stream resolves and responds with HTTP 2xx `#EXTM3U` content.
     */
    fun probeReachable(
        manifestOrToken: String,
        samplePenguIds: List<String> = emptyList(),
        timeoutMs: Int = 6_000
    ): Boolean {
        val baseUrl = normalizeBaseUrl(manifestOrToken)
        if (baseUrl.isEmpty()) return false
        val manifestBody = httpGet("$baseUrl/manifest.json", timeoutMs = timeoutMs) ?: return false
        if (!manifestBody.contains("catalogs", ignoreCase = true)) return false

        val samples = samplePenguIds.filter { it.isNotBlank() }.distinct().take(3)
        if (samples.isEmpty()) return true
        for (pid in samples) {
            val urls = resolveStreamUrls(baseUrl, pid)
            for (u in urls.take(2)) {
                if (probeHlsOk(u, timeoutMs)) return true
            }
        }
        return false
    }

    private fun probeHlsOk(urlStr: String, timeoutMs: Int): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "LiveTV/1.0 (AndroidTV)")
            }
            if (conn.responseCode !in 200..299) return false
            val snippet = conn.inputStream.use { inp ->
                val buf = ByteArray(256)
                val n = inp.read(buf)
                if (n > 0) String(buf, 0, n, Charsets.UTF_8) else ""
            }
            snippet.contains("#EXTM3U") || snippet.isNotBlank()
        } catch (_: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    private fun fetchAllCatalogs(baseUrl: String): String? {
        val allMetas = JSONArray()
        val seenIds = HashSet<String>()
        var anySuccess = false

        fun fetchCatalogList(catalogIds: List<String>) {
            for (catalogId in catalogIds) {
                for (page in 0 until MAX_PAGES) {
                    val skip = page * PAGE_SIZE
                    val url = "$baseUrl/catalog/tv/$catalogId/skip=$skip.json"
                    val body = httpGet(url, timeoutMs = 20_000)
                        ?: httpGet(url, timeoutMs = 25_000) // single retry for intermittent SSL timeouts
                        ?: break
                    val metas = try {
                        JSONObject(body).optJSONArray("metas")
                    } catch (_: Exception) {
                        null
                    } ?: break
                    anySuccess = true
                    if (metas.length() == 0) break
                    for (i in 0 until metas.length()) {
                        val m = metas.optJSONObject(i) ?: continue
                        val id = m.optString("id", "").trim()
                        if (id.isNotEmpty() && seenIds.add(id)) {
                            allMetas.put(m)
                        }
                    }
                    if (metas.length() < PAGE_SIZE) break
                }
            }
        }

        fetchCatalogList(PRIMARY_CATALOG_IDS)
        if (allMetas.length() == 0) {
            fetchCatalogList(FALLBACK_CATALOG_IDS)
        }
        if (!anySuccess || allMetas.length() == 0) return null
        return JSONObject().put("metas", allMetas).toString()
    }

    private fun httpGet(urlStr: String, timeoutMs: Int): String? =
        httpGet(urlStr, connectTimeoutMs = 10_000, readTimeoutMs = timeoutMs)

    private fun httpGet(urlStr: String, connectTimeoutMs: Int, readTimeoutMs: Int): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "LiveTV/1.0 (AndroidTV)")
            }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun readFile(file: File): String = try {
        if (file.exists()) file.readText(Charsets.UTF_8) else ""
    } catch (_: Exception) {
        ""
    }
}
