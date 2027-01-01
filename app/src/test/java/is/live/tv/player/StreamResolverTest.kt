package `is`.live.tv.player

import `is`.live.tv.data.model.Channel
import `is`.live.tv.data.model.RawStreamSpec
import `is`.live.tv.data.model.StreamPreference
import `is`.live.tv.data.model.StreamSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamResolverTest {

    @Test
    fun prefers_dash_clearkey_over_hls_for_jioTvPlus_and_sets_ott_navigator_ua() {
        val channel = Channel(
            number = 1,
            name = "IND 24",
            normalizedName = "ind 24",
            category = "News",
            languages = listOf("Hindi"),
            isHd = false,
            poster = "",
            sources = listOf(
                StreamSource(
                    addonBase = "https://cncverse.dpdns.org/u/tok",
                    rawCncId = "cnc:abc",
                    provider = "JioTvPlus",
                    streams = listOf(
                        RawStreamSpec(
                            url = "https://sxcce.dpdns.org/jtv/301007.m3u8",
                            title = "IND 24",
                            poster = "",
                            nation = "News",
                            licenseUrl = "",
                            userAgent = "",
                            cookie = "",
                            headers = emptyMap()
                        ),
                        RawStreamSpec(
                            url = "https://sxcce.dpdns.org/jtv/sun/301007.mpd",
                            title = "IND 24",
                            poster = "",
                            nation = "News",
                            licenseUrl = "https://sxcce.dpdns.org/jtv/ck/301007",
                            userAgent = "",
                            cookie = "",
                            headers = emptyMap()
                        )
                    )
                )
            )
        )

        val candidates = StreamResolver.buildDirectCandidates(channel)
        assertEquals(2, candidates.size)
        val first = candidates[0] as PlaybackCandidate.DirectDashClearKey
        assertEquals("https://sxcce.dpdns.org/jtv/sun/301007.mpd", first.url)
        assertEquals("https://sxcce.dpdns.org/jtv/ck/301007", first.licenseUrl)
        assertEquals(StreamResolver.JTV_DEFAULT_UA, first.userAgent)

        val second = candidates[1] as PlaybackCandidate.DirectHls
        assertEquals("https://sxcce.dpdns.org/jtv/301007.m3u8", second.url)
        assertEquals(StreamResolver.JTV_DEFAULT_UA, second.userAgent)
    }

    @Test
    fun builds_widevine_candidate_with_hotstar_ua_and_cookie_for_jioHotstar2() {
        val channel = Channel(
            number = 2,
            name = "Star Suvarna",
            normalizedName = "star suvarna",
            category = "Entertainment",
            languages = listOf("Kannada"),
            isHd = false,
            poster = "",
            sources = listOf(
                StreamSource(
                    addonBase = "https://cncverse.dpdns.org/u/tok",
                    rawCncId = "cnc:hs1",
                    provider = "JioHotstar2",
                    streams = listOf(
                        RawStreamSpec(
                            url = "https://livetv.hotstar.com/mp1/index.mpd",
                            title = "Star Suvarna",
                            poster = "",
                            nation = "Entertainment",
                            licenseUrl = "https://alex4528.site/jiohotstar/license?id=126",
                            userAgent = "Hotstar;in.startv.hotstar/25",
                            cookie = "hdntl=exp=999",
                            headers = emptyMap()
                        )
                    )
                )
            )
        )

        val candidates = StreamResolver.buildDirectCandidates(channel)
        assertEquals(1, candidates.size)
        val wv = candidates[0] as PlaybackCandidate.DirectDashWidevine
        assertEquals("https://livetv.hotstar.com/mp1/index.mpd", wv.url)
        assertEquals("https://alex4528.site/jiohotstar/license?id=126", wv.licenseUrl)
        assertEquals("Hotstar;in.startv.hotstar/25", wv.userAgent)
        assertEquals("hdntl=exp=999", wv.cookie)
    }

    @Test
    fun orders_direct_candidates_across_merged_sources_before_any_bridge_call() {
        val channel = Channel(
            number = 3,
            name = "Star Plus",
            normalizedName = "star plus",
            category = "Entertainment",
            languages = listOf("Hindi"),
            isHd = false,
            poster = "",
            sources = listOf(
                StreamSource(
                    addonBase = "https://cncverse.dpdns.org/u/tok",
                    rawCncId = "cnc:hs",
                    provider = "JioHotstar2",
                    streams = listOf(
                        RawStreamSpec("https://hs.example/a.mpd", "Star Plus", "", "Entertainment", "https://hs.example/lic", "HS", "c=1", emptyMap())
                    )
                ),
                StreamSource(
                    addonBase = "https://cncverse.dpdns.org/u/tok",
                    rawCncId = "cnc:jtv",
                    provider = "JioTvPlus",
                    streams = listOf(
                        RawStreamSpec("https://sxcce.dpdns.org/jtv/302084.m3u8", "Star Plus", "", "Entertainment", "", "", "", emptyMap())
                    )
                )
            )
        )

        val candidates = StreamResolver.buildDirectCandidates(channel)
        assertEquals(2, candidates.size)
        // Default priority: JioTvPlus first, then JioHotstar2
        assertTrue(candidates[0] is PlaybackCandidate.DirectHls)
        assertTrue(candidates[1] is PlaybackCandidate.DirectDashWidevine)
    }

    @Test
    fun parseBridgeStreamResponse_strips_donation_externalUrl_and_returns_proxy_hls() {
        val responseJson = """
            {
              "streams": [
                {
                  "title": "support",
                  "name": "support the project!",
                  "externalUrl": "https://cncverse.pages.dev"
                },
                {
                  "title": "HLS",
                  "name": "Auto",
                  "url": "https://sxcce.dpdns.org/jtv/301007.m3u8",
                  "behaviorHints": {
                    "proxyHeaders": {
                      "request": {
                        "User-Agent": "OTT Navigator/1.7.1.4"
                      }
                    }
                  }
                },
                {
                  "title": "DASH proxy",
                  "name": "1080p",
                  "url": "http://13.140.224.57:8095/d/live.m3u8?t=tok123"
                }
              ]
            }
        """.trimIndent()

        val bridgeStreams = StreamResolver.parseBridgeStreamResponse(responseJson)
        assertEquals(2, bridgeStreams.size)
        // Prefer bridge proxy HLS (pre-decrypted 1080p multi-bitrate) first as fallback
        assertTrue(bridgeStreams[0] is PlaybackCandidate.BridgeProxyHls)
        assertEquals("http://13.140.224.57:8095/d/live.m3u8?t=tok123", bridgeStreams[0].url)
        assertEquals("https://sxcce.dpdns.org/jtv/301007.m3u8", bridgeStreams[1].url)
        assertEquals("OTT Navigator/1.7.1.4", bridgeStreams[1].userAgent)
    }

    @Test
    fun playback_session_isolates_generations_and_advances_all_bridge_sources() {
        val ch = Channel(
            number = 1,
            name = "Star Plus",
            normalizedName = "star plus",
            category = "Entertainment",
            languages = listOf("Hindi"),
            isHd = false,
            poster = "",
            sources = listOf(
                StreamSource("https://a.org/u/t", "cnc:1", "JioHotstar2", emptyList()),
                StreamSource("https://a.org/u/t", "cnc:2", "JioTvPlus", emptyList())
            )
        )
        val session = PlaybackSession()
        val g1 = session.startNewTune(ch)
        assertTrue(session.isActiveGeneration(g1))

        // Next source to fetch for bridge fallback follows JioTvPlus (idx 1) then JioHotstar2 (idx 0)
        assertEquals(1, session.nextBridgeSourceIndex(g1))
        assertEquals(0, session.nextBridgeSourceIndex(g1))
        assertEquals(-1, session.nextBridgeSourceIndex(g1))

        // Rapid zap invalidates g1
        val g2 = session.startNewTune(ch)
        assertTrue(!session.isActiveGeneration(g1))
        assertEquals(-1, session.nextBridgeSourceIndex(g1))
        assertEquals(1, session.nextBridgeSourceIndex(g2))
    }

    @Test
    fun orders_jioTvPlus_before_jioHotstar2_by_default_and_honors_preferred_provider() {
        val channel = Channel(
            number = 10,
            name = "Star Plus",
            normalizedName = "star plus",
            category = "Entertainment",
            languages = listOf("Hindi"),
            isHd = false,
            poster = "",
            sources = listOf(
                StreamSource(
                    "https://a.org/u/t", "cnc:hs", "JioHotstar2",
                    listOf(RawStreamSpec("https://hs.example/a.mpd", "Star Plus", "", "Entertainment", "https://hs.example/lic", "HS", "c=1", emptyMap()))
                ),
                StreamSource(
                    "https://a.org/u/t", "cnc:jtv", "JioTvPlus",
                    listOf(RawStreamSpec("https://sxcce.dpdns.org/jtv/302084.m3u8", "Star Plus", "", "Entertainment", "", "", "", emptyMap()))
                )
            )
        )

        val defaultOrder = StreamResolver.buildDirectCandidates(channel, preferredProvider = null)
        assertEquals("JioTvPlus", defaultOrder[0].provider)
        assertEquals("JioHotstar2", defaultOrder[1].provider)

        val preferredOrder = StreamResolver.buildDirectCandidates(channel, preferredProvider = "JioHotstar2")
        assertEquals("JioHotstar2", preferredOrder[0].provider)
        assertEquals("JioTvPlus", preferredOrder[1].provider)
    }

    @Test
    fun classifies_inline_clearkey_dash_with_cookie_as_clearkey_not_widevine() {
        val channel = Channel(
            number = 11,
            name = "Aaj Tak",
            normalizedName = "aaj tak",
            category = "News",
            languages = listOf("Hindi"),
            isHd = false,
            poster = "",
            sources = listOf(
                StreamSource(
                    addonBase = "https://cncverse.dpdns.org/u/tok",
                    rawCncId = "cnc:aaj",
                    provider = "JioTvPlus",
                    streams = listOf(
                        RawStreamSpec(
                            url = "https://jiotvbpkmob.cdn.jio.com/bpk-tv/Aaj_Tak_MOB/WDVLive/index.mpd",
                            title = "Aaj Tak",
                            poster = "",
                            nation = "News",
                            licenseUrl = "",
                            userAgent = "plaYtv/7.1.4 (Linux;Android 10) 1.0",
                            cookie = "__hdnea__=st=1~exp=9999999999~acl=/*~hmac=aa",
                            headers = emptyMap(),
                            key = "0fda50dff2d23c4bc7e08cf60936606a",
                            keyId = "4715d907e8c1563dbae2a27021f279f8",
                            drmKeys = mapOf("4715d907e8c1563dbae2a27021f279f8" to "0fda50dff2d23c4bc7e08cf60936606a")
                        )
                    )
                )
            )
        )

        val cands = StreamResolver.buildDirectCandidates(channel)
        assertEquals(1, cands.size)
        val ck = cands[0] as PlaybackCandidate.DirectDashClearKey
        assertTrue(ck.jwkJson.contains(""""kty":"oct""""))
        assertEquals("", ck.licenseUrl)
    }

    @Test
    fun prioritizes_zeeRepo_and_jioTV_over_cncverse_and_skips_not_in_plan() {
        val channel = Channel(
            number = 12,
            name = "Aaj Tak",
            normalizedName = "aaj tak",
            category = "News",
            languages = listOf("Hindi"),
            isHd = false,
            poster = "",
            sources = listOf(
                StreamSource(
                    addonBase = "https://cncverse.dpdns.org/u/tok",
                    rawCncId = "cnc:aaj",
                    provider = "JioTvPlus",
                    streams = listOf(RawStreamSpec("https://sxcce.dpdns.org/jtv/173.m3u8", "Aaj Tak", "", "News", "", "", "", emptyMap()))
                ),
                StreamSource(
                    addonBase = "",
                    rawCncId = "",
                    provider = "JioTV",
                    streams = emptyList(),
                    jioChannelId = "173"
                )
            )
        )

        val loggedInOrder = StreamResolver.buildDirectCandidates(channel, isJioLoggedIn = true, notInPlanIds = emptySet())
        assertEquals(2, loggedInOrder.size)
        assertTrue(loggedInOrder[0] is PlaybackCandidate.JioAuthLazy)
        assertEquals("JioTvPlus", loggedInOrder[1].provider)

        val notInPlanOrder = StreamResolver.buildDirectCandidates(channel, isJioLoggedIn = true, notInPlanIds = setOf("173"))
        assertEquals(1, notInPlanOrder.size)
        assertEquals("JioTvPlus", notInPlanOrder[0].provider)

        val loggedOutOrder = StreamResolver.buildDirectCandidates(channel, isJioLoggedIn = false, notInPlanIds = emptySet())
        assertEquals(1, loggedOutOrder.size)
        assertEquals("JioTvPlus", loggedOutOrder[0].provider)

        // Bridge fallback must only return CNCVerse sources (skip empty addonBase/rawCncId)
        val session = PlaybackSession()
        val g = session.startNewTune(channel)
        assertEquals(0, session.nextBridgeSourceIndex(g))
        assertEquals(-1, session.nextBridgeSourceIndex(g))
    }

    @Test
    fun stream_preference_switches_hls_first_vs_dash_first() {
        val ch = Channel(
            number = 100,
            name = "Aaj Tak",
            normalizedName = "aaj tak",
            category = "News",
            languages = listOf("Hindi"),
            isHd = false,
            poster = "",
            sources = listOf(
                StreamSource(
                    addonBase = "https://cncverse.dpdns.org/u/tok",
                    rawCncId = "cnc:a",
                    provider = "JioTvPlus",
                    streams = listOf(
                        RawStreamSpec("https://example.com/a.mpd", "Aaj Tak", "", "News", "", "", "", emptyMap()),
                        RawStreamSpec("https://example.com/a.m3u8", "Aaj Tak", "", "News", "", "", "", emptyMap())
                    )
                )
            )
        )
        val dashFirst = StreamResolver.buildDirectCandidates(ch, streamPreference = StreamPreference.DASH_FIRST)
        assertTrue(dashFirst[0] is PlaybackCandidate.DirectDashClearKey)
        assertTrue(dashFirst[1] is PlaybackCandidate.DirectHls)

        val hlsFirst = StreamResolver.buildDirectCandidates(ch, streamPreference = StreamPreference.HLS_FIRST)
        assertTrue(hlsFirst[0] is PlaybackCandidate.DirectHls)
        assertTrue(hlsFirst[1] is PlaybackCandidate.DirectDashClearKey)
    }

    @Test
    fun preferred_language_prioritizes_matching_languageTag_within_same_provider_tier() {
        val ch = Channel(
            number = 455,
            name = "Star Sports 1",
            normalizedName = "star sports 1",
            category = "Sports",
            languages = listOf("Hindi", "Tamil"),
            isHd = false,
            poster = "",
            sources = listOf(
                StreamSource("", "", "JioTV", emptyList(), jioChannelId = "455", languageTag = "Hindi"),
                StreamSource("", "", "JioTV", emptyList(), jioChannelId = "456", languageTag = "Tamil")
            )
        )
        val cands = StreamResolver.buildDirectCandidates(ch, preferredLanguageName = "Tamil")
        assertEquals(2, cands.size)
        val first = cands[0] as PlaybackCandidate.JioAuthLazy
        assertEquals("456", first.jioChannelId)
    }

    @Test
    fun custom_playlist_plays_even_when_cncverse_disabled() {
        val ch = Channel(
            number = 50001,
            name = "My IPTV Channel",
            normalizedName = "my iptv",
            category = "Others",
            languages = listOf("Others"),
            isHd = false,
            poster = "",
            sources = listOf(
                StreamSource(
                    addonBase = "",
                    rawCncId = "",
                    provider = "My IPTV",
                    streams = listOf(RawStreamSpec("https://iptv.example/live.m3u8", "My IPTV", "", "Others", "", "", "", emptyMap()))
                )
            ),
            isCustomPlaylist = true
        )
        val cands = StreamResolver.buildDirectCandidates(ch, cncEnabled = false, jioEnabled = false, zeeEnabled = false)
        assertEquals(1, cands.size)
        assertTrue(cands[0] is PlaybackCandidate.DirectHls)
    }

    @Test
    fun jio_load_error_policy_retries_jio_403_and_fails_fast_on_outside_manifest() {
        assertTrue(JioLoadErrorHandlingPolicy.isJioHost("jiotvbpkmob.cdn.jio.com"))
        assertTrue(JioLoadErrorHandlingPolicy.isJioHost("jio.com"))
        assertTrue(!JioLoadErrorHandlingPolicy.isJioHost("evil.example.com"))
        assertTrue(JioLoadErrorHandlingPolicy.retryInsteadOfFallback(403, 1, 4, jioHost = true))
        assertTrue(!JioLoadErrorHandlingPolicy.retryInsteadOfFallback(403, 5, 4, jioHost = true))
        assertTrue(!JioLoadErrorHandlingPolicy.retryInsteadOfFallback(403, 1, 4, jioHost = false))
        assertEquals(500L, JioLoadErrorHandlingPolicy.outsideRetryDelayMs(502, 1, isManifest = true))
        assertEquals(1000L, JioLoadErrorHandlingPolicy.outsideRetryDelayMs(502, 2, isManifest = true))
        assertEquals(androidx.media3.common.C.TIME_UNSET, JioLoadErrorHandlingPolicy.outsideRetryDelayMs(502, 3, isManifest = true))
        assertEquals(1500L, JioLoadErrorHandlingPolicy.outsideRetryDelayMs(503, 3, isManifest = false))
        assertEquals(androidx.media3.common.C.TIME_UNSET, JioLoadErrorHandlingPolicy.outsideRetryDelayMs(503, 4, isManifest = false))
    }

    @Test
    fun default_source_order_puts_cncverse_behind_fast_sources_and_honors_custom_order() {
        val ch = Channel(
            number = 173,
            name = "Aaj Tak",
            normalizedName = "aaj tak",
            category = "News",
            languages = listOf("Hindi"),
            isHd = false,
            poster = "",
            sources = listOf(
                StreamSource(
                    addonBase = "https://cncverse.dpdns.org/u/tok",
                    rawCncId = "cnc:aaj",
                    provider = "JioTvPlus",
                    streams = listOf(RawStreamSpec("https://cnc.example/aaj.m3u8", "Aaj Tak", "", "News", "", "", "", emptyMap()))
                ),
                StreamSource("", "", "TCLPlus", listOf(RawStreamSpec("https://tcl.example/aaj.m3u8", "Aaj Tak", "", "News", "", "", "", emptyMap()))),
                StreamSource("", "", "XiaomiTV+", listOf(RawStreamSpec("https://xia.example/aaj.m3u8", "Aaj Tak", "", "News", "", "", "", emptyMap()))),
                StreamSource("", "", "SamsungTV+", listOf(RawStreamSpec("https://sam.example/aaj.m3u8", "Aaj Tak", "", "News", "", "", "", emptyMap()))),
                StreamSource("", "", "JioTV", emptyList(), jioChannelId = "173")
            )
        )

        // Even with stale preferredProvider="JioTvPlus", CNCVerse must stay last under default order
        val defaultCands = StreamResolver.buildDirectCandidates(ch, preferredProvider = "JioTvPlus", isJioLoggedIn = true)
        assertEquals(
            listOf("JioTV", "SamsungTV+", "XiaomiTV+", "TCLPlus", "JioTvPlus"),
            defaultCands.map { it.provider }
        )

        // Custom order moves TCLPlus first and CNCVerse ahead of SamsungTV+
        val customOrder = listOf("TCLPlus", "CNCVerse", "SamsungTV+", "XiaomiTV+", "JioTV", "ZeeRepo", "PublicIPTV", "Custom")
        val customCands = StreamResolver.buildDirectCandidates(ch, isJioLoggedIn = true, sourceOrder = customOrder)
        assertEquals(
            listOf("TCLPlus", "JioTvPlus", "SamsungTV+", "XiaomiTV+", "JioTV"),
            customCands.map { it.provider }
        )
    }
}
