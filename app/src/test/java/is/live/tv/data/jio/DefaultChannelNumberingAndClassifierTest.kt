package `is`.live.tv.data.jio

import `is`.live.tv.data.lang.ChannelClassifier
import `is`.live.tv.data.model.Channel
import `is`.live.tv.data.model.RawStreamSpec
import `is`.live.tv.data.model.StreamSource
import `is`.live.tv.data.prefs.SettingsStore
import `is`.live.tv.player.StreamResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultChannelNumberingAndClassifierTest {

    @Test
    fun classifier_fixes_verified_categories_and_languages_without_english_dump() {
        assertEquals("Devotional", ChannelClassifier.refineCategory("Atmadarshan TV", "News"))
        assertEquals("Educational", ChannelClassifier.refineCategory("DD Gyan Darshan", "Devotional"))
        assertEquals("Lifestyle", ChannelClassifier.refineCategory("India TV Yoga Channel", "News"))
        assertEquals("Kids", ChannelClassifier.refineCategory("Chithiram", "Entertainment"))
        assertEquals("Comedy", ChannelClassifier.refineCategory("Sirippoli TV", "Entertainment"))
        assertEquals("Business", ChannelClassifier.refineCategory("R Business", "News"))

        assertEquals(listOf("Bengali"), ChannelClassifier.refineLanguages("ABP Ananda", "News", emptyList()))
        assertEquals(listOf("Gujarati"), ChannelClassifier.refineLanguages("Garvi Gujarat", "News", listOf("Hindi")))
        assertEquals(listOf("Assamese"), ChannelClassifier.refineLanguages("Da News Plus", "News", listOf("Hindi")))
        assertEquals(listOf("Telugu"), ChannelClassifier.refineLanguages("BRK News", "News", listOf("Hindi")))
        assertEquals(listOf("Assamese"), ChannelClassifier.refineLanguages("Rengoni", "Entertainment", listOf("English")))
        assertEquals(listOf("Kannada"), ChannelClassifier.refineLanguages("Suriyan TV", "Movies", listOf("English")))
        assertEquals(listOf("Tamil"), ChannelClassifier.refineLanguages("Nambikkai TV", "Devotional", listOf("English")))
        assertEquals(listOf("Hindi"), ChannelClassifier.refineLanguages("Dangal", "Entertainment", listOf("English")))
        assertEquals(listOf("Others"), ChannelClassifier.refineLanguages("Some Mystery Channel", "Entertainment", emptyList()))
        assertTrue(ChannelClassifier.isJunkTestChannel("TEST14"))
        assertFalse(ChannelClassifier.isJunkTestChannel("Contest TV"))
    }

    @Test
    fun merger_deduplicates_nick_set_abp_mhone_and_drops_test_channels() {
        val nick1 = Channel(
            number = 0, name = "Nick", normalizedName = "nick", category = "Kids",
            languages = listOf("Hindi"), isHd = false, poster = "",
            sources = listOf(StreamSource("", "", "SamsungTV+", emptyList()))
        )
        val nick2 = Channel(
            number = 0, name = "Nickelodeon", normalizedName = "nickelodeon", category = "Kids",
            languages = listOf("Hindi"), isHd = false, poster = "",
            sources = listOf(StreamSource("", "", "PublicIPTV", emptyList()))
        )
        val setHd = Channel(
            number = 0, name = "SET HD", normalizedName = "set hd", category = "Entertainment",
            languages = listOf("Hindi"), isHd = true, poster = "",
            sources = listOf(StreamSource("", "", "JioTvPlus", emptyList()))
        )
        val sonyEntHd = Channel(
            number = 0, name = "Sony Entertainment Television HD", normalizedName = "sony entertainment television hd",
            category = "Entertainment", languages = listOf("Hindi"), isHd = true, poster = "",
            sources = listOf(StreamSource("", "", "PenguPlay", emptyList()))
        )
        val testJunk = Channel(
            number = 0, name = "TEST14", normalizedName = "test14", category = "Kids",
            languages = listOf("English"), isHd = false, poster = "",
            sources = listOf(StreamSource("", "", "PublicIPTV", emptyList()))
        )

        val merged = ChannelCatalogMerger.merge(
            cncChannels = listOf(setHd),
            jioChannels = emptyList(),
            isJioLoggedIn = false,
            notInPlanIds = emptySet(),
            extraChannels = listOf(nick1, nick2, sonyEntHd, testJunk)
        )
        assertEquals(2, merged.size)
        assertTrue(merged.none { it.name.startsWith("TEST") })
        assertEquals(2, merged.first { it.name == "Nick" }.sources.size)
        assertEquals(2, merged.first { it.name == "SET HD" }.sources.size)
    }

    @Test
    fun jiotvplus_catalog_numbers_categories_suffixes_and_only_jiotv_mode() {
        val jioPlus = JioTvPlusCatalog(
            listOf(
                JioTvPlusEntry(115, "1132", "301998", "Star Plus HD", "Hindi", "Entertainment", isHd = true),
                JioTvPlusEntry(128, "291", "300266", "Sony Entertainment Television HD", "Hindi", "Entertainment", isHd = true),
                JioTvPlusEntry(312, "2832", "301001", "Sony MAX HD", "Hindi", "Movies", isHd = true),
                JioTvPlusEntry(355, "2834", "301002", "Sony MAX 2", "Hindi", "Movies", isHd = false),
                JioTvPlusEntry(658, "1373", "302071", "Disney", "Hindi", "Kids", isHd = false)
            )
        )
        val penguSonyMaxUk = Channel(
            number = 0, name = "Sony MAX UK", normalizedName = "sonymaxuk",
            category = "Movies", languages = listOf("Hindi"), isHd = false, poster = "",
            sources = listOf(StreamSource("https://pengu.uk/x", "pp:1", "PenguPlay", emptyList()))
        )
        val penguSonyMaxHd = Channel(
            number = 0, name = "Sony MAX FHD (UK)", normalizedName = "sonymaxhd",
            category = "Movies", languages = listOf("Hindi"), isHd = true, poster = "",
            sources = listOf(StreamSource("https://pengu.uk/x", "pp:2", "PenguPlay", emptyList()))
        )
        val penguSonyMax2Hd = Channel(
            number = 0, name = "Sony MAX 2 HD", normalizedName = "sonymax2hd",
            category = "Movies", languages = listOf("Hindi"), isHd = true, poster = "",
            sources = listOf(StreamSource("https://pengu.uk/x", "pp:3", "PenguPlay", emptyList()))
        )
        val penguSonyTvUk = Channel(
            number = 0, name = "Sony TV FHD (UK)", normalizedName = "sonytvhd",
            category = "Entertainment", languages = listOf("Hindi"), isHd = true, poster = "",
            sources = listOf(StreamSource("https://pengu.uk/x", "pp:4", "PenguPlay", emptyList()))
        )
        val extraNonJio = Channel(
            number = 0, name = "Random FAST Show", normalizedName = "randomfastshow",
            category = "Entertainment", languages = listOf("English"), isHd = false, poster = "",
            sources = listOf(StreamSource("", "", "SamsungTV+", emptyList()))
        )

        val mergedAll = ChannelCatalogMerger.merge(
            cncChannels = emptyList(),
            jioChannels = listOf(JioChannel("1373", "Disney", "", "Kids", 999, "Hindi")),
            isJioLoggedIn = true,
            notInPlanIds = emptySet(),
            extraChannels = listOf(penguSonyMaxUk, penguSonyMaxHd, penguSonyMax2Hd, penguSonyTvUk, extraNonJio),
            jioTvPlusCatalog = jioPlus,
            onlyJioTvMode = false
        )
        // Sony MAX UK + Sony MAX FHD (UK) both map and merge onto 312 Sony MAX HD
        val sonyMax = mergedAll.first { it.number == 312 }
        assertEquals("Sony MAX HD", sonyMax.name)
        assertEquals("Movies", sonyMax.category)
        assertEquals(2, sonyMax.sources.size)
        assertEquals("Sony MAX 2", mergedAll.first { it.number == 355 }.name)
        assertEquals("Sony Entertainment Television HD", mergedAll.first { it.number == 128 }.name)
        assertEquals("Disney", mergedAll.first { it.number == 658 }.name)
        // Non-JioTV channel placed cleanly above 5100 without colliding
        assertTrue(mergedAll.first { it.name == "Random FAST Show" }.number >= 5101)

        // Only JioTV Mode hides non-JioTV channels even though SamsungTV+ is in extraChannels
        val onlyJio = ChannelCatalogMerger.merge(
            cncChannels = emptyList(),
            jioChannels = listOf(JioChannel("1373", "Disney", "", "Kids", 999, "Hindi")),
            isJioLoggedIn = true,
            notInPlanIds = emptySet(),
            extraChannels = listOf(penguSonyMaxUk, penguSonyMaxHd, penguSonyMax2Hd, penguSonyTvUk, extraNonJio),
            jioTvPlusCatalog = jioPlus,
            onlyJioTvMode = true
        )
        assertEquals(listOf(128, 312, 355, 658), onlyJio.map { it.number })
        assertTrue(onlyJio.none { it.name == "Random FAST Show" })

        // Verify unauthenticated JioTV+ API parser filters test channels & normalizes categories/languages
        val apiJson = """
            {"code":200,"data":{
              "302071":{"contentId":"302071","extId":"1373","name":"Disney","language":" Hindi ","genres":["Kids"],"quality":"SD","channelNumber":658,"isPremium":true},
              "304285":{"contentId":"304285","extId":"3625","name":"R Business","language":"English","genres":["Business News"],"quality":"HD","channelNumber":624,"isPremium":false},
              "301920":{"contentId":"301920","extId":"2001","name":"Test TV+","language":"English","genres":["Movies"],"quality":"SD","channelNumber":9901,"isPremium":false}
            }}
        """.trimIndent()
        val parsedApi = JioTvPlusCatalog.parseApiResponse(apiJson)!!
        assertEquals(2, parsedApi.entries.size)
        assertEquals("Business", parsedApi.findByNumber(624)?.category)
        assertEquals("Hindi", parsedApi.findByNumber(658)?.language)
        assertTrue(parsedApi.findByNumber(9901) == null)
    }

    @Test
    fun pengu_normalize_handles_unparen_uk_suffix_and_aliases() {
        assertEquals("Sony Max", PenguPlayRepository.cleanPenguTitle("IN | SONY MAX UK"))
        assertEquals("Sony Max HD", PenguPlayRepository.cleanPenguTitle("IN | SONY MAX FHD UK"))
        assertEquals("News18 UP UK", PenguPlayRepository.cleanPenguTitle("HINDI | NEWS 18 UP UK"))
        assertEquals("Colors Bangla HD", PenguPlayRepository.cleanPenguTitle("IN: Colors_Bengali_HD"))
        assertEquals("Investigation Discovery HD", PenguPlayRepository.cleanPenguTitle("HINDI | DISCOVERY ID HD"))
    }

    @Test
    fun pengu_normalize_and_filter_clutter_by_default() {
        assertEquals(
            "https://pengu.uk/%7B%22auth_token%22%3A%22abc123%22%7D",
            PenguPlayRepository.normalizeBaseUrl("abc123")
        )
        assertEquals(
            "https://pengu.uk/%7B%22auth_token%22%3A%22abc123%22%7D",
            PenguPlayRepository.normalizeBaseUrl("https://pengu.uk/%7B%22auth_token%22%3A%22abc123%22%7D/manifest.json")
        )
        val raw = """
            {"metas":[
              {"id":"pp-live:1","name":"📺 HINDI | COLORS HD","genres":["📺 HINDI | INDIA"]},
              {"id":"pp-live:2","name":"📺 IN | COLORS FHD (UK)","genres":["📺 HINDI | INDIA EU"]},
              {"id":"pp-live:3","name":"📺 IN | COLORS HEVC","genres":["📺 HINDI | INDIA EU"]},
              {"id":"pp-live:4","name":"📺 IN: COLOR HD","genres":["📺 INDIA | ENTERTAINMENT"]},
              {"id":"pp-live:5","name":"📺 IN: Colors_Bengali_HD","genres":["📺 BENGALI | TV"]},
              {"id":"pp-live:6","name":"📺 HINDI | ALANKAR TV","genres":["📺 HINDI | INDIA"]},
              {"id":"pp-live:7","name":"📺 HINDI | ACTOR | SHAHRUKH KHAN HD","genres":["📺 HINDI | INDIA PREMIUM"]},
              {"id":"pp-live:8","name":"📺 IN | HINDI | CINEMA 1 HD","genres":["📺 HINDI | INDIA PREMIUM"]},
              {"id":"pp-live:9","name":"📺 KIDS-PAW PETROL","genres":["📺 INDIA | KIDS"]},
              {"id":"pp-live:10","name":"📺 (AU) (K+ 058) | India v West Indies G1 (2026-09-27 18:20:00)","genres":["📺 SPORTS | K+"]}
            ]}
        """.trimIndent()
        val filtered = PenguPlayRepository.parseCachedMetas(raw, "https://pengu.uk/x", include24x7Movies = false)
        assertEquals(3, filtered.size)

        val colorsHd = filtered.first { it.name == "Colors HD" }
        assertTrue(colorsHd.isHd)
        assertEquals(4, colorsHd.sources.size)
        // Indian HD feeds precede UK FHD and UK HEVC feeds for failover order
        assertEquals(listOf("HD", "HD", "FHD · UK", "HEVC · UK"), colorsHd.sources.map { it.sourceLabel })

        val colorsBengaliHd = filtered.first { it.name == "Colors Bangla HD" }
        assertTrue(colorsBengaliHd.isHd)
        assertEquals("Bengali", colorsBengaliHd.languages.first())

        val alankar = filtered.first { it.name == "Alankar TV" }
        assertEquals("Odia", alankar.languages.first())

        val urls = PenguPlayRepository.parseStreamUrls(
            """{"streams":[
                {"name":"donate","externalUrl":"https://pengu.uk/donate"},
                {"name":"s1","url":"https://pengu.uk/hls/1.m3u8"},
                {"name":"s2","url":"https://pengu.uk/hls/2.m3u8"},
                {"name":"dup","url":"https://pengu.uk/hls/1.m3u8"}
            ]}"""
        )
        assertEquals(listOf("https://pengu.uk/hls/1.m3u8", "https://pengu.uk/hls/2.m3u8"), urls)

        val with24x7 = PenguPlayRepository.parseCachedMetas(raw, "https://pengu.uk/x", include24x7Movies = true)
        assertEquals(6, with24x7.size)
    }

    @Test
    fun clown_iptv_normalizer_and_independent_cncverse_filtering() {
        val n1 = ClownIptvNormalizer.normalize("ASIA-IN| STAR SPORTS 1 HINDI FHD", "India")
        assertEquals("Star Sports 1 Hindi HD", n1.displayName)
        assertTrue(n1.isHd)
        assertEquals("FHD · Asia", n1.sourceLabel)
        assertEquals("Sports", n1.catHint)
        assertEquals("Hindi", n1.langHint)

        val n2 = ClownIptvNormalizer.normalize("IN| KALINGA TV HD ODIA", "India")
        assertEquals("Kalinga TV HD", n2.displayName)
        assertEquals("Odia", n2.langHint)

        val n3 = ClownIptvNormalizer.normalize("IN| GOOD TIMESNDTV", "India")
        assertEquals("NDTV Good Times", n3.displayName)
        assertFalse(n3.isHd)

        assertTrue(
            ClownIptvNormalizer.isMaintenancePlaceholder(
                "MAINTENANCE - CONTACT ADMIN",
                "https://fallback-bpk.pages.dev/DOWN.mp4"
            )
        )

        val jioPlusOnly = Channel(
            number = 0, name = "Star Plus", normalizedName = "star plus", category = "Entertainment",
            languages = listOf("Hindi"), isHd = false, poster = "",
            sources = listOf(
                StreamSource(
                    "https://cnc.example", "cnc:j", "JioTvPlus",
                    listOf(RawStreamSpec("https://jtv.example/1.m3u8", "Star Plus", "", "Entertainment", "", "", "", emptyMap()))
                )
            )
        )
        val clownOnly = Channel(
            number = 0, name = "Colors HD", normalizedName = "colors hd", category = "Entertainment",
            languages = listOf("Hindi"), isHd = true, poster = "",
            sources = listOf(
                StreamSource(
                    "https://cnc.example", "cnc:c", ClownIptvNormalizer.PROVIDER_CLOWN,
                    listOf(RawStreamSpec("https://sxcce.dpdns.org/live/1.m3u8", "Colors HD", "", "", "", "", "", emptyMap()))
                )
            )
        )

        assertEquals("CNCVerse", StreamResolver.sourceTier(jioPlusOnly.sources[0]))
        assertEquals("ClownIPTV", StreamResolver.sourceTier(clownOnly.sources[0]))

        val onlyClown = ChannelCatalogMerger.merge(
            cncChannels = listOf(jioPlusOnly, clownOnly),
            jioChannels = emptyList(),
            isJioLoggedIn = false,
            notInPlanIds = emptySet(),
            cncEnabled = false,
            clownEnabled = true
        )
        assertEquals(listOf("Colors HD"), onlyClown.map { it.name })

        val onlyJioPlus = ChannelCatalogMerger.merge(
            cncChannels = listOf(jioPlusOnly, clownOnly),
            jioChannels = emptyList(),
            isJioLoggedIn = false,
            notInPlanIds = emptySet(),
            cncEnabled = true,
            clownEnabled = false
        )
        assertEquals(listOf("Star Plus"), onlyJioPlus.map { it.name })

        // Verify banner prev/next buttons are customizable & orderable
        assertTrue("prev" in SettingsStore.DEFAULT_BANNER_BUTTON_ORDER)
        assertTrue("next" in SettingsStore.DEFAULT_BANNER_BUTTON_ORDER)
        assertTrue("prev" in SettingsStore.DEFAULT_BANNER_BUTTONS)
        assertTrue("next" in SettingsStore.DEFAULT_BANNER_BUTTONS)
        assertTrue(SettingsStore.CUSTOMIZABLE_BANNER_BUTTONS.any { it.first == "prev" })
        assertTrue(SettingsStore.CUSTOMIZABLE_BANNER_BUTTONS.any { it.first == "next" })
        assertTrue("ClownIPTV" in SettingsStore.DEFAULT_SOURCE_ORDER)
    }
}
