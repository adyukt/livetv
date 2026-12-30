package `is`.live.tv.ui.dialog

import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import `is`.live.tv.R
import `is`.live.tv.data.jio.JioApiClient
import `is`.live.tv.data.jio.PenguPlayRepository
import `is`.live.tv.data.prefs.SettingsStore
import `is`.live.tv.ui.AccentStyler
import `is`.live.tv.ui.adapter.SimplePillAdapter
import `is`.live.tv.ui.adapter.SimplePillItem
import java.util.concurrent.Executors

class SetupOverlay(
    private val context: Context,
    private val rootView: View,
    private val settings: SettingsStore,
    private val onAccentPreview: (Int) -> Unit,
    private val onToast: (String) -> Unit,
    private val onLoginOnlyComplete: () -> Unit = {},
    private val onComplete: () -> Unit
) {

    private enum class Step {
        SOURCES,
        JIO_LOGIN,
        MANIFEST,
        PENGU_MANIFEST,
        LANGUAGES,
        SKIP_LANGUAGE,
        ACCENT
    }

    private val stepLabel: TextView = rootView.findViewById(R.id.setupStepLabel)
    private val titleView: TextView = rootView.findViewById(R.id.setupTitle)
    private val subtitleView: TextView = rootView.findViewById(R.id.setupSubtitle)
    private val manifestInput: EditText = rootView.findViewById(R.id.setupManifestInput)
    private val btnSkipManifest: TextView = rootView.findViewById(R.id.btnSetupSkipManifest)
    private val loginContainer: View = rootView.findViewById(R.id.setupLoginContainer)
    private val mobileInput: EditText = rootView.findViewById(R.id.setupMobileInput)
    private val otpInput: EditText = rootView.findViewById(R.id.setupOtpInput)
    private val loginStatus: TextView = rootView.findViewById(R.id.setupLoginStatus)
    private val btnSkipLogin: TextView = rootView.findViewById(R.id.btnSetupSkipLogin)
    private val recycler: RecyclerView = rootView.findViewById(R.id.setupRecyclerView)
    private val btnBack: TextView = rootView.findViewById(R.id.btnSetupBack)
    private val btnNext: TextView = rootView.findViewById(R.id.btnSetupNext)

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentStep = Step.SOURCES
    private var otpSent = false
    private var loginLoading = false
    private var loginOnlyMode = false
    private val selectedLanguages = linkedSetOf("Hindi", "English")
    private var selectedAccentHex = settings.accentColorHex
    private var accentColor = AccentStyler.parseColor(selectedAccentHex)

    private val adapter = SimplePillAdapter(
        onItemClick = { item -> handleItemClick(item) },
        onItemFocused = { item ->
            if (currentStep == Step.ACCENT && item.id.startsWith("accent:")) {
                val hex = item.id.removePrefix("accent:")
                selectedAccentHex = hex
                val color = AccentStyler.parseColor(hex)
                recycler.post {
                    if (!isVisible() || currentStep != Step.ACCENT) return@post
                    applyAccent(color)
                    onAccentPreview(color)
                }
            }
        }
    )

    init {
        recycler.layoutManager = LinearLayoutManager(context)
        recycler.itemAnimator = null
        recycler.adapter = adapter
        btnBack.setOnClickListener { handleBack() }
        btnNext.setOnClickListener { advanceFromStep() }
        btnSkipLogin.setOnClickListener {
            if (loginLoading) return@setOnClickListener
            if (loginOnlyMode) {
                hide()
                onLoginOnlyComplete()
            } else {
                renderStep(nextStepAfterLogin(), resetFocus = true)
            }
        }
        btnSkipManifest.setOnClickListener {
            hideKeyboard()
            val next = if (currentStep == Step.MANIFEST && settings.penguEnabled) {
                Step.PENGU_MANIFEST
            } else {
                Step.LANGUAGES
            }
            renderStep(next, resetFocus = true)
        }
        applyAccent(accentColor)
    }

    fun applyAccent(color: Int) {
        accentColor = color
        adapter.setAccentColor(color)
        val d = context.resources.displayMetrics.density
        val r = 18f * d
        val normalBg = Color.parseColor("#1EFFFFFF")
        listOf(btnBack, btnNext).forEach { btn ->
            btn.background = AccentStyler.pillBackground(color, r, normalBg)
            btn.setTextColor(AccentStyler.pillTextColor(color))
        }
        btnSkipLogin.background = AccentStyler.pillBackground(color, r, Color.parseColor("#14FFFFFF"))
        btnSkipLogin.setTextColor(AccentStyler.pillTextColor(color, Color.parseColor("#CCFFFFFF")))
        btnSkipManifest.background = AccentStyler.pillBackground(color, r, Color.parseColor("#14FFFFFF"))
        btnSkipManifest.setTextColor(AccentStyler.pillTextColor(color, Color.parseColor("#CCFFFFFF")))
    }

    fun isVisible(): Boolean = rootView.visibility == View.VISIBLE

    fun show(loginOnly: Boolean = false) {
        loginOnlyMode = loginOnly
        otpSent = false
        loginLoading = false
        loginStatus.visibility = View.GONE
        otpInput.setText("")
        mobileInput.setText(settings.jioMobile)
        rootView.visibility = View.VISIBLE
        manifestInput.setText(settings.manifestUrls.joinToString("\n"))
        if (settings.excludedLanguages.isNotEmpty()) {
            selectedLanguages.clear()
            selectedLanguages.addAll(ALL_LANGUAGES.filter { it !in settings.excludedLanguages })
        }
        val startStep = if (loginOnly) Step.JIO_LOGIN else Step.SOURCES
        renderStep(startStep, resetFocus = true)
    }

    fun hide() {
        hideKeyboard()
        rootView.visibility = View.GONE
    }

    fun release() {
        ioExecutor.shutdownNow()
    }

    private fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(rootView.windowToken, 0)
    }

    private fun activeSteps(): List<Step> = buildList {
        add(Step.SOURCES)
        if (settings.jioTvEnabled && !settings.isJioLoggedIn) add(Step.JIO_LOGIN)
        if (settings.cncVerseEnabled) add(Step.MANIFEST)
        if (settings.penguEnabled) add(Step.PENGU_MANIFEST)
        add(Step.LANGUAGES)
        add(Step.SKIP_LANGUAGE)
        add(Step.ACCENT)
    }

    private fun stepProgressLabel(step: Step): String {
        val steps = activeSteps()
        val idx = steps.indexOf(step).let { if (it >= 0) it + 1 else 1 }
        return "STEP $idx OF ${steps.size}"
    }

    private fun nextStepAfterLogin(): Step = when {
        settings.cncVerseEnabled -> Step.MANIFEST
        settings.penguEnabled -> Step.PENGU_MANIFEST
        else -> Step.LANGUAGES
    }

    fun handleBack(): Boolean {
        if (!isVisible()) return false
        if (loginLoading) return true
        when (currentStep) {
            Step.SOURCES -> return true
            Step.JIO_LOGIN -> {
                if (otpSent) {
                    otpSent = false
                    otpInput.setText("")
                    loginStatus.visibility = View.GONE
                    renderStep(Step.JIO_LOGIN, resetFocus = true)
                } else if (loginOnlyMode) {
                    hide()
                    onLoginOnlyComplete()
                } else {
                    renderStep(Step.SOURCES, resetFocus = true)
                }
                return true
            }
            Step.MANIFEST -> {
                if (settings.jioTvEnabled && !settings.isJioLoggedIn) {
                    renderStep(Step.JIO_LOGIN, resetFocus = true)
                } else {
                    renderStep(Step.SOURCES, resetFocus = true)
                }
                return true
            }
            Step.PENGU_MANIFEST -> {
                val prev = when {
                    settings.cncVerseEnabled -> Step.MANIFEST
                    settings.jioTvEnabled && !settings.isJioLoggedIn -> Step.JIO_LOGIN
                    else -> Step.SOURCES
                }
                renderStep(prev, resetFocus = true)
                return true
            }
            Step.LANGUAGES -> {
                val prev = when {
                    settings.penguEnabled -> Step.PENGU_MANIFEST
                    settings.cncVerseEnabled -> Step.MANIFEST
                    settings.jioTvEnabled && !settings.isJioLoggedIn -> Step.JIO_LOGIN
                    else -> Step.SOURCES
                }
                renderStep(prev, resetFocus = true)
            }
            Step.SKIP_LANGUAGE -> renderStep(Step.LANGUAGES, resetFocus = true)
            Step.ACCENT -> renderStep(Step.SKIP_LANGUAGE, resetFocus = true)
        }
        return true
    }

    private fun renderStep(step: Step, resetFocus: Boolean) {
        currentStep = step
        when (step) {
            Step.SOURCES -> {
                hideKeyboard()
                loginContainer.visibility = View.GONE
                manifestInput.visibility = View.GONE
                btnSkipManifest.visibility = View.GONE
                recycler.visibility = View.VISIBLE
                stepLabel.text = stepProgressLabel(Step.SOURCES)
                titleView.text = "Choose Content Sources"
                subtitleView.text = "Enable the live TV sources you want to use. You can change these anytime in Settings."
                btnBack.visibility = View.GONE
                btnNext.visibility = View.VISIBLE
                btnNext.text = "Continue"
                adapter.submitList(
                    listOf(
                        SimplePillItem("src:jio", "JioTV", "Official & EPG", checked = settings.jioTvEnabled),
                        SimplePillItem("src:cnc", "CNCVerse Addon", "JioTV+ & ClownIPTV", checked = settings.cncVerseEnabled),
                        SimplePillItem("src:pengu", "PenguPlay Addon", "Own auth token", checked = settings.penguEnabled),
                        SimplePillItem("src:zee", "Zee Repository", "Zee & Sony feeds", checked = settings.zeeRepoEnabled),
                        SimplePillItem("src:samsung", "Samsung TV+", "Free FAST + guide", checked = settings.samsungTvEnabled),
                        SimplePillItem("src:xiaomi", "Xiaomi TV+ (Experimental)", "Direct API + EPG", checked = settings.xiaomiTvEnabled),
                        SimplePillItem("src:tcl", "TCL Channel (Experimental)", "Direct API + FAST", checked = settings.tclTvEnabled),
                        SimplePillItem("src:iptvorg", "Public IPTV (iptv-org)", "Free public streams", checked = settings.publicIptvEnabled)
                    )
                )
            }
            Step.JIO_LOGIN -> {
                stepLabel.text = if (loginOnlyMode) "JIOTV SIGN IN" else stepProgressLabel(Step.JIO_LOGIN)
                titleView.text = if (otpSent) "Enter JioTV OTP" else "Sign In to JioTV"
                subtitleView.text = if (otpSent) {
                    "Enter the OTP sent to +91 ${mobileInput.text.toString().filter { it.isDigit() }.takeLast(10)}."
                } else {
                    "JioTV sign-in unlocks official live feeds, full EPG guides, and catch-up replay across supported channels. Recommended for the best experience, though optional — you can skip and use other sources."
                }
                loginContainer.visibility = View.VISIBLE
                manifestInput.visibility = View.GONE
                btnSkipManifest.visibility = View.GONE
                recycler.visibility = View.GONE
                otpInput.visibility = if (otpSent) View.VISIBLE else View.GONE
                mobileInput.isEnabled = !otpSent && !loginLoading
                btnBack.visibility = View.VISIBLE
                btnBack.text = when {
                    otpSent -> "Change Number"
                    loginOnlyMode -> "Cancel"
                    else -> "Back"
                }
                btnNext.visibility = View.VISIBLE
                btnNext.text = when {
                    loginLoading && otpSent -> "Verifying..."
                    loginLoading -> "Sending..."
                    otpSent -> "Verify & Continue"
                    else -> "Send OTP"
                }
                btnSkipLogin.visibility = if (loginOnlyMode) View.GONE else View.VISIBLE
                if (resetFocus) {
                    val target = if (otpSent) otpInput else mobileInput
                    target.post { target.requestFocus() }
                }
                return
            }
            Step.MANIFEST -> {
                loginContainer.visibility = View.GONE
                stepLabel.text = stepProgressLabel(Step.MANIFEST)
                titleView.text = "CNCVerse Manifest URL"
                subtitleView.text = "Optional: add your CNCVerse addon link for JioTV+ and ClownIPTV channels. You can skip this and configure it later in Settings."
                manifestInput.hint = "Copy your addon link from cncverse.dpdns.org"
                manifestInput.setText(settings.manifestUrls.joinToString("\n"))
                manifestInput.visibility = View.VISIBLE
                btnSkipManifest.visibility = View.VISIBLE
                recycler.visibility = View.GONE
                btnBack.visibility = View.VISIBLE
                btnBack.text = "Back"
                btnNext.visibility = View.VISIBLE
                btnNext.text = "Continue"
                if (resetFocus) {
                    manifestInput.post { manifestInput.requestFocus() }
                }
                return
            }
            Step.PENGU_MANIFEST -> {
                loginContainer.visibility = View.GONE
                stepLabel.text = stepProgressLabel(Step.PENGU_MANIFEST)
                titleView.text = "PenguPlay URL or Auth Token"
                subtitleView.text = "Optional: paste your PenguPlay manifest.json URL or auth token. Stored locally on this device only — you can skip and configure it later in Settings."
                manifestInput.hint = "https://pengu.uk/.../manifest.json or auth_token"
                manifestInput.setText(settings.penguManifestUrl)
                manifestInput.visibility = View.VISIBLE
                btnSkipManifest.visibility = View.VISIBLE
                recycler.visibility = View.GONE
                btnBack.visibility = View.VISIBLE
                btnBack.text = "Back"
                btnNext.visibility = View.VISIBLE
                btnNext.text = "Continue"
                if (resetFocus) {
                    manifestInput.post { manifestInput.requestFocus() }
                }
                return
            }
            Step.LANGUAGES -> {
                hideKeyboard()
                loginContainer.visibility = View.GONE
                manifestInput.visibility = View.GONE
                btnSkipManifest.visibility = View.GONE
                recycler.visibility = View.VISIBLE
                stepLabel.text = stepProgressLabel(Step.LANGUAGES)
                titleView.text = "Select Your Languages"
                subtitleView.text = "Only channels in your selected languages will be enabled. You can change this anytime in Settings."
                btnBack.visibility = View.VISIBLE
                btnBack.text = "Back"
                btnNext.visibility = View.VISIBLE
                btnNext.text = "Continue"

                val items = buildList {
                    add(SimplePillItem("select_all", "Enable All Languages", ""))
                    add(SimplePillItem("clear_all", "Clear Selection", ""))
                    for (lang in ALL_LANGUAGES) {
                        val enabled = lang in selectedLanguages
                        add(SimplePillItem("lang:$lang", lang, "", checked = enabled))
                    }
                }
                adapter.submitList(items)
            }
            Step.SKIP_LANGUAGE -> {
                loginContainer.visibility = View.GONE
                manifestInput.visibility = View.GONE
                btnSkipManifest.visibility = View.GONE
                recycler.visibility = View.VISIBLE
                stepLabel.text = stepProgressLabel(Step.SKIP_LANGUAGE)
                titleView.text = "Skip Language Selection?"
                subtitleView.text = "When enabled, selecting a category in TV Guide opens all your enabled channels directly without asking for a language first."
                btnBack.visibility = View.VISIBLE
                btnBack.text = "Back"
                btnNext.visibility = View.GONE

                adapter.submitList(
                    listOf(
                        SimplePillItem("skip:true", "Yes, Enable (Recommended)", if (settings.noLanguageFilterMode) "Selected" else ""),
                        SimplePillItem("skip:false", "No, Ask Every Time", if (!settings.noLanguageFilterMode) "Selected" else "")
                    )
                )
            }
            Step.ACCENT -> {
                loginContainer.visibility = View.GONE
                manifestInput.visibility = View.GONE
                btnSkipManifest.visibility = View.GONE
                recycler.visibility = View.VISIBLE
                stepLabel.text = stepProgressLabel(Step.ACCENT)
                titleView.text = "Choose Accent Color"
                subtitleView.text = "Pick your highlight color for menus and buttons. You can change this anytime in Settings."
                btnBack.visibility = View.VISIBLE
                btnBack.text = "Back"
                btnNext.visibility = View.VISIBLE
                btnNext.text = "Finish"

                val items = AccentStyler.PRESETS.map { preset ->
                    val selected = settings.accentColorHex.equals(preset.hex, ignoreCase = true)
                    SimplePillItem("accent:${preset.hex}", preset.name, if (selected) "Selected" else "")
                }
                adapter.submitList(items)
            }
        }

        if (resetFocus) {
            recycler.scrollToPosition(0)
            recycler.post {
                val startIdx = if (step == Step.LANGUAGES) 2 else 0
                recycler.findViewHolderForAdapterPosition(startIdx)?.itemView?.requestFocus()
            }
        }
    }

    private fun handleItemClick(item: SimplePillItem) {
        when {
            item.id == "src:jio" -> {
                settings.jioTvEnabled = !settings.jioTvEnabled
                renderStep(Step.SOURCES, resetFocus = false)
            }
            item.id == "src:cnc" -> {
                settings.cncVerseEnabled = !settings.cncVerseEnabled
                renderStep(Step.SOURCES, resetFocus = false)
            }
            item.id == "src:pengu" -> {
                settings.penguEnabled = !settings.penguEnabled
                renderStep(Step.SOURCES, resetFocus = false)
            }
            item.id == "src:zee" -> {
                settings.zeeRepoEnabled = !settings.zeeRepoEnabled
                renderStep(Step.SOURCES, resetFocus = false)
            }
            item.id == "src:samsung" -> {
                settings.samsungTvEnabled = !settings.samsungTvEnabled
                renderStep(Step.SOURCES, resetFocus = false)
            }
            item.id == "src:xiaomi" -> {
                settings.xiaomiTvEnabled = !settings.xiaomiTvEnabled
                renderStep(Step.SOURCES, resetFocus = false)
            }
            item.id == "src:tcl" -> {
                settings.tclTvEnabled = !settings.tclTvEnabled
                renderStep(Step.SOURCES, resetFocus = false)
            }
            item.id == "src:iptvorg" -> {
                settings.publicIptvEnabled = !settings.publicIptvEnabled
                renderStep(Step.SOURCES, resetFocus = false)
            }
            item.id == "select_all" -> {
                selectedLanguages.clear()
                selectedLanguages.addAll(ALL_LANGUAGES)
                renderStep(Step.LANGUAGES, resetFocus = false)
            }
            item.id == "clear_all" -> {
                selectedLanguages.clear()
                renderStep(Step.LANGUAGES, resetFocus = false)
            }
            item.id.startsWith("lang:") -> {
                val lang = item.id.removePrefix("lang:")
                if (lang in selectedLanguages) selectedLanguages.remove(lang) else selectedLanguages.add(lang)
                renderStep(Step.LANGUAGES, resetFocus = false)
            }
            item.id.startsWith("skip:") -> {
                settings.noLanguageFilterMode = item.id.removePrefix("skip:") == "true"
                renderStep(Step.ACCENT, resetFocus = true)
            }
            item.id.startsWith("accent:") -> {
                val hex = item.id.removePrefix("accent:")
                selectedAccentHex = hex
                settings.accentColorHex = hex
                val color = AccentStyler.parseColor(hex)
                applyAccent(color)
                onAccentPreview(color)
                finishSetup()
            }
        }
    }

    private fun advanceFromStep() {
        when (currentStep) {
            Step.SOURCES -> {
                val anyEnabled = settings.jioTvEnabled || settings.cncVerseEnabled || settings.penguEnabled ||
                    settings.zeeRepoEnabled || settings.samsungTvEnabled || settings.xiaomiTvEnabled ||
                    settings.tclTvEnabled || settings.publicIptvEnabled
                if (!anyEnabled) {
                    onToast("Enable at least one source")
                    return
                }
                val next = when {
                    settings.jioTvEnabled && !settings.isJioLoggedIn -> Step.JIO_LOGIN
                    settings.cncVerseEnabled -> Step.MANIFEST
                    settings.penguEnabled -> Step.PENGU_MANIFEST
                    else -> Step.LANGUAGES
                }
                renderStep(next, resetFocus = true)
            }
            Step.JIO_LOGIN -> handleLoginSubmit()
            Step.MANIFEST -> {
                val urls = manifestInput.text.toString().lines()
                    .map { SettingsStore.resolveManifestInput(it) }
                    .filter { it.isNotEmpty() }
                if (urls.isNotEmpty()) {
                    settings.manifestUrls = urls
                    settings.cncVerseEnabled = true
                }
                renderStep(if (settings.penguEnabled) Step.PENGU_MANIFEST else Step.LANGUAGES, resetFocus = true)
            }
            Step.PENGU_MANIFEST -> {
                val raw = manifestInput.text.toString().trim()
                if (raw.isNotEmpty()) {
                    val normalized = PenguPlayRepository.normalizeBaseUrl(raw)
                    if (normalized.isEmpty()) {
                        onToast("Enter a valid PenguPlay URL or auth token")
                        return
                    }
                    settings.penguManifestUrl = raw
                    settings.penguEnabled = true
                }
                renderStep(Step.LANGUAGES, resetFocus = true)
            }
            Step.LANGUAGES -> {
                if (selectedLanguages.isEmpty()) {
                    onToast("Select at least one language")
                    return
                }
                settings.excludedLanguages = (ALL_LANGUAGES.toSet() - selectedLanguages)
                renderStep(Step.SKIP_LANGUAGE, resetFocus = true)
            }
            Step.SKIP_LANGUAGE -> renderStep(Step.ACCENT, resetFocus = true)
            Step.ACCENT -> finishSetup()
        }
    }

    private fun handleLoginSubmit() {
        if (loginLoading) return
        val digits = mobileInput.text.toString().filter { it.isDigit() }.takeLast(10)
        if (!otpSent) {
            if (digits.length != 10) {
                showLoginError("Enter a valid 10-digit Jio mobile number")
                return
            }
            loginLoading = true
            loginStatus.visibility = View.GONE
            renderStep(Step.JIO_LOGIN, resetFocus = false)
            ioExecutor.execute {
                val res = JioApiClient.sendOtp(digits)
                mainHandler.post {
                    loginLoading = false
                    res.onSuccess {
                        otpSent = true
                        loginStatus.setTextColor(Color.parseColor("#34D399"))
                        loginStatus.text = "OTP sent to +91 $digits"
                        loginStatus.visibility = View.VISIBLE
                        renderStep(Step.JIO_LOGIN, resetFocus = true)
                    }.onFailure { err ->
                        showLoginError(err.message ?: "Failed to send OTP")
                        renderStep(Step.JIO_LOGIN, resetFocus = false)
                    }
                }
            }
        } else {
            val otp = otpInput.text.toString().filter { it.isDigit() }
            if (otp.length < 4) {
                showLoginError("Enter the OTP code")
                return
            }
            loginLoading = true
            loginStatus.visibility = View.GONE
            renderStep(Step.JIO_LOGIN, resetFocus = false)
            ioExecutor.execute {
                val res = JioApiClient.verifyOtp(digits, otp)
                mainHandler.post {
                    loginLoading = false
                    res.onSuccess { auth ->
                        settings.jioMobile = digits
                        settings.jioAuthData = auth
                        settings.clearNotInPlanChannels()
                        onToast("Signed in to JioTV")
                        if (loginOnlyMode) {
                            hide()
                            onLoginOnlyComplete()
                        } else {
                            renderStep(nextStepAfterLogin(), resetFocus = true)
                        }
                    }.onFailure { err ->
                        showLoginError(err.message ?: "Invalid OTP")
                        renderStep(Step.JIO_LOGIN, resetFocus = false)
                    }
                }
            }
        }
    }

    private fun showLoginError(msg: String) {
        loginStatus.setTextColor(Color.parseColor("#F87171"))
        loginStatus.text = msg
        loginStatus.visibility = View.VISIBLE
    }

    private fun finishSetup() {
        settings.accentColorHex = selectedAccentHex
        if (selectedLanguages.isNotEmpty()) {
            settings.excludedLanguages = (ALL_LANGUAGES.toSet() - selectedLanguages)
        }
        settings.hasCompletedSetup = true
        hide()
        onComplete()
    }

    companion object {
        private val ALL_LANGUAGES = SettingsStore.ALL_LANGUAGES
    }
}
