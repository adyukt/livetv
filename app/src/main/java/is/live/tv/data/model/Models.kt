package `is`.live.tv.data.model

data class RawStreamSpec(
    val url: String,
    val title: String,
    val poster: String,
    val nation: String,
    val licenseUrl: String,
    val userAgent: String,
    val cookie: String,
    val headers: Map<String, String>,
    val key: String = "",
    val keyId: String = "",
    val drmKeys: Map<String, String> = emptyMap()
)

data class StreamSource(
    val addonBase: String,
    val rawCncId: String,
    val provider: String,
    val streams: List<RawStreamSpec>,
    val jioChannelId: String = "",
    val languageTag: String = "",
    val isCatchup: Boolean = false,
    val sourceLabel: String = ""
)

data class Channel(
    val number: Int,
    val name: String,
    val normalizedName: String,
    val category: String,
    val languages: List<String>,
    val isHd: Boolean,
    val poster: String,
    val sources: List<StreamSource>,
    val jioChannelId: String = "",
    val businessType: String = "",
    val isCatchup: Boolean = false,
    val isCustomPlaylist: Boolean = false
)

data class PlaylistConfig(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val block: Int = 0
)

enum class RefreshInterval(val label: String, val maxAgeMs: Long) {
    AUTO("Auto (6h)", 6L * 60L * 60L * 1000L),
    EVERY_DAY("Daily", 24L * 60L * 60L * 1000L),
    EVERY_WEEK("Weekly", 7L * 24L * 60L * 60L * 1000L),
    NEVER("Manual Only", Long.MAX_VALUE);

    companion object {
        fun fromName(name: String?): RefreshInterval =
            entries.firstOrNull { it.name == name } ?: AUTO
    }
}

enum class BufferPreset(
    val label: String,
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val playbackBufferMs: Int,
    val rebufferMs: Int
) {
    LOW("Low (Fast Zap)", 3_500, 14_000, 700, 1_500),
    BALANCED("Balanced (12s)", 10_000, 28_000, 1_200, 2_200),
    HIGH("High (25s)", 25_000, 50_000, 3_000, 4_500),
    EXTRA_HIGH("Extra High (45s)", 45_000, 80_000, 5_000, 7_000);

    companion object {
        fun fromName(name: String?): BufferPreset =
            entries.firstOrNull { it.name == name } ?: BALANCED
    }
}

enum class StreamPreference(val label: String) {
    DASH_FIRST("Best Quality (DASH First)"),
    HLS_FIRST("Fast Start (HLS First)");

    companion object {
        fun fromName(name: String?): StreamPreference =
            entries.firstOrNull { it.name == name } ?: DASH_FIRST
    }
}

enum class AspectMode(val label: String) {
    FIT("Fit Screen"),
    FILL("Fill / Crop"),
    RATIO_16_9("16:9"),
    RATIO_4_3("4:3");

    companion object {
        fun fromName(name: String?): AspectMode =
            entries.firstOrNull { it.name == name } ?: FIT
    }
}

enum class LiveEdgeOffset(val label: String, val offsetMs: Long) {
    LIVE("Live Edge (0s)", 0L),
    SEC_10("10s Behind Live", 10_000L),
    SEC_15("15s Behind Live", 15_000L),
    SEC_25("25s Behind Live", 25_000L);

    companion object {
        fun fromName(name: String?): LiveEdgeOffset =
            entries.firstOrNull { it.name == name } ?: LIVE
    }
}

enum class SubtitleSize(val label: String, val sp: Float) {
    SMALL("Small", 13f),
    NORMAL("Normal", 16f),
    LARGE("Large", 19f),
    XL("Extra Large", 22f);

    companion object {
        fun fromName(name: String?): SubtitleSize =
            entries.firstOrNull { it.name == name } ?: NORMAL
    }
}

enum class SubtitleColor(val label: String, val argb: Int) {
    WHITE("White", 0xFFFFFFFF.toInt()),
    YELLOW("Yellow", 0xFFFFE047.toInt()),
    CYAN("Cyan", 0xFF67E8F9.toInt()),
    GREEN("Green", 0xFF86EFAC.toInt());

    companion object {
        fun fromName(name: String?): SubtitleColor =
            entries.firstOrNull { it.name == name } ?: WHITE
    }
}

enum class SubtitleBgStyle(val label: String, val argb: Int) {
    SEMI_BLACK("Semi-Transparent", 0xB8000000.toInt()),
    SOLID_BLACK("Solid Black", 0xFF000000.toInt()),
    NONE("Transparent", 0x00000000);

    companion object {
        fun fromName(name: String?): SubtitleBgStyle =
            entries.firstOrNull { it.name == name } ?: SEMI_BLACK
    }
}

enum class SubtitleEdgeStyle(val label: String) {
    SHADOW("Drop Shadow"),
    OUTLINE("Outline"),
    NONE("None");

    companion object {
        fun fromName(name: String?): SubtitleEdgeStyle =
            entries.firstOrNull { it.name == name } ?: SHADOW
    }
}

enum class ChannelNumbering(val label: String) {
    DEFAULT("Default (Category · Language)"),
    JIO_ID("JioTV ID"),
    JIO_STB("Jio STB Number"),
    TATA_PLAY("Tata Play Number");

    companion object {
        fun fromName(name: String?, legacyUseStb: Boolean = false): ChannelNumbering =
            entries.firstOrNull { it.name == name }
                ?: if (legacyUseStb) JIO_STB else DEFAULT
    }
}

sealed class FilterMode {
    data object All : FilterMode()
    data object RecentlyViewed : FilterMode()
    data object Favourites : FilterMode()
    data object HdChannels : FilterMode()
    data class Category(val category: String, val language: String?) : FilterMode()
    data class Search(val query: String) : FilterMode()
}
