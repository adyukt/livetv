package `is`.live.tv.ui.dialog

import android.app.AlertDialog
import android.content.Context
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import `is`.live.tv.R
import `is`.live.tv.data.jio.ClownIptvNormalizer
import `is`.live.tv.data.jio.CustomPlaylistRepository
import `is`.live.tv.data.jio.FastM3uSourceRepository
import `is`.live.tv.data.jio.PenguPlayRepository
import `is`.live.tv.data.jio.PublicIptvRepository
import `is`.live.tv.data.jio.SamsungTvPlusRepository
import `is`.live.tv.data.jio.ZeeRepository
import `is`.live.tv.data.model.AspectMode
import `is`.live.tv.data.model.BufferPreset
import `is`.live.tv.data.model.LiveEdgeOffset
import `is`.live.tv.data.model.PlaylistConfig
import `is`.live.tv.data.model.RefreshInterval
import `is`.live.tv.data.model.StreamPreference
import `is`.live.tv.data.model.SubtitleBgStyle
import `is`.live.tv.data.model.SubtitleColor
import `is`.live.tv.data.model.SubtitleEdgeStyle
import `is`.live.tv.data.model.SubtitleSize
import `is`.live.tv.data.prefs.SettingsStore
import `is`.live.tv.ui.AccentStyler
import `is`.live.tv.ui.adapter.SimplePillAdapter
import `is`.live.tv.ui.adapter.SimplePillItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class SettingsOverlay(
    private val context: Context,
    private val rootView: View,
    private val settings: SettingsStore,
    private val onRequestRefresh: () -> Unit,
    private val onFiltersChanged: () -> Unit,
    private val onPlaybackSettingsChanged: () -> Unit,
    private val onBufferSettingsChanged: () -> Unit,
    private val onAccentChanged: (Int) -> Unit,
    private val onOpenDonate: () -> Unit,
    private val onClearCache: () -> Unit,
    private val onClose: () -> Unit,
    private val onRequestJioLogin: () -> Unit = {},
    private val onJioAccountChanged: () -> Unit = {},
    private val onSourcesChanged: () -> Unit = {},
    private val onRefreshSource: (String) -> Unit = {},
    private val onRefreshZeeRepo: () -> Unit = {},
    private val onPlaylistsChanged: (forceNetwork: Boolean) -> Unit = {},
    private val onBannerButtonsChanged: () -> Unit = {},
    private val onSubtitleStyleChanged: () -> Unit = {},
    private val onSourceOrderChanged: () -> Unit = {},
    private val onCncHideUnavailableChanged: () -> Unit = {},
    private val onClownHideUnavailableChanged: () -> Unit = {},
    private val onPenguHideUnavailableChanged: () -> Unit = {},
    private val onExportBackup: () -> Unit = {},
    private val onImportBackup: () -> Unit = {},
    private val onBackupRestored: () -> Unit = {}
) {

    interface Host {
        fun getAllDiscoveredLanguages(): List<String>
        fun getAllDiscoveredCategories(): List<String>
        fun getChannelCountSummary(): String
        fun getCncProbeStatus(): String = ""
        fun getClownProbeStatus(): String = ""
        fun getPenguProbeStatus(): String = ""
    }

    private enum class Page {
        ROOT,
        SOURCES,
        SOURCE_ORDER,
        SOURCE_JIOTV,
        SOURCE_CNCVERSE,
        SOURCE_CNC_JIOTV,
        SOURCE_CNC_CLOWN,
        SOURCE_ZEEREPO,
        SOURCE_SAMSUNG,
        SOURCE_XIAOMI,
        SOURCE_TCL,
        SOURCE_IPTV_ORG,
        SOURCE_PENGU,
        SOURCE_PLAYLISTS,
        REGION_PICKER,
        DISPLAY,
        SUBTITLES,
        BANNER_BUTTONS,
        PLAYBACK,
        BACKUP,
        HIDDEN_LANGUAGES,
        CATEGORIES,
        PREFERRED_AUDIO,
        ACCENT_COLOR,
        CREDITS
    }

    private var host: Host? = null
    private var currentPage: Page = Page.ROOT
    private var regionPickerTarget: Page = Page.SOURCE_SAMSUNG
    private var movingCategory: String? = null
    private var movingButtonKey: String? = null
    private var movingSourceKey: String? = null
    private var movingEnteredAtMs: Long = 0L
    private var movingConfirmedAtMs: Long = 0L
    private var swallowKeyUpAfterLongPress: Boolean = false
    private var swallowKeyUpAfterConfirm: Boolean = false

    private val backBtn: ImageView = rootView.findViewById(R.id.settingsBackBtn)
    private val headerTitle: TextView = rootView.findViewById(R.id.settingsHeaderTitle)
    private val subtitleView: TextView = rootView.findViewById(R.id.settingsSubtitle)
    private val detailTitle: TextView = rootView.findViewById(R.id.settingsDetailTitle)
    private val detailHint: TextView = rootView.findViewById(R.id.settingsDetailHint)
    private val recycler: RecyclerView = rootView.findViewById(R.id.settingsRecyclerView)

    private val adapter = SimplePillAdapter(
        onItemClick = { item -> handleItemClick(item) },
        onItemFocused = { item ->
            if (movingCategory == null && movingButtonKey == null && movingSourceKey == null) {
                detailTitle.text = item.title
                detailHint.text = item.detailHint
            }
        },
        onItemLongClick = { item -> handleItemLongClick(item) },
        onItemKey = { item, keyCode, event -> handleItemKey(item, keyCode, event) }
    )

    init {
        recycler.layoutManager = LinearLayoutManager(context)
        recycler.itemAnimator = null
        recycler.adapter = adapter
        backBtn.setOnClickListener { handleBack() }
    }

    fun attachHost(h: Host) {
        host = h
    }

    fun applyAccent(color: Int) {
        adapter.setAccentColor(color)
        val r = 18f * context.resources.displayMetrics.density
        backBtn.background = AccentStyler.pillBackground(color, r)
        backBtn.imageTintList = AccentStyler.pillTextColor(color)
    }

    fun isVisible(): Boolean = rootView.visibility == View.VISIBLE

    fun show() {
        rootView.visibility = View.VISIBLE
        navigateTo(Page.ROOT)
    }

    fun hide() {
        movingCategory = null
        movingButtonKey = null
        movingSourceKey = null
        swallowKeyUpAfterLongPress = false
        swallowKeyUpAfterConfirm = false
        currentPage = Page.ROOT
        rootView.visibility = View.GONE
    }

    fun handleBack(): Boolean {
        if (!isVisible()) return false
        if (movingCategory != null) {
            val prevCat = movingCategory
            movingCategory = null
            swallowKeyUpAfterLongPress = false
            swallowKeyUpAfterConfirm = false
            renderPage(Page.CATEGORIES, resetFocus = false, focusItemId = prevCat?.let { "edit_cat:$it" })
            return true
        }
        if (movingButtonKey != null) {
            val prevKey = movingButtonKey
            movingButtonKey = null
            swallowKeyUpAfterLongPress = false
            swallowKeyUpAfterConfirm = false
            renderPage(Page.BANNER_BUTTONS, resetFocus = false, focusItemId = prevKey?.let { "banner_btn:$it" })
            return true
        }
        if (movingSourceKey != null) {
            val prevKey = movingSourceKey
            movingSourceKey = null
            swallowKeyUpAfterLongPress = false
            swallowKeyUpAfterConfirm = false
            renderPage(Page.SOURCE_ORDER, resetFocus = false, focusItemId = prevKey?.let { "src_order:$it" })
            return true
        }
        when (currentPage) {
            Page.ROOT -> {
                hide()
                onClose()
            }
            Page.SOURCES, Page.DISPLAY, Page.PLAYBACK, Page.BACKUP, Page.CREDITS -> navigateTo(Page.ROOT)
            Page.SOURCE_ORDER, Page.SOURCE_JIOTV, Page.SOURCE_CNCVERSE, Page.SOURCE_ZEEREPO,
            Page.SOURCE_SAMSUNG, Page.SOURCE_XIAOMI, Page.SOURCE_TCL,
            Page.SOURCE_IPTV_ORG, Page.SOURCE_PENGU, Page.SOURCE_PLAYLISTS -> navigateTo(Page.SOURCES)
            Page.SOURCE_CNC_JIOTV, Page.SOURCE_CNC_CLOWN -> navigateTo(Page.SOURCE_CNCVERSE)
            Page.REGION_PICKER -> navigateTo(regionPickerTarget)
            Page.HIDDEN_LANGUAGES, Page.CATEGORIES, Page.ACCENT_COLOR,
            Page.BANNER_BUTTONS, Page.SUBTITLES -> navigateTo(Page.DISPLAY)
            Page.PREFERRED_AUDIO -> navigateTo(Page.PLAYBACK)
        }
        return true
    }

    fun refreshValuesIfVisible() {
        if (!isVisible()) return
        renderPage(currentPage, resetFocus = false)
    }

    private fun navigateTo(page: Page) {
        movingCategory = null
        movingButtonKey = null
        movingSourceKey = null
        swallowKeyUpAfterLongPress = false
        swallowKeyUpAfterConfirm = false
        currentPage = page
        renderPage(page, resetFocus = true)
    }

    private fun renderPage(page: Page, resetFocus: Boolean, focusItemId: String? = null) {
        val items: List<SimplePillItem> = when (page) {
            Page.ROOT -> {
                headerTitle.text = "Settings"
                subtitleView.text = "Configure sources, interface, and streaming"
                val summary = host?.getChannelCountSummary() ?: ""
                val enabledCount = listOf(
                    settings.jioTvEnabled,
                    settings.cncVerseEnabled && (settings.cncJioEnabled || settings.clownIptvEnabled),
                    settings.penguEnabled && settings.penguManifestUrl.isNotBlank(),
                    settings.zeeRepoEnabled,
                    settings.samsungTvEnabled,
                    settings.xiaomiTvEnabled,
                    settings.tclTvEnabled,
                    settings.publicIptvEnabled
                ).count { it }
                listOf(
                    SimplePillItem(
                        "group_sources",
                        "Content Sources",
                        "$enabledCount active",
                        "Manage JioTV, CNCVerse (JioTV+ & ClownIPTV), PenguPlay, Zee Repository, Samsung TV+, Xiaomi TV+, TCL Channel, Public IPTV, and your own M3U/M3U8 playlists.\n\n$summary"
                    ),
                    SimplePillItem(
                        "group_display",
                        "Display & Interface",
                        "",
                        "Manage languages, categories (hidden categories automatically move to Others), subtitles & captions style, banner buttons and their order, and accent theme."
                    ),
                    SimplePillItem(
                        "group_playback",
                        "Playback & Streaming",
                        "",
                        "Configure stream priority, locked resolution quality, aspect ratio, preferred audio language, pause resume behaviour, live edge offset, and buffer size."
                    ),
                    SimplePillItem(
                        "open_backup",
                        "Backup & Restore",
                        "${settings.favourites.size} favs",
                        "Export or import your favourites, channel numbering, categories, banner buttons, custom playlists, and settings as JSON."
                    ),
                    SimplePillItem(
                        "open_donate",
                        "Support CNCVerse",
                        "",
                        "Support upstream CNCVerse infrastructure and server costs."
                    ),
                    SimplePillItem(
                        "open_credits",
                        "Credits & Thanks",
                        "",
                        "Acknowledgements for the design inspirations, channel providers, playlists, EPG guides, and open-source projects that make Live TV possible."
                    ),
                    SimplePillItem(
                        "clear_cache",
                        "Clear Cache & Reset Guide",
                        "",
                        "Removes cached catalogs, EPG guide files, and thumbnails so fresh data downloads on the next sync."
                    )
                )
            }
            Page.SOURCES -> {
                headerTitle.text = "Content Sources"
                subtitleView.text = "Enable, sign in, and sync live TV providers"
                val jioDetail = when {
                    !settings.jioTvEnabled -> "Status: Disabled"
                    settings.isJioLoggedIn -> "Status: Enabled (Signed in)"
                    else -> "Status: Enabled (Sign in required for official live streams)"
                }
                val cncDetail = "Configured URLs: ${settings.manifestUrls.size}"
                val samDetail = "Region: ${settings.samsungRegion.uppercase()}"
                val plCount = settings.customPlaylists.count { it.enabled }
                listOf(
                    SimplePillItem(
                        "open_src_jio",
                        "JioTV Account",
                        if (settings.jioTvEnabled) "Enabled" else "Disabled",
                        "Primary official source for channels included in your Jio plan, plus public programme guide and catch-up replay.\n\n$jioDetail"
                    ),
                    SimplePillItem(
                        "open_src_cnc",
                        "CNCVerse Addon",
                        if (settings.cncVerseEnabled) "Enabled" else "Disabled",
                        "Community Stremio addon providing two independent sections: JioTV+ and ClownIPTV.\n\n$cncDetail"
                    ),
                    SimplePillItem(
                        "open_src_zee",
                        "Zee Repository",
                        if (settings.zeeRepoEnabled) "Enabled" else "Disabled",
                        "Community Zee & Sony playlist feeds with automatic token freshness selection."
                    ),
                    SimplePillItem(
                        "open_src_samsung",
                        "Samsung TV+",
                        if (settings.samsungTvEnabled) "Enabled" else "Disabled",
                        "Free ad-supported live channels and programme guide powered by i.mjh.nz (no login required).\n\n$samDetail"
                    ),
                    SimplePillItem(
                        "open_src_xiaomi",
                        "Xiaomi TV+ (Experimental)",
                        if (settings.xiaomiTvEnabled) "Enabled" else "Disabled",
                        "Experimental: direct Xiaomi TV+ live catalog & EPG API with apsattv.com fallback (no login required)."
                    ),
                    SimplePillItem(
                        "open_src_tcl",
                        "TCL Channel (Experimental)",
                        if (settings.tclTvEnabled) "Enabled" else "Disabled",
                        "Experimental: direct TCL Channel Waterfall live API supplemented by apsattv.com/tclplus.m3u (no login required)."
                    ),
                    SimplePillItem(
                        "open_src_iptvorg",
                        "Public IPTV (iptv-org)",
                        if (settings.publicIptvEnabled) "Enabled" else "Disabled",
                        "Community-curated free-to-air public television channels across India and global regions.\n\nRegion: ${PublicIptvRepository.regionLabel(settings.publicIptvRegion)}"
                    ),
                    SimplePillItem(
                        "open_src_pengu",
                        "PenguPlay Addon",
                        when {
                            settings.penguManifestUrl.isBlank() -> "Not set"
                            settings.penguEnabled -> "Enabled"
                            else -> "Disabled"
                        },
                        "Stremio live TV addon (pengu.uk) using your own auth token or manifest URL. Streams are resolved live on playback and merged with existing channels."
                    ),
                    SimplePillItem(
                        "open_src_playlists",
                        "Custom Playlists (M3U)",
                        if (plCount > 0) "Enabled" else "Disabled",
                        "Import your own HTTP/HTTPS M3U or M3U8 IPTV playlists ($plCount active; supports ClearKey, Widevine, and custom headers)."
                    ),
                    SimplePillItem(
                        "open_source_order",
                        "Source Priority Order",
                        "${settings.sourceOrder.firstOrNull().orEmpty()} first",
                        "Choose which source loads first when a channel exists in multiple providers. Higher sources are tried first; CNCVerse sits last by default."
                    )
                )
            }
            Page.SOURCE_ORDER -> {
                headerTitle.text = "Source Priority Order"
                subtitleView.text = "Higher sources try first · Tap or long-press to move"
                val order = settings.sourceOrder
                val items = order.mapIndexed { idx, key ->
                    val label = SettingsStore.SOURCE_ORDER_LABELS[key] ?: key
                    val isMoving = movingSourceKey == key
                    SimplePillItem(
                        id = "src_order:$key",
                        title = "${idx + 1}. $label",
                        value = if (isMoving) "↕ MOVING" else "",
                        detailHint = if (isMoving) {
                            "Moving $label — Press ▲ / ▼ (or tap another row) to place it, then OK to save."
                        } else {
                            "OK or Long-press OK: Move $label up or down in priority order.\n\nWhen a channel has multiple sources, higher entries are tried first."
                        }
                    )
                }
                items + SimplePillItem(
                    "reset_source_order",
                    "Reset Default Order",
                    "",
                    "Restores default order with official and direct FAST sources first and CNCVerse last."
                )
            }
            Page.SOURCE_JIOTV -> {
                headerTitle.text = "JioTV Account"
                subtitleView.text = "Official live streams, EPG, and catch-up replay"
                val skipped = settings.notInPlanChannels.size
                val autoHide = settings.jioTvEnabled && !settings.cncVerseEnabled
                val hideVal = when {
                    autoHide -> "Auto On"
                    settings.hideNotInPlan -> "On"
                    else -> "Off"
                }
                buildList {
                    add(
                        SimplePillItem(
                            "toggle_src_jio",
                            "Enable JioTV",
                            if (settings.jioTvEnabled) "On" else "Off",
                            "Prioritize official JioTV feeds for channels included in your account plan."
                        )
                    )
                    add(
                        SimplePillItem(
                            "toggle_only_jiotv_mode",
                            "Only JioTV Channels",
                            if (settings.onlyJioTvMode) "On" else "Off",
                            "Show ONLY channels listed in the JioTV+ catalog (exact JioTV+ channel numbers and categories), hiding all extra channels even when other sources are enabled. Streams from other enabled sources still map as backups for JioTV+ channels."
                        )
                    )
                    add(
                        SimplePillItem(
                            "refresh_jiotvplus_catalog",
                            "Refresh JioTV+ Lineup",
                            "",
                            "Download the latest JioTV+ channel numbers and categories directly from the public metadata API (also refreshes automatically every 14 days)."
                        )
                    )
                    add(
                        SimplePillItem(
                            "toggle_hide_not_in_plan",
                            "Hide Unavailable Channels",
                            hideVal,
                            if (autoHide) {
                                "Automatically enabled because CNCVerse is turned off. Paid add-ons and channels outside your plan are hidden unless another active source can play them."
                            } else {
                                "Hide premium add-ons and channels outside your plan when no active fallback source exists. Turning this off clears learned plan exclusions."
                            }
                        )
                    )
                    if (settings.isJioLoggedIn) {
                        add(
                            SimplePillItem(
                                "jio_status",
                                "Account Status",
                                if (settings.jioMobile.isNotBlank()) "+91 ${settings.jioMobile}" else "Signed in",
                                "Your JioTV session refreshes automatically in the background."
                            )
                        )
                        add(
                            SimplePillItem(
                                "jio_clear_not_in_plan",
                                "Reset Plan Exclusions",
                                "$skipped cached",
                                "Clears channels previously marked as outside your Jio plan (code 3012) so they are re-checked."
                            )
                        )
                        add(
                            SimplePillItem(
                                "jio_sign_out",
                                "Sign Out",
                                "",
                                "Removes your saved JioTV session tokens from this device."
                            )
                        )
                    } else {
                        add(
                            SimplePillItem(
                                "jio_sign_in",
                                "Sign In with OTP",
                                "",
                                "Sign in with your Jio mobile number to unlock official live channels and catch-up replay."
                            )
                        )
                    }
                }
            }
            Page.SOURCE_CNCVERSE -> {
                headerTitle.text = "CNCVerse Addon"
                subtitleView.text = "Manage JioTV+ and ClownIPTV sections separately"
                val lastSync = if (settings.lastSyncMs > 0L) {
                    SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(settings.lastSyncMs))
                } else "Never"
                val summary = host?.getChannelCountSummary() ?: ""
                val jioVal = when {
                    !settings.cncVerseEnabled || !settings.cncJioEnabled -> "Disabled"
                    settings.cncHideUnavailable && host?.getCncProbeStatus()?.contains("Hidden") == true -> "Hidden"
                    else -> "Enabled"
                }
                val clownVal = when {
                    !settings.cncVerseEnabled || !settings.clownIptvEnabled -> "Disabled"
                    settings.clownIptvHideUnavailable && host?.getClownProbeStatus()?.contains("Hidden") == true -> "Hidden"
                    else -> "Enabled · ${settings.clownIptvGenre}"
                }
                listOf(
                    SimplePillItem(
                        "open_cnc_jiotv",
                        "JioTV+ (CNCVerse)",
                        jioVal,
                        "Open JioTV+ settings: enable/disable independently, hide automatically during upstream maintenance or outages, and sync."
                    ),
                    SimplePillItem(
                        "open_cnc_clown",
                        "ClownIPTV (CNCVerse)",
                        clownVal,
                        "Open ClownIPTV settings: enable/disable independently, hide automatically when unavailable, choose region/genre (default: India), and sync."
                    ),
                    SimplePillItem(
                        "toggle_src_cnc",
                        "Enable CNCVerse Addon",
                        if (settings.cncVerseEnabled) "On" else "Off",
                        "Master toggle for all CNCVerse addon catalogs (both JioTV+ and ClownIPTV)."
                    ),
                    SimplePillItem(
                        "manifest_urls",
                        "Manifest URLs",
                        "${settings.manifestUrls.size} saved",
                        "Add or edit Stremio manifest.json URLs (one per line).\n\nConfigured:\n${settings.manifestUrls.joinToString("\n").ifBlank { "None" }}"
                    ),
                    SimplePillItem(
                        "refresh_interval",
                        "Sync Frequency",
                        settings.refreshInterval.label,
                        "Choose how often cached channel catalogs refresh automatically."
                    ),
                    SimplePillItem(
                        "refresh_now",
                        "Synchronize All Now",
                        lastSync,
                        "Immediately download updated JioTV+ and ClownIPTV catalogs and fresh tokens.\n\nLast sync: $lastSync\n$summary"
                    )
                )
            }
            Page.SOURCE_CNC_JIOTV -> {
                headerTitle.text = "JioTV+ (CNCVerse)"
                subtitleView.text = "Independent settings for CNCVerse JioTV+ streams"
                listOf(
                    SimplePillItem(
                        "toggle_cnc_jio",
                        "Enable JioTV+",
                        if (settings.cncVerseEnabled && settings.cncJioEnabled) "On" else "Off",
                        "Include JioTV+ and Hotstar streams from CNCVerse without affecting ClownIPTV."
                    ),
                    SimplePillItem(
                        "toggle_cnc_hide_unavailable",
                        "Hide When Unavailable",
                        if (settings.cncHideUnavailable) host?.getCncProbeStatus().orEmpty().ifBlank { "On" } else "Off",
                        "Tests JioTV+ streams in the background (rejects maintenance placeholders). When unreachable, JioTV+ channels are hidden while ClownIPTV and all other sources remain visible."
                    ),
                    SimplePillItem(
                        "refresh_cnc_jio",
                        "Sync JioTV+ Now",
                        "",
                        "Refresh CNCVerse catalogs and re-check JioTV+ availability immediately."
                    )
                )
            }
            Page.SOURCE_CNC_CLOWN -> {
                headerTitle.text = "ClownIPTV (CNCVerse)"
                subtitleView.text = "Independent settings for CNCVerse ClownIPTV streams"
                listOf(
                    SimplePillItem(
                        "toggle_cnc_clown",
                        "Enable ClownIPTV",
                        if (settings.cncVerseEnabled && settings.clownIptvEnabled) "On" else "Off",
                        "Include ClownIPTV live channels from CNCVerse without affecting JioTV+."
                    ),
                    SimplePillItem(
                        "toggle_clown_hide_unavailable",
                        "Hide When Unavailable",
                        if (settings.clownIptvHideUnavailable) host?.getClownProbeStatus().orEmpty().ifBlank { "On" } else "Off",
                        "Tests ClownIPTV streams in the background. When unreachable, ClownIPTV channels are hidden while JioTV+ and all other sources remain visible."
                    ),
                    SimplePillItem(
                        "clown_genre_pick",
                        "Region / Genre",
                        ClownIptvNormalizer.genreLabel(settings.clownIptvGenre),
                        "Select which ClownIPTV catalog region to load. India (Recommended) fetches all Indian SD & HD channels cleanly."
                    ),
                    SimplePillItem(
                        "refresh_cnc_clown",
                        "Sync ClownIPTV Now",
                        "",
                        "Download the latest ClownIPTV lineup for the selected region and re-check availability."
                    )
                )
            }
            Page.SOURCE_ZEEREPO -> {
                headerTitle.text = "Zee Repository"
                subtitleView.text = "Community playlists with automatic token checks"
                val tokenInfo = ZeeRepository.getTokenHealthSummary()
                listOf(
                    SimplePillItem(
                        "toggle_src_zee",
                        "Enable Zee Repository",
                        if (settings.zeeRepoEnabled) "On" else "Off",
                        "Try fresh community Zee and Sony streams automatically. Expired or offline endpoints are skipped instantly."
                    ),
                    SimplePillItem(
                        "refresh_zee",
                        "Refresh Tokens & Playlists",
                        "",
                        "Download the freshest available token feed (cookie2.json / cookie.json) and playlist metadata.\n\nStatus: $tokenInfo"
                    )
                )
            }
            Page.SOURCE_SAMSUNG -> {
                headerTitle.text = "Samsung TV+"
                subtitleView.text = "Free live channels and programme guide"
                val regions = SamsungTvPlusRepository.getAvailableRegions()
                val regionLabel = regions
                    .firstOrNull { it.first.equals(settings.samsungRegion, true) }?.second
                    ?: settings.samsungRegion.uppercase()
                listOf(
                    SimplePillItem(
                        "toggle_src_samsung",
                        "Enable Samsung TV+",
                        if (settings.samsungTvEnabled) "On" else "Off",
                        "Adds free Samsung TV+ channels and XMLTV EPG via i.mjh.nz. No account required."
                    ),
                    SimplePillItem(
                        "samsung_region_pick",
                        "Region",
                        regionLabel,
                        "Select from all ${regions.size} available Samsung TV+ regions or load all regions combined."
                    ),
                    SimplePillItem(
                        "samsung_refresh",
                        "Refresh Samsung Lineup",
                        "",
                        "Re-download the latest Samsung TV+ channel catalog and guide."
                    )
                )
            }
            Page.SOURCE_XIAOMI -> {
                headerTitle.text = "Xiaomi TV+ (Experimental)"
                subtitleView.text = "Experimental · Direct FAST catalog and EPG"
                listOf(
                    SimplePillItem(
                        "toggle_src_xiaomi",
                        "Enable Xiaomi TV+",
                        if (settings.xiaomiTvEnabled) "On" else "Off",
                        "Loads live channels and EPG directly from Xiaomi TV+ with apsattv.com/xiaomi.m3u as supplement and fallback. Matching channels merge automatically."
                    ),
                    SimplePillItem(
                        "xiaomi_region_pick",
                        "Region Filter",
                        FastM3uSourceRepository.regionLabel(settings.xiaomiRegion),
                        "Select the Xiaomi TV+ regional lineup or combine regions with All Regions."
                    ),
                    SimplePillItem(
                        "xiaomi_refresh",
                        "Refresh Xiaomi Lineup",
                        "",
                        "Re-download the latest Xiaomi TV+ guide catalog and fallback playlist."
                    )
                )
            }
            Page.SOURCE_TCL -> {
                headerTitle.text = "TCL Channel (Experimental)"
                subtitleView.text = "Experimental · Direct Waterfall API + FAST playlist"
                listOf(
                    SimplePillItem(
                        "toggle_src_tcl",
                        "Enable TCL Channel",
                        if (settings.tclTvEnabled) "On" else "Off",
                        "Loads live channels directly from TCL Channel's Waterfall API and supplements with apsattv.com/tclplus.m3u. Matching channels merge automatically."
                    ),
                    SimplePillItem(
                        "tcl_region_pick",
                        "Region Filter",
                        FastM3uSourceRepository.regionLabel(settings.tclRegion),
                        "Select the TCL Channel zone/region or show all regions."
                    ),
                    SimplePillItem(
                        "tcl_refresh",
                        "Refresh TCL Lineup",
                        "",
                        "Re-download the latest TCL Channel API lineup and fallback playlist."
                    )
                )
            }
            Page.SOURCE_IPTV_ORG -> {
                headerTitle.text = "Public IPTV (iptv-org)"
                subtitleView.text = "Free public live streams by country"
                listOf(
                    SimplePillItem(
                        "toggle_src_iptvorg",
                        "Enable Public IPTV",
                        if (settings.publicIptvEnabled) "On" else "Off",
                        "Adds free-to-air public channels curated by iptv-org. Matching channels merge with existing sources."
                    ),
                    SimplePillItem(
                        "iptvorg_region_pick",
                        "Region",
                        PublicIptvRepository.regionLabel(settings.publicIptvRegion),
                        "Choose any country playlist (e.g. India has 800+ channels) or load All Regions."
                    ),
                    SimplePillItem(
                        "iptvorg_refresh",
                        "Refresh Public IPTV",
                        "",
                        "Re-download the latest iptv-org playlist for the selected region."
                    )
                )
            }
            Page.SOURCE_PENGU -> {
                headerTitle.text = "PenguPlay Addon"
                subtitleView.text = "Live Indian TV streams via pengu.uk Stremio addon"
                val hasUrl = settings.penguManifestUrl.isNotBlank()
                listOf(
                    SimplePillItem(
                        "toggle_src_pengu",
                        "Enable PenguPlay",
                        if (settings.penguEnabled && hasUrl) "On" else "Off",
                        "Adds live TV channels from your configured PenguPlay addon, grouped into SD and HD with duplicate feeds attached as alternate sources."
                    ),
                    SimplePillItem(
                        "toggle_pengu_hide_unavailable",
                        "Hide When Unavailable",
                        if (settings.penguHideUnavailable) host?.getPenguProbeStatus().orEmpty().ifBlank { "On" } else "Off",
                        "Tests PenguPlay manifest and live stream availability in the background. When unreachable, PenguPlay-only channels are hidden while other sources remain visible."
                    ),
                    SimplePillItem(
                        "pengu_edit_url",
                        "Manifest URL / Auth Token",
                        if (hasUrl) "Configured" else "Not set",
                        "Paste your PenguPlay manifest.json URL or just your auth_token. Saved locally on this device only."
                    ),
                    SimplePillItem(
                        "toggle_pengu_24x7",
                        "Include 24/7 Movie & Actor Channels",
                        if (settings.penguInclude24x7) "On" else "Off",
                        "When off (recommended), hides 24/7 actor, singer, director, and dubbed movie loops to keep the TV guide clean."
                    ),
                    SimplePillItem(
                        "pengu_refresh",
                        "Sync PenguPlay Now",
                        "",
                        "Fetch the latest PenguPlay live TV catalog using your configured URL or auth token."
                    )
                )
            }
            Page.BACKUP -> {
                headerTitle.text = "Backup & Restore"
                subtitleView.text = "Export or import favourites and app settings"
                listOf(
                    SimplePillItem(
                        "backup_export",
                        "Export Settings & Favourites",
                        "${settings.favourites.size} favs",
                        "Saves a JSON backup containing favourites, language/category preferences, channel numbering, banner buttons, source settings, and custom playlists. JioTV login tokens are excluded for safety."
                    ),
                    SimplePillItem(
                        "backup_import",
                        "Import Backup File",
                        "",
                        "Choose a previously exported LiveTV JSON backup file to restore your favourites and settings."
                    ),
                    SimplePillItem(
                        "backup_import_paste",
                        "Paste Backup JSON",
                        "",
                        "Useful on Android TV boxes without a file manager: paste exported JSON text directly to restore."
                    )
                )
            }
            Page.REGION_PICKER -> {
                val (title, regions, activeCode) = when (regionPickerTarget) {
                    Page.SOURCE_SAMSUNG -> Triple("Samsung TV+ Region", SamsungTvPlusRepository.getAvailableRegions(), settings.samsungRegion)
                    Page.SOURCE_XIAOMI -> Triple("Xiaomi TV+ Region", FastM3uSourceRepository.REGIONS, settings.xiaomiRegion)
                    Page.SOURCE_TCL -> Triple("TCL Channel Region", FastM3uSourceRepository.REGIONS, settings.tclRegion)
                    Page.SOURCE_CNC_CLOWN -> Triple("ClownIPTV Region / Genre", ClownIptvNormalizer.AVAILABLE_GENRES, settings.clownIptvGenre)
                    else -> Triple("Public IPTV Region", PublicIptvRepository.REGIONS, settings.publicIptvRegion)
                }
                headerTitle.text = title
                subtitleView.text = "Select a country lineup or All Regions"
                regions.map { (code, name) ->
                    val selected = code.equals(activeCode, ignoreCase = true)
                    SimplePillItem("pick_region:$code", name, if (selected) "Active" else code.uppercase(), "Load $name channels.")
                }
            }
            Page.SOURCE_PLAYLISTS -> {
                headerTitle.text = "Custom Playlists"
                subtitleView.text = "Manage M3U and M3U8 IPTV links"
                val list = settings.customPlaylists
                buildList {
                    add(
                        SimplePillItem(
                            "pl_add",
                            "Add Playlist URL",
                            "${list.size}/${CustomPlaylistRepository.MAX_PLAYLISTS}",
                            "Add any HTTP/HTTPS M3U or M3U8 IPTV playlist link. Up to ${CustomPlaylistRepository.MAX_PLAYLISTS} playlists are supported."
                        )
                    )
                    for (pl in list) {
                        add(
                            SimplePillItem(
                                id = "pl_item:${pl.id}",
                                title = pl.name,
                                value = if (pl.enabled) "On" else "Off",
                                detailHint = "${pl.url}\n\nOK: Toggle visibility\nLong-press OK: Edit or remove",
                                checked = pl.enabled
                            )
                        )
                    }
                    if (list.isNotEmpty()) {
                        add(
                            SimplePillItem(
                                "pl_refresh",
                                "Reload All Playlists",
                                "",
                                "Download updated entries for all enabled playlists."
                            )
                        )
                    }
                }
            }
            Page.DISPLAY -> {
                headerTitle.text = "Display & Interface"
                subtitleView.text = "Personalize guide navigation and appearance"
                val hiddenCount = settings.excludedLanguages.size
                val timeoutLabel = if (settings.bannerTimeoutSeconds == 0) "Never" else "${settings.bannerTimeoutSeconds}s"
                val accentName = AccentStyler.PRESETS.firstOrNull {
                    it.hex.equals(settings.accentColorHex, ignoreCase = true)
                }?.name ?: "Ocean Blue"
                listOf(
                    SimplePillItem(
                        "open_hidden_langs",
                        "Channel Languages",
                        if (hiddenCount == 0) "All shown" else "$hiddenCount hidden",
                        "Select which channel languages appear in TV Guide and categories."
                    ),
                    SimplePillItem(
                        "open_categories",
                        "Categories & Order",
                        if (settings.hiddenCategories.isEmpty()) "All visible" else "${settings.hiddenCategories.size} moved to Others",
                        "Reorder categories or hide them. Channels from hidden categories are moved automatically into Others."
                    ),
                    SimplePillItem(
                        "skip_lang_selection",
                        "Skip Language Prompt",
                        if (settings.noLanguageFilterMode) "On" else "Off",
                        "Open the channel timeline directly when selecting a category without asking for a language first."
                    ),
                    SimplePillItem(
                        "toggle_only_jiotv_mode",
                        "Only JioTV Channels",
                        if (settings.onlyJioTvMode) "On" else "Off",
                        "Hides every channel outside the JioTV+ catalog even if other sources are enabled. Enabled sources still map their streams onto matching JioTV+ channels."
                    ),
                    SimplePillItem(
                        "refresh_jiotvplus_catalog",
                        "Refresh JioTV+ Lineup",
                        "",
                        "Uses exact JioTV+ channel numbers & categories from the local catalog. Tap to refresh from the public metadata API (auto-refreshes every 14 days)."
                    ),
                    SimplePillItem(
                        "open_subtitles",
                        "Subtitles & Captions",
                        if (settings.captionsEnabledByDefault) settings.subtitleSize.label else "Off",
                        "Customize subtitle font size, text color, background opacity, and edge outline or shadow."
                    ),
                    SimplePillItem(
                        "open_banner_buttons",
                        "Banner Buttons & Order",
                        "${settings.visibleBannerButtons.size} optional shown",
                        "Show, hide, and reorder action buttons inside the bottom channel banner. TV Guide is always shown; LIVE appears only during catch-up replay."
                    ),
                    SimplePillItem(
                        "banner_timeout",
                        "Banner Auto-Hide",
                        timeoutLabel,
                        "Duration before the bottom channel banner dismisses automatically (3s, 5s, 8s, 10s, 15s, or Never)."
                    ),
                    SimplePillItem(
                        "open_accent",
                        "Accent Theme",
                        accentName,
                        "Highlight color applied across the channel banner, EPG timeline, TV Guide, NumPad, and Settings."
                    )
                )
            }
            Page.SUBTITLES -> {
                headerTitle.text = "Subtitles & Captions"
                subtitleView.text = "Broadcast caption appearance and defaults"
                listOf(
                    SimplePillItem(
                        "sub_enabled",
                        "Show Captions by Default",
                        if (settings.captionsEnabledByDefault) "On" else "Off",
                        "Automatically enable closed captions when a stream provides subtitle tracks."
                    ),
                    SimplePillItem(
                        "sub_size",
                        "Text Size",
                        settings.subtitleSize.label,
                        "Cycle caption text size: Small, Normal, Large, or Extra Large."
                    ),
                    SimplePillItem(
                        "sub_color",
                        "Text Color",
                        settings.subtitleColor.label,
                        "Choose caption text color: White, Yellow, Cyan, or Green."
                    ),
                    SimplePillItem(
                        "sub_bg",
                        "Background Style",
                        settings.subtitleBgStyle.label,
                        "Set caption pill backdrop: Semi-Transparent, Solid Black, or Transparent."
                    ),
                    SimplePillItem(
                        "sub_edge",
                        "Text Edge Style",
                        settings.subtitleEdgeStyle.label,
                        "Choose Drop Shadow, crisp black Outline, or None for readability over bright video."
                    )
                )
            }
            Page.BANNER_BUTTONS -> {
                headerTitle.text = "Banner Buttons & Order"
                subtitleView.text = "OK toggles visibility · Long-press OK reorders"
                val shown = settings.visibleBannerButtons
                val order = settings.bannerButtonOrder
                order.map { key ->
                    val label = SettingsStore.BANNER_BUTTON_LABELS[key] ?: key
                    val isMoving = movingButtonKey == key
                    val isFixedGuide = key == "guide"
                    SimplePillItem(
                        id = "banner_btn:$key",
                        title = label,
                        value = when {
                            isMoving -> "↕ MOVING"
                            isFixedGuide -> "Always shown"
                            else -> ""
                        },
                        detailHint = when {
                            isMoving -> "Moving $label — Press ▲ / ▼ to reposition, then OK to save."
                            isFixedGuide -> "TV Guide is always visible.\nLong-press OK to change its position."
                            else -> "OK: Show / Hide $label\nLong-press OK: Reorder (▲ / ▼, then OK to confirm)."
                        },
                        checked = if (isFixedGuide) null else (key in shown)
                    )
                }
            }
            Page.PLAYBACK -> {
                headerTitle.text = "Playback & Streaming"
                subtitleView.text = "Control video quality, audio, and buffering"
                val qLabel = if (settings.defaultQualityHeight == 0) "Auto" else "${settings.defaultQualityHeight}p (Locked)"
                val audioLabel = settings.preferredAudioLang.ifBlank { "Follow Category" }
                listOf(
                    SimplePillItem(
                        "default_quality",
                        "Video Quality",
                        qLabel,
                        "Auto adapts dynamically to your connection speed. Choosing a fixed resolution (e.g. 1080p) locks that track instead of dropping resolution on slow data."
                    ),
                    SimplePillItem(
                        "stream_pref",
                        "Stream Format Priority",
                        settings.streamPreference.label,
                        "Choose whether DASH or HLS is attempted first when multiple stream formats exist."
                    ),
                    SimplePillItem(
                        "aspect_mode",
                        "Aspect Ratio",
                        settings.aspectMode.label,
                        "Scale video to Fit Screen, Fill / Crop, 16:9, or 4:3."
                    ),
                    SimplePillItem(
                        "open_preferred_audio",
                        "Preferred Audio Language",
                        audioLabel,
                        "Default audio track for multi-language broadcasts. Individual channel selections are also remembered."
                    ),
                    SimplePillItem(
                        "resume_mode",
                        "Resume After Pause",
                        if (settings.resumeFromLive) "Live Edge" else "Paused Point",
                        "Choose whether resuming after pressing OK jumps straight to the live edge or continues from where playback paused."
                    ),
                    SimplePillItem(
                        "live_edge_offset",
                        "Live Edge Offset",
                        settings.liveEdgeOffset.label,
                        "Play slightly behind the live edge (when the stream's playlist window retains recent segments) so slow networks stay buffered without stuttering."
                    ),
                    SimplePillItem(
                        "buffer_preset",
                        "Buffer Profile",
                        settings.bufferPreset.label,
                        "Larger buffers reduce rebuffering on slow connections at the cost of slightly slower channel switches."
                    ),
                    SimplePillItem(
                        "video_surface_mode",
                        "Video Surface",
                        if (settings.useTextureView) "TextureView" else "SurfaceView",
                        "SurfaceView uses the hardware overlay plane for the smoothest 4K playback, though adb screenshots/screenrecord show black video on some TVs (even with FLAG_SECURE off). Switch to TextureView to allow screen capture."
                    )
                )
            }
            Page.HIDDEN_LANGUAGES -> {
                headerTitle.text = "Channel Languages"
                subtitleView.text = "Select languages to display"
                val allLangs = allLanguagesList()
                val hidden = settings.excludedLanguages
                allLangs.map { lang ->
                    SimplePillItem(
                        id = "hide_lang:$lang",
                        title = lang,
                        value = "",
                        detailHint = "Checked languages appear in TV Guide and categories. Press OK to toggle $lang.",
                        checked = lang !in hidden
                    )
                }
            }
            Page.CATEGORIES -> {
                headerTitle.text = "Categories & Order"
                subtitleView.text = "Hidden categories move automatically into Others"
                val cats = orderedCategoriesList()
                val hidden = settings.hiddenCategories
                val list = cats.map { cat ->
                    val visible = cat !in hidden
                    val isMoving = movingCategory == cat
                    SimplePillItem(
                        id = "edit_cat:$cat",
                        title = cat,
                        value = if (isMoving) "↕ MOVING" else "",
                        detailHint = if (isMoving) {
                            "Moving $cat — Press ▲ / ▼ to reorder, then OK to save."
                        } else {
                            "OK: ${if (visible) "Move $cat to Others" else "Restore $cat"}\nLong-press OK: Reorder (▲ / ▼, then OK to confirm)."
                        },
                        checked = visible
                    )
                }
                list + SimplePillItem(
                    "reset_cats",
                    "Reset Categories",
                    "",
                    "Restore default category order and unhide all categories."
                )
            }
            Page.PREFERRED_AUDIO -> {
                headerTitle.text = "Preferred Audio Language"
                subtitleView.text = "Default track for multi-audio channels"
                val current = settings.preferredAudioLang
                val choices = listOf("" to "Follow Category Language") + allLanguagesList().map { it to it }
                choices.map { (code, label) ->
                    SimplePillItem(
                        "pref_audio:$code",
                        label,
                        if (current == code) "Active" else "",
                        "Automatically prefer '$label' audio when available."
                    )
                }
            }
            Page.ACCENT_COLOR -> {
                headerTitle.text = "Accent Theme"
                subtitleView.text = "Applied across all overlays and highlights"
                AccentStyler.PRESETS.map { preset ->
                    val selected = settings.accentColorHex.equals(preset.hex, ignoreCase = true)
                    SimplePillItem(
                        "accent:${preset.hex}",
                        preset.name,
                        if (selected) "Active" else preset.hex,
                        "Apply ${preset.name} across TV Guide, Channel Banner, EPG Timeline, NumPad, and Settings."
                    )
                }
            }
            Page.CREDITS -> {
                headerTitle.text = "Credits & Thanks"
                subtitleView.text = "Live TV — Built with gratitude to the community"
                listOf(
                    SimplePillItem(
                        "credit_jio",
                        "JioTV & JioTV+",
                        "UI & Streams",
                        "Thank you to JioTV and JioTV+ for the clean television guide UI inspiration, official live streams, programme metadata, and catch-up playback."
                    ),
                    SimplePillItem(
                        "credit_fenyx",
                        "F-e-n-y-x / JioTV-AndroidTV-",
                        "Open Source",
                        "Grateful to F-e-n-y-x for open-source Android TV JioTV integration references including OTP login flow, token handling, and Zee repository support."
                    ),
                    SimplePillItem(
                        "credit_livtvee",
                        "habitual69 / livTvee",
                        "Open Source",
                        "Thank you to habitual69/livTvee for the Samsung TV+ catalog integration reference."
                    ),
                    SimplePillItem(
                        "credit_samsung",
                        "Samsung TV+ & i.mjh.nz",
                        "Channels & EPG",
                        "Thank you to Samsung TV+ and Matt Huisman (i.mjh.nz) for providing free ad-supported live channels and XMLTV programme guides."
                    ),
                    SimplePillItem(
                        "credit_xiaomi_tcl",
                        "Xiaomi TV+ & TCL Channel",
                        "Channels",
                        "Thank you to Xiaomi TV+, TCL Channel, and apsattv.com for making free ad-supported FAST television lineups accessible."
                    ),
                    SimplePillItem(
                        "credit_iptvorg",
                        "iptv-org",
                        "Public IPTV",
                        "Thank you to the iptv-org community for maintaining open public free-to-air channel playlists worldwide."
                    ),
                    SimplePillItem(
                        "credit_epg",
                        "mitthu786/tvepg & tsneh-tvepg",
                        "EPG Guides",
                        "Thank you to mitthu786/tvepg, avkb.short.gy, and tsneh-tvepg for community-maintained Indian XMLTV electronic programme guides."
                    ),
                    SimplePillItem(
                        "open_donate",
                        "Support Upstream · CNCVerse",
                        "Donate",
                        "Thank you to CNCVerse for community addon streams and infrastructure. Press OK to view upstream donation options."
                    )
                )
            }
        }

        val itemsUnchangedOrder = currentPage == page
        val previousFocusedPos = if (!resetFocus && focusItemId == null) {
            recycler.focusedChild?.let { recycler.getChildAdapterPosition(it) } ?: -1
        } else -1

        adapter.submitList(items)
        val activeMovingCat = movingCategory
        val activeMovingBtn = movingButtonKey
        val activeMovingSrc = movingSourceKey
        val movingPos = when {
            activeMovingCat != null && page == Page.CATEGORIES -> items.indexOfFirst { it.id == "edit_cat:$activeMovingCat" }
            activeMovingBtn != null && page == Page.BANNER_BUTTONS -> items.indexOfFirst { it.id == "banner_btn:$activeMovingBtn" }
            activeMovingSrc != null && page == Page.SOURCE_ORDER -> items.indexOfFirst { it.id == "src_order:$activeMovingSrc" }
            else -> -1
        }

        if (movingPos >= 0) {
            detailTitle.text = items[movingPos].title
            detailHint.text = items[movingPos].detailHint
        } else if (items.isNotEmpty()) {
            val focusedIdx = recycler.focusedChild?.let { recycler.getChildAdapterPosition(it) } ?: -1
            val hintIdx = if (!resetFocus && focusedIdx in items.indices) focusedIdx else 0
            detailTitle.text = items[hintIdx].title
            detailHint.text = items[hintIdx].detailHint
        }

        if (resetFocus) {
            recycler.scrollToPosition(0)
            recycler.post {
                recycler.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
            }
        } else if (focusItemId != null || movingPos >= 0 || (itemsUnchangedOrder && recycler.focusedChild == null)) {
            val targetPos = when {
                movingPos >= 0 -> movingPos
                focusItemId != null -> items.indexOfFirst { it.id == focusItemId }
                previousFocusedPos in items.indices -> previousFocusedPos
                else -> -1
            }
            if (targetPos >= 0) {
                recycler.post {
                    val vh = recycler.findViewHolderForAdapterPosition(targetPos)
                    if (vh != null) {
                        if (!vh.itemView.hasFocus()) vh.itemView.requestFocus()
                    } else {
                        (recycler.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(targetPos, 80)
                        recycler.post {
                            recycler.findViewHolderForAdapterPosition(targetPos)?.itemView?.requestFocus()
                        }
                    }
                }
            }
        }
    }

    private fun handleItemClick(item: SimplePillItem) {
        when {
            item.id == "group_sources" -> navigateTo(Page.SOURCES)
            item.id == "open_src_jio" -> navigateTo(Page.SOURCE_JIOTV)
            item.id == "open_src_cnc" -> navigateTo(Page.SOURCE_CNCVERSE)
            item.id == "open_src_zee" -> navigateTo(Page.SOURCE_ZEEREPO)
            item.id == "open_src_samsung" -> navigateTo(Page.SOURCE_SAMSUNG)
            item.id == "open_src_xiaomi" -> navigateTo(Page.SOURCE_XIAOMI)
            item.id == "open_src_tcl" -> navigateTo(Page.SOURCE_TCL)
            item.id == "open_src_iptvorg" -> navigateTo(Page.SOURCE_IPTV_ORG)
            item.id == "open_src_pengu" -> navigateTo(Page.SOURCE_PENGU)
            item.id == "open_src_playlists" -> navigateTo(Page.SOURCE_PLAYLISTS)
            item.id == "open_backup" -> navigateTo(Page.BACKUP)
            item.id == "backup_export" -> onExportBackup()
            item.id == "backup_import" -> onImportBackup()
            item.id == "backup_import_paste" -> showImportJsonPasteDialog()
            item.id == "toggle_src_pengu" -> {
                if (!settings.penguEnabled && settings.penguManifestUrl.isBlank()) {
                    showPenguUrlEditorDialog()
                } else {
                    settings.penguEnabled = !settings.penguEnabled
                    renderPage(Page.SOURCE_PENGU, resetFocus = false)
                    onSourcesChanged()
                    if (settings.penguEnabled) onRefreshSource("pengu")
                }
            }
            item.id == "pengu_edit_url" -> showPenguUrlEditorDialog()
            item.id == "toggle_pengu_24x7" -> {
                settings.penguInclude24x7 = !settings.penguInclude24x7
                renderPage(Page.SOURCE_PENGU, resetFocus = false)
                onSourcesChanged()
            }
            item.id == "toggle_pengu_hide_unavailable" -> {
                settings.penguHideUnavailable = !settings.penguHideUnavailable
                onPenguHideUnavailableChanged()
                renderPage(Page.SOURCE_PENGU, resetFocus = false)
            }
            item.id == "open_cnc_jiotv" -> navigateTo(Page.SOURCE_CNC_JIOTV)
            item.id == "open_cnc_clown" -> navigateTo(Page.SOURCE_CNC_CLOWN)
            item.id == "toggle_cnc_jio" -> {
                settings.cncJioEnabled = !settings.cncJioEnabled
                if (settings.cncJioEnabled) settings.cncVerseEnabled = true
                onSourcesChanged()
                renderPage(Page.SOURCE_CNC_JIOTV, resetFocus = false)
            }
            item.id == "toggle_cnc_clown" -> {
                settings.clownIptvEnabled = !settings.clownIptvEnabled
                if (settings.clownIptvEnabled) settings.cncVerseEnabled = true
                onSourcesChanged()
                renderPage(Page.SOURCE_CNC_CLOWN, resetFocus = false)
            }
            item.id == "toggle_clown_hide_unavailable" -> {
                settings.clownIptvHideUnavailable = !settings.clownIptvHideUnavailable
                onClownHideUnavailableChanged()
                renderPage(Page.SOURCE_CNC_CLOWN, resetFocus = false)
            }
            item.id == "clown_genre_pick" -> {
                regionPickerTarget = Page.SOURCE_CNC_CLOWN
                navigateTo(Page.REGION_PICKER)
            }
            item.id == "refresh_cnc_jio" -> {
                settings.cncVerseEnabled = true
                settings.cncJioEnabled = true
                onRefreshSource("cnc")
                renderPage(Page.SOURCE_CNC_JIOTV, resetFocus = false)
            }
            item.id == "refresh_cnc_clown" -> {
                settings.cncVerseEnabled = true
                settings.clownIptvEnabled = true
                onRefreshSource("cnc")
                renderPage(Page.SOURCE_CNC_CLOWN, resetFocus = false)
            }
            item.id == "pengu_refresh" -> {
                if (settings.penguManifestUrl.isBlank()) {
                    showPenguUrlEditorDialog()
                } else {
                    onRefreshSource("pengu")
                }
            }
            item.id == "open_source_order" -> navigateTo(Page.SOURCE_ORDER)
            item.id.startsWith("src_order:") -> {
                val key = item.id.removePrefix("src_order:")
                val now = SystemClock.uptimeMillis()
                val activeMoving = movingSourceKey
                if (activeMoving != null) {
                    if (activeMoving == key && (swallowKeyUpAfterLongPress || (now - movingEnteredAtMs) < 450L)) {
                        swallowKeyUpAfterLongPress = false
                        return
                    }
                    swallowKeyUpAfterLongPress = false
                    if (activeMoving != key) {
                        val list = settings.sourceOrder.toMutableList()
                        val fromIdx = list.indexOf(activeMoving)
                        val toIdx = list.indexOf(key)
                        if (fromIdx >= 0 && toIdx >= 0) {
                            list.removeAt(fromIdx)
                            list.add(toIdx, activeMoving)
                            settings.sourceOrder = list
                            onSourceOrderChanged()
                        }
                    }
                    movingSourceKey = null
                    movingConfirmedAtMs = now
                    renderPage(Page.SOURCE_ORDER, resetFocus = false, focusItemId = "src_order:$activeMoving")
                } else {
                    if ((now - movingConfirmedAtMs) < 350L) return
                    movingSourceKey = key
                    movingEnteredAtMs = now
                    renderPage(Page.SOURCE_ORDER, resetFocus = false, focusItemId = item.id)
                }
            }
            item.id == "reset_source_order" -> {
                movingSourceKey = null
                settings.sourceOrder = SettingsStore.DEFAULT_SOURCE_ORDER
                onSourceOrderChanged()
                renderPage(Page.SOURCE_ORDER, resetFocus = true)
            }
            item.id == "samsung_region_pick" -> {
                regionPickerTarget = Page.SOURCE_SAMSUNG
                navigateTo(Page.REGION_PICKER)
            }
            item.id == "xiaomi_region_pick" -> {
                regionPickerTarget = Page.SOURCE_XIAOMI
                navigateTo(Page.REGION_PICKER)
            }
            item.id == "tcl_region_pick" -> {
                regionPickerTarget = Page.SOURCE_TCL
                navigateTo(Page.REGION_PICKER)
            }
            item.id == "iptvorg_region_pick" -> {
                regionPickerTarget = Page.SOURCE_IPTV_ORG
                navigateTo(Page.REGION_PICKER)
            }
            item.id.startsWith("pick_region:") -> {
                val code = item.id.removePrefix("pick_region:")
                when (regionPickerTarget) {
                    Page.SOURCE_SAMSUNG -> settings.samsungRegion = code
                    Page.SOURCE_XIAOMI -> settings.xiaomiRegion = code
                    Page.SOURCE_TCL -> settings.tclRegion = code
                    Page.SOURCE_IPTV_ORG -> settings.publicIptvRegion = code
                    Page.SOURCE_CNC_CLOWN -> settings.clownIptvGenre = code
                    else -> Unit
                }
                if (regionPickerTarget == Page.SOURCE_CNC_CLOWN) {
                    onRefreshSource("cnc")
                } else {
                    onSourcesChanged()
                }
                navigateTo(regionPickerTarget)
            }
            item.id == "toggle_src_iptvorg" -> {
                settings.publicIptvEnabled = !settings.publicIptvEnabled
                onSourcesChanged()
                renderPage(Page.SOURCE_IPTV_ORG, resetFocus = false)
            }
            item.id == "iptvorg_refresh" -> {
                settings.publicIptvEnabled = true
                onRefreshSource("iptvorg")
                renderPage(Page.SOURCE_IPTV_ORG, resetFocus = false)
            }
            item.id == "toggle_src_jio" -> {
                settings.jioTvEnabled = !settings.jioTvEnabled
                onSourcesChanged()
                renderPage(Page.SOURCE_JIOTV, resetFocus = false)
            }
            item.id == "toggle_src_samsung" -> {
                settings.samsungTvEnabled = !settings.samsungTvEnabled
                onSourcesChanged()
                renderPage(Page.SOURCE_SAMSUNG, resetFocus = false)
            }
            item.id == "samsung_region" -> {
                val regions = SamsungTvPlusRepository.POPULAR_REGIONS
                val curIdx = regions.indexOfFirst { it.first.equals(settings.samsungRegion, true) }
                settings.samsungRegion = regions[(curIdx + 1) % regions.size].first
                onSourcesChanged()
                renderPage(Page.SOURCE_SAMSUNG, resetFocus = false)
            }
            item.id == "samsung_refresh" -> {
                settings.samsungTvEnabled = true
                onRefreshSource("samsung")
                renderPage(Page.SOURCE_SAMSUNG, resetFocus = false)
            }
            item.id == "toggle_src_xiaomi" -> {
                settings.xiaomiTvEnabled = !settings.xiaomiTvEnabled
                onSourcesChanged()
                renderPage(Page.SOURCE_XIAOMI, resetFocus = false)
            }
            item.id == "xiaomi_refresh" -> {
                settings.xiaomiTvEnabled = true
                onRefreshSource("xiaomi")
                renderPage(Page.SOURCE_XIAOMI, resetFocus = false)
            }
            item.id == "toggle_src_tcl" -> {
                settings.tclTvEnabled = !settings.tclTvEnabled
                onSourcesChanged()
                renderPage(Page.SOURCE_TCL, resetFocus = false)
            }
            item.id == "tcl_refresh" -> {
                settings.tclTvEnabled = true
                onRefreshSource("tcl")
                renderPage(Page.SOURCE_TCL, resetFocus = false)
            }
            item.id == "toggle_only_jiotv_mode" -> {
                settings.onlyJioTvMode = !settings.onlyJioTvMode
                onSourcesChanged()
                renderPage(currentPage, resetFocus = false, focusItemId = item.id)
            }
            item.id == "refresh_jiotvplus_catalog" -> {
                onRefreshSource("jiotvplus")
                renderPage(currentPage, resetFocus = false, focusItemId = item.id)
            }
            item.id == "toggle_hide_not_in_plan" -> {
                val next = !settings.hideNotInPlan
                settings.hideNotInPlan = next
                if (!next) settings.clearNotInPlanChannels()
                onSourcesChanged()
                renderPage(Page.SOURCE_JIOTV, resetFocus = false)
            }
            item.id == "pl_add" -> showPlaylistEditorDialog(null)
            item.id == "pl_refresh" -> onPlaylistsChanged(true)
            item.id.startsWith("pl_item:") -> {
                val id = item.id.removePrefix("pl_item:")
                settings.customPlaylists = settings.customPlaylists.map {
                    if (it.id == id) it.copy(enabled = !it.enabled) else it
                }
                onPlaylistsChanged(false)
                renderPage(Page.SOURCE_PLAYLISTS, resetFocus = false, focusItemId = item.id)
            }
            item.id == "toggle_src_cnc" -> {
                settings.cncVerseEnabled = !settings.cncVerseEnabled
                onSourcesChanged()
                renderPage(Page.SOURCE_CNCVERSE, resetFocus = false)
            }
            item.id == "toggle_cnc_hide_unavailable" -> {
                settings.cncHideUnavailable = !settings.cncHideUnavailable
                onCncHideUnavailableChanged()
                renderPage(currentPage, resetFocus = false)
            }
            item.id == "toggle_src_zee" -> {
                settings.zeeRepoEnabled = !settings.zeeRepoEnabled
                onSourcesChanged()
                renderPage(Page.SOURCE_ZEEREPO, resetFocus = false)
            }
            item.id == "refresh_zee" -> onRefreshZeeRepo()
            item.id == "jio_sign_in" -> {
                hide()
                onRequestJioLogin()
            }
            item.id == "jio_clear_not_in_plan" -> {
                settings.clearNotInPlanChannels()
                onJioAccountChanged()
                renderPage(Page.SOURCE_JIOTV, resetFocus = false)
            }
            item.id == "jio_sign_out" -> {
                settings.clearJioAuth()
                onJioAccountChanged()
                renderPage(Page.SOURCE_JIOTV, resetFocus = true)
            }
            item.id == "group_display" -> navigateTo(Page.DISPLAY)
            item.id == "group_playback" -> navigateTo(Page.PLAYBACK)
            item.id == "open_credits" -> navigateTo(Page.CREDITS)
            item.id == "open_donate" -> {
                hide()
                onOpenDonate()
            }
            item.id == "manifest_urls" -> showManifestEditorDialog()
            item.id == "refresh_interval" -> {
                val values = RefreshInterval.entries
                settings.refreshInterval = values[(values.indexOf(settings.refreshInterval) + 1) % values.size]
                renderPage(Page.SOURCE_CNCVERSE, resetFocus = false)
            }
            item.id == "refresh_now" -> onRequestRefresh()
            item.id == "clear_cache" -> {
                onClearCache()
                renderPage(currentPage, resetFocus = false)
            }
            item.id == "open_subtitles" -> navigateTo(Page.SUBTITLES)
            item.id == "sub_enabled" -> {
                settings.captionsEnabledByDefault = !settings.captionsEnabledByDefault
                onSubtitleStyleChanged()
                renderPage(Page.SUBTITLES, resetFocus = false)
            }
            item.id == "sub_size" -> {
                val vals = SubtitleSize.entries
                settings.subtitleSize = vals[(vals.indexOf(settings.subtitleSize) + 1) % vals.size]
                onSubtitleStyleChanged()
                renderPage(Page.SUBTITLES, resetFocus = false)
            }
            item.id == "sub_color" -> {
                val vals = SubtitleColor.entries
                settings.subtitleColor = vals[(vals.indexOf(settings.subtitleColor) + 1) % vals.size]
                onSubtitleStyleChanged()
                renderPage(Page.SUBTITLES, resetFocus = false)
            }
            item.id == "sub_bg" -> {
                val vals = SubtitleBgStyle.entries
                settings.subtitleBgStyle = vals[(vals.indexOf(settings.subtitleBgStyle) + 1) % vals.size]
                onSubtitleStyleChanged()
                renderPage(Page.SUBTITLES, resetFocus = false)
            }
            item.id == "sub_edge" -> {
                val vals = SubtitleEdgeStyle.entries
                settings.subtitleEdgeStyle = vals[(vals.indexOf(settings.subtitleEdgeStyle) + 1) % vals.size]
                onSubtitleStyleChanged()
                renderPage(Page.SUBTITLES, resetFocus = false)
            }
            item.id == "live_edge_offset" -> {
                val vals = LiveEdgeOffset.entries
                settings.liveEdgeOffset = vals[(vals.indexOf(settings.liveEdgeOffset) + 1) % vals.size]
                renderPage(Page.PLAYBACK, resetFocus = false)
                onPlaybackSettingsChanged()
            }
            item.id == "open_banner_buttons" -> navigateTo(Page.BANNER_BUTTONS)
            item.id.startsWith("banner_btn:") -> {
                val key = item.id.removePrefix("banner_btn:")
                val now = SystemClock.uptimeMillis()
                val activeMoving = movingButtonKey
                if (activeMoving != null) {
                    if (activeMoving == key && (swallowKeyUpAfterLongPress || (now - movingEnteredAtMs) < 450L)) {
                        swallowKeyUpAfterLongPress = false
                        return
                    }
                    swallowKeyUpAfterLongPress = false
                    if (activeMoving != key) {
                        val list = settings.bannerButtonOrder.toMutableList()
                        val fromIdx = list.indexOf(activeMoving)
                        val toIdx = list.indexOf(key)
                        if (fromIdx >= 0 && toIdx >= 0) {
                            list.removeAt(fromIdx)
                            list.add(toIdx, activeMoving)
                            settings.bannerButtonOrder = list
                            onBannerButtonsChanged()
                        }
                    }
                    movingButtonKey = null
                    movingConfirmedAtMs = now
                    renderPage(Page.BANNER_BUTTONS, resetFocus = false, focusItemId = "banner_btn:$activeMoving")
                } else {
                    if ((now - movingConfirmedAtMs) < 350L || key == "guide") return
                    val next = settings.visibleBannerButtons.toMutableSet()
                    if (key in next) next.remove(key) else next.add(key)
                    settings.visibleBannerButtons = next
                    onBannerButtonsChanged()
                    renderPage(Page.BANNER_BUTTONS, resetFocus = false, focusItemId = item.id)
                }
            }
            item.id == "resume_mode" -> {
                settings.resumeFromLive = !settings.resumeFromLive
                renderPage(Page.PLAYBACK, resetFocus = false)
            }
            item.id == "stream_pref" -> {
                val values = StreamPreference.entries
                settings.streamPreference = values[(values.indexOf(settings.streamPreference) + 1) % values.size]
                renderPage(Page.PLAYBACK, resetFocus = false)
                onPlaybackSettingsChanged()
            }
            item.id == "open_hidden_langs" -> navigateTo(Page.HIDDEN_LANGUAGES)
            item.id == "open_categories" -> navigateTo(Page.CATEGORIES)
            item.id == "skip_lang_selection" -> {
                settings.noLanguageFilterMode = !settings.noLanguageFilterMode
                renderPage(Page.DISPLAY, resetFocus = false)
                onFiltersChanged()
            }
            item.id == "banner_timeout" -> {
                val idx = TIMEOUT_STEPS.indexOf(settings.bannerTimeoutSeconds)
                settings.bannerTimeoutSeconds = TIMEOUT_STEPS[(idx + 1) % TIMEOUT_STEPS.size]
                renderPage(Page.DISPLAY, resetFocus = false)
            }
            item.id == "open_accent" -> navigateTo(Page.ACCENT_COLOR)
            item.id == "default_quality" -> {
                val idx = QUALITY_STEPS.indexOf(settings.defaultQualityHeight)
                settings.defaultQualityHeight = QUALITY_STEPS[(idx + 1) % QUALITY_STEPS.size]
                renderPage(Page.PLAYBACK, resetFocus = false)
                onPlaybackSettingsChanged()
            }
            item.id == "aspect_mode" -> {
                val values = AspectMode.entries
                settings.aspectMode = values[(values.indexOf(settings.aspectMode) + 1) % values.size]
                renderPage(Page.PLAYBACK, resetFocus = false)
                onPlaybackSettingsChanged()
            }
            item.id == "open_preferred_audio" -> navigateTo(Page.PREFERRED_AUDIO)
            item.id == "buffer_preset" -> {
                val values = BufferPreset.entries
                settings.bufferPreset = values[(values.indexOf(settings.bufferPreset) + 1) % values.size]
                renderPage(Page.PLAYBACK, resetFocus = false)
                onBufferSettingsChanged()
            }
            item.id == "video_surface_mode" -> {
                settings.useTextureView = !settings.useTextureView
                renderPage(Page.PLAYBACK, resetFocus = false)
                onPlaybackSettingsChanged()
            }
            item.id.startsWith("edit_cat:") -> {
                val cat = item.id.removePrefix("edit_cat:")
                val now = SystemClock.uptimeMillis()
                val activeMoving = movingCategory
                if (activeMoving != null) {
                    if (activeMoving == cat && (swallowKeyUpAfterLongPress || (now - movingEnteredAtMs) < 450L)) {
                        swallowKeyUpAfterLongPress = false
                        return
                    }
                    swallowKeyUpAfterLongPress = false
                    if (activeMoving != cat) {
                        val list = orderedCategoriesList().toMutableList()
                        val fromIdx = list.indexOf(activeMoving)
                        val toIdx = list.indexOf(cat)
                        if (fromIdx >= 0 && toIdx >= 0) {
                            list.removeAt(fromIdx)
                            list.add(toIdx, activeMoving)
                            settings.categoryOrder = list
                            onFiltersChanged()
                        }
                    }
                    movingCategory = null
                    movingConfirmedAtMs = now
                    renderPage(Page.CATEGORIES, resetFocus = false, focusItemId = "edit_cat:$activeMoving")
                } else {
                    if ((now - movingConfirmedAtMs) < 350L) return
                    val next = settings.hiddenCategories.toMutableSet()
                    if (cat in next) next.remove(cat) else next.add(cat)
                    settings.hiddenCategories = next
                    onFiltersChanged()
                    renderPage(Page.CATEGORIES, resetFocus = false, focusItemId = item.id)
                }
            }
            item.id == "reset_cats" -> {
                movingCategory = null
                settings.categoryOrder = emptyList()
                settings.hiddenCategories = emptySet()
                onFiltersChanged()
                renderPage(Page.CATEGORIES, resetFocus = false)
            }
            item.id.startsWith("hide_lang:") -> {
                val lang = item.id.removePrefix("hide_lang:")
                val next = settings.excludedLanguages.toMutableSet()
                if (lang in next) next.remove(lang) else next.add(lang)
                settings.excludedLanguages = next
                renderPage(Page.HIDDEN_LANGUAGES, resetFocus = false)
                onFiltersChanged()
            }
            item.id.startsWith("pref_audio:") -> {
                settings.preferredAudioLang = item.id.removePrefix("pref_audio:")
                renderPage(Page.PREFERRED_AUDIO, resetFocus = false)
                onPlaybackSettingsChanged()
            }
            item.id.startsWith("accent:") -> {
                val hex = item.id.removePrefix("accent:")
                settings.accentColorHex = hex
                val color = AccentStyler.parseColor(hex)
                applyAccent(color)
                onAccentChanged(color)
                renderPage(Page.ACCENT_COLOR, resetFocus = false)
            }
        }
    }

    private fun handleItemLongClick(item: SimplePillItem): Boolean {
        if (currentPage == Page.CATEGORIES && item.id.startsWith("edit_cat:")) {
            val cat = item.id.removePrefix("edit_cat:")
            movingCategory = cat
            movingEnteredAtMs = SystemClock.uptimeMillis()
            swallowKeyUpAfterLongPress = true
            swallowKeyUpAfterConfirm = false
            renderPage(Page.CATEGORIES, resetFocus = false, focusItemId = "edit_cat:$cat")
            return true
        }
        if (currentPage == Page.BANNER_BUTTONS && item.id.startsWith("banner_btn:")) {
            val key = item.id.removePrefix("banner_btn:")
            movingButtonKey = key
            movingEnteredAtMs = SystemClock.uptimeMillis()
            swallowKeyUpAfterLongPress = true
            swallowKeyUpAfterConfirm = false
            renderPage(Page.BANNER_BUTTONS, resetFocus = false, focusItemId = "banner_btn:$key")
            return true
        }
        if (currentPage == Page.SOURCE_ORDER && item.id.startsWith("src_order:")) {
            val key = item.id.removePrefix("src_order:")
            movingSourceKey = key
            movingEnteredAtMs = SystemClock.uptimeMillis()
            swallowKeyUpAfterLongPress = true
            swallowKeyUpAfterConfirm = false
            renderPage(Page.SOURCE_ORDER, resetFocus = false, focusItemId = "src_order:$key")
            return true
        }
        if (currentPage == Page.SOURCE_PLAYLISTS && item.id.startsWith("pl_item:")) {
            val id = item.id.removePrefix("pl_item:")
            val pl = settings.customPlaylists.firstOrNull { it.id == id } ?: return false
            showPlaylistEditorDialog(pl)
            return true
        }
        return false
    }

    private fun handleItemKey(item: SimplePillItem, keyCode: Int, event: KeyEvent): Boolean {
        if (currentPage != Page.CATEGORIES && currentPage != Page.BANNER_BUTTONS && currentPage != Page.SOURCE_ORDER) return false

        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            if (event.action == KeyEvent.ACTION_UP) {
                if (swallowKeyUpAfterLongPress) {
                    swallowKeyUpAfterLongPress = false
                    return true
                }
                if (swallowKeyUpAfterConfirm) {
                    swallowKeyUpAfterConfirm = false
                    return true
                }
            }
        }

        val isMovingCat = currentPage == Page.CATEGORIES && movingCategory != null
        val isMovingBtn = currentPage == Page.BANNER_BUTTONS && movingButtonKey != null
        val isMovingSrc = currentPage == Page.SOURCE_ORDER && movingSourceKey != null
        if (!isMovingCat && !isMovingBtn && !isMovingSrc) return false
        if (event.action != KeyEvent.ACTION_DOWN) return false

        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                swallowKeyUpAfterLongPress = false
                when {
                    isMovingCat -> moveCategoryBy(movingCategory!!, -1)
                    isMovingBtn -> moveButtonBy(movingButtonKey!!, -1)
                    else -> moveSourceBy(movingSourceKey!!, -1)
                }
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                swallowKeyUpAfterLongPress = false
                when {
                    isMovingCat -> moveCategoryBy(movingCategory!!, +1)
                    isMovingBtn -> moveButtonBy(movingButtonKey!!, +1)
                    else -> moveSourceBy(movingSourceKey!!, +1)
                }
                true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (event.repeatCount > 0) return true
                val elapsed = SystemClock.uptimeMillis() - movingEnteredAtMs
                if (swallowKeyUpAfterLongPress || elapsed < 350L) return true
                swallowKeyUpAfterConfirm = true
                movingConfirmedAtMs = SystemClock.uptimeMillis()
                when {
                    isMovingCat -> {
                        val cat = movingCategory!!
                        movingCategory = null
                        renderPage(Page.CATEGORIES, resetFocus = false, focusItemId = "edit_cat:$cat")
                    }
                    isMovingBtn -> {
                        val btn = movingButtonKey!!
                        movingButtonKey = null
                        renderPage(Page.BANNER_BUTTONS, resetFocus = false, focusItemId = "banner_btn:$btn")
                    }
                    else -> {
                        val src = movingSourceKey!!
                        movingSourceKey = null
                        renderPage(Page.SOURCE_ORDER, resetFocus = false, focusItemId = "src_order:$src")
                    }
                }
                true
            }
            else -> false
        }
    }

    private fun moveSourceBy(key: String, delta: Int) {
        val list = settings.sourceOrder.toMutableList()
        val idx = list.indexOf(key)
        val target = idx + delta
        if (idx >= 0 && target in list.indices) {
            list[idx] = list[target]
            list[target] = key
            settings.sourceOrder = list
            onSourceOrderChanged()
            renderPage(Page.SOURCE_ORDER, resetFocus = false, focusItemId = "src_order:$key")
        }
    }

    private fun moveCategoryBy(cat: String, delta: Int) {
        val list = orderedCategoriesList().toMutableList()
        val idx = list.indexOf(cat)
        val target = idx + delta
        if (idx >= 0 && target in list.indices) {
            list[idx] = list[target]
            list[target] = cat
            settings.categoryOrder = list
            onFiltersChanged()
            renderPage(Page.CATEGORIES, resetFocus = false, focusItemId = "edit_cat:$cat")
        }
    }

    private fun moveButtonBy(key: String, delta: Int) {
        val list = settings.bannerButtonOrder.toMutableList()
        val idx = list.indexOf(key)
        val target = idx + delta
        if (idx >= 0 && target in list.indices) {
            list[idx] = list[target]
            list[target] = key
            settings.bannerButtonOrder = list
            onBannerButtonsChanged()
            renderPage(Page.BANNER_BUTTONS, resetFocus = false, focusItemId = "banner_btn:$key")
        }
    }

    private fun allLanguagesList(): List<String> =
        (STANDARD_LANGUAGES + host?.getAllDiscoveredLanguages().orEmpty()).distinct()

    private fun orderedCategoriesList(): List<String> {
        val discovered = host?.getAllDiscoveredCategories().orEmpty()
        val order = settings.categoryOrder
        if (order.isEmpty()) return discovered
        val remaining = LinkedHashSet(discovered)
        val result = ArrayList<String>(discovered.size)
        for (c in order) {
            if (remaining.remove(c)) result.add(c)
        }
        result.addAll(remaining)
        return result
    }

    private fun showPlaylistEditorDialog(existing: PlaylistConfig?) {
        val current = settings.customPlaylists
        if (existing == null && current.size >= CustomPlaylistRepository.MAX_PLAYLISTS) {
            AlertDialog.Builder(context)
                .setTitle("Playlist Limit Reached")
                .setMessage("Remove an existing playlist before adding another (max ${CustomPlaylistRepository.MAX_PLAYLISTS}).")
                .setPositiveButton("OK", null)
                .show()
            return
        }
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 8)
        }
        val nameInput = EditText(context).apply {
            hint = "Playlist Name"
            setText(existing?.name.orEmpty())
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
        }
        val urlInput = EditText(context).apply {
            hint = "https://example.com/playlist.m3u8"
            setText(existing?.url.orEmpty())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            minLines = 2
            maxLines = 4
        }
        container.addView(nameInput)
        container.addView(urlInput)

        val builder = AlertDialog.Builder(context)
            .setTitle(if (existing == null) "Add Playlist (M3U / M3U8)" else "Edit Playlist")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                val url = urlInput.text.toString().trim()
                if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return@setPositiveButton
                val name = nameInput.text.toString().trim().ifBlank { "Playlist ${current.size + 1}" }
                if (existing == null) {
                    val usedBlocks = current.map { it.block }.toSet()
                    val freeBlock = (0 until CustomPlaylistRepository.MAX_PLAYLISTS).firstOrNull { it !in usedBlocks } ?: 0
                    settings.customPlaylists = current + PlaylistConfig(
                        id = UUID.randomUUID().toString().take(8),
                        name = name,
                        url = url,
                        enabled = true,
                        block = freeBlock
                    )
                } else {
                    settings.customPlaylists = current.map {
                        if (it.id == existing.id) it.copy(name = name, url = url) else it
                    }
                }
                renderPage(Page.SOURCE_PLAYLISTS, resetFocus = false)
                onPlaylistsChanged(true)
            }
            .setNegativeButton("Cancel", null)
        if (existing != null) {
            builder.setNeutralButton("Delete") { _, _ ->
                settings.customPlaylists = current.filterNot { it.id == existing.id }
                renderPage(Page.SOURCE_PLAYLISTS, resetFocus = true)
                onPlaylistsChanged(false)
            }
        }
        builder.show()
    }

    private fun showManifestEditorDialog() {
        val input = EditText(context).apply {
            setText(settings.manifestUrls.joinToString("\n"))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            maxLines = 6
            setPadding(36, 24, 36, 24)
        }
        AlertDialog.Builder(context)
            .setTitle("Manifest URLs (one per line)")
            .setView(input)
            .setPositiveButton("Save & Sync") { _, _ ->
                val urls = input.text.toString().lines()
                    .map { SettingsStore.resolveManifestInput(it) }
                    .filter { it.isNotEmpty() }
                if (urls.isNotEmpty()) {
                    settings.manifestUrls = urls
                    settings.cncVerseEnabled = true
                    renderPage(Page.SOURCE_CNCVERSE, resetFocus = false)
                    onRequestRefresh()
                }
            }
            .setNeutralButton("Reset Default") { _, _ ->
                settings.resetManifestUrls()
                settings.cncVerseEnabled = true
                renderPage(Page.SOURCE_CNCVERSE, resetFocus = false)
                onRequestRefresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showPenguUrlEditorDialog() {
        val input = EditText(context).apply {
            setText(settings.penguManifestUrl)
            hint = "https://pengu.uk/.../manifest.json or auth_token"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 4
            setPadding(36, 24, 36, 24)
        }
        AlertDialog.Builder(context)
            .setTitle("PenguPlay URL or Auth Token")
            .setView(input)
            .setPositiveButton("Save & Sync") { _, _ ->
                val raw = input.text.toString().trim()
                val normalized = PenguPlayRepository.normalizeBaseUrl(raw)
                if (normalized.isNotEmpty()) {
                    settings.penguManifestUrl = raw
                    settings.penguEnabled = true
                    renderPage(Page.SOURCE_PENGU, resetFocus = false)
                    onRefreshSource("pengu")
                }
            }
            .setNeutralButton("Clear") { _, _ ->
                settings.penguManifestUrl = ""
                settings.penguEnabled = false
                renderPage(Page.SOURCE_PENGU, resetFocus = false)
                onSourcesChanged()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showImportJsonPasteDialog() {
        val input = EditText(context).apply {
            hint = "Paste exported LiveTV backup JSON here..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 5
            maxLines = 10
            setPadding(36, 24, 36, 24)
        }
        AlertDialog.Builder(context)
            .setTitle("Paste Backup JSON")
            .setView(input)
            .setPositiveButton("Import") { _, _ ->
                val res = settings.importBackupJson(input.text.toString())
                res.onSuccess { summary ->
                    AlertDialog.Builder(context)
                        .setTitle("Backup Imported")
                        .setMessage("Restored ${summary.settingsCount} settings, ${summary.favouritesCount} favourites, and ${summary.playlistsCount} playlists.")
                        .setPositiveButton("OK", null)
                        .show()
                    renderPage(Page.BACKUP, resetFocus = false)
                    onBackupRestored()
                }.onFailure { err ->
                    AlertDialog.Builder(context)
                        .setTitle("Import Failed")
                        .setMessage(err.message ?: "Invalid backup JSON.")
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    companion object {
        private val QUALITY_STEPS = listOf(0, 1080, 720, 480, 360)
        private val TIMEOUT_STEPS = listOf(3, 5, 8, 10, 15, 0)
        private val STANDARD_LANGUAGES = listOf(
            "Hindi", "English", "Tamil", "Telugu", "Malayalam", "Kannada",
            "Bengali", "Marathi", "Gujarati", "Punjabi", "Odia",
            "Bhojpuri", "Assamese", "Urdu", "Japanese", "Korean", "Others"
        )
    }
}
