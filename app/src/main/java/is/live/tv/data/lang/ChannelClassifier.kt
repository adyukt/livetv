package `is`.live.tv.data.lang

import `is`.live.tv.data.repo.CatalogRepository

/**
 * Local rule-based classifier for channel categories and languages across all providers
 * (JioTV, CNCVerse, PenguPlay, Samsung TV+, Xiaomi TV+, TCL Channel, and custom playlists).
 * Refines generic or missing metadata using verified broadcast classifications so regional
 * and Hindi channels are never dumped into English and genres match real lineups.
 */
object ChannelClassifier {

    private val LEADING_EMOJI_REGEX = Regex("^[\\p{So}\\p{Sk}\\p{Cf}\\s]+")
    private val GEO_SUFFIX_REGEX = Regex("\\s+(?:india\\s+)?geo\\b", RegexOption.IGNORE_CASE)
    private val PAREN_REGION_REGEX = Regex("\\s*\\([A-Z0-9]{2,6}\\)\\s*$", RegexOption.IGNORE_CASE)
    private val BRACKET_TAG_REGEX = Regex("\\s*\\[[^\\]]+\\]")
    private val RES_TAG_REGEX = Regex("\\s*\\((?:4k|uhd|fhd|hd|sd|\\d{3,4}p)\\)", RegexOption.IGNORE_CASE)
    private val SEO_LIVE_SUFFIX_REGEX = Regex("\\s*:\\s*free\\s+live\\b.*$", RegexOption.IGNORE_CASE)
    private val TRAILING_EPG_ALT_REGEX = Regex("\\s+(?:epg|alt)\\s*$", RegexOption.IGNORE_CASE)
    private val TRAILING_DEVANAGARI_BRAND_REGEX = Regex("\\s+[\\u0900-\\u097F].*$")
    private val JUNK_TEST_CHANNEL_REGEX = Regex("^test\\s*\\d+$", RegexOption.IGNORE_CASE)

    private val LANGUAGE_ALIASES: Map<String, String> = mapOf(
        "hi" to "Hindi", "hin" to "Hindi", "hindi" to "Hindi",
        "en" to "English", "eng" to "English", "english" to "English",
        "ta" to "Tamil", "tam" to "Tamil", "tamil" to "Tamil",
        "te" to "Telugu", "tel" to "Telugu", "telugu" to "Telugu",
        "kn" to "Kannada", "kan" to "Kannada", "kannada" to "Kannada", "kanada" to "Kannada",
        "ml" to "Malayalam", "mal" to "Malayalam", "malayalam" to "Malayalam",
        "mr" to "Marathi", "mar" to "Marathi", "marathi" to "Marathi", "maratha language" to "Marathi", "maratha" to "Marathi",
        "gu" to "Gujarati", "guj" to "Gujarati", "gujarati" to "Gujarati",
        "bn" to "Bengali", "ben" to "Bengali", "bengali" to "Bengali", "bangla" to "Bengali",
        "pa" to "Punjabi", "pan" to "Punjabi", "punjabi" to "Punjabi", "panjabi" to "Punjabi",
        "or" to "Odia", "ori" to "Odia", "odia" to "Odia", "oriya" to "Odia",
        "as" to "Assamese", "asm" to "Assamese", "assamese" to "Assamese",
        "ur" to "Urdu", "urd" to "Urdu", "urdu" to "Urdu",
        "bho" to "Bhojpuri", "bhojpuri" to "Bhojpuri",
        "ne" to "Nepali", "nepali" to "Nepali",
        "haryanvi" to "Haryanvi",
        "rajasthani" to "Hindi",
        "fr" to "French", "fra" to "French", "french" to "French",
        "es" to "Spanish", "spa" to "Spanish", "spanish" to "Spanish",
        "de" to "German", "deu" to "German", "german" to "German",
        "it" to "Italian", "ita" to "Italian", "italian" to "Italian",
        "pt" to "Portuguese", "por" to "Portuguese", "portuguese" to "Portuguese",
        "ja" to "Japanese", "jpn" to "Japanese", "japanese" to "Japanese",
        "ko" to "Korean", "kor" to "Korean", "korean" to "Korean",
        "ar" to "Arabic", "ara" to "Arabic", "arabic" to "Arabic",
        "ru" to "Russian", "rus" to "Russian", "russian" to "Russian",
        "tr" to "Turkish", "tur" to "Turkish", "turkish" to "Turkish",
        "tl" to "Filipino", "fil" to "Filipino", "filipino" to "Filipino", "tagalog" to "Filipino"
    )

    private val CATEGORY_OVERRIDE_RULES: List<Pair<Regex, String>> = listOf(
        // Educational (before Devotional so "DD Gyan Darshan" moves out of Devotional)
        Regex("\\b(dd gyan darshan|gyan darshan|swayam\\s*prabha|pm e-?vidya|e-?vidya|vidya\\s*\\d+|ncert|ignou|diksha|ugc|vande gujarat|tata play classroom|tata play videoshala|tata play fun learn)\\b") to "Educational",
        // Kids / Animation (checked early so e.g. Animax/Naruto/Chithiram move out of Entertainment)
        Regex("\\b(animax|naruto|anime|cartoon|nick\\b|nickelodeon|pogo|disney(?!\\s*international)|hungama|sonic\\b|chutti|chintu|chithiram|kochu|kushi|baby shark|baby tv|hooplakidz|hooray|powerkids|kiddo|kids tv|free kids|epic kids|green gold|jungle book|mr\\.?\\s*bean animated|cbbc|duck\\s*tv|sony yay|etv bal bharat|shin-?chan|retrocrush|tg junior|zb cartoon|cn plus|cn\\+|spacetoon|toyor aljana|majid kids|osn kids|karamesh|atfal|taha tv|nicktoons)\\b") to "Kids",
        // Business news before general news
        Regex("\\b(cnbc|zee\\s*biz|zee business|et now|ndtv profit|bloomberg|yahoo finance|news capital market|r business|republic business|bt tv|business)\\b") to "Business",
        // Devotional (before News so "Atmadarshan TV" moves out of News)
        Regex("\\b(atmadarshan|bhakti|bhakthi|bakthi|dharma|dharmam|aastha|sanskar|satsang|divya\\b|divyavani|isha|iskcon|svbc|gurbani|gurbaani|simran|shalom|sholam|angel tv|god tv|peace of mind|ishwar|sadhna gold|sadhna tv|vedic|darshan|sanatan|hare krsna|hare krishna|krishna vani|arihant|jinvani|santvani|prarthana|shraddha|paras gold|paras tv|mangalmay|sankara|sivan temple|sairam|nireekshana|mahimai|dheeran|arputhar yesu|aaseervatham|nambikkai|awakening|goodness tv|grace tv|harvest tv|harvest usa|hebron|joy tv|salvation|hosanna|joel osteen|loveworld|trinity broadcast|tbn\\b|xite christian|yupptv veda|hhdl|sadhguru|dove channel|fgn channel|zainabia|chintpurni|nanaksar|dukhnivaran|hazur sahibji|namdhari|calvary|om shanti|shubh tv|soham tv|akaal|sikh channel|sangat|atn islamic|ibaadat)\\b") to "Devotional",
        // Lifestyle / Yoga / Food / Travel (before News so "India TV Yoga" moves out of News)
        Regex("\\b(india tv yoga|yoga|travelxp|food\\s*(?:food|xp|ie)|cook|cooking|fitness|bake|taste|gusto|tlc\\b|ndtv good\\s*times|goodtimes|good times|fox life|abhiruchi|vanitha|fashion|ftv|luxe|astro\\s*(?:tak|duniya)|gardening|homes under|bon voyage|heritage\\+|infast|life\\+style|time2rlx|k-food|k-travel|inside outside)\\b") to "Lifestyle",
        // News & talk/current affairs
        Regex("\\b(news|aaj\\s*tak|abp\\b|india tv|india today|india daily|india ahead|zee 24|tv9|tv5|10tv|ndtv|wion|cnn|bbc\\s*(?:news|world)|republic\\b|times now|mirror now|al\\s*jazeera|euronews|euro news|france\\s*24|lallantop|aap ki adalat|samachar|khabar|khabrain|seithigal|thanthi|puthiya|malai murasu|malaimurasu|asianet suvarna|suvarna news|kalinga|kanak|otv\\b|prameya|sakshi|ntv\\b|v6\\b|sansad tv|dd news|dd india|firstpost|rt india|dw\\b|akd calcutta|calcutta news|brk news|da news plus|naxatra|nandighosha|argus|badakhabar|lokmat|lokshahi|swaraj express|cnews|pratham khabar|rozana spokesman|rdx goa|prudent media|media one|jantantra|m nadu|apn\\b|good news today|itivali varthalu|pramukha suddi|taajya baatmya|tatka sangbad|taaza khabrein|taaza samachar|abc news|abc australia|channel news asia|sandesh|mantavya|ibc 24|sudarshan|swadesh|hindi times|india voice|india wiz|jan tv|janta tv|sahara news|sahara samay|somoy|jamuna|dbc news|atn news|deshe bideshe|fastway|prag news|hmtv|abn)\\b") to "News",
        // Comedy
        Regex("\\b(sirippoli|kings of comedy|comedy nation|comedy king|comedy central|comedy active|adithya tv|just for laughs|comedy|failarmy|the try guys|80s sitcom|the pet collective|witz-?comedy|gemini comedy|surya comedy|tata play comedy)\\b") to "Comedy",
        // Shopping
        Regex("\\b(naaptol|homeshop|home shop|shop cj|sabka bazaar)\\b") to "Shopping",
        // Sports
        Regex("\\b(sports?|cricket|kabaddi|fifa|nfl|nba|mlb|nhl|golf|tennis|padel|pickleball|billiards?|motorsports?|racing|mma|fight tv|wwe|tna wrestling|boxing|kickboxing|red bull|redbull|eurosport|ace tv|poker|darts|fubo sports|golazo|fifth gear|brave tv|jiogames|jio events|hub sports|t sports|willow|unite8|astro cricket|ptv sports|ten sports|geo super)\\b") to "Sports",
        // Music
        Regex("\\b(music|musix|mtv\\b|vh1|9xm|9x\\s*(?:jalwa|jhakaas|tashan|music)|b4u music|sangeet|mastiii|mastii|isai aruvi|saga music|steelbird|dhoom music|pankh|yrf music|hindi hits|punjabi hits|k-?pop|k-?music|smtown|trace urban|qwest|qello|concerto|stingray|vevo|balle balle|etv beats|bollyraga|zing\\b|zoom\\b|e24\\b|tiktok radio|vision beats|that's\\s*(?:70s|80s|90s|rock)|mtunes|showbox|gaan bangla|public music|tata play music|7s music)\\b") to "Music",
        // Infotainment / Crime / Wildlife / Docs
        Regex("\\b(history tv|nat geo|national geographic|discovery(?!\\s*kids)|animal planet|docubay|xplore|naturetime|weatherspy|inwild|inwonder|wild flix|wild stuff|go wild|brave wilderness|jack hanna|xxtreme|automotions|wheel world|sansani|crime tak|house of crime|epic crimes?|forensics?|cops\\b|wedotv (?:get factual|big stories)|nasa|science|epic tv|docu|investigation|sony bbc earth|safari tv|tata play shorts)\\b") to "Infotainment",
        // Movies
        Regex("\\b(movies?|cinema|cine\\b|films?|bollyflix|bollygold|bollywood|south station|south flix|dishoom|hollywood desi|movie club|action tv|pitaara|thalaivar|thalaa|suriyan|tamil gold|epic bhojpuri|b4u kadak|b4u movies|soneri cinema|shubh cinema|manoranjan (?:grand|movies)|goldmines|abzy|bindas movies|bflix|miniplex|dabangg|housefull|wow cinema|sahara filmy|firangi|dhinchak|enter 10 movies|shemaroo bollywood|tata play (?:classic cinema|theatre|romance|south talkies|gujarati cinema|filmy safar)|miramax|filmrise|fawesome|mgm presents|mytime movie|wedo\\s*movies|wedotv movies|western bound|grjngo|maverick black|gravitas|bref cinema|flo cine|and\\s*flix|and\\s*pictures|&\\s*flix|&\\s*pictures|&\\s*prive|&\\s*xplor|and\\s*xplorer|sony max|sony pix|sony wah|star movies|star gold|star utsav movies|zee cinema|zee action|zee classic|zee horror|zee anmol cinema|colors cineplex|rishtey cineplex|utv movies|utv\\b|mnx|mn\\+|romedy|pictures|talkies|cinemalu|thirai|tolly tv|boogle bollywood)\\b") to "Movies"
    )

    private val LANGUAGE_HINT_RULES: List<Pair<Regex, List<String>>> = listOf(
        Regex("\\b(animax|naruto|nhk world|nhk\\b|japanese|j-?pop)\\b") to listOf("Japanese", "English"),
        Regex("\\b(korean tv|cj enm|smtown|k-?pop|k-?music|k-?reality|k-?food|arirang|kbs\\b|rakuten viki|yg tv)\\b") to listOf("Korean"),
        Regex("\\b(tv5\\s*monde|tv5\\s*info|tv5\\s*chefs|tv5\\s*voyage|france\\s*24)\\b") to listOf("French"),
        Regex("\\b(en\\s*espa[nñ]ol|nuevo\\s*latino|siempre\\s*latino|powernation\\s*spanish|\\bspanish\\b|\\bespa[nñ]ol\\b|telemundo|univision|azteca|estrella|cine de oro)\\b") to listOf("Spanish"),
        Regex("\\b(movieitaly|\\bitaliano?\\b|rai\\s+news|mediaset|cine classico)\\b") to listOf("Italian"),
        Regex("\\b(abante\\s*teleradyo|teleradyo|tagalog|pinoy|filipino)\\b") to listOf("Filipino"),
        Regex("\\b(cartoon-tv-por|\\bportugu[eê]s\\b|\\bbrasil\\b)\\b") to listOf("Portuguese"),
        Regex("\\b(atfal|karamesh|majid kids|osn kids|osn nickelodeon|spacetoon|taha tv|toyor aljana|arabic)\\b") to listOf("Arabic"),
        // Regional Indian languages BEFORE Hindi/English so e.g. ABP Ananda != Hindi/English
        Regex("\\b(24\\s*ghanta|bengali|bangla|jalsha|abp ananda|ananda|aath|kolkata|akd calcutta|calcutta news|ctvn|tatka sangbad|nk tv|tara tv|rupashi|sangeet bangla|sonar bangla|sristi tv|stv bangla|u bangla|zillar\\s*barta|akhon kolkata|bangla vision|atn bangla|atn news|atn islamic|channel i|channel-?s|jamuna tv|somoy news|dbc news|deshe bideshe|independent news|mohona tv|dd bangla|btv world|btv hd)\\b") to listOf("Bengali"),
        Regex("\\b(24\\s*kalak|gujarati|gujarat|garvi gujarat|abp asmita|asmita|girnar|gs tv|gstv|sandesh|mantavya|vande gujarat|bajar|bazar|news capital|lakshya tv|vtv news)\\b") to listOf("Gujarati"),
        Regex("\\b(tamil|tamizh|thirai|seithigal|thanthi|puthiya|malai\\s*murasu|thalaivar|thalaa|kalaignar|jaya|polimer|vijay\\b|adithya|sun tv|sun music|ktv\\b|chutti|chithiram|sirippoli|isai aruvi|sooriyan|abp nadu|nambikkai|dheeran|mahimai|aaseervatham|arputhar yesu|news j|madhimugam|sana tv|sana plus|puthu\\s*yugam|raj tv|raj digital|m nadu|mei alai|marutam|ibc tamil|ibc bhakti|ibc bakthi)\\b") to listOf("Tamil"),
        Regex("\\b(telugu|cinemalu|maa\\b|star maa|etv\\b|gemini|sakshi|ntv\\b|abn\\b|v6\\b|t news|t sat|kushi|prime\\s*9|brk news|nireekshana|itivali varthalu|cvr news|hm tv|hmtv|mahaa|tolly tv|calvary|divya\\s*vani|vanitha|amv|dd saptagiri|dd saptigiri|dd yadagiri|svbc|bhakti tv|vissa tv|tv5 news|10tv|raj musix telugu|raj news telugu|english in telugu)\\b") to listOf("Telugu"),
        Regex("\\b(kannada|kanada|suvarna|udaya|chandana|siri\\b|chintu|public tv|public music|power tv|vistara|suriyan tv|pramukha suddi|news first|karnataka news|colors super)\\b") to listOf("Kannada"),
        Regex("\\b(malayalam|keralam|kerala|asianet|mazhavil|manorama|kairali|mathrubhumi|surya|amrita|amritha|kaumudy|kochu|safari tv|reporter tv|janam|kasargod|kannur|wayanad|malappuram|malabar|kcn\\b|darshana|drisya|drishya|jaihind|jeevan|media one|nattuvartha|network payyanur|pear tv|periyar|pulari|swantham|thanima|utv palakkad|goodness tv|goodness|flowers tv|kappa tv|we tv|24 news|shalom|sholam|zee keralam|dd malayalam)\\b") to listOf("Malayalam"),
        Regex("\\b(marathi|maratha|pravah|majha|abp majha|taas|saam|lokshahi|lokmat(?!\\s*bharat)|pudhari|talkies|jhakaas|gomantak|dd sahyadri|soneri cinema|taajya baatmya|jai maharashtra|rdx goa|prudent media|news state maharashtra|zee yuva|sangeet marathi|fakht marathi|idn lokmat)\\b") to listOf("Marathi"),
        Regex("\\b(punjabi|panjab|punjab|sanjha|abp sanjha|ptc\\b|tashan|pitaara|balle balle|gtc news|gurbani|gurbaani|living india|chardikla|daily post|hamdard|nanaksar|dukhnivaran|hazur sahibji|namdhari|rozana spokesman|parvasi|sada tv|akaal|sikh channel|brit asia|sangat|5aab|sardari|fastway|global punjab|jus one|just in|desi channel|channel y|mh\\s*(?:1|one)\\s*(?:music|prime|punjabi|dil se)?)\\b") to listOf("Punjabi"),
        Regex("\\b(odia|oriya|kalinga|kanak|tarang|sarthak|zee sarthak|zee kalinga|star kiran|otv\\b|prameya|alankar|sidharth|siddarth|naxatra samachar|nandighosha|argus news|badakhabar|dd odia|\\bmbc\\b)\\b") to listOf("Odia"),
        Regex("\\b(bhojpuri|biskope|mahua|anjan|oscar movies|pasand tv)\\b") to listOf("Bhojpuri"),
        Regex("\\b(assamese|assam|asom|asomiya|prag|pratidin|jonack|rengoni|\\brang\\b|ramdhenu|dy\\s*365|nd\\s*24|da news plus|dd north east|ne news|ne bharat|headlines tripura)\\b") to listOf("Assamese"),
        Regex("\\b(urdu|kashir|munsif|salaam|salam|tehzeeb|ann news|gulistan|4\\s*tv\\s*news|zainabia|dd urdu|ibaadat)\\b") to listOf("Urdu"),
        Regex("\\b(nepali|nepal)\\b") to listOf("Nepali"),
        Regex("\\b(haryanvi|andy haryana|ragni|saang)\\b") to listOf("Haryanvi"),
        // Note: MH One News / MH One Shraddha are Hindi, override Punjabi match above
        Regex("\\b(mh\\s*(?:1|one)\\s*(?:news|shraddha))\\b") to listOf("Hindi"),
        // Explicit English-language channels
        Regex("\\b(cnn|bbc\\s*(?:news|world)|wion|bloomberg|al\\s*jazeera|euronews|euro news|abc news|abc australia|\\bdw\\b|firstpost|india ahead|india today|mirror now|times now(?!\\s*navbharat)|news\\s*x|news\\s*9|ndtv 24x7|ndtv profit|republic tv|republic business|r business|cnbc tv\\s*18|et now(?!\\s*swadesh)|rt india|dd india|cvr english|hornbill|movies now|mnx|mn\\+|romedy now|star movies|sony pix|zee cafe|colors infinity|disney international|lionsgate|eurosport|and\\s*flix|&\\s*flix|and\\s*prive|&\\s*prive|hbo\\b|comedy central|fox life|vh1|yahoo finance|ftv|fashion india|luxe tv|docubay|stingray|qwest|qello|trace urban|trace sports?|that's\\s*(?:70s|80s|90s|rock)|tiktok radio|failarmy|just for laughs|the pet collective|the try guys|tv brics english|taiwan plus)\\b") to listOf("English"),
        // Hindi channels
        Regex("\\b(aaj\\s*tak|abp news|abp ganga|atmadarshan|zee news|zee\\s*biz|zee business|zee cinema|zee tv|zee bharat|zee bollywood|zee classic|zee action|zee cine classic|zee horror|zee comedy|zee dil se|zee madhya|zee mp|zee rajasthan|zee anmol|zee ganga|zee zest|zee delhi|india tv|india daily|india news|tv9 bharatvarsh|news\\s*18 india|news\\s*18 up|news\\s*18 madhya|news\\s*18 uttarakhand|news\\s*18 rajasthan|news\\s*18 bihar|news state|times now navbharat|ndtv india|ndtv mpcg|ndtv rajasthan|ndtv good times|good times|republic bharat|news nation|good news today|news\\s*24|news\\s*21|news\\s*360|news 1 india|news india|news hour|news flash|news leader|cnbc awaaz|et now swadesh|amar ujala|lallantop|sansani|crime tak|bollyflix|bollygold|b4u|9xm|9x jalwa|9x music|music india|epic bharat|epic tv|epic music|dishoom|hollywood desi|bhakti|dharma|divya|aastha|sanskar|satsang|shemaroo|sony pal|sony sab|sony max|sony wah|colors rishtey|colors cineplex|colors\\b|star plus|star bharat|star utsav|star gold|and\\s*tv|&tv|and\\s*pictures|&pictures|and\\s*xplorer|&xplorer|&xplor|atrangii|q\\s*kahaniyan|comedy\\s*tadka|power\\s*kids|jungle\\s*book|green\\s*gold|alright!?\\s*tv|dangal|goldmines|manoranjan|shubh cinema|shubh tv|soham tv|gangaur|padharo sa|mastiii|mastii|dhoom music|pankh|yrf music|hindi hits|awakening|hare krsna|hare krishna|krishna vani|ishwar|mangalmay|paras gold|paras tv|peace of mind|jinvani|santvani|arihant|hosanna tv hindi|total bhakti|prarthana bhawan|vedic|om shanti|bflix|abzy|bindas movies|high news|up now|apn\\b|bharat atoz|bharat 24|kbc news|khabrain|lokmat bharat|cnews bharat|non stop bharat|only bharat|vande bharat|samachar plus|sansad tv|sadhna|swaraj express|swadesh news|taaza khabrein|taaza samachar|dd chhattisgarh|dd goa|dd haryana|dd himachal|dd jharkhand|dd kisan|dd mp|dd national|dd bharati|dd retro|dd uttarakhand|dd bihar|dd up|dd gyan darshan|zingabad|hi dost|sahara|maha movies|miniplex|tata play|hindi)\\b") to listOf("Hindi")
    )

    private val NON_ENGLISH_OVERRIDE_LANGS = setOf(
        "Bengali", "Gujarati", "Tamil", "Telugu", "Kannada", "Malayalam",
        "Marathi", "Punjabi", "Odia", "Bhojpuri", "Assamese", "Urdu",
        "Nepali", "Haryanvi", "French", "Spanish", "Italian", "Portuguese",
        "Filipino", "Korean", "Japanese", "German", "Arabic", "Russian", "Turkish"
    )

    fun isJunkTestChannel(name: String): Boolean =
        JUNK_TEST_CHANNEL_REGEX.matches(name.trim())

    fun normalizeLanguage(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val low = trimmed.lowercase().replace(Regex("\\s+"), " ")
        LANGUAGE_ALIASES[low]?.let { return it }
        return if (low == "in" || low == "others" || low == "unknown" || low == "und") "" else trimmed
    }

    fun cleanSourceTitle(raw: String): String =
        raw.replace(LEADING_EMOJI_REGEX, "")
            .replace(SEO_LIVE_SUFFIX_REGEX, "")
            .replace(TRAILING_DEVANAGARI_BRAND_REGEX, "")
            .replace(BRACKET_TAG_REGEX, "")
            .replace(RES_TAG_REGEX, "")
            .replace(GEO_SUFFIX_REGEX, "")
            .replace(PAREN_REGION_REGEX, "")
            .replace(TRAILING_EPG_ALT_REGEX, "")
            .replace(Regex("\\s+"), " ")
            .trim()

    fun refineCategory(name: String, rawCategory: String): String {
        val normalized = CatalogRepository.normalizeCategory(rawCategory)
        val n = cleanSourceTitle(name).lowercase().replace("&", " and ")
        val isGeneric = normalized.equals("Entertainment", true) ||
            normalized.equals("Others", true) ||
            normalized.equals("Playlist", true) ||
            normalized.isBlank()
        for ((regex, cat) in CATEGORY_OVERRIDE_RULES) {
            if (regex.containsMatchIn(n)) {
                if (isGeneric) return cat
                // Promote clear cross-category misplacements even when source supplied a non-generic group
                if (cat == "Business" && (normalized == "News" || normalized == "Entertainment")) return cat
                if (cat == "Educational" && (normalized == "Devotional" || normalized == "Entertainment")) return cat
                if (cat == "Devotional" && (normalized == "News" || normalized == "Entertainment")) return cat
                if (cat == "Lifestyle" && (normalized == "News" || normalized == "Entertainment")) return cat
                if (cat == "Kids" && (normalized == "Entertainment" || normalized == "Movies")) return cat
                if (cat == "Comedy" && (normalized == "Entertainment" || normalized == "Movies")) return cat
                if (cat == "Infotainment" && normalized == "Entertainment") return cat
                if (cat == "Shopping" && normalized == "News") return cat
                return normalized
            }
        }
        return if (normalized.isBlank() || normalized.equals("Playlist", true)) "Entertainment" else normalized
    }

    fun refineLanguages(name: String, rawCategory: String, existingLanguages: List<String>): List<String> {
        val n = cleanSourceTitle(name).lowercase()
        val combined = "$n ${rawCategory.lowercase()}"
        val cleanedExisting = existingLanguages
            .map { normalizeLanguage(it) }
            .filter { it.isNotBlank() }
            .distinct()

        // Specific channel-name / regional / foreign hints override generic "English" or wrong fallback tags.
        for ((regex, langs) in LANGUAGE_HINT_RULES) {
            if (regex.containsMatchIn(combined)) {
                val primary = langs.first()
                val isDefaultOnly = cleanedExisting.isEmpty() ||
                    (cleanedExisting.size == 1 && cleanedExisting[0].equals("English", true))
                if (isDefaultOnly) {
                    return langs
                }
                if (primary in NON_ENGLISH_OVERRIDE_LANGS) {
                    return langs
                }
                if (primary == "Hindi" && cleanedExisting.contains("English") && cleanedExisting.size == 1) {
                    return langs
                }
                if (primary == "English" && cleanedExisting.all { it.equals("Others", true) }) {
                    return langs
                }
                return (langs + cleanedExisting).distinct()
            }
        }
        if (cleanedExisting.isNotEmpty()) {
            return cleanedExisting
        }
        val catLow = rawCategory.lowercase()
        return when {
            catLow.contains("hindi") -> listOf("Hindi")
            catLow.contains("tamil") -> listOf("Tamil")
            catLow.contains("telugu") -> listOf("Telugu")
            catLow.contains("malayalam") -> listOf("Malayalam")
            catLow.contains("kannada") -> listOf("Kannada")
            catLow.contains("bengali") || catLow.contains("bangla") -> listOf("Bengali")
            catLow.contains("marathi") -> listOf("Marathi")
            catLow.contains("gujarati") -> listOf("Gujarati")
            catLow.contains("punjabi") -> listOf("Punjabi")
            catLow.contains("odia") -> listOf("Odia")
            catLow.contains("bhojpuri") -> listOf("Bhojpuri")
            catLow.contains("assamese") -> listOf("Assamese")
            catLow.contains("urdu") -> listOf("Urdu")
            catLow.contains("english") -> listOf("English")
            else -> listOf("Others")
        }
    }
}
