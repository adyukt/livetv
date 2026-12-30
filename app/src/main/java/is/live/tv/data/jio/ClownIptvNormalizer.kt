package `is`.live.tv.data.jio

/**
 * Normalizes ClownIPTV channel metadata served by CNCVerse Bridge (`cnc_ClownIPTV_tv`).
 * Handles regional prefixes (`ASIA-IN|`, `UK-IN|`, `IN|`), inline/trailing resolution
 * markers (`FHD`, `HEVC`, `HD`, `SD`), trailing language/category suffixes (`ODIA`,
 * `MARATHI`, `TELUGU`, `MALAYALAM`, `GUJRATI`, `ENG`, `DEVOTIONAL`, etc.), and known
 * upstream spelling mistakes so channels merge cleanly into two tiers (SD and HD) with
 * duplicate feeds kept as alternate sources.
 */
object ClownIptvNormalizer {
    const val PROVIDER_CLOWN = "ClownIPTV"
    const val CATALOG_ID = "cnc_ClownIPTV_tv"
    const val DEFAULT_GENRE = "India"

    // Observed pagination contract on CNCVerse Bridge: skip advances pages by 20 while
    // each Cloudstream page returns up to 60 items (skip=0,20,40,...,220 -> 711 India channels).
    const val SKIP_STEP = 20
    const val PAGE_SIZE = 60
    const val MAX_PAGES = 25

    val AVAILABLE_GENRES: List<Pair<String, String>> = listOf(
        "India" to "India (Recommended)",
        "India,PPV & Events" to "India + PPV & Events",
        "India,Pakistan,Bangladesh,Sri Lanka" to "South Asia",
        "United States" to "United States",
        "United Kingdom" to "United Kingdom",
        "Canada" to "Canada",
        "Australia" to "Australia",
        "PPV & Events" to "PPV & Events",
        "All" to "All Regions (Unfiltered)"
    )

    fun genreLabel(code: String): String =
        AVAILABLE_GENRES.firstOrNull { it.first.equals(code, ignoreCase = true) }?.second ?: code

    fun isClownCatalog(catalogId: String): Boolean =
        catalogId.contains("ClownIPTV", ignoreCase = true)

    fun isMaintenancePlaceholder(name: String, url: String = ""): Boolean {
        val n = name.trim()
        val u = url.trim()
        return n.contains("MAINTENANCE", ignoreCase = true) ||
            n.contains("CONTACT ADMIN", ignoreCase = true) ||
            u.contains("fallback-bpk.pages.dev/DOWN", ignoreCase = true) ||
            u.endsWith("/DOWN.mp4", ignoreCase = true)
    }

    data class NormalizedClown(
        val displayName: String,
        val isHd: Boolean,
        val sourceLabel: String,
        val langHint: String,
        val catHint: String
    )

    private val PREFIX_PIPE_REGEX = Regex("^[A-Z0-9\\s\\-/()]+\\|\\s*", RegexOption.IGNORE_CASE)
    private val PAREN_REGION_REGEX = Regex("\\s*\\((?:uk|eu|us|in|ind|asia|4k|uhd|fhd|hd|sd)\\)\\s*", RegexOption.IGNORE_CASE)
    private val QUALITY_TOKEN_REGEX = Regex("\\b(?:4k|uhd|fhd|hevc|h\\.?265|hd\\+?|sd)\\b", RegexOption.IGNORE_CASE)
    private val TRAILING_LANG_SUFFIX_REGEX = Regex(
        "\\s+(?:eng|english|hindi|odia|oriya|marathi|telugu|malayalam|gujarati|gujrati|bengali|bangla|tamil|kannada|punjabi|assamese|bhojpuri|urdu)$",
        RegexOption.IGNORE_CASE
    )
    private val TRAILING_CAT_SUFFIX_REGEX = Regex(
        "\\s+(?:devotional|music)$",
        RegexOption.IGNORE_CASE
    )
    // Brands where the regional language/category word is genuinely part of the channel name
    private val KEEP_TRAILING_IDENTITY_REGEX = Regex(
        "^(?:star\\s+sports\\s+\\d+|sony\\s+sports\\s+\\d+|dd|news\\s*18|zee\\s+news|zee|colors|star|etv|surya|gemini|raj\\s+(?:musix|news)|abp\\s+majha|saam|sangeet|fakht|ntv|kushi|vanitha|bhakti|sholam|shalom|kochu|24\\s+news|vtv\\s+news|tv9|tv5|sandesh\\s+news|mantavya\\s+news|kairali\\s+people|mathrubhumi\\s+news|india\\s+news|ibc|gaan|public|showbox|tarang|7s|b4u|gujrati|gujarati)\\b",
        RegexOption.IGNORE_CASE
    )

    private val TYPO_RULES: List<Pair<Regex, String>> = listOf(
        Regex("\\btelengana\\b", RegexOption.IGNORE_CASE) to "Telangana",
        Regex("\\bgujrati\\b", RegexOption.IGNORE_CASE) to "Gujarati",
        Regex("\\boriya\\b", RegexOption.IGNORE_CASE) to "Odia",
        Regex("\\bgood\\s+timesndtv\\b", RegexOption.IGNORE_CASE) to "NDTV Good Times",
        Regex("^good\\s+times$", RegexOption.IGNORE_CASE) to "NDTV Good Times",
        Regex("^aapka\\s+colors$", RegexOption.IGNORE_CASE) to "Colors",
        Regex("^colors\\s+uk$", RegexOption.IGNORE_CASE) to "Colors",
        Regex("^colors\\s+rishtey\\s+uk$", RegexOption.IGNORE_CASE) to "Colors Rishtey",
        Regex("^b4u\\s+movies\\s+uk$", RegexOption.IGNORE_CASE) to "B4U Movies",
        Regex("^sony\\s+tv\\s+uk$", RegexOption.IGNORE_CASE) to "SET",
        Regex("^sony\\s+channel\\s+uk$", RegexOption.IGNORE_CASE) to "SET",
        Regex("^sony\\s+sab\\s+uk$", RegexOption.IGNORE_CASE) to "Sony SAB",
        Regex("^sony\\s+max\\s+uk$", RegexOption.IGNORE_CASE) to "Sony Max",
        Regex("^sony$", RegexOption.IGNORE_CASE) to "SET",
        Regex("\\bmaha\\s+movie\\b(?!s)", RegexOption.IGNORE_CASE) to "Maha Movies",
        Regex("\\btata\\s+sky\\b", RegexOption.IGNORE_CASE) to "Tata Play",
        Regex("\\bsholam\\s+tv\\b", RegexOption.IGNORE_CASE) to "Shalom TV",
        Regex("\\bamritha\\s+tv\\b", RegexOption.IGNORE_CASE) to "Amrita TV",
        Regex("\\bdilli\\s+aaj\\s+takk\\b", RegexOption.IGNORE_CASE) to "Dilli Aaj Tak",
        Regex("\\bsiddarth\\s+tv\\b", RegexOption.IGNORE_CASE) to "Sidharth TV",
        Regex("\\bboogle\\s+bollywood\\b", RegexOption.IGNORE_CASE) to "Boogle Bollywood",
        Regex("^lokshahi$", RegexOption.IGNORE_CASE) to "Lokshahi News",
        Regex("\\bmn\\+\\s+movies\\b", RegexOption.IGNORE_CASE) to "MN+",
        Regex("\\band\\s+priv[eé]\\b", RegexOption.IGNORE_CASE) to "&Prive",
        Regex("&\\s*priv[eé]\\b", RegexOption.IGNORE_CASE) to "&Prive",
        Regex("&\\s*flix\\b", RegexOption.IGNORE_CASE) to "&Flix",
        Regex("&\\s*pictures\\b", RegexOption.IGNORE_CASE) to "&Pictures",
        Regex("\\bthe\\s+q\\s+you\\b", RegexOption.IGNORE_CASE) to "The Q",
        Regex("\\bnews\\s+18\\b", RegexOption.IGNORE_CASE) to "News18",
        Regex("\\bdiscovery\\s+english\\b", RegexOption.IGNORE_CASE) to "Discovery Channel",
        Regex("\\bdiscovery$", RegexOption.IGNORE_CASE) to "Discovery Channel",
        Regex("\\bnat\\s+geo\\b(?!\\s+wild)", RegexOption.IGNORE_CASE) to "National Geographic",
        Regex("\\bhistory\\s+tv18\\b", RegexOption.IGNORE_CASE) to "History TV18",
        Regex("\\bzing\\s+india\\b", RegexOption.IGNORE_CASE) to "Zing",
        Regex("\\bzoom\\s+india\\b", RegexOption.IGNORE_CASE) to "Zoom",
        Regex("^sports\\s+18$", RegexOption.IGNORE_CASE) to "Sports18 1",
        Regex("^sports\\s+18\\s+(\\d+)$", RegexOption.IGNORE_CASE) to "Sports18 $1",
        Regex("^10\\s+tv$", RegexOption.IGNORE_CASE) to "10TV",
        Regex("^hm\\s+tv$", RegexOption.IGNORE_CASE) to "HMTV"
    )

    private val ACRONYMS = setOf(
        "HD", "DD", "TV", "TV5", "TV9", "10TV", "HMTV", "NTV", "ABN", "ETV", "GSTV",
        "CNBC", "NDTV", "ABP", "BBC", "MTV", "MNX", "SET", "SAB", "UTV", "B4U", "E24",
        "9X", "9XM", "IBC", "MP", "UP", "UK", "USA", "SVBC", "PTV", "ATN", "BTV",
        "V6", "OM", "ID", "MN", "Q", "VH1", "ITV", "FOX", "TLC", "KTV", "WE"
    )

    fun normalize(rawName: String, fallbackRegion: String = ""): NormalizedClown {
        val trimmed = rawName.trim()
        val lowRaw = trimmed.lowercase()

        val prefixMatch = PREFIX_PIPE_REGEX.find(trimmed)
        val prefix = prefixMatch?.value?.trim()?.trimEnd('|')?.trim().orEmpty()
        val isUk = prefix.equals("UK-IN", true) || Regex("\\(uk\\)|\\buk\\b", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)
        val isAsia = prefix.equals("ASIA-IN", true)

        val is4k = Regex("\\b(4k|uhd)\\b", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)
        val isFhd = Regex("\\bfhd\\b", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)
        val isHevc = Regex("\\b(hevc|h\\.?265)\\b", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)
        val isHdExplicit = Regex("\\bhd\\+?|\\b\\d+hd\\b", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)
        val isHd = is4k || isFhd || isHevc || isHdExplicit

        val tierLabel = when {
            is4k -> "4K"
            isFhd -> "FHD"
            isHevc -> "HEVC"
            isHdExplicit -> "HD"
            else -> "SD"
        }
        val regionLabel = when {
            isUk -> "UK"
            isAsia -> "Asia"
            else -> ""
        }
        val sourceLabel = listOf(tierLabel, regionLabel).filter { it.isNotEmpty() }.joinToString(" · ")

        val langHint = extractLanguageHint(lowRaw)
        val catHint = extractCategoryHint(lowRaw, fallbackRegion)

        var s = trimmed.replace(PREFIX_PIPE_REGEX, "")
            .replace(PAREN_REGION_REGEX, " ")
            .replace(Regex("\\bUK$", RegexOption.IGNORE_CASE), "")
            .replace(QUALITY_TOKEN_REGEX, " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        // Strip trailing redundant category labels like "DEVOTIONAL" / "MUSIC"
        if (TRAILING_CAT_SUFFIX_REGEX.containsMatchIn(s) && !KEEP_TRAILING_IDENTITY_REGEX.containsMatchIn(s)) {
            s = s.replace(TRAILING_CAT_SUFFIX_REGEX, "").trim()
        }
        // Strip trailing language labels like "IN| KALINGA TV HD ODIA" -> "Kalinga TV HD"
        if (TRAILING_LANG_SUFFIX_REGEX.containsMatchIn(s) && !KEEP_TRAILING_IDENTITY_REGEX.containsMatchIn(s)) {
            s = s.replace(TRAILING_LANG_SUFFIX_REGEX, "").trim()
        }

        // Remove duplicate trailing "TV" only when typo rules standardize it; apply typo rules
        var fixed = s.replace(Regex("\\s+"), " ").trim(' ', '-', '|', ',')
        for ((regex, replacement) in TYPO_RULES) {
            fixed = fixed.replace(regex, replacement)
        }
        fixed = fixed.replace(Regex("\\s+"), " ").trim()

        val cased = formatTitle(fixed)
        val finalName = if (cased.isBlank()) "" else if (isHd) "$cased HD" else cased

        return NormalizedClown(
            displayName = finalName,
            isHd = isHd,
            sourceLabel = sourceLabel,
            langHint = langHint,
            catHint = catHint
        )
    }

    private fun extractLanguageHint(low: String): String = when {
        low.contains("bengali") || low.contains("bangla") -> "Bengali"
        low.contains("gujarati") || low.contains("gujrati") -> "Gujarati"
        low.contains("malayalam") -> "Malayalam"
        low.contains("marathi") -> "Marathi"
        low.contains("telugu") || low.contains("telengana") -> "Telugu"
        low.contains("tamil") -> "Tamil"
        low.contains("kannada") -> "Kannada"
        low.contains("odia") || low.contains("oriya") -> "Odia"
        low.contains("punjabi") -> "Punjabi"
        low.contains("bhojpuri") -> "Bhojpuri"
        low.contains("assamese") -> "Assamese"
        low.contains("urdu") -> "Urdu"
        low.contains(" eng") || low.contains("english") -> "English"
        low.contains("hindi") -> "Hindi"
        else -> ""
    }

    private fun extractCategoryHint(low: String, fallbackRegion: String): String = when {
        low.contains("sport") || low.contains("cricket") || low.contains("jio events") -> "Sports"
        low.contains("news") || low.contains("samachar") || low.contains("24 taas") || low.contains("24 ghanta") || low.contains("24 kalak") || low.contains("asmita") || low.contains("majha") -> "News"
        low.contains("kids") || low.contains("cartoon") || low.contains("nick") || low.contains("pogo") || low.contains("sonic") || low.contains("sony yay") || low.contains("kushi") || low.contains("kochu") -> "Kids"
        low.contains("movie") || low.contains("cinema") || low.contains("cinemalu") || low.contains("bflix") || low.contains("miniplex") || low.contains("gold") || low.contains("utv") || low.contains("pictures") || low.contains("flix") || low.contains("priv") || low.contains("mn+") || low.contains("mnx") || low.contains("romedy") || low.contains("theatre") || low.contains("kadak") || low.contains("dabangg") -> "Movies"
        low.contains("music") || low.contains("musix") || low.contains("mtv") || low.contains("vh1") || low.contains("9x") || low.contains("mastii") || low.contains("sangeet") || low.contains("zing") || low.contains("zoom") || low.contains("showbox") -> "Music"
        low.contains("devotional") || low.contains("aastha") || low.contains("bhajan") || low.contains("sanskar") || low.contains("satsang") || low.contains("bhakti") || low.contains("bakthi") || low.contains("vedic") || low.contains("ishwar") || low.contains("divya") || low.contains("arihant") || low.contains("jinvani") || low.contains("harekrsna") || low.contains("om shanti") || low.contains("dharmam") || low.contains("shalom") || low.contains("sholam") || low.contains("prarthana") || low.contains("islamic") || low.contains("peace of mind") -> "Devotional"
        low.contains("discovery") || low.contains("nat geo") || low.contains("animal planet") || low.contains("history") || low.contains("bbc earth") || low.contains("safari") || low.contains("epic") -> "Infotainment"
        low.contains("good times") || low.contains("fox life") || low.contains("tlc") || low.contains("abhiruchi") || low.contains("vanitha") || low.contains("life") -> "Lifestyle"
        low.contains("comedy") -> "Comedy"
        low.contains("vande gujarat") -> "Educational"
        fallbackRegion.isNotBlank() && !fallbackRegion.equals("India", true) && !fallbackRegion.equals("All", true) -> fallbackRegion
        else -> "Entertainment"
    }

    private fun formatTitle(input: String): String {
        if (input.isBlank()) return ""
        return input.split(' ').filter { it.isNotBlank() }.joinToString(" ") { token ->
            val upper = token.uppercase()
            when {
                token.startsWith("&") && token.length > 1 ->
                    "&" + token.substring(1).lowercase().replaceFirstChar { it.uppercaseChar() }
                upper in ACRONYMS -> upper
                token.all { it.isDigit() || it == '+' || it == '-' || it == '/' } -> token
                token.length <= 2 && token.all { it.isUpperCase() } -> token
                else -> token.lowercase().replaceFirstChar { it.uppercaseChar() }
            }
        }
    }
}
