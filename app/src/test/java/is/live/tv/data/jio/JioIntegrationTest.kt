package `is`.live.tv.data.jio

import `is`.live.tv.data.model.Channel
import `is`.live.tv.data.model.RawStreamSpec
import `is`.live.tv.data.model.StreamSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JioIntegrationTest {

    @Test
    fun notInPlan_detection_matches_code_3012_and_message() {
        assertTrue(JioApiClient.isNotInPlanBody("""{"code":3012,"message":"No eligible plans found"}"""))
        assertTrue(JioApiClient.isNotInPlanBody("""{"code": "3012"}"""))
        assertTrue(JioApiClient.isNotInPlanBody("No eligible plans found"))
        assertFalse(JioApiClient.isNotInPlanBody(""))
        assertFalse(JioApiClient.isNotInPlanBody("""{"code":30120,"message":"Forbidden"}"""))
        assertFalse(JioApiClient.isNotInPlanBody("""{"code":403,"message":"Other"}"""))
    }

    @Test
    fun stream_token_expiry_detection_works() {
        val expiredUrl = "https://jiotvbpkmob.cdn.jio.com/a/index.mpd?__hdnea__=st=100~exp=200~acl=/*~hmac=abc"
        val freshUrl = "https://jiotvbpkmob.cdn.jio.com/a/index.mpd?__hdnea__=st=100~exp=9999999999~acl=/*~hmac=abc"
        val plainUrl = "https://example.com/live.m3u8"

        assertTrue(JioApiClient.isStreamTokenExpired(expiredUrl, nowSec = 300L))
        assertFalse(JioApiClient.isStreamTokenExpired(freshUrl, nowSec = 300L))
        assertFalse(JioApiClient.isStreamTokenExpired(plainUrl, nowSec = 300L))
    }

    @Test
    fun zee_parseM3u_maps_metadata_and_builds_clearkey_jwk() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-name="Zee TV HD" tvg-logo="https://img/zee.png" group-title="Entertainment", Zee TV HD
            #KODIPROP:inputstream.adaptive.manifest_type=mpd
            #KODIPROP:inputstream.adaptive.license_key=7b3d2290787255ac9cdaf43ae31eacce:d0edfa8ebd655926c5e2932d8c59b3d1,bad:pair
            https://jiotvpllive.cdn.jio.com/bpk-tv/ZeeTVHD_BTS/WDVLive/index.mpd?|cookie=__hdnea__=st=1~exp=9999999999~hmac=aa&user-agent=@shoebbro
        """.trimIndent()

        val parsed = ZeeRepository.parseM3u(m3u)
        assertEquals(1, parsed.size)
        val ch = parsed[0]
        assertEquals(167, ch.channelNumber)
        assertEquals("Zee TV HD", ch.name)
        assertEquals("Entertainment", ch.group)
        assertEquals("Hindi", ch.language)
        assertTrue(ch.isMpd)
        assertEquals("@shoebbro", ch.userAgent)

        val pairs = ZeeRepository.validClearKeyPairs(ch.licenseKey)
        assertEquals(1, pairs.size)
        val jwk = ZeeRepository.clearKeyToJwkJson(ch.licenseKey)
        assertTrue(jwk.contains(""""kty":"oct""""))
    }

    @Test
    fun catalog_merger_puts_jio_first_and_falls_back_to_cnc_when_not_in_plan() {
        val cncAajTak = Channel(
            number = 1001,
            name = "Aaj Tak",
            normalizedName = "aaj tak",
            category = "News",
            languages = listOf("Hindi"),
            isHd = false,
            poster = "https://cnc/aaj.jpg",
            sources = listOf(
                StreamSource(
                    addonBase = "https://cncverse.dpdns.org/u/tok",
                    rawCncId = "cnc:aaj",
                    provider = "JioTvPlus",
                    streams = listOf(RawStreamSpec("https://sxcce.dpdns.org/jtv/173.m3u8", "Aaj Tak", "", "News", "", "", "", emptyMap()))
                )
            )
        )
        val jioAajTak = JioChannel(
            id = "173",
            name = "Aaj Tak",
            logoUrl = "https://jio/aaj.png",
            group = "News",
            channelNumber = 173,
            language = "Hindi"
        )
        val jioOnly = JioChannel(
            id = "999",
            name = "Exclusive Jio",
            logoUrl = "",
            group = "Entertainment",
            channelNumber = 999,
            language = "Hindi"
        )

        val catalog = JioTvPlusCatalog(
            listOf(
                JioTvPlusEntry(173, "173", "300001", "Aaj Tak", "Hindi", "News", isHd = false),
                JioTvPlusEntry(999, "999", "300002", "Exclusive Jio", "Hindi", "Entertainment", isHd = false)
            )
        )
        val mergedInPlan = ChannelCatalogMerger.merge(
            cncChannels = listOf(cncAajTak),
            jioChannels = listOf(jioAajTak, jioOnly),
            isJioLoggedIn = true,
            notInPlanIds = emptySet(),
            jioTvPlusCatalog = catalog
        )
        val aaj = mergedInPlan.first { it.normalizedName == "aaj tak" }
        assertEquals(173, aaj.number)
        assertEquals(2, aaj.sources.size)
        assertEquals(ChannelCatalogMerger.PROVIDER_JIO, aaj.sources[0].provider)
        assertEquals("JioTvPlus", aaj.sources[1].provider)
        assertTrue(mergedInPlan.any { it.normalizedName == "exclusive jio" })

        val mergedNotInPlan = ChannelCatalogMerger.merge(
            cncChannels = listOf(cncAajTak),
            jioChannels = listOf(jioAajTak, jioOnly),
            isJioLoggedIn = true,
            notInPlanIds = setOf("173"),
            jioTvPlusCatalog = catalog
        )
        val aajSkipped = mergedNotInPlan.first { it.normalizedName == "aaj tak" }
        assertEquals(173, aajSkipped.number)
        assertEquals(1, aajSkipped.sources.size)
        assertEquals("JioTvPlus", aajSkipped.sources[0].provider)
    }

    @Test
    fun catalog_merger_deduplicates_sony_sports_alias_and_uses_jio_id() {
        val cncSony = Channel(
            number = 5005,
            name = "Sony Ten 3 HD Hindi",
            normalizedName = "sony ten 3 hd hindi",
            category = "Sports",
            languages = listOf("Hindi"),
            isHd = true,
            poster = "",
            sources = listOf(
                StreamSource("https://cncverse.dpdns.org/u/tok", "cnc:s3", "JioTvPlus", emptyList())
            )
        )
        val jioSony = JioChannel(
            id = "892",
            name = "Sony Ten 3 HD Hindi",
            logoUrl = "",
            group = "Sports",
            channelNumber = 892,
            language = "Hindi"
        )
        val zeeSony = JioChannel(
            id = "892",
            name = "Sony Sports Ten 3 HD",
            logoUrl = "",
            group = "Sports",
            channelNumber = 892,
            language = "Hindi",
            isThirdParty = true
        )

        val catalog = JioTvPlusCatalog(
            listOf(JioTvPlusEntry(892, "892", "300892", "Sony Sports Ten 3 Hindi HD", "Hindi", "Sports", isHd = true))
        )
        val merged = ChannelCatalogMerger.merge(
            cncChannels = listOf(cncSony),
            jioChannels = listOf(jioSony, zeeSony),
            isJioLoggedIn = true,
            notInPlanIds = emptySet(),
            jioTvPlusCatalog = catalog
        )
        assertEquals(1, merged.size)
        assertEquals(892, merged[0].number)
        assertEquals(
            listOf(ChannelCatalogMerger.PROVIDER_JIO, ChannelCatalogMerger.PROVIDER_ZEE, "JioTvPlus"),
            merged[0].sources.map { it.provider }
        )
    }

    @Test
    fun catalog_merger_hides_not_in_plan_when_toggled_or_cnc_disabled() {
        val inPlan = JioChannel(id = "10", name = "DD National", logoUrl = "", group = "Entertainment", channelNumber = 10, language = "Hindi")
        val premium = JioChannel(id = "20", name = "Paid HD", logoUrl = "", group = "Movies", channelNumber = 20, language = "Hindi", businessType = "premium")
        val blocked = JioChannel(id = "30", name = "Blocked Ch", logoUrl = "", group = "News", channelNumber = 30, language = "Hindi")
        val zeeAlt = JioChannel(id = "20", name = "Paid HD", logoUrl = "", group = "Movies", channelNumber = 20, language = "Hindi", isThirdParty = true)

        val catalog = JioTvPlusCatalog(
            listOf(
                JioTvPlusEntry(10, "10", "300010", "DD National", "Hindi", "Entertainment", isHd = false),
                JioTvPlusEntry(20, "20", "300020", "Paid HD", "Hindi", "Movies", isHd = true),
                JioTvPlusEntry(30, "30", "300030", "Blocked Ch", "Hindi", "News", isHd = false)
            )
        )
        // Auto-hide when JioTV + ZeeRepo ON and CNCVerse OFF:
        // - inPlan kept (JioTV)
        // - premium kept ONLY if ZeeRepo actually has a fresh stream for id 20
        // - blocked dropped (notInPlan + no alt source)
        val mergedAutoFresh = ChannelCatalogMerger.merge(
            cncChannels = emptyList(),
            jioChannels = listOf(inPlan, premium, blocked, zeeAlt),
            isJioLoggedIn = true,
            notInPlanIds = setOf("30"),
            jioEnabled = true,
            cncEnabled = false,
            zeeEnabled = true,
            hideNotInPlan = false,
            zeeFreshChecker = { id -> id == "20" },
            jioTvPlusCatalog = catalog
        )
        assertEquals(listOf(10, 20), mergedAutoFresh.map { it.number })

        // When ZeeRepo stream is expired/dead, premium channel MUST be hidden immediately
        val mergedAutoDead = ChannelCatalogMerger.merge(
            cncChannels = emptyList(),
            jioChannels = listOf(inPlan, premium, blocked, zeeAlt),
            isJioLoggedIn = true,
            notInPlanIds = setOf("30"),
            jioEnabled = true,
            cncEnabled = false,
            zeeEnabled = true,
            hideNotInPlan = false,
            zeeFreshChecker = { false },
            jioTvPlusCatalog = catalog
        )
        assertEquals(listOf(10), mergedAutoDead.map { it.number })

        // With ZeeRepo OFF too, zero ZeeRepo sources leak and premium without alt source is hidden
        val mergedNoZee = ChannelCatalogMerger.merge(
            cncChannels = emptyList(),
            jioChannels = listOf(inPlan, premium, blocked, zeeAlt),
            isJioLoggedIn = true,
            notInPlanIds = setOf("30"),
            jioEnabled = true,
            cncEnabled = false,
            zeeEnabled = false,
            hideNotInPlan = true,
            zeeFreshChecker = { false },
            jioTvPlusCatalog = catalog
        )
        assertEquals(listOf(10), mergedNoZee.map { it.number })
        assertTrue(mergedNoZee.none { ch -> ch.sources.any { it.provider == ChannelCatalogMerger.PROVIDER_ZEE } })
    }

    @Test
    fun channel_language_collapses_dub_families_only_in_target_categories() {
        val spHi = Channel(
            number = 455, name = "Star Sports 1 Hindi", normalizedName = "star sports 1 hindi",
            category = "Sports", languages = listOf("Hindi"), isHd = false, poster = "",
            sources = listOf(StreamSource("", "", "JioTV", emptyList(), jioChannelId = "455"))
        )
        val spTa = Channel(
            number = 456, name = "Star Sports 1 Tamil", normalizedName = "star sports 1 tamil",
            category = "Sports", languages = listOf("Tamil"), isHd = false, poster = "",
            sources = listOf(StreamSource("", "", "JioTV", emptyList(), jioChannelId = "456"))
        )
        val newsHi = Channel(
            number = 101, name = "ABP Hindi", normalizedName = "abp hindi",
            category = "News", languages = listOf("Hindi"), isHd = false, poster = "",
            sources = listOf(StreamSource("", "", "JioTV", emptyList(), jioChannelId = "101"))
        )
        val newsBn = Channel(
            number = 102, name = "ABP Bengali", normalizedName = "abp bengali",
            category = "News", languages = listOf("Bengali"), isHd = false, poster = "",
            sources = listOf(StreamSource("", "", "JioTV", emptyList(), jioChannelId = "102"))
        )

        val collapsed = ChannelLanguage.collapse(listOf(spHi, spTa, newsHi, newsBn))
        assertEquals(3, collapsed.size)
        val sports = collapsed.first { it.category == "Sports" }
        assertEquals("Star Sports 1", sports.name)
        assertEquals(setOf("Hindi", "Tamil"), sports.languages.toSet())
        assertEquals(setOf("Hindi", "Tamil"), sports.sources.map { it.languageTag }.toSet())
        // News keeps distinct regional channels separate
        assertEquals(2, collapsed.count { it.category == "News" })
    }

    @Test
    fun epg_pickTriple_and_isReplayable_work() {
        val now = 1_700_000_000_000L
        val prev = EpgProgram("Morning News", startMs = now - 3600_000L, stopMs = now - 60_000L, srno = "1234", catchup = true)
        val cur = EpgProgram("Live Show", startMs = now - 60_000L, stopMs = now + 1800_000L, srno = "1235", catchup = true)
        val nxt = EpgProgram("Afternoon Movie", startMs = now + 1800_000L, stopMs = now + 5400_000L)

        val triple = EpgRepository.pickTriple(listOf(prev, cur, nxt), now, fromNative = true)
        assertEquals("Morning News", triple.previous?.title)
        assertEquals("Live Show", triple.current?.title)
        assertEquals("Afternoon Movie", triple.next?.title)
        assertTrue(EpgRepository.isReplayable(channelIsCatchup = true, p = prev, nowMs = now))
        assertFalse(EpgRepository.isReplayable(channelIsCatchup = false, p = prev, nowMs = now))
        assertFalse(EpgRepository.isReplayable(channelIsCatchup = true, p = nxt, nowMs = now))
    }

    @Test
    fun buildGetUrlBody_encodes_live_and_catchup_requests() {
        assertEquals("stream_type=Live&channel_id=173", JioApiClient.buildGetUrlBody("173", null))
        val body = JioApiClient.buildGetUrlBody(
            "173",
            CatchupParams(srno = "240101100", programId = "pid 1", beginMs = 1000L, endMs = 2000L, showtime = "10:00")
        )
        assertTrue(body.startsWith("stream_type=Catchup&channel_id=173"))
        assertTrue(body.contains("srno=240101100"))
        assertTrue(body.contains("programId=pid%201"))
        assertTrue(body.contains("begin=1000&end=2000"))
    }

    @Test
    fun samsung_parseCatalog_filters_region_and_extracts_inline_epg() {
        val sampleJson = """
            {
              "slug": "stvp-{id}",
              "headers": {"User-Agent": "CustomUA/1.0", "X-Test": "1"},
              "regions": {
                "in": {
                  "name": "India",
                  "channels": {
                    "IN1001": {
                      "name": "Samsung News HD",
                      "group": "News",
                      "chno": 12,
                      "logo": "https://img/news.png",
                      "programs": [[1700000000, "Morning Brief"], [1700003600, "Midday Live"]]
                    }
                  }
                },
                "us": {
                  "name": "United States",
                  "channels": {
                    "US2001": {
                      "name": "US Action",
                      "url": "https://custom.example/live.m3u8",
                      "group": "Movies"
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val india = SamsungTvPlusRepository.parseCatalog(sampleJson, "in")
        assertEquals(1, india.channels.size)
        val ch = india.channels[0]
        assertEquals(0, ch.number)
        assertEquals("Samsung News HD", ch.name)
        assertEquals("News", ch.category)
        assertTrue(ch.isHd)
        assertTrue(ch.isCustomPlaylist)
        assertEquals("https://jmp2.uk/stvp-IN1001", ch.sources[0].streams[0].url)
        assertEquals("CustomUA/1.0", ch.sources[0].streams[0].userAgent)
        assertEquals("1", ch.sources[0].streams[0].headers["X-Test"])

        val progs = india.inlineEpg["sam:IN1001"].orEmpty()
        assertEquals(2, progs.size)
        assertEquals("Morning Brief", progs[0].title)
        assertEquals(1700000000000L, progs[0].startMs)
        assertEquals(1700003600000L, progs[0].stopMs)
        assertEquals(listOf("in", "us"), india.availableRegions.map { it.first })

        val all = SamsungTvPlusRepository.parseCatalog(sampleJson, "all")
        assertEquals(2, all.channels.size)
        val usCh = all.channels.first { it.name == "US Action" }
        assertEquals("https://custom.example/live.m3u8", usCh.sources[0].streams[0].url)
    }

    @Test
    fun fastM3u_parseM3u_strips_bom_infers_category_and_merges_all_sources() {
        val m3u = "\uFEFF#EXTM3U\n" +
            "#EXTINF:-1,Aaj Tak\n" +
            "https://fast.example/aajtak.m3u8\n" +
            "#EXTINF:-1,Billiards TV (EU)\n" +
            "https://fast.example/billiards.m3u8\n"

        val xiaomi = FastM3uSourceRepository.parseM3u(m3u, FastM3uSourceRepository.PROVIDER_XIAOMI)
        assertEquals(2, xiaomi.size)
        assertEquals("News", xiaomi[0].category)
        assertEquals("Sports", xiaomi[1].category)
        assertTrue(xiaomi.all { it.isCustomPlaylist })

        val jioAaj = JioChannel(
            id = "173", name = "Aaj Tak", logoUrl = "", group = "News",
            channelNumber = 173, stbNumber = 1001, language = "Hindi"
        )
        val cncAaj = Channel(
            number = 500, name = "Aaj Tak", normalizedName = "aaj tak",
            category = "News", languages = listOf("Hindi"), isHd = false, poster = "",
            sources = listOf(StreamSource("https://cnc.example", "cnc:aaj", "JioTvPlus", emptyList()))
        )
        val catalog = JioTvPlusCatalog(
            listOf(JioTvPlusEntry(508, "173", "300001", "Aaj Tak", "Hindi", "News", isHd = false))
        )
        val merged = ChannelCatalogMerger.merge(
            cncChannels = listOf(cncAaj),
            jioChannels = listOf(jioAaj),
            isJioLoggedIn = true,
            notInPlanIds = emptySet(),
            extraChannels = xiaomi,
            jioTvPlusCatalog = catalog
        )
        val aaj = merged.first { it.name == "Aaj Tak" }
        assertEquals(508, aaj.number)
        assertEquals(listOf("JioTV", "JioTvPlus", "XiaomiTV+"), aaj.sources.map { it.provider })
        val billiards = merged.first { it.name == "Billiards TV" }
        assertTrue("Expected tidy 5101..9999 number, got ${billiards.number}", billiards.number in 5101..9999)
    }

    @Test
    fun streamResolver_keeps_merged_fast_source_when_cnc_disabled_and_respects_explicit_source() {
        val ch = Channel(
            number = 173,
            name = "Aaj Tak",
            normalizedName = "aaj tak",
            category = "News",
            languages = listOf("Hindi"),
            isHd = false,
            poster = "",
            sources = listOf(
                StreamSource("", "", "JioTV", emptyList(), jioChannelId = "173"),
                StreamSource("https://cnc.example", "cnc:aaj", "JioTvPlus", listOf(RawStreamSpec("https://cnc.example/1.m3u8", "Aaj Tak", "", "News", "", "", "", emptyMap()))),
                StreamSource("", "", FastM3uSourceRepository.PROVIDER_XIAOMI, listOf(RawStreamSpec("https://fast.example/1.m3u8", "Aaj Tak", "", "News", "", "", "", emptyMap())))
            )
        )
        val candsNoCnc = `is`.live.tv.player.StreamResolver.buildDirectCandidates(
            channel = ch,
            isJioLoggedIn = true,
            jioEnabled = true,
            cncEnabled = false,
            xiaomiEnabled = true
        )
        assertEquals(listOf("JioTV", FastM3uSourceRepository.PROVIDER_XIAOMI), candsNoCnc.map { it.provider })

        val candsExplicit = `is`.live.tv.player.StreamResolver.buildDirectCandidates(
            channel = ch,
            isJioLoggedIn = true,
            jioEnabled = true,
            cncEnabled = true,
            xiaomiEnabled = true,
            explicitSourceIndex = 2
        )
        assertEquals(FastM3uSourceRepository.PROVIDER_XIAOMI, candsExplicit.first().provider)
    }

    @Test
    fun channelLanguage_prefers_hindi_representative_and_keeps_all_language_sources() {
        val cnTe = Channel(
            number = 166, name = "Cartoon Network Telugu", normalizedName = "cartoon network telugu",
            category = "Kids", languages = listOf("Telugu"), isHd = false, poster = "te.png",
            sources = listOf(StreamSource("", "", "JioTV", emptyList(), jioChannelId = "166"))
        )
        val cnHi = Channel(
            number = 816, name = "Cartoon Network Hindi", normalizedName = "cartoon network hindi",
            category = "Kids", languages = listOf("Hindi"), isHd = false, poster = "hi.png",
            sources = listOf(StreamSource("", "", "JioTV", emptyList(), jioChannelId = "816"))
        )
        val cnTa = Channel(
            number = 817, name = "Cartoon Network Tamil", normalizedName = "cartoon network tamil",
            category = "Kids", languages = listOf("Tamil"), isHd = false, poster = "ta.png",
            sources = listOf(StreamSource("", "", "JioTV", emptyList(), jioChannelId = "817"))
        )
        val collapsed = ChannelLanguage.collapse(listOf(cnTe, cnHi, cnTa))
        assertEquals(1, collapsed.size)
        val cn = collapsed[0]
        assertEquals("Cartoon Network", cn.name)
        assertEquals(816, cn.number)
        assertEquals(setOf("Telugu", "Hindi", "Tamil"), cn.languages.toSet())
        assertEquals(setOf("Telugu", "Hindi", "Tamil"), cn.sources.map { it.languageTag }.toSet())
    }

    @Test
    fun channelClassifier_places_animax_in_kids_japanese_and_refines_fast_categories() {
        val animaxCat = `is`.live.tv.data.lang.ChannelClassifier.refineCategory("Animax", "Entertainment")
        val animaxLangs = `is`.live.tv.data.lang.ChannelClassifier.refineLanguages("Animax", "Entertainment", listOf("English"))
        assertEquals("Kids", animaxCat)
        assertTrue(animaxLangs.contains("Japanese"))
        assertTrue(animaxLangs.contains("English"))

        assertEquals("Kids", `is`.live.tv.data.lang.ChannelClassifier.refineCategory("Naruto", "Entertainment"))
        assertEquals("Business", `is`.live.tv.data.lang.ChannelClassifier.refineCategory("CNBC AWAAZ", "Hindi News"))
        assertEquals("Comedy", `is`.live.tv.data.lang.ChannelClassifier.refineCategory("Kings Of Comedy", "Entertainment"))
        assertEquals("Infotainment", `is`.live.tv.data.lang.ChannelClassifier.refineCategory("Crime Tak", "Entertainment"))
        assertEquals("Music", `is`.live.tv.data.lang.ChannelClassifier.refineCategory("CJ ENM K-POP", "Music"))
        assertTrue(`is`.live.tv.data.lang.ChannelClassifier.refineLanguages("Korean TV", "Entertainment", listOf("English")).contains("Korean"))
        assertEquals("CNN News 18", `is`.live.tv.data.lang.ChannelClassifier.cleanSourceTitle("CNN News 18 India Geo"))
    }

    @Test
    fun channelCatalogMerger_only_jiotv_mode_hides_non_jiotv_channels() {
        val jioAaj = JioChannel(
            id = "173", name = "Aaj Tak", logoUrl = "", group = "News",
            channelNumber = 173, stbNumber = 1001, language = "Hindi"
        )
        val samAnimax = Channel(
            number = 0, name = "Animax", normalizedName = "sam:in:animax",
            category = "Kids", languages = listOf("Japanese", "English"), isHd = false, poster = "",
            sources = listOf(StreamSource("", "", SamsungTvPlusRepository.PROVIDER_SAMSUNG, emptyList(), jioChannelId = "sam:in:animax")),
            isCustomPlaylist = true
        )
        val xiaomiAaj = Channel(
            number = 0, name = "Aaj Tak India Geo", normalizedName = "xiaomi:aajtak",
            category = "News", languages = listOf("Hindi"), isHd = false, poster = "",
            sources = listOf(StreamSource("", "", FastM3uSourceRepository.PROVIDER_XIAOMI, emptyList())),
            isCustomPlaylist = true
        )
        val xiaomiExtra = Channel(
            number = 0, name = "Billiards TV", normalizedName = "xiaomi:billiards",
            category = "Sports", languages = listOf("English"), isHd = false, poster = "",
            sources = listOf(StreamSource("", "", FastM3uSourceRepository.PROVIDER_XIAOMI, emptyList())),
            isCustomPlaylist = true
        )
        val catalog = JioTvPlusCatalog(
            listOf(JioTvPlusEntry(508, "173", "300001", "Aaj Tak", "Hindi", "News", isHd = false))
        )

        val full = ChannelCatalogMerger.merge(
            cncChannels = emptyList(),
            jioChannels = listOf(jioAaj),
            isJioLoggedIn = true,
            notInPlanIds = emptySet(),
            extraChannels = listOf(samAnimax, xiaomiAaj, xiaomiExtra),
            jioTvPlusCatalog = catalog,
            onlyJioTvMode = false
        )
        assertEquals(508, full.first { it.name == "Aaj Tak" }.number)
        assertTrue(full.any { it.name == "Animax" })
        assertTrue(full.any { it.name == "Billiards TV" })

        val onlyJio = ChannelCatalogMerger.merge(
            cncChannels = emptyList(),
            jioChannels = listOf(jioAaj),
            isJioLoggedIn = true,
            notInPlanIds = emptySet(),
            extraChannels = listOf(samAnimax, xiaomiAaj, xiaomiExtra),
            jioTvPlusCatalog = catalog,
            onlyJioTvMode = true
        )
        assertEquals(listOf("Aaj Tak"), onlyJio.map { it.name })
        assertEquals(508, onlyJio.first().number)
        assertEquals(2, onlyJio.first().sources.size)
    }

    @Test
    fun publicIptv_and_subtitleCleaner_work_correctly() {
        val m3u = "\uFEFF#EXTM3U\n" +
            "#EXTINF:-1 tvg-id=\"9XM.in@SD\" tvg-logo=\"https://img/9xm.png\" group-title=\"Music\",9XM (1080p) [Not 24/7]\n" +
            "https://example.org/9xm/master.m3u8\n"
        val channels = PublicIptvRepository.parseM3u(m3u, "in")
        assertEquals(1, channels.size)
        val ch = channels[0]
        assertEquals("9XM", ch.name)
        assertEquals("Music", ch.category)
        assertTrue(ch.languages.contains("Hindi"))
        assertTrue(ch.isHd)
        assertEquals(PublicIptvRepository.PROVIDER_IPTV_ORG, ch.sources[0].provider)

        val cleaned = `is`.live.tv.player.TvPlayerManager.cleanCueLines(
            listOf("Hello", "Hello world", "Hello world", "Next line", "Line 3", "Line 4")
        )
        assertEquals(listOf("Next line", "Line 3", "Line 4"), cleaned)
        assertEquals("9XM", `is`.live.tv.data.lang.ChannelClassifier.cleanSourceTitle("9XM (1080p) [Geo-blocked]"))
    }
}
