package `is`.live.tv.data.jio

import `is`.live.tv.data.lang.ChannelClassifier
import `is`.live.tv.data.lang.LanguageClassifier
import `is`.live.tv.data.model.Channel
import `is`.live.tv.data.model.StreamSource
import `is`.live.tv.data.repo.CatalogRepository

object ChannelCatalogMerger {
    const val PROVIDER_JIO = "JioTV"
    const val PROVIDER_ZEE = "ZeeRepo"

    private val ALNUM_REGEX = Regex("[^a-z0-9]")
    private val BPK_SLUG_REGEX = Regex("/bpk-tv/([^/?]+)/", RegexOption.IGNORE_CASE)

    /**
     * Explicit canonical brand/alias map so duplicates like "Nick" & "Nickelodeon",
     * "SET" & "Sony Entertainment Television", "ABP News India" & "ABP News",
     * "MH 1 News" & "MH One News", etc. collapse into a single channel entry.
     * HD/HD+ variants remain distinct so SD and HD pair adjacent in Default numbering.
     */
    private val CANONICAL_ALIASES: Map<String, String> = mapOf(
        "nick" to "nickelodeon",
        "nickhd" to "nickelodeonhd",
        "nickhdplus" to "nickelodeonhdplus",
        "nickjr" to "nickelodeonjr",
        "nickjunior" to "nickelodeonjr",
        "set" to "sonytv",
        "sethd" to "sonytvhd",
        "sony" to "sonytv",
        "sonyhd" to "sonytvhd",
        "sonyentertainmenttelevision" to "sonytv",
        "sonyentertainmenttelevisionhd" to "sonytvhd",
        "ten1" to "sonyten1",
        "ten1hd" to "sonyten1hd",
        "ten2" to "sonyten2",
        "ten2hd" to "sonyten2hd",
        "ten3" to "sonyten3",
        "ten3hd" to "sonyten3hd",
        "ten5" to "sonyten5",
        "ten5hd" to "sonyten5hd",
        "abpnewsindia" to "abpnews",
        "indiatvnews" to "indiatv",
        "aapkiadalat" to "indiatvaapkiadalat",
        "indiatvyogachannel" to "indiatvyoga",
        "billiardtv" to "billiardstv",
        "tracesportstars" to "tracesportsstars",
        "wedotvmovies" to "wedomovies",
        "rbusiness" to "republicbusiness",
        "animaxasiaindia" to "animax",
        "narutochannel" to "naruto",
        "docubaytv" to "docubay",
        "gousa" to "gousatv",
        "newsstateukup" to "newsstateupuk",
        "newsstatemadhyapradeshchhattisgarh" to "newsstatempcg",
        "newsstatempandchg" to "newsstatempcg",
        "newsstatempchg" to "newsstatempcg",
        "sadhnaplusnews" to "sadhnanewsplus",
        "channeldivya" to "divya",
        "divyatv" to "divya",
        "awakeningtv" to "awakening",
        "bhaktisagartv" to "bhaktisagar",
        "sanskartv" to "sanskar",
        "peaceofmindtv" to "peaceofmind",
        "harekrsnatv" to "harekrsna",
        "jantantratv" to "jantantra",
        "mediaonetv" to "mediaone",
        "mnadutv" to "mnadu",
        "nambikkaitv" to "nambikkai",
        "alankartv" to "alankar",
        "balleballetv" to "balleballe",
        "calvarytv" to "calvary",
        "dangaltv" to "dangal",
        "gangaurtv" to "gangaur",
        "goodnesstv" to "goodness",
        "jinvanichannel" to "jinvani",
        "jinvanitv" to "jinvani",
        "prarthanabhawantv" to "prarthanabhawan",
        "puthuyugamtv" to "puthuyugam",
        "sadhnatv" to "sadhna",
        "santvanichannel" to "santvani",
        "tarangtv" to "tarang",
        "teluguonetv" to "teluguone",
        "vedictv" to "vedic",
        "aapkacolorshd" to "colorshd",
        "colorhd" to "colorshd",
        "colorsoriya" to "colorsodia",
        "colorsoriyahd" to "colorsodiahd",
        "sonyasia" to "sonytv",
        "sonyasiahand" to "sonytvhd",
        "sonyasiahtv" to "sonytvhd",
        "sonychannel" to "sonytv",
        "sonychannelhd" to "sonytvhd",
        "setmax" to "sonymax",
        "setmaxhd" to "sonymaxhd",
        "sabtv" to "sonysab",
        "sabtvhd" to "sonysabhd",
        "goodtimesndtv" to "ndtvgoodtimes",
        "goodtimesndtvhd" to "ndtvgoodtimeshd",
        "goodtimes" to "ndtvgoodtimes",
        "mahamovie" to "mahamovies",
        "mahamoviehd" to "mahamovieshd",
        "amrithatv" to "amritatv",
        "sholamtv" to "shalomtv",
        "siddarthtv" to "sidharthtv",
        "tataskytheatre" to "tataplaytheatre",
        "tataskytheatrehd" to "tataplaytheatrehd",
        "theqyou" to "theq",
        "theqyouhd" to "theqhd",
        "ibcbakthi" to "ibcbhakti",
        "aajtaktez" to "goodnewstoday",
        "gntnews" to "goodnewstoday",
        "goodnewstv" to "goodnewstoday",
        "ndtv247" to "ndtv24x7",
        "dilliaajtakk" to "dilliaajtak",
        "divyavanitv" to "divyavani",
        "discoveryid" to "investigationdiscovery",
        "discoveryidhd" to "investigationdiscoveryhd",
        "colorsbengali" to "colorsbangla",
        "colorsbengalihd" to "colorsbanglahd",
        "pogokids" to "pogo",
        "republicnews" to "republictv",
        "puthiyathalimurai" to "puthiyathalaimurai",
        "lokshahinews" to "lokshahimarathi",
        "zeedelhiharyana" to "zeedelhincrharyana",
        "zeenewsmpchhattisgarh" to "zeemadhyapradeshchhattisgarh",
        "zeenewsmp" to "zeemadhyapradeshchhattisgarh",
        "zeempchhattisgarh" to "zeemadhyapradeshchhattisgarh",
        "zeemp" to "zeemadhyapradeshchhattisgarh",
        "zeenewsup" to "zeeuttarpradeshuttarakhand",
        "zeenewsbihar" to "zeebiharjharkhand",
        "history18" to "historytv18",
        "history18hd" to "historytv18hd",
        "history" to "historytv18",
        "historyhd" to "historytv18hd",
        "historytv" to "historytv18",
        "historytvhd" to "historytv18hd",
        "sonymaxuk" to "sonymax",
        "sonymaxhduk" to "sonymaxhd",
        "sonymax2hduk" to "sonymax2hd",
        "sonytvuk" to "sonytv",
        "sonytvhduk" to "sonytvhd",
        "sonysabuk" to "sonysab",
        "sonysabhduk" to "sonysabhd",
        "colorsuk" to "colors",
        "colorshduk" to "colorshd",
        "colorsrishteyuk" to "colorsrishtey",
        "colorsrishteytv" to "colorsrishtey",
        "colorsrishteytvhd" to "colorsrishteyhd",
        "zeetvuk" to "zeetv",
        "zeetvhduk" to "zeetvhd",
        "zeecinemauk" to "zeecinema",
        "zeecinemahduk" to "zeecinemahd",
        "aajtakuk" to "aajtak",
        "abpnewsuk" to "abpnews",
        "ndtvuk" to "ndtv24x7",
        "b4umoviesuk" to "b4umovies",
        "starvijayindia" to "starvijay"
    )

    private val TRAILING_FEED_SUFFIX_REGEX = Regex("(?:uk|eu|us)$")

    fun canonicalKey(name: String): String {
        var k = ChannelClassifier.cleanSourceTitle(name)
            .lowercase().replace("&", "and").replace(ALNUM_REGEX, "")
        k = k.replace("sonysportsten", "sonyten")
            .replace("chattisgarh", "chhattisgarh")
            .replace("malyalam", "malayalam")
            .replace("pardesh", "pradesh")
            .replace("mezoram", "mizoram")
            .replace("kishar", "kisan")
            .replace("mh1", "mhone")
            .removeSuffix("stb")
            .removeSuffix("digital")
        if (k !in CANONICAL_ALIASES && k !in setOf("news18upuk", "newsstateupuk", "news18upanduk", "newsstateupanduk")) {
            val stripped = k.replace(TRAILING_FEED_SUFFIX_REGEX, "")
            if (stripped.length >= 4 && !stripped.endsWith("up")) {
                k = stripped
            }
        }
        return CANONICAL_ALIASES[k] ?: k
    }

    private fun extractBpkSlug(channel: Channel): String? {
        for (src in channel.sources) {
            for (sp in src.streams) {
                val m = BPK_SLUG_REGEX.find(sp.url) ?: continue
                return m.groupValues[1].lowercase().replace("_mob", "").replace("_bts", "")
            }
        }
        return null
    }

    private val EXTRA_CATEGORY_ORDER: List<String> = listOf(
        "Entertainment",
        "News",
        "Movies",
        "Sports",
        "Kids",
        "Music",
        "Infotainment",
        "Lifestyle",
        "Devotional",
        "Educational",
        "Business",
        "Comedy",
        "Shopping"
    )

    private val EXTRA_LANGUAGE_ORDER: List<String> = listOf(
        "Hindi", "English", "Tamil", "Telugu", "Malayalam", "Kannada",
        "Bengali", "Marathi", "Gujarati", "Punjabi", "Odia", "Bhojpuri",
        "Assamese", "Urdu", "Chhattisgarhi", "Haryanvi", "Nepali", "French",
        "Japanese", "Korean"
    )

    private val QUALITY_SUFFIX_REGEX = Regex("\\s+(?:4k|uhd|fhd|hd\\+?|sd)\\s*$", RegexOption.IGNORE_CASE)

    private fun extraBaseFamilyKey(name: String): String =
        name.trim().replace(QUALITY_SUFFIX_REGEX, "").trim()
            .lowercase().replace("&", "and").replace(ALNUM_REGEX, "")
            .ifEmpty { name.lowercase().replace(ALNUM_REGEX, "") }

    private fun extraQualityRank(ch: Channel): Int {
        val n = ch.name.trim().uppercase()
        return when {
            n.endsWith(" SD") -> 0
            !ch.isHd && !n.endsWith(" HD") && !n.endsWith(" HD+") && !n.endsWith(" FHD") && !n.endsWith(" UHD") && !n.endsWith(" 4K") -> 0
            n.endsWith(" HD") -> 1
            n.endsWith(" HD+") -> 2
            n.endsWith(" FHD") -> 3
            n.endsWith(" UHD") || n.endsWith(" 4K") -> 4
            else -> 1
        }
    }

    private fun extraCategoryRank(cat: String): Pair<Int, String> {
        val trimmed = cat.trim()
        if (trimmed.equals("Others", ignoreCase = true) || trimmed.isEmpty()) return 200 to "Others"
        val idx = EXTRA_CATEGORY_ORDER.indexOfFirst { it.equals(trimmed, ignoreCase = true) }
        return if (idx >= 0) idx to trimmed else 100 to trimmed.lowercase()
    }

    private fun extraLanguageRank(langs: List<String>): Pair<Int, String> {
        val primary = langs.firstOrNull { it.isNotBlank() && !it.equals("Others", ignoreCase = true) }
            ?: return 200 to "Others"
        val idx = EXTRA_LANGUAGE_ORDER.indexOfFirst { it.equals(primary, ignoreCase = true) }
        return if (idx >= 0) idx to primary else 100 to primary.lowercase()
    }

    private fun assignExtraNumbers(channels: List<Channel>, startNumber: Int): List<Channel> {
        if (channels.isEmpty()) return emptyList()
        data class GroupKey(val catRank: Pair<Int, String>, val langRank: Pair<Int, String>, val baseKey: String)
        val grouped = LinkedHashMap<GroupKey, MutableList<Channel>>(channels.size)
        for (ch in channels) {
            val gk = GroupKey(extraCategoryRank(ch.category), extraLanguageRank(ch.languages), extraBaseFamilyKey(ch.name))
            grouped.getOrPut(gk) { ArrayList(2) }.add(ch)
        }
        val sortedGroups = grouped.entries.sortedWith(
            compareBy<Map.Entry<GroupKey, MutableList<Channel>>> { it.key.catRank.first }
                .thenBy { it.key.catRank.second }
                .thenBy { it.key.langRank.first }
                .thenBy { it.key.langRank.second }
                .thenBy { it.key.baseKey }
        )
        val out = ArrayList<Channel>(channels.size)
        var num = startNumber
        for ((_, members) in sortedGroups) {
            for (ch in members.sortedWith(compareBy<Channel> { extraQualityRank(it) }.thenBy { it.name.lowercase() })) {
                out.add(ch.copy(number = num++))
            }
        }
        return out
    }

    fun merge(
        cncChannels: List<Channel>,
        jioChannels: List<JioChannel>,
        isJioLoggedIn: Boolean,
        notInPlanIds: Set<String>,
        jioEnabled: Boolean = true,
        cncEnabled: Boolean = true,
        clownEnabled: Boolean = true,
        zeeEnabled: Boolean = true,
        hideNotInPlan: Boolean = false,
        zeeFreshChecker: (String) -> Boolean = ZeeRepository::hasFreshStream,
        extraChannels: List<Channel> = emptyList(),
        jioTvPlusCatalog: JioTvPlusCatalog = JioTvPlusCatalog.EMPTY,
        onlyJioTvMode: Boolean = false
    ): List<Channel> {
        val activeCnc = if (cncEnabled || clownEnabled) {
            cncChannels.mapNotNull { ch ->
                val keptSources = ch.sources.filter { src ->
                    if (src.provider.equals(ClownIptvNormalizer.PROVIDER_CLOWN, ignoreCase = true)) {
                        clownEnabled
                    } else {
                        cncEnabled
                    }
                }
                if (keptSources.isEmpty()) null else ch.copy(sources = keptSources)
            }
        } else emptyList()
        val hasJioOrZee = jioChannels.isNotEmpty() && (jioEnabled || zeeEnabled)

        val shouldHideNotInPlan = hideNotInPlan || (jioEnabled && !cncEnabled && (!clownEnabled || activeCnc.isEmpty()))
        val byKey = LinkedHashMap<String, Channel>(activeCnc.size + jioChannels.size + extraChannels.size)
        val keyByJioId = HashMap<String, String>(jioChannels.size)
        val keyBySlug = HashMap<String, String>(activeCnc.size)
        val jioOrderByKey = HashMap<String, Int>(jioChannels.size)

        for (ch in activeCnc) {
            if (ChannelClassifier.isJunkTestChannel(ch.name)) continue
            val k = canonicalKey(ch.name).ifEmpty { ch.normalizedName }
            val existing = byKey[k]
            if (existing == null) {
                byKey[k] = ch
                extractBpkSlug(ch)?.let { keyBySlug.putIfAbsent(it, k) }
            } else {
                val mergedSources = (existing.sources + ch.sources).distinctBy {
                    "${it.provider}:${it.rawCncId}:${it.jioChannelId}:${it.streams.firstOrNull()?.url.orEmpty()}"
                }
                val mergedLangs = (existing.languages + ch.languages).distinct()
                byKey[k] = existing.copy(
                    poster = existing.poster.ifBlank { ch.poster },
                    languages = mergedLangs,
                    sources = mergedSources
                )
            }
        }

        if (hasJioOrZee) {
            for (jch in jioChannels) {
                if (ChannelClassifier.isJunkTestChannel(jch.name)) continue
                val canonKey = canonicalKey(jch.name)
                if (canonKey.isEmpty()) continue
                val jioIdOrder = jch.channelNumber.takeIf { it in 1..9999 }
                    ?: jch.id.toIntOrNull()?.takeIf { it in 1..9999 }
                if (jioIdOrder != null) {
                    val prev = jioOrderByKey[canonKey]
                    if (prev == null || jioIdOrder < prev) {
                        jioOrderByKey[canonKey] = jioIdOrder
                    }
                }

                val includeJioDirect = jioEnabled && isJioLoggedIn && jch.id !in notInPlanIds && !jch.isThirdParty
                val includeZee = zeeEnabled && jch.isThirdParty
                val includeJioForZee = jioEnabled && isJioLoggedIn && jch.id !in notInPlanIds && jch.isThirdParty

                val sourcesToAdd = ArrayList<StreamSource>(2)
                if (includeJioDirect || includeJioForZee) {
                    sourcesToAdd.add(
                        StreamSource(
                            addonBase = "",
                            rawCncId = "",
                            provider = PROVIDER_JIO,
                            streams = emptyList(),
                            jioChannelId = jch.id,
                            isCatchup = jch.isCatchup
                        )
                    )
                }
                if (includeZee) {
                    sourcesToAdd.add(
                        StreamSource(
                            addonBase = "",
                            rawCncId = "",
                            provider = PROVIDER_ZEE,
                            streams = emptyList(),
                            jioChannelId = jch.id,
                            isCatchup = jch.isCatchup
                        )
                    )
                }

                val jioSlug = if (jch.streamUrl.isNotBlank()) {
                    BPK_SLUG_REGEX.find(jch.streamUrl)?.groupValues?.get(1)
                        ?.lowercase()?.replace("_mob", "")?.replace("_bts", "")
                } else null

                val matchedKey = keyByJioId[jch.id]
                    ?: byKey[canonKey]?.let { canonKey }
                    ?: jioSlug?.let { keyBySlug[it] }

                val jioPrefNum = jch.channelNumber.takeIf { it in 1..9999 } ?: 0
                val existing = matchedKey?.let { byKey[it] }
                if (existing != null) {
                    val existingClean = existing.sources.filterNot {
                        (it.provider == PROVIDER_JIO || it.provider == PROVIDER_ZEE) && it.jioChannelId == jch.id
                    }
                    val mergedSources = (sourcesToAdd + existingClean).distinctBy {
                        "${it.provider}:${it.rawCncId}:${it.jioChannelId}:${it.streams.firstOrNull()?.url.orEmpty()}"
                    }
                    val preferredNumber = if (jioPrefNum in 1..9999) jioPrefNum else existing.number
                    val updated = existing.copy(
                        number = preferredNumber,
                        poster = existing.poster.ifBlank { jch.logoUrl },
                        sources = mergedSources,
                        jioChannelId = existing.jioChannelId.ifBlank { jch.id },
                        businessType = jch.businessType.ifBlank { existing.businessType },
                        isCatchup = existing.isCatchup || jch.isCatchup
                    )
                    byKey[matchedKey] = updated
                    keyByJioId[jch.id] = matchedKey
                    if (jioIdOrder != null) {
                        val prev = jioOrderByKey[matchedKey]
                        if (prev == null || jioIdOrder < prev) jioOrderByKey[matchedKey] = jioIdOrder
                    }
                } else if (sourcesToAdd.isNotEmpty()) {
                    val normName = LanguageClassifier.normalizeKey(jch.name)
                    val ch = Channel(
                        number = jioPrefNum,
                        name = jch.name,
                        normalizedName = normName,
                        category = CatalogRepository.normalizeCategory(jch.group),
                        languages = listOf(jch.language.ifBlank { "Others" }),
                        isHd = CatalogRepository.isHdName(jch.name),
                        poster = jch.logoUrl,
                        sources = sourcesToAdd,
                        jioChannelId = jch.id,
                        businessType = jch.businessType,
                        isCatchup = jch.isCatchup
                    )
                    byKey[canonKey] = ch
                    keyByJioId[jch.id] = canonKey
                    jioSlug?.let { keyBySlug.putIfAbsent(it, canonKey) }
                }
            }
        }

        // Merge extra FAST/M3U/PenguPlay sources into canonical channels so e.g. "Aaj Tak"
        // appears once with all sources ordered cleanly.
        for (ex in extraChannels) {
            if (ChannelClassifier.isJunkTestChannel(ex.name)) continue
            val k = canonicalKey(ex.name).ifEmpty { ex.normalizedName }
            val existing = byKey[k]
            if (existing != null) {
                val mergedSources = (existing.sources + ex.sources).distinctBy {
                    "${it.provider}:${it.rawCncId}:${it.jioChannelId}:${it.streams.firstOrNull()?.url.orEmpty()}"
                }
                val mergedLangs = (existing.languages + ex.languages).distinct()
                byKey[k] = existing.copy(
                    poster = existing.poster.ifBlank { ex.poster },
                    languages = mergedLangs,
                    sources = mergedSources,
                    jioChannelId = existing.jioChannelId.ifBlank { ex.jioChannelId }
                )
            } else {
                // Keep clean 0 so sequential 1..9999 numbering below never emits absurd 80000+ numbers
                val cleanNum = if (ex.number in 1..9999) ex.number else 0
                byKey[k] = ex.copy(number = cleanNum)
            }
        }

        // Ensure zero ZeeRepo sources leak when ZeeRepo is disabled, and refine categories/languages.
        val sanitized = byKey.values.map { ch ->
            val sanitizedSources = if (!zeeEnabled) ch.sources.filterNot { it.provider == PROVIDER_ZEE } else ch.sources
            ch.copy(
                sources = sanitizedSources,
                category = ChannelClassifier.refineCategory(ch.name, ch.category),
                languages = ChannelClassifier.refineLanguages(ch.name, ch.category, ch.languages)
            )
        }

        val numbered: List<Channel> = if (!jioTvPlusCatalog.isEmpty()) {
            val matchedByNum = LinkedHashMap<Int, Channel>(sanitized.size)
            val unmatched = ArrayList<Channel>(sanitized.size)

            fun upsertMatched(entry: JioTvPlusEntry, ch: Channel) {
                val existing = matchedByNum[entry.number]
                val realExtraLangs = ch.languages.filter { it.isNotBlank() && !it.equals("Others", ignoreCase = true) }
                val combinedLangs = (listOf(entry.language) + realExtraLangs).distinct()
                if (existing == null) {
                    matchedByNum[entry.number] = ch.copy(
                        number = entry.number,
                        name = entry.name,
                        normalizedName = LanguageClassifier.normalizeKey(entry.name),
                        category = entry.category,
                        languages = combinedLangs,
                        isHd = entry.isHd,
                        poster = ch.poster.ifBlank { entry.thumbnail },
                        jioChannelId = ch.jioChannelId.ifBlank { entry.jioId }
                    )
                } else {
                    val mergedSources = (existing.sources + ch.sources).distinctBy {
                        "${it.provider}:${it.rawCncId}:${it.jioChannelId}:${it.streams.firstOrNull()?.url.orEmpty()}"
                    }
                    val mergedLangs = (existing.languages + realExtraLangs)
                        .filter { it.isNotBlank() && !it.equals("Others", ignoreCase = true) }
                        .distinct()
                        .ifEmpty { listOf(entry.language) }
                    matchedByNum[entry.number] = existing.copy(
                        poster = existing.poster.ifBlank { ch.poster }.ifBlank { entry.thumbnail },
                        languages = mergedLangs,
                        sources = mergedSources,
                        jioChannelId = existing.jioChannelId.ifBlank { ch.jioChannelId }.ifBlank { entry.jioId },
                        businessType = existing.businessType.ifBlank { ch.businessType },
                        isCatchup = existing.isCatchup || ch.isCatchup
                    )
                }
            }

            // Pass 1: Direct match against JioTV+ catalog (jio_id -> exact canon -> base -> bare TV/Channel)
            for (ch in sanitized) {
                val entry = jioTvPlusCatalog.match(ch.jioChannelId, ch.name)
                if (entry != null) {
                    upsertMatched(entry, ch)
                } else {
                    unmatched.add(ch)
                }
            }

            // Pass 2: Collapse language dub families among remaining unmatched channels (e.g.
            // "Cartoon Network Hindi" + "Cartoon Network Tamil" -> "Cartoon Network") and re-match
            // against JioTV+ so multi-audio channels snap onto their exact JioTV+ LCN!
            val collapsedUnmatched = ChannelLanguage.collapse(unmatched)
            val trulyExtra = ArrayList<Channel>(collapsedUnmatched.size)
            for (ch in collapsedUnmatched) {
                val entry = jioTvPlusCatalog.match(ch.jioChannelId, ch.name)
                if (entry != null) {
                    upsertMatched(entry, ch)
                } else if (!onlyJioTvMode) {
                    trulyExtra.add(ch)
                }
            }

            if (onlyJioTvMode) {
                matchedByNum.values.sortedBy { it.number }
            } else {
                val maxJioNum = maxOf(
                    jioTvPlusCatalog.entries.maxOfOrNull { it.number } ?: 5000,
                    matchedByNum.keys.maxOrNull() ?: 5000
                )
                val extraStart = ((maxJioNum / 100) + 1) * 100 + 1
                val numberedExtras = assignExtraNumbers(trulyExtra, startNumber = maxOf(5101, extraStart))
                (matchedByNum.values + numberedExtras).sortedWith(compareBy<Channel> { it.number }.thenBy { it.name })
            }
        } else if (onlyJioTvMode) {
            emptyList()
        } else {
            val collapsed = ChannelLanguage.collapse(sanitized)
            assignExtraNumbers(collapsed, startNumber = 101)
        }

        // Hide inactive / not-in-plan channels when toggled OR auto-enabled (JioTV without CNCVerse).
        val filtered = if (hasJioOrZee && shouldHideNotInPlan) {
            numbered.filterNot { ch ->
                if (ch.isCustomPlaylist) return@filterNot false
                val hasAltSource = ch.sources.any { src ->
                    val isClown = src.provider.equals(ClownIptvNormalizer.PROVIDER_CLOWN, ignoreCase = true)
                    (isClown && clownEnabled) ||
                        (!isClown && cncEnabled && src.addonBase.isNotBlank() && src.provider != PenguPlayRepository.PROVIDER_PENGU) ||
                        (zeeEnabled && src.provider == PROVIDER_ZEE && zeeFreshChecker(src.jioChannelId)) ||
                        src.provider == PenguPlayRepository.PROVIDER_PENGU ||
                        src.provider == SamsungTvPlusRepository.PROVIDER_SAMSUNG ||
                        src.provider == FastM3uSourceRepository.PROVIDER_XIAOMI ||
                        src.provider == FastM3uSourceRepository.PROVIDER_TCL ||
                        src.provider == PublicIptvRepository.PROVIDER_IPTV_ORG ||
                        src.provider.startsWith("Playlist:")
                }
                val blockedByPlan = ch.jioChannelId.isNotBlank() &&
                    (ch.jioChannelId in notInPlanIds || ch.businessType.equals("premium", ignoreCase = true))
                (blockedByPlan && !hasAltSource) || ch.sources.isEmpty()
            }
        } else {
            numbered
        }

        return filtered.sortedWith(compareBy<Channel> { it.number }.thenBy { it.name })
    }
}
