package `is`.live.tv

import `is`.live.tv.data.jio.ChannelCatalogMerger
import `is`.live.tv.data.jio.CustomPlaylistRepository
import `is`.live.tv.data.jio.EpgProgram
import `is`.live.tv.data.jio.EpgRepository
import `is`.live.tv.data.jio.JioApiClient
import `is`.live.tv.data.jio.JioChannel
import `is`.live.tv.data.jio.JioTvPlusCatalog
import `is`.live.tv.data.jio.JioTvPlusEntry
import `is`.live.tv.data.jio.PublicIptvRepository
import `is`.live.tv.data.jio.SamsungTvPlusRepository
import `is`.live.tv.data.jio.TclChannelRepository
import `is`.live.tv.data.jio.XiaomiTvPlusRepository
import `is`.live.tv.data.lang.LanguageClassifier
import `is`.live.tv.data.model.Channel
import `is`.live.tv.data.model.PlaylistConfig
import `is`.live.tv.data.model.RawStreamSpec
import `is`.live.tv.data.model.StreamSource
import `is`.live.tv.data.prefs.SettingsStore
import `is`.live.tv.data.repo.CatalogRepository
import `is`.live.tv.data.repo.HttpStreamFetcher
import `is`.live.tv.player.PlaybackCandidate
import `is`.live.tv.player.StreamRecorder
import `is`.live.tv.player.StreamResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.Base64
import kotlin.io.path.createTempDirectory

class StreamRecorderAndCacheTest {

    @Test
    fun resolveUrlResolvesParentRelativeVariantAgainstRedirectedBase() {
        val redirectedBase = "https://cdn.example.net/v1/master/abc/pb-xyz/samsung_athd.m3u8?aws.sessionId=1"
        val rel = "../../../manifest/abc/pb-xyz/def-123/0.m3u8"
        assertEquals(
            "https://cdn.example.net/v1/manifest/abc/pb-xyz/def-123/0.m3u8",
            StreamRecorder.resolveUrl(redirectedBase, rel)
        )
    }

    @Test
    fun pickVariantsFromMasterSelectsHighestBandwidthAndDefaultAudio() {
        val redirectedBase = "https://cdn.example.net/v1/master/abc/pb-xyz/samsung_athd.m3u8"
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="eng",DEFAULT=NO,URI="../../../audio/eng.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="hin",DEFAULT=YES,URI="../../../audio/hin.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,AUDIO="aud"
            ../../../manifest/abc/pb-xyz/low/0.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=3200000,RESOLUTION=1920x1080,AUDIO="aud"
            ../../../manifest/abc/pb-xyz/high/0.m3u8
        """.trimIndent()
        val (video, audio) = StreamRecorder.pickVariantsFromMaster(redirectedBase, master)
        assertEquals("https://cdn.example.net/v1/manifest/abc/pb-xyz/high/0.m3u8", video)
        assertEquals("https://cdn.example.net/v1/audio/hin.m3u8", audio)
    }

    @Test
    fun cacheOnlyReturnsEmptyImmediatelyWhenNoCacheExists() {
        val dir = createTempDirectory("cache_only_test").toFile()
        try {
            val pls = listOf(PlaylistConfig("p1", "Test", "https://nonexistent.invalid/list.m3u", true, 0))
            assertTrue(CustomPlaylistRepository.loadAll(dir, pls, forceNetwork = false, cacheOnly = true).isEmpty())
            assertTrue(SamsungTvPlusRepository.loadChannels(dir, "in", forceNetwork = false, cacheOnly = true).isEmpty())
            assertTrue(XiaomiTvPlusRepository.loadChannels(dir, "in", forceNetwork = false, cacheOnly = true).isEmpty())
            assertTrue(TclChannelRepository.loadChannels(dir, "in", forceNetwork = false, cacheOnly = true).isEmpty())
            assertTrue(PublicIptvRepository.loadChannels(dir, "in", forceNetwork = false, cacheOnly = true).isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cacheOnlyReadsStaleExistingCustomPlaylistWithoutNetwork() {
        val dir = createTempDirectory("cache_only_stale").toFile()
        try {
            val file = File(dir, "custom_pl_p1.m3u")
            file.writeText(
                """
                #EXTM3U
                #EXTINF:-1 group-title="News",Sample News
                https://example.invalid/live.m3u8
                """.trimIndent()
            )
            file.setLastModified(1_000L) // very stale
            val pls = listOf(PlaylistConfig("p1", "Test", "https://nonexistent.invalid/list.m3u", true, 0))
            val loaded = CustomPlaylistRepository.loadAll(dir, pls, forceNetwork = false, cacheOnly = true)
            assertEquals(1, loaded.size)
            assertEquals("Sample News", loaded.first().name)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun jioTvPlusCatalogNumbersOverrideJioIdsWithoutCollisions() {
        val jioA = JioChannel(
            id = "173",
            name = "Aaj Tak HD",
            logoUrl = "",
            group = "News",
            channelNumber = 508,
            language = "Hindi"
        )
        val jioOther = JioChannel(
            id = "900",
            name = "Other News",
            logoUrl = "",
            group = "News",
            channelNumber = 508,
            language = "Hindi"
        )
        val fastStar = Channel(
            number = 0,
            name = "Star Plus HD",
            normalizedName = "starplushd",
            category = "Entertainment",
            languages = listOf("Hindi"),
            isHd = true,
            poster = "",
            sources = listOf(StreamSource("", "", "SamsungTV+", listOf(RawStreamSpec("https://example.invalid/s.m3u8", "Star Plus HD", "", "Entertainment", "", "", "", emptyMap())))),
            isCustomPlaylist = true
        )
        val catalog = JioTvPlusCatalog(
            listOf(
                JioTvPlusEntry(508, "173", "300001", "Aaj Tak HD", "Hindi", "News", isHd = true),
                JioTvPlusEntry(115, "1132", "301998", "Star Plus HD", "Hindi", "Entertainment", isHd = true)
            )
        )
        val merged = ChannelCatalogMerger.merge(
            cncChannels = emptyList(),
            jioChannels = listOf(jioA, jioOther),
            isJioLoggedIn = true,
            notInPlanIds = emptySet(),
            extraChannels = listOf(fastStar),
            jioTvPlusCatalog = catalog
        )
        val byName = merged.associateBy { it.name }
        assertEquals(508, byName["Aaj Tak HD"]?.number)
        assertEquals(115, byName["Star Plus HD"]?.number)
        assertTrue((byName["Other News"]?.number ?: 0) >= 5101)
    }

    @Test
    fun jioTvPlusCatalogKeepsDistinctChannelEntriesByJioId() {
        val cnHindi = JioChannel("816", "Cartoon Network Hindi", "", "Kids", 816, "Hindi")
        val cnTamil = JioChannel("817", "Cartoon Network Tamil", "", "Kids", 817, "Tamil")
        val catalog = JioTvPlusCatalog(
            listOf(
                JioTvPlusEntry(667, "816", "300501", "Cartoon Network Hindi", "Hindi", "Kids", isHd = false),
                JioTvPlusEntry(668, "817", "300502", "Cartoon Network Tamil", "Tamil", "Kids", isHd = false)
            )
        )
        val merged = ChannelCatalogMerger.merge(
            cncChannels = emptyList(),
            jioChannels = listOf(cnHindi, cnTamil),
            isJioLoggedIn = true,
            notInPlanIds = emptySet(),
            jioTvPlusCatalog = catalog
        )
        assertEquals(667, merged.firstOrNull { it.name == "Cartoon Network Hindi" }?.number)
        assertEquals(668, merged.firstOrNull { it.name == "Cartoon Network Tamil" }?.number)
    }

    @Test
    fun mergedSnapshotRoundTripsAllFieldsAndRejectsMismatchedFingerprint() {
        val dir = createTempDirectory("merged_snapshot_test").toFile()
        try {
            val repo = CatalogRepository(File(dir, "catalog_cache.json"), LanguageClassifier("{}"))
            val snapFile = File(dir, "merged_fast_cache_v1.json")
            val channel = Channel(
                number = 115,
                name = "SET HD",
                normalizedName = "sethd",
                category = "Entertainment",
                languages = listOf("Hindi"),
                isHd = true,
                poster = "https://img.invalid/set.png",
                sources = listOf(
                    StreamSource(
                        addonBase = "https://cncverse.dpdns.org/u/test",
                        rawCncId = "cnc:JioTvPlus::e30",
                        provider = "JioTvPlus",
                        streams = listOf(
                            RawStreamSpec(
                                url = "https://sxcce.dpdns.org/jpf/m/SET_HD.m3u8",
                                title = "SET HD",
                                poster = "",
                                nation = "Entertainment",
                                licenseUrl = "",
                                userAgent = "UA",
                                cookie = "__hdnea__=st=100~exp=9999999999~acl=/*~hmac=deadbeef",
                                headers = mapOf("Origin" to "https://example.invalid")
                            )
                        ),
                        jioChannelId = "414",
                        languageTag = "Hindi",
                        isCatchup = true
                    )
                ),
                jioChannelId = "414",
                businessType = "free",
                isCatchup = true,
                isCustomPlaylist = false
            )

            repo.saveMergedSnapshot(snapFile, "fp-v6-abc", listOf(channel))
            assertNull(repo.loadMergedSnapshot(snapFile, "fp-v6-other"))

            val loaded = repo.loadMergedSnapshot(snapFile, "fp-v6-abc")
            assertNotNull(loaded)
            assertEquals(1, loaded!!.size)
            val rest = loaded.first()
            assertEquals(115, rest.number)
            assertEquals("414", rest.jioChannelId)
            assertEquals("free", rest.businessType)
            assertTrue(rest.isCatchup)
            assertEquals("Hindi", rest.sources.first().languageTag)
            assertTrue(rest.sources.first().isCatchup)
            assertEquals("__hdnea__=st=100~exp=9999999999~acl=/*~hmac=deadbeef", rest.sources.first().streams.first().cookie)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun streamResolverRewritesHdneaTokenAndDetectsMarginExpiry() {
        val oldTok = "st=1000~exp=2000~acl=/*~hmac=oldsig"
        val newTok = "st=3000~exp=9999999999~acl=/*~hmac=newsig"

        assertEquals(oldTok, JioApiClient.extractHdneaToken("__hdnea__=$oldTok; Path=/; HttpOnly"))
        assertTrue(StreamResolver.isTokenExpiringSoon("https://cdn.jio.com/a.ts?__hdnea__=$oldTok", marginSec = 90L, nowSec = 1950L))
        assertFalse(StreamResolver.isTokenExpiringSoon("https://cdn.jio.com/a.ts?__hdnea__=$newTok", marginSec = 90L, nowSec = 1950L))

        val cand = PlaybackCandidate.DirectHls(
            url = "https://sxcce.dpdns.org/jpf/m/SET_HD.m3u8",
            userAgent = "UA",
            cookie = "__hdnea__=$oldTok",
            headers = emptyMap(),
            sourceIndex = 0,
            provider = "JioTvPlus"
        )
        val healed = StreamResolver.applyHdneaTokenToCandidate(cand, newTok)
        assertEquals("https://sxcce.dpdns.org/jpf/m/SET_HD.m3u8", healed.url)
        assertEquals("__hdnea__=$newTok", healed.cookie)

        val jioCand = PlaybackCandidate.DirectDashClearKey(
            url = "https://jiotvmblive.cdn.jio.com/bpk-tv/Set_HD.mpd?__hdnea__=$oldTok&foo=bar",
            licenseUrl = "",
            userAgent = "UA",
            cookie = "__hdnea__=$oldTok",
            headers = emptyMap(),
            sourceIndex = 0,
            provider = "JioTvPlus"
        )
        val healedJio = StreamResolver.applyHdneaTokenToCandidate(jioCand, newTok)
        assertEquals("https://jiotvmblive.cdn.jio.com/bpk-tv/Set_HD.mpd?__hdnea__=$newTok&foo=bar", healedJio.url)
        assertEquals("__hdnea__=$newTok", healedJio.cookie)
    }

    @Test
    fun catalogRepositoryFetchFreshCncChannelUpdatesTokenAndStreams() {
        val base = "https://cnc-mock.invalid/u/test"
        val freshExp = (System.currentTimeMillis() / 1000L) + 7200L
        val freshTok = "st=100~exp=$freshExp~acl=/*~hmac=fresh123"
        val innerJson = """
            [
              {
                "url": "https://sxcce.dpdns.org/jpf/m/SET_HD.m3u8",
                "title": "SET HD",
                "userAgent": "UA",
                "cookie": "__hdnea__=$freshTok"
              }
            ]
        """.trimIndent()
        val rawCncId = "cnc:" + Base64.getUrlEncoder().withoutPadding()
            .encodeToString("JioTvPlus::$innerJson".toByteArray(Charsets.UTF_8))

        val manifestJson = """{"catalogs":[{"type":"tv","id":"cnc_JioTvPlus_tv"}]}"""
        val catalogJson = """{"metas":[{"id":"$rawCncId","name":"SET HD"}]}"""

        val fetcher = object : HttpStreamFetcher {
            override fun openStream(url: String): InputStream {
                val payload = when (url) {
                    "$base/manifest.json" -> manifestJson
                    "$base/catalog/tv/cnc_JioTvPlus_tv.json" -> catalogJson
                    else -> throw IllegalArgumentException("Unexpected URL: $url")
                }
                return ByteArrayInputStream(payload.toByteArray(Charsets.UTF_8))
            }
        }

        try {
            CatalogRepository.clearLatestCncTokens()
            val fresh = CatalogRepository.fetchFreshCncChannel(
                addonBase = base,
                targetName = "SET HD",
                targetNormalizedName = "sethd",
                preferredProvider = "JioTvPlus",
                fetcher = fetcher
            )
            assertNotNull(fresh)
            assertEquals(freshTok, fresh!!.wildcardToken)
            assertEquals(freshTok, CatalogRepository.getLatestCncToken(base))
            assertEquals(1, fresh.specs.size)
            assertEquals("https://sxcce.dpdns.org/jpf/m/SET_HD.m3u8", fresh.specs.first().url)
        } finally {
            CatalogRepository.clearLatestCncTokens()
        }
    }

    @Test
    fun xiaomiAndTclExperimentalLabelsArePresentInSourceOrder() {
        assertTrue(SettingsStore.SOURCE_ORDER_LABELS["XiaomiTV+"]?.contains("Experimental") == true)
        assertTrue(SettingsStore.SOURCE_ORDER_LABELS["TCLPlus"]?.contains("Experimental") == true)
    }

    @Test
    fun xiaomiDiskEpgCachePersistsAndClearsCleanly() {
        val dir = createTempDirectory("xiaomi_epg_disk").toFile()
        try {
            XiaomiTvPlusRepository.clearEpgCache(dir)
            val nowMs = System.currentTimeMillis()
            val cacheFile = File(dir, "xiaomi_epg_cache.json")
            cacheFile.writeText(
                """{"savedAt":$nowMs,"channels":{"65855":[{"t":"Morning News","d":"Live","s":${nowMs - 60_000},"e":${nowMs + 600_000}}]}}"""
            )
            XiaomiTvPlusRepository.preloadDiskEpg(dir)
            val programs = XiaomiTvPlusRepository.getCachedEpg("xia:65855")
            assertEquals(1, programs.size)
            assertEquals("Morning News", programs.first().title)

            XiaomiTvPlusRepository.clearEpgCache(dir)
            assertTrue(XiaomiTvPlusRepository.getCachedEpg("xia:65855").isEmpty())
            assertFalse(cacheFile.exists())
        } finally {
            XiaomiTvPlusRepository.clearEpgCache(dir)
            dir.deleteRecursively()
        }
    }

    @Test
    fun epgRepositoryResolveLiveOrUpcomingIndexNeverReturnsExpiredYesterdayShow() {
        val dec26_2330 = 1798308000_000L // 2026-12-26 23:30 IST
        val dec26_2359 = 1798309799_000L // 2026-12-26 23:59:59 IST
        val dec27_0011 = 1798310460_000L // 2026-12-27 00:11 IST
        val dec27_0030 = 1798311600_000L // 2026-12-27 00:30 IST
        val dec27_0100 = 1798313400_000L // 2026-12-27 01:00 IST

        val expiredOnly = listOf(EpgProgram("Hastinapur Ke Veer", "", dec26_2330, dec26_2359))
        assertNull(EpgRepository.resolveLiveOrUpcomingIndex(expiredOnly, dec27_0011))
        val expiredTriple = EpgRepository.pickTriple(expiredOnly, dec27_0011, true)
        assertNull(expiredTriple.current)
        assertNull(expiredTriple.next)
        assertEquals("Hastinapur Ke Veer", expiredTriple.previous?.title)

        val upcomingOnly = listOf(EpgProgram("Late Night Show", "", dec27_0030, dec27_0100))
        assertEquals(0, EpgRepository.resolveLiveOrUpcomingIndex(upcomingOnly, dec27_0011))
    }

    @Test
    fun epgRepositoryDetectsStaleMidnightDiskCacheAndHandlesJioOffsetShift() {
        val dir = createTempDirectory("epg_midnight_shift").toFile()
        try {
            val dec26_2013 = 1798296180_000L // 2026-12-26 20:13 IST
            val dec26_2330 = 1798308000_000L // 2026-12-26 23:30 IST
            val dec26_2359 = 1798309799_000L // 2026-12-26 23:59:59 IST
            val dec27_0000 = 1798309800_000L // 2026-12-27 00:00 IST
            val dec27_0011 = 1798310460_000L // 2026-12-27 00:11 IST
            val dec27_0030 = 1798311600_000L // 2026-12-27 00:30 IST
            val dec27_0100 = 1798313400_000L // 2026-12-27 01:00 IST
            val dec27_1200 = 1798353000_000L // 2026-12-27 12:00 IST
            val dec27_1300 = 1798356600_000L // 2026-12-27 13:00 IST
            val dec28_1200 = 1798439400_000L // 2026-12-28 12:00 IST
            val dec28_1300 = 1798443000_000L // 2026-12-28 13:00 IST

            // Simulate expired Dec 26 disk cache written 41 minutes ago (< 3h TTL, yet all programmes ended at 23:59)
            val diskDir = File(dir, "epg_native_cache_v1").apply { mkdirs() }
            val diskFile = File(diskDir, "471.json")
            diskFile.writeText("""[{"t":"Hastinapur Ke Veer","s":$dec26_2330,"e":$dec26_2359}]""")
            diskFile.setLastModified(dec26_2330)

            // Server still shifts offset=0 -> Dec 26 and offset=1 -> Dec 27 shortly after midnight
            val repo = EpgRepository(dir) { _, offset, _ ->
                when (offset) {
                    0 -> listOf(EpgProgram("Hastinapur Ke Veer", "", dec26_2330, dec26_2359))
                    1 -> listOf(
                        EpgProgram("Taarak Mehta Now", "", dec27_0000, dec27_0030),
                        EpgProgram("Taarak Mehta Next", "", dec27_0030, dec27_0100),
                        EpgProgram("Midday Show", "", dec27_1200, dec27_1300)
                    )
                    2 -> listOf(EpgProgram("Dec 28 Show", "", dec28_1200, dec28_1300))
                    else -> emptyList()
                }
            }

            // Calling getCachedPrograms first must NOT poison nativeCache with nowMs
            val cachedPreview = repo.getCachedPrograms("471", "Sony SAB HD", nowMs = dec27_0011)
            assertEquals("Hastinapur Ke Veer", cachedPreview.first().title)

            val triple = repo.getProgramsForChannel("471", "Sony SAB HD", preferNativeJio = true, nowMs = dec27_0011)
            assertEquals("Taarak Mehta Now", triple.current?.title)
            assertEquals("Taarak Mehta Next", triple.next?.title)
            assertEquals("Hastinapur Ke Veer", triple.previous?.title)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun epgRepositoryEveningFetchProactivelyLoadsTomorrowForSeamlessMidnightCrossing() {
        val dir = createTempDirectory("epg_evening_lookahead").toFile()
        try {
            val dec25_1200 = 1798180200_000L
            val dec25_1300 = 1798183800_000L
            val dec26_1200 = 1798266600_000L
            val dec26_2130 = 1798300800_000L // 21:30 IST (< 6h from midnight, within 3h TTL of 00:11)
            val dec26_2330 = 1798308000_000L
            val dec26_2359 = 1798309799_000L
            val dec27_0000 = 1798309800_000L
            val dec27_0011 = 1798310460_000L
            val dec27_0030 = 1798311600_000L
            val dec27_0100 = 1798313400_000L
            val dec27_1200 = 1798353000_000L

            var networkCalls = 0
            val repo = EpgRepository(dir) { _, offset, _ ->
                networkCalls++
                when (offset) {
                    -1 -> listOf(EpgProgram("Dec 25 Show", "", dec25_1200, dec25_1300))
                    0 -> listOf(
                        EpgProgram("Day Show", "", dec26_1200, dec26_2330),
                        EpgProgram("Hastinapur Ke Veer", "", dec26_2330, dec26_2359)
                    )
                    1 -> listOf(
                        EpgProgram("Dec 27 First", "", dec27_0000, dec27_0030),
                        EpgProgram("Dec 27 Second", "", dec27_0030, dec27_0100),
                        EpgProgram("Dec 27 Midday", "", dec27_1200, dec27_1200 + 3600_000L)
                    )
                    else -> emptyList()
                }
            }

            // Evening fetch at 21:30 proactively includes offset=1 (Dec 27)
            val evening = repo.getProgramsForChannel("471", "Sony SAB HD", true, nowMs = dec26_2130)
            assertEquals("Day Show", evening.current?.title)
            val callsAfterEvening = networkCalls

            // Crossing midnight within 3h TTL still serves Dec 27 Current + Next with 0 extra network calls
            val afterMidnight = repo.getProgramsForChannel("471", "Sony SAB HD", true, nowMs = dec27_0011)
            assertEquals(callsAfterEvening, networkCalls)
            assertEquals("Dec 27 First", afterMidnight.current?.title)
            assertEquals("Dec 27 Second", afterMidnight.next?.title)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun defaultBannerButtonsHideCaptionsAndRecordByDefault() {
        assertFalse("captions" in SettingsStore.DEFAULT_BANNER_BUTTONS)
        assertFalse("record" in SettingsStore.DEFAULT_BANNER_BUTTONS)
        assertTrue("audio" in SettingsStore.DEFAULT_BANNER_BUTTONS)
        assertTrue("numpad" in SettingsStore.DEFAULT_BANNER_BUTTONS)
        assertTrue("fav" in SettingsStore.DEFAULT_BANNER_BUTTONS)
    }

    @Test
    fun streamResolverPrioritizesUserEnabledLanguagesBeforeExcludedRegionalDubs() {
        val telSrc = StreamSource("", "", "JioTV", emptyList(), jioChannelId = "545", languageTag = "Telugu")
        val tamSrc = StreamSource("", "", "JioTV", emptyList(), jioChannelId = "546", languageTag = "Tamil")
        val hinSrc = StreamSource("", "", "JioTV", emptyList(), jioChannelId = "547", languageTag = "Hindi")
        val untaggedSrc = StreamSource("", "", "JioTV", emptyList(), jioChannelId = "548", languageTag = "")
        val nick = Channel(
            number = 545,
            name = "Nick",
            normalizedName = "nick",
            category = "Kids",
            languages = listOf("Telugu", "Tamil", "Hindi"),
            isHd = false,
            poster = "",
            sources = listOf(telSrc, tamSrc, untaggedSrc, hinSrc)
        )

        val ordered = StreamResolver.orderSourcesForChannel(
            channel = nick,
            preferredProvider = "JioTV",
            preferredLanguageName = null,
            preferredLanguageOrder = listOf("Hindi", "English")
        )
        assertEquals(listOf("Hindi", "", "Telugu", "Tamil"), ordered.map { it.second.languageTag })
    }
}
