package `is`.live.tv.player

import `is`.live.tv.data.jio.ChannelCatalogMerger
import `is`.live.tv.data.jio.ClownIptvNormalizer
import `is`.live.tv.data.jio.FastM3uSourceRepository
import `is`.live.tv.data.jio.JioApiClient
import `is`.live.tv.data.jio.JioClock
import `is`.live.tv.data.jio.PenguPlayRepository
import `is`.live.tv.data.jio.PublicIptvRepository
import `is`.live.tv.data.jio.SamsungTvPlusRepository
import `is`.live.tv.data.model.Channel
import `is`.live.tv.data.model.StreamPreference
import `is`.live.tv.data.model.StreamSource
import `is`.live.tv.data.prefs.SettingsStore
import `is`.live.tv.data.repo.CncPayloadDecoder
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

sealed class PlaybackCandidate {
    abstract val url: String
    abstract val userAgent: String
    abstract val cookie: String
    abstract val headers: Map<String, String>
    abstract val sourceIndex: Int
    abstract val provider: String

    data class JioAuthLazy(
        val jioChannelId: String,
        override val sourceIndex: Int,
        override val provider: String = ChannelCatalogMerger.PROVIDER_JIO
    ) : PlaybackCandidate() {
        override val url: String = ""
        override val userAgent: String = ""
        override val cookie: String = ""
        override val headers: Map<String, String> = emptyMap()
    }

    data class ZeeAuthLazy(
        val jioChannelId: String,
        override val sourceIndex: Int,
        override val provider: String = ChannelCatalogMerger.PROVIDER_ZEE
    ) : PlaybackCandidate() {
        override val url: String = ""
        override val userAgent: String = ""
        override val cookie: String = ""
        override val headers: Map<String, String> = emptyMap()
    }

    data class PenguAuthLazy(
        val penguId: String,
        val addonBase: String,
        override val sourceIndex: Int,
        override val provider: String = PenguPlayRepository.PROVIDER_PENGU
    ) : PlaybackCandidate() {
        override val url: String = ""
        override val userAgent: String = ""
        override val cookie: String = ""
        override val headers: Map<String, String> = emptyMap()
    }

    data class DirectDashClearKey(
        override val url: String,
        val licenseUrl: String,
        override val userAgent: String,
        override val cookie: String,
        override val headers: Map<String, String>,
        override val sourceIndex: Int,
        override val provider: String = "JioTvPlus",
        val jwkJson: String = ""
    ) : PlaybackCandidate()

    data class DirectDashWidevine(
        override val url: String,
        val licenseUrl: String,
        override val userAgent: String,
        override val cookie: String,
        override val headers: Map<String, String>,
        override val sourceIndex: Int,
        override val provider: String = "JioHotstar2",
        val licenseHeaders: Map<String, String> = emptyMap()
    ) : PlaybackCandidate()

    data class DirectHls(
        override val url: String,
        override val userAgent: String,
        override val cookie: String,
        override val headers: Map<String, String>,
        override val sourceIndex: Int,
        override val provider: String = "JioTvPlus"
    ) : PlaybackCandidate()

    data class BridgeProxyHls(
        override val url: String,
        override val userAgent: String,
        override val cookie: String,
        override val headers: Map<String, String>,
        override val sourceIndex: Int,
        override val provider: String = "Bridge"
    ) : PlaybackCandidate()
}

object StreamResolver {

    const val JTV_DEFAULT_UA =
        "OTT Navigator/1.7.1.4 (Linux;Android 13; en; 1fin92n)"

    fun sourceTier(src: StreamSource): String = when {
        src.provider.equals(ChannelCatalogMerger.PROVIDER_JIO, ignoreCase = true) -> "JioTV"
        src.provider.equals(ChannelCatalogMerger.PROVIDER_ZEE, ignoreCase = true) -> "ZeeRepo"
        src.provider == PenguPlayRepository.PROVIDER_PENGU -> "PenguPlay"
        src.provider.equals(ClownIptvNormalizer.PROVIDER_CLOWN, ignoreCase = true) -> "ClownIPTV"
        src.provider == SamsungTvPlusRepository.PROVIDER_SAMSUNG -> "SamsungTV+"
        src.provider == FastM3uSourceRepository.PROVIDER_XIAOMI -> "XiaomiTV+"
        src.provider == FastM3uSourceRepository.PROVIDER_TCL -> "TCLPlus"
        src.provider == PublicIptvRepository.PROVIDER_IPTV_ORG -> "PublicIPTV"
        src.provider.startsWith("Playlist:") -> "Custom"
        src.addonBase.isNotBlank() ||
            src.provider.equals("JioTvPlus", ignoreCase = true) ||
            src.provider.equals("JioHotstar2", ignoreCase = true) -> "CNCVerse"
        else -> "Custom"
    }

    /**
     * Lightweight background reachability probe for CNCVerse JioTV+/Hotstar streams.
     * Excludes ClownIPTV (probed independently) and maintenance placeholder streams
     * (`DOWN.mp4` / `MAINTENANCE - CONTACT ADMIN`) so "Hide When Unavailable" hides
     * JioTV+ promptly during upstream maintenance outages.
     */
    fun probeCncVerseReachable(cncChannels: List<Channel>, timeoutMs: Int = 6_000): Boolean {
        val cncSources = cncChannels.asSequence()
            .flatMap { it.sources.asSequence() }
            .filter { sourceTier(it) == "CNCVerse" }
            .toList()
        val rawStreams = cncSources.asSequence()
            .flatMap { it.streams.asSequence() }
            .filter { it.url.startsWith("http://", true) || it.url.startsWith("https://", true) }
            .filterNot { ClownIptvNormalizer.isMaintenancePlaceholder(it.title, it.url) }
            .filterNot { isTokenExpiringSoon(it.url, it.cookie, marginSec = 30L) }
            .map { it.url to it.userAgent.ifBlank { JTV_DEFAULT_UA } }
            .distinctBy { it.first }
            .toList()
        val nonJio = rawStreams.filterNot { it.first.contains("cdn.jio.com", ignoreCase = true) }.take(4)
        val jioOnly = rawStreams.filter { it.first.contains("cdn.jio.com", ignoreCase = true) }.take(2)
        val sampleUrls = (nonJio + jioOnly).take(5)
        for ((urlStr, ua) in sampleUrls) {
            if (probeStreamUrlOk(urlStr, ua, timeoutMs)) return true
        }
        return false
    }

    /**
     * Lightweight background reachability probe for CNCVerse ClownIPTV streams.
     * Runs independently from JioTV+ so either section can be hidden when unavailable.
     */
    fun probeClownIptvReachable(channels: List<Channel>, timeoutMs: Int = 6_000): Boolean {
        val sampleUrls = channels.asSequence()
            .flatMap { it.sources.asSequence() }
            .filter { sourceTier(it) == "ClownIPTV" }
            .flatMap { it.streams.asSequence() }
            .filter { it.url.startsWith("http://", true) || it.url.startsWith("https://", true) }
            .filterNot { ClownIptvNormalizer.isMaintenancePlaceholder(it.title, it.url) }
            .map { it.url to it.userAgent.ifBlank { "LiveTV/1.0 (AndroidTV)" } }
            .distinctBy { it.first }
            .take(4)
            .toList()
        for ((urlStr, ua) in sampleUrls) {
            if (probeStreamUrlOk(urlStr, ua, timeoutMs)) return true
        }
        return false
    }

    private fun probeStreamUrlOk(urlStr: String, ua: String, timeoutMs: Int): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", ua)
            }
            val code = conn.responseCode
            JioClock.learn(conn.date)
            if (code in 200..299) {
                val snippet = conn.inputStream.use { inp ->
                    val buf = ByteArray(256)
                    val n = inp.read(buf)
                    if (n > 0) String(buf, 0, n, Charsets.UTF_8) else ""
                }
                snippet.contains("#EXTM3U") || snippet.contains("<MPD") || snippet.isNotBlank()
            } else false
        } catch (_: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    private fun buildEffectiveLanguageOrder(
        preferredLanguageName: String?,
        preferredLanguageOrder: List<String>
    ): List<String> {
        val out = ArrayList<String>(preferredLanguageOrder.size + 1)
        val first = preferredLanguageName?.trim().orEmpty()
        if (first.isNotEmpty()) out.add(first)
        for (lang in preferredLanguageOrder) {
            val clean = lang.trim()
            if (clean.isNotEmpty() && out.none { it.equals(clean, ignoreCase = true) }) {
                out.add(clean)
            }
        }
        return out
    }

    private fun languagePriorityRank(src: StreamSource, langOrder: List<String>): Int {
        if (langOrder.isEmpty()) return 0
        val tag = src.languageTag.trim().lowercase()
        if (tag.isEmpty()) return langOrder.size
        for (i in langOrder.indices) {
            val pref = langOrder[i].lowercase()
            if (tag == pref || tag.startsWith(pref.take(3)) || pref.startsWith(tag.take(3))) {
                return i
            }
        }
        return langOrder.size + 1
    }

    fun orderSourcesForChannel(
        channel: Channel,
        preferredProvider: String? = null,
        preferredLanguageName: String? = null,
        explicitSourceIndex: Int = -1,
        sourceOrder: List<String> = SettingsStore.DEFAULT_SOURCE_ORDER,
        preferredLanguageOrder: List<String> = emptyList()
    ): List<Pair<Int, StreamSource>> {
        val rankMap = HashMap<String, Int>(sourceOrder.size)
        sourceOrder.forEachIndexed { idx, key -> rankMap.putIfAbsent(key, idx) }
        val effectiveLangs = buildEffectiveLanguageOrder(preferredLanguageName, preferredLanguageOrder)
        return channel.sources.mapIndexed { idx, src -> idx to src }
            .sortedWith(
                compareBy(
                    { (idx, src) ->
                        if (explicitSourceIndex >= 0 && idx == explicitSourceIndex) -1
                        else rankMap[sourceTier(src)] ?: sourceOrder.size
                    },
                    { (_, src) ->
                        // Prefer user-chosen languages over non-selected regional dubs within the same tier.
                        languagePriorityRank(src, effectiveLangs)
                    },
                    { (_, src) ->
                        // Within the same tier (e.g. JioTvPlus vs JioHotstar2 inside CNCVerse),
                        // honor remembered preferredProvider before default provider tie-break.
                        if (!preferredProvider.isNullOrBlank() &&
                            src.provider.equals(preferredProvider, ignoreCase = true)
                        ) 0 else 1
                    },
                    { (_, src) ->
                        when {
                            src.provider.equals("JioTvPlus", ignoreCase = true) -> 0
                            src.provider.equals("JioHotstar2", ignoreCase = true) -> 1
                            else -> 2
                        }
                    }
                )
            )
    }

    fun buildDirectCandidates(
        channel: Channel,
        preferredProvider: String? = null,
        notInPlanIds: Set<String> = emptySet(),
        isJioLoggedIn: Boolean = true,
        jioEnabled: Boolean = true,
        cncEnabled: Boolean = true,
        clownEnabled: Boolean = true,
        zeeEnabled: Boolean = true,
        samsungEnabled: Boolean = true,
        xiaomiEnabled: Boolean = true,
        tclEnabled: Boolean = true,
        iptvOrgEnabled: Boolean = true,
        penguEnabled: Boolean = true,
        streamPreference: StreamPreference = StreamPreference.DASH_FIRST,
        preferredLanguageName: String? = null,
        explicitSourceIndex: Int = -1,
        sourceOrder: List<String> = SettingsStore.DEFAULT_SOURCE_ORDER,
        preferredLanguageOrder: List<String> = emptyList()
    ): List<PlaybackCandidate> {
        val result = ArrayList<PlaybackCandidate>()
        for ((sourceIdx, source) in orderSourcesForChannel(
            channel,
            preferredProvider,
            preferredLanguageName,
            explicitSourceIndex,
            sourceOrder,
            preferredLanguageOrder
        )) {
            if (!channel.isCustomPlaylist && source.provider.equals(ChannelCatalogMerger.PROVIDER_JIO, ignoreCase = true)) {
                if (!jioEnabled || !isJioLoggedIn || source.jioChannelId.isBlank() || source.jioChannelId in notInPlanIds) {
                    continue
                }
                result.add(
                    PlaybackCandidate.JioAuthLazy(
                        jioChannelId = source.jioChannelId,
                        sourceIndex = sourceIdx,
                        provider = source.provider
                    )
                )
                continue
            }

            if (!channel.isCustomPlaylist && source.provider.equals(ChannelCatalogMerger.PROVIDER_ZEE, ignoreCase = true)) {
                if (!zeeEnabled || source.jioChannelId.isBlank()) {
                    continue
                }
                result.add(
                    PlaybackCandidate.ZeeAuthLazy(
                        jioChannelId = source.jioChannelId,
                        sourceIndex = sourceIdx,
                        provider = source.provider
                    )
                )
                continue
            }

            if (!channel.isCustomPlaylist && source.provider == PenguPlayRepository.PROVIDER_PENGU) {
                val pid = source.jioChannelId.ifBlank { source.rawCncId }
                if (!penguEnabled || pid.isBlank() || source.addonBase.isBlank()) {
                    continue
                }
                result.add(
                    PlaybackCandidate.PenguAuthLazy(
                        penguId = pid,
                        addonBase = source.addonBase,
                        sourceIndex = sourceIdx,
                        provider = source.provider
                    )
                )
                continue
            }

            val isClown = source.provider.equals(ClownIptvNormalizer.PROVIDER_CLOWN, ignoreCase = true)
            val isSamsung = source.provider == SamsungTvPlusRepository.PROVIDER_SAMSUNG
            val isXiaomi = source.provider == FastM3uSourceRepository.PROVIDER_XIAOMI
            val isTcl = source.provider == FastM3uSourceRepository.PROVIDER_TCL
            val isIptvOrg = source.provider == PublicIptvRepository.PROVIDER_IPTV_ORG
            val isUserPlaylist = source.provider.startsWith("Playlist:")
            if (isClown && !clownEnabled) continue
            if (isSamsung && !samsungEnabled) continue
            if (isXiaomi && !xiaomiEnabled) continue
            if (isTcl && !tclEnabled) continue
            if (isIptvOrg && !iptvOrgEnabled) continue
            if (!isClown && !isSamsung && !isXiaomi && !isTcl && !isIptvOrg && !isUserPlaylist && !channel.isCustomPlaylist && !cncEnabled) continue

            val dashList = ArrayList<PlaybackCandidate>()
            val hlsList = ArrayList<PlaybackCandidate>()

            for (spec in source.streams) {
                val url = spec.url.trim()
                if (url.isEmpty()) continue
                val defaultUa = if (source.provider.equals("JioTvPlus", ignoreCase = true)) {
                    JTV_DEFAULT_UA
                } else {
                    ""
                }
                val ua = spec.userAgent.ifBlank { defaultUa }
                val isDash = url.contains(".mpd", ignoreCase = true)
                val inlineJwk = when {
                    spec.licenseUrl.startsWith("jwk:") -> spec.licenseUrl.removePrefix("jwk:")
                    spec.drmKeys.isNotEmpty() || (spec.keyId.isNotBlank() && spec.key.isNotBlank()) ->
                        CncPayloadDecoder.buildClearKeyJwkJson(spec.drmKeys, spec.keyId, spec.key)
                    else -> ""
                }

                if (isDash) {
                    val hasClearKey = inlineJwk.isNotEmpty() ||
                        spec.licenseUrl.contains("/ck/", ignoreCase = true) ||
                        spec.licenseUrl.contains("clearkey", ignoreCase = true)
                    val isWidevine = !hasClearKey && (
                        source.provider.contains("Hotstar", ignoreCase = true) ||
                            spec.licenseUrl.contains("hotstar", ignoreCase = true) ||
                            spec.licenseUrl.contains("widevine", ignoreCase = true) ||
                            spec.licenseUrl.contains("license", ignoreCase = true)
                        )
                    if (isWidevine && spec.licenseUrl.isNotBlank()) {
                        dashList.add(
                            PlaybackCandidate.DirectDashWidevine(
                                url = url,
                                licenseUrl = spec.licenseUrl,
                                userAgent = ua,
                                cookie = spec.cookie,
                                headers = spec.headers,
                                sourceIndex = sourceIdx,
                                provider = source.provider
                            )
                        )
                    } else {
                        dashList.add(
                            PlaybackCandidate.DirectDashClearKey(
                                url = url,
                                licenseUrl = if (inlineJwk.isNotEmpty()) "" else spec.licenseUrl,
                                userAgent = ua,
                                cookie = spec.cookie,
                                headers = spec.headers,
                                sourceIndex = sourceIdx,
                                provider = source.provider,
                                jwkJson = inlineJwk
                            )
                        )
                    }
                } else {
                    hlsList.add(
                        PlaybackCandidate.DirectHls(
                            url = url,
                            userAgent = ua,
                            cookie = spec.cookie,
                            headers = spec.headers,
                            sourceIndex = sourceIdx,
                            provider = source.provider
                        )
                    )
                }
            }

            val allForSource = when (streamPreference) {
                StreamPreference.HLS_FIRST -> hlsList + dashList
                StreamPreference.DASH_FIRST -> dashList + hlsList
            }
            val fresh = allForSource.filterNot { isCandidateTokenExpired(it) }
            if (fresh.isNotEmpty()) {
                result.addAll(fresh)
            } else {
                result.addAll(allForSource)
            }
        }
        return result
    }

    fun isCncCandidate(cand: PlaybackCandidate, channel: Channel? = null): Boolean {
        if (cand is PlaybackCandidate.JioAuthLazy ||
            cand is PlaybackCandidate.ZeeAuthLazy ||
            cand is PlaybackCandidate.PenguAuthLazy
        ) return false
        if (cand.provider.equals(ClownIptvNormalizer.PROVIDER_CLOWN, ignoreCase = true)) return false
        val tier = channel?.sources?.getOrNull(cand.sourceIndex)?.let { sourceTier(it) }
        if (tier != null) return tier == "CNCVerse"
        return cand.provider.equals("JioTvPlus", ignoreCase = true) ||
            cand.provider.equals("JioHotstar2", ignoreCase = true) ||
            cand.provider.equals("Bridge", ignoreCase = true) ||
            cand.url.contains("sxcce.dpdns.org", ignoreCase = true) ||
            cand.url.contains("/d/live.m3u8", ignoreCase = true)
    }

    fun isTokenExpiringSoon(
        urlOrToken: String,
        cookie: String = "",
        marginSec: Long = 90L,
        nowSec: Long = JioClock.nowMs() / 1000L
    ): Boolean {
        fun check(s: String): Boolean {
            if (s.isBlank()) return false
            val tok = JioApiClient.extractHdneaToken(s).ifBlank {
                if (s.contains("exp=") && s.contains("~hmac=")) s else ""
            }
            if (tok.isBlank()) return false
            val exp = JioApiClient.extractTokenExpiryEpochSec(tok)
            return exp > 0L && (nowSec + marginSec) >= exp
        }
        return check(urlOrToken) || check(cookie)
    }

    fun rewriteWithHdneaToken(url: String, cookie: String, freshToken: String): Pair<String, String> {
        if (freshToken.isBlank()) return url to cookie
        val newUrl = when {
            url.contains("__hdnea__=") -> {
                val before = url.substringBefore("__hdnea__=")
                val after = url.substringAfter("__hdnea__=")
                val tail = if (after.contains("&")) "&" + after.substringAfter("&") else ""
                "${before}__hdnea__=${freshToken}${tail}"
            }
            url.contains("jio.com", ignoreCase = true) -> {
                val sep = if (url.contains("?")) "&" else "?"
                "${url}${sep}__hdnea__=${freshToken}"
            }
            else -> url
        }
        val newCookie = when {
            cookie.contains("__hdnea__=") -> {
                val before = cookie.substringBefore("__hdnea__=")
                val after = cookie.substringAfter("__hdnea__=")
                val tail = if (after.contains(";")) ";" + after.substringAfter(";") else ""
                "${before}__hdnea__=${freshToken}${tail}"
            }
            url.contains("jio.com", ignoreCase = true) ||
                url.contains("dpdns.org", ignoreCase = true) -> {
                if (cookie.isBlank()) "__hdnea__=$freshToken" else "${cookie.trimEnd(';')}; __hdnea__=$freshToken"
            }
            else -> cookie
        }
        return newUrl to newCookie
    }

    fun applyHdneaTokenToCandidate(cand: PlaybackCandidate, freshToken: String): PlaybackCandidate {
        if (freshToken.isBlank()) return cand
        val (u, c) = rewriteWithHdneaToken(cand.url, cand.cookie, freshToken)
        if (u == cand.url && c == cand.cookie) return cand
        return when (cand) {
            is PlaybackCandidate.DirectDashClearKey -> cand.copy(url = u, cookie = c)
            is PlaybackCandidate.DirectDashWidevine -> cand.copy(url = u, cookie = c)
            is PlaybackCandidate.DirectHls -> cand.copy(url = u, cookie = c)
            is PlaybackCandidate.BridgeProxyHls -> cand.copy(url = u, cookie = c)
            is PlaybackCandidate.JioAuthLazy,
            is PlaybackCandidate.ZeeAuthLazy,
            is PlaybackCandidate.PenguAuthLazy -> cand
        }
    }

    internal fun isCandidateTokenExpired(cand: PlaybackCandidate): Boolean {
        if (cand is PlaybackCandidate.JioAuthLazy ||
            cand is PlaybackCandidate.ZeeAuthLazy ||
            cand is PlaybackCandidate.PenguAuthLazy
        ) return false
        return isTokenExpiringSoon(cand.url, cand.cookie, marginSec = 60L)
    }

    fun hasAnyExpiredDirectToken(channel: Channel): Boolean =
        channel.sources.any { src ->
            sourceTier(src) == "CNCVerse" &&
                src.streams.any { sp -> isTokenExpiringSoon(sp.url, sp.cookie, marginSec = 120L) }
        }

    fun parseBridgeStreamResponse(
        json: String,
        sourceIndex: Int = 0,
        provider: String = "Bridge"
    ): List<PlaybackCandidate> {
        val root = JSONObject(json)
        val arr = root.optJSONArray("streams") ?: return emptyList()
        val proxyCandidates = ArrayList<PlaybackCandidate>()
        val hlsCandidates = ArrayList<PlaybackCandidate>()

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.has("externalUrl") && obj.optString("url", "").isBlank()) continue
            val url = obj.optString("url", "").trim()
            if (url.isEmpty()) continue

            val reqHeaders = obj.optJSONObject("behaviorHints")
                ?.optJSONObject("proxyHeaders")
                ?.optJSONObject("request")
            val headersMap = LinkedHashMap<String, String>()
            var ua = ""
            var cookie = ""
            if (reqHeaders != null) {
                val keys = reqHeaders.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = reqHeaders.optString(k, "")
                    if (v.isNotEmpty()) {
                        if (k.equals("User-Agent", ignoreCase = true)) ua = v
                        else if (k.equals("Cookie", ignoreCase = true)) cookie = v
                        else headersMap[k] = v
                    }
                }
            }

            val isBridgeProxy = url.contains("/d/live.m3u8") || url.startsWith("http://13.")
            if (isBridgeProxy) {
                proxyCandidates.add(
                    PlaybackCandidate.BridgeProxyHls(
                        url = url,
                        userAgent = ua,
                        cookie = cookie,
                        headers = headersMap,
                        sourceIndex = sourceIndex,
                        provider = provider
                    )
                )
            } else {
                hlsCandidates.add(
                    PlaybackCandidate.DirectHls(
                        url = url,
                        userAgent = ua,
                        cookie = cookie,
                        headers = headersMap,
                        sourceIndex = sourceIndex,
                        provider = provider
                    )
                )
            }
        }
        return proxyCandidates + hlsCandidates
    }
}

class PlaybackSession {
    private var generation: Long = 0L
    private var orderedBridgeIndices: List<Int> = emptyList()
    private var nextBridgePos: Int = 0

    @Synchronized
    fun startNewTune(
        ch: Channel,
        preferredProvider: String? = null,
        cncEnabled: Boolean = true,
        sourceOrder: List<String> = SettingsStore.DEFAULT_SOURCE_ORDER,
        preferredLanguageOrder: List<String> = emptyList()
    ): Long {
        generation++
        orderedBridgeIndices = if (cncEnabled) {
            StreamResolver.orderSourcesForChannel(
                ch,
                preferredProvider,
                sourceOrder = sourceOrder,
                preferredLanguageOrder = preferredLanguageOrder
            )
                .filter { (_, src) -> src.addonBase.isNotBlank() && src.rawCncId.isNotBlank() }
                .map { it.first }
        } else {
            emptyList()
        }
        nextBridgePos = 0
        return generation
    }

    @Synchronized
    fun invalidate(): Long {
        generation++
        return generation
    }

    @Synchronized
    fun isActiveGeneration(gen: Long): Boolean = gen == generation

    @Synchronized
    fun nextBridgeSourceIndex(gen: Long): Int {
        if (gen != generation) return -1
        if (nextBridgePos >= orderedBridgeIndices.size) return -1
        return orderedBridgeIndices[nextBridgePos++]
    }
}
