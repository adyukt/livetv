package `is`.live.tv.data.jio

import `is`.live.tv.data.lang.ChannelClassifier
import `is`.live.tv.data.lang.LanguageClassifier
import `is`.live.tv.data.model.Channel
import `is`.live.tv.data.model.StreamSource
import `is`.live.tv.data.repo.CatalogRepository
import org.json.JSONObject
import java.io.File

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
        "divyavanitv" to "divyavani"
    )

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

    private fun preferredNumberFor(jch: JioChannel, useStbNumbers: Boolean): Int =
        if (useStbNumbers && jch.stbNumber in 1..9999) jch.stbNumber
        else if (jch.channelNumber in 1..9999) jch.channelNumber
        else 0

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
        useStbNumbers: Boolean = false,
        numberMapFile: File? = null,
        tataPlayNumbers: Map<String, Int> = emptyMap(),
        useDefaultNumbering: Boolean = false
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

                val jioPrefNum = preferredNumberFor(jch, useStbNumbers)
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

        // Ensure zero ZeeRepo sources leak when ZeeRepo is disabled, refine categories/languages
        // before collapsing dub families so Tata Play / Default / stable numbering matches collapsed names.
        val preCollapsed = byKey.values.map { ch ->
            val sanitizedSources = if (!zeeEnabled) ch.sources.filterNot { it.provider == PROVIDER_ZEE } else ch.sources
            ch.copy(
                sources = sanitizedSources,
                category = ChannelClassifier.refineCategory(ch.name, ch.category),
                languages = ChannelClassifier.refineLanguages(ch.name, ch.category, ch.languages)
            )
        }
        val collapsed = ChannelLanguage.collapse(preCollapsed)

        fun canonFor(ch: Channel): String = canonicalKey(ch.name).ifEmpty { ch.normalizedName }

        val numbered: List<Channel> = if (useDefaultNumbering) {
            // Contiguous 101+ organized numbering: Category -> Language (Hindi first) ->
            // JioTV ID order (then non-JioTV alphabetically), with SD + HD paired adjacent.
            DefaultChannelNumbering.assign(
                channels = collapsed,
                jioOrderByKey = jioOrderByKey,
                canonKeyOf = ::canonFor,
                startNumber = 101
            )
        } else {
            // Load persisted canonicalKey -> channel number map so toggling sources never shifts numbers.
            val persistedNumbers = loadNumberMap(numberMapFile)
            val reservedNumbers = persistedNumbers.values.filter { it in 1..9999 }.toHashSet()
            val usedNumbers = HashSet<Int>()
            val maxKnown = maxOf(
                collapsed.maxOfOrNull { if (it.number in 1..9999 && !it.isCustomPlaylist) it.number else 0 } ?: 0,
                reservedNumbers.maxOrNull() ?: 0
            )
            var cursor = if (maxKnown in 1..8500) {
                ((maxKnown / 500) + 1) * 500 + 1
            } else {
                101
            }
            val nextNumberMap = LinkedHashMap<String, Int>(persistedNumbers)
            var numberMapChanged = false

            fun preferredTargetNum(canonKey: String, ch: Channel): Int {
                val tpNum = tataPlayNumbers[canonKey]
                if (tpNum != null && tpNum in 1..9999) return tpNum
                if (!ch.isCustomPlaylist && ch.number in 1..9999) return ch.number
                val persisted = persistedNumbers[canonKey]
                if (persisted != null && persisted in 1..9999) return persisted
                if (ch.number in 1..9999) return ch.number
                return 0
            }

            val out = collapsed.map { canonFor(it) to it }.sortedWith(
                compareBy<Pair<String, Channel>> { it.second.isCustomPlaylist && (tataPlayNumbers[it.first] ?: 0) !in 1..9999 }
                    .thenBy { preferredTargetNum(it.first, it.second) <= 0 }
                    .thenBy { (tataPlayNumbers[it.first] ?: 0) !in 1..9999 }
                    .thenBy { preferredTargetNum(it.first, it.second).takeIf { n -> n in 1..9999 } ?: Int.MAX_VALUE }
                    .thenBy { it.second.name }
            ).map { (canonKey, ch) ->
                val candidateNum = preferredTargetNum(canonKey, ch)
                val finalNum = if (candidateNum in 1..9999 && usedNumbers.add(candidateNum)) {
                    candidateNum
                } else {
                    while (cursor <= 9999 && (cursor in reservedNumbers || !usedNumbers.add(cursor))) cursor++
                    val allocated = if (cursor <= 9999) cursor++ else {
                        var c2 = 1
                        while (c2 <= 9999 && !usedNumbers.add(c2)) c2++
                        c2
                    }
                    reservedNumbers.add(allocated)
                    allocated
                }
                if (nextNumberMap[canonKey] != finalNum) {
                    nextNumberMap[canonKey] = finalNum
                    numberMapChanged = true
                }
                ch.copy(number = finalNum)
            }
            if (numberMapChanged && numberMapFile != null) {
                saveNumberMap(numberMapFile, nextNumberMap)
            }
            out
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

    private fun loadNumberMap(file: File?): Map<String, Int> {
        if (file == null || !file.exists() || file.length() == 0L) return emptyMap()
        return try {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val out = LinkedHashMap<String, Int>(obj.length())
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optInt(k, 0)
                if (v in 1..9999) out[k] = v
            }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun saveNumberMap(file: File, map: Map<String, Int>) {
        try {
            val obj = JSONObject()
            for ((k, v) in map) {
                if (v in 1..9999) obj.put(k, v)
            }
            ZeeRepository.writeFileAtomically(file, obj.toString())
        } catch (_: Exception) {
        }
    }
}
