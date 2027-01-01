package `is`.live.tv.player

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.SurfaceView
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.DrmSessionManager
import androidx.media3.exoplayer.drm.ExoMediaDrm
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.HttpMediaDrmCallback
import androidx.media3.exoplayer.drm.MediaDrmCallback
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import `is`.live.tv.data.jio.CatchupRequest
import `is`.live.tv.data.jio.JioApiClient
import `is`.live.tv.data.jio.JioChannelNotInPlanException
import `is`.live.tv.data.jio.JioClock
import `is`.live.tv.data.jio.JioSessionExpiredException
import `is`.live.tv.data.jio.JioStreamData
import `is`.live.tv.data.jio.FastUrlMacroReplacer
import `is`.live.tv.data.jio.PenguPlayRepository
import `is`.live.tv.data.jio.SamsungTvPlusRepository
import `is`.live.tv.data.jio.XiaomiTvPlusRepository
import `is`.live.tv.data.jio.ZeeRepository
import `is`.live.tv.data.model.BufferPreset
import `is`.live.tv.data.model.Channel
import `is`.live.tv.data.model.StreamPreference
import `is`.live.tv.data.model.StreamSource
import `is`.live.tv.data.prefs.SettingsStore
import `is`.live.tv.data.repo.CatalogRepository
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicReference

data class VideoQualityOption(val maxHeight: Int, val label: String)
data class AudioTrackOption(val groupIndex: Int, val trackIndex: Int, val label: String, val languageCode: String)
data class SubtitleTrackOption(val groupIndex: Int, val trackIndex: Int, val label: String, val languageCode: String)
data class ActiveStreamSnapshot(val channel: Channel, val candidate: PlaybackCandidate?)

@OptIn(UnstableApi::class)
class TvPlayerManager(
    private val context: Context,
    private val surfaceView: SurfaceView,
    private val textureView: TextureView? = null,
    private val listener: Listener,
    initialBufferPreset: BufferPreset = BufferPreset.BALANCED,
    initialUseTextureView: Boolean = false,
    private val settingsStore: SettingsStore? = null,
    private val isCncAvailable: () -> Boolean = { true },
    private val isClownAvailable: () -> Boolean = { true },
    private val isPenguAvailable: () -> Boolean = { true }
) {

    interface Listener {
        fun onPlaybackStateChanged(isBuffering: Boolean, isPlaying: Boolean)
        fun onVideoSizeChanged(width: Int, height: Int, pixelWidthHeightRatio: Float)
        fun onTracksUpdated()
        fun onSourceInfoChanged(label: String)
        fun onSourceSucceeded(channelNormalizedName: String, provider: String)
        fun onChannelFailed(message: String)
        fun onNeedsCatalogRefresh() {}
        fun onRequestPrefetchNeighbours(channel: Channel) {}
        fun onCatchupStateChanged(request: CatchupRequest?) {}
        fun onCuesChanged(text: String) {}
        fun onCueLinesChanged(lines: List<String>) { onCuesChanged(lines.joinToString("\n")) }
        fun onFirstFrameRendered() {}
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newCachedThreadPool()
    private val session = PlaybackSession()
    private val activeHttpConn = AtomicReference<HttpURLConnection?>(null)
    private val latestHdneaToken = AtomicReference<String>("")
    private var currentFallbackFuture: Future<*>? = null
    private var tokenRefreshFuture: Future<*>? = null

    private var bufferPreset: BufferPreset = initialBufferPreset
    private var penguDeepBufferActive: Boolean = false
    private var useTextureView: Boolean = initialUseTextureView && textureView != null

    private var activeChannel: Channel? = null
    private var activePreferredProvider: String? = null
    private var activePreferredLangName: String? = null
    private var activePreferredLangOrder: List<String> = emptyList()
    private var activeCandidate: PlaybackCandidate? = null
    private var activeCatchup: CatchupRequest? = null
    private var activeJioChannelIdForRefresh: String? = null
    private var candidates: MutableList<PlaybackCandidate> = mutableListOf()
    private var candidateIndex = -1
    private var preferredLangCode: String? = null
    private var preferredLangCodes: List<String> = emptyList()
    private var activeMaxHeight: Int = 0
    private var activeExactHeight: Int = 0
    private var isStoppedForBackground = false
    private var isUserPaused = false
    private var lastGen: Long = 0L
    private var lastHttpErrorCode: Int = 0
    private var lastFailureReason: String? = null
    private var appliedAudioOverrideForCurrentSource: Boolean = false
    private var autoRetryCount: Int = 0
    private var cncTokenRetriedThisTune: Boolean = false
    private val lastLiveCncFetchByBase = ConcurrentHashMap<String, Long>()
    private val loadErrorPolicy = JioLoadErrorHandlingPolicy()
    private val clearStaleCuesRunnable = Runnable {
        listener.onCueLinesChanged(emptyList())
    }

    private val autoRetryRunnable = Runnable {
        val ch = activeChannel ?: return@Runnable
        if (isStoppedForBackground || isUserPaused) return@Runnable
        val gen = currentActiveGeneration()
        if (gen < 0) return@Runnable
        val catchup = activeCatchup
        if (catchup != null) {
            playCatchup(ch, catchup)
        } else {
            startTuneInternal(ch, activePreferredProvider, activePreferredLangName, activeMaxHeight, isAutoRetry = true)
        }
    }

    private val tokenRefreshRunnable = object : Runnable {
        override fun run() {
            val jioId = activeJioChannelIdForRefresh ?: return
            val store = settingsStore ?: return
            if (isStoppedForBackground || isUserPaused || !store.jioTvEnabled || !store.isJioLoggedIn) return
            val gen = lastGen
            val catchupParams = activeCatchup?.toParams()
            tokenRefreshFuture?.cancel(true)
            tokenRefreshFuture = ioExecutor.submit {
                try {
                    val res = JioApiClient.getStreamUrl(
                        cacheDir = context.filesDir,
                        settings = store,
                        channelId = jioId,
                        allowRefreshRetry = true,
                        thirdParty = false,
                        useCache = false,
                        catchup = catchupParams
                    )
                    val data = res.getOrNull() ?: return@submit
                    if (!session.isActiveGeneration(gen)) return@submit
                    val newToken = JioApiClient.extractHdneaToken(data.streamUrl)
                    if (newToken.isNotBlank()) {
                        latestHdneaToken.set(newToken)
                        mainHandler.post {
                            if (session.isActiveGeneration(gen)) {
                                scheduleNextTokenRefresh(data.streamUrl)
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            val buffering = playbackState == Player.STATE_BUFFERING
            val playing = playbackState == Player.STATE_READY && player.playWhenReady
            listener.onPlaybackStateChanged(buffering, playing)
            if (playbackState == Player.STATE_READY) {
                lastHttpErrorCode = 0
                lastFailureReason = null
                autoRetryCount = 0
                mainHandler.removeCallbacks(autoRetryRunnable)
                val ch = activeChannel
                val cand = activeCandidate
                if (activeCatchup != null) {
                    listener.onSourceInfoChanged("Replay · ${activeCatchup!!.title}")
                }
                if (ch != null && cand != null) {
                    listener.onSourceSucceeded(ch.normalizedName, cand.provider)
                    if (activeCatchup == null) {
                        listener.onRequestPrefetchNeighbours(ch)
                    }
                }
            } else if (playbackState == Player.STATE_ENDED && activeCatchup != null) {
                // Return to live seamlessly when a catch-up replay finishes
                val ch = activeChannel
                if (ch != null) {
                    goLive()
                }
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                listener.onVideoSizeChanged(
                    videoSize.width,
                    videoSize.height,
                    videoSize.pixelWidthHeightRatio
                )
            }
        }

        override fun onRenderedFirstFrame() {
            listener.onFirstFrameRendered()
        }

        override fun onCues(cueGroup: CueGroup) {
            mainHandler.removeCallbacks(clearStaleCuesRunnable)
            if (settingsStore?.captionsEnabledByDefault == false &&
                player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
            ) {
                listener.onCueLinesChanged(emptyList())
                return
            }
            val cleaned = cleanCueLines(cueGroup.cues.mapNotNull { it.text?.toString() })
            listener.onCueLinesChanged(cleaned)
            if (cleaned.isNotEmpty()) {
                mainHandler.postDelayed(clearStaleCuesRunnable, STALE_CUE_TTL_MS)
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (activeExactHeight > 0) {
                var maxSupported = -1
                var hasExact = false
                var selectedHeight = -1
                for (g in tracks.groups) {
                    if (g.type != C.TRACK_TYPE_VIDEO) continue
                    for (i in 0 until g.length) {
                        if (!g.isTrackSupported(i)) continue
                        val h = g.getTrackFormat(i).height
                        if (h <= 0) continue
                        if (h == activeExactHeight) hasExact = true
                        if (h <= activeExactHeight && h > maxSupported) maxSupported = h
                        if (g.isSelected && g.isTrackSelected(i)) selectedHeight = h
                    }
                }
                val desiredHeight = if (hasExact) activeExactHeight else maxSupported
                if (desiredHeight > 0 && selectedHeight != desiredHeight) {
                    applyTrackConstraints(clearAudioOverride = false, clearVideoOverride = false)
                }
            }
            if (!appliedAudioOverrideForCurrentSource) {
                val order = buildEffectiveAudioLanguageOrder(activePreferredLangName, activePreferredLangOrder)
                for (lang in order) {
                    if (applyPreferredAudioByNameOrCode(tracks, lang)) {
                        appliedAudioOverrideForCurrentSource = true
                        break
                    }
                }
            }
            listener.onTracksUpdated()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                isUserPaused = false
                player.seekToDefaultPosition()
                player.prepare()
                player.playWhenReady = true
                return
            }
            val cause = error.cause
            if (activeCandidate?.provider.equals("ZeeRepo", ignoreCase = true)) {
                ZeeRepository.markDead(activeCandidate?.url)
            }
            if (cause is HttpDataSource.InvalidResponseCodeException) {
                lastHttpErrorCode = cause.responseCode
                lastFailureReason = "HTTP ${cause.responseCode}"
                val failUri = cause.dataSpec.uri
                android.util.Log.i(
                    "CncCatchup",
                    "httpError code=${cause.responseCode} catchup=${activeCatchup != null} host=${failUri.host} path=${failUri.path}"
                )
                // If JioTV or CNCVerse returned 403 mid-play, invalidate cached tokens and refresh live.
                // When JioTV has a fallback candidate and this isn't replay/mid-play, fall through fast;
                // for CNCVerse, attempt a single live catalog token refresh before failing over so
                // server-side HMAC rotation heals automatically instead of dying across all candidates.
                if (cause.responseCode == 403) {
                    activeJioChannelIdForRefresh?.let { JioApiClient.invalidatePrefetch(it) }
                    val hasFallbackCand = activeCatchup == null && (candidateIndex + 1 < candidates.size)
                    val maxRefreshAttempts = if (hasFallbackCand) 0 else MAX_AUTO_RETRIES
                    if (activeJioChannelIdForRefresh != null && maxRefreshAttempts > 0) {
                        val gen = currentActiveGeneration()
                        if (gen >= 0 && autoRetryCount < maxRefreshAttempts) {
                            autoRetryCount++
                            refreshAndRestartCurrentJio(gen)
                            return
                        }
                    } else if (activeCatchup == null && !cncTokenRetriedThisTune) {
                        val failedCand = activeCandidate
                        val ch = activeChannel
                        if (failedCand != null && ch != null && StreamResolver.isCncCandidate(failedCand, ch)) {
                            val addonBase = ch.sources.getOrNull(failedCand.sourceIndex)?.addonBase
                                ?: ch.sources.firstOrNull {
                                    StreamResolver.sourceTier(it) == "CNCVerse" && it.addonBase.isNotBlank()
                                }?.addonBase
                                ?: ""
                            val gen = currentActiveGeneration()
                            if (gen >= 0 && addonBase.isNotBlank()) {
                                mainHandler.post {
                                    if (!session.isActiveGeneration(gen)) return@post
                                    refreshCncTokensAndReplayAsync(
                                        gen = gen,
                                        failedOrExpiredCand = failedCand,
                                        addonBase = addonBase,
                                        reason = "Refreshing CNCVerse token..."
                                    )
                                }
                                return
                            }
                        }
                    }
                }
            } else if (lastFailureReason == null) {
                lastFailureReason = cause?.message?.take(60)
            }
            val gen = currentActiveGeneration()
            if (gen >= 0) {
                if (activeCatchup != null) {
                    val catchupErr = lastFailureReason ?: error.errorCodeName
                    mainHandler.post {
                        if (!session.isActiveGeneration(gen)) return@post
                        listener.onPlaybackStateChanged(isBuffering = false, isPlaying = false)
                        listener.onChannelFailed("Replay unavailable ($catchupErr)")
                    }
                    return
                }
                mainHandler.post { tryNextCandidateOrFallback(gen) }
            }
        }
    }

    private var trackSelector: DefaultTrackSelector? = null
    private var bandwidthMeter: DefaultBandwidthMeter? = null
    private var player: ExoPlayer = buildPlayer()

    private fun buildPlayer(): ExoPlayer {
        val selector = DefaultTrackSelector(context.applicationContext).apply {
            parameters = buildUponParameters()
                .setAllowVideoMixedMimeTypeAdaptiveness(true)
                .setAllowVideoNonSeamlessAdaptiveness(true)
                .setForceLowestBitrate(false)
                .build()
        }
        trackSelector = selector

        val bwMeter = DefaultBandwidthMeter.Builder(context.applicationContext)
            .setInitialBitrateEstimate(INITIAL_BITRATE_ESTIMATE_BPS)
            .build()
        bandwidthMeter = bwMeter

        val minBuf = if (penguDeepBufferActive) maxOf(bufferPreset.minBufferMs, PENGU_MIN_BUFFER_MS) else bufferPreset.minBufferMs
        val maxBuf = if (penguDeepBufferActive) maxOf(bufferPreset.maxBufferMs, PENGU_MAX_BUFFER_MS) else bufferPreset.maxBufferMs
        val playBuf = if (penguDeepBufferActive) maxOf(bufferPreset.playbackBufferMs, PENGU_PLAYBACK_BUFFER_MS) else bufferPreset.playbackBufferMs
        val rebuf = if (penguDeepBufferActive) maxOf(bufferPreset.rebufferMs, PENGU_REBUFFER_MS) else bufferPreset.rebufferMs
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(minBuf, maxBuf, playBuf, rebuf)
            .setPrioritizeTimeOverSizeThresholds(true)
            .setBackBuffer(if (penguDeepBufferActive) 20_000 else 8_000, true)
            .build()

        return ExoPlayer.Builder(context.applicationContext)
            .setTrackSelector(selector)
            .setBandwidthMeter(bwMeter)
            .setLoadControl(loadControl)
            .build()
            .apply {
                if (useTextureView && textureView != null) {
                    setVideoTextureView(textureView)
                } else {
                    surfaceView.setSecure(false)
                    setVideoSurfaceView(surfaceView)
                }
                playWhenReady = true
                addListener(playerListener)
            }
    }

    fun setUseTextureView(enable: Boolean) {
        val targetUseTexture = enable && textureView != null
        if (useTextureView == targetUseTexture) return
        useTextureView = targetUseTexture
        if (useTextureView && textureView != null) {
            player.clearVideoSurfaceView(surfaceView)
            player.setVideoTextureView(textureView)
        } else {
            textureView?.let { player.clearVideoTextureView(it) }
            surfaceView.setSecure(false)
            player.setVideoSurfaceView(surfaceView)
        }
    }

    private fun currentActiveGeneration(): Long =
        if (session.isActiveGeneration(lastGen)) lastGen else -1L

    fun isInCatchup(): Boolean = activeCatchup != null

    fun getCatchupPositionMs(): Long =
        if (activeCatchup != null) player.currentPosition.coerceAtLeast(0L) else 0L

    fun getCatchupDurationMs(): Long {
        val cu = activeCatchup ?: return 0L
        val d = player.duration
        return if (d > 0L && d != C.TIME_UNSET) d else (cu.stopMs - cu.startMs).coerceAtLeast(0L)
    }

    fun seekCatchupTo(posMs: Long) {
        if (activeCatchup == null) return
        val dur = getCatchupDurationMs()
        val clamped = if (dur > 0L) posMs.coerceIn(0L, dur) else posMs.coerceAtLeast(0L)
        player.seekTo(clamped)
    }

    fun seekCatchupBy(deltaMs: Long) {
        if (activeCatchup == null) return
        seekCatchupTo(getCatchupPositionMs() + deltaMs)
    }

    fun playChannel(
        channel: Channel,
        preferredProvider: String?,
        preferredLanguageName: String?,
        defaultMaxHeight: Int,
        preferredLanguageOrder: List<String> = emptyList()
    ) {
        autoRetryCount = 0
        startTuneInternal(
            channel,
            preferredProvider,
            preferredLanguageName,
            defaultMaxHeight,
            isAutoRetry = false,
            explicitSourceIndex = -1,
            preferredLanguageOrder = preferredLanguageOrder
        )
    }

    fun playChannelFromSource(
        channel: Channel,
        sourceIndex: Int,
        preferredLanguageName: String?,
        defaultMaxHeight: Int,
        preferredLanguageOrder: List<String> = emptyList()
    ) {
        autoRetryCount = 0
        val provider = channel.sources.getOrNull(sourceIndex)?.provider
        startTuneInternal(
            channel,
            provider,
            preferredLanguageName,
            defaultMaxHeight,
            isAutoRetry = false,
            explicitSourceIndex = sourceIndex,
            preferredLanguageOrder = preferredLanguageOrder
        )
    }

    private fun startTuneInternal(
        channel: Channel,
        preferredProvider: String?,
        preferredLanguageName: String?,
        defaultMaxHeight: Int,
        isAutoRetry: Boolean,
        explicitSourceIndex: Int = -1,
        preferredLanguageOrder: List<String> = activePreferredLangOrder
    ) {
        cancelInFlightFallback()
        cancelTokenRefresh()
        mainHandler.removeCallbacks(autoRetryRunnable)
        player.stop()
        player.clearMediaItems()

        isStoppedForBackground = false
        isUserPaused = false
        lastHttpErrorCode = 0
        lastFailureReason = null
        appliedAudioOverrideForCurrentSource = false
        cncTokenRetriedThisTune = false
        activeCatchup = null
        activeJioChannelIdForRefresh = null
        latestHdneaToken.set("")
        mainHandler.removeCallbacks(clearStaleCuesRunnable)
        listener.onCatchupStateChanged(null)
        listener.onCueLinesChanged(emptyList())

        val effectiveLangOrder = buildEffectiveAudioLanguageOrder(preferredLanguageName, preferredLanguageOrder)
        val cncEnabled = (settingsStore?.cncVerseEnabled ?: true) &&
            (settingsStore?.cncJioEnabled ?: true) &&
            isCncAvailable() &&
            !channel.isCustomPlaylist
        val clownEnabled = (settingsStore?.cncVerseEnabled ?: true) &&
            (settingsStore?.clownIptvEnabled ?: true) &&
            isClownAvailable() &&
            !channel.isCustomPlaylist
        val penguEnabled = (settingsStore?.penguEnabled ?: false) && isPenguAvailable()
        val order = settingsStore?.sourceOrder ?: SettingsStore.DEFAULT_SOURCE_ORDER
        val gen = session.startNewTune(
            channel,
            preferredProvider,
            cncEnabled = cncEnabled,
            sourceOrder = order,
            preferredLanguageOrder = effectiveLangOrder
        )
        lastGen = gen
        activeChannel = channel
        activePreferredProvider = preferredProvider
        activePreferredLangName = preferredLanguageName
        activePreferredLangOrder = preferredLanguageOrder
        activeCandidate = null
        preferredLangCode = mapLanguageToIso(preferredLanguageName)
        preferredLangCodes = effectiveLangOrder.mapNotNull { mapLanguageToIso(it) }.distinct()
        activeMaxHeight = defaultMaxHeight
        activeExactHeight = defaultMaxHeight

        if (cncEnabled && !isAutoRetry && StreamResolver.hasAnyExpiredDirectToken(channel)) {
            listener.onNeedsCatalogRefresh()
        }

        candidates = StreamResolver.buildDirectCandidates(
            channel = channel,
            preferredProvider = preferredProvider,
            notInPlanIds = settingsStore?.notInPlanChannels.orEmpty(),
            isJioLoggedIn = settingsStore?.isJioLoggedIn ?: false,
            jioEnabled = settingsStore?.jioTvEnabled ?: true,
            cncEnabled = cncEnabled,
            clownEnabled = clownEnabled,
            zeeEnabled = settingsStore?.zeeRepoEnabled ?: true,
            samsungEnabled = settingsStore?.samsungTvEnabled ?: true,
            xiaomiEnabled = settingsStore?.xiaomiTvEnabled ?: true,
            tclEnabled = settingsStore?.tclTvEnabled ?: true,
            iptvOrgEnabled = settingsStore?.publicIptvEnabled ?: false,
            penguEnabled = penguEnabled,
            streamPreference = settingsStore?.streamPreference ?: StreamPreference.DASH_FIRST,
            preferredLanguageName = preferredLanguageName,
            explicitSourceIndex = explicitSourceIndex,
            sourceOrder = order,
            preferredLanguageOrder = effectiveLangOrder
        ).toMutableList()
        candidateIndex = -1
        applyTrackConstraints(clearAudioOverride = true, clearVideoOverride = true)

        if (candidates.isEmpty()) {
            tryBridgeFallbackAsync(gen)
        } else {
            tryNextCandidateOrFallback(gen)
        }
    }

    fun playCatchup(channel: Channel, request: CatchupRequest) {
        val store = settingsStore ?: return
        if (!store.jioTvEnabled || !store.isJioLoggedIn) {
            listener.onChannelFailed("Sign in to JioTV to play catch-up")
            return
        }
        cancelInFlightFallback()
        cancelTokenRefresh()
        mainHandler.removeCallbacks(autoRetryRunnable)
        player.stop()
        player.clearMediaItems()

        isStoppedForBackground = false
        isUserPaused = false
        autoRetryCount = 0
        lastHttpErrorCode = 0
        lastFailureReason = null
        candidates.clear()
        candidateIndex = -1
        activeChannel = channel
        activeCatchup = request
        activeCandidate = null
        activeJioChannelIdForRefresh = null
        latestHdneaToken.set("")
        mainHandler.removeCallbacks(clearStaleCuesRunnable)
        listener.onCueLinesChanged(emptyList())
        val gen = session.startNewTune(channel, null, cncEnabled = false)
        lastGen = gen
        listener.onCatchupStateChanged(request)
        listener.onPlaybackStateChanged(isBuffering = true, isPlaying = false)
        listener.onSourceInfoChanged("Loading replay · ${request.title}")

        currentFallbackFuture = ioExecutor.submit {
            val res = JioApiClient.getStreamUrl(
                cacheDir = context.filesDir,
                settings = store,
                channelId = request.channelId,
                allowRefreshRetry = true,
                thirdParty = false,
                useCache = false,
                catchup = request.toParams()
            )
            val dataOrNull = res.getOrNull()
            android.util.Log.i(
                "CncCatchup",
                "geturl ch=${request.channelId} srno=${request.srno} ok=${dataOrNull != null} " +
                    "isMpd=${dataOrNull?.isMpd} host=${dataOrNull?.streamUrl?.let { runCatching { Uri.parse(it).host }.getOrNull() }} " +
                    "err=${res.exceptionOrNull()?.message}"
            )
            mainHandler.post {
                if (!session.isActiveGeneration(gen)) return@post
                val data = dataOrNull
                if (data == null) {
                    listener.onPlaybackStateChanged(isBuffering = false, isPlaying = false)
                    activeCatchup = null
                    listener.onCatchupStateChanged(null)
                    listener.onChannelFailed(res.exceptionOrNull()?.message ?: "Replay unavailable")
                    return@post
                }
                activeJioChannelIdForRefresh = request.channelId
                val tok = JioApiClient.extractHdneaToken(data.streamUrl)
                latestHdneaToken.set(tok)
                scheduleNextTokenRefresh(data.streamUrl)
                prepareCandidate(jioStreamDataToCandidate(data, 0, "JioTV Catchup"))
            }
        }
    }

    /**
     * Jumps back to the live broadcast (from pause OR catch-up), refreshing the JioTV
     * `__hdnea__` token automatically if it expired while paused so resume never hits HTTP 403.
     */
    fun goLive(): Boolean {
        val ch = activeChannel ?: return false
        val wasCatchup = activeCatchup != null
        val wasPaused = isUserPaused
        isUserPaused = false
        mainHandler.removeCallbacks(autoRetryRunnable)

        if (wasCatchup || isStoppedForBackground ||
            player.playbackState == Player.STATE_IDLE ||
            player.playbackState == Player.STATE_ENDED
        ) {
            playChannel(ch, activePreferredProvider, activePreferredLangName, activeMaxHeight)
            return true
        }

        val curTok = latestHdneaToken.get()
        val jioId = activeJioChannelIdForRefresh
        val tokenNearExpiry = curTok.isNotBlank() && run {
            val exp = JioApiClient.extractTokenExpiryEpochSec(curTok)
            exp > 0L && (exp - JioClock.nowMs() / 1000L) < 35L
        }
        if (jioId != null && tokenNearExpiry) {
            // Re-fetch a fresh URL instead of resuming onto an expired 403 token
            playChannel(ch, activePreferredProvider, activePreferredLangName, activeMaxHeight)
            return true
        }

        if (player.isCurrentMediaItemLive) {
            player.seekToDefaultPosition()
        }
        player.playWhenReady = true
        return wasPaused || wasCatchup
    }

    fun getActiveStreamSnapshot(): ActiveStreamSnapshot? {
        val ch = activeChannel ?: return null
        return ActiveStreamSnapshot(ch, activeCandidate)
    }

    fun getActiveJioToken(): String = latestHdneaToken.get()

    fun prefetchJioChannelAsync(jioChannelId: String) {
        val store = settingsStore ?: return
        if (!store.jioTvEnabled || !store.isJioLoggedIn || jioChannelId.isBlank()) return
        ioExecutor.execute {
            try {
                JioApiClient.prefetchStreamUrl(context.filesDir, store, jioChannelId)
            } catch (_: Exception) {
            }
        }
    }

    fun prefetchRedirectAsync(url: String) {
        if (!url.contains("jmp2.uk/")) return
        ioExecutor.execute {
            try {
                SamsungTvPlusRepository.resolveAndCacheRedirect(url)
            } catch (_: Exception) {
            }
        }
    }

    fun updatePreferences(
        preferredLanguageName: String?,
        defaultMaxHeight: Int,
        preferredLanguageOrder: List<String> = activePreferredLangOrder
    ) {
        activePreferredLangName = preferredLanguageName
        activePreferredLangOrder = preferredLanguageOrder
        preferredLangCode = mapLanguageToIso(preferredLanguageName)
        preferredLangCodes = buildEffectiveAudioLanguageOrder(preferredLanguageName, preferredLanguageOrder)
            .mapNotNull { mapLanguageToIso(it) }
            .distinct()
        activeMaxHeight = defaultMaxHeight
        activeExactHeight = defaultMaxHeight
        appliedAudioOverrideForCurrentSource = false
        applyTrackConstraints(clearAudioOverride = false, clearVideoOverride = defaultMaxHeight <= 0)
    }

    fun updateBufferSettings(preset: BufferPreset) {
        if (bufferPreset == preset) return
        bufferPreset = preset
        val old = player
        old.removeListener(playerListener)
        old.release()
        player = buildPlayer()
        val ch = activeChannel
        if (ch != null && !isStoppedForBackground) {
            playChannel(ch, activePreferredProvider, activePreferredLangName, activeMaxHeight, activePreferredLangOrder)
        }
    }

    fun stopForBackground() {
        isStoppedForBackground = true
        isUserPaused = false
        session.invalidate()
        cancelInFlightFallback()
        cancelTokenRefresh()
        mainHandler.removeCallbacks(autoRetryRunnable)
        player.playWhenReady = false
        player.stop()
        player.clearMediaItems()
        mainHandler.removeCallbacks(clearStaleCuesRunnable)
        listener.onCueLinesChanged(emptyList())
        listener.onPlaybackStateChanged(isBuffering = false, isPlaying = false)
    }

    fun resumeCurrentChannel() {
        if (!isStoppedForBackground) return
        isUserPaused = false
        val ch = activeChannel ?: return
        val catchup = activeCatchup
        if (catchup != null) {
            playCatchup(ch, catchup)
        } else {
            playChannel(ch, activePreferredProvider, activePreferredLangName, activeMaxHeight)
        }
    }

    fun isPaused(): Boolean = isUserPaused

    fun togglePauseResume(resumeFromLive: Boolean = settingsStore?.resumeFromLive ?: true): Boolean {
        if (activeChannel == null) return false
        return if (!isUserPaused) {
            isUserPaused = true
            cancelTokenRefresh()
            player.playWhenReady = false
            listener.onPlaybackStateChanged(isBuffering = false, isPlaying = false)
            true
        } else if (resumeFromLive && activeCatchup == null) {
            goLive()
            false
        } else {
            isUserPaused = false
            val curTok = latestHdneaToken.get()
            val jioId = activeJioChannelIdForRefresh
            val nearExpiry = curTok.isNotBlank() && run {
                val exp = JioApiClient.extractTokenExpiryEpochSec(curTok)
                exp > 0L && (exp - JioClock.nowMs() / 1000L) < 25L
            }
            if (jioId != null && nearExpiry) {
                val ch = activeChannel
                val cu = activeCatchup
                if (ch != null && cu != null) playCatchup(ch, cu)
                else if (ch != null) goLive()
            } else {
                player.playWhenReady = true
            }
            false
        }
    }

    private fun refreshAndRestartCurrentJio(gen: Long) {
        val jioId = activeJioChannelIdForRefresh ?: return
        val store = settingsStore ?: return
        val catchupParams = activeCatchup?.toParams()
        listener.onPlaybackStateChanged(isBuffering = true, isPlaying = false)
        listener.onSourceInfoChanged("Refreshing stream...")
        currentFallbackFuture = ioExecutor.submit {
            val res = JioApiClient.getStreamUrl(
                cacheDir = context.filesDir,
                settings = store,
                channelId = jioId,
                allowRefreshRetry = true,
                thirdParty = false,
                useCache = false,
                catchup = catchupParams
            )
            mainHandler.post {
                if (!session.isActiveGeneration(gen)) return@post
                val data = res.getOrNull()
                if (data == null) {
                    tryNextCandidateOrFallback(gen)
                    return@post
                }
                val tok = JioApiClient.extractHdneaToken(data.streamUrl)
                latestHdneaToken.set(tok)
                scheduleNextTokenRefresh(data.streamUrl)
                prepareCandidate(jioStreamDataToCandidate(data, activeCandidate?.sourceIndex ?: 0, if (catchupParams != null) "JioTV Catchup" else "JioTV"))
            }
        }
    }

    private fun scheduleNextTokenRefresh(streamUrl: String) {
        mainHandler.removeCallbacks(tokenRefreshRunnable)
        val token = JioApiClient.extractHdneaToken(streamUrl)
        if (token.isBlank()) return
        val expSec = JioApiClient.extractTokenExpiryEpochSec(token)
        if (expSec <= 0L) return
        val nowSec = JioClock.nowMs() / 1000L
        val remainingSec = expSec - nowSec
        val delayMs = ((remainingSec - 28L).coerceAtLeast(15L)).coerceAtMost(900L) * 1000L
        mainHandler.postDelayed(tokenRefreshRunnable, delayMs)
    }

    private fun cancelTokenRefresh() {
        mainHandler.removeCallbacks(tokenRefreshRunnable)
        tokenRefreshFuture?.cancel(true)
        tokenRefreshFuture = null
    }

    private fun cancelInFlightFallback() {
        currentFallbackFuture?.cancel(true)
        currentFallbackFuture = null
        activeHttpConn.getAndSet(null)?.let { conn ->
            ioExecutor.execute {
                try {
                    conn.disconnect()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun tryNextCandidateOrFallback(gen: Long) {
        if (!session.isActiveGeneration(gen)) return
        candidateIndex++
        if (candidateIndex < candidates.size) {
            var cand = candidates[candidateIndex]
            val ch = activeChannel
            if (StreamResolver.isCncCandidate(cand, ch)) {
                val addonBase = ch?.sources?.getOrNull(cand.sourceIndex)?.addonBase.orEmpty()
                if (addonBase.isNotBlank()) {
                    val freshWildcard = CatalogRepository.getLatestCncToken(addonBase)
                    if (freshWildcard.isNotBlank()) {
                        val candExp = JioApiClient.extractTokenExpiryEpochSec(
                            JioApiClient.extractHdneaToken(cand.cookie.ifBlank { cand.url })
                        )
                        val freshExp = JioApiClient.extractTokenExpiryEpochSec(freshWildcard)
                        if (StreamResolver.isCandidateTokenExpired(cand) || freshExp >= candExp) {
                            cand = StreamResolver.applyHdneaTokenToCandidate(cand, freshWildcard)
                            candidates[candidateIndex] = cand
                        }
                    }
                    if (StreamResolver.isCandidateTokenExpired(cand) && !cncTokenRetriedThisTune) {
                        refreshCncTokensAndReplayAsync(
                            gen = gen,
                            failedOrExpiredCand = cand,
                            addonBase = addonBase,
                            reason = "Refreshing CNCVerse token..."
                        )
                        return
                    }
                }
            }
            when (cand) {
                is PlaybackCandidate.JioAuthLazy -> resolveJioLazyCandidateAsync(gen, cand)
                is PlaybackCandidate.ZeeAuthLazy -> resolveZeeLazyCandidateAsync(gen, cand)
                is PlaybackCandidate.PenguAuthLazy -> resolvePenguLazyCandidateAsync(gen, cand)
                is PlaybackCandidate.DirectHls -> {
                    activeJioChannelIdForRefresh = null
                    cancelTokenRefresh()
                    val hydrated = hydrateFastMacrosIfNeeded(cand)
                    if (XiaomiTvPlusRepository.isPlutoUrl(hydrated.url) &&
                        hydrated.headers.keys.none { it.equals("authorization", ignoreCase = true) }
                    ) {
                        resolvePlutoTokenAndPrepareAsync(gen, hydrated)
                    } else {
                        prepareCandidate(hydrated)
                    }
                }
                else -> {
                    activeJioChannelIdForRefresh = null
                    cancelTokenRefresh()
                    prepareCandidate(cand)
                }
            }
        } else {
            tryBridgeFallbackAsync(gen)
        }
    }

    private fun refreshCncTokensAndReplayAsync(
        gen: Long,
        failedOrExpiredCand: PlaybackCandidate,
        addonBase: String,
        reason: String
    ) {
        val ch = activeChannel ?: run {
            tryNextCandidateOrFallback(gen)
            return
        }
        cncTokenRetriedThisTune = true
        val now = System.currentTimeMillis()
        val existingFresh = CatalogRepository.getLatestCncToken(addonBase)
        val candTok = JioApiClient.extractHdneaToken(failedOrExpiredCand.cookie.ifBlank { failedOrExpiredCand.url })
        val lastFetch = lastLiveCncFetchByBase[addonBase] ?: 0L
        if (existingFresh.isNotBlank() && existingFresh != candTok && (now - lastFetch) < 45_000L) {
            val healed = StreamResolver.applyHdneaTokenToCandidate(failedOrExpiredCand, existingFresh)
            if (!StreamResolver.isCandidateTokenExpired(healed)) {
                prepareCandidate(healed)
                return
            }
        }
        if ((now - lastFetch) < 20_000L) {
            tryNextCandidateOrFallback(gen)
            return
        }
        lastLiveCncFetchByBase[addonBase] = now
        listener.onPlaybackStateChanged(isBuffering = true, isPlaying = false)
        listener.onSourceInfoChanged(reason)
        currentFallbackFuture = ioExecutor.submit {
            val fresh = try {
                CatalogRepository.fetchFreshCncChannel(
                    addonBase = addonBase,
                    targetName = ch.name,
                    targetNormalizedName = ch.normalizedName,
                    preferredProvider = failedOrExpiredCand.provider
                )
            } catch (_: Exception) {
                null
            }
            mainHandler.post {
                if (!session.isActiveGeneration(gen)) return@post
                if (fresh == null || (fresh.specs.isEmpty() && fresh.wildcardToken.isBlank())) {
                    tryNextCandidateOrFallback(gen)
                    return@post
                }
                listener.onNeedsCatalogRefresh()

                val freshSrcIdx = failedOrExpiredCand.sourceIndex
                val pref = settingsStore?.streamPreference ?: StreamPreference.DASH_FIRST
                val freshCandidates = if (fresh.specs.isNotEmpty()) {
                    val tempChannel = ch.copy(
                        sources = listOf(
                            StreamSource(
                                addonBase = fresh.addonBase,
                                rawCncId = fresh.rawCncId,
                                provider = fresh.provider.ifBlank { failedOrExpiredCand.provider },
                                streams = fresh.specs
                            )
                        )
                    )
                    StreamResolver.buildDirectCandidates(
                        channel = tempChannel,
                        preferredProvider = failedOrExpiredCand.provider,
                        streamPreference = pref
                    ).map { c ->
                        val withIdx = when (c) {
                            is PlaybackCandidate.DirectDashClearKey -> c.copy(sourceIndex = freshSrcIdx)
                            is PlaybackCandidate.DirectDashWidevine -> c.copy(sourceIndex = freshSrcIdx)
                            is PlaybackCandidate.DirectHls -> c.copy(sourceIndex = freshSrcIdx)
                            is PlaybackCandidate.BridgeProxyHls -> c.copy(sourceIndex = freshSrcIdx)
                            is PlaybackCandidate.JioAuthLazy,
                            is PlaybackCandidate.ZeeAuthLazy,
                            is PlaybackCandidate.PenguAuthLazy -> c
                        }
                        if (fresh.wildcardToken.isNotBlank()) {
                            StreamResolver.applyHdneaTokenToCandidate(withIdx, fresh.wildcardToken)
                        } else {
                            withIdx
                        }
                    }
                } else {
                    emptyList()
                }

                if (fresh.wildcardToken.isNotBlank()) {
                    for (i in (candidateIndex + 1).coerceAtLeast(0) until candidates.size) {
                        val c = candidates[i]
                        if (StreamResolver.isCncCandidate(c, ch)) {
                            candidates[i] = StreamResolver.applyHdneaTokenToCandidate(c, fresh.wildcardToken)
                        }
                    }
                }

                if (freshCandidates.isNotEmpty()) {
                    val startAt = candidateIndex.coerceIn(0, candidates.size)
                    for (i in candidates.size - 1 downTo startAt) {
                        if (candidates[i].sourceIndex == freshSrcIdx) {
                            candidates.removeAt(i)
                        }
                    }
                    val insertPos = startAt.coerceIn(0, candidates.size)
                    candidates.addAll(insertPos, freshCandidates)
                    candidateIndex = insertPos - 1
                    tryNextCandidateOrFallback(gen)
                } else if (fresh.wildcardToken.isNotBlank()) {
                    val healed = StreamResolver.applyHdneaTokenToCandidate(failedOrExpiredCand, fresh.wildcardToken)
                    prepareCandidate(healed)
                } else {
                    tryNextCandidateOrFallback(gen)
                }
            }
        }
    }

    private fun hydrateFastMacrosIfNeeded(cand: PlaybackCandidate.DirectHls): PlaybackCandidate.DirectHls {
        if (!FastUrlMacroReplacer.hasUnresolvedMacros(cand.url)) return cand
        val title = activeChannel?.name.orEmpty()
        val replaced = when {
            cand.provider.equals(XiaomiTvPlusRepository.PROVIDER_XIAOMI, ignoreCase = true) ->
                FastUrlMacroReplacer.replaceForXiaomi(
                    url = cand.url,
                    channelTitle = title,
                    country = settingsStore?.xiaomiRegion?.takeIf { it != "all" } ?: "in"
                )
            cand.provider.equals("TCLPlus", ignoreCase = true) ->
                FastUrlMacroReplacer.replaceForTcl(
                    url = cand.url,
                    channelTitle = title,
                    country = settingsStore?.tclRegion?.takeIf { it != "all" } ?: "us"
                )
            else -> cand.url
        }
        return if (replaced == cand.url) cand else cand.copy(url = replaced)
    }

    private fun resolvePlutoTokenAndPrepareAsync(gen: Long, cand: PlaybackCandidate.DirectHls) {
        listener.onPlaybackStateChanged(isBuffering = true, isPlaying = false)
        listener.onSourceInfoChanged("${cand.provider} · Authorizing...")
        currentFallbackFuture = ioExecutor.submit {
            val token = XiaomiTvPlusRepository.getPlutoBearerToken()
            mainHandler.post {
                if (!session.isActiveGeneration(gen)) return@post
                val updated = if (!token.isNullOrBlank()) {
                    val nextHeaders = LinkedHashMap<String, String>(cand.headers)
                    nextHeaders["authorization"] = "Bearer $token"
                    nextHeaders.putIfAbsent("plutotv-device-dnt", "1")
                    cand.copy(headers = nextHeaders)
                } else {
                    cand
                }
                prepareCandidate(updated)
            }
        }
    }

    private fun resolvePenguLazyCandidateAsync(gen: Long, lazy: PlaybackCandidate.PenguAuthLazy) {
        val store = settingsStore
        if (store != null && (!store.penguEnabled || !isPenguAvailable())) {
            tryNextCandidateOrFallback(gen)
            return
        }
        listener.onPlaybackStateChanged(isBuffering = true, isPlaying = false)
        listener.onSourceInfoChanged("PenguPlay · Connecting...")
        currentFallbackFuture = ioExecutor.submit {
            val urls = PenguPlayRepository.resolveStreamUrls(lazy.addonBase, lazy.penguId)
            mainHandler.post {
                if (!session.isActiveGeneration(gen)) return@post
                if (urls.isEmpty()) {
                    tryNextCandidateOrFallback(gen)
                    return@post
                }
                activeJioChannelIdForRefresh = null
                cancelTokenRefresh()
                // Queue any extra mirror URLs from this PenguPlay ID for automatic failover
                // before moving on to the next alternate StreamSource.
                if (urls.size > 1) {
                    val insertPos = (candidateIndex + 1).coerceIn(0, candidates.size)
                    val extras = urls.drop(1).map { extraUrl ->
                        PlaybackCandidate.DirectHls(
                            url = extraUrl,
                            userAgent = "LiveTV/1.0 (AndroidTV)",
                            cookie = "",
                            headers = emptyMap(),
                            sourceIndex = lazy.sourceIndex,
                            provider = lazy.provider
                        )
                    }
                    candidates.addAll(insertPos, extras)
                }
                prepareCandidate(
                    PlaybackCandidate.DirectHls(
                        url = urls.first(),
                        userAgent = "LiveTV/1.0 (AndroidTV)",
                        cookie = "",
                        headers = emptyMap(),
                        sourceIndex = lazy.sourceIndex,
                        provider = lazy.provider
                    )
                )
            }
        }
    }

    private fun resolveZeeLazyCandidateAsync(gen: Long, lazy: PlaybackCandidate.ZeeAuthLazy) {
        val store = settingsStore
        if (store != null && !store.zeeRepoEnabled) {
            tryNextCandidateOrFallback(gen)
            return
        }
        if (!ZeeRepository.hasFreshStream(lazy.jioChannelId)) {
            tryNextCandidateOrFallback(gen)
            return
        }
        listener.onPlaybackStateChanged(isBuffering = true, isPlaying = false)
        listener.onSourceInfoChanged("ZeeRepo · Connecting...")
        currentFallbackFuture = ioExecutor.submit {
            val data = ZeeRepository.getStreamDataForChannel(context.filesDir, lazy.jioChannelId, forceRefresh = false)
            mainHandler.post {
                if (!session.isActiveGeneration(gen)) return@post
                if (data == null) {
                    tryNextCandidateOrFallback(gen)
                    return@post
                }
                activeJioChannelIdForRefresh = null
                cancelTokenRefresh()
                prepareCandidate(jioStreamDataToCandidate(data, lazy.sourceIndex, lazy.provider))
            }
        }
    }

    private fun jioStreamDataToCandidate(
        data: JioStreamData,
        sourceIndex: Int,
        provider: String
    ): PlaybackCandidate {
        val ua = data.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value.orEmpty()
        val cookie = data.headers.entries.firstOrNull { it.key.equals("Cookie", true) }?.value.orEmpty()
        val extraHeaders = data.headers.filterKeys {
            !it.equals("User-Agent", true) && !it.equals("Cookie", true)
        }
        return when {
            data.isMpd && data.licenseUrl.startsWith("jwk:") -> PlaybackCandidate.DirectDashClearKey(
                url = data.streamUrl,
                licenseUrl = "",
                userAgent = ua,
                cookie = cookie,
                headers = extraHeaders,
                sourceIndex = sourceIndex,
                provider = provider,
                jwkJson = data.licenseUrl.removePrefix("jwk:")
            )
            data.isMpd && data.licenseUrl.isNotBlank() -> PlaybackCandidate.DirectDashWidevine(
                url = data.streamUrl,
                licenseUrl = data.licenseUrl,
                userAgent = ua,
                cookie = cookie,
                headers = extraHeaders,
                sourceIndex = sourceIndex,
                provider = provider,
                licenseHeaders = data.licenseHeaders
            )
            else -> PlaybackCandidate.DirectHls(
                url = data.streamUrl,
                userAgent = ua,
                cookie = cookie,
                headers = extraHeaders,
                sourceIndex = sourceIndex,
                provider = data.providerLabelOr(provider)
            )
        }
    }

    private fun resolveJioLazyCandidateAsync(gen: Long, lazy: PlaybackCandidate.JioAuthLazy) {
        val store = settingsStore
        if (store == null || !store.jioTvEnabled || !store.isJioLoggedIn) {
            tryNextCandidateOrFallback(gen)
            return
        }
        listener.onPlaybackStateChanged(isBuffering = true, isPlaying = false)
        listener.onSourceInfoChanged("JioTV · Connecting...")
        currentFallbackFuture = ioExecutor.submit {
            val res = JioApiClient.getStreamUrl(
                cacheDir = context.filesDir,
                settings = store,
                channelId = lazy.jioChannelId,
                thirdParty = false,
                useCache = true
            )
            mainHandler.post {
                if (!session.isActiveGeneration(gen)) return@post
                val data = res.getOrNull()
                if (data == null) {
                    val err = res.exceptionOrNull()
                    lastFailureReason = when (err) {
                        is JioChannelNotInPlanException -> "Not in Jio plan"
                        is JioSessionExpiredException -> "Jio session expired"
                        else -> err?.message?.take(50) ?: lastFailureReason
                    }
                    tryNextCandidateOrFallback(gen)
                    return@post
                }
                activeJioChannelIdForRefresh = lazy.jioChannelId
                val tok = JioApiClient.extractHdneaToken(data.streamUrl)
                latestHdneaToken.set(tok)
                scheduleNextTokenRefresh(data.streamUrl)
                prepareCandidate(jioStreamDataToCandidate(data, lazy.sourceIndex, lazy.provider))
            }
        }
    }

    private fun JioStreamData.providerLabelOr(fallback: String): String =
        if (this.via.equals("ZeeRepo", ignoreCase = true)) "ZeeRepo" else fallback

    private fun tryBridgeFallbackAsync(gen: Long) {
        val channel = activeChannel ?: return
        val sourceIdx = session.nextBridgeSourceIndex(gen)
        if (sourceIdx < 0) {
            if (!isStoppedForBackground && !isUserPaused && autoRetryCount < MAX_AUTO_RETRIES && activeCatchup == null) {
                autoRetryCount++
                val delayMs = autoRetryCount * 1_500L
                listener.onPlaybackStateChanged(isBuffering = true, isPlaying = false)
                listener.onSourceInfoChanged("Retrying ($autoRetryCount/$MAX_AUTO_RETRIES)...")
                mainHandler.removeCallbacks(autoRetryRunnable)
                mainHandler.postDelayed(autoRetryRunnable, delayMs)
                return
            }
            listener.onPlaybackStateChanged(isBuffering = false, isPlaying = false)
            val msg = when {
                lastHttpErrorCode > 0 -> "Stream unavailable (HTTP $lastHttpErrorCode)"
                !lastFailureReason.isNullOrBlank() -> "Stream unavailable ($lastFailureReason)"
                else -> "Stream unavailable"
            }
            listener.onChannelFailed(msg)
            return
        }
        val source = channel.sources.getOrNull(sourceIdx) ?: run {
            tryBridgeFallbackAsync(gen)
            return
        }

        listener.onPlaybackStateChanged(isBuffering = true, isPlaying = false)
        currentFallbackFuture = ioExecutor.submit {
            val bridgeCandidates = ArrayList<PlaybackCandidate>()
            if (session.isActiveGeneration(gen)) {
                var conn: HttpURLConnection? = null
                try {
                    val encodedId = URLEncoder.encode(source.rawCncId, "UTF-8")
                    val ep = "${source.addonBase}/stream/tv/$encodedId.json"
                    conn = (URL(ep).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 6_000
                        readTimeout = 8_000
                        setRequestProperty("User-Agent", "LiveTV/1.0 (AndroidTV)")
                    }
                    activeHttpConn.set(conn)
                    if (conn.responseCode in 200..299 && session.isActiveGeneration(gen)) {
                        val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                        val parsed = StreamResolver.parseBridgeStreamResponse(body, sourceIdx, source.provider)
                        val liveCncTok = if (source.addonBase.isNotBlank()) {
                            CatalogRepository.getLatestCncToken(source.addonBase)
                        } else ""
                        if (liveCncTok.isNotBlank()) {
                            bridgeCandidates.addAll(
                                parsed.map { StreamResolver.applyHdneaTokenToCandidate(it, liveCncTok) }
                            )
                        } else {
                            bridgeCandidates.addAll(parsed)
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    activeHttpConn.compareAndSet(conn, null)
                    try {
                        conn?.disconnect()
                    } catch (_: Exception) {
                    }
                }
            }

            mainHandler.post {
                if (!session.isActiveGeneration(gen)) return@post
                if (bridgeCandidates.isEmpty()) {
                    tryBridgeFallbackAsync(gen)
                } else {
                    val insertAt = candidates.size
                    candidates.addAll(bridgeCandidates)
                    candidateIndex = insertAt - 1
                    tryNextCandidateOrFallback(gen)
                }
            }
        }
    }

    private fun ensureBufferProfile(isPengu: Boolean) {
        if (penguDeepBufferActive == isPengu) return
        penguDeepBufferActive = isPengu
        val old = player
        old.removeListener(playerListener)
        old.release()
        player = buildPlayer()
    }

    private fun prepareCandidate(cand: PlaybackCandidate) {
        val isPenguStream = cand.provider.equals(PenguPlayRepository.PROVIDER_PENGU, ignoreCase = true)
        ensureBufferProfile(isPenguStream)
        activeCandidate = cand
        appliedAudioOverrideForCurrentSource = false
        val isJioStream = activeJioChannelIdForRefresh != null && cand.url.contains("jio.com", ignoreCase = true)
        val cncAddonBase = if (StreamResolver.isCncCandidate(cand, activeChannel)) {
            activeChannel?.sources?.getOrNull(cand.sourceIndex)?.addonBase?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        if (isJioStream) {
            val tok = JioApiClient.extractHdneaToken(cand.url)
            if (tok.isNotBlank()) latestHdneaToken.set(tok)
        } else if (cncAddonBase != null) {
            val seedTok = cand.cookie.ifBlank { cand.url }
            if (seedTok.contains("__hdnea__=")) {
                CatalogRepository.updateLatestCncToken(cncAddonBase, seedTok, forceUpdate = false)
            }
        }
        val dataSourceFactory = buildHttpDataSourceFactory(
            cand = cand,
            rewriteJioToken = isJioStream,
            cncAddonBase = cncAddonBase
        )
        val formatTag = when (cand) {
            is PlaybackCandidate.DirectDashClearKey -> "DASH"
            is PlaybackCandidate.DirectDashWidevine -> "DASH WV"
            is PlaybackCandidate.DirectHls -> "HLS"
            is PlaybackCandidate.BridgeProxyHls -> "HLS Proxy"
            is PlaybackCandidate.JioAuthLazy -> "JioTV"
            is PlaybackCandidate.ZeeAuthLazy -> "ZeeRepo"
            is PlaybackCandidate.PenguAuthLazy -> "PenguPlay"
        }
        listener.onSourceInfoChanged("${cand.provider} · $formatTag")

        val resolvedUrl = if (cand.url.contains("jmp2.uk/")) {
            val cached = SamsungTvPlusRepository.getCachedResolvedUrl(cand.url)
            if (cached != null) {
                cached
            } else {
                prefetchRedirectAsync(cand.url)
                cand.url
            }
        } else {
            cand.url
        }

        val userLiveOffsetMs = if (activeCatchup == null) settingsStore?.liveEdgeOffset?.offsetMs ?: 0L else 0L
        // PenguPlay serves 10-15s TS segments; staying ~1.5 segments behind live edge prevents
        // constant buffer starvation and playback hiccups.
        val liveOffsetMs = if (isPenguStream && activeCatchup == null) {
            maxOf(userLiveOffsetMs, PENGU_LIVE_OFFSET_MS)
        } else {
            userLiveOffsetMs
        }
        val mediaItemBuilder = MediaItem.Builder().setUri(Uri.parse(resolvedUrl))
        if (liveOffsetMs > 0L) {
            mediaItemBuilder.setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(liveOffsetMs)
                    .setMinPlaybackSpeed(1.0f)
                    .setMaxPlaybackSpeed(1.0f)
                    .build()
            )
        }
        val mediaItem = mediaItemBuilder.build()

        val mediaSource: MediaSource = when (cand) {
            is PlaybackCandidate.DirectDashClearKey -> {
                val drmManager = if (cand.jwkJson.isNotBlank() || cand.licenseUrl.isNotBlank()) {
                    buildClearKeyDrmManager(cand.licenseUrl, cand.jwkJson, cand.userAgent, cand.headers)
                } else {
                    DrmSessionManager.DRM_UNSUPPORTED
                }
                DashMediaSource.Factory(dataSourceFactory)
                    .setLoadErrorHandlingPolicy(loadErrorPolicy)
                    .setDrmSessionManagerProvider { drmManager }
                    .createMediaSource(mediaItem)
            }
            is PlaybackCandidate.DirectDashWidevine -> {
                val drmFactory = if (cand.licenseHeaders.isNotEmpty()) {
                    val licUa = cand.licenseHeaders.entries
                        .firstOrNull { it.key.equals("User-Agent", true) }?.value
                        ?: cand.userAgent.ifBlank { "PlayTV/1.0" }
                    val licProps = cand.licenseHeaders.filterKeys {
                        !it.equals("User-Agent", true) && !it.equals("Accept-Encoding", true)
                    }
                    DefaultHttpDataSource.Factory()
                        .setUserAgent(licUa)
                        .setConnectTimeoutMs(6_000)
                        .setReadTimeoutMs(10_000)
                        .setAllowCrossProtocolRedirects(true)
                        .apply { if (licProps.isNotEmpty()) setDefaultRequestProperties(licProps) }
                } else {
                    DefaultHttpDataSource.Factory()
                        .setUserAgent(cand.userAgent.ifBlank { "PlayTV/1.0" })
                        .setConnectTimeoutMs(6_000)
                        .setReadTimeoutMs(10_000)
                        .setAllowCrossProtocolRedirects(true)
                }
                val drmManager = buildWidevineDrmManager(cand.licenseUrl, drmFactory)
                DashMediaSource.Factory(dataSourceFactory)
                    .setLoadErrorHandlingPolicy(loadErrorPolicy)
                    .setDrmSessionManagerProvider { drmManager }
                    .createMediaSource(mediaItem)
            }
            is PlaybackCandidate.DirectHls,
            is PlaybackCandidate.BridgeProxyHls,
            is PlaybackCandidate.JioAuthLazy,
            is PlaybackCandidate.ZeeAuthLazy,
            is PlaybackCandidate.PenguAuthLazy -> {
                HlsMediaSource.Factory(dataSourceFactory)
                    .setLoadErrorHandlingPolicy(loadErrorPolicy)
                    .setAllowChunklessPreparation(true)
                    .createMediaSource(mediaItem)
            }
        }

        player.stop()
        player.setMediaSource(mediaSource)
        player.prepare()
        player.playWhenReady = true
    }

    private fun buildHttpDataSourceFactory(
        cand: PlaybackCandidate,
        rewriteJioToken: Boolean,
        cncAddonBase: String? = null
    ): androidx.media3.datasource.DataSource.Factory {
        val headers = LinkedHashMap<String, String>()
        for ((k, v) in cand.headers) {
            if (!k.equals("Cookie", ignoreCase = true)) headers[k] = v
        }
        val candHeaderCookie = cand.headers.entries.firstOrNull { it.key.equals("Cookie", ignoreCase = true) }?.value.orEmpty()
        val effectiveCandCookie = cand.cookie.ifBlank { candHeaderCookie }
        if (effectiveCandCookie.isNotBlank()) {
            headers["Cookie"] = effectiveCandCookie
        }
        val isPengu = cand.provider.equals(PenguPlayRepository.PROVIDER_PENGU, ignoreCase = true)
        val baseFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(cand.userAgent.ifBlank { "LiveTV/1.0 (AndroidTV)" })
            .setConnectTimeoutMs(if (isPengu) PENGU_CONNECT_TIMEOUT_MS else 5_000)
            .setReadTimeoutMs(if (isPengu) PENGU_READ_TIMEOUT_MS else 8_000)
            .setAllowCrossProtocolRedirects(true)
            .apply {
                if (headers.isNotEmpty()) setDefaultRequestProperties(headers)
            }
        if (!rewriteJioToken && cncAddonBase == null) return baseFactory

        // Dynamically rewrite __hdnea__ query param AND Cookie header on every outgoing
        // Jio/CNCVerse CDN request so refreshed tokens apply immediately with zero stream interruption.
        return ResolvingDataSource.Factory(baseFactory) { spec: DataSpec ->
            val freshToken = if (rewriteJioToken) {
                latestHdneaToken.get()
            } else {
                CatalogRepository.getLatestCncToken(cncAddonBase.orEmpty())
            }
            if (freshToken.isBlank()) return@Factory spec
            val urlStr = spec.uri.toString()
            val shouldApplyCookie = rewriteJioToken ||
                urlStr.contains("jio.com", ignoreCase = true) ||
                urlStr.contains("dpdns.org", ignoreCase = true)
            if (!shouldApplyCookie && !urlStr.contains("__hdnea__=")) return@Factory spec
            val specCookie = spec.httpRequestHeaders.entries
                .firstOrNull { it.key.equals("Cookie", ignoreCase = true) }?.value
                ?: effectiveCandCookie
            val (rewrittenUrl, rewrittenCookie) = StreamResolver.rewriteWithHdneaToken(
                url = urlStr,
                cookie = specCookie,
                freshToken = freshToken
            )
            val updatedUri = if (rewrittenUrl != urlStr) Uri.parse(rewrittenUrl) else spec.uri
            val nextHeaders = HashMap<String, String>(spec.httpRequestHeaders)
            nextHeaders.keys.removeAll { it.equals("Cookie", ignoreCase = true) }
            if (rewrittenCookie.isNotBlank()) {
                nextHeaders["Cookie"] = rewrittenCookie
            }
            spec.buildUpon().setUri(updatedUri).setHttpRequestHeaders(nextHeaders).build()
        }
    }

    private fun buildClearKeyDrmManager(
        licenseUrl: String,
        jwkJson: String,
        userAgent: String,
        extraHeaders: Map<String, String>
    ): DrmSessionManager {
        val inlineJson = when {
            jwkJson.isNotBlank() -> jwkJson
            licenseUrl.startsWith("jwk:") -> licenseUrl.removePrefix("jwk:")
            else -> ""
        }
        val callback = object : MediaDrmCallback {
            override fun executeProvisionRequest(
                uuid: UUID,
                request: ExoMediaDrm.ProvisionRequest
            ): ByteArray = ByteArray(0)

            override fun executeKeyRequest(
                uuid: UUID,
                request: ExoMediaDrm.KeyRequest
            ): ByteArray {
                if (inlineJson.isNotBlank()) {
                    return inlineJson.toByteArray(Charsets.UTF_8)
                }
                val conn = (URL(licenseUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", userAgent.ifBlank { StreamResolver.JTV_DEFAULT_UA })
                    extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                return try {
                    val code = conn.responseCode
                    if (code !in 200..299) throw IllegalStateException("ClearKey HTTP $code")
                    conn.inputStream.use { it.readBytes() }
                } finally {
                    conn.disconnect()
                }
            }
        }
        return DefaultDrmSessionManager.Builder()
            .setUuidAndExoMediaDrmProvider(C.CLEARKEY_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
            .build(callback)
    }

    private fun buildWidevineDrmManager(
        licenseUrl: String,
        httpFactory: DefaultHttpDataSource.Factory
    ): DrmSessionManager {
        val callback = HttpMediaDrmCallback(licenseUrl, httpFactory)
        val l3Provider = ExoMediaDrm.Provider { uuid ->
            val drm = FrameworkMediaDrm.DEFAULT_PROVIDER.acquireExoMediaDrm(uuid)
            try {
                (drm as? FrameworkMediaDrm)?.setPropertyString("securityLevel", "L3")
            } catch (_: Throwable) {
            }
            drm
        }
        return DefaultDrmSessionManager.Builder()
            .setUuidAndExoMediaDrmProvider(C.WIDEVINE_UUID, l3Provider)
            .build(callback)
    }

    private fun buildEffectiveAudioLanguageOrder(
        preferredLanguageName: String?,
        preferredLanguageOrder: List<String>
    ): List<String> {
        val out = ArrayList<String>(preferredLanguageOrder.size + 1)
        val first = preferredLanguageName?.trim().orEmpty()
        if (first.isNotEmpty()) out.add(first)
        for (lang in preferredLanguageOrder) {
            val clean = lang.trim()
            if (clean.isNotEmpty() && out.none { it.equals(clean, ignoreCase = true) }) {
                out.add(clean)
            }
        }
        return out
    }

    private fun applyPreferredAudioByNameOrCode(tracks: Tracks, preferred: String): Boolean {
        val target = preferred.trim().lowercase()
        if (target.isEmpty()) return false
        val iso = mapLanguageToIso(target) ?: target
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until group.length) {
                val fmt = group.getTrackFormat(i)
                val code = (fmt.language ?: "").lowercase().trim()
                val label = (fmt.label ?: "").lowercase().trim()
                val display = isoToDisplayName(code).lowercase()
                val labelWords = if (label.isNotEmpty()) label.split(' ', '(', ')', '[', ']', '-', '_', '/') else emptyList()
                val match = (code.isNotEmpty() && (code == iso || code.startsWith("$iso-"))) ||
                    (iso == "hi" && code == "hin") ||
                    (iso == "en" && code == "eng") ||
                    (iso == "ta" && code == "tam") ||
                    (iso == "te" && code == "tel") ||
                    (iso == "ml" && code == "mal") ||
                    (iso == "kn" && code == "kan") ||
                    (iso == "bn" && code == "ben") ||
                    (iso == "mr" && code == "mar") ||
                    (iso == "gu" && code == "guj") ||
                    (iso == "pa" && code == "pan") ||
                    (iso == "or" && code == "ori") ||
                    (iso == "ur" && code == "urd") ||
                    (label.isNotEmpty() && (label == target || target in labelWords)) ||
                    display == target
                if (match) {
                    if (group.isSelected && group.isTrackSelected(i)) {
                        return true
                    }
                    val params = player.trackSelectionParameters.buildUpon()
                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                        .build()
                    player.trackSelectionParameters = params
                    return true
                }
            }
        }
        return false
    }

    private fun applyTrackConstraints(clearAudioOverride: Boolean, clearVideoOverride: Boolean = false) {
        val builder = player.trackSelectionParameters.buildUpon()
        if (clearAudioOverride) {
            builder.clearOverridesOfType(C.TRACK_TYPE_AUDIO)
        }
        if (clearVideoOverride || activeExactHeight <= 0) {
            builder.clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        }
        if (activeExactHeight > 0) {
            var appliedOverride = false
            var bestHeight = -1
            var bestGroup: androidx.media3.common.Tracks.Group? = null
            var bestIdx = -1
            var bestBitrate = Int.MIN_VALUE
            for (group in player.currentTracks.groups) {
                if (group.type != C.TRACK_TYPE_VIDEO) continue
                for (i in 0 until group.length) {
                    if (!group.isTrackSupported(i)) continue
                    val fmt = group.getTrackFormat(i)
                    val h = fmt.height
                    if (h <= 0) continue
                    val isBetter = when {
                        h == activeExactHeight && bestHeight != activeExactHeight -> true
                        h == activeExactHeight && bestHeight == activeExactHeight -> fmt.bitrate >= bestBitrate
                        bestHeight == activeExactHeight -> false
                        h < activeExactHeight && (bestHeight < 0 || h > bestHeight || (h == bestHeight && fmt.bitrate >= bestBitrate)) -> true
                        bestHeight < 0 -> true
                        else -> false
                    }
                    if (isBetter) {
                        bestHeight = h
                        bestGroup = group
                        bestIdx = i
                        bestBitrate = fmt.bitrate
                    }
                }
            }
            if (bestGroup != null && bestIdx >= 0) {
                builder.setOverrideForType(TrackSelectionOverride(bestGroup.mediaTrackGroup, bestIdx))
                builder.clearVideoSizeConstraints()
                builder.setForceHighestSupportedBitrate(true)
                appliedOverride = true
            }
            if (!appliedOverride) {
                // Allow highest available track up to the requested cap (never lock minVideoSize,
                // which breaks streams whose top variant is below 1080p like 720p/540p).
                builder.setMinVideoSize(0, 0)
                builder.setMaxVideoSize(Int.MAX_VALUE, activeExactHeight)
                builder.setForceHighestSupportedBitrate(true)
            }
        } else if (activeMaxHeight > 0) {
            builder.clearVideoSizeConstraints()
            builder.setMaxVideoSize(Int.MAX_VALUE, activeMaxHeight)
            builder.setForceHighestSupportedBitrate(true)
        } else {
            builder.clearVideoSizeConstraints()
            builder.setForceHighestSupportedBitrate(false)
            builder.setForceLowestBitrate(false)
        }
        val langs = preferredLangCodes.ifEmpty { listOfNotNull(preferredLangCode) }
        if (langs.isNotEmpty()) {
            builder.setPreferredAudioLanguages(*langs.toTypedArray())
        } else {
            builder.setPreferredAudioLanguages()
        }
        val captionsDefaultOn = settingsStore?.captionsEnabledByDefault ?: true
        builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !captionsDefaultOn)
        player.trackSelectionParameters = builder.build()
    }

    fun getAvailableVideoQualities(): List<VideoQualityOption> {
        val heights = LinkedHashSet<Int>()
        for (group in player.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSupported(i)) continue
                val h = group.getTrackFormat(i).height
                if (h > 0) heights.add(h)
            }
        }
        val sorted = heights.sortedDescending().map { VideoQualityOption(it, "${it}p") }
        return listOf(VideoQualityOption(0, "Auto")) + sorted
    }

    fun selectVideoQuality(maxHeight: Int) {
        activeExactHeight = maxHeight
        activeMaxHeight = maxHeight
        applyTrackConstraints(clearAudioOverride = false, clearVideoOverride = maxHeight <= 0)
        if (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING) {
            if (player.isCurrentMediaItemLive) {
                player.seekToDefaultPosition()
            } else {
                player.seekTo(player.currentPosition)
            }
        }
    }

    fun getAvailableAudioTracks(): List<AudioTrackOption> {
        val tracks = ArrayList<AudioTrackOption>()
        player.currentTracks.groups.forEachIndexed { gIdx, group ->
            if (group.type != C.TRACK_TYPE_AUDIO) return@forEachIndexed
            for (tIdx in 0 until group.length) {
                val fmt = group.getTrackFormat(tIdx)
                val code = fmt.language ?: ""
                val rawLabel = fmt.label?.takeIf { it.isNotBlank() } ?: isoToDisplayName(code)
                tracks.add(AudioTrackOption(gIdx, tIdx, rawLabel, code))
            }
        }
        return tracks
    }

    fun selectAudioTrack(option: AudioTrackOption) {
        val group = player.currentTracks.groups.getOrNull(option.groupIndex) ?: return
        if (group.type != C.TRACK_TYPE_AUDIO || option.trackIndex !in 0 until group.length) return
        appliedAudioOverrideForCurrentSource = true
        activePreferredLangName = option.languageCode.ifBlank { option.label }
        preferredLangCode = mapLanguageToIso(option.label) ?: option.languageCode.ifBlank { null }
        preferredLangCodes = listOfNotNull(preferredLangCode) + preferredLangCodes.filter { it != preferredLangCode }
        val params = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex))
            .build()
        player.trackSelectionParameters = params
    }

    fun currentSelectedHeightLabel(): String {
        var actualH = -1
        for (group in player.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO || !group.isSelected) continue
            for (i in 0 until group.length) {
                if (group.isTrackSelected(i)) {
                    val h = group.getTrackFormat(i).height
                    if (h > 0) {
                        actualH = h
                        break
                    }
                }
            }
            if (actualH > 0) break
        }
        return when {
            activeMaxHeight > 0 && actualH > 0 && actualH != activeMaxHeight ->
                "${actualH}p (max ${activeMaxHeight}p)"
            activeMaxHeight > 0 && actualH > 0 -> "${actualH}p (Locked)"
            activeMaxHeight > 0 -> "${activeMaxHeight}p"
            actualH > 0 -> "Auto (${actualH}p)"
            else -> "Auto"
        }
    }

    fun currentSelectedAudioLabel(): String {
        for (group in player.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_AUDIO || !group.isSelected) continue
            for (i in 0 until group.length) {
                if (group.isTrackSelected(i)) {
                    val fmt = group.getTrackFormat(i)
                    return fmt.label?.takeIf { it.isNotBlank() } ?: isoToDisplayName(fmt.language ?: "")
                }
            }
        }
        return "Default"
    }

    fun getAvailableSubtitleTracks(): List<SubtitleTrackOption> {
        val tracks = ArrayList<SubtitleTrackOption>()
        player.currentTracks.groups.forEachIndexed { gIdx, group ->
            if (group.type != C.TRACK_TYPE_TEXT) return@forEachIndexed
            for (tIdx in 0 until group.length) {
                val fmt = group.getTrackFormat(tIdx)
                val code = fmt.language ?: ""
                val rawLabel = fmt.label?.takeIf { it.isNotBlank() } ?: isoToDisplayName(code).let {
                    if (it == "Default Audio") "Subtitles" else it
                }
                tracks.add(SubtitleTrackOption(gIdx, tIdx, rawLabel, code))
            }
        }
        return tracks
    }

    fun isCaptionsEnabled(): Boolean =
        !player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) &&
            player.currentTracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSelected }

    fun selectSubtitleTrack(option: SubtitleTrackOption?) {
        val builder = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        if (option == null) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            mainHandler.removeCallbacks(clearStaleCuesRunnable)
            listener.onCueLinesChanged(emptyList())
        } else {
            val group = player.currentTracks.groups.getOrNull(option.groupIndex) ?: return
            if (group.type != C.TRACK_TYPE_TEXT || option.trackIndex !in 0 until group.length) return
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex))
        }
        player.trackSelectionParameters = builder.build()
    }

    fun currentSelectedSubtitleLabel(): String {
        if (player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) return "Off"
        for (group in player.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_TEXT || !group.isSelected) continue
            for (i in 0 until group.length) {
                if (group.isTrackSelected(i)) {
                    val fmt = group.getTrackFormat(i)
                    return fmt.label?.takeIf { it.isNotBlank() } ?: isoToDisplayName(fmt.language ?: "").let {
                        if (it == "Default Audio") "On" else it
                    }
                }
            }
        }
        return "Off"
    }

    fun release() {
        session.invalidate()
        cancelInFlightFallback()
        cancelTokenRefresh()
        mainHandler.removeCallbacks(autoRetryRunnable)
        ioExecutor.shutdownNow()
        player.release()
    }

    companion object {
        private const val MAX_AUTO_RETRIES = 2
        private const val STALE_CUE_TTL_MS = 4_500L
        private const val INITIAL_BITRATE_ESTIMATE_BPS = 8_000_000L

        internal fun cleanCueLines(rawLines: List<String>): List<String> {
            val split = rawLines.flatMap { it.split('\n') }
                .map { it.replace(Regex("\\s+"), " ").trim() }
                .filter { it.isNotEmpty() }
            if (split.isEmpty()) return emptyList()
            val out = ArrayList<String>(split.size)
            for (line in split) {
                if (out.isNotEmpty()) {
                    val prev = out.last()
                    // Collapse exact duplicates and rolling CEA-608 prefix updates
                    if (prev.equals(line, ignoreCase = true)) continue
                    if (line.startsWith(prev, ignoreCase = true) && line.length > prev.length) {
                        out[out.lastIndex] = line
                        continue
                    }
                    if (prev.startsWith(line, ignoreCase = true)) continue
                }
                out.add(line)
            }
            return out.takeLast(3)
        }

        fun mapLanguageToIso(langName: String?): String? = when (langName?.lowercase()?.trim()) {
            "hindi", "hi", "hin" -> "hi"
            "english", "en", "eng" -> "en"
            "tamil", "ta", "tam" -> "ta"
            "telugu", "te", "tel" -> "te"
            "malayalam", "ml", "mal" -> "ml"
            "kannada", "kn", "kan" -> "kn"
            "bengali", "bn", "ben" -> "bn"
            "marathi", "mr", "mar" -> "mr"
            "gujarati", "gu", "guj" -> "gu"
            "punjabi", "pa", "pan" -> "pa"
            "odia", "or", "ori" -> "or"
            "urdu", "ur", "urd" -> "ur"
            "assamese", "as" -> "as"
            "bhojpuri", "bho" -> "bho"
            "japanese", "ja", "jpn" -> "ja"
            "korean", "ko", "kor" -> "ko"
            else -> null
        }

        fun isoToDisplayName(code: String): String = when (code.lowercase().trim()) {
            "hi", "hin" -> "Hindi"
            "en", "eng" -> "English"
            "ta", "tam" -> "Tamil"
            "te", "tel" -> "Telugu"
            "ml", "mal" -> "Malayalam"
            "kn", "kan" -> "Kannada"
            "bn", "ben" -> "Bengali"
            "mr", "mar" -> "Marathi"
            "gu", "guj" -> "Gujarati"
            "pa", "pan" -> "Punjabi"
            "or", "ori" -> "Odia"
            "ur", "urd" -> "Urdu"
            "ja", "jpn" -> "Japanese"
            "ko", "kor" -> "Korean"
            "fr", "fra", "fre" -> "French"
            "", "und" -> "Default Audio"
            else -> code.uppercase()
        }

        private const val PENGU_MIN_BUFFER_MS = 30_000
        private const val PENGU_MAX_BUFFER_MS = 75_000
        private const val PENGU_PLAYBACK_BUFFER_MS = 2_500
        private const val PENGU_REBUFFER_MS = 6_000
        private const val PENGU_CONNECT_TIMEOUT_MS = 8_000
        private const val PENGU_READ_TIMEOUT_MS = 20_000
        private const val PENGU_LIVE_OFFSET_MS = 20_000L
    }
}
