package `is`.live.tv.data.jio

import `is`.live.tv.data.model.Channel

/**
 * Assigns contiguous, organized channel numbers starting at 101:
 *   1. Category order (News, Entertainment, Movies, Music, Sports, Kids, Infotainment,
 *      Lifestyle, Devotional, Educational, Business, Comedy, Shopping, other, Others).
 *   2. Primary language order within each category (Hindi first, English second,
 *      then Indian regional languages, other languages, Others last).
 *   3. Within each (category, language), base-name groups pair SD + HD right next to each other
 *      (e.g. Colors = 115, Colors HD = 116).
 *   4. JioTV channels come first ordered by their JioTV ID/channel number,
 *      followed by non-JioTV channels alphabetically.
 */
object DefaultChannelNumbering {

    private val CATEGORY_ORDER: List<String> = listOf(
        "News",
        "Entertainment",
        "Movies",
        "Music",
        "Sports",
        "Kids",
        "Infotainment",
        "Lifestyle",
        "Devotional",
        "Educational",
        "Business",
        "Comedy",
        "Shopping"
    )

    private val LANGUAGE_ORDER: List<String> = listOf(
        "Hindi",
        "English",
        "Tamil",
        "Telugu",
        "Malayalam",
        "Kannada",
        "Bengali",
        "Marathi",
        "Gujarati",
        "Punjabi",
        "Odia",
        "Bhojpuri",
        "Assamese",
        "Urdu",
        "Haryanvi",
        "Nepali",
        "Japanese",
        "Korean"
    )

    private val QUALITY_SUFFIX_REGEX = Regex("\\s+(?:4k|uhd|fhd|hd\\+?|sd)\\s*$", RegexOption.IGNORE_CASE)
    private val NON_ALNUM_REGEX = Regex("[^a-z0-9]")

    fun baseFamilyKey(name: String): String {
        val stripped = name.trim().replace(QUALITY_SUFFIX_REGEX, "").trim()
        return stripped.lowercase()
            .replace("&", "and")
            .replace(NON_ALNUM_REGEX, "")
            .ifEmpty { name.lowercase().replace(NON_ALNUM_REGEX, "") }
    }

    private fun qualityRank(ch: Channel): Int {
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

    private fun categoryRank(cat: String): Pair<Int, String> {
        val trimmed = cat.trim()
        if (trimmed.equals("Others", ignoreCase = true) || trimmed.isEmpty()) {
            return 200 to "Others"
        }
        val idx = CATEGORY_ORDER.indexOfFirst { it.equals(trimmed, ignoreCase = true) }
        return if (idx >= 0) idx to trimmed else 100 to trimmed.lowercase()
    }

    private fun languageRank(langs: List<String>): Pair<Int, String> {
        val primary = langs.firstOrNull { it.isNotBlank() && !it.equals("Others", ignoreCase = true) }
            ?: return 200 to "Others"
        val idx = LANGUAGE_ORDER.indexOfFirst { it.equals(primary, ignoreCase = true) }
        return if (idx >= 0) idx to primary else 100 to primary.lowercase()
    }

    fun assign(
        channels: List<Channel>,
        jioOrderByKey: Map<String, Int>,
        canonKeyOf: (Channel) -> String,
        startNumber: Int = 101
    ): List<Channel> {
        if (channels.isEmpty()) return emptyList()

        // Group into (category, language, baseFamilyKey) so SD and HD stay adjacent
        // even if their JioTV IDs are far apart or only one variant is in JioTV.
        data class GroupKey(val catRank: Pair<Int, String>, val langRank: Pair<Int, String>, val baseKey: String)

        val grouped = LinkedHashMap<GroupKey, MutableList<Channel>>(channels.size)
        for (ch in channels) {
            val gk = GroupKey(
                catRank = categoryRank(ch.category),
                langRank = languageRank(ch.languages),
                baseKey = baseFamilyKey(ch.name)
            )
            grouped.getOrPut(gk) { ArrayList(2) }.add(ch)
        }

        val sortedGroups = grouped.entries.sortedWith(
            compareBy<Map.Entry<GroupKey, MutableList<Channel>>> { it.key.catRank.first }
                .thenBy { it.key.catRank.second }
                .thenBy { it.key.langRank.first }
                .thenBy { it.key.langRank.second }
                .thenBy { entry ->
                    // Best JioTV order among SD/HD members in this base-name family
                    val minJio = entry.value.mapNotNull { ch ->
                        val k = canonKeyOf(ch)
                        jioOrderByKey[k]?.takeIf { it > 0 }
                            ?: ch.jioChannelId.toIntOrNull()?.takeIf { it > 0 }
                    }.minOrNull()
                    if (minJio != null) 0 else 1
                }
                .thenBy { entry ->
                    entry.value.mapNotNull { ch ->
                        val k = canonKeyOf(ch)
                        jioOrderByKey[k]?.takeIf { it > 0 }
                            ?: ch.jioChannelId.toIntOrNull()?.takeIf { it > 0 }
                    }.minOrNull() ?: Int.MAX_VALUE
                }
                .thenBy { it.key.baseKey }
        )

        val out = ArrayList<Channel>(channels.size)
        var num = startNumber
        for ((_, members) in sortedGroups) {
            val orderedMembers = members.sortedWith(
                compareBy<Channel> { qualityRank(it) }
                    .thenBy { jioOrderByKey[canonKeyOf(it)]?.takeIf { n -> n > 0 } ?: Int.MAX_VALUE }
                    .thenBy { it.name.lowercase() }
            )
            for (ch in orderedMembers) {
                out.add(ch.copy(number = num++))
            }
        }
        return out
    }
}
