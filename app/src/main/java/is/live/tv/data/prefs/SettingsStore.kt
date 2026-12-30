package `is`.live.tv.data.prefs

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import `is`.live.tv.data.jio.JioAuthData
import `is`.live.tv.data.model.AspectMode
import `is`.live.tv.data.model.BufferPreset
import `is`.live.tv.data.model.ChannelNumbering
import `is`.live.tv.data.model.LiveEdgeOffset
import `is`.live.tv.data.model.PlaylistConfig
import `is`.live.tv.data.model.RefreshInterval
import `is`.live.tv.data.model.StreamPreference
import `is`.live.tv.data.model.SubtitleBgStyle
import `is`.live.tv.data.model.SubtitleColor
import `is`.live.tv.data.model.SubtitleEdgeStyle
import `is`.live.tv.data.model.SubtitleSize
import org.json.JSONArray
import org.json.JSONObject

class SettingsStore(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var manifestUrls: List<String>
        get() {
            val raw = prefs.getString(KEY_MANIFEST_URLS, null)
            if (raw.isNullOrBlank()) return emptyList()
            return raw.lines().map { resolveManifestInput(it) }.filter { it.isNotEmpty() }
        }
        set(value) {
            val joined = value.map { resolveManifestInput(it) }.filter { it.isNotEmpty() }.joinToString("\n")
            prefs.edit().putString(KEY_MANIFEST_URLS, joined).apply()
        }

    var refreshInterval: RefreshInterval
        get() = RefreshInterval.fromName(prefs.getString(KEY_REFRESH_INTERVAL, null))
        set(value) = prefs.edit().putString(KEY_REFRESH_INTERVAL, value.name).apply()

    var lastSyncMs: Long
        get() = prefs.getLong(KEY_LAST_SYNC_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_SYNC_MS, value).apply()

    var catalogSchemaVersion: Int
        get() = prefs.getInt(KEY_CATALOG_SCHEMA_VER, 0)
        set(value) = prefs.edit().putInt(KEY_CATALOG_SCHEMA_VER, value).apply()

    var excludedLanguages: Set<String>
        get() = prefs.getStringSet(KEY_EXCLUDED_LANGUAGES, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_EXCLUDED_LANGUAGES, value.toSet()).apply()

    var hiddenCategories: Set<String>
        get() = prefs.getStringSet(KEY_HIDDEN_CATEGORIES, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_HIDDEN_CATEGORIES, value.toSet()).apply()

    var categoryOrder: List<String>
        get() {
            val raw = prefs.getString(KEY_CATEGORY_ORDER, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i, "").trim()
                        if (s.isNotEmpty()) add(s)
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
        set(value) {
            val arr = JSONArray()
            value.forEach { arr.put(it) }
            prefs.edit().putString(KEY_CATEGORY_ORDER, arr.toString()).apply()
        }

    var noLanguageFilterMode: Boolean
        get() = prefs.getBoolean(KEY_NO_LANGUAGE_FILTER, false)
        set(value) = prefs.edit().putBoolean(KEY_NO_LANGUAGE_FILTER, value).apply()

    var bannerTimeoutSeconds: Int
        get() = prefs.getInt(KEY_BANNER_TIMEOUT_SEC, 8)
        set(value) = prefs.edit().putInt(KEY_BANNER_TIMEOUT_SEC, value).apply()

    var hasCompletedSetup: Boolean
        get() = prefs.getBoolean(KEY_SETUP_COMPLETED, false)
        set(value) = prefs.edit().putBoolean(KEY_SETUP_COMPLETED, value).apply()

    var accentColorHex: String
        get() = prefs.getString(KEY_ACCENT_COLOR_HEX, "#0A84FF") ?: "#0A84FF"
        set(value) = prefs.edit().putString(KEY_ACCENT_COLOR_HEX, value).apply()

    var bgOpacityPercent: Int
        get() = prefs.getInt(KEY_BG_OPACITY_PCT, 90)
        set(value) = prefs.edit().putInt(KEY_BG_OPACITY_PCT, value).apply()

    var resumeFromLive: Boolean
        get() = prefs.getBoolean(KEY_RESUME_FROM_LIVE, true)
        set(value) = prefs.edit().putBoolean(KEY_RESUME_FROM_LIVE, value).apply()

    var samsungTvEnabled: Boolean
        get() = prefs.getBoolean(KEY_SRC_SAMSUNG_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_SRC_SAMSUNG_ENABLED, value).apply()

    var samsungRegion: String
        get() = prefs.getString(KEY_SAMSUNG_REGION, "in") ?: "in"
        set(value) = prefs.edit().putString(KEY_SAMSUNG_REGION, value.trim().lowercase().ifBlank { "in" }).apply()

    var xiaomiTvEnabled: Boolean
        get() = prefs.getBoolean(KEY_SRC_XIAOMI_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_SRC_XIAOMI_ENABLED, value).apply()

    var xiaomiRegion: String
        get() = prefs.getString(KEY_XIAOMI_REGION, "all") ?: "all"
        set(value) = prefs.edit().putString(KEY_XIAOMI_REGION, value.trim().lowercase().ifBlank { "all" }).apply()

    var tclTvEnabled: Boolean
        get() = prefs.getBoolean(KEY_SRC_TCL_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_SRC_TCL_ENABLED, value).apply()

    var tclRegion: String
        get() = prefs.getString(KEY_TCL_REGION, "all") ?: "all"
        set(value) = prefs.edit().putString(KEY_TCL_REGION, value.trim().lowercase().ifBlank { "all" }).apply()

    var publicIptvEnabled: Boolean
        get() = prefs.getBoolean(KEY_SRC_IPTV_ORG_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_SRC_IPTV_ORG_ENABLED, value).apply()

    var publicIptvRegion: String
        get() = prefs.getString(KEY_IPTV_ORG_REGION, "in") ?: "in"
        set(value) = prefs.edit().putString(KEY_IPTV_ORG_REGION, value.trim().lowercase().ifBlank { "in" }).apply()

    var penguEnabled: Boolean
        get() = prefs.getBoolean(KEY_SRC_PENGU_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_SRC_PENGU_ENABLED, value).apply()

    var penguManifestUrl: String
        get() = prefs.getString(KEY_PENGU_MANIFEST_URL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PENGU_MANIFEST_URL, value.trim()).apply()

    var penguInclude24x7: Boolean
        get() = prefs.getBoolean(KEY_PENGU_INCLUDE_24X7, false)
        set(value) = prefs.edit().putBoolean(KEY_PENGU_INCLUDE_24X7, value).apply()

    var penguHideUnavailable: Boolean
        get() = prefs.getBoolean(KEY_PENGU_HIDE_UNAVAILABLE, false)
        set(value) = prefs.edit().putBoolean(KEY_PENGU_HIDE_UNAVAILABLE, value).apply()

    var cncJioEnabled: Boolean
        get() = prefs.getBoolean(KEY_SRC_CNC_JIO_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_SRC_CNC_JIO_ENABLED, value).apply()

    var clownIptvEnabled: Boolean
        get() = prefs.getBoolean(KEY_SRC_CLOWN_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_SRC_CLOWN_ENABLED, value).apply()

    var clownIptvHideUnavailable: Boolean
        get() = prefs.getBoolean(KEY_CLOWN_HIDE_UNAVAILABLE, false)
        set(value) = prefs.edit().putBoolean(KEY_CLOWN_HIDE_UNAVAILABLE, value).apply()

    var clownIptvGenre: String
        get() = prefs.getString(KEY_CLOWN_GENRE, "India")?.trim().takeUnless { it.isNullOrEmpty() } ?: "India"
        set(value) = prefs.edit().putString(KEY_CLOWN_GENRE, value.trim().ifBlank { "India" }).apply()

    var liveEdgeOffset: LiveEdgeOffset
        get() = LiveEdgeOffset.fromName(prefs.getString(KEY_LIVE_EDGE_OFFSET, null))
        set(value) = prefs.edit().putString(KEY_LIVE_EDGE_OFFSET, value.name).apply()

    var captionsEnabledByDefault: Boolean
        get() = prefs.getBoolean(KEY_CAPTIONS_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_CAPTIONS_ENABLED, value).apply()

    var subtitleSize: SubtitleSize
        get() = SubtitleSize.fromName(prefs.getString(KEY_SUBTITLE_SIZE, null))
        set(value) = prefs.edit().putString(KEY_SUBTITLE_SIZE, value.name).apply()

    var subtitleColor: SubtitleColor
        get() = SubtitleColor.fromName(prefs.getString(KEY_SUBTITLE_COLOR, null))
        set(value) = prefs.edit().putString(KEY_SUBTITLE_COLOR, value.name).apply()

    var subtitleBgStyle: SubtitleBgStyle
        get() = SubtitleBgStyle.fromName(prefs.getString(KEY_SUBTITLE_BG, null))
        set(value) = prefs.edit().putString(KEY_SUBTITLE_BG, value.name).apply()

    var subtitleEdgeStyle: SubtitleEdgeStyle
        get() = SubtitleEdgeStyle.fromName(prefs.getString(KEY_SUBTITLE_EDGE, null))
        set(value) = prefs.edit().putString(KEY_SUBTITLE_EDGE, value.name).apply()

    var useStbNumbers: Boolean
        get() = channelNumbering == ChannelNumbering.JIO_STB
        set(value) {
            channelNumbering = if (value) ChannelNumbering.JIO_STB else ChannelNumbering.JIO_ID
        }

    var channelNumbering: ChannelNumbering
        get() = ChannelNumbering.fromName(
            prefs.getString(KEY_CHANNEL_NUMBERING, null),
            legacyUseStb = prefs.getBoolean(KEY_USE_STB_NUMBERS, false)
        )
        set(value) {
            prefs.edit()
                .putString(KEY_CHANNEL_NUMBERING, value.name)
                .putBoolean(KEY_USE_STB_NUMBERS, value == ChannelNumbering.JIO_STB)
                .apply()
        }

    var cachedCategories: List<String>
        get() {
            val raw = prefs.getString(KEY_CACHED_CATEGORIES, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i, "").trim()
                        if (s.isNotEmpty()) add(s)
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
        set(value) {
            val arr = JSONArray()
            value.distinct().forEach { arr.put(it) }
            prefs.edit().putString(KEY_CACHED_CATEGORIES, arr.toString()).apply()
        }

    var visibleBannerButtons: Set<String>
        get() {
            val saved = prefs.getStringSet(KEY_VISIBLE_BANNER_BUTTONS, null)?.toSet()
                ?: return DEFAULT_BANNER_BUTTONS
            if (!prefs.getBoolean(KEY_BANNER_PREV_NEXT_MIGRATED, false)) {
                val migrated = saved + setOf("prev", "next")
                prefs.edit()
                    .putStringSet(KEY_VISIBLE_BANNER_BUTTONS, migrated)
                    .putBoolean(KEY_BANNER_PREV_NEXT_MIGRATED, true)
                    .apply()
                return migrated
            }
            return saved
        }
        set(value) = prefs.edit()
            .putStringSet(KEY_VISIBLE_BANNER_BUTTONS, value.toSet())
            .putBoolean(KEY_BANNER_PREV_NEXT_MIGRATED, true)
            .apply()

    var bannerButtonOrder: List<String>
        get() {
            val raw = prefs.getString(KEY_BANNER_BUTTON_ORDER, null) ?: return DEFAULT_BANNER_BUTTON_ORDER
            return try {
                val arr = JSONArray(raw)
                val parsed = buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i, "").trim()
                        if (s.isNotEmpty()) add(s)
                    }
                }
                val validKeys = DEFAULT_BANNER_BUTTON_ORDER.toSet()
                val kept = parsed.filter { it in validKeys }.distinct().toMutableList()
                // Insert missing prev/next right after guide so upgrades preserve the existing bar layout
                if ("prev" !in kept || "next" !in kept) {
                    val guideIdx = kept.indexOf("guide")
                    var insertAt = if (guideIdx >= 0) guideIdx + 1 else 0
                    if ("prev" !in kept) kept.add(insertAt++, "prev")
                    if ("next" !in kept) kept.add(insertAt, "next")
                }
                kept + DEFAULT_BANNER_BUTTON_ORDER.filterNot { it in kept }
            } catch (_: Exception) {
                DEFAULT_BANNER_BUTTON_ORDER
            }
        }
        set(value) {
            val arr = JSONArray()
            value.distinct().forEach { arr.put(it) }
            prefs.edit().putString(KEY_BANNER_BUTTON_ORDER, arr.toString()).apply()
        }

    var overlayBlurRadius: Int
        get() = prefs.getInt(KEY_OVERLAY_BLUR_RADIUS, 0)
        set(value) = prefs.edit().putInt(KEY_OVERLAY_BLUR_RADIUS, value).apply()

    var defaultQualityHeight: Int
        get() = prefs.getInt(KEY_DEFAULT_QUALITY_HEIGHT, 0)
        set(value) = prefs.edit().putInt(KEY_DEFAULT_QUALITY_HEIGHT, value).apply()

    var preferredAudioLang: String
        get() = prefs.getString(KEY_PREFERRED_AUDIO_LANG, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PREFERRED_AUDIO_LANG, value).apply()

    var bufferPreset: BufferPreset
        get() = BufferPreset.fromName(prefs.getString(KEY_BUFFER_PRESET, null))
        set(value) = prefs.edit().putString(KEY_BUFFER_PRESET, value.name).apply()

    var streamPreference: StreamPreference
        get() = StreamPreference.fromName(prefs.getString(KEY_STREAM_PREFERENCE, null))
        set(value) = prefs.edit().putString(KEY_STREAM_PREFERENCE, value.name).apply()

    var useTextureView: Boolean
        get() = prefs.getBoolean(KEY_USE_TEXTURE_VIEW, false)
        set(value) = prefs.edit().putBoolean(KEY_USE_TEXTURE_VIEW, value).apply()

    var jioTvEnabled: Boolean
        get() = prefs.getBoolean(KEY_SRC_JIOTV_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_SRC_JIOTV_ENABLED, value).apply()

    var cncVerseEnabled: Boolean
        get() = prefs.getBoolean(KEY_SRC_CNC_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_SRC_CNC_ENABLED, value).apply()

    var cncHideUnavailable: Boolean
        get() = prefs.getBoolean(KEY_CNC_HIDE_UNAVAILABLE, false)
        set(value) = prefs.edit().putBoolean(KEY_CNC_HIDE_UNAVAILABLE, value).apply()

    var sourceOrder: List<String>
        get() {
            val raw = prefs.getString(KEY_SOURCE_ORDER, null) ?: return DEFAULT_SOURCE_ORDER
            return try {
                val arr = JSONArray(raw)
                val parsed = buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i, "").trim()
                        if (s.isNotEmpty()) add(s)
                    }
                }
                val valid = DEFAULT_SOURCE_ORDER.toSet()
                val kept = parsed.filter { it in valid }.distinct()
                kept + DEFAULT_SOURCE_ORDER.filterNot { it in kept }
            } catch (_: Exception) {
                DEFAULT_SOURCE_ORDER
            }
        }
        set(value) {
            val arr = JSONArray()
            value.distinct().forEach { arr.put(it) }
            prefs.edit().putString(KEY_SOURCE_ORDER, arr.toString()).apply()
        }

    var zeeRepoEnabled: Boolean
        get() = prefs.getBoolean(KEY_SRC_ZEE_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_SRC_ZEE_ENABLED, value).apply()

    var hideNotInPlan: Boolean
        get() = prefs.getBoolean(KEY_HIDE_NOT_IN_PLAN, false)
        set(value) = prefs.edit().putBoolean(KEY_HIDE_NOT_IN_PLAN, value).apply()

    var customPlaylists: List<PlaylistConfig>
        get() {
            val raw = prefs.getString(KEY_CUSTOM_PLAYLISTS, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id", "").trim()
                        val url = o.optString("url", "").trim()
                        if (id.isNotEmpty() && url.isNotEmpty()) {
                            add(
                                PlaylistConfig(
                                    id = id,
                                    name = o.optString("name", "Playlist").ifBlank { "Playlist" },
                                    url = url,
                                    enabled = o.optBoolean("enabled", true),
                                    block = o.optInt("block", i).coerceIn(0, 9)
                                )
                            )
                        }
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
        set(value) {
            val arr = JSONArray()
            value.forEach { p ->
                arr.put(JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("url", p.url)
                    put("enabled", p.enabled)
                    put("block", p.block)
                })
            }
            prefs.edit().putString(KEY_CUSTOM_PLAYLISTS, arr.toString()).apply()
        }

    var aspectMode: AspectMode
        get() = AspectMode.fromName(prefs.getString(KEY_ASPECT_MODE, null))
        set(value) = prefs.edit().putString(KEY_ASPECT_MODE, value.name).apply()

    var favourites: Set<String>
        get() = prefs.getStringSet(KEY_FAVOURITES, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_FAVOURITES, value.toSet()).apply()

    var recentlyViewed: List<String>
        get() {
            val raw = prefs.getString(KEY_RECENTLY_VIEWED, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i, "")
                        if (s.isNotEmpty()) add(s)
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
        set(value) {
            val arr = JSONArray()
            value.take(MAX_RECENT).forEach { arr.put(it) }
            prefs.edit().putString(KEY_RECENTLY_VIEWED, arr.toString()).apply()
        }

    var lastChannelNormalizedName: String?
        get() = prefs.getString(KEY_LAST_CHANNEL, null)
        set(value) = prefs.edit().putString(KEY_LAST_CHANNEL, value).apply()

    fun getPreferredSource(normalizedChannelName: String): String? {
        val raw = prefs.getString(KEY_PREFERRED_SOURCES, null) ?: return null
        return try {
            val obj = JSONObject(raw)
            obj.optString(normalizedChannelName, "").ifBlank { null }
        } catch (_: Exception) {
            null
        }
    }

    fun setPreferredSource(normalizedChannelName: String, provider: String) {
        if (provider.isBlank()) return
        val obj = try {
            val raw = prefs.getString(KEY_PREFERRED_SOURCES, null)
            if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
        if (provider.equals(DEFAULT_FIRST_PROVIDER, ignoreCase = true)) {
            if (obj.has(normalizedChannelName)) {
                obj.remove(normalizedChannelName)
                prefs.edit().putString(KEY_PREFERRED_SOURCES, obj.toString()).apply()
            }
        } else {
            obj.put(normalizedChannelName, provider)
            prefs.edit().putString(KEY_PREFERRED_SOURCES, obj.toString()).apply()
        }
    }

    fun getPreferredAudioForChannel(normalizedChannelName: String): String? {
        val raw = prefs.getString(KEY_CHANNEL_AUDIO_PREFS, null) ?: return null
        return try {
            JSONObject(raw).optString(normalizedChannelName, "").ifBlank { null }
        } catch (_: Exception) {
            null
        }
    }

    fun setPreferredAudioForChannel(normalizedChannelName: String, lang: String) {
        if (normalizedChannelName.isBlank()) return
        val obj = try {
            val raw = prefs.getString(KEY_CHANNEL_AUDIO_PREFS, null)
            if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
        if (lang.isBlank()) obj.remove(normalizedChannelName) else obj.put(normalizedChannelName, lang)
        prefs.edit().putString(KEY_CHANNEL_AUDIO_PREFS, obj.toString()).apply()
    }

    var jioMobile: String
        get() = prefs.getString(KEY_JIO_MOBILE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_JIO_MOBILE, value.trim()).apply()

    var jioAuthData: JioAuthData?
        get() {
            val raw = prefs.getString(KEY_JIO_AUTH_JSON, null) ?: return null
            if (raw.isBlank()) return null
            return try {
                val o = JSONObject(raw)
                val sso = o.optString("ssoToken", "")
                val auth = o.optString("authToken", "")
                if (sso.isBlank() && auth.isBlank()) return null
                JioAuthData(
                    ssoToken = sso,
                    authToken = auth,
                    crmid = o.optString("crmid", ""),
                    uniqueId = o.optString("uniqueId", ""),
                    deviceId = o.optString("deviceId", ""),
                    userId = o.optString("userId", ""),
                    refreshToken = o.optString("refreshToken", "")
                )
            } catch (_: Exception) {
                null
            }
        }
        set(value) {
            if (value == null) {
                prefs.edit().remove(KEY_JIO_AUTH_JSON).apply()
            } else {
                val o = JSONObject().apply {
                    put("ssoToken", value.ssoToken)
                    put("authToken", value.authToken)
                    put("crmid", value.crmid)
                    put("uniqueId", value.uniqueId)
                    put("deviceId", value.deviceId)
                    put("userId", value.userId)
                    put("refreshToken", value.refreshToken)
                }
                prefs.edit().putString(KEY_JIO_AUTH_JSON, o.toString()).apply()
            }
        }

    val isJioLoggedIn: Boolean
        get() = jioAuthData != null

    fun clearJioAuth() {
        prefs.edit()
            .remove(KEY_JIO_AUTH_JSON)
            .remove(KEY_JIO_MOBILE)
            .remove(KEY_JIO_NOT_IN_PLAN)
            .apply()
    }

    var notInPlanChannels: Set<String>
        get() = prefs.getStringSet(KEY_JIO_NOT_IN_PLAN, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_JIO_NOT_IN_PLAN, value.toSet()).apply()

    fun addNotInPlanChannel(channelId: String) {
        if (channelId.isBlank()) return
        val next = notInPlanChannels.toMutableSet()
        if (next.add(channelId)) {
            notInPlanChannels = next
        }
    }

    fun clearNotInPlanChannels() {
        prefs.edit().remove(KEY_JIO_NOT_IN_PLAN).apply()
    }

    fun toggleFavourite(normalizedName: String): Boolean {
        val current = favourites.toMutableSet()
        val added = if (current.contains(normalizedName)) {
            current.remove(normalizedName)
            false
        } else {
            current.add(normalizedName)
            true
        }
        favourites = current
        return added
    }

    fun recordRecentlyViewed(normalizedName: String) {
        val list = recentlyViewed.toMutableList()
        list.remove(normalizedName)
        list.add(0, normalizedName)
        recentlyViewed = list.take(MAX_RECENT)
        lastChannelNormalizedName = normalizedName
    }

    fun enabledLanguages(): List<String> =
        ALL_LANGUAGES.filter { it !in excludedLanguages }

    fun resetManifestUrls() {
        manifestUrls = listOf(decodeDefaultManifestUrl())
    }

    data class BackupImportSummary(
        val settingsCount: Int,
        val favouritesCount: Int,
        val playlistsCount: Int
    )

    /**
     * Serializes user favourites, channel/guide preferences, source settings, and custom playlists
     * to JSON for backup & restore. Intentionally excludes device-local JioTV auth tokens.
     */
    fun exportBackupJson(pretty: Boolean = true): String {
        val root = JSONObject().apply {
            put("app", "LiveTV")
            put("version", 1)
            put("exportedAtMs", System.currentTimeMillis())

            put("favourites", JSONArray(favourites.sorted()))
            put("recentlyViewed", JSONArray(recentlyViewed))
            put("excludedLanguages", JSONArray(excludedLanguages.sorted()))
            put("hiddenCategories", JSONArray(hiddenCategories.sorted()))
            put("categoryOrder", JSONArray(categoryOrder))
            put("noLanguageFilterMode", noLanguageFilterMode)
            put("channelNumbering", channelNumbering.name)
            put("bannerTimeoutSeconds", bannerTimeoutSeconds)
            put("accentColorHex", accentColorHex)
            put("bgOpacityPercent", bgOpacityPercent)
            put("visibleBannerButtons", JSONArray(visibleBannerButtons.sorted()))
            put("bannerButtonOrder", JSONArray(bannerButtonOrder))
            put("overlayBlurRadius", overlayBlurRadius)

            put("captionsEnabledByDefault", captionsEnabledByDefault)
            put("subtitleSize", subtitleSize.name)
            put("subtitleColor", subtitleColor.name)
            put("subtitleBgStyle", subtitleBgStyle.name)
            put("subtitleEdgeStyle", subtitleEdgeStyle.name)

            put("defaultQualityHeight", defaultQualityHeight)
            put("preferredAudioLang", preferredAudioLang)
            put("bufferPreset", bufferPreset.name)
            put("streamPreference", streamPreference.name)
            put("aspectMode", aspectMode.name)
            put("resumeFromLive", resumeFromLive)
            put("liveEdgeOffset", liveEdgeOffset.name)
            put("useTextureView", useTextureView)
            put("refreshInterval", refreshInterval.name)

            put("jioTvEnabled", jioTvEnabled)
            put("cncVerseEnabled", cncVerseEnabled)
            put("cncJioEnabled", cncJioEnabled)
            put("cncHideUnavailable", cncHideUnavailable)
            put("clownIptvEnabled", clownIptvEnabled)
            put("clownIptvHideUnavailable", clownIptvHideUnavailable)
            put("clownIptvGenre", clownIptvGenre)
            put("zeeRepoEnabled", zeeRepoEnabled)
            put("hideNotInPlan", hideNotInPlan)
            put("samsungTvEnabled", samsungTvEnabled)
            put("samsungRegion", samsungRegion)
            put("xiaomiTvEnabled", xiaomiTvEnabled)
            put("xiaomiRegion", xiaomiRegion)
            put("tclTvEnabled", tclTvEnabled)
            put("tclRegion", tclRegion)
            put("publicIptvEnabled", publicIptvEnabled)
            put("publicIptvRegion", publicIptvRegion)
            put("penguEnabled", penguEnabled)
            put("penguManifestUrl", penguManifestUrl)
            put("penguInclude24x7", penguInclude24x7)
            put("penguHideUnavailable", penguHideUnavailable)
            put("sourceOrder", JSONArray(sourceOrder))
            put("manifestUrls", JSONArray(manifestUrls))

            val plArr = JSONArray()
            customPlaylists.forEach { p ->
                plArr.put(JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("url", p.url)
                    put("enabled", p.enabled)
                    put("block", p.block)
                })
            }
            put("customPlaylists", plArr)

            prefs.getString(KEY_PREFERRED_SOURCES, null)?.let { raw ->
                runCatching { put("preferredSources", JSONObject(raw)) }
            }
            prefs.getString(KEY_CHANNEL_AUDIO_PREFS, null)?.let { raw ->
                runCatching { put("channelAudioPrefs", JSONObject(raw)) }
            }
        }
        return if (pretty) root.toString(2) else root.toString()
    }

    fun importBackupJson(rawJson: String): Result<BackupImportSummary> = runCatching {
        val root = JSONObject(rawJson.trim())
        var count = 0
        var favCount = 0
        var plCount = 0

        fun readStringSet(key: String): Set<String>? {
            val arr = root.optJSONArray(key) ?: return null
            return buildSet(arr.length()) {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim()
                    if (s.isNotEmpty()) add(s)
                }
            }
        }

        fun readStringList(key: String): List<String>? {
            val arr = root.optJSONArray(key) ?: return null
            return buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim()
                    if (s.isNotEmpty()) add(s)
                }
            }
        }

        readStringSet("favourites")?.let { favourites = it; favCount = it.size; count++ }
        readStringList("recentlyViewed")?.let { recentlyViewed = it; count++ }
        readStringSet("excludedLanguages")?.let { excludedLanguages = it; count++ }
        readStringSet("hiddenCategories")?.let { hiddenCategories = it; count++ }
        readStringList("categoryOrder")?.let { categoryOrder = it; count++ }
        if (root.has("noLanguageFilterMode")) { noLanguageFilterMode = root.optBoolean("noLanguageFilterMode"); count++ }
        if (root.has("channelNumbering")) { channelNumbering = ChannelNumbering.fromName(root.optString("channelNumbering")); count++ }
        if (root.has("bannerTimeoutSeconds")) { bannerTimeoutSeconds = root.optInt("bannerTimeoutSeconds", 8).coerceIn(0, 60); count++ }
        if (root.has("accentColorHex")) { accentColorHex = root.optString("accentColorHex", "#0A84FF").ifBlank { "#0A84FF" }; count++ }
        if (root.has("bgOpacityPercent")) { bgOpacityPercent = root.optInt("bgOpacityPercent", 90).coerceIn(40, 100); count++ }
        readStringSet("visibleBannerButtons")?.let { visibleBannerButtons = it; count++ }
        readStringList("bannerButtonOrder")?.let { bannerButtonOrder = it; count++ }
        if (root.has("overlayBlurRadius")) { overlayBlurRadius = root.optInt("overlayBlurRadius", 0); count++ }

        if (root.has("captionsEnabledByDefault")) { captionsEnabledByDefault = root.optBoolean("captionsEnabledByDefault"); count++ }
        if (root.has("subtitleSize")) { subtitleSize = SubtitleSize.fromName(root.optString("subtitleSize")); count++ }
        if (root.has("subtitleColor")) { subtitleColor = SubtitleColor.fromName(root.optString("subtitleColor")); count++ }
        if (root.has("subtitleBgStyle")) { subtitleBgStyle = SubtitleBgStyle.fromName(root.optString("subtitleBgStyle")); count++ }
        if (root.has("subtitleEdgeStyle")) { subtitleEdgeStyle = SubtitleEdgeStyle.fromName(root.optString("subtitleEdgeStyle")); count++ }

        if (root.has("defaultQualityHeight")) { defaultQualityHeight = root.optInt("defaultQualityHeight", 0); count++ }
        if (root.has("preferredAudioLang")) { preferredAudioLang = root.optString("preferredAudioLang", ""); count++ }
        if (root.has("bufferPreset")) { bufferPreset = BufferPreset.fromName(root.optString("bufferPreset")); count++ }
        if (root.has("streamPreference")) { streamPreference = StreamPreference.fromName(root.optString("streamPreference")); count++ }
        if (root.has("aspectMode")) { aspectMode = AspectMode.fromName(root.optString("aspectMode")); count++ }
        if (root.has("resumeFromLive")) { resumeFromLive = root.optBoolean("resumeFromLive", true); count++ }
        if (root.has("liveEdgeOffset")) { liveEdgeOffset = LiveEdgeOffset.fromName(root.optString("liveEdgeOffset")); count++ }
        if (root.has("useTextureView")) { useTextureView = root.optBoolean("useTextureView", false); count++ }
        if (root.has("refreshInterval")) { refreshInterval = RefreshInterval.fromName(root.optString("refreshInterval")); count++ }

        if (root.has("jioTvEnabled")) { jioTvEnabled = root.optBoolean("jioTvEnabled", true); count++ }
        if (root.has("cncVerseEnabled")) { cncVerseEnabled = root.optBoolean("cncVerseEnabled", true); count++ }
        if (root.has("cncJioEnabled")) { cncJioEnabled = root.optBoolean("cncJioEnabled", true); count++ }
        if (root.has("cncHideUnavailable")) { cncHideUnavailable = root.optBoolean("cncHideUnavailable", false); count++ }
        if (root.has("clownIptvEnabled")) { clownIptvEnabled = root.optBoolean("clownIptvEnabled", true); count++ }
        if (root.has("clownIptvHideUnavailable")) { clownIptvHideUnavailable = root.optBoolean("clownIptvHideUnavailable", false); count++ }
        if (root.has("clownIptvGenre")) { clownIptvGenre = root.optString("clownIptvGenre", "India"); count++ }
        if (root.has("zeeRepoEnabled")) { zeeRepoEnabled = root.optBoolean("zeeRepoEnabled", true); count++ }
        if (root.has("hideNotInPlan")) { hideNotInPlan = root.optBoolean("hideNotInPlan", false); count++ }
        if (root.has("samsungTvEnabled")) { samsungTvEnabled = root.optBoolean("samsungTvEnabled", false); count++ }
        if (root.has("samsungRegion")) { samsungRegion = root.optString("samsungRegion", "in"); count++ }
        if (root.has("xiaomiTvEnabled")) { xiaomiTvEnabled = root.optBoolean("xiaomiTvEnabled", false); count++ }
        if (root.has("xiaomiRegion")) { xiaomiRegion = root.optString("xiaomiRegion", "all"); count++ }
        if (root.has("tclTvEnabled")) { tclTvEnabled = root.optBoolean("tclTvEnabled", false); count++ }
        if (root.has("tclRegion")) { tclRegion = root.optString("tclRegion", "all"); count++ }
        if (root.has("publicIptvEnabled")) { publicIptvEnabled = root.optBoolean("publicIptvEnabled", false); count++ }
        if (root.has("publicIptvRegion")) { publicIptvRegion = root.optString("publicIptvRegion", "in"); count++ }
        if (root.has("penguEnabled")) { penguEnabled = root.optBoolean("penguEnabled", false); count++ }
        if (root.has("penguManifestUrl")) { penguManifestUrl = root.optString("penguManifestUrl", ""); count++ }
        if (root.has("penguInclude24x7")) { penguInclude24x7 = root.optBoolean("penguInclude24x7", false); count++ }
        if (root.has("penguHideUnavailable")) { penguHideUnavailable = root.optBoolean("penguHideUnavailable", false); count++ }
        readStringList("sourceOrder")?.let { sourceOrder = it; count++ }
        readStringList("manifestUrls")?.let { if (it.isNotEmpty()) { manifestUrls = it; count++ } }

        root.optJSONArray("customPlaylists")?.let { arr ->
            val parsed = buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "").trim()
                    val url = o.optString("url", "").trim()
                    if (id.isNotEmpty() && url.isNotEmpty()) {
                        add(
                            PlaylistConfig(
                                id = id,
                                name = o.optString("name", "Playlist").ifBlank { "Playlist" },
                                url = url,
                                enabled = o.optBoolean("enabled", true),
                                block = o.optInt("block", i).coerceIn(0, 9)
                            )
                        )
                    }
                }
            }
            customPlaylists = parsed
            plCount = parsed.size
            count++
        }

        root.optJSONObject("preferredSources")?.let {
            prefs.edit().putString(KEY_PREFERRED_SOURCES, it.toString()).apply()
            count++
        }
        root.optJSONObject("channelAudioPrefs")?.let {
            prefs.edit().putString(KEY_CHANNEL_AUDIO_PREFS, it.toString()).apply()
            count++
        }

        if (count == 0) error("No valid LiveTV settings found in backup file.")
        BackupImportSummary(count, favCount, plCount)
    }

    companion object {
        private const val DEFAULT_MANIFEST_B64 =
            "aHR0cHM6Ly9jbmN2ZXJzZS5kcGRucy5vcmcvdS9wX2Y3YjhiZDk3MzUyenBwL21hbmlmZXN0Lmpzb24="
        const val DEFAULT_FIRST_PROVIDER = "JioTvPlus"

        fun decodeDefaultManifestUrl(): String =
            String(Base64.decode(DEFAULT_MANIFEST_B64, Base64.DEFAULT), Charsets.UTF_8).trim()

        fun resolveManifestInput(raw: String): String {
            val trimmed = raw.trim()
            return when (trimmed.lowercase()) {
                "cnc", "jio", "mega", "addon" -> decodeDefaultManifestUrl()
                else -> trimmed
            }
        }
        private const val PREFS_NAME = "livetv_settings"
        private const val KEY_MANIFEST_URLS = "manifest_urls"
        private const val KEY_REFRESH_INTERVAL = "refresh_interval"
        private const val KEY_LAST_SYNC_MS = "last_sync_ms"
        private const val KEY_CATALOG_SCHEMA_VER = "catalog_schema_ver"
        private const val KEY_EXCLUDED_LANGUAGES = "excluded_languages"
        private const val KEY_HIDDEN_CATEGORIES = "hidden_categories"
        private const val KEY_CATEGORY_ORDER = "category_order"
        private const val KEY_NO_LANGUAGE_FILTER = "no_language_filter"
        private const val KEY_BANNER_TIMEOUT_SEC = "banner_timeout_sec"
        private const val KEY_SETUP_COMPLETED = "setup_completed"
        private const val KEY_ACCENT_COLOR_HEX = "accent_color_hex"
        private const val KEY_BG_OPACITY_PCT = "bg_opacity_pct"
        private const val KEY_RESUME_FROM_LIVE = "resume_from_live"
        private const val KEY_SRC_SAMSUNG_ENABLED = "src_samsung_enabled"
        private const val KEY_SAMSUNG_REGION = "samsung_region"
        private const val KEY_SRC_XIAOMI_ENABLED = "src_xiaomi_enabled"
        private const val KEY_XIAOMI_REGION = "xiaomi_region"
        private const val KEY_SRC_TCL_ENABLED = "src_tcl_enabled"
        private const val KEY_TCL_REGION = "tcl_region"
        private const val KEY_SRC_IPTV_ORG_ENABLED = "src_iptv_org_enabled"
        private const val KEY_IPTV_ORG_REGION = "iptv_org_region"
        private const val KEY_SRC_PENGU_ENABLED = "src_pengu_enabled"
        private const val KEY_PENGU_MANIFEST_URL = "pengu_manifest_url"
        private const val KEY_PENGU_INCLUDE_24X7 = "pengu_include_24x7"
        private const val KEY_PENGU_HIDE_UNAVAILABLE = "pengu_hide_unavailable"
        private const val KEY_SRC_CNC_JIO_ENABLED = "src_cnc_jio_enabled"
        private const val KEY_SRC_CLOWN_ENABLED = "src_clown_enabled"
        private const val KEY_CLOWN_HIDE_UNAVAILABLE = "clown_hide_unavailable"
        private const val KEY_CLOWN_GENRE = "clown_genre"
        private const val KEY_LIVE_EDGE_OFFSET = "live_edge_offset"
        private const val KEY_CAPTIONS_ENABLED = "captions_enabled"
        private const val KEY_SUBTITLE_SIZE = "subtitle_size"
        private const val KEY_SUBTITLE_COLOR = "subtitle_color"
        private const val KEY_SUBTITLE_BG = "subtitle_bg"
        private const val KEY_SUBTITLE_EDGE = "subtitle_edge"
        private const val KEY_USE_STB_NUMBERS = "use_stb_numbers"
        private const val KEY_CHANNEL_NUMBERING = "channel_numbering_mode"
        private const val KEY_CACHED_CATEGORIES = "cached_categories"
        private const val KEY_VISIBLE_BANNER_BUTTONS = "visible_banner_buttons"
        private const val KEY_BANNER_PREV_NEXT_MIGRATED = "banner_prev_next_migrated"
        private const val KEY_BANNER_BUTTON_ORDER = "banner_button_order"
        // TV Guide is always visible; LIVE appears ONLY during catch-up replay.
        // Captions, Record, Info, Switch Source, Quality, and PiP start unticked by default.
        val DEFAULT_BANNER_BUTTONS = setOf("prev", "next", "audio", "numpad", "fav")
        val ALL_LANGUAGES = listOf(
            "Hindi", "English", "Tamil", "Telugu", "Malayalam", "Kannada",
            "Bengali", "Marathi", "Gujarati", "Punjabi", "Odia",
            "Bhojpuri", "Assamese", "Urdu", "Japanese", "Korean", "Others"
        )
        val DEFAULT_BANNER_BUTTON_ORDER = listOf("guide", "prev", "next", "audio", "captions", "numpad", "fav", "record", "info", "source", "quality", "pip")
        val CUSTOMIZABLE_BANNER_BUTTONS = listOf(
            "prev" to "Previous Channel (<)",
            "next" to "Next Channel (>)",
            "audio" to "Audio Language",
            "captions" to "Captions / Subtitles (CC)",
            "numpad" to "Number Pad",
            "fav" to "Favourite",
            "record" to "Record",
            "info" to "Channel Info (i)",
            "source" to "Switch Source (src)",
            "quality" to "Video Quality",
            "pip" to "Picture-in-Picture"
        )
        val BANNER_BUTTON_LABELS = mapOf(
            "guide" to "TV Guide",
            "prev" to "Previous Channel (<)",
            "next" to "Next Channel (>)",
            "audio" to "Audio Language",
            "captions" to "Captions / Subtitles (CC)",
            "numpad" to "Number Pad",
            "fav" to "Favourite",
            "record" to "Record",
            "info" to "Channel Info (i)",
            "source" to "Switch Source (src)",
            "quality" to "Video Quality",
            "pip" to "Picture-in-Picture"
        )
        private const val KEY_OVERLAY_BLUR_RADIUS = "overlay_blur_radius"
        private const val KEY_DEFAULT_QUALITY_HEIGHT = "default_quality_height"
        private const val KEY_PREFERRED_AUDIO_LANG = "preferred_audio_lang"
        private const val KEY_BUFFER_PRESET = "buffer_preset"
        private const val KEY_STREAM_PREFERENCE = "stream_preference"
        private const val KEY_USE_TEXTURE_VIEW = "use_texture_view"
        private const val KEY_SRC_JIOTV_ENABLED = "src_jiotv_enabled"
        private const val KEY_SRC_CNC_ENABLED = "src_cnc_enabled"
        private const val KEY_CNC_HIDE_UNAVAILABLE = "cnc_hide_unavailable"
        private const val KEY_SOURCE_ORDER = "source_order"
        private const val KEY_SRC_ZEE_ENABLED = "src_zee_enabled"
        val DEFAULT_SOURCE_ORDER = listOf(
            "JioTV",
            "ZeeRepo",
            "SamsungTV+",
            "XiaomiTV+",
            "TCLPlus",
            "PublicIPTV",
            "Custom",
            "PenguPlay",
            "ClownIPTV",
            "CNCVerse"
        )
        val SOURCE_ORDER_LABELS = mapOf(
            "JioTV" to "JioTV Account (Official)",
            "ZeeRepo" to "Zee Repository",
            "SamsungTV+" to "Samsung TV+",
            "XiaomiTV+" to "Xiaomi TV+ (Experimental)",
            "TCLPlus" to "TCL Channel (Experimental)",
            "PublicIPTV" to "Public IPTV (iptv-org)",
            "Custom" to "Custom Playlists (M3U)",
            "PenguPlay" to "PenguPlay Addon",
            "ClownIPTV" to "CNCVerse · ClownIPTV",
            "CNCVerse" to "CNCVerse · JioTV+"
        )
        private const val KEY_HIDE_NOT_IN_PLAN = "hide_not_in_plan"
        private const val KEY_CUSTOM_PLAYLISTS = "custom_playlists"
        private const val KEY_ASPECT_MODE = "aspect_mode"
        private const val KEY_FAVOURITES = "favourites"
        private const val KEY_RECENTLY_VIEWED = "recently_viewed"
        private const val KEY_LAST_CHANNEL = "last_channel"
        private const val KEY_PREFERRED_SOURCES = "preferred_sources"
        private const val KEY_CHANNEL_AUDIO_PREFS = "channel_audio_prefs"
        private const val KEY_JIO_AUTH_JSON = "jio_auth_json"
        private const val KEY_JIO_MOBILE = "jio_mobile"
        private const val KEY_JIO_NOT_IN_PLAN = "jio_not_in_plan"
        private const val MAX_RECENT = 30
    }
}
