package `is`.live.tv

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.TextWatcher
import android.util.Rational
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import kotlin.math.abs
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import `is`.live.tv.data.jio.CatchupRequest
import `is`.live.tv.data.jio.ChannelCatalogMerger
import `is`.live.tv.data.jio.CustomPlaylistRepository
import `is`.live.tv.data.jio.EpgProgram
import `is`.live.tv.data.jio.EpgRepository
import `is`.live.tv.data.jio.EpgSlotTriple
import `is`.live.tv.data.jio.FastM3uSourceRepository
import `is`.live.tv.data.jio.JioApiClient
import `is`.live.tv.data.jio.JioChannel
import `is`.live.tv.data.jio.JioClock
import `is`.live.tv.data.jio.JioTokenRefreshScheduler
import `is`.live.tv.data.jio.PenguPlayRepository
import `is`.live.tv.data.jio.PublicIptvRepository
import `is`.live.tv.data.jio.SamsungTvPlusRepository
import `is`.live.tv.data.jio.TclChannelRepository
import `is`.live.tv.data.jio.XiaomiTvPlusRepository
import `is`.live.tv.data.jio.ZeeRepository
import `is`.live.tv.data.lang.LanguageClassifier
import `is`.live.tv.data.model.AspectMode
import `is`.live.tv.data.model.Channel
import `is`.live.tv.data.model.ChannelNumbering
import `is`.live.tv.data.model.FilterMode
import `is`.live.tv.data.prefs.SettingsStore
import `is`.live.tv.data.repo.CatalogRepository
import `is`.live.tv.player.AudioTrackOption
import `is`.live.tv.player.PlaybackCandidate
import `is`.live.tv.player.StreamRecorder
import `is`.live.tv.player.StreamResolver
import `is`.live.tv.player.SubtitleTrackOption
import `is`.live.tv.player.TvPlayerManager
import `is`.live.tv.player.VideoQualityOption
import `is`.live.tv.ui.AccentStyler
import `is`.live.tv.ui.ChannelZapNavigator
import `is`.live.tv.ui.SubtitleOverlayView
import `is`.live.tv.ui.TvLauncherBridge
import `is`.live.tv.ui.adapter.ChannelAdapter
import `is`.live.tv.ui.adapter.EpgGridAdapter
import `is`.live.tv.ui.adapter.MenuAdapter
import `is`.live.tv.ui.adapter.MenuItem
import `is`.live.tv.ui.adapter.SimplePillAdapter
import `is`.live.tv.ui.adapter.SimplePillItem
import `is`.live.tv.ui.dialog.DonateOverlay
import `is`.live.tv.ui.dialog.NumberPadOverlay
import `is`.live.tv.ui.dialog.SettingsOverlay
import `is`.live.tv.ui.dialog.SetupOverlay
import `is`.live.tv.ui.image.ThumbLoader
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : Activity(), TvPlayerManager.Listener, StreamRecorder.Listener, SettingsOverlay.Host {

    private enum class UiState {
        FULLSCREEN,
        BANNER,
        TV_GUIDE,
        LANGUAGE_PICKER,
        CHANNEL_LIST,
        TRACK_PICKER,
        NUM_PAD,
        SETTINGS,
        DONATE,
        SETUP
    }

    private lateinit var settings: SettingsStore
    private lateinit var repository: CatalogRepository
    private lateinit var epgRepository: EpgRepository
    private lateinit var playerManager: TvPlayerManager
    private lateinit var recorder: StreamRecorder
    private lateinit var thumbLoader: ThumbLoader

    private lateinit var rootContainer: View
    private lateinit var playerSurface: SurfaceView
    private lateinit var playerTexture: TextureView
    private lateinit var streamErrorOverlay: View
    private lateinit var streamErrorTitle: TextView
    private lateinit var streamErrorSubtitle: TextView
    private lateinit var captionView: SubtitleOverlayView
    private lateinit var btnPortraitFullscreen: ImageView
    private lateinit var topRightOsdContainer: View
    private var videoWidth: Int = 0
    private var videoHeight: Int = 0
    private var videoPixelRatio: Float = 1f
    private lateinit var bufferingSpinner: ProgressBar
    private lateinit var gestureOsd: TextView
    private lateinit var digitOsd: TextView
    private lateinit var recIndicator: TextView
    private lateinit var toastBadge: TextView
    private lateinit var topLeftToastBadge: TextView

    // Phone Portrait split browser
    private lateinit var portraitBrowserContainer: View
    private lateinit var portraitBackIcon: ImageView
    private lateinit var portraitHeaderTitle: TextView
    private lateinit var portraitSearchContainer: View
    private lateinit var portraitSearchEditText: EditText
    private lateinit var portraitRecyclerView: RecyclerView

    // Left menu (TV Guide + Language Picker + Search)
    private lateinit var leftMenuContainer: View
    private lateinit var menuBackIcon: ImageView
    private lateinit var menuHeaderTitle: TextView
    private lateinit var menuSubtitle: TextView
    private lateinit var searchBarContainer: View
    private lateinit var searchEditText: EditText
    private lateinit var btnVoiceSearch: ImageView
    private lateinit var menuRecyclerView: RecyclerView

    // Bottom Channel List / Timeline EPG Grid (Screen 3)
    private lateinit var channelListContainer: View
    private lateinit var channelListBackIcon: ImageView
    private lateinit var channelListHeader: TextView
    private lateinit var channelListClock: TextView
    private lateinit var epgGridDayLabel: TextView
    private lateinit var epgGridTimeRuler: LinearLayout
    private lateinit var epgNowLineHost: FrameLayout
    private lateinit var epgNowLine: View
    private lateinit var channelRecyclerView: RecyclerView

    // Bottom Channel Banner (Screen 4)
    private lateinit var bannerContainer: View
    private lateinit var bannerThumb: ImageView
    private lateinit var btnBannerPrevChannel: ImageView
    private lateinit var bannerChannelTitle: TextView
    private lateinit var btnBannerNextChannel: ImageView
    private lateinit var bannerMetaLine: TextView
    private lateinit var bannerClock: TextView
    private lateinit var bannerButtonRow: LinearLayout
    private lateinit var btnBannerGuide: LinearLayout
    private lateinit var btnBannerGuideIcon: ImageView
    private lateinit var btnBannerGuideText: TextView
    private lateinit var btnBannerQuality: ImageView
    private lateinit var btnBannerAudio: ImageView
    private lateinit var btnBannerCaptions: ImageView
    private lateinit var btnBannerNumPad: ImageView
    private lateinit var btnBannerPip: ImageView
    private lateinit var btnBannerLive: TextView
    private lateinit var btnBannerFav: ImageView
    private lateinit var btnBannerRecord: ImageView
    private lateinit var btnBannerInfo: ImageView
    private lateinit var btnBannerSources: ImageView
    private lateinit var catchupSeekRow: View
    private lateinit var catchupElapsedText: TextView
    private lateinit var catchupSeekBar: SeekBar
    private lateinit var catchupDurationText: TextView
    private var isSeekingCatchup: Boolean = false
    private lateinit var epgFocusHost: View
    private lateinit var epgSlot0: View
    private lateinit var epgSlot0Title: TextView
    private lateinit var epgSlot0Time: TextView
    private lateinit var epgSlot1: View
    private lateinit var epgSlot1Title: TextView
    private lateinit var epgSlot1Time: TextView

    // Track Picker
    private lateinit var trackPickerContainer: View
    private lateinit var trackPickerTitle: TextView
    private lateinit var trackPickerRecyclerView: RecyclerView

    private lateinit var settingsOverlay: SettingsOverlay
    private lateinit var donateOverlay: DonateOverlay
    private lateinit var numberPadOverlay: NumberPadOverlay
    private lateinit var setupOverlay: SetupOverlay

    private lateinit var menuAdapter: MenuAdapter
    private lateinit var channelAdapter: ChannelAdapter
    private lateinit var epgGridAdapter: EpgGridAdapter
    private lateinit var trackPickerAdapter: SimplePillAdapter

    private val sourceRefreshSeq = java.util.concurrent.atomic.AtomicInteger(0)
    private var pendingDeepLinkChannelKey: String? = null
    private var lastAutoRefreshAttemptMs: Long = 0L

    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val bannerEpgExecutor = Executors.newSingleThreadExecutor()
    private val gridEpgExecutor = Executors.newFixedThreadPool(3)
    private val xmltvExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var cncReachable: Boolean? = null
    @Volatile private var cncLastProbeMs: Long = 0L
    private val cncProbeInFlight = AtomicBoolean(false)
    @Volatile private var clownReachable: Boolean? = null
    @Volatile private var clownLastProbeMs: Long = 0L
    private val clownProbeInFlight = AtomicBoolean(false)
    @Volatile private var penguReachable: Boolean? = null
    @Volatile private var penguLastProbeMs: Long = 0L
    private val penguProbeInFlight = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val clockFormat = SimpleDateFormat("EEE d MMM h:mm a", Locale.getDefault())
    private val epgTimeFormat = SimpleDateFormat("h:mm a", Locale.getDefault())
    private val epgGridDayFormat = SimpleDateFormat("EEE d MMM", Locale.getDefault())
    private val epgGridAttemptedKeys = HashSet<String>()
    private var epgGridAttemptedResetMs: Long = 0L
    private var currentAccentColor: Int = Color.parseColor("#0A84FF")
    private var trackPickerItems: List<SimplePillItem> = emptyList()
    private var trackPickerCursorIndex: Int = 0

    private var allChannels: List<Channel> = emptyList()
    private var activeZapList: List<Channel> = emptyList()
    private var searchPreviewResults: List<Channel> = emptyList()
    private var currentChannel: Channel? = null
    private var channelEpgPrograms: List<EpgProgram> = emptyList()
    private var channelEpgFromNative: Boolean = false
    private var selectedEpgIndex: Int = 0
    private var currentEpgChannelKey: String = ""
    private var activeCatchupRequest: CatchupRequest? = null
    private var announcedCatchupReadyFor: CatchupRequest? = null
    private var activeFilterMode: FilterMode = FilterMode.All
    private var activeFilterLabel: String = "All"
    private var selectedCategory: String? = null
    private var cameFromLanguagePicker: Boolean = false
    private var isSearchMode: Boolean = false

    private var uiState: UiState = UiState.TV_GUIDE
    private var lastBannerFocusedViewId: Int = R.id.btnBannerGuide
    private var lastLayoutWidth: Int = 0
    private var lastLayoutHeight: Int = 0
    private var lastLayoutPortrait: Boolean? = null
    private var sourceStatusLabel: String = ""
    private var lastBackPressMs: Long = 0L
    private var exitBackCount: Int = 0
    private var pendingRecordAfterPermission = false
    private var initialCatalogLoadComplete = false
    private var xmltvPreloadScheduled = false
    private var pendingOpenRequest: Triple<FilterMode, String, Boolean>? = null

    private val digitBuffer = StringBuilder()

    private enum class TrackPickerMode { QUALITY, AUDIO, CAPTIONS, SOURCE }
    private var qualityOptions: List<VideoQualityOption> = emptyList()
    private var audioOptions: List<AudioTrackOption> = emptyList()
    private var subtitleOptions: List<SubtitleTrackOption> = emptyList()
    private var trackPickerMode: TrackPickerMode = TrackPickerMode.QUALITY

    private val isTvDevice: Boolean by lazy {
        val uiModeMgr = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        uiModeMgr?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }
    private var isInPipMode: Boolean = false

    private val hideGestureOsdRunnable = Runnable {
        gestureOsd.visibility = View.GONE
    }

    private val hideBannerRunnable = Runnable {
        if (uiState == UiState.BANNER) {
            setUiState(UiState.FULLSCREEN)
        }
    }

    private val hideTvGuideRunnable = Runnable {
        if (uiState == UiState.TV_GUIDE && !isSearchMode) {
            setUiState(UiState.FULLSCREEN)
        }
    }

    private val commitDigitsRunnable = Runnable {
        commitDirectDigits()
    }

    private val hideToastRunnable = Runnable {
        toastBadge.visibility = View.GONE
    }

    private val hideTopLeftToastRunnable = Runnable {
        topLeftToastBadge.visibility = View.GONE
    }

    private val catchupSeekUpdateRunnable = object : Runnable {
        override fun run() {
            if (activeCatchupRequest != null && uiState == UiState.BANNER && !isSeekingCatchup) {
                updateCatchupSeekBarUi()
            }
            if (activeCatchupRequest != null && uiState == UiState.BANNER) {
                mainHandler.postDelayed(this, 1_000L)
            }
        }
    }

    private val clockTickRunnable = object : Runnable {
        override fun run() {
            val nowMs = JioClock.nowMs()
            val nowText = clockFormat.format(Date(nowMs))
            channelListClock.text = nowText
            bannerClock.text = nowText
            if (uiState == UiState.CHANNEL_LIST && !isPhonePortrait()) {
                if (nowMs >= epgGridAdapter.getWindowEndMs()) {
                    val idx = activeZapList.indexOfFirst { it.normalizedName == currentChannel?.normalizedName }
                        .coerceAtLeast(0)
                    epgGridAdapter.submit(
                        newChannels = activeZapList,
                        playingName = currentChannel?.normalizedName,
                        winStartMs = EpgGridAdapter.defaultWindowStart(nowMs),
                        initialRow = idx
                    )
                    renderEpgTimeRuler()
                } else {
                    updateEpgNowLine()
                }
            }
            val cur = currentChannel
            if (uiState == UiState.BANNER && cur != null && activeCatchupRequest == null) {
                if (channelEpgPrograms.isNotEmpty() && selectedEpgIndex in channelEpgPrograms.indices) {
                    val shown = channelEpgPrograms[selectedEpgIndex]
                    if (shown.stopMs <= nowMs) {
                        val nextIdx = EpgRepository.resolveLiveOrUpcomingIndex(channelEpgPrograms, nowMs)
                        if (nextIdx != null && nextIdx > selectedEpgIndex) {
                            selectedEpgIndex = nextIdx
                            renderEpgSlots()
                        } else if (nextIdx == null) {
                            selectedEpgIndex = -1
                            renderEpgSlots()
                        }
                    }
                }
                if (!EpgRepository.hasActiveOrUpcomingCoverage(channelEpgPrograms, nowMs, minFutureMarginMs = 30L * 60_000L)) {
                    fetchEpgForChannel(cur)
                }
            }
            mainHandler.postDelayed(this, 30_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        requestedOrientation = if (isTvDevice) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        setContentView(R.layout.activity_main)

        settings = SettingsStore(this)
        val rulesJson = assets.open("channel_rules.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        val classifier = LanguageClassifier(rulesJson)
        repository = CatalogRepository(File(filesDir, "catalog_cache.json"), classifier)
        epgRepository = EpgRepository(filesDir)
        thumbLoader = ThumbLoader()
        recorder = StreamRecorder(
            context = this,
            listener = this,
            settingsStore = settings,
            activeJioTokenSupplier = {
                if (::playerManager.isInitialized) playerManager.getActiveJioToken() else ""
            }
        )

        bindViews()
        playerSurface.setSecure(false)
        playerManager = TvPlayerManager(
            context = this,
            surfaceView = playerSurface,
            textureView = playerTexture,
            listener = this,
            initialBufferPreset = settings.bufferPreset,
            initialUseTextureView = settings.useTextureView,
            settingsStore = settings,
            isCncAvailable = { !settings.cncHideUnavailable || cncReachable != false },
            isClownAvailable = { !settings.clownIptvHideUnavailable || clownReachable != false },
            isPenguAvailable = { !settings.penguHideUnavailable || penguReachable != false }
        )
        if (settings.isJioLoggedIn && settings.jioTvEnabled) {
            JioTokenRefreshScheduler.schedule(this)
            JioApiClient.warmUpConnections()
        }
        setupAdapters()
        setupBannerActions()
        setupSearchInput()
        setupVideoTouchAndGestures()
        applyAccentTheme(AccentStyler.parseColor(settings.accentColorHex))
        applySubtitleStyle()
        pendingDeepLinkChannelKey = TvLauncherBridge.parseChannelKey(intent)

        setUiState(if (settings.hasCompletedSetup) UiState.TV_GUIDE else UiState.SETUP)
        applyResponsiveLayout()
        updateVideoSurfaceAndBlur()
        loadCatalogsOnStartup()
        if (settings.samsungTvEnabled) {
            gridEpgExecutor.execute { SamsungTvPlusRepository.resolveAndCacheRedirect("https://jmp2.uk/stvp-INBD13000043W") }
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        val key = TvLauncherBridge.parseChannelKey(intent) ?: return
        val match = allChannels.firstOrNull { it.normalizedName == key }
        if (match != null) {
            tuneChannel(match, preferredLangOverride(match))
            setUiState(UiState.FULLSCREEN)
        } else {
            pendingDeepLinkChannelKey = key
        }
    }

    override fun onStart() {
        super.onStart()
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        mainHandler.removeCallbacks(clockTickRunnable)
        mainHandler.post(clockTickRunnable)
        playerManager.resumeCurrentChannel()
    }

    override fun onResume() {
        super.onResume()
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        rootContainer.post {
            applyResponsiveLayout()
            applyAspectRatio()
            refreshPortraitOrOverlayVisibility()
        }
    }

    override fun onStop() {
        super.onStop()
        mainHandler.removeCallbacks(clockTickRunnable)
        mainHandler.removeCallbacks(hideBannerRunnable)
        mainHandler.removeCallbacks(hideTvGuideRunnable)
        mainHandler.removeCallbacks(commitDigitsRunnable)
        playerManager.stopForBackground()
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        playerSurface = findViewById(R.id.playerSurface)
        playerTexture = findViewById(R.id.playerTexture)
        streamErrorOverlay = findViewById(R.id.streamErrorOverlay)
        streamErrorTitle = findViewById(R.id.streamErrorTitle)
        streamErrorSubtitle = findViewById(R.id.streamErrorSubtitle)
        captionView = findViewById(R.id.captionView)
        btnPortraitFullscreen = findViewById(R.id.btnPortraitFullscreen)
        topRightOsdContainer = findViewById(R.id.topRightOsdContainer)
        bufferingSpinner = findViewById(R.id.bufferingSpinner)
        gestureOsd = findViewById(R.id.gestureOsd)
        digitOsd = findViewById(R.id.digitOsd)
        recIndicator = findViewById(R.id.recIndicator)
        toastBadge = findViewById(R.id.toastBadge)
        topLeftToastBadge = findViewById(R.id.topLeftToastBadge)

        portraitBrowserContainer = findViewById(R.id.portraitBrowserContainer)
        portraitBackIcon = findViewById(R.id.portraitBackIcon)
        portraitHeaderTitle = findViewById(R.id.portraitHeaderTitle)
        portraitSearchContainer = findViewById(R.id.portraitSearchContainer)
        portraitSearchEditText = findViewById(R.id.portraitSearchEditText)
        portraitRecyclerView = findViewById(R.id.portraitRecyclerView)

        leftMenuContainer = findViewById(R.id.leftMenuContainer)
        menuBackIcon = findViewById(R.id.menuBackIcon)
        menuHeaderTitle = findViewById(R.id.menuHeaderTitle)
        menuSubtitle = findViewById(R.id.menuSubtitle)
        searchBarContainer = findViewById(R.id.searchBarContainer)
        searchEditText = findViewById(R.id.searchEditText)
        btnVoiceSearch = findViewById(R.id.btnVoiceSearch)
        menuRecyclerView = findViewById(R.id.menuRecyclerView)

        channelListContainer = findViewById(R.id.channelListContainer)
        channelListBackIcon = findViewById(R.id.channelListBackIcon)
        channelListHeader = findViewById(R.id.channelListHeader)
        channelListClock = findViewById(R.id.channelListClock)
        epgGridDayLabel = findViewById(R.id.epgGridDayLabel)
        epgGridTimeRuler = findViewById(R.id.epgGridTimeRuler)
        epgNowLineHost = findViewById(R.id.epgNowLineHost)
        epgNowLine = findViewById(R.id.epgNowLine)
        channelRecyclerView = findViewById(R.id.channelRecyclerView)

        bannerContainer = findViewById(R.id.bannerContainer)
        bannerThumb = findViewById(R.id.bannerThumb)
        btnBannerPrevChannel = findViewById(R.id.btnBannerPrevChannel)
        bannerChannelTitle = findViewById(R.id.bannerChannelTitle)
        btnBannerNextChannel = findViewById(R.id.btnBannerNextChannel)
        bannerMetaLine = findViewById(R.id.bannerMetaLine)
        bannerClock = findViewById(R.id.bannerClock)
        bannerButtonRow = findViewById(R.id.bannerButtonRow)
        btnBannerGuide = findViewById(R.id.btnBannerGuide)
        btnBannerGuideIcon = findViewById(R.id.btnBannerGuideIcon)
        btnBannerGuideText = findViewById(R.id.btnBannerGuideText)
        btnBannerQuality = findViewById(R.id.btnBannerQuality)
        btnBannerAudio = findViewById(R.id.btnBannerAudio)
        btnBannerCaptions = findViewById(R.id.btnBannerCaptions)
        btnBannerNumPad = findViewById(R.id.btnBannerNumPad)
        btnBannerPip = findViewById(R.id.btnBannerPip)
        btnBannerLive = findViewById(R.id.btnBannerLive)
        btnBannerFav = findViewById(R.id.btnBannerFav)
        btnBannerRecord = findViewById(R.id.btnBannerRecord)
        btnBannerInfo = findViewById(R.id.btnBannerInfo)
        btnBannerSources = findViewById(R.id.btnBannerSources)
        catchupSeekRow = findViewById(R.id.catchupSeekRow)
        catchupElapsedText = findViewById(R.id.catchupElapsedText)
        catchupSeekBar = findViewById(R.id.catchupSeekBar)
        catchupDurationText = findViewById(R.id.catchupDurationText)
        epgFocusHost = findViewById(R.id.epgFocusHost)
        epgSlot0 = findViewById(R.id.epgSlot0)
        epgSlot0Title = findViewById(R.id.epgSlot0Title)
        epgSlot0Time = findViewById(R.id.epgSlot0Time)
        epgSlot1 = findViewById(R.id.epgSlot1)
        epgSlot1Title = findViewById(R.id.epgSlot1Title)
        epgSlot1Time = findViewById(R.id.epgSlot1Time)

        trackPickerContainer = findViewById(R.id.trackPickerContainer)
        trackPickerContainer.setBackgroundResource(R.drawable.bg_glass_card)
        trackPickerTitle = findViewById(R.id.trackPickerTitle)
        trackPickerRecyclerView = findViewById(R.id.trackPickerRecyclerView)

        settingsOverlay = SettingsOverlay(
            context = this,
            rootView = findViewById(R.id.settingsInclude),
            settings = settings,
            onRequestRefresh = { triggerManifestRefresh(showFeedback = true, forceAll = true) },
            onFiltersChanged = { onFiltersUpdated() },
            onPlaybackSettingsChanged = {
                updateVideoSurfaceAndBlur()
                playerManager.updatePreferences(
                    preferredLanguageName = preferredLangOverride(currentChannel),
                    defaultMaxHeight = settings.defaultQualityHeight,
                    preferredLanguageOrder = preferredLangPriorityOrder(currentChannel)
                )
                applyAspectRatio()
                updateBannerLabels()
            },
            onBufferSettingsChanged = {
                playerManager.updateBufferSettings(settings.bufferPreset)
                showToast("Buffer: ${settings.bufferPreset.label}")
            },
            onAccentChanged = { color -> applyAccentTheme(color) },
            onOpenDonate = { setUiState(UiState.DONATE) },
            onClearCache = {
                thumbLoader.clear()
                File(filesDir, "catalog_cache.json").delete()
                File(filesDir, "merged_fast_cache_v1.json").delete()
                File(filesDir, "merged_fast_cache_v2.bin").delete()
                File(filesDir, "jio_channels_cache_v3.json").delete()
                File(filesDir, "jio_channels_cache_v4.json").delete()
                filesDir.listFiles()?.forEach { f ->
                    if (f.name.startsWith("epg_xmltv_") ||
                        ((f.name.startsWith("xiaomi_guide_") || f.name.startsWith("tcl_api_channels_")) &&
                            f.name.endsWith(".json"))
                    ) {
                        f.delete()
                    }
                }
                File(filesDir, "xiaomi_channels_cache.m3u").delete()
                File(filesDir, "tclplus_channels_cache.m3u").delete()
                File(filesDir, PenguPlayRepository.CACHE_FILE).delete()
                CatalogRepository.clearLatestCncTokens()
                XiaomiTvPlusRepository.clearEpgCache(filesDir)
                xmltvPreloadScheduled = false
                settings.lastSyncMs = 0L
                showToast("Cache cleared")
            },
            onClose = { setUiState(UiState.TV_GUIDE) },
            onRequestJioLogin = {
                setupOverlay.show(loginOnly = true)
                setUiState(UiState.SETUP)
            },
            onJioAccountChanged = {
                if (settings.isJioLoggedIn) {
                    JioTokenRefreshScheduler.schedule(this)
                    JioApiClient.warmUpConnections()
                }
                triggerManifestRefresh(showFeedback = true, forceSource = "jio")
            },
            onSourcesChanged = {
                // Show cached channels immediately and only fetch newly enabled/stale sources.
                reloadCatalogsQuick(forcePlaylistsNetwork = false)
                triggerManifestRefresh(showFeedback = false, forceAll = false)
            },
            onRefreshSource = { srcKey ->
                reloadCatalogsQuick(forcePlaylistsNetwork = false)
                triggerManifestRefresh(showFeedback = true, forceAll = false, forceSource = srcKey)
            },
            onRefreshZeeRepo = {
                showToast("Refreshing Zee Repository...")
                bgExecutor.execute {
                    try {
                        ZeeRepository.loadZeeChannels(filesDir, network = true)
                        ZeeRepository.fetchLiveTokens(filesDir)
                    } catch (_: Exception) {
                    }
                    val status = ZeeRepository.getTokenHealthSummary()
                    mainHandler.post {
                        settingsOverlay.refreshValuesIfVisible()
                        showToast("ZeeRepo: $status")
                    }
                }
            },
            onPlaylistsChanged = { forceNet ->
                showToast(if (forceNet) "Refreshing playlists..." else "Updating playlists...")
                reloadCatalogsQuick(forcePlaylistsNetwork = forceNet)
            },
            onBannerButtonsChanged = {
                applyBannerButtonsVisibility()
            },
            onSubtitleStyleChanged = {
                applySubtitleStyle()
                playerManager.updatePreferences(
                    preferredLanguageName = preferredLangOverride(currentChannel),
                    defaultMaxHeight = settings.defaultQualityHeight,
                    preferredLanguageOrder = preferredLangPriorityOrder(currentChannel)
                )
            },
            onSourceOrderChanged = {
                showToast("Source order updated")
            },
            onCncHideUnavailableChanged = {
                cncReachable = null
                cncLastProbeMs = 0L
                reloadCatalogsQuick(forcePlaylistsNetwork = false)
                if (settings.cncVerseEnabled && settings.cncJioEnabled && settings.cncHideUnavailable) {
                    bgExecutor.execute {
                        val cachedCnc = repository.loadCachedCatalogs()
                        scheduleCncHealthProbe(cachedCnc, force = true)
                    }
                }
                settingsOverlay.refreshValuesIfVisible()
            },
            onClownHideUnavailableChanged = {
                clownReachable = null
                clownLastProbeMs = 0L
                reloadCatalogsQuick(forcePlaylistsNetwork = false)
                if (settings.cncVerseEnabled && settings.clownIptvEnabled && settings.clownIptvHideUnavailable) {
                    bgExecutor.execute {
                        val cachedCnc = repository.loadCachedCatalogs()
                        scheduleClownHealthProbe(cachedCnc, force = true)
                    }
                }
                settingsOverlay.refreshValuesIfVisible()
            },
            onPenguHideUnavailableChanged = {
                penguReachable = null
                penguLastProbeMs = 0L
                reloadCatalogsQuick(forcePlaylistsNetwork = false)
                if (settings.penguEnabled && settings.penguManifestUrl.isNotBlank() && settings.penguHideUnavailable) {
                    bgExecutor.execute {
                        val cachedPengu = PenguPlayRepository.loadChannels(
                            filesDir,
                            settings.penguManifestUrl,
                            include24x7Movies = settings.penguInclude24x7,
                            forceNetwork = false,
                            cacheOnly = true
                        )
                        schedulePenguHealthProbe(settings.penguManifestUrl, cachedPengu, force = true)
                    }
                }
                settingsOverlay.refreshValuesIfVisible()
            },
            onExportBackup = { launchExportBackup() },
            onImportBackup = { launchImportBackup() },
            onBackupRestored = {
                applyAccentTheme(AccentStyler.parseColor(settings.accentColorHex))
                applySubtitleStyle()
                applyBannerButtonsVisibility()
                reloadCatalogsQuick(forcePlaylistsNetwork = false)
                showToast("Backup restored")
            }
        )
        settingsOverlay.attachHost(this)

        donateOverlay = DonateOverlay(
            context = this,
            rootView = findViewById(R.id.donateInclude),
            onToast = { msg -> showToast(msg) },
            onClose = { setUiState(UiState.SETTINGS) }
        )

        numberPadOverlay = NumberPadOverlay(
            context = this,
            rootView = findViewById(R.id.numPadInclude),
            lookupPreview = { num -> ChannelZapNavigator.findByChannelNumber(allChannels, num) },
            onSubmitNumber = { num -> jumpToChannelNumber(num) },
            onClose = { setUiState(UiState.BANNER) }
        )

        setupOverlay = SetupOverlay(
            context = this,
            rootView = findViewById(R.id.setupInclude),
            settings = settings,
            onAccentPreview = { color -> applyAccentTheme(color) },
            onToast = { msg -> showToast(msg) },
            onLoginOnlyComplete = {
                if (settings.isJioLoggedIn) {
                    JioTokenRefreshScheduler.schedule(this)
                    triggerManifestRefresh(showFeedback = true)
                }
                setUiState(UiState.SETTINGS)
            },
            onComplete = {
                applyAccentTheme(AccentStyler.parseColor(settings.accentColorHex))
                if (settings.isJioLoggedIn) {
                    JioTokenRefreshScheduler.schedule(this)
                }
                onFiltersUpdated()
                if (settings.manifestUrls.isNotEmpty() || settings.isJioLoggedIn || settings.zeeRepoEnabled) {
                    triggerManifestRefresh(showFeedback = true)
                }
                val visible = ChannelZapNavigator.visiblePool(activeZapList, allChannels, settings.excludedLanguages)
                if (visible.isNotEmpty()) {
                    val lastName = settings.lastChannelNormalizedName
                    val initial = visible.firstOrNull { it.normalizedName == lastName } ?: visible.first()
                    tuneChannel(initial, preferredLangOverride(initial))
                }
                setUiState(UiState.TV_GUIDE)
            }
        )

        rootContainer.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            val w = right - left
            val h = bottom - top
            val portrait = isPhonePortrait()
            if (w != lastLayoutWidth || h != lastLayoutHeight || portrait != lastLayoutPortrait) {
                lastLayoutWidth = w
                lastLayoutHeight = h
                lastLayoutPortrait = portrait
                applyResponsiveLayout()
                applyAspectRatio()
            }
        }
        menuBackIcon.setOnClickListener { @Suppress("DEPRECATION") onBackPressed() }
        channelListBackIcon.setOnClickListener { @Suppress("DEPRECATION") onBackPressed() }
        portraitBackIcon.setOnClickListener { @Suppress("DEPRECATION") onBackPressed() }
        btnPortraitFullscreen.setOnClickListener {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            setUiState(UiState.FULLSCREEN)
        }
        applyBannerButtonsVisibility()
    }

    private fun applyBannerButtonsVisibility() {
        val shown = settings.visibleBannerButtons
        val buttonMap = mapOf<String, View>(
            "guide" to btnBannerGuide,
            "prev" to btnBannerPrevChannel,
            "next" to btnBannerNextChannel,
            "audio" to btnBannerAudio,
            "captions" to btnBannerCaptions,
            "numpad" to btnBannerNumPad,
            "fav" to btnBannerFav,
            "record" to btnBannerRecord,
            "info" to btnBannerInfo,
            "source" to btnBannerSources,
            "quality" to btnBannerQuality,
            "pip" to btnBannerPip
        )
        bannerButtonRow.removeAllViews()
        for (key in settings.bannerButtonOrder) {
            val v = buttonMap[key] ?: continue
            val visible = when (key) {
                "guide" -> true
                "pip" -> !isTvDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && (key in shown)
                else -> key in shown
            }
            v.visibility = if (visible) View.VISIBLE else View.GONE
            bannerButtonRow.addView(v)
        }
        val inCatchup = activeCatchupRequest != null
        btnBannerLive.visibility = if (inCatchup) View.VISIBLE else View.GONE
        catchupSeekRow.visibility = if (inCatchup) View.VISIBLE else View.GONE
        val downTargetId = if (inCatchup) R.id.catchupSeekBar else R.id.epgFocusHost
        for (v in buttonMap.values) {
            v.nextFocusDownId = downTargetId
        }
        btnBannerLive.nextFocusDownId = downTargetId
        btnBannerPrevChannel.nextFocusDownId = downTargetId
        btnBannerNextChannel.nextFocusDownId = downTargetId
        bannerButtonRow.addView(btnBannerLive)
        bannerButtonRow.visibility = View.VISIBLE
        if (inCatchup) {
            updateCatchupSeekBarUi()
        }
    }

    private fun firstVisibleBannerButton(): View? {
        for (i in 0 until bannerButtonRow.childCount) {
            val child = bannerButtonRow.getChildAt(i)
            if (child.visibility == View.VISIBLE) return child
        }
        return null
    }

    private fun isPhonePortrait(): Boolean =
        !isTvDevice && !isInPipMode && resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    private fun portraitVideoHeightPx(): Int {
        val w = if (rootContainer.width > 0) rootContainer.width else resources.displayMetrics.widthPixels
        return (w * 9f / 16f).roundToInt().coerceAtLeast(180)
    }

    private fun applyResponsiveLayout() {
        val dm = resources.displayMetrics
        val d = dm.density
        val portrait = isPhonePortrait()

        // Left menu width on landscape (extra right room lets gradient scrim feather smoothly)
        val maxMenuW = (320f * d).roundToInt()
        val menuLp = leftMenuContainer.layoutParams
        val targetMenuW = if (dm.widthPixels < (600f * d)) (dm.widthPixels * 0.68f).roundToInt().coerceAtMost(maxMenuW) else maxMenuW
        if (menuLp.width != targetMenuW) {
            menuLp.width = targetMenuW
            leftMenuContainer.layoutParams = menuLp
        }

        // Portrait split browser below upper 16:9 video area
        val videoH = portraitVideoHeightPx()
        val rootH = if (rootContainer.height > 0) rootContainer.height else dm.heightPixels
        if (portrait) {
            val bLp = portraitBrowserContainer.layoutParams as FrameLayout.LayoutParams
            val targetH = (rootH - videoH).coerceAtLeast(200)
            if (bLp.height != targetH) {
                bLp.height = targetH
                portraitBrowserContainer.layoutParams = bLp
            }
            val fsLp = btnPortraitFullscreen.layoutParams as FrameLayout.LayoutParams
            val margin10 = (10f * d).roundToInt()
            val desiredTop = (videoH - fsLp.height - margin10).coerceAtLeast(margin10)
            if (fsLp.topMargin != desiredTop || fsLp.marginEnd != margin10) {
                fsLp.topMargin = desiredTop
                fsLp.marginEnd = margin10
                btnPortraitFullscreen.layoutParams = fsLp
            }
        }

        // Make Settings / Setup / Donate responsive on narrow portrait screens
        val narrow = dm.widthPixels < (600f * d)
        findViewById<LinearLayout>(R.id.settingsInclude)?.let { root ->
            val targetOrientation = if (narrow) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            if (root.orientation != targetOrientation) root.orientation = targetOrientation
            val pad = ((if (narrow) 18f else 36f) * d).roundToInt()
            if (root.paddingLeft != pad || root.paddingTop != pad) {
                root.setPadding(pad, pad, pad, pad)
            }
            findViewById<View>(R.id.settingsListColumn)?.let { col ->
                val lp = col.layoutParams as LinearLayout.LayoutParams
                val targetW = if (narrow) LinearLayout.LayoutParams.MATCH_PARENT else (520f * d).roundToInt()
                val targetH = if (narrow) 0 else LinearLayout.LayoutParams.MATCH_PARENT
                val targetWeight = if (narrow) 1f else 0f
                if (lp.width != targetW || lp.height != targetH || lp.weight != targetWeight) {
                    lp.width = targetW
                    lp.height = targetH
                    lp.weight = targetWeight
                    col.layoutParams = lp
                }
            }
            findViewById<View>(R.id.settingsDetailCard)?.let { card ->
                val lp = card.layoutParams as LinearLayout.LayoutParams
                val targetW = if (narrow) LinearLayout.LayoutParams.MATCH_PARENT else 0
                val targetWeight = if (narrow) 0f else 1f
                val targetStart = if (narrow) 0 else (36f * d).roundToInt()
                val targetTop = if (narrow) (12f * d).roundToInt() else (62f * d).roundToInt()
                if (lp.width != targetW || lp.weight != targetWeight ||
                    lp.marginStart != targetStart || lp.topMargin != targetTop
                ) {
                    lp.width = targetW
                    lp.height = LinearLayout.LayoutParams.WRAP_CONTENT
                    lp.weight = targetWeight
                    lp.marginStart = targetStart
                    lp.topMargin = targetTop
                    card.layoutParams = lp
                }
            }
        }
        findViewById<View>(R.id.setupCardContainer)?.let { card ->
            val lp = card.layoutParams as FrameLayout.LayoutParams
            val targetW = if (dm.widthPixels < (680f * d)) FrameLayout.LayoutParams.MATCH_PARENT else (640f * d).roundToInt()
            val shortScreen = rootH < (680f * d)
            val targetH = if (shortScreen) FrameLayout.LayoutParams.MATCH_PARENT else FrameLayout.LayoutParams.WRAP_CONTENT
            if (lp.width != targetW || lp.height != targetH) {
                lp.width = targetW
                lp.height = targetH
                card.layoutParams = lp
            }
            findViewById<View>(R.id.setupRecyclerView)?.let { rv ->
                val rvLp = rv.layoutParams as LinearLayout.LayoutParams
                val desiredH = if (shortScreen) 0 else (300f * d).roundToInt()
                val desiredWeight = if (shortScreen) 1f else 0f
                if (rvLp.height != desiredH || rvLp.weight != desiredWeight) {
                    rvLp.height = desiredH
                    rvLp.weight = desiredWeight
                    rv.layoutParams = rvLp
                }
            }
        }
        findViewById<View>(R.id.donateOverlayRoot)?.let { dRoot ->
            val pad = ((if (narrow) 18f else 34f) * d).roundToInt()
            if (dRoot.paddingLeft != pad || dRoot.paddingTop != pad) {
                dRoot.setPadding(pad, pad, pad, pad)
            }
        }
        findViewById<LinearLayout>(R.id.donateColumnsContainer)?.let { cols ->
            val targetOrient = if (narrow) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            if (cols.orientation != targetOrient) cols.orientation = targetOrient
            findViewById<View>(R.id.donateLeftColumn)?.let { leftCol ->
                val lp = leftCol.layoutParams as LinearLayout.LayoutParams
                val targetW = if (narrow) LinearLayout.LayoutParams.MATCH_PARENT else 0
                val targetH = LinearLayout.LayoutParams.WRAP_CONTENT
                val targetWeight = if (narrow) 0f else 1f
                val targetEnd = if (narrow) 0 else (28f * d).roundToInt()
                if (lp.width != targetW || lp.height != targetH || lp.weight != targetWeight || lp.marginEnd != targetEnd) {
                    lp.width = targetW
                    lp.height = targetH
                    lp.weight = targetWeight
                    lp.marginEnd = targetEnd
                    leftCol.layoutParams = lp
                }
            }
            findViewById<View>(R.id.donateCryptoCard)?.let { card ->
                val lp = card.layoutParams as LinearLayout.LayoutParams
                val targetW = if (narrow) LinearLayout.LayoutParams.MATCH_PARENT else (420f * d).roundToInt()
                val targetH = LinearLayout.LayoutParams.WRAP_CONTENT
                val targetTop = if (narrow) (16f * d).roundToInt() else 0
                if (lp.width != targetW || lp.height != targetH || lp.topMargin != targetTop) {
                    lp.width = targetW
                    lp.height = targetH
                    lp.topMargin = targetTop
                    card.layoutParams = lp
                }
            }
        }
    }

    private fun setupVideoTouchAndGestures() {
        playerSurface.isFocusable = false
        playerSurface.isFocusableInTouchMode = false
        playerTexture.isFocusable = false
        playerTexture.isFocusableInTouchMode = false
        if (isTvDevice) {
            return
        }

        val audioMgr = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxVol = audioMgr.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0f
        var startY = 0f
        var isDragging = false
        var dragLeft = false
        var startVolFloat = 0f
        var startBrightness = 0.5f

        val touchListener = View.OnTouchListener { v, event ->
            if (isInPipMode) return@OnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    isDragging = false
                    dragLeft = startX < (v.width / 2f)
                    startVolFloat = audioMgr.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                    val curB = window.attributes.screenBrightness
                    startBrightness = if (curB >= 0f) {
                        curB
                    } else {
                        val sysB = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
                        (sysB / 255f).coerceIn(0.05f, 1f)
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isPhonePortrait() || (uiState != UiState.FULLSCREEN && uiState != UiState.BANNER)) {
                        return@OnTouchListener false
                    }
                    val dx = event.x - startX
                    val dy = startY - event.y
                    if (!isDragging && abs(dy) > touchSlop && abs(dy) > abs(dx)) {
                        isDragging = true
                    }
                    if (isDragging && v.height > 0) {
                        val fraction = dy / (v.height * 0.65f)
                        if (dragLeft) {
                            val nextB = (startBrightness + fraction).coerceIn(0.02f, 1f)
                            val lp = window.attributes
                            lp.screenBrightness = nextB
                            window.attributes = lp
                            showGestureOsd("Brightness: ${(nextB * 100f).roundToInt()}%")
                        } else {
                            val nextVolF = (startVolFloat + fraction * maxVol).coerceIn(0f, maxVol.toFloat())
                            audioMgr.setStreamVolume(AudioManager.STREAM_MUSIC, nextVolF.roundToInt(), 0)
                            val pct = ((nextVolF / maxVol) * 100f).roundToInt().coerceIn(0, 100)
                            showGestureOsd("Volume: $pct%")
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!isDragging && event.actionMasked == MotionEvent.ACTION_UP) {
                        handleVideoTap()
                    }
                    if (isDragging) {
                        mainHandler.removeCallbacks(hideGestureOsdRunnable)
                        mainHandler.postDelayed(hideGestureOsdRunnable, 900L)
                    }
                    isDragging = false
                    true
                }
                else -> false
            }
        }
        playerSurface.setOnTouchListener(touchListener)
        playerTexture.setOnTouchListener(touchListener)
        playerSurface.isFocusable = false
        playerSurface.isFocusableInTouchMode = false
        playerTexture.isFocusable = false
        playerTexture.isFocusableInTouchMode = false
    }

    private fun handleVideoTap() {
        if (isPhonePortrait()) return
        when (uiState) {
            UiState.FULLSCREEN -> setUiState(UiState.BANNER)
            UiState.BANNER -> setUiState(UiState.FULLSCREEN)
            UiState.TRACK_PICKER -> setUiState(UiState.BANNER)
            UiState.TV_GUIDE, UiState.LANGUAGE_PICKER -> {
                if (isSearchMode) {
                    hideSoftKeyboard()
                    isSearchMode = false
                }
                setUiState(UiState.FULLSCREEN)
            }
            else -> Unit
        }
    }

    private fun showGestureOsd(label: String) {
        mainHandler.removeCallbacks(hideGestureOsdRunnable)
        gestureOsd.text = label
        gestureOsd.visibility = View.VISIBLE
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!isTvDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            currentChannel != null && uiState != UiState.SETUP && !isFinishing
        ) {
            enterPipMode()
        }
    }

    private fun enterPipMode() {
        if (isTvDevice || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val ratio = if (videoWidth > 0 && videoHeight > 0) {
            val r = (videoWidth.toFloat() * videoPixelRatio) / videoHeight.toFloat()
            val clamped = r.coerceIn(0.45f, 2.35f)
            Rational((clamped * 100).roundToInt(), 100)
        } else {
            Rational(16, 9)
        }
        try {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(ratio)
                .build()
            enterPictureInPictureMode(params)
        } catch (_: Exception) {
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            setUiState(UiState.FULLSCREEN)
            recIndicator.visibility = View.GONE
            toastBadge.visibility = View.GONE
            digitOsd.visibility = View.GONE
            gestureOsd.visibility = View.GONE
        } else if (recorder.isRecording()) {
            recIndicator.visibility = View.VISIBLE
        }
        updateVideoSurfaceAndBlur()
        rootContainer.post {
            applyResponsiveLayout()
            applyAspectRatio()
            refreshPortraitOrOverlayVisibility()
        }
    }

    private fun applyAccentTheme(color: Int) {
        currentAccentColor = color
        menuAdapter.setAccentColor(color)
        channelAdapter.setAccentColor(color)
        epgGridAdapter.setAccentColor(color)
        trackPickerAdapter.setAccentColor(color)
        settingsOverlay.applyAccent(color)
        donateOverlay.applyAccent(color)
        numberPadOverlay.applyAccent(color)

        val d = resources.displayMetrics.density
        val pillRadius = 20f * d
        val normalPillBg = Color.parseColor("#7A000000")
        val pillTint = AccentStyler.pillTextColor(color)

        listOf(
            btnBannerGuide, btnBannerAudio, btnBannerCaptions, btnBannerNumPad,
            btnBannerFav, btnBannerRecord, btnBannerInfo, btnBannerSources,
            btnBannerQuality, btnBannerPip,
            btnBannerPrevChannel, btnBannerNextChannel, btnPortraitFullscreen
        ).forEach { btn ->
            btn.background = AccentStyler.pillBackground(color, pillRadius, normalPillBg)
        }
        listOf(
            btnBannerGuideIcon, btnBannerAudio, btnBannerCaptions, btnBannerNumPad,
            btnBannerInfo, btnBannerSources,
            btnBannerQuality, btnBannerPip,
            btnBannerPrevChannel, btnBannerNextChannel, btnPortraitFullscreen
        ).forEach { icon ->
            icon.imageTintList = pillTint
        }
        btnBannerGuideText.setTextColor(pillTint)

        btnBannerLive.background = AccentStyler.pillBackground(color, pillRadius, Color.parseColor("#CCDC2626"))
        btnBannerLive.setTextColor(pillTint)
        catchupSeekBar.progressTintList = ColorStateList.valueOf(color)
        catchupSeekBar.thumbTintList = ColorStateList.valueOf(color)

        btnVoiceSearch.background = AccentStyler.pillBackground(color, 21f * d, Color.parseColor("#24FFFFFF"))
        btnVoiceSearch.imageTintList = AccentStyler.pillTextColor(color)
        setupOverlay.applyAccent(color)
        updateBannerLabels()
    }

    private fun setupAdapters() {
        menuAdapter = MenuAdapter { item -> onMenuItemSelected(item) }
        menuRecyclerView.layoutManager = LinearLayoutManager(this)
        menuRecyclerView.itemAnimator = null
        menuRecyclerView.adapter = menuAdapter

        channelAdapter = ChannelAdapter(
            thumbLoader = thumbLoader,
            onChannelClick = { ch ->
                tuneChannel(ch, preferredLangOverride(ch))
                if (!isPhonePortrait()) {
                    setUiState(UiState.BANNER)
                }
            }
        )
        epgGridAdapter = EpgGridAdapter(
            lookupCachedPrograms = { ch ->
                val jioId = ch.jioChannelId.ifBlank {
                    ch.sources.firstOrNull { it.jioChannelId.isNotBlank() }?.jioChannelId.orEmpty()
                }
                epgRepository.getCachedPrograms(jioId, ch.name)
            },
            onRequestPrograms = { ch -> requestEpgForGrid(ch) },
            onCellClick = { ch, prog -> onEpgGridCellClick(ch, prog) }
        )
        channelRecyclerView.layoutManager = LinearLayoutManager(this)
        channelRecyclerView.itemAnimator = null
        channelRecyclerView.adapter = epgGridAdapter

        portraitRecyclerView.layoutManager = LinearLayoutManager(this)
        portraitRecyclerView.itemAnimator = null
        portraitRecyclerView.adapter = menuAdapter

        trackPickerAdapter = SimplePillAdapter(
            onItemClick = { item -> onTrackPickerSelected(item) }
        )
        trackPickerRecyclerView.layoutManager = LinearLayoutManager(this)
        trackPickerRecyclerView.itemAnimator = null
        trackPickerRecyclerView.adapter = trackPickerAdapter
    }

    private fun setupBannerActions() {
        val bannerButtons: List<View> = listOf(
            btnBannerPrevChannel, btnBannerNextChannel,
            btnBannerGuide, btnBannerQuality, btnBannerAudio, btnBannerCaptions,
            btnBannerNumPad, btnBannerPip, btnBannerLive, btnBannerFav, btnBannerRecord,
            btnBannerInfo, btnBannerSources,
            catchupSeekBar,
            epgFocusHost
        )
        bannerButtons.forEach { btn ->
            btn.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    lastBannerFocusedViewId = v.id
                    if (v.id == R.id.epgFocusHost) renderEpgSlots()
                } else if (v.id == R.id.epgFocusHost) {
                    renderEpgSlots()
                }
            }
        }
        btnBannerPrevChannel.setOnClickListener {
            lastBannerFocusedViewId = it.id
            zapBy(-1)
            resetBannerAutoHide()
        }
        btnBannerNextChannel.setOnClickListener {
            lastBannerFocusedViewId = it.id
            zapBy(+1)
            resetBannerAutoHide()
        }
        btnBannerGuide.setOnClickListener {
            lastBannerFocusedViewId = it.id
            openGuideView(toggle = false)
        }
        btnBannerQuality.setOnClickListener {
            lastBannerFocusedViewId = it.id
            openQualityPicker()
        }
        btnBannerAudio.setOnClickListener {
            lastBannerFocusedViewId = it.id
            openAudioPicker()
        }
        btnBannerCaptions.setOnClickListener {
            lastBannerFocusedViewId = it.id
            openCaptionsPicker()
        }
        catchupSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = playerManager.getCatchupDurationMs()
                    if (dur > 0L) {
                        catchupElapsedText.text = formatSeekTime((dur * progress) / 1000L)
                    }
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isSeekingCatchup = true
                mainHandler.removeCallbacks(hideBannerRunnable)
            }
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val dur = playerManager.getCatchupDurationMs()
                if (dur > 0L && seekBar != null) {
                    playerManager.seekCatchupTo((dur * seekBar.progress) / 1000L)
                }
                isSeekingCatchup = false
                resetBannerAutoHide()
            }
        })
        catchupSeekBar.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    playerManager.seekCatchupBy(-30_000L)
                    updateCatchupSeekBarUi()
                    resetBannerAutoHide()
                    true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    playerManager.seekCatchupBy(+30_000L)
                    updateCatchupSeekBarUi()
                    resetBannerAutoHide()
                    true
                }
                else -> false
            }
        }
        btnBannerFav.setOnClickListener {
            lastBannerFocusedViewId = it.id
            val ch = currentChannel ?: return@setOnClickListener
            val added = settings.toggleFavourite(ch.normalizedName)
            updateBannerLabels()
            channelAdapter.updateState(ch.normalizedName, settings.favourites)
            bgExecutor.execute {
                TvLauncherBridge.syncFavouritesChannel(this, isTvDevice, allChannels, settings.favourites)
            }
            showToast(if (added) "Added to My Favourites" else "Removed from My Favourites")
            resetBannerAutoHide()
        }
        btnBannerNumPad.setOnClickListener {
            lastBannerFocusedViewId = it.id
            setUiState(UiState.NUM_PAD)
        }
        btnBannerPip.setOnClickListener {
            lastBannerFocusedViewId = it.id
            enterPipMode()
        }
        btnBannerRecord.setOnClickListener {
            lastBannerFocusedViewId = it.id
            toggleRecording()
        }
        btnBannerInfo.setOnClickListener {
            lastBannerFocusedViewId = it.id
            currentChannel?.let { ch -> showChannelInfoDialog(ch) }
        }
        btnBannerSources.setOnClickListener {
            lastBannerFocusedViewId = it.id
            openSourcePicker()
        }
        btnBannerLive.setOnClickListener {
            lastBannerFocusedViewId = it.id
            goLiveFromBanner()
        }

        // EPG focus host: UP/DOWN scroll full day EPG; LEFT/RIGHT jump up to TV Guide / pill buttons
        epgFocusHost.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (channelEpgPrograms.isNotEmpty() && selectedEpgIndex < 0) {
                        selectedEpgIndex = channelEpgPrograms.lastIndex
                        renderEpgSlots()
                        resetBannerAutoHide()
                        true
                    } else if (channelEpgPrograms.isNotEmpty() && selectedEpgIndex > 0) {
                        selectedEpgIndex--
                        renderEpgSlots()
                        resetBannerAutoHide()
                        true
                    } else {
                        val target = if (activeCatchupRequest != null && catchupSeekRow.visibility == View.VISIBLE) {
                            catchupSeekBar
                        } else {
                            btnBannerGuide.takeIf { it.visibility == View.VISIBLE } ?: firstVisibleBannerButton()
                        }
                        target?.requestFocus()
                        resetBannerAutoHide()
                        true
                    }
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (channelEpgPrograms.isNotEmpty() && selectedEpgIndex in 0 until channelEpgPrograms.lastIndex) {
                        selectedEpgIndex++
                        renderEpgSlots()
                    }
                    resetBannerAutoHide()
                    true
                }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val target = firstVisibleBannerButton()
                    if (target != null) {
                        target.requestFocus()
                        resetBannerAutoHide()
                        true
                    } else false
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    handleSelectedEpgAction(selectedEpgIndex)
                    true
                }
                else -> false
            }
        }
        epgFocusHost.setOnClickListener {
            handleSelectedEpgAction(selectedEpgIndex)
        }
        epgSlot0.setOnClickListener {
            lastBannerFocusedViewId = R.id.epgFocusHost
            handleSelectedEpgAction(selectedEpgIndex)
        }
        epgSlot1.setOnClickListener {
            lastBannerFocusedViewId = R.id.epgFocusHost
            if (selectedEpgIndex + 1 in channelEpgPrograms.indices) {
                selectedEpgIndex++
                renderEpgSlots()
            }
            resetBannerAutoHide()
        }
    }

    private fun goLiveFromBanner() {
        val jumped = playerManager.goLive()
        updateBannerLabels()
        resetBannerAutoHide()
        showToast(if (jumped) "Switched to LIVE" else "Already LIVE")
    }

    private fun handleSelectedEpgAction(index: Int) {
        val ch = currentChannel ?: return
        val program = channelEpgPrograms.getOrNull(index)
        val nowMs = System.currentTimeMillis()
        if (program == null) {
            togglePauseFromRemote()
            return
        }
        val isAiring = nowMs in program.startMs until program.stopMs
        val isPast = program.stopMs <= nowMs
        if (isAiring) {
            if (activeCatchupRequest != null) {
                goLiveFromBanner()
            } else {
                togglePauseFromRemote()
            }
            return
        }
        if (!isPast) {
            showToast("Upcoming: ${program.title} (${epgTimeFormat.format(Date(program.startMs))})")
            resetBannerAutoHide()
            return
        }
        val jioId = ch.jioChannelId.ifBlank {
            ch.sources.firstOrNull { it.jioChannelId.isNotBlank() }?.jioChannelId.orEmpty()
        }
        val srno = program.srno
        val replayOk = jioId.isNotBlank() && settings.jioTvEnabled && settings.isJioLoggedIn &&
            EpgRepository.isReplayable(ch.isCatchup, program, nowMs) && !srno.isNullOrBlank()
        if (!replayOk) {
            // Fall back to current live programme with top-left 2-second toast
            tuneChannel(ch, preferredLangOverride(ch))
            showTopLeftToast("Sorry, this programme is not cached")
            return
        }
        val req = CatchupRequest(
            channelId = jioId,
            title = program.title,
            srno = srno!!,
            showId = program.showId.orEmpty(),
            startMs = program.startMs,
            stopMs = program.stopMs,
            showtime = program.showtime.orEmpty()
        )
        announcedCatchupReadyFor = null
        showBlankTransitionScreen()
        showToast("Loading replay: ${program.title}...")
        playerManager.playCatchup(ch, req)
        resetBannerAutoHide()
    }

    private fun togglePauseFromRemote() {
        val paused = playerManager.togglePauseResume(settings.resumeFromLive)
        updateBannerLabels()
        showToast(
            when {
                paused -> "Paused — Press OK to resume"
                settings.resumeFromLive -> "Resuming LIVE"
                else -> "Resuming"
            }
        )
    }

    private fun toggleRecording() {
        if (recorder.isRecording()) {
            recorder.stop()
            updateBannerLabels()
            return
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingRecordAfterPermission = true
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_STORAGE_PERM)
            return
        }
        val snap = playerManager.getActiveStreamSnapshot()
        if (snap == null) {
            showToast("No active channel to record")
            return
        }
        showToast("Starting recording...")
        recorder.start(snap.channel, snap.candidate)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_STORAGE_PERM && pendingRecordAfterPermission) {
            pendingRecordAfterPermission = false
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                toggleRecording()
            } else {
                showToast("Storage permission needed — please allow Files permission in App Settings")
                if (!shouldShowRequestPermissionRationale(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                    try {
                        startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", packageName, null)
                            )
                        )
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private fun setupSearchInput() {
        btnVoiceSearch.setOnClickListener { launchVoiceSearch() }
        searchEditText.setOnEditorActionListener { _, _, _ ->
            val q = searchEditText.text?.toString()?.trim().orEmpty()
            hideSoftKeyboard()
            if (q.isNotEmpty()) {
                isSearchMode = false
                openChannelList(FilterMode.Search(q), "Search: $q", fromLang = false)
            }
            true
        }
        val searchWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!isSearchMode) return
                val query = s?.toString()?.trim().orEmpty()
                if (query.isEmpty()) {
                    searchPreviewResults = emptyList()
                    menuAdapter.submitList(emptyList())
                    return
                }
                val results = repository.filterChannels(
                    channels = allChannels,
                    filterMode = FilterMode.Search(query),
                    excludedLanguages = settings.excludedLanguages,
                    favourites = settings.favourites,
                    recentNames = settings.recentlyViewed,
                    hiddenCategories = settings.hiddenCategories
                )
                searchPreviewResults = results
                val searchItems = results.take(40).map { ch ->
                    MenuItem("search_ch:${ch.normalizedName}", ch.name, iconForCategory(ch.category), "${ch.number}")
                }
                menuAdapter.submitList(searchItems)
            }
        }
        searchEditText.addTextChangedListener(searchWatcher)
        portraitSearchEditText.addTextChangedListener(searchWatcher)
        portraitSearchEditText.setOnEditorActionListener { _, _, _ ->
            val q = portraitSearchEditText.text?.toString()?.trim().orEmpty()
            hideSoftKeyboard()
            if (q.isNotEmpty()) {
                isSearchMode = false
                openChannelList(FilterMode.Search(q), "Search: $q", fromLang = false)
            }
            true
        }
    }

    private fun launchVoiceSearch() {
        if (!isSearchMode) {
            setUiState(UiState.TV_GUIDE)
            isSearchMode = true
            mainHandler.removeCallbacks(hideTvGuideRunnable)
            searchBarContainer.visibility = View.VISIBLE
            menuAdapter.submitList(emptyList())
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak channel name")
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_VOICE_SEARCH)
        } catch (_: ActivityNotFoundException) {
            showToast("Voice recognition is not available on this TV")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_VOICE_SEARCH && resultCode == RESULT_OK) {
            val matches = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotEmpty()) {
                isSearchMode = true
                leftMenuContainer.visibility = View.VISIBLE
                searchBarContainer.visibility = View.VISIBLE
                searchEditText.setText(spoken)
                searchEditText.setSelection(spoken.length)
                if (searchPreviewResults.isNotEmpty()) {
                    menuRecyclerView.post {
                        menuRecyclerView.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                    }
                }
            }
        } else if (requestCode == REQ_EXPORT_BACKUP && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            bgExecutor.execute {
                val ok = runCatching {
                    val json = settings.exportBackupJson(pretty = true)
                    contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    } ?: error("Could not open output file")
                }
                mainHandler.post {
                    if (ok.isSuccess) {
                        showToast("Backup exported (${settings.favourites.size} favourites)")
                    } else {
                        showToast("Export failed: ${ok.exceptionOrNull()?.message ?: "unknown error"}")
                    }
                }
            }
        } else if (requestCode == REQ_IMPORT_BACKUP && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            bgExecutor.execute {
                val res = runCatching {
                    val text = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: error("Could not open backup file")
                    settings.importBackupJson(text).getOrThrow()
                }
                mainHandler.post {
                    res.onSuccess { summary ->
                        applyAccentTheme(AccentStyler.parseColor(settings.accentColorHex))
                        applySubtitleStyle()
                        applyBannerButtonsVisibility()
                        reloadCatalogsQuick(forcePlaylistsNetwork = false)
                        settingsOverlay.refreshValuesIfVisible()
                        showToast("Restored ${summary.settingsCount} settings & ${summary.favouritesCount} favourites")
                    }.onFailure { err ->
                        showToast("Import failed: ${err.message ?: "invalid backup"}")
                    }
                }
            }
        }
    }

    private fun launchExportBackup() {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val filename = "livetv_backup_$stamp.json"
        try {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, filename)
            }
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_EXPORT_BACKUP)
        } catch (_: ActivityNotFoundException) {
            // Fallback for Android TV boxes without a SAF document picker
            val dir = getExternalFilesDir(null) ?: filesDir
            val outFile = File(dir, "livetv_backup.json")
            runCatching {
                outFile.writeText(settings.exportBackupJson(pretty = true), Charsets.UTF_8)
            }.onSuccess {
                showToast("Saved backup: ${outFile.absolutePath}")
            }.onFailure { err ->
                showToast("Export failed: ${err.message}")
            }
        }
    }

    private fun launchImportBackup() {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
            }
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_IMPORT_BACKUP)
        } catch (_: ActivityNotFoundException) {
            val dir = getExternalFilesDir(null) ?: filesDir
            val file = File(dir, "livetv_backup.json")
            if (!file.exists()) {
                showToast("No file picker. Use 'Paste Backup JSON' or place livetv_backup.json in ${dir.absolutePath}")
                return
            }
            runCatching {
                settings.importBackupJson(file.readText(Charsets.UTF_8)).getOrThrow()
            }.onSuccess { summary ->
                applyAccentTheme(AccentStyler.parseColor(settings.accentColorHex))
                applySubtitleStyle()
                applyBannerButtonsVisibility()
                reloadCatalogsQuick(forcePlaylistsNetwork = false)
                settingsOverlay.refreshValuesIfVisible()
                showToast("Restored ${summary.settingsCount} settings & ${summary.favouritesCount} favourites")
            }.onFailure { err ->
                showToast("Import failed: ${err.message}")
            }
        }
    }

    private fun hideSoftKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchEditText.windowToken, 0)
        imm?.hideSoftInputFromWindow(portraitSearchEditText.windowToken, 0)
    }

    private fun mergedSnapshotFile(): File = File(filesDir, "merged_fast_cache_v2.bin")

    private fun computeCatalogFingerprint(
        effectiveCncJioOn: Boolean,
        effectiveClownOn: Boolean,
        effectivePenguOn: Boolean
    ): String {
        val sb = StringBuilder(256)
        sb.append("v=8")
        sb.append("|cnc=").append(settings.cncVerseEnabled).append('/').append(effectiveCncJioOn)
        sb.append("|clown=").append(settings.clownIptvEnabled).append('/').append(effectiveClownOn)
            .append('/').append(settings.clownIptvGenre)
        sb.append("|jio=").append(settings.jioTvEnabled).append('/').append(settings.isJioLoggedIn)
            .append('/').append(settings.hideNotInPlan)
            .append('/').append(settings.notInPlanChannels.sorted().joinToString(",").hashCode())
        sb.append("|zee=").append(settings.zeeRepoEnabled)
        sb.append("|sam=").append(settings.samsungTvEnabled).append('/').append(settings.samsungRegion)
        sb.append("|xia=").append(settings.xiaomiTvEnabled).append('/').append(settings.xiaomiRegion)
        sb.append("|tcl=").append(settings.tclTvEnabled).append('/').append(settings.tclRegion)
        sb.append("|iptv=").append(settings.publicIptvEnabled).append('/').append(settings.publicIptvRegion)
        sb.append("|pengu=").append(settings.penguEnabled).append('/').append(effectivePenguOn)
            .append('/').append(settings.penguInclude24x7)
            .append('/').append(settings.penguManifestUrl.hashCode())
        val numMode = settings.channelNumbering
        sb.append("|num=").append(numMode.name)
        if (numMode == ChannelNumbering.TATA_PLAY) {
            sb.append('/').append(tataPlayNumberMap.size)
        }
        val activePl = settings.customPlaylists.filter { it.enabled }
            .joinToString(",") { "${it.id}=${it.url}" }
        sb.append("|pl=").append(activePl.hashCode())
        val cacheFiles = filesDir.listFiles()?.filter { f ->
            val n = f.name
            !n.startsWith("merged_fast_cache_") &&
                !n.endsWith(".tmp") &&
                !n.startsWith("epg_") &&
                !n.startsWith("xiaomi_epg") &&
                (n.contains("catalog") || n.contains("channel") || n.contains("guide") ||
                    n.startsWith("playlist_") || n.startsWith("stable_channel"))
        }?.sortedBy { it.name }.orEmpty()
        for (f in cacheFiles) {
            sb.append(';').append(f.name).append(':').append(f.length()).append(':').append(f.lastModified())
        }
        return sb.toString()
    }

    private fun seedLiveCncTokensFromChannels(channels: List<Channel>) {
        for (ch in channels) {
            for (src in ch.sources) {
                if (StreamResolver.sourceTier(src) == "CNCVerse" && src.addonBase.isNotBlank()) {
                    CatalogRepository.updateLatestCncTokensFromSpecs(src.addonBase, src.streams, forceUpdate = false)
                }
            }
        }
    }

    private fun loadCatalogsOnStartup() {
        val seq = sourceRefreshSeq.incrementAndGet()
        val includeZee = settings.zeeRepoEnabled
        val playlists = settings.customPlaylists
        val samsungOn = settings.samsungTvEnabled
        val samsungRegion = settings.samsungRegion
        val xiaomiOn = settings.xiaomiTvEnabled
        val xiaomiRegion = settings.xiaomiRegion
        val tclOn = settings.tclTvEnabled
        val tclRegion = settings.tclRegion
        val iptvOrgOn = settings.publicIptvEnabled
        val iptvOrgRegion = settings.publicIptvRegion
        val penguOn = settings.penguEnabled && settings.penguManifestUrl.isNotBlank()
        val penguUrl = settings.penguManifestUrl
        val pengu24x7 = settings.penguInclude24x7
        val numbering = settings.channelNumbering
        val useStb = numbering == ChannelNumbering.JIO_STB
        val useDefaultNum = numbering == ChannelNumbering.DEFAULT
        val tpMap = if (numbering == ChannelNumbering.TATA_PLAY) tataPlayNumberMap else emptyMap()
        val numMapFile = stableNumberMapFile(numbering)
        val indianXmltv = settings.jioTvEnabled || settings.cncVerseEnabled || includeZee || iptvOrgOn || penguOn
        epgRepository.setEnabledSources(
            indianXmltv = indianXmltv,
            samsung = samsungOn,
            samsungReg = samsungRegion,
            tcl = tclOn,
            tclReg = tclRegion
        )
        epgRepository.setXiaomiRegion(xiaomiRegion)
        if (!xmltvPreloadScheduled) {
            xmltvPreloadScheduled = true
            startXmltvPreload()
        }
        val hideUnavailableCnc = settings.cncHideUnavailable
        val hideUnavailableClown = settings.clownIptvHideUnavailable
        val hideUnavailablePengu = settings.penguHideUnavailable
        val cncJioOn = settings.cncVerseEnabled && settings.cncJioEnabled
        val clownOn = settings.cncVerseEnabled && settings.clownIptvEnabled
        val schemaReady = settings.catalogSchemaVersion >= 7
        bgExecutor.execute {
            val effectiveCncOn = cncJioOn && (!hideUnavailableCnc || cncReachable != false)
            val effectiveClownOn = clownOn && (!hideUnavailableClown || clownReachable != false)
            val effectivePenguOn = penguOn && (!hideUnavailablePengu || penguReachable != false)
            val preFp = computeCatalogFingerprint(effectiveCncOn, effectiveClownOn, effectivePenguOn)
            val snapChannels = if (schemaReady) {
                repository.loadMergedSnapshot(mergedSnapshotFile(), preFp)
            } else {
                null
            }
            if (snapChannels != null) {
                seedLiveCncTokensFromChannels(snapChannels)
                val zeeNeedsFreshTokens = includeZee && !ZeeRepository.hasAnyFreshToken()
                val hasExpiredCnc = cncJioOn &&
                    settings.manifestUrls.isNotEmpty() &&
                    snapChannels.any { StreamResolver.hasAnyExpiredDirectToken(it) }
                val missingEnabledCache =
                    (samsungOn && snapChannels.none { ch -> ch.sources.any { StreamResolver.sourceTier(it) == "SamsungTV+" } }) ||
                        (xiaomiOn && snapChannels.none { ch -> ch.sources.any { StreamResolver.sourceTier(it) == "XiaomiTV+" } }) ||
                        (tclOn && snapChannels.none { ch -> ch.sources.any { StreamResolver.sourceTier(it) == "TCLPlus" } }) ||
                        (iptvOrgOn && snapChannels.none { ch -> ch.sources.any { StreamResolver.sourceTier(it) == "PublicIPTV" } }) ||
                        (effectivePenguOn && snapChannels.none { ch -> ch.sources.any { StreamResolver.sourceTier(it) == "PenguPlay" } }) ||
                        (effectiveClownOn && snapChannels.none { ch -> ch.sources.any { StreamResolver.sourceTier(it) == "ClownIPTV" } }) ||
                        (playlists.any { it.enabled } && snapChannels.none { it.isCustomPlaylist || it.sources.any { s -> s.provider.startsWith("Playlist:") } })
                if (cncJioOn && hideUnavailableCnc) {
                    val cncOnly = snapChannels.filter { ch -> ch.sources.any { StreamResolver.sourceTier(it) == "CNCVerse" } }
                    scheduleCncHealthProbe(cncOnly, force = false)
                }
                if (clownOn && hideUnavailableClown) {
                    val clownOnly = snapChannels.filter { ch -> ch.sources.any { StreamResolver.sourceTier(it) == "ClownIPTV" } }
                    if (clownOnly.isNotEmpty()) scheduleClownHealthProbe(clownOnly, force = false)
                }
                if (penguOn && hideUnavailablePengu) {
                    val penguOnly = snapChannels.filter { ch -> ch.sources.any { StreamResolver.sourceTier(it) == "PenguPlay" } }
                    schedulePenguHealthProbe(penguUrl, penguOnly, force = false)
                }
                if (samsungOn) {
                    gridEpgExecutor.execute {
                        SamsungTvPlusRepository.loadChannels(filesDir, samsungRegion, forceNetwork = false, cacheOnly = true)
                        epgRepository.setInlinePrograms(SamsungTvPlusRepository.getInlineEpg())
                        mainHandler.post {
                            epgGridAttemptedKeys.clear()
                            if (uiState == UiState.CHANNEL_LIST && !isPhonePortrait()) {
                                epgGridAdapter.notifyDataSetChanged()
                            }
                            val cur = currentChannel
                            if (cur != null && channelEpgPrograms.isEmpty()) fetchEpgForChannel(cur)
                        }
                    }
                }
                if (xiaomiOn) {
                    XiaomiTvPlusRepository.preloadDiskEpg(filesDir)
                    val xiaIds = snapChannels.mapNotNull { ch ->
                        ch.jioChannelId.takeIf { it.startsWith(XiaomiTvPlusRepository.EPG_PREFIX) }
                            ?: ch.sources.firstOrNull { it.jioChannelId.startsWith(XiaomiTvPlusRepository.EPG_PREFIX) }?.jioChannelId
                    }.distinct().filter { XiaomiTvPlusRepository.getCachedEpg(it).isEmpty() }
                    if (xiaIds.isNotEmpty()) {
                        gridEpgExecutor.execute {
                            xiaIds.chunked(40).forEach { batch ->
                                runCatching { XiaomiTvPlusRepository.fetchEpgBatch(batch, xiaomiRegion) }
                            }
                        }
                    }
                }
                mainHandler.post {
                    if (seq != sourceRefreshSeq.get()) return@post
                    applyLoadedChannels(snapChannels, autoTuneIfIdle = true)
                    if (zeeNeedsFreshTokens) {
                        bgExecutor.execute { runCatching { ZeeRepository.fetchLiveTokens(filesDir) } }
                    }
                    val needsRefresh = missingEnabledCache || CatalogRepository.shouldRefresh(
                        nowMs = System.currentTimeMillis(),
                        lastSyncMs = settings.lastSyncMs,
                        interval = settings.refreshInterval,
                        hasCache = true
                    )
                    val hasAnySource = (settings.cncVerseEnabled && settings.manifestUrls.isNotEmpty()) ||
                        (settings.jioTvEnabled && settings.isJioLoggedIn) ||
                        settings.zeeRepoEnabled ||
                        samsungOn || xiaomiOn || tclOn || iptvOrgOn || penguOn ||
                        settings.customPlaylists.any { it.enabled }
                    if (needsRefresh && hasAnySource) {
                        triggerManifestRefresh(showFeedback = false, forceAll = false)
                    } else if (hasExpiredCnc) {
                        triggerManifestRefresh(showFeedback = false, forceAll = false, forceSource = "cnc")
                    }
                }
                return@execute
            }

            val pool = Executors.newFixedThreadPool(4)
            val cachedCnc: List<Channel>
            val cachedJio: List<JioChannel>
            val customChannels: List<Channel>
            val samsungChannels: List<Channel>
            val xiaomiChannels: List<Channel>
            val tclChannels: List<Channel>
            val iptvOrgChannels: List<Channel>
            val penguChannels: List<Channel>
            try {
                val cncF = pool.submit(Callable {
                    if (settings.cncVerseEnabled) repository.loadCachedCatalogs() else emptyList()
                })
                val jioF = pool.submit(Callable {
                    if (settings.jioTvEnabled || includeZee) {
                        JioApiClient.readChannelCache(filesDir, includeZee = includeZee)
                    } else emptyList()
                })
                val customF = pool.submit(Callable {
                    CustomPlaylistRepository.loadAll(filesDir, playlists, forceNetwork = false, cacheOnly = true)
                })
                val samsungF = pool.submit(Callable {
                    if (samsungOn) {
                        SamsungTvPlusRepository.loadChannels(
                            filesDir,
                            samsungRegion,
                            forceNetwork = false,
                            cacheOnly = true
                        ).also {
                            epgRepository.setInlinePrograms(SamsungTvPlusRepository.getInlineEpg())
                        }
                    } else emptyList()
                })
                val xiaomiF = pool.submit(Callable {
                    if (xiaomiOn) {
                        FastM3uSourceRepository.loadXiaomiChannels(filesDir, forceNetwork = false, region = xiaomiRegion, cacheOnly = true)
                    } else emptyList()
                })
                val tclF = pool.submit(Callable {
                    if (tclOn) {
                        FastM3uSourceRepository.loadTclChannels(filesDir, forceNetwork = false, region = tclRegion, cacheOnly = true)
                    } else emptyList()
                })
                val iptvF = pool.submit(Callable {
                    if (iptvOrgOn) {
                        PublicIptvRepository.loadChannels(filesDir, region = iptvOrgRegion, forceNetwork = false, cacheOnly = true)
                    } else emptyList()
                })
                val penguF = pool.submit(Callable {
                    if (penguOn) {
                        PenguPlayRepository.loadChannels(filesDir, penguUrl, include24x7Movies = pengu24x7, forceNetwork = false, cacheOnly = true)
                    } else emptyList()
                })
                cachedCnc = cncF.get()
                cachedJio = jioF.get()
                customChannels = customF.get()
                samsungChannels = samsungF.get()
                xiaomiChannels = xiaomiF.get()
                tclChannels = tclF.get()
                iptvOrgChannels = iptvF.get()
                penguChannels = penguF.get()
            } finally {
                pool.shutdown()
            }

            if (cncJioOn && hideUnavailableCnc && cachedCnc.isNotEmpty()) {
                scheduleCncHealthProbe(cachedCnc, force = false)
            }
            if (clownOn && hideUnavailableClown && cachedCnc.isNotEmpty()) {
                scheduleClownHealthProbe(cachedCnc, force = false)
            }
            if (penguOn && hideUnavailablePengu && penguChannels.isNotEmpty()) {
                schedulePenguHealthProbe(penguUrl, penguChannels, force = false)
            }
            if (cachedCnc.isNotEmpty()) {
                seedLiveCncTokensFromChannels(cachedCnc)
            }
            if (xiaomiChannels.isNotEmpty()) {
                val xiaIds = xiaomiChannels.mapNotNull {
                    it.jioChannelId.takeIf { id -> id.startsWith(XiaomiTvPlusRepository.EPG_PREFIX) }
                }.distinct()
                if (xiaIds.isNotEmpty()) {
                    gridEpgExecutor.execute {
                        xiaIds.chunked(40).forEach { batch ->
                            runCatching { XiaomiTvPlusRepository.fetchEpgBatch(batch, xiaomiRegion) }
                        }
                    }
                }
            }
            val zeeNeedsFreshTokens = includeZee && !ZeeRepository.hasAnyFreshToken()
            val activePenguChannels = if (effectivePenguOn) penguChannels else emptyList()
            val combined = ChannelCatalogMerger.merge(
                cncChannels = cachedCnc,
                jioChannels = cachedJio,
                isJioLoggedIn = settings.isJioLoggedIn,
                notInPlanIds = settings.notInPlanChannels,
                jioEnabled = settings.jioTvEnabled,
                cncEnabled = effectiveCncOn,
                clownEnabled = effectiveClownOn,
                zeeEnabled = includeZee,
                hideNotInPlan = settings.hideNotInPlan,
                extraChannels = samsungChannels + xiaomiChannels + tclChannels + iptvOrgChannels + activePenguChannels + customChannels,
                useStbNumbers = useStb,
                numberMapFile = numMapFile,
                tataPlayNumbers = tpMap,
                useDefaultNumbering = useDefaultNum
            )
            if (combined.isNotEmpty()) {
                repository.saveMergedSnapshot(
                    mergedSnapshotFile(),
                    computeCatalogFingerprint(effectiveCncOn, effectiveClownOn, effectivePenguOn),
                    combined
                )
            }
            val hasCache = combined.isNotEmpty()
            val hasExpiredCnc = cncJioOn &&
                settings.manifestUrls.isNotEmpty() &&
                cachedCnc.any { StreamResolver.hasAnyExpiredDirectToken(it) }
            val missingEnabledCache = (samsungOn && samsungChannels.isEmpty()) ||
                (xiaomiOn && xiaomiChannels.isEmpty()) ||
                (tclOn && tclChannels.isEmpty()) ||
                (iptvOrgOn && iptvOrgChannels.isEmpty()) ||
                (penguOn && penguChannels.isEmpty()) ||
                (playlists.any { it.enabled } && customChannels.isEmpty())
            mainHandler.post {
                if (seq != sourceRefreshSeq.get()) return@post
                applyLoadedChannels(combined, autoTuneIfIdle = true)
                if (zeeNeedsFreshTokens) {
                    bgExecutor.execute {
                        runCatching { ZeeRepository.fetchLiveTokens(filesDir) }
                    }
                }
                val needsSchemaUpdate = settings.catalogSchemaVersion < 7
                val needsRefresh = needsSchemaUpdate || missingEnabledCache || CatalogRepository.shouldRefresh(
                    nowMs = System.currentTimeMillis(),
                    lastSyncMs = settings.lastSyncMs,
                    interval = settings.refreshInterval,
                    hasCache = hasCache
                )
                val hasAnySource = (settings.cncVerseEnabled && settings.manifestUrls.isNotEmpty()) ||
                    (settings.jioTvEnabled && settings.isJioLoggedIn) ||
                    settings.zeeRepoEnabled ||
                    samsungOn || xiaomiOn || tclOn || iptvOrgOn || penguOn ||
                    settings.customPlaylists.any { it.enabled }
                if (needsRefresh && hasAnySource) {
                    triggerManifestRefresh(showFeedback = !hasCache, forceAll = false)
                } else if (hasExpiredCnc) {
                    triggerManifestRefresh(showFeedback = false, forceAll = false, forceSource = "cnc")
                }
            }
        }
    }

    private fun reloadCatalogsQuick(forcePlaylistsNetwork: Boolean) {
        val seq = sourceRefreshSeq.incrementAndGet()
        val includeZee = settings.zeeRepoEnabled
        val playlists = settings.customPlaylists
        val samsungOn = settings.samsungTvEnabled
        val samsungRegion = settings.samsungRegion
        val xiaomiOn = settings.xiaomiTvEnabled
        val xiaomiRegion = settings.xiaomiRegion
        val tclOn = settings.tclTvEnabled
        val tclRegion = settings.tclRegion
        val iptvOrgOn = settings.publicIptvEnabled
        val iptvOrgRegion = settings.publicIptvRegion
        val penguOn = settings.penguEnabled && settings.penguManifestUrl.isNotBlank()
        val penguUrl = settings.penguManifestUrl
        val pengu24x7 = settings.penguInclude24x7
        val numbering = settings.channelNumbering
        val useStb = numbering == ChannelNumbering.JIO_STB
        val useDefaultNum = numbering == ChannelNumbering.DEFAULT
        val tpMap = if (numbering == ChannelNumbering.TATA_PLAY) tataPlayNumberMap else emptyMap()
        val numMapFile = stableNumberMapFile(numbering)
        val indianXmltv = settings.jioTvEnabled || settings.cncVerseEnabled || includeZee || iptvOrgOn || penguOn
        epgRepository.setEnabledSources(
            indianXmltv = indianXmltv,
            samsung = samsungOn,
            samsungReg = samsungRegion,
            tcl = tclOn,
            tclReg = tclRegion
        )
        epgRepository.setXiaomiRegion(xiaomiRegion)
        val hideUnavailableCnc = settings.cncHideUnavailable
        val hideUnavailableClown = settings.clownIptvHideUnavailable
        val hideUnavailablePengu = settings.penguHideUnavailable
        val cncJioOn = settings.cncVerseEnabled && settings.cncJioEnabled
        val clownOn = settings.cncVerseEnabled && settings.clownIptvEnabled
        bgExecutor.execute {
            val pool = Executors.newFixedThreadPool(4)
            val cachedCnc: List<Channel>
            val cachedJio: List<JioChannel>
            val customChannels: List<Channel>
            val samsungChannels: List<Channel>
            val xiaomiChannels: List<Channel>
            val tclChannels: List<Channel>
            val iptvOrgChannels: List<Channel>
            val penguChannels: List<Channel>
            try {
                val cncF = pool.submit(Callable {
                    if (cncJioOn || clownOn) repository.loadCachedCatalogs() else emptyList()
                })
                val jioF = pool.submit(Callable {
                    if (settings.jioTvEnabled || includeZee) {
                        JioApiClient.readChannelCache(filesDir, includeZee = includeZee)
                    } else emptyList()
                })
                val customF = pool.submit(Callable {
                    CustomPlaylistRepository.loadAll(
                        filesDir,
                        playlists,
                        forceNetwork = forcePlaylistsNetwork,
                        cacheOnly = !forcePlaylistsNetwork
                    )
                })
                val samsungF = pool.submit(Callable {
                    if (samsungOn) {
                        SamsungTvPlusRepository.loadChannels(
                            filesDir,
                            samsungRegion,
                            forceNetwork = false,
                            cacheOnly = true
                        ).also {
                            epgRepository.setInlinePrograms(SamsungTvPlusRepository.getInlineEpg())
                        }
                    } else emptyList()
                })
                val xiaomiF = pool.submit(Callable {
                    if (xiaomiOn) {
                        FastM3uSourceRepository.loadXiaomiChannels(
                            filesDir,
                            forceNetwork = false,
                            region = xiaomiRegion,
                            cacheOnly = true
                        )
                    } else emptyList()
                })
                val tclF = pool.submit(Callable {
                    if (tclOn) {
                        FastM3uSourceRepository.loadTclChannels(
                            filesDir,
                            forceNetwork = false,
                            region = tclRegion,
                            cacheOnly = true
                        )
                    } else emptyList()
                })
                val iptvF = pool.submit(Callable {
                    if (iptvOrgOn) {
                        PublicIptvRepository.loadChannels(
                            filesDir,
                            region = iptvOrgRegion,
                            forceNetwork = false,
                            cacheOnly = true
                        )
                    } else emptyList()
                })
                val penguF = pool.submit(Callable {
                    if (penguOn) {
                        PenguPlayRepository.loadChannels(
                            filesDir,
                            penguUrl,
                            include24x7Movies = pengu24x7,
                            forceNetwork = false,
                            cacheOnly = true
                        )
                    } else emptyList()
                })
                cachedCnc = cncF.get()
                cachedJio = jioF.get()
                customChannels = customF.get()
                samsungChannels = samsungF.get()
                xiaomiChannels = xiaomiF.get()
                tclChannels = tclF.get()
                iptvOrgChannels = iptvF.get()
                penguChannels = penguF.get()
            } finally {
                pool.shutdown()
            }
            val effectiveCncOn = cncJioOn && (!hideUnavailableCnc || cncReachable != false)
            val effectiveClownOn = clownOn && (!hideUnavailableClown || clownReachable != false)
            val effectivePenguOn = penguOn && (!hideUnavailablePengu || penguReachable != false)
            if (cncJioOn && hideUnavailableCnc && cachedCnc.isNotEmpty()) {
                scheduleCncHealthProbe(cachedCnc, force = false)
            }
            if (clownOn && hideUnavailableClown && cachedCnc.isNotEmpty()) {
                scheduleClownHealthProbe(cachedCnc, force = false)
            }
            if (penguOn && hideUnavailablePengu && penguChannels.isNotEmpty()) {
                schedulePenguHealthProbe(penguUrl, penguChannels, force = false)
            }
            val activePenguChannels = if (effectivePenguOn) penguChannels else emptyList()
            val combined = ChannelCatalogMerger.merge(
                cncChannels = cachedCnc,
                jioChannels = cachedJio,
                isJioLoggedIn = settings.isJioLoggedIn,
                notInPlanIds = settings.notInPlanChannels,
                jioEnabled = settings.jioTvEnabled,
                cncEnabled = effectiveCncOn,
                clownEnabled = effectiveClownOn,
                zeeEnabled = includeZee,
                hideNotInPlan = settings.hideNotInPlan,
                extraChannels = samsungChannels + xiaomiChannels + tclChannels + iptvOrgChannels + activePenguChannels + customChannels,
                useStbNumbers = useStb,
                numberMapFile = numMapFile,
                tataPlayNumbers = tpMap,
                useDefaultNumbering = useDefaultNum
            )
            if (combined.isNotEmpty()) {
                repository.saveMergedSnapshot(
                    mergedSnapshotFile(),
                    computeCatalogFingerprint(effectiveCncOn, effectiveClownOn, effectivePenguOn),
                    combined
                )
            }
            mainHandler.post {
                if (seq != sourceRefreshSeq.get()) return@post
                applyLoadedChannels(combined, autoTuneIfIdle = currentChannel == null)
                settingsOverlay.refreshValuesIfVisible()
                if (forcePlaylistsNetwork) {
                    showToast("Loaded ${customChannels.size} playlist channels")
                }
            }
        }
    }

    private fun triggerManifestRefresh(
        showFeedback: Boolean,
        forceAll: Boolean = false,
        forceSource: String? = null
    ) {
        if (showFeedback) showToast("Syncing channels...")
        val seq = sourceRefreshSeq.incrementAndGet()
        val urls = settings.manifestUrls
        val loggedIn = settings.isJioLoggedIn
        val notInPlan = settings.notInPlanChannels
        val jioOn = settings.jioTvEnabled
        val cncOn = settings.cncVerseEnabled
        val zeeOn = settings.zeeRepoEnabled
        val hideNip = settings.hideNotInPlan
        val playlists = settings.customPlaylists
        val samsungOn = settings.samsungTvEnabled
        val samsungRegion = settings.samsungRegion
        val xiaomiOn = settings.xiaomiTvEnabled
        val xiaomiRegion = settings.xiaomiRegion
        val tclOn = settings.tclTvEnabled
        val tclRegion = settings.tclRegion
        val iptvOrgOn = settings.publicIptvEnabled
        val iptvOrgRegion = settings.publicIptvRegion
        val penguOn = settings.penguEnabled && settings.penguManifestUrl.isNotBlank()
        val penguUrl = settings.penguManifestUrl
        val pengu24x7 = settings.penguInclude24x7
        val numbering = settings.channelNumbering
        val useStb = numbering == ChannelNumbering.JIO_STB
        val useDefaultNum = numbering == ChannelNumbering.DEFAULT
        val tpMap = if (numbering == ChannelNumbering.TATA_PLAY) tataPlayNumberMap else emptyMap()
        val numMapFile = stableNumberMapFile(numbering)
        val shouldRefreshCnc = cncOn && urls.isNotEmpty() && (
            forceAll || forceSource == "cnc" ||
                !File(filesDir, "catalog_cache.json").exists() ||
                settings.catalogSchemaVersion < 7 ||
                CatalogRepository.shouldRefresh(
                    nowMs = System.currentTimeMillis(),
                    lastSyncMs = settings.lastSyncMs,
                    interval = settings.refreshInterval,
                    hasCache = true
                )
            )
        val clownGenre = settings.clownIptvGenre
        val cncJioOn = cncOn && settings.cncJioEnabled
        val clownOn = cncOn && settings.clownIptvEnabled
        val forceJio = forceAll || forceSource == "jio"
        val forceSamsung = forceAll || forceSource == "samsung"
        val forceXiaomi = forceAll || forceSource == "xiaomi"
        val forceTcl = forceAll || forceSource == "tcl"
        val forceIptvOrg = forceAll || forceSource == "iptvorg"
        val forcePengu = forceAll || forceSource == "pengu"
        val forceCustom = forceAll || forceSource == "custom"
        val indianXmltv = jioOn || cncOn || zeeOn || iptvOrgOn || penguOn
        epgRepository.setEnabledSources(
            indianXmltv = indianXmltv,
            samsung = samsungOn,
            samsungReg = samsungRegion,
            tcl = tclOn,
            tclReg = tclRegion
        )
        epgRepository.setXiaomiRegion(xiaomiRegion)
        val hideUnavailableCnc = settings.cncHideUnavailable
        val hideUnavailableClown = settings.clownIptvHideUnavailable
        val hideUnavailablePengu = settings.penguHideUnavailable
        bgExecutor.execute {
            val pool = Executors.newFixedThreadPool(4)
            try {
                val cncFuture = pool.submit(Callable {
                    if (shouldRefreshCnc) repository.refreshFromManifests(urls, clownGenre = clownGenre)
                    else Result.success(repository.loadCachedCatalogs())
                })
                val jioFuture = pool.submit(Callable {
                    if (jioOn || zeeOn) {
                        JioApiClient.getMobileChannelList(filesDir, forceNetwork = forceJio, includeZee = zeeOn)
                    } else Result.success(emptyList())
                })
                val customFuture = pool.submit(Callable {
                    CustomPlaylistRepository.loadAll(filesDir, playlists, forceNetwork = forceCustom)
                })
                val samsungFuture = pool.submit(Callable {
                    if (samsungOn) {
                        SamsungTvPlusRepository.loadChannels(filesDir, samsungRegion, forceNetwork = forceSamsung).also {
                            epgRepository.setInlinePrograms(SamsungTvPlusRepository.getInlineEpg())
                        }
                    } else emptyList()
                })
                val xiaomiFuture = pool.submit(Callable {
                    if (xiaomiOn) FastM3uSourceRepository.loadXiaomiChannels(filesDir, forceNetwork = forceXiaomi, region = xiaomiRegion) else emptyList()
                })
                val tclFuture = pool.submit(Callable {
                    if (tclOn) FastM3uSourceRepository.loadTclChannels(filesDir, forceNetwork = forceTcl, region = tclRegion) else emptyList()
                })
                val iptvOrgFuture = pool.submit(Callable {
                    if (iptvOrgOn) PublicIptvRepository.loadChannels(filesDir, region = iptvOrgRegion, forceNetwork = forceIptvOrg) else emptyList()
                })
                val penguFuture = pool.submit(Callable {
                    if (penguOn) PenguPlayRepository.loadChannels(filesDir, penguUrl, include24x7Movies = pengu24x7, forceNetwork = forcePengu) else emptyList()
                })

                val cncRes = cncFuture.get()
                val cncChannels = if (cncJioOn || clownOn) (cncRes.getOrNull() ?: repository.loadCachedCatalogs()) else emptyList()
                if (cncJioOn && hideUnavailableCnc && (forceAll || shouldRefreshCnc)) {
                    scheduleCncHealthProbe(cncChannels, force = forceAll)
                }
                if (clownOn && hideUnavailableClown && (forceAll || shouldRefreshCnc)) {
                    scheduleClownHealthProbe(cncChannels, force = forceAll)
                }
                val effectiveCncOn = cncJioOn && (!hideUnavailableCnc || cncReachable != false)
                val effectiveClownOn = clownOn && (!hideUnavailableClown || clownReachable != false)
                val jioRes = jioFuture.get()
                val jioChannels = if (jioOn || zeeOn) {
                    jioRes.getOrNull() ?: JioApiClient.readChannelCache(filesDir, includeZee = zeeOn)
                } else emptyList()
                val customChannels = customFuture.get()
                val samsungChannels = samsungFuture.get()
                val xiaomiChannels = xiaomiFuture.get()
                val tclChannels = tclFuture.get()
                val iptvOrgChannels = iptvOrgFuture.get()
                val penguChannels = penguFuture.get()
                if (penguOn && hideUnavailablePengu && (forceAll || forcePengu || penguReachable == null)) {
                    schedulePenguHealthProbe(penguUrl, penguChannels, force = forceAll || forcePengu)
                }
                val effectivePenguOn = penguOn && (!hideUnavailablePengu || penguReachable != false)
                val activePenguChannels = if (effectivePenguOn) penguChannels else emptyList()

                val combined = ChannelCatalogMerger.merge(
                    cncChannels = cncChannels,
                    jioChannels = jioChannels,
                    isJioLoggedIn = loggedIn,
                    notInPlanIds = notInPlan,
                    jioEnabled = jioOn,
                    cncEnabled = effectiveCncOn,
                    clownEnabled = effectiveClownOn,
                    zeeEnabled = zeeOn,
                    hideNotInPlan = hideNip,
                    extraChannels = samsungChannels + xiaomiChannels + tclChannels + iptvOrgChannels + activePenguChannels + customChannels,
                    useStbNumbers = useStb,
                    numberMapFile = numMapFile,
                    tataPlayNumbers = tpMap,
                    useDefaultNumbering = useDefaultNum
                )
                if (combined.isNotEmpty()) {
                    repository.saveMergedSnapshot(
                        mergedSnapshotFile(),
                        computeCatalogFingerprint(effectiveCncOn, effectiveClownOn, effectivePenguOn),
                        combined
                    )
                }
                if (tclOn) {
                    startXmltvPreload()
                }
                mainHandler.post {
                    if (seq != sourceRefreshSeq.get()) return@post
                    epgGridAttemptedKeys.clear()
                    if (forceAll || shouldRefreshCnc || settings.lastSyncMs == 0L) {
                        settings.lastSyncMs = System.currentTimeMillis()
                    }
                    settings.catalogSchemaVersion = 7
                    applyLoadedChannels(combined, autoTuneIfIdle = currentChannel == null)
                    settingsOverlay.refreshValuesIfVisible()
                    if (combined.isNotEmpty()) {
                        if (showFeedback) showToast("Synced ${combined.size} channels")
                    } else {
                        val err = cncRes.exceptionOrNull() ?: jioRes.exceptionOrNull()
                        if (showFeedback) showToast(err?.message ?: "No channels active — enable a source")
                    }
                }
            } finally {
                pool.shutdown()
            }
        }
    }

    private fun scheduleCncHealthProbe(cncChannels: List<Channel>, force: Boolean) {
        if (!settings.cncVerseEnabled || !settings.cncJioEnabled || !settings.cncHideUnavailable) return
        val now = System.currentTimeMillis()
        val ttl = if (cncReachable == false) CNC_RETRY_TTL_MS else CNC_PROBE_TTL_MS
        if (!force && cncReachable != null && (now - cncLastProbeMs) < ttl) return
        if (!cncProbeInFlight.compareAndSet(false, true)) return
        val prev = cncReachable
        gridEpgExecutor.execute {
            try {
                val ok = StreamResolver.probeCncVerseReachable(cncChannels)
                android.util.Log.i("CncProbe", "jioTvPlus reachable=$ok prev=$prev channels=${cncChannels.size}")
                cncReachable = ok
                cncLastProbeMs = System.currentTimeMillis()
                mainHandler.post {
                    settingsOverlay.refreshValuesIfVisible()
                    if (prev != ok) {
                        reloadCatalogsQuick(forcePlaylistsNetwork = false)
                    }
                }
            } finally {
                cncProbeInFlight.set(false)
            }
        }
    }

    private fun scheduleClownHealthProbe(cncChannels: List<Channel>, force: Boolean) {
        if (!settings.cncVerseEnabled || !settings.clownIptvEnabled || !settings.clownIptvHideUnavailable) return
        val now = System.currentTimeMillis()
        val ttl = if (clownReachable == false) CNC_RETRY_TTL_MS else CNC_PROBE_TTL_MS
        if (!force && clownReachable != null && (now - clownLastProbeMs) < ttl) return
        if (!clownProbeInFlight.compareAndSet(false, true)) return
        val prev = clownReachable
        gridEpgExecutor.execute {
            try {
                val ok = StreamResolver.probeClownIptvReachable(cncChannels)
                android.util.Log.i("CncProbe", "clownIptv reachable=$ok prev=$prev")
                clownReachable = ok
                clownLastProbeMs = System.currentTimeMillis()
                mainHandler.post {
                    settingsOverlay.refreshValuesIfVisible()
                    if (prev != ok) {
                        reloadCatalogsQuick(forcePlaylistsNetwork = false)
                    }
                }
            } finally {
                clownProbeInFlight.set(false)
            }
        }
    }

    private fun schedulePenguHealthProbe(manifestOrToken: String, penguChannels: List<Channel>, force: Boolean) {
        if (!settings.penguEnabled || manifestOrToken.isBlank() || !settings.penguHideUnavailable) return
        val now = System.currentTimeMillis()
        val ttl = if (penguReachable == false) CNC_RETRY_TTL_MS else CNC_PROBE_TTL_MS
        if (!force && penguReachable != null && (now - penguLastProbeMs) < ttl) return
        if (!penguProbeInFlight.compareAndSet(false, true)) return
        val prev = penguReachable
        val sampleIds = penguChannels.asSequence()
            .flatMap { it.sources.asSequence() }
            .filter { it.provider == PenguPlayRepository.PROVIDER_PENGU }
            .map { it.jioChannelId.ifBlank { it.rawCncId } }
            .filter { it.isNotBlank() }
            .distinct()
            .take(3)
            .toList()
        gridEpgExecutor.execute {
            try {
                val ok = PenguPlayRepository.probeReachable(manifestOrToken, sampleIds)
                android.util.Log.i("PenguProbe", "reachable=$ok prev=$prev samples=${sampleIds.size}")
                penguReachable = ok
                penguLastProbeMs = System.currentTimeMillis()
                mainHandler.post {
                    settingsOverlay.refreshValuesIfVisible()
                    if (prev != ok) {
                        reloadCatalogsQuick(forcePlaylistsNetwork = false)
                    }
                }
            } finally {
                penguProbeInFlight.set(false)
            }
        }
    }

    private fun applyLoadedChannels(channels: List<Channel>, autoTuneIfIdle: Boolean) {
        allChannels = channels
        initialCatalogLoadComplete = true
        if (!xmltvPreloadScheduled) {
            xmltvPreloadScheduled = true
            startXmltvPreload()
        }
        val freshCategories = repository.buildCategories(
            channels = allChannels,
            excludedLanguages = settings.excludedLanguages,
            hiddenCategories = settings.hiddenCategories,
            categoryOrder = settings.categoryOrder
        )
        settings.cachedCategories = freshCategories

        var filtered = repository.filterChannels(
            channels = allChannels,
            filterMode = activeFilterMode,
            excludedLanguages = settings.excludedLanguages,
            favourites = settings.favourites,
            recentNames = settings.recentlyViewed,
            hiddenCategories = settings.hiddenCategories
        )
        if (filtered.isEmpty() && allChannels.isNotEmpty() && activeFilterMode !is FilterMode.All) {
            activeFilterMode = FilterMode.All
            activeFilterLabel = "All Channels"
            filtered = repository.filterChannels(
                channels = allChannels,
                filterMode = activeFilterMode,
                excludedLanguages = settings.excludedLanguages,
                favourites = settings.favourites,
                recentNames = settings.recentlyViewed,
                hiddenCategories = settings.hiddenCategories
            )
        }
        activeZapList = filtered
        channelListHeader.text = activeFilterLabel

        if ((uiState == UiState.TV_GUIDE && !isSearchMode) || isPhonePortrait()) {
            val hadFocus = menuRecyclerView.focusedChild != null
            if (uiState != UiState.CHANNEL_LIST && uiState != UiState.LANGUAGE_PICKER) {
                renderTvGuideMenu()
                if (!hadFocus && !isPhonePortrait()) {
                    scrollMenuToTopAndFocusFirst()
                }
            }
        }
        if (uiState == UiState.CHANNEL_LIST) {
            if (isPhonePortrait()) {
                channelAdapter.submit(activeZapList, currentChannel?.normalizedName, settings.favourites)
            } else {
                val curRow = epgGridAdapter.getSelectedRow().coerceIn(0, (activeZapList.size - 1).coerceAtLeast(0))
                epgGridAdapter.submit(activeZapList, currentChannel?.normalizedName, epgGridAdapter.getWindowStartMs(), curRow)
                renderEpgTimeRuler()
            }
        }
        if (allChannels.isNotEmpty()) {
            bgExecutor.execute {
                TvLauncherBridge.syncFavouritesChannel(this, isTvDevice, allChannels, settings.favourites)
            }
        }
        val deepKey = pendingDeepLinkChannelKey
        if (deepKey != null && allChannels.isNotEmpty()) {
            val deepMatch = allChannels.firstOrNull { it.normalizedName == deepKey }
            if (deepMatch != null) {
                pendingDeepLinkChannelKey = null
                tuneChannel(deepMatch, preferredLangOverride(deepMatch))
                setUiState(UiState.FULLSCREEN)
                return
            }
        }
        val visibleChannels = ChannelZapNavigator.visiblePool(activeZapList, allChannels, settings.excludedLanguages)
        if (autoTuneIfIdle && settings.hasCompletedSetup && currentChannel == null && visibleChannels.isNotEmpty()) {
            val lastName = settings.lastChannelNormalizedName
            val initial = visibleChannels.firstOrNull { it.normalizedName == lastName } ?: visibleChannels.first()
            tuneChannel(initial, preferredLangOverride(initial))
        }
        val deferred = pendingOpenRequest
        if (deferred != null && allChannels.isNotEmpty() &&
            uiState != UiState.SETTINGS && uiState != UiState.SETUP && uiState != UiState.DONATE
        ) {
            pendingOpenRequest = null
            openChannelList(deferred.first, deferred.second, deferred.third)
        }
    }

    private fun renderTvGuideMenu() {
        isSearchMode = false
        menuBackIcon.visibility = View.GONE
        menuHeaderTitle.text = "TV Guide"
        menuSubtitle.visibility = View.GONE
        searchBarContainer.visibility = View.GONE
        portraitBackIcon.visibility = View.GONE
        portraitHeaderTitle.text = "TV Guide"
        portraitSearchContainer.visibility = View.GONE

        val categories = if (allChannels.isNotEmpty()) {
            repository.buildCategories(
                channels = allChannels,
                excludedLanguages = settings.excludedLanguages,
                hiddenCategories = settings.hiddenCategories,
                categoryOrder = settings.categoryOrder
            ).also {
                if (it.isNotEmpty()) settings.cachedCategories = it
            }
        } else {
            settings.cachedCategories.filterNot { it in settings.hiddenCategories }
        }
        val items = ChannelZapNavigator.buildTvGuideIds(categories).map { key ->
            when (key) {
                "recent" -> MenuItem(key, "Recently Viewed", R.drawable.ic_recent)
                "all" -> MenuItem(key, "All", R.drawable.ic_all)
                "search" -> MenuItem(key, "Search", R.drawable.ic_search)
                "fav" -> MenuItem(key, "My Favourites", R.drawable.ic_heart)
                "hd" -> MenuItem(key, "HD Channels", R.drawable.ic_hd)
                "settings" -> MenuItem(key, "Settings", R.drawable.ic_settings)
                else -> {
                    val cat = key.removePrefix("cat:")
                    MenuItem(key, cat, iconForCategory(cat))
                }
            }
        }
        menuAdapter.submitList(items)
    }

    private fun renderLanguageMenu(category: String) {
        isSearchMode = false
        selectedCategory = category
        menuBackIcon.visibility = View.VISIBLE
        menuHeaderTitle.text = category
        menuSubtitle.visibility = View.VISIBLE
        searchBarContainer.visibility = View.GONE
        portraitBackIcon.visibility = View.VISIBLE
        portraitHeaderTitle.text = "$category · Language"
        portraitSearchContainer.visibility = View.GONE

        val langs = repository.buildLanguagesForCategory(
            allChannels,
            category,
            settings.excludedLanguages,
            hiddenCategories = settings.hiddenCategories
        )
        val items = ArrayList<MenuItem>(langs.size + 1)
        items.add(MenuItem("lang:All", "All Languages", R.drawable.ic_all))
        for (lang in langs) {
            items.add(MenuItem("lang:$lang", lang, R.drawable.ic_category))
        }
        menuAdapter.submitList(items)
    }

    private fun scrollMenuToTopAndFocusFirst() {
        val lm = menuRecyclerView.layoutManager as? LinearLayoutManager
        lm?.scrollToPositionWithOffset(0, 0)
        menuRecyclerView.post {
            if (uiState == UiState.TV_GUIDE || uiState == UiState.LANGUAGE_PICKER) {
                menuRecyclerView.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
            }
        }
    }

    private fun onMenuItemSelected(item: MenuItem) {
        when {
            item.id == "recent" -> openChannelList(FilterMode.RecentlyViewed, "Recently Viewed", fromLang = false)
            item.id == "all" -> openChannelList(FilterMode.All, "All Channels", fromLang = false)
            item.id == "fav" -> openChannelList(FilterMode.Favourites, "My Favourites", fromLang = false)
            item.id == "hd" -> openChannelList(FilterMode.HdChannels, "HD Channels", fromLang = false)
            item.id == "search" -> {
                isSearchMode = true
                mainHandler.removeCallbacks(hideTvGuideRunnable)
                searchBarContainer.visibility = View.VISIBLE
                portraitSearchContainer.visibility = View.VISIBLE
                menuAdapter.submitList(emptyList())
                if (isPhonePortrait()) {
                    portraitSearchEditText.setText("")
                    portraitSearchEditText.requestFocus()
                } else {
                    searchEditText.setText("")
                    searchEditText.requestFocus()
                }
            }
            item.id.startsWith("search_ch:") -> {
                val norm = item.id.removePrefix("search_ch:")
                val ch = searchPreviewResults.firstOrNull { it.normalizedName == norm }
                    ?: allChannels.firstOrNull { it.normalizedName == norm }
                hideSoftKeyboard()
                if (ch != null) {
                    val q = if (isPhonePortrait()) {
                        portraitSearchEditText.text?.toString()?.trim().orEmpty()
                    } else {
                        searchEditText.text?.toString()?.trim().orEmpty()
                    }
                    if (q.isNotEmpty()) {
                        activeFilterMode = FilterMode.Search(q)
                        activeFilterLabel = "Search: $q"
                        activeZapList = searchPreviewResults
                    }
                    isSearchMode = false
                    tuneChannel(ch, preferredLangOverride(ch))
                    if (!isPhonePortrait()) {
                        setUiState(UiState.BANNER)
                    }
                }
            }
            item.id == "settings" -> setUiState(UiState.SETTINGS)
            item.id.startsWith("cat:") -> {
                val category = item.id.removePrefix("cat:")
                if (settings.noLanguageFilterMode) {
                    openChannelList(
                        FilterMode.Category(category, language = null),
                        category,
                        fromLang = false
                    )
                } else {
                    selectedCategory = category
                    setUiState(UiState.LANGUAGE_PICKER)
                }
            }
            item.id.startsWith("lang:") -> {
                val lang = item.id.removePrefix("lang:")
                val cat = selectedCategory ?: return
                val mode = FilterMode.Category(cat, if (lang == "All") null else lang)
                val label = if (lang == "All") cat else "$cat • $lang"
                openChannelList(mode, label, fromLang = true)
            }
        }
    }

    private fun openChannelList(mode: FilterMode, label: String, fromLang: Boolean) {
        if (!initialCatalogLoadComplete && allChannels.isEmpty()) {
            pendingOpenRequest = Triple(mode, label, fromLang)
            showToast("Loading channels...")
            return
        }
        pendingOpenRequest = null
        val list = repository.filterChannels(
            channels = allChannels,
            filterMode = mode,
            excludedLanguages = settings.excludedLanguages,
            favourites = settings.favourites,
            recentNames = settings.recentlyViewed,
            hiddenCategories = settings.hiddenCategories
        )
        if (list.isEmpty()) {
            showToast("No channels in $label")
            return
        }
        activeFilterMode = mode
        activeFilterLabel = label
        activeZapList = list
        cameFromLanguagePicker = fromLang
        channelListHeader.text = label
        portraitBackIcon.visibility = View.VISIBLE
        portraitHeaderTitle.text = label
        portraitSearchContainer.visibility = View.GONE
        channelAdapter.submit(list, currentChannel?.normalizedName, settings.favourites)
        startXmltvPreload()
        setUiState(UiState.CHANNEL_LIST)
    }

    private fun startXmltvPreload() {
        if (isFinishing || isDestroyed) return
        xmltvExecutor.execute {
            epgRepository.preloadXmltv {
                mainHandler.post {
                    epgGridAttemptedKeys.clear()
                    if (uiState == UiState.CHANNEL_LIST && !isPhonePortrait()) {
                        epgGridAdapter.notifyDataSetChanged()
                    }
                    val cur = currentChannel
                    if (cur != null && channelEpgPrograms.isEmpty()) {
                        fetchEpgForChannel(cur)
                    }
                }
            }
        }
    }

    private fun onFiltersUpdated() {
        if (uiState == UiState.TV_GUIDE) renderTvGuideMenu()
        activeZapList = repository.filterChannels(
            channels = allChannels,
            filterMode = activeFilterMode,
            excludedLanguages = settings.excludedLanguages,
            favourites = settings.favourites,
            recentNames = settings.recentlyViewed,
            hiddenCategories = settings.hiddenCategories
        )
    }

    private fun requestEpgForGrid(ch: Channel) {
        val now = JioClock.nowMs()
        if ((now - epgGridAttemptedResetMs) > 10L * 60_000L) {
            epgGridAttemptedKeys.clear()
            epgGridAttemptedResetMs = now
        }
        val jioId = ch.jioChannelId.ifBlank {
            ch.sources.firstOrNull { it.jioChannelId.isNotBlank() }?.jioChannelId.orEmpty()
        }
        val attemptKey = "${ch.normalizedName}|$jioId|${EpgRepository.istDay(now)}"
        if (!epgGridAttemptedKeys.add(attemptKey)) return
        val preferNative = jioId.isNotBlank() && jioId.all { it.isDigit() }
        gridEpgExecutor.execute {
            val (programs, _) = epgRepository.getDayProgramsForChannel(
                jioChannelId = jioId,
                channelName = ch.name,
                preferNativeJio = preferNative,
                allowXmltvLoad = false
            )
            if (programs.isNotEmpty()) {
                mainHandler.post {
                    epgGridAdapter.notifyChannelProgramsUpdated(ch.normalizedName)
                }
            }
        }
    }

    private fun onEpgGridCellClick(ch: Channel, prog: EpgProgram?) {
        val nowMs = System.currentTimeMillis()
        if (prog != null && prog.stopMs <= nowMs) {
            val jioId = ch.jioChannelId.ifBlank {
                ch.sources.firstOrNull { it.jioChannelId.isNotBlank() }?.jioChannelId.orEmpty()
            }
            if (jioId.isNotBlank() && settings.jioTvEnabled && settings.isJioLoggedIn &&
                EpgRepository.isReplayable(ch.isCatchup, prog, nowMs) && !prog.srno.isNullOrBlank()
            ) {
                currentChannel = ch
                sourceStatusLabel = ""
                settings.recordRecentlyViewed(ch.normalizedName)
                channelAdapter.updateState(ch.normalizedName, settings.favourites)
                val req = CatchupRequest(
                    channelId = jioId,
                    title = prog.title,
                    srno = prog.srno,
                    showId = prog.showId.orEmpty(),
                    startMs = prog.startMs,
                    stopMs = prog.stopMs,
                    showtime = prog.showtime.orEmpty()
                )
                announcedCatchupReadyFor = null
                showBlankTransitionScreen()
                showToast("Loading replay: ${prog.title}...")
                playerManager.playCatchup(ch, req)
                fetchEpgForChannel(ch)
                setUiState(UiState.BANNER)
                return
            }
            // Past programme is not cached: play current live programme and notify top-left for 2s
            tuneChannel(ch, preferredLangOverride(ch))
            if (!isPhonePortrait()) {
                setUiState(UiState.BANNER)
            }
            showTopLeftToast("Sorry, this programme is not cached")
            return
        }
        tuneChannel(ch, preferredLangOverride(ch))
        if (!isPhonePortrait()) {
            setUiState(UiState.BANNER)
        }
    }

    private fun renderEpgTimeRuler() {
        val winStart = epgGridAdapter.getWindowStartMs()
        val nowMs = JioClock.nowMs()
        val dayMs = 24L * 60L * 60L * 1000L
        val todayIdx = (nowMs + java.util.TimeZone.getDefault().getOffset(nowMs)) / dayMs
        val winDayIdx = (winStart + java.util.TimeZone.getDefault().getOffset(winStart)) / dayMs
        epgGridDayLabel.text = when (winDayIdx - todayIdx) {
            0L -> "Today"
            -1L -> "Yesterday"
            1L -> "Tomorrow"
            else -> epgGridDayFormat.format(Date(winStart))
        }

        epgGridTimeRuler.removeAllViews()
        val slotMs = 30L * 60L * 1000L
        val d = resources.displayMetrics.density
        val slotCount = (EpgGridAdapter.WINDOW_DURATION_MS / slotMs).toInt()
        for (i in 0 until slotCount) {
            val t = winStart + i * slotMs
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            }
            val tick = View(this).apply {
                setBackgroundColor(Color.parseColor("#66FFFFFF"))
                layoutParams = LinearLayout.LayoutParams((1f * d).roundToInt().coerceAtLeast(1), (12f * d).roundToInt())
            }
            val label = TextView(this).apply {
                text = epgTimeFormat.format(Date(t))
                textSize = 11.5f
                setTextColor(Color.parseColor("#D9FFFFFF"))
                maxLines = 1
                setPadding((6f * d).roundToInt(), 0, 0, 0)
            }
            cell.addView(tick)
            cell.addView(label)
            epgGridTimeRuler.addView(cell)
        }
        updateEpgNowLine()
    }

    private fun updateEpgNowLine() {
        val winStart = epgGridAdapter.getWindowStartMs()
        val winEnd = epgGridAdapter.getWindowEndMs()
        val nowMs = JioClock.nowMs()
        if (nowMs !in winStart..winEnd) {
            epgNowLine.visibility = View.GONE
            return
        }
        epgNowLine.visibility = View.VISIBLE
        val frac = (nowMs - winStart).toFloat() / EpgGridAdapter.WINDOW_DURATION_MS.toFloat()
        epgNowLineHost.post {
            val w = epgNowLineHost.width
            if (w > 0) {
                val lp = epgNowLine.layoutParams as FrameLayout.LayoutParams
                val targetMargin = (w * frac).roundToInt().coerceIn(0, (w - lp.width).coerceAtLeast(0))
                if (lp.leftMargin != targetMargin) {
                    lp.leftMargin = targetMargin
                    epgNowLine.layoutParams = lp
                }
            }
        }
    }

    private fun tuneChannel(channel: Channel, preferredLanguage: String?) {
        currentChannel = channel
        sourceStatusLabel = ""
        channelEpgPrograms = emptyList()
        channelEpgFromNative = false
        selectedEpgIndex = 0
        activeCatchupRequest = null
        announcedCatchupReadyFor = null
        currentEpgChannelKey = ""
        showBlankTransitionScreen()
        settings.recordRecentlyViewed(channel.normalizedName)
        bgExecutor.execute {
            TvLauncherBridge.pushWatchNext(this, isTvDevice, channel)
        }
        channelAdapter.updateState(channel.normalizedName, settings.favourites)
        updateBannerLabels()
        fetchEpgForChannel(channel)
        val rememberedProvider = settings.getPreferredSource(channel.normalizedName)
        playerManager.playChannel(
            channel = channel,
            preferredProvider = rememberedProvider,
            preferredLanguageName = preferredLanguage,
            defaultMaxHeight = settings.defaultQualityHeight,
            preferredLanguageOrder = preferredLangPriorityOrder(channel)
        )
    }

    private fun syncBannerEpgSelectionToNow(nowMs: Long = JioClock.nowMs()) {
        if (channelEpgPrograms.isEmpty()) return
        val liveIdx = EpgRepository.resolveLiveOrUpcomingIndex(channelEpgPrograms, nowMs)
        selectedEpgIndex = liveIdx ?: -1
    }

    private fun fetchEpgForChannel(channel: Channel) {
        val jioId = channel.jioChannelId.ifBlank {
            channel.sources.firstOrNull { it.jioChannelId.isNotBlank() }?.jioChannelId.orEmpty()
        }
        val key = "${channel.normalizedName}|$jioId"
        val nowMs = JioClock.nowMs()
        val hasUpcomingMargin = EpgRepository.hasActiveOrUpcomingCoverage(
            channelEpgPrograms,
            nowMs,
            minFutureMarginMs = 30L * 60_000L
        )
        if (currentEpgChannelKey == key && channelEpgPrograms.isNotEmpty() && hasUpcomingMargin) {
            syncBannerEpgSelectionToNow(nowMs)
            renderEpgSlots()
            return
        }
        currentEpgChannelKey = key

        // 1. Show cached in-memory / disk / XMLTV guide immediately only if it still covers now/future;
        //    never display stale yesterday programmes as currently airing.
        val cached = epgRepository.getCachedPrograms(jioId, channel.name, nowMs)
        val cachedIdx = EpgRepository.resolveLiveOrUpcomingIndex(cached, nowMs)
        if (cachedIdx != null) {
            channelEpgPrograms = cached
            selectedEpgIndex = cachedIdx
            renderEpgSlots()
        }

        // 2. Refresh on dedicated high-priority executor (JioTV native EPG endpoint works without Jio login too)
        val preferNative = jioId.isNotBlank() && jioId.all { it.isDigit() }
        bannerEpgExecutor.execute {
            val fetchNowMs = JioClock.nowMs()
            val (programs, fromNative) = epgRepository.getDayProgramsForChannel(
                jioChannelId = jioId,
                channelName = channel.name,
                preferNativeJio = preferNative,
                nowMs = fetchNowMs
            )
            if (programs.isEmpty()) return@execute
            val applyNowMs = JioClock.nowMs()
            val curIdx = EpgRepository.resolveLiveOrUpcomingIndex(programs, applyNowMs)
            mainHandler.post {
                if (currentChannel?.normalizedName == channel.normalizedName) {
                    channelEpgPrograms = programs
                    channelEpgFromNative = fromNative
                    selectedEpgIndex = curIdx ?: -1
                    renderEpgSlots()
                }
            }
        }
    }

    private fun showChannelInfoDialog(ch: Channel) {
        val snap = playerManager.getActiveStreamSnapshot()?.takeIf { it.channel.normalizedName == ch.normalizedName }
        val activeCand = snap?.candidate
        val jioId = ch.jioChannelId.ifBlank {
            ch.sources.firstOrNull { it.jioChannelId.isNotBlank() }?.jioChannelId.orEmpty()
        }
        val planStatus = when {
            ch.sources.any {
                it.provider == SamsungTvPlusRepository.PROVIDER_SAMSUNG ||
                    it.provider == FastM3uSourceRepository.PROVIDER_XIAOMI ||
                    it.provider == FastM3uSourceRepository.PROVIDER_TCL
            } -> "Free FAST"
            ch.isCustomPlaylist -> "Own Playlist"
            jioId.isNotBlank() && jioId in settings.notInPlanChannels -> "Not in Jio plan"
            ch.businessType.equals("premium", true) -> "Premium"
            jioId.isNotBlank() -> "JioTV linked"
            else -> "Addon / Third-party"
        }

        val primaryCopyUrl = activeCand?.url?.takeIf { it.isNotBlank() }
            ?: ch.sources.firstNotNullOfOrNull { s -> s.streams.firstOrNull()?.url?.takeIf { it.isNotBlank() } }
            .orEmpty()

        val sb = StringBuilder()
        sb.appendLine("Channel: #${ch.number} ${ch.name}")
        sb.appendLine("Category: ${ch.category}")
        sb.appendLine("Languages: ${ch.languages.joinToString(", ")}")
        val resSuffix = if (snap != null && videoWidth > 0 && videoHeight > 0) " · ${videoWidth}x${videoHeight}" else ""
        sb.appendLine("Quality: ${if (snap != null) playerManager.currentSelectedHeightLabel() else if (ch.isHd) "HD" else "SD"}$resSuffix")
        sb.appendLine("HD: ${if (ch.isHd) "Yes" else "No"} · Catch-up: ${if (ch.isCatchup) "Yes" else "No"}")
        sb.appendLine("Plan Status: $planStatus")
        if (jioId.isNotBlank()) {
            when {
                jioId.startsWith(XiaomiTvPlusRepository.EPG_PREFIX) ->
                    sb.appendLine("Xiaomi TV+ ID: ${jioId.removePrefix(XiaomiTvPlusRepository.EPG_PREFIX)}")
                jioId.startsWith(TclChannelRepository.ID_PREFIX) ->
                    sb.appendLine("TCL Video ID: ${jioId.removePrefix(TclChannelRepository.ID_PREFIX)}")
                jioId.startsWith("sam:") ->
                    sb.appendLine("Samsung TV+ ID: ${jioId.removePrefix("sam:")}")
                else ->
                    sb.appendLine("Jio Channel ID: $jioId")
            }
        }
        val nowMs = JioClock.nowMs()
        val epgProgs = if (currentChannel?.normalizedName == ch.normalizedName && channelEpgPrograms.isNotEmpty()) {
            channelEpgPrograms
        } else {
            epgRepository.getCachedPrograms(jioId, ch.name, nowMs)
        }
        val curProg = epgProgs.firstOrNull { nowMs in it.startMs until it.stopMs }
        val nxtProg = epgProgs.firstOrNull { it.startMs > nowMs }
        if (curProg != null) {
            sb.appendLine("Now: ${curProg.title} (${epgTimeFormat.format(Date(curProg.startMs))} - ${epgTimeFormat.format(Date(curProg.stopMs))})")
        }
        if (nxtProg != null) {
            sb.appendLine("Next: ${nxtProg.title} (${epgTimeFormat.format(Date(nxtProg.startMs))} - ${epgTimeFormat.format(Date(nxtProg.stopMs))})")
        }
        if (ch.poster.isNotBlank()) sb.appendLine("Logo: ${ch.poster}")

        if (activeCand != null) {
            val fmt = when (activeCand) {
                is PlaybackCandidate.DirectDashClearKey -> "DASH (ClearKey DRM)"
                is PlaybackCandidate.DirectDashWidevine -> "DASH (Widevine DRM)"
                is PlaybackCandidate.DirectHls -> if (activeCand.url.contains(".ts", true)) "MPEG-TS / HLS" else "HLS (.m3u8)"
                is PlaybackCandidate.BridgeProxyHls -> "HLS Proxy (Bridge)"
                is PlaybackCandidate.JioAuthLazy -> "JioTV Live (dynamic)"
                is PlaybackCandidate.ZeeAuthLazy -> "ZeeRepo (dynamic)"
                is PlaybackCandidate.PenguAuthLazy -> "PenguPlay (dynamic)"
            }
            sb.appendLine("\n--- ACTIVE STREAM ---")
            sb.appendLine("Provider: ${activeCand.provider}")
            sb.appendLine("Format: $fmt")
            if (activeCand.url.isNotBlank()) sb.appendLine("URL: ${activeCand.url}")
            if (activeCand.userAgent.isNotBlank()) sb.appendLine("User-Agent: ${activeCand.userAgent}")
            if (activeCand.cookie.isNotBlank()) sb.appendLine("Cookie: ${activeCand.cookie.take(120)}")
            if (activeCand.headers.isNotEmpty()) sb.appendLine("Headers: ${activeCand.headers}")
            if (activeCand is PlaybackCandidate.DirectDashClearKey) {
                sb.appendLine("DRM: ClearKey (${if (activeCand.jwkJson.isNotBlank()) "Inline JWK" else activeCand.licenseUrl})")
            } else if (activeCand is PlaybackCandidate.DirectDashWidevine) {
                sb.appendLine("DRM: Widevine (${activeCand.licenseUrl})")
            }
        }

        sb.appendLine("\n--- SOURCES (${ch.sources.size}) ---")
        ch.sources.forEachIndexed { idx, src ->
            sb.appendLine("${idx + 1}. ${src.provider}" +
                (if (src.languageTag.isNotBlank()) " [${src.languageTag}]" else "") +
                (if (src.jioChannelId.isNotBlank()) " (JioID: ${src.jioChannelId})" else ""))
            if (src.rawCncId.isNotBlank()) sb.appendLine("   Addon ID: ${src.rawCncId}")
            if (src.addonBase.isNotBlank()) sb.appendLine("   Addon Base: ${src.addonBase}")
            if (src.streams.isEmpty()) {
                sb.appendLine("   Stream: Dynamic / resolved at play time")
            } else {
                src.streams.forEachIndexed { sIdx, sp ->
                    val ext = when {
                        sp.url.contains(".mpd", true) -> "DASH (.mpd)"
                        sp.url.contains(".m3u8", true) -> "HLS (.m3u8)"
                        sp.url.contains(".ts", true) -> "MPEG-TS (.ts)"
                        else -> "Stream"
                    }
                    val drm = when {
                        sp.drmKeys.isNotEmpty() || (sp.key.isNotBlank() && sp.keyId.isNotBlank()) -> "ClearKey (inline)"
                        sp.licenseUrl.startsWith("jwk:") -> "ClearKey (JWK)"
                        sp.licenseUrl.isNotBlank() -> sp.licenseUrl
                        else -> "None"
                    }
                    sb.appendLine("   [${sIdx + 1}] $ext: ${sp.url}")
                    sb.appendLine("       DRM/License: $drm")
                    if (sp.userAgent.isNotBlank()) sb.appendLine("       UA: ${sp.userAgent}")
                    if (sp.cookie.isNotBlank()) sb.appendLine("       Cookie: ${sp.cookie.take(100)}")
                    if (sp.headers.isNotEmpty()) sb.appendLine("       Headers: ${sp.headers}")
                }
            }
        }

        val infoText = sb.toString().trim()
        val d = resources.displayMetrics.density
        val pad = (18f * d).roundToInt()
        val smallPad = (12f * d).roundToInt()
        val dialogBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 16f * d
            setColor(Color.parseColor("#F5101620"))
            setStroke((1f * d).roundToInt(), Color.parseColor("#33FFFFFF"))
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = dialogBg
            setPadding(pad, pad, pad, smallPad)
        }

        val titleView = TextView(this).apply {
            text = "${ch.number}. ${ch.name}"
            setTextColor(Color.WHITE)
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, 0, 0, (10f * d).roundToInt())
        }
        container.addView(
            titleView,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        val dividerTop = View(this).apply { setBackgroundColor(Color.parseColor("#26FFFFFF")) }
        container.addView(dividerTop, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (1f * d).roundToInt().coerceAtLeast(1)))

        val scrollId = View.generateViewId()
        val infoView = TextView(this).apply {
            text = infoText
            setTextColor(Color.parseColor("#E6FFFFFF"))
            textSize = 12.5f
            setLineSpacing(2f * d, 1.15f)
            setTextIsSelectable(!isTvDevice)
            setPadding(smallPad, smallPad, smallPad, smallPad)
        }

        val scrollNormalBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 10f * d
            setColor(Color.parseColor("#40000000"))
            setStroke((1f * d).roundToInt(), Color.parseColor("#1AFFFFFF"))
        }
        val scrollFocusedBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 10f * d
            setColor(Color.parseColor("#55000000"))
            setStroke((2f * d).roundToInt().coerceAtLeast(2), currentAccentColor)
        }

        val scrollStepPx = (96f * d).roundToInt()
        val scroll = ScrollView(this).apply {
            id = scrollId
            background = scrollNormalBg
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = false
            isFocusable = true
            isFocusableInTouchMode = true
            if (isTvDevice) {
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            }
            addView(
                infoView,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
            )
            setOnFocusChangeListener { _, hasFocus ->
                background = if (hasFocus) scrollFocusedBg else scrollNormalBg
            }
            setOnKeyListener { v, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                val sv = v as ScrollView
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (sv.canScrollVertically(1)) {
                            sv.smoothScrollBy(0, scrollStepPx)
                            true
                        } else {
                            false
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (sv.canScrollVertically(-1)) {
                            sv.smoothScrollBy(0, -scrollStepPx)
                            true
                        } else {
                            true
                        }
                    }
                    KeyEvent.KEYCODE_PAGE_DOWN -> {
                        sv.smoothScrollBy(0, (sv.height * 0.8f).roundToInt().coerceAtLeast(scrollStepPx))
                        true
                    }
                    KeyEvent.KEYCODE_PAGE_UP -> {
                        sv.smoothScrollBy(0, -(sv.height * 0.8f).roundToInt().coerceAtLeast(scrollStepPx))
                        true
                    }
                    else -> false
                }
            }
        }
        val scrollLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            topMargin = (10f * d).roundToInt()
            bottomMargin = (12f * d).roundToInt()
        }
        container.addView(scroll, scrollLp)

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }

        val pillR = 20f * d
        val pillHPad = (16f * d).roundToInt()
        val pillVPad = (8f * d).roundToInt()
        val normalPillBg = Color.parseColor("#2EFFFFFF")
        val pillTextColors = AccentStyler.pillTextColor(currentAccentColor)
        fun makeActionPill(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label
            textSize = 13.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(pillTextColors)
            background = AccentStyler.pillBackground(currentAccentColor, pillR, normalPillBg)
            setPadding(pillHPad, pillVPad, pillHPad, pillVPad)
            gravity = Gravity.CENTER
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
            nextFocusUpId = scrollId
            setOnClickListener { onClick() }
        }

        val dialog = AlertDialog.Builder(this).setView(container).create()

        var firstBtn: View? = null
        if (primaryCopyUrl.isNotBlank()) {
            val copyUrlBtn = makeActionPill("Copy URL") {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("Stream URL", primaryCopyUrl))
                showToast("Stream URL copied")
            }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (10f * d).roundToInt()
            }
            footer.addView(copyUrlBtn, lp)
            firstBtn = copyUrlBtn
        }

        val copyAllBtn = makeActionPill("Copy All") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("Channel Info", infoText))
            showToast("Channel info copied")
        }
        footer.addView(
            copyAllBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (10f * d).roundToInt()
            }
        )
        if (firstBtn == null) firstBtn = copyAllBtn

        val closeBtn = makeActionPill("Close") { dialog.dismiss() }
        footer.addView(
            closeBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        container.addView(
            footer,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        dialog.setOnShowListener {
            val dm = resources.displayMetrics
            val targetW = (dm.widthPixels * if (isTvDevice) 0.72f else 0.92f).roundToInt()
            val targetH = (dm.heightPixels * 0.78f).roundToInt()
            dialog.window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                setLayout(targetW, targetH)
            }
            scroll.post {
                if (scroll.canScrollVertically(1) || isTvDevice) {
                    scroll.requestFocus()
                } else {
                    (firstBtn ?: closeBtn).requestFocus()
                }
            }
        }
        dialog.show()
    }

    private fun jumpToChannelNumber(number: Int) {
        val match = ChannelZapNavigator.findByChannelNumber(allChannels, number)
        if (match == null) {
            showToast("Channel #$number not found")
            return
        }
        tuneChannel(match, preferredLangOverride(match))
        setUiState(UiState.BANNER)
    }

    private fun handleDigitInput(digit: Int) {
        if (digitBuffer.length >= 4) digitBuffer.setLength(0)
        digitBuffer.append(digit)
        val num = digitBuffer.toString().toIntOrNull()
        val preview = if (num != null) ChannelZapNavigator.findByChannelNumber(allChannels, num) else null
        digitOsd.text = if (preview != null) "$digitBuffer · ${preview.name}" else "$digitBuffer"
        digitOsd.visibility = View.VISIBLE
        mainHandler.removeCallbacks(commitDigitsRunnable)
        mainHandler.postDelayed(commitDigitsRunnable, 1_600L)
    }

    private fun commitDirectDigits() {
        mainHandler.removeCallbacks(commitDigitsRunnable)
        val num = digitBuffer.toString().toIntOrNull()
        digitBuffer.setLength(0)
        digitOsd.visibility = View.GONE
        if (num != null) {
            jumpToChannelNumber(num)
        }
    }

    private fun preferredLangPriorityOrder(channel: Channel? = currentChannel): List<String> {
        val out = ArrayList<String>()
        if (channel != null) {
            settings.getPreferredAudioForChannel(channel.normalizedName)?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        }
        val explicit = settings.preferredAudioLang.trim()
        if (explicit.isNotEmpty() && out.none { it.equals(explicit, ignoreCase = true) }) {
            out.add(explicit)
        }
        val mode = activeFilterMode
        val catLang = if (mode is FilterMode.Category) mode.language?.trim() else null
        if (!catLang.isNullOrEmpty() && out.none { it.equals(catLang, ignoreCase = true) }) {
            out.add(catLang)
        }
        for (enabledLang in settings.enabledLanguages()) {
            if (out.none { it.equals(enabledLang, ignoreCase = true) }) {
                out.add(enabledLang)
            }
        }
        return out
    }

    private fun preferredLangOverride(channel: Channel? = currentChannel): String? =
        preferredLangPriorityOrder(channel).firstOrNull()

    private fun zapBy(delta: Int) {
        val pool = ChannelZapNavigator.visiblePool(activeZapList, allChannels, settings.excludedLanguages)
        val next = ChannelZapNavigator.step(pool, currentChannel, delta) ?: return
        tuneChannel(next, preferredLangOverride(next))
        if (uiState == UiState.FULLSCREEN || uiState == UiState.BANNER) {
            setUiState(UiState.BANNER)
        }
    }

    private fun updateBannerLabels() {
        val ch = currentChannel ?: return
        bannerChannelTitle.text = ChannelZapNavigator.formatBannerTitle(ch)
        thumbLoader.load(bannerThumb, ch.poster, 240, 135)
        val hdTag = if (ch.isHd) " · HD" else ""
        val qTag = " · ${playerManager.currentSelectedHeightLabel()}"
        val aTag = " · ${playerManager.currentSelectedAudioLabel()}"
        val srcTag = if (sourceStatusLabel.isNotBlank()) " · $sourceStatusLabel" else ""
        bannerMetaLine.text = "${ch.category} · ${ch.languages.joinToString(", ")}$hdTag$qTag$aTag$srcTag"

        val isFav = ch.normalizedName in settings.favourites
        btnBannerFav.setImageResource(if (isFav) R.drawable.ic_heart else R.drawable.ic_heart_outline)
        btnBannerFav.imageTintList = if (isFav) {
            ColorStateList.valueOf(Color.parseColor("#FF3B30"))
        } else {
            AccentStyler.pillTextColor(currentAccentColor)
        }

        val isRec = recorder.isRecording()
        btnBannerRecord.setImageResource(if (isRec) R.drawable.ic_stop else R.drawable.ic_record)
        btnBannerRecord.imageTintList = null

        btnBannerLive.text = "LIVE"
        btnBannerLive.contentDescription = "Back to Live"
        renderEpgSlots()
    }

    private fun renderEpgSlots() {
        val d = resources.displayMetrics.density
        val pillR = 20f * d
        val epgFocused = epgFocusHost.hasFocus()

        epgSlot0.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = pillR
            setColor(if (epgFocused) currentAccentColor else Color.parseColor("#38FFFFFF"))
        }
        val primaryTitleColor = if (epgFocused) AccentStyler.focusedTextColor(currentAccentColor) else Color.WHITE
        val primaryTimeColor = if (epgFocused) {
            Color.argb(215, Color.red(primaryTitleColor), Color.green(primaryTitleColor), Color.blue(primaryTitleColor))
        } else {
            Color.parseColor("#D8FFFFFF")
        }
        epgSlot0Title.setTextColor(primaryTitleColor)
        epgSlot0Time.setTextColor(primaryTimeColor)
        epgSlot0Title.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        epgSlot0Time.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        epgSlot1Title.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        epgSlot1Time.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)

        val list = channelEpgPrograms
        if (list.isEmpty() || selectedEpgIndex !in list.indices) {
            val catchup = activeCatchupRequest
            epgSlot0Title.text = catchup?.title ?: "No programme info"
            epgSlot0Time.text = when {
                catchup != null -> "${epgTimeFormat.format(Date(catchup.startMs))} - ${epgTimeFormat.format(Date(catchup.stopMs))}"
                list.isNotEmpty() && currentChannel?.isCatchup == true -> "Press Up for catch-up replay"
                else -> ""
            }
            epgSlot1.visibility = View.INVISIBLE
            return
        }

        val idx = selectedEpgIndex
        bindEpgSlot(list[idx], epgSlot0Title, epgSlot0Time)

        val next = list.getOrNull(idx + 1)
        if (next != null) {
            epgSlot1.visibility = View.VISIBLE
            bindEpgSlot(next, epgSlot1Title, epgSlot1Time)
        } else {
            epgSlot1.visibility = View.INVISIBLE
        }
    }

    private fun bindEpgSlot(
        p: EpgProgram,
        titleView: TextView,
        timeView: TextView
    ) {
        titleView.text = p.title
        timeView.text = "${epgTimeFormat.format(Date(p.startMs))} - ${epgTimeFormat.format(Date(p.stopMs))}"
    }

    private fun openGuideView(toggle: Boolean) {
        if (toggle && (uiState == UiState.CHANNEL_LIST || uiState == UiState.TV_GUIDE)) {
            setUiState(UiState.FULLSCREEN)
            return
        }
        if (activeZapList.isNotEmpty()) {
            channelListHeader.text = activeFilterLabel
            channelAdapter.submit(activeZapList, currentChannel?.normalizedName, settings.favourites)
            setUiState(UiState.CHANNEL_LIST)
        } else {
            setUiState(UiState.TV_GUIDE)
        }
    }

    private fun openQualityPicker() {
        trackPickerMode = TrackPickerMode.QUALITY
        qualityOptions = playerManager.getAvailableVideoQualities()
        val items = qualityOptions.map { SimplePillItem("q:${it.maxHeight}", it.label) }
        trackPickerItems = items
        trackPickerCursorIndex = 0
        trackPickerTitle.text = "Video Quality"
        trackPickerAdapter.submitList(items)
        setUiState(UiState.TRACK_PICKER)
    }

    private fun openAudioPicker() {
        trackPickerMode = TrackPickerMode.AUDIO
        audioOptions = playerManager.getAvailableAudioTracks()
        val ch = currentChannel
        val activeSrcIdx = playerManager.getActiveStreamSnapshot()?.candidate?.sourceIndex ?: -1
        val items = ArrayList<SimplePillItem>()
        val seenLangs = HashSet<String>()

        val hasSiblingLangs = ch != null && ch.sources.count { it.languageTag.isNotBlank() } >= 2
        // 1. In-stream audio tracks inside the currently playing feed
        audioOptions.forEachIndexed { idx, opt ->
            if (hasSiblingLangs && audioOptions.size == 1 &&
                (opt.languageCode.isBlank() || opt.languageCode.equals("und", true)) &&
                opt.label.equals("Default Audio", true)
            ) return@forEachIndexed
            val key = opt.label.trim().lowercase()
            if (key.isNotEmpty() && seenLangs.add(key)) {
                items.add(SimplePillItem("a:$idx", opt.label, opt.languageCode.uppercase()))
            }
        }

        // 2. Sibling language-tagged StreamSources collapsed into this channel
        //    (e.g., Cartoon Network Telugu + Hindi + Tamil + Kannada + Malayalam + Marathi)
        if (ch != null) {
            val rankedSources = ch.sources.mapIndexed { idx, src -> idx to src }
                .filter { (_, src) -> src.languageTag.isNotBlank() }
                .sortedBy { (_, src) ->
                    when {
                        src.provider.equals(ChannelCatalogMerger.PROVIDER_JIO, true) -> 0
                        src.provider.equals(ChannelCatalogMerger.PROVIDER_ZEE, true) -> 1
                        else -> 2
                    }
                }
            for ((srcIdx, src) in rankedSources) {
                val lang = src.languageTag.trim()
                if (!seenLangs.add(lang.lowercase())) continue
                val badge = if (srcIdx == activeSrcIdx) "Active" else src.provider
                items.add(SimplePillItem("al:$srcIdx:$lang", lang, badge))
            }
        }

        if (items.isEmpty()) {
            showToast("Only default audio available")
            return
        }
        trackPickerItems = items
        val curAudioLabel = playerManager.currentSelectedAudioLabel()
        trackPickerCursorIndex = items.indexOfFirst {
            it.value == "Active" || it.title.equals(curAudioLabel, ignoreCase = true)
        }.coerceAtLeast(0)
        trackPickerTitle.text = "Audio Language"
        trackPickerAdapter.submitList(items)
        setUiState(UiState.TRACK_PICKER)
    }

    private fun openCaptionsPicker() {
        trackPickerMode = TrackPickerMode.CAPTIONS
        subtitleOptions = playerManager.getAvailableSubtitleTracks()
        if (subtitleOptions.isEmpty()) {
            showToast("No captions available for this stream")
            return
        }
        val activeLabel = playerManager.currentSelectedSubtitleLabel()
        val items = buildList {
            add(SimplePillItem("cc:off", "Off", if (activeLabel == "Off") "Active" else ""))
            subtitleOptions.forEachIndexed { idx, opt ->
                val badge = if (activeLabel.equals(opt.label, ignoreCase = true)) "Active" else opt.languageCode.uppercase()
                add(SimplePillItem("cc:$idx", opt.label, badge))
            }
        }
        trackPickerItems = items
        trackPickerCursorIndex = 0
        trackPickerTitle.text = "Captions / Subtitles"
        trackPickerAdapter.submitList(items)
        setUiState(UiState.TRACK_PICKER)
    }

    private fun openSourcePicker() {
        val ch = currentChannel ?: return
        if (ch.sources.isEmpty()) {
            showToast("No alternate sources available")
            return
        }
        trackPickerMode = TrackPickerMode.SOURCE
        val activeIdx = playerManager.getActiveStreamSnapshot()?.candidate?.sourceIndex ?: -1
        val items = ch.sources.mapIndexed { idx, src ->
            val variant = if (src.sourceLabel.isNotBlank()) " · ${src.sourceLabel}" else ""
            val lang = if (src.languageTag.isNotBlank() && !variant.contains(src.languageTag, ignoreCase = true)) {
                " · ${src.languageTag}"
            } else ""
            val badge = if (idx == activeIdx) "Active" else if (src.jioChannelId.isNotBlank() && !src.jioChannelId.startsWith("pp-live:")) "ID ${src.jioChannelId}" else ""
            SimplePillItem("s:$idx", "${idx + 1}. ${src.provider}$variant$lang", badge)
        }
        trackPickerItems = items
        trackPickerCursorIndex = activeIdx.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        trackPickerTitle.text = "Switch Source (${ch.sources.size})"
        trackPickerAdapter.submitList(items)
        setUiState(UiState.TRACK_PICKER)
    }

    private fun applyTrackItem(item: SimplePillItem): String? {
        when (trackPickerMode) {
            TrackPickerMode.QUALITY -> if (item.id.startsWith("q:")) {
                val h = item.id.removePrefix("q:").toIntOrNull() ?: 0
                playerManager.selectVideoQuality(h)
                return "Quality: ${item.title}"
            }
            TrackPickerMode.AUDIO -> {
                if (item.id.startsWith("a:")) {
                    val idx = item.id.removePrefix("a:").toIntOrNull() ?: 0
                    audioOptions.getOrNull(idx)?.let { opt ->
                        playerManager.selectAudioTrack(opt)
                        currentChannel?.let { ch ->
                            val chosen = opt.languageCode.ifBlank { opt.label }
                            settings.setPreferredAudioForChannel(ch.normalizedName, chosen)
                        }
                        return "Audio: ${opt.label}"
                    }
                } else if (item.id.startsWith("al:")) {
                    val parts = item.id.removePrefix("al:").split(":", limit = 2)
                    val srcIdx = parts.getOrNull(0)?.toIntOrNull() ?: return null
                    val lang = parts.getOrNull(1).orEmpty()
                    val ch = currentChannel ?: return null
                    if (lang.isNotBlank()) settings.setPreferredAudioForChannel(ch.normalizedName, lang)
                    playerManager.playChannelFromSource(
                        channel = ch,
                        sourceIndex = srcIdx,
                        preferredLanguageName = lang,
                        defaultMaxHeight = settings.defaultQualityHeight,
                        preferredLanguageOrder = preferredLangPriorityOrder(ch)
                    )
                    return "Audio: $lang"
                }
            }
            TrackPickerMode.CAPTIONS -> {
                if (item.id == "cc:off") {
                    playerManager.selectSubtitleTrack(null)
                    return "Captions off"
                } else if (item.id.startsWith("cc:")) {
                    val idx = item.id.removePrefix("cc:").toIntOrNull() ?: 0
                    subtitleOptions.getOrNull(idx)?.let { opt ->
                        playerManager.selectSubtitleTrack(opt)
                        return "Captions: ${opt.label}"
                    }
                }
            }
            TrackPickerMode.SOURCE -> if (item.id.startsWith("s:")) {
                val idx = item.id.removePrefix("s:").toIntOrNull() ?: return null
                val ch = currentChannel ?: return null
                val chosenSrc = ch.sources.getOrNull(idx) ?: return null
                settings.setPreferredSource(ch.normalizedName, chosenSrc.provider)
                playerManager.playChannelFromSource(
                    channel = ch,
                    sourceIndex = idx,
                    preferredLanguageName = preferredLangOverride(ch),
                    defaultMaxHeight = settings.defaultQualityHeight,
                    preferredLanguageOrder = preferredLangPriorityOrder(ch)
                )
                return "Switched source: ${chosenSrc.provider}"
            }
        }
        return null
    }

    private fun cycleActiveTrackPicker() {
        val items = trackPickerItems
        if (items.isEmpty()) return
        trackPickerCursorIndex = (trackPickerCursorIndex + 1) % items.size
        val nextItem = items[trackPickerCursorIndex]
        val toast = applyTrackItem(nextItem)
        updateBannerLabels()
        trackPickerRecyclerView.post {
            trackPickerRecyclerView.scrollToPosition(trackPickerCursorIndex)
            trackPickerRecyclerView.findViewHolderForAdapterPosition(trackPickerCursorIndex)?.itemView?.requestFocus()
        }
        if (!toast.isNullOrBlank()) showToast(toast)
    }

    private fun onTrackPickerSelected(item: SimplePillItem) {
        val toast = applyTrackItem(item)
        if (!toast.isNullOrBlank() && trackPickerMode != TrackPickerMode.QUALITY) {
            showToast(toast)
        }
        updateBannerLabels()
        setUiState(UiState.BANNER)
    }

    private fun setUiState(next: UiState) {
        val prev = uiState
        uiState = next
        mainHandler.removeCallbacks(hideBannerRunnable)
        mainHandler.removeCallbacks(hideTvGuideRunnable)
        mainHandler.removeCallbacks(catchupSeekUpdateRunnable)

        // Stop stream when entering Settings; resume when returning to player UI
        if (next == UiState.SETTINGS && prev != UiState.SETTINGS) {
            playerManager.stopForBackground()
        } else if (prev == UiState.SETTINGS && next != UiState.SETTINGS &&
            next != UiState.DONATE && next != UiState.SETUP
        ) {
            playerManager.resumeCurrentChannel()
        }

        refreshPortraitOrOverlayVisibility()
        if (next != UiState.BANNER) {
            bannerMetaLine.visibility = View.GONE
        }

        if (next == UiState.SETTINGS) settingsOverlay.show() else settingsOverlay.hide()
        if (next == UiState.DONATE) donateOverlay.show() else donateOverlay.hide()
        if (next == UiState.NUM_PAD) numberPadOverlay.show() else numberPadOverlay.hide()
        if (next == UiState.SETUP) {
            if (!setupOverlay.isVisible()) setupOverlay.show(loginOnly = false)
        } else {
            setupOverlay.hide()
        }

        when (next) {
            UiState.TV_GUIDE -> {
                renderTvGuideMenu()
                if (isPhonePortrait()) {
                    portraitRecyclerView.adapter = menuAdapter
                    portraitRecyclerView.scrollToPosition(0)
                } else {
                    scrollMenuToTopAndFocusFirst()
                    resetTvGuideAutoHide()
                }
            }
            UiState.LANGUAGE_PICKER -> {
                selectedCategory?.let { renderLanguageMenu(it) }
                if (isPhonePortrait()) {
                    portraitRecyclerView.adapter = menuAdapter
                    portraitRecyclerView.scrollToPosition(0)
                } else {
                    scrollMenuToTopAndFocusFirst()
                }
            }
            UiState.CHANNEL_LIST -> {
                val idx = activeZapList.indexOfFirst { it.normalizedName == currentChannel?.normalizedName }
                    .coerceAtLeast(0)
                if (isPhonePortrait()) {
                    portraitRecyclerView.adapter = channelAdapter
                    (portraitRecyclerView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(idx, 20)
                } else {
                    if (channelRecyclerView.adapter !== epgGridAdapter) {
                        channelRecyclerView.adapter = epgGridAdapter
                    }
                    epgGridAdapter.submit(
                        newChannels = activeZapList,
                        playingName = currentChannel?.normalizedName,
                        winStartMs = EpgGridAdapter.defaultWindowStart(JioClock.nowMs()),
                        initialRow = idx
                    )
                    renderEpgTimeRuler()
                    val lm = channelRecyclerView.layoutManager as? LinearLayoutManager
                    lm?.scrollToPositionWithOffset(idx, 0)
                    channelRecyclerView.post {
                        if (uiState != UiState.CHANNEL_LIST) return@post
                        channelRecyclerView.requestFocus()
                    }
                }
            }
            UiState.BANNER -> {
                applyBannerButtonsVisibility()
                if (prev != UiState.BANNER && activeCatchupRequest == null) {
                    syncBannerEpgSelectionToNow(JioClock.nowMs())
                }
                updateBannerLabels()
                currentChannel?.let { fetchEpgForChannel(it) }
                resetBannerAutoHide()
                if (activeCatchupRequest != null) {
                    mainHandler.post(catchupSeekUpdateRunnable)
                }
                bannerContainer.post {
                    if (uiState != UiState.BANNER) return@post
                    val target = btnBannerGuide.takeIf { it.visibility == View.VISIBLE } ?: firstVisibleBannerButton()
                    target?.requestFocus()
                    renderEpgSlots()
                }
            }
            UiState.TRACK_PICKER -> {
                trackPickerRecyclerView.post {
                    trackPickerRecyclerView.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                }
            }
            UiState.FULLSCREEN, UiState.SETTINGS, UiState.DONATE, UiState.NUM_PAD, UiState.SETUP -> Unit
        }
        updateCaptionBottomMargin()
        updateVideoSurfaceAndBlur()
    }

    private fun refreshPortraitOrOverlayVisibility() {
        val portrait = isPhonePortrait()
        val isModal = uiState == UiState.SETTINGS || uiState == UiState.DONATE ||
            uiState == UiState.SETUP || uiState == UiState.NUM_PAD

        if (portrait) {
            leftMenuContainer.visibility = View.GONE
            channelListContainer.visibility = View.GONE
            bannerContainer.visibility = View.GONE
            trackPickerContainer.visibility = View.GONE
            portraitBrowserContainer.visibility = if (isModal) View.GONE else View.VISIBLE
            btnPortraitFullscreen.visibility = if (isModal) View.GONE else View.VISIBLE
            if (uiState == UiState.FULLSCREEN || uiState == UiState.BANNER) {
                portraitRecyclerView.adapter = menuAdapter
                renderTvGuideMenu()
            }
        } else {
            portraitBrowserContainer.visibility = View.GONE
            btnPortraitFullscreen.visibility = View.GONE
            leftMenuContainer.visibility =
                if (uiState == UiState.TV_GUIDE || uiState == UiState.LANGUAGE_PICKER) View.VISIBLE else View.GONE
            channelListContainer.visibility =
                if (uiState == UiState.CHANNEL_LIST) View.VISIBLE else View.GONE
            bannerContainer.visibility =
                if (uiState == UiState.BANNER) View.VISIBLE else View.GONE
            trackPickerContainer.visibility =
                if (uiState == UiState.TRACK_PICKER) View.VISIBLE else View.GONE
        }
    }

    private fun updateVideoSurfaceAndBlur() {
        val useTex = settings.useTextureView
        if (useTex) {
            if (playerTexture.visibility != View.VISIBLE) {
                playerTexture.visibility = View.VISIBLE
            }
            if (playerSurface.visibility != View.GONE) {
                playerSurface.visibility = View.GONE
            }
        } else {
            if (playerSurface.visibility != View.VISIBLE) {
                playerSurface.visibility = View.VISIBLE
            }
            if (playerTexture.visibility != View.GONE) {
                playerTexture.visibility = View.GONE
            }
        }
        playerManager.setUseTextureView(useTex)
    }

    private fun resetBannerAutoHide() {
        mainHandler.removeCallbacks(hideBannerRunnable)
        val timeoutSec = settings.bannerTimeoutSeconds
        if (uiState == UiState.BANNER && timeoutSec > 0) {
            mainHandler.postDelayed(hideBannerRunnable, timeoutSec * 1000L)
        }
    }

    private fun resetTvGuideAutoHide() {
        mainHandler.removeCallbacks(hideTvGuideRunnable)
        if (uiState == UiState.TV_GUIDE && !isSearchMode) {
            mainHandler.postDelayed(hideTvGuideRunnable, TV_GUIDE_TIMEOUT_MS)
        }
    }

    private fun showToast(msg: String) {
        mainHandler.removeCallbacks(hideToastRunnable)
        toastBadge.text = msg
        toastBadge.visibility = View.VISIBLE
        mainHandler.postDelayed(hideToastRunnable, 2_800L)
    }

    private fun showTopLeftToast(msg: String) {
        mainHandler.removeCallbacks(hideTopLeftToastRunnable)
        topLeftToastBadge.text = msg
        topLeftToastBadge.visibility = View.VISIBLE
        mainHandler.postDelayed(hideTopLeftToastRunnable, 2_000L)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (uiState == UiState.CHANNEL_LIST && !isPhonePortrait()) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        val row = epgGridAdapter.moveSelectionVertical(-1)
                        (channelRecyclerView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(row, 0)
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        val row = epgGridAdapter.moveSelectionVertical(+1)
                        (channelRecyclerView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(row, 0)
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        if (epgGridAdapter.moveSelectionHorizontal(-1)) renderEpgTimeRuler()
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        if (epgGridAdapter.moveSelectionHorizontal(+1)) renderEpgTimeRuler()
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        val ch = epgGridAdapter.getSelectedChannel()
                        if (ch != null) onEpgGridCellClick(ch, epgGridAdapter.getSelectedProgram())
                    }
                    return true
                }
            }
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (uiState == UiState.BANNER) resetBannerAutoHide()
            else if (uiState == UiState.TV_GUIDE && !isSearchMode) resetTvGuideAutoHide()

            if (!isPhonePortrait() && (event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN)) {
                if ((uiState == UiState.TV_GUIDE || uiState == UiState.LANGUAGE_PICKER) &&
                    !isSearchMode && menuRecyclerView.focusedChild == null
                ) {
                    val lm = menuRecyclerView.layoutManager as? LinearLayoutManager
                    val first = (lm?.findFirstVisibleItemPosition() ?: 0).coerceAtLeast(0)
                    menuRecyclerView.findViewHolderForAdapterPosition(first)?.itemView?.requestFocus()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (uiState == UiState.SETUP) return super.onKeyDown(keyCode, event)
        // Direct native remote number keys (cable-TV style: never pops virtual NumPad)
        if (!isSearchMode && (uiState == UiState.FULLSCREEN || uiState == UiState.BANNER ||
                uiState == UiState.TV_GUIDE || uiState == UiState.CHANNEL_LIST)
        ) {
            val digit = keyCodeToDigit(keyCode)
            if (digit >= 0) {
                handleDigitInput(digit)
                return true
            }
            if (digitBuffer.isNotEmpty() && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                commitDirectDigits()
                return true
            }
        }

        if (keyCode == KeyEvent.KEYCODE_CHANNEL_UP || keyCode == KeyEvent.KEYCODE_PAGE_UP) {
            zapBy(+1)
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN || keyCode == KeyEvent.KEYCODE_PAGE_DOWN) {
            zapBy(-1)
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_TV_NUMBER_ENTRY) {
            setUiState(UiState.NUM_PAD)
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_SEARCH || keyCode == KeyEvent.KEYCODE_VOICE_ASSIST) {
            launchVoiceSearch()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            setUiState(if (uiState == UiState.TV_GUIDE) UiState.FULLSCREEN else UiState.TV_GUIDE)
            return true
        }
        // STB & JioSTB colored remote buttons + dedicated media/guide keys
        if (!isSearchMode && uiState !in setOf(UiState.SETUP, UiState.SETTINGS, UiState.DONATE, UiState.NUM_PAD)) {
            when (keyCode) {
                KeyEvent.KEYCODE_PROG_RED, KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK -> {
                    if (uiState == UiState.TRACK_PICKER && trackPickerMode == TrackPickerMode.AUDIO) {
                        cycleActiveTrackPicker()
                    } else if (currentChannel != null) {
                        openAudioPicker()
                    }
                    return true
                }
                KeyEvent.KEYCODE_PROG_GREEN -> {
                    if (uiState == UiState.TRACK_PICKER && trackPickerMode == TrackPickerMode.QUALITY) {
                        cycleActiveTrackPicker()
                    } else if (currentChannel != null) {
                        openQualityPicker()
                    }
                    return true
                }
                KeyEvent.KEYCODE_PROG_YELLOW, KeyEvent.KEYCODE_GUIDE, KeyEvent.KEYCODE_TV_CONTENTS_MENU -> {
                    openGuideView(toggle = true)
                    return true
                }
                KeyEvent.KEYCODE_PROG_BLUE -> {
                    if (uiState == UiState.TRACK_PICKER && trackPickerMode == TrackPickerMode.SOURCE) {
                        setUiState(UiState.FULLSCREEN)
                    } else if (currentChannel != null) {
                        openSourcePicker()
                    }
                    return true
                }
                KeyEvent.KEYCODE_INFO -> {
                    currentChannel?.let { showChannelInfoDialog(it) }
                    return true
                }
                KeyEvent.KEYCODE_CAPTIONS -> {
                    if (currentChannel != null) openCaptionsPicker()
                    return true
                }
            }
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
            (keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE && !playerManager.isPaused()) ||
            (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY && playerManager.isPaused())
        ) {
            togglePauseFromRemote()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY) {
            lastBannerFocusedViewId = R.id.btnBannerGuide
            setUiState(UiState.BANNER)
            return true
        }

        if (uiState == UiState.FULLSCREEN) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    togglePauseFromRemote()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    lastBannerFocusedViewId = R.id.btnBannerGuide
                    setUiState(UiState.BANNER)
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun keyCodeToDigit(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> 0
        KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1 -> 1
        KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2 -> 2
        KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_NUMPAD_3 -> 3
        KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4 -> 4
        KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_NUMPAD_5 -> 5
        KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_NUMPAD_6 -> 6
        KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_NUMPAD_7 -> 7
        KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_NUMPAD_8 -> 8
        KeyEvent.KEYCODE_9, KeyEvent.KEYCODE_NUMPAD_9 -> 9
        else -> -1
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (digitBuffer.isNotEmpty()) {
            digitBuffer.setLength(0)
            mainHandler.removeCallbacks(commitDigitsRunnable)
            digitOsd.visibility = View.GONE
            return
        }
        when (uiState) {
            UiState.SETUP -> setupOverlay.handleBack()
            UiState.DONATE -> donateOverlay.handleBack()
            UiState.NUM_PAD -> numberPadOverlay.handleBack()
            UiState.SETTINGS -> {
                if (!settingsOverlay.handleBack()) setUiState(UiState.TV_GUIDE)
            }
            UiState.TRACK_PICKER -> setUiState(UiState.BANNER)
            UiState.BANNER -> setUiState(UiState.FULLSCREEN)
            UiState.CHANNEL_LIST -> {
                if (cameFromLanguagePicker && selectedCategory != null) {
                    setUiState(UiState.LANGUAGE_PICKER)
                } else {
                    setUiState(UiState.TV_GUIDE)
                }
            }
            UiState.LANGUAGE_PICKER -> setUiState(UiState.TV_GUIDE)
            UiState.TV_GUIDE -> {
                if (isSearchMode) {
                    hideSoftKeyboard()
                    renderTvGuideMenu()
                    if (!isPhonePortrait()) scrollMenuToTopAndFocusFirst()
                    return
                }
                if (isPhonePortrait()) {
                    val now = System.currentTimeMillis()
                    if (now - lastBackPressMs <= 2_500L) {
                        finish()
                    } else {
                        lastBackPressMs = now
                        showToast("Press Back again to exit")
                    }
                    return
                }
                lastBackPressMs = System.currentTimeMillis()
                exitBackCount = 1
                setUiState(UiState.FULLSCREEN)
            }
            UiState.FULLSCREEN -> {
                if (!isTvDevice && !isPhonePortrait()) {
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    setUiState(UiState.TV_GUIDE)
                    return
                }
                val now = System.currentTimeMillis()
                if (now - lastBackPressMs <= 2_500L && exitBackCount >= 1) {
                    finish()
                } else {
                    lastBackPressMs = now
                    exitBackCount = 0
                    setUiState(UiState.TV_GUIDE)
                }
            }
        }
    }

    // TvPlayerManager.Listener
    override fun onPlaybackStateChanged(isBuffering: Boolean, isPlaying: Boolean) {
        bufferingSpinner.visibility = if (isBuffering) View.VISIBLE else View.GONE
        if (isPlaying) {
            hideStreamErrorOverlay()
        }
        val cu = activeCatchupRequest
        if (isPlaying && cu != null && announcedCatchupReadyFor != cu) {
            announcedCatchupReadyFor = cu
            showToast("Playing replay: ${cu.title}")
        }
    }

    override fun onFirstFrameRendered() {
        hideStreamErrorOverlay()
    }

    private fun applySubtitleStyle() {
        captionView.applyStyle(
            size = settings.subtitleSize,
            color = settings.subtitleColor,
            bg = settings.subtitleBgStyle,
            edge = settings.subtitleEdgeStyle
        )
    }

    override fun onCueLinesChanged(lines: List<String>) {
        val hideForState = uiState == UiState.CHANNEL_LIST || uiState == UiState.SETTINGS ||
            uiState == UiState.DONATE || uiState == UiState.SETUP
        if (lines.isEmpty() || hideForState) {
            captionView.clear()
            captionView.visibility = View.GONE
        } else {
            captionView.setLines(lines)
            updateCaptionBottomMargin()
            captionView.visibility = View.VISIBLE
        }
    }

    override fun onCuesChanged(text: String) {
        onCueLinesChanged(if (text.isBlank()) emptyList() else text.lines())
    }

    override fun onVideoSizeChanged(width: Int, height: Int, pixelWidthHeightRatio: Float) {
        videoWidth = width
        videoHeight = height
        videoPixelRatio = pixelWidthHeightRatio
        applyAspectRatio()
    }

    private fun applyAspectRatio() {
        val portrait = isPhonePortrait()
        val cw = rootContainer.width
        val ch = if (portrait) portraitVideoHeightPx() else rootContainer.height
        if (cw <= 0 || ch <= 0) return

        val containerRatio = cw.toFloat() / ch.toFloat()
        val videoRatio = if (videoWidth > 0 && videoHeight > 0) {
            (videoWidth.toFloat() * videoPixelRatio) / videoHeight.toFloat()
        } else {
            containerRatio
        }

        val (targetW, targetH) = when {
            portrait -> fitBox(cw, ch, videoRatio)
            settings.aspectMode == AspectMode.FILL -> {
                if (containerRatio > videoRatio) cw to (cw / videoRatio).roundToInt()
                else (ch * videoRatio).roundToInt() to ch
            }
            settings.aspectMode == AspectMode.FIT -> fitBox(cw, ch, videoRatio)
            settings.aspectMode == AspectMode.RATIO_16_9 -> fitBox(cw, ch, 16f / 9f)
            settings.aspectMode == AspectMode.RATIO_4_3 -> fitBox(cw, ch, 4f / 3f)
            else -> fitBox(cw, ch, videoRatio)
        }

        val targetGravity = if (portrait) (Gravity.TOP or Gravity.CENTER_HORIZONTAL) else Gravity.CENTER
        val lpSurface = playerSurface.layoutParams as? FrameLayout.LayoutParams
        if (lpSurface != null && (lpSurface.width != targetW || lpSurface.height != targetH || lpSurface.gravity != targetGravity)) {
            lpSurface.width = targetW
            lpSurface.height = targetH
            lpSurface.gravity = targetGravity
            playerSurface.layoutParams = lpSurface
        }
        val lpTexture = playerTexture.layoutParams as? FrameLayout.LayoutParams
        if (lpTexture != null && (lpTexture.width != targetW || lpTexture.height != targetH || lpTexture.gravity != targetGravity)) {
            lpTexture.width = targetW
            lpTexture.height = targetH
            lpTexture.gravity = targetGravity
            playerTexture.layoutParams = lpTexture
        }
    }

    private fun fitBox(cw: Int, ch: Int, ratio: Float): Pair<Int, Int> {
        val containerRatio = cw.toFloat() / ch.toFloat()
        return if (containerRatio > ratio) {
            (ch * ratio).roundToInt() to ch
        } else {
            cw to (cw / ratio).roundToInt()
        }
    }

    override fun onTracksUpdated() {
        if (uiState == UiState.BANNER) updateBannerLabels()
    }

    override fun onSourceInfoChanged(label: String) {
        sourceStatusLabel = label
        if (uiState == UiState.BANNER) updateBannerLabels()
    }

    override fun onSourceSucceeded(channelNormalizedName: String, provider: String) {
        settings.setPreferredSource(channelNormalizedName, provider)
    }

    override fun onCatchupStateChanged(request: CatchupRequest?) {
        activeCatchupRequest = request
        mainHandler.removeCallbacks(catchupSeekUpdateRunnable)
        if (uiState == UiState.BANNER) {
            applyBannerButtonsVisibility()
            updateBannerLabels()
            if (request != null) {
                mainHandler.post(catchupSeekUpdateRunnable)
            }
        }
    }

    override fun onChannelFailed(message: String) {
        showStreamErrorOverlay(message)
        showToast(message)
    }

    private fun showBlankTransitionScreen() {
        streamErrorTitle.text = ""
        streamErrorSubtitle.text = ""
        streamErrorOverlay.visibility = View.VISIBLE
    }

    private fun showStreamErrorOverlay(reason: String) {
        val ch = currentChannel
        streamErrorTitle.text = if (activeCatchupRequest != null) "Replay unavailable" else "Stream error"
        streamErrorSubtitle.text = buildString {
            if (ch != null) append("${ch.number}. ${ch.name}\n")
            append(reason.ifBlank { "Stream unavailable" })
        }
        streamErrorOverlay.visibility = View.VISIBLE
    }

    private fun hideStreamErrorOverlay() {
        if (streamErrorOverlay.visibility != View.GONE) {
            streamErrorOverlay.visibility = View.GONE
        }
    }

    private fun updateCaptionBottomMargin() {
        val hideForState = uiState == UiState.CHANNEL_LIST || uiState == UiState.SETTINGS ||
            uiState == UiState.DONATE || uiState == UiState.SETUP
        if (hideForState) {
            captionView.visibility = View.GONE
            return
        }
        val d = resources.displayMetrics.density
        val lp = captionView.layoutParams as? FrameLayout.LayoutParams ?: return
        if (uiState == UiState.BANNER) {
            bannerContainer.post {
                if (uiState != UiState.BANNER || rootContainer.height <= 0) return@post
                val btnLoc = IntArray(2)
                bannerButtonRow.getLocationInWindow(btnLoc)
                val rootLoc = IntArray(2)
                rootContainer.getLocationInWindow(rootLoc)
                val pillsTopInRoot = btnLoc[1] - rootLoc[1]
                val desired = if (pillsTopInRoot > 0) {
                    (rootContainer.height - pillsTopInRoot) + (12f * d).roundToInt()
                } else {
                    ((if (activeCatchupRequest != null) 248f else 208f) * d).roundToInt()
                }
                val lpNow = captionView.layoutParams as? FrameLayout.LayoutParams ?: return@post
                if (lpNow.bottomMargin != desired) {
                    lpNow.bottomMargin = desired
                    captionView.layoutParams = lpNow
                }
            }
            return
        }
        val targetBottom = when {
            isPhonePortrait() -> {
                val rootH = if (rootContainer.height > 0) rootContainer.height else resources.displayMetrics.heightPixels
                (rootH - portraitVideoHeightPx() + (8f * d).roundToInt()).coerceAtLeast((8f * d).roundToInt())
            }
            else -> (36f * d).roundToInt()
        }
        if (lp.bottomMargin != targetBottom) {
            lp.bottomMargin = targetBottom
            captionView.layoutParams = lp
        }
    }

    private fun updateCatchupSeekBarUi() {
        val dur = playerManager.getCatchupDurationMs()
        val pos = playerManager.getCatchupPositionMs()
        catchupElapsedText.text = formatSeekTime(pos)
        catchupDurationText.text = if (dur > 0L) formatSeekTime(dur) else "--:--"
        val progress = if (dur > 0L) ((pos * 1000L) / dur).toInt().coerceIn(0, 1000) else 0
        catchupSeekBar.progress = progress
    }

    private fun formatSeekTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    private val tataPlayNumberMap: Map<String, Int> by lazy {
        try {
            val raw = assets.open("tataplay_numbers.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val obj = org.json.JSONObject(raw)
            val map = HashMap<String, Int>(obj.length())
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optInt(k, 0)
                if (v in 1..9999) map[k] = v
            }
            map
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun stableNumberMapFile(mode: ChannelNumbering): File = File(
        filesDir,
        when (mode) {
            ChannelNumbering.DEFAULT -> "stable_channel_numbers_default.json"
            ChannelNumbering.JIO_ID -> "stable_channel_numbers.json"
            ChannelNumbering.JIO_STB -> "stable_channel_numbers_stb.json"
            ChannelNumbering.TATA_PLAY -> "stable_channel_numbers_tataplay.json"
        }
    )

    override fun onNeedsCatalogRefresh() {
        val now = System.currentTimeMillis()
        if ((now - lastAutoRefreshAttemptMs) > 60_000L && settings.cncVerseEnabled && settings.manifestUrls.isNotEmpty()) {
            lastAutoRefreshAttemptMs = now
            triggerManifestRefresh(showFeedback = false, forceSource = "cnc")
        }
    }

    override fun onRequestPrefetchNeighbours(channel: Channel) {
        val pool = ChannelZapNavigator.visiblePool(activeZapList, allChannels, settings.excludedLanguages)
        if (pool.size <= 1) return
        val prev = ChannelZapNavigator.step(pool, channel, -1)
        val next = ChannelZapNavigator.step(pool, channel, +1)
        listOfNotNull(prev, next).distinctBy { it.normalizedName }.forEach { ch ->
            if (settings.jioTvEnabled && settings.isJioLoggedIn) {
                ch.sources.firstOrNull { it.provider == ChannelCatalogMerger.PROVIDER_JIO && it.jioChannelId.isNotBlank() }
                    ?.let { playerManager.prefetchJioChannelAsync(it.jioChannelId) }
            }
            if (settings.samsungTvEnabled) {
                ch.sources.firstOrNull { it.provider == SamsungTvPlusRepository.PROVIDER_SAMSUNG }
                    ?.streams?.firstOrNull()?.url?.takeIf { it.contains("jmp2.uk/") }
                    ?.let { playerManager.prefetchRedirectAsync(it) }
            }
        }
    }

    // StreamRecorder.Listener
    override fun onRecordingStarted(channelName: String) {
        recIndicator.text = "REC 00:00"
        recIndicator.visibility = View.VISIBLE
        updateBannerLabels()
        showToast("Recording $channelName")
    }

    override fun onRecordingProgress(elapsedSeconds: Int, totalBytes: Long) {
        val m = elapsedSeconds / 60
        val s = elapsedSeconds % 60
        recIndicator.text = String.format(Locale.US, "REC %02d:%02d", m, s)
    }

    override fun onRecordingStopped(savedLocation: String) {
        recIndicator.visibility = View.GONE
        updateBannerLabels()
        showToast("Saved: $savedLocation")
    }

    override fun onRecordingError(message: String) {
        recIndicator.visibility = View.GONE
        updateBannerLabels()
        showToast(message)
    }

    // SettingsOverlay.Host
    override fun getAllDiscoveredLanguages(): List<String> =
        allChannels.flatMap { it.languages }.distinct().sorted()

    override fun getAllDiscoveredCategories(): List<String> =
        repository.buildCategories(allChannels, settings.excludedLanguages)

    override fun getChannelCountSummary(): String {
        val plActive = settings.customPlaylists.count { it.enabled }
        val active = listOfNotNull(
            if (settings.jioTvEnabled && settings.isJioLoggedIn) "JioTV" else null,
            if (settings.zeeRepoEnabled) "ZeeRepo" else null,
            when {
                !settings.cncVerseEnabled || !settings.cncJioEnabled -> null
                settings.cncHideUnavailable && cncReachable == false -> "JioTV+ (hidden)"
                else -> "JioTV+"
            },
            when {
                !settings.cncVerseEnabled || !settings.clownIptvEnabled -> null
                settings.clownIptvHideUnavailable && clownReachable == false -> "ClownIPTV (hidden)"
                else -> "ClownIPTV"
            },
            when {
                !settings.penguEnabled || settings.penguManifestUrl.isBlank() -> null
                settings.penguHideUnavailable && penguReachable == false -> "PenguPlay (hidden)"
                else -> "PenguPlay"
            },
            if (settings.samsungTvEnabled) "Samsung TV+" else null,
            if (settings.xiaomiTvEnabled) "Xiaomi TV+" else null,
            if (settings.tclTvEnabled) "TCL Channel" else null,
            if (settings.publicIptvEnabled) "Public IPTV" else null,
            if (plActive > 0) "$plActive Playlist${if (plActive == 1) "" else "s"}" else null
        ).joinToString(", ").ifBlank { "None" }
        return "Loaded ${allChannels.size} channels · Active: $active"
    }

    override fun getCncProbeStatus(): String = when {
        !settings.cncHideUnavailable -> "Off"
        cncProbeInFlight.get() -> "Checking..."
        cncReachable == true -> "On · Online"
        cncReachable == false -> "On · Hidden"
        else -> "On · Checking..."
    }

    override fun getClownProbeStatus(): String = when {
        !settings.clownIptvHideUnavailable -> "Off"
        clownProbeInFlight.get() -> "Checking..."
        clownReachable == true -> "On · Online"
        clownReachable == false -> "On · Hidden"
        else -> "On · Checking..."
    }

    override fun getPenguProbeStatus(): String = when {
        !settings.penguHideUnavailable -> "Off"
        penguProbeInFlight.get() -> "Checking..."
        penguReachable == true -> "On · Online"
        penguReachable == false -> "On · Hidden"
        else -> "On · Checking..."
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        bgExecutor.shutdownNow()
        bannerEpgExecutor.shutdownNow()
        gridEpgExecutor.shutdownNow()
        xmltvExecutor.shutdownNow()
        recorder.release()
        donateOverlay.release()
        setupOverlay.release()
        playerManager.release()
        thumbLoader.shutdown()
    }

    private fun iconForCategory(category: String): Int = when (category.lowercase()) {
        "news" -> R.drawable.ic_news
        "sports" -> R.drawable.ic_sports
        "movies" -> R.drawable.ic_movies
        "music" -> R.drawable.ic_music
        "entertainment" -> R.drawable.ic_entertainment
        "kids" -> R.drawable.ic_kids
        "infotainment" -> R.drawable.ic_infotainment
        "lifestyle" -> R.drawable.ic_lifestyle
        "devotional" -> R.drawable.ic_devotional
        "educational" -> R.drawable.ic_educational
        "business" -> R.drawable.ic_business
        "comedy" -> R.drawable.ic_comedy
        "shopping" -> R.drawable.ic_shopping
        "others" -> R.drawable.ic_others
        else -> R.drawable.ic_category
    }

    companion object {
        private const val REQ_VOICE_SEARCH = 2001
        private const val REQ_STORAGE_PERM = 2002
        private const val REQ_EXPORT_BACKUP = 2003
        private const val REQ_IMPORT_BACKUP = 2004
        private const val TV_GUIDE_TIMEOUT_MS = 10_000L
        private const val CNC_PROBE_TTL_MS = 5L * 60L * 1000L
        private const val CNC_RETRY_TTL_MS = 60L * 1000L
    }
}
