package dev.casttoall.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.text.InputType
import android.util.Base64
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.google.android.material.button.MaterialButton
import dev.casttoall.app.cast.ActiveCast
import dev.casttoall.app.cast.AuditFormat
import dev.casttoall.app.cast.CastDestination
import dev.casttoall.app.cast.CastDevice
import dev.casttoall.app.cast.CastDeviceActivity
import dev.casttoall.app.cast.CastGuardMode
import dev.casttoall.app.cast.CastGuardPhase
import dev.casttoall.app.cast.CastGuardService
import dev.casttoall.app.cast.CastGuardState
import dev.casttoall.app.cast.CastMedia
import dev.casttoall.app.cast.CastProtocol
import dev.casttoall.app.cast.DisplayAuditSnapshot
import dev.casttoall.app.cast.DiscoveryUiState
import dev.casttoall.app.cast.PlaybackStatus
import dev.casttoall.app.cast.SecretKind
import dev.casttoall.app.databinding.ActivityMainBinding
import dev.casttoall.app.databinding.DialogDisplayAuditBinding
import dev.casttoall.app.databinding.DialogSignInBinding
import dev.casttoall.app.databinding.DialogStreamPlayerBinding
import dev.casttoall.app.databinding.ItemAuditDisplayBinding
import dev.casttoall.app.databinding.ItemCandidateBinding
import dev.casttoall.app.databinding.ItemDeviceBinding
import dev.casttoall.app.databinding.ItemNetworkDeviceBinding
import dev.casttoall.app.databinding.ItemSourceCardBinding
import dev.casttoall.app.pagecast.PageImageMode
import dev.casttoall.app.pagecast.PageSnapshotGate
import dev.casttoall.app.pagecast.TestImage
import dev.casttoall.app.pagecast.WarningImage
import dev.casttoall.app.sniffer.MediaCandidate
import dev.casttoall.app.sniffer.SniffEvent
import dev.casttoall.app.sniffer.SnifferEngine
import dev.casttoall.app.ui.DevicePickerSheet
import dev.casttoall.app.util.AppLog
import dev.casttoall.app.util.DetectedMedia
import dev.casttoall.app.util.MediaIntent
import dev.casttoall.app.util.MediaKind
import dev.casttoall.app.util.MediaUrlMatcher
import dev.casttoall.app.util.NetworkUtils
import dev.casttoall.app.util.SourceArtwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.net.URI
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var app: CastToAllApp
    private lateinit var sniffer: SnifferEngine
    private val candidates = ArrayList<MediaCandidate>()

    private enum class WizardStep { SOURCE, WEB, CAST, NETWORK }

    private sealed class CastTarget {
        data class Candidate(val candidate: MediaCandidate) : CastTarget()
        object ScreenShare : CastTarget()
        object CameraShare : CastTarget()
    }

    private enum class WebMode { STREAMS, PAGE }

    private enum class SlideSource { NONE, WEB, PDF, ODP }

    private enum class NetworkImageKind(val logLabel: String) {
        TEST("test image"),
        WARNING("warning image"),
    }

    private var wizardStep = WizardStep.SOURCE
    private var castTarget: CastTarget? = null
    private var castBackStep: WizardStep? = null
    private var sharedWeb = false
    private var webMode = WebMode.STREAMS
    private var mediaIntent = MediaIntent.ANY
    private var discoveryUi = DiscoveryUiState()
    private var networkSendKind: NetworkImageKind? = null
    private var networkSendTargets: List<CastDestination> = emptyList()
    private val networkSendConfirmed = HashSet<String>()
    private val networkSendFailed = LinkedHashMap<String, String>()
    private var networkSendDisconnect = false
    private var networkSendKeepAll = false
    private var networkSendDetached = false
    private var networkSendAirplayKept = false
    private var suppressCastStoppedStatus = false
    private var guardState = CastGuardState()
    private val selectedLocations = LinkedHashSet<String>()
    private var desktopMode = false
    private var isUserSeeking = false
    private var secretDialog: AlertDialog? = null
    private var secretDialogKey: String? = null
    private var askedNotificationPermission = false
    private var freshLaunch = false
    private var startupCheckStarted = false
    private var startupCheckJob: Job? = null
    private var startupNoDevicesShown = false
    private var lastActives: List<ActiveCast> = emptyList()
    private var lastPageUrl: String? = null
    private var slideSource = SlideSource.NONE
    private var docTitle: String? = null
    private var docLoadToken = 0
    private var pdfRenderer: PdfRenderer? = null
    private var pdfPfd: ParcelFileDescriptor? = null
    private var pdfPageCount = 0
    private var pdfPageIndex = -1
    private var pdfBitmap: Bitmap? = null
    private var pdfTouchStartX = 0f
    private var pdfTouchStartY = 0f
    private var odpBytes: ByteArray? = null
    private var odpViewerReady = false
    private var pendingScreenDevice: CastDevice? = null
    private var pendingScreenTitle: String? = null
    private var pendingCameraDestinations: List<CastDestination> = emptyList()
    private var pendingCameraTitle: String? = null
    private var slidesCasting = false
    private var snapshotToken = 0
    private val snapshotHandler = Handler(Looper.getMainLooper())
    private val snapshotGate = PageSnapshotGate()
    private var snapshotBitmap: Bitmap? = null
    private var snapshotPixels: IntArray? = null
    private var snapshotPixelsSize = 0
    private var snapshotInFlight = false
    private var imageEncoding = false
    private var pendingSlide: Bitmap? = null
    private var networkCastJob: Job? = null
    private val networkDeviceStates = LinkedHashMap<String, DisplayAuditSnapshot>()
    private var networkDeviceStoppingKey: String? = null
    private var networkRowsUiKey: String = ""
    private var auditDialog: AlertDialog? = null
    private var auditBinding: DialogDisplayAuditBinding? = null
    private val auditCards = LinkedHashMap<String, ItemAuditDisplayBinding>()
    private var streamPlayerDialog: AlertDialog? = null
    private var streamPlayerBinding: DialogStreamPlayerBinding? = null
    private var auditPlayer: ExoPlayer? = null
    private var auditJob: Job? = null
    private var auditWatching = false
    private var auditPausedByBackground = false
    private var auditDevices: List<CastDevice> = emptyList()
    private val auditSnapshots = LinkedHashMap<String, DisplayAuditSnapshot>()
    private val auditLastSignatures = LinkedHashMap<String, String>()
    private val auditEvents = ArrayDeque<String>()
    private var auditPendingSaveText: String? = null
    private val rehideBarsRunnable = object : Runnable {
        override fun run() {
            if (binding.pageCastOverlay.visibility != View.VISIBLE) return
            if (app.pageCast.running.value) setPageCastSystemBarsHidden(true)
            binding.root.postDelayed(this, IMMERSIVE_REHIDE_MS)
        }
    }

    private val filePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            candidates.clear()
            val candidate = addLocalFile(uri)
            showCastStep(CastTarget.Candidate(candidate), WizardStep.SOURCE)
        }
    }

    private val docPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) openDocumentPreview(uri)
    }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            AppLog.i("Ingress", "notification permission granted=$granted")
        }

    private val screenCaptureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            handleScreenShareConsent(result.resultCode, result.data)
        }

    private val audioPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            handleAudioPermission(granted)
        }

    private val cameraPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            handleCameraPermissions()
        }

    private val auditSaveLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            handleAuditSaveResult(uri)
        }

    private val wizardBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            handleWizardBack()
        }
    }

    private val pageCastBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            closePageCastOverlay(stopIfCasting = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = application as CastToAllApp
        guardState = CastGuardService.state.value
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        AppLog.i("Ingress", "activity created action=${intent?.action ?: "none"}")

        freshLaunch = savedInstanceState == null
        setupTopBar()
        setupSourcePanel()
        setupWebPanel()
        setupCastPanel()
        setupNetworkPanel()
        setupPageCast()
        setupIngress()
        setupSniffer()
        setupNowPlaying()
        onBackPressedDispatcher.addCallback(this, wizardBackCallback)
        onBackPressedDispatcher.addCallback(this, pageCastBackCallback)
        app.pageCast.onEnded = { message -> handlePageCastEnded(message) }
        app.screenShare.onEnded = { message -> handleScreenShareEnded(message) }
        app.cameraShare.onEnded = { message -> handleCameraShareEnded(message) }
        setDesktopMode(false, reload = false)
        renderCandidates()
        showSourceStep()
        handleIntent(intent)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    app.castManager.actives.collect { actives ->
                        val hadActiveCast = lastActives.isNotEmpty()
                        lastActives = actives
                        renderActives(actives)
                        handleSecretPrompt(actives.firstOrNull { it.prompt != null } ?: actives.firstOrNull())
                        updateNetworkSendStatusFromActives(actives)
                        if (wizardStep == WizardStep.NETWORK && binding.networkPanel.isVisible &&
                            networkCastUiKey(discoveryUi.devices) != networkRowsUiKey
                        ) {
                            renderNetworkDevices(discoveryUi)
                        }
                        if (actives.isEmpty() && hadActiveCast && app.castManager.errors.value.isNullOrBlank()) {
                            if (suppressCastStoppedStatus) {
                                suppressCastStoppedStatus = false
                            } else {
                                setStatus(getString(R.string.status_cast_stopped))
                            }
                        }
                    }
                }
                launch {
                    app.castManager.errors.collect { error ->
                        if (!error.isNullOrBlank()) setStatus(getString(R.string.status_cast_error, error))
                    }
                }
                launch {
                    app.castManager.discovery.collect { ui ->
                        discoveryUi = ui
                        renderCastDevices(ui)
                        renderNetworkDevices(ui)
                        if (ui.devices.isNotEmpty() && startupNoDevicesShown) {
                            startupNoDevicesShown = false
                            if (binding.statusText.text?.toString() ==
                                getString(R.string.status_no_cast_displays)
                            ) {
                                setStatus("")
                            }
                        }
                    }
                }
                launch {
                    CastGuardService.state.collect { state ->
                        val changed = state != guardState
                        guardState = state
                        if (!changed || !::binding.isInitialized) return@collect
                        updateNetworkActionButtons()
                        if (wizardStep == WizardStep.NETWORK && binding.networkPanel.isVisible) {
                            renderNetworkDevices(discoveryUi)
                            val text = if (state.phase == CastGuardPhase.IDLE) {
                                ""
                            } else {
                                guardStatusText(state, includeStopped = true)
                            }
                            if (text.isNotEmpty()) setNetworkTestStatus(text)
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.castManager.startDiscovery()
        if (auditDialog?.isShowing == true && auditWatching && auditPausedByBackground) {
            auditPausedByBackground = false
            startAuditPolling()
        }
        if (wizardStep == WizardStep.NETWORK) startNetworkCastPolling()
        if (freshLaunch && !startupCheckStarted) {
            startupCheckStarted = true
            startStartupNetworkCheck()
        }
    }

    override fun onStop() {
        auditPlayer?.pause()
        if (startupCheckJob != null) {
            startupCheckJob?.cancel()
            startupCheckJob = null
            startupCheckStarted = false
        }
        if (auditJob != null) {
            stopAuditPolling()
            if (auditDialog?.isShowing == true && auditWatching) {
                auditPausedByBackground = true
                renderDisplayAudit()
            }
        }
        stopNetworkCastPolling()
        app.castManager.stopDiscovery()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        binding.snifferWebView.onResume()
        if (slidesCasting && app.pageCast.running.value &&
            binding.pageCastOverlay.visibility == View.VISIBLE
        ) {
            snapshotHandler.removeCallbacks(snapshotRunnable)
            snapshotHandler.postDelayed(snapshotRunnable, SLIDES_POLL_MS)
        }
    }

    override fun onPause() {
        pauseSlideCapture()
        binding.snifferWebView.onPause()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::binding.isInitialized &&
            binding.pageCastOverlay.visibility == View.VISIBLE
        ) {
            setPageCastSystemBarsHidden(true)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onDestroy() {
        secretDialog?.dismiss()
        secretDialog = null
        streamPlayerDialog?.dismiss()
        streamPlayerDialog = null
        releaseAuditPlayer()
        streamPlayerBinding = null
        stopAuditPolling()
        stopNetworkCastPolling()
        auditDialog?.dismiss()
        auditDialog = null
        auditBinding = null
        auditCards.clear()
        stopSlideCapture()
        docLoadToken++
        if (::binding.isInitialized) closePdfRenderer()
        if (app.pageCast.running.value) app.pageCast.stop()
        app.pageCast.onEnded = null
        app.screenShare.onEnded = null
        app.cameraShare.onEnded = null
        binding.pageWebView.stopLoading()
        binding.pageWebView.destroy()
        binding.snifferWebView.stopLoading()
        binding.snifferWebView.destroy()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- setup

    private fun setupTopBar() {
        binding.navBackButton.setOnClickListener { handleWizardBack() }
        binding.logButton.setOnClickListener { showLogsDialog() }
    }

    private fun setupSourcePanel() {
        addSourceRow(
            R.id.sourceVideoRow,
            R.string.source_video_title,
            R.string.source_video_desc,
            R.drawable.ic_video,
        ) {
            setStatus("")
            candidates.clear()
            renderCandidates()
            showWebStep(share = false, mode = WebMode.STREAMS, intent = MediaIntent.VIDEO)
        }
        addSourceRow(
            R.id.sourceAudioRow,
            R.string.source_audio_title,
            R.string.source_audio_desc,
            R.drawable.ic_audio,
        ) {
            setStatus("")
            candidates.clear()
            renderCandidates()
            showWebStep(share = false, mode = WebMode.STREAMS, intent = MediaIntent.AUDIO)
        }
        addSourceRow(
            R.id.sourcePageRow,
            R.string.source_page_title,
            R.string.source_page_desc,
            R.drawable.ic_page,
        ) {
            setStatus("")
            showWebStep(share = false, mode = WebMode.PAGE)
        }
        addSourceRow(
            R.id.sourceSlidesRow,
            R.string.source_slides_title,
            R.string.source_slides_desc,
            R.drawable.ic_slides,
        ) {
            setStatus("")
            runCatching {
                docPicker.launch(arrayOf(PDF_MIME, ODP_MIME))
            }.onFailure { AppLog.w("Ingress", "slides picker failed: ${it.message}") }
        }
        addSourceRow(
            R.id.sourceFileRow,
            R.string.source_file_title,
            R.string.source_file_desc,
            R.drawable.ic_file,
        ) {
            runCatching { filePicker.launch(arrayOf("video/*", "audio/*")) }
                .onFailure { AppLog.w("Ingress", "file picker failed: ${it.message}") }
        }
        addSourceRow(
            R.id.sourceScreenRow,
            R.string.source_screen_title,
            R.string.source_screen_desc,
            R.drawable.ic_screen_share,
        ) {
            showCastStep(CastTarget.ScreenShare, WizardStep.SOURCE)
        }
        addSourceRow(
            R.id.sourceCameraRow,
            R.string.source_camera_title,
            R.string.source_camera_desc,
            R.drawable.ic_camera,
        ) {
            setStatus("")
            selectedLocations.clear()
            showCastStep(CastTarget.CameraShare, WizardStep.SOURCE)
        }
        addSourceRow(
            R.id.sourceNetworkRow,
            R.string.source_network_title,
            R.string.source_network_desc,
            R.drawable.ic_network,
        ) {
            setStatus("")
            app.castManager.startDiscovery()
            showNetworkCheck()
        }
    }

    private fun addSourceRow(
        rowId: Int,
        titleRes: Int,
        descRes: Int,
        iconRes: Int,
        onClick: () -> Unit,
    ) {
        val container = binding.sourceRowsContainer
        val lastRow = container.getChildAt(container.childCount - 1) as? LinearLayout
        val row = if (lastRow != null && lastRow.childCount < 2) {
            lastRow
        } else {
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (container.childCount > 0) topMargin = dp(10)
                }
                container.addView(this)
            }
        }
        val card = ItemSourceCardBinding.inflate(layoutInflater, row, false)
        card.root.id = rowId
        card.sourceIcon.setImageResource(iconRes)
        card.sourceTitle.setText(titleRes)
        card.sourceSubtitle.setText(descRes)
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        if (row.childCount == 1) {
            lp.marginStart = dp(5)
        } else {
            lp.marginEnd = dp(5)
        }
        card.root.layoutParams = lp
        card.root.setOnClickListener { onClick() }
        row.addView(card.root)
    }

    private fun setupWebPanel() {
        binding.signInButton.setOnClickListener { startSignIn() }
    }

    private fun setupCastPanel() {
        binding.castProxyButton.setOnClickListener {
            (castTarget as? CastTarget.Candidate)?.let { updateProxied(it.candidate.id, true) }
        }
        binding.castDirectButton.setOnClickListener {
            (castTarget as? CastTarget.Candidate)?.let { updateProxied(it.candidate.id, false) }
        }
        binding.castOpenButton.setOnClickListener {
            (castTarget as? CastTarget.Candidate)?.let { openExternal(it.candidate) }
        }
        binding.castSelectedButton.setOnClickListener { castSelectedLocations() }
    }

    private fun setupNetworkPanel() {
        binding.networkRescanButton.setOnClickListener {
            app.castManager.rescan()
            renderNetworkDevices(discoveryUi)
        }
        binding.networkTestAllButton.setOnClickListener {
            sendNetworkImage(discoveryUi.devices, NetworkImageKind.TEST)
        }
        binding.networkWarningAllBailButton.setOnClickListener { sendWarningToAll(bail = true) }
        binding.networkWarningAllKeepButton.setOnClickListener { sendWarningToAll(bail = false) }
        binding.networkStopBroadcastButton.setOnClickListener { stopKeptWarningBroadcast() }
        binding.networkStopAllButton.setOnClickListener { confirmKillSwitch(blockAll = false) }
        binding.networkBlockAllButton.setOnClickListener { confirmKillSwitch(blockAll = true) }
        binding.networkGuardOffButton.setOnClickListener {
            AppLog.i("Cast", "guard turn off requested from screen")
            CastGuardService.turnOff(this)
        }
        binding.networkAuditButton.setOnClickListener { showDisplayAuditDialog() }
    }

    /** Warning to all: bail after sending, or keep the connections and offer a stop button. */
    private fun sendWarningToAll(bail: Boolean) {
        if (discoveryUi.devices.isEmpty()) return
        sendNetworkImage(
            devices = discoveryUi.devices,
            kind = NetworkImageKind.WARNING,
            disconnectAfterSend = bail,
            keepConnectionAll = !bail,
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupPageCast() {
        binding.pageCastCancelButton.setOnClickListener {
            if (app.pageCast.running.value) {
                app.pageCast.stop()
                app.castManager.stop()
            } else {
                closePageCastOverlay(stopIfCasting = false)
            }
        }
        binding.pageCastCastButton.setOnClickListener { startPageCastFlow() }
        binding.pdfPageView.setOnTouchListener { _, event ->
            if (slideSource != SlideSource.PDF) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pdfTouchStartX = event.x
                    pdfTouchStartY = event.y
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.x - pdfTouchStartX
                    val dy = event.y - pdfTouchStartY
                    if (abs(dx) > SWIPE_MIN_PX && abs(dx) > abs(dy) * 1.5f) {
                        showPdfPage(pdfPageIndex + if (dx < 0f) 1 else -1)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> true
            }
        }
        binding.pageWebView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                val message = consoleMessage.message().orEmpty()
                if (message.startsWith(VIEWER_LOG_PREFIX)) {
                    AppLog.i("PageCast", "viewer ${message.removePrefix(VIEWER_LOG_PREFIX).trim()}")
                }
                return true
            }
        }
    }

    private fun setupIngress() {
        binding.loadUrlButton.setOnClickListener { handleUrlInput() }
        binding.urlInput.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE || enter) {
                handleUrlInput()
                true
            } else {
                false
            }
        }
        binding.uaMobileButton.setOnClickListener { setDesktopMode(false) }
        binding.uaDesktopButton.setOnClickListener { setDesktopMode(true) }
    }

    private fun setupSniffer() {
        sniffer = SnifferEngine(
            webView = binding.snifferWebView,
            onCandidate = { candidate -> addCandidate(candidate) },
            onEvent = { event -> onSniffEvent(event) },
        )
    }

    private fun setupNowPlaying() {
        binding.playPauseButton.setOnClickListener { app.castManager.togglePlayPause() }
        binding.stopCastButton.setOnClickListener { app.castManager.stop() }
        binding.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) binding.positionText.text = formatTime(progress.toLong())
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = false
                val progress = seekBar?.progress ?: return
                app.castManager.seekTo(progress.toLong())
            }
        })
    }

    // ---------------------------------------------------------------- wizard

    /**
     * One quick discovery check after a normal app launch. If no castable display shows up within
     * a few seconds on the start screen, show a short message instead of staying silent.
     */
    private fun startStartupNetworkCheck() {
        startupCheckJob?.cancel()
        AppLog.i("Cast", "startup network check")
        startupCheckJob = lifecycleScope.launch {
            val found = withTimeoutOrNull(STARTUP_NETWORK_CHECK_MS) {
                while (discoveryUi.devices.isEmpty()) delay(STARTUP_NETWORK_POLL_MS)
                true
            } == true
            startupCheckJob = null
            if (found) return@launch
            if (wizardStep != WizardStep.SOURCE || discoveryUi.devices.isNotEmpty()) return@launch
            if (!binding.statusText.text.isNullOrBlank() || app.castManager.actives.value.isNotEmpty()) {
                return@launch
            }
            AppLog.i("Cast", "startup network check: no castable displays")
            startupNoDevicesShown = true
            setStatus(getString(R.string.status_no_cast_displays))
        }
    }

    private fun showSourceStep() {
        wizardStep = WizardStep.SOURCE
        stopNetworkCastPolling()
        castTarget = null
        castBackStep = null
        binding.titleText.setText(R.string.app_name)
        binding.sourcePanel.visibility = View.VISIBLE
        binding.webPanel.visibility = View.GONE
        binding.castPanel.visibility = View.GONE
        binding.networkPanel.visibility = View.GONE
        setStatus("")
        binding.scrollView.scrollTo(0, 0)
        updateWizardChrome()
        AppLog.i("Ingress", "wizard step=source")
    }

    private fun showWebStep(
        share: Boolean,
        mode: WebMode = WebMode.STREAMS,
        intent: MediaIntent = MediaIntent.ANY,
    ) {
        wizardStep = WizardStep.WEB
        stopNetworkCastPolling()
        sharedWeb = share
        webMode = mode
        val pageMode = mode == WebMode.PAGE
        mediaIntent = if (pageMode) MediaIntent.ANY else intent
        sniffer.setIntent(mediaIntent)
        binding.titleText.setText(
            when {
                share -> when (mediaIntent) {
                    MediaIntent.VIDEO -> R.string.title_choose_video
                    MediaIntent.AUDIO -> R.string.title_choose_audio
                    MediaIntent.ANY -> R.string.title_choose_media
                }
                pageMode -> R.string.title_page
                else -> when (mediaIntent) {
                    MediaIntent.VIDEO -> R.string.title_stream_video
                    MediaIntent.AUDIO -> R.string.title_stream_audio
                    MediaIntent.ANY -> R.string.title_stream
                }
            },
        )
        binding.sourcePanel.visibility = View.GONE
        binding.webPanel.visibility = View.VISIBLE
        binding.castPanel.visibility = View.GONE
        binding.networkPanel.visibility = View.GONE
        binding.webPageHint.visibility = if (pageMode) View.VISIBLE else View.GONE
        binding.webUrlRow.visibility = if (share) View.GONE else View.VISIBLE
        binding.webUaRow.visibility = if (share || pageMode) View.GONE else View.VISIBLE
        binding.webSharedText.visibility = if (share) View.VISIBLE else View.GONE
        binding.urlInput.setHint(
            when {
                pageMode -> R.string.url_hint_page
                mediaIntent == MediaIntent.VIDEO -> R.string.url_hint_video
                mediaIntent == MediaIntent.AUDIO -> R.string.url_hint_audio
                else -> R.string.url_hint
            },
        )
        binding.streamsLabelText.setText(
            when (mediaIntent) {
                MediaIntent.VIDEO -> R.string.streams_label_video
                MediaIntent.AUDIO -> R.string.streams_label_audio
                MediaIntent.ANY -> R.string.streams_label
            },
        )
        val sharedUrl = lastPageUrl ?: binding.urlInput.text?.toString()?.trim().orEmpty()
        binding.webSharedText.text = getString(R.string.web_shared_host, hostOf(sharedUrl))
        binding.streamsHeaderRow.visibility = if (pageMode) View.GONE else View.VISIBLE
        binding.candidatesContainer.visibility = if (pageMode) View.GONE else View.VISIBLE
        updateWebEmptyText()
        binding.emptyStreamsText.visibility =
            if (!pageMode && candidates.isEmpty()) View.VISIBLE else View.GONE
        binding.scrollView.scrollTo(0, 0)
        updateWizardChrome()
        val modeLabel = if (pageMode) "page" else "streams"
        AppLog.i(
            "Ingress",
            "wizard step=web shared=$share mode=$modeLabel intent=${mediaIntent.logLabel}",
        )
    }

    private fun showCastStep(target: CastTarget, back: WizardStep?) {
        wizardStep = WizardStep.CAST
        stopNetworkCastPolling()
        castTarget = target
        castBackStep = back
        selectedLocations.clear()
        binding.titleText.setText(R.string.title_cast)
        binding.sourcePanel.visibility = View.GONE
        binding.webPanel.visibility = View.GONE
        binding.castPanel.visibility = View.VISIBLE
        binding.networkPanel.visibility = View.GONE
        setStatus("")
        renderCastTarget()
        renderCastDevices(discoveryUi)
        binding.scrollView.scrollTo(0, 0)
        updateWizardChrome()
        val label = when (target) {
            is CastTarget.Candidate -> target.candidate.title
            CastTarget.ScreenShare -> "screen"
            CastTarget.CameraShare -> "camera"
        }
        AppLog.i("Ingress", "wizard step=cast target=$label")
    }

    private fun showNetworkCheck() {
        wizardStep = WizardStep.NETWORK
        binding.titleText.setText(R.string.title_network)
        binding.sourcePanel.visibility = View.GONE
        binding.webPanel.visibility = View.GONE
        binding.castPanel.visibility = View.GONE
        binding.networkPanel.visibility = View.VISIBLE
        networkDeviceStates.clear()
        setStatus("")
        val ip = NetworkUtils.localIpv4Address()
        val ssid = NetworkUtils.wifiSsid(this)
        binding.networkSummary.text = when {
            ip != null && ssid != null -> getString(R.string.network_summary_wifi_named, ssid, ip)
            ip != null -> getString(R.string.network_summary_wifi, ip)
            else -> getString(R.string.network_summary_no_wifi)
        }
        if (networkSendKind == null) {
            val text = if (guardState.phase == CastGuardPhase.STOPPED ||
                guardState.phase == CastGuardPhase.IDLE
            ) {
                ""
            } else {
                guardStatusText(guardState, includeStopped = false)
            }
            setNetworkTestStatus(text)
        }
        renderNetworkDevices(discoveryUi)
        startNetworkCastPolling()
        binding.scrollView.scrollTo(0, 0)
        updateWizardChrome()
        AppLog.i("Ingress", "wizard step=network devices=${discoveryUi.devices.size}")
    }

    private fun selectCandidate(candidate: MediaCandidate) {
        val current = candidates.firstOrNull { it.id == candidate.id } ?: candidate
        showCastStep(CastTarget.Candidate(current), WizardStep.WEB)
    }

    private fun updateWizardChrome() {
        val canGoBack = when (wizardStep) {
            WizardStep.SOURCE -> false
            WizardStep.WEB -> !sharedWeb
            WizardStep.CAST -> castBackStep != null
            WizardStep.NETWORK -> true
        }
        binding.logoImage.visibility = if (wizardStep == WizardStep.SOURCE) View.VISIBLE else View.GONE
        binding.navBackButton.visibility = if (canGoBack) View.VISIBLE else View.GONE
        wizardBackCallback.isEnabled = canGoBack
    }

    private fun handleWizardBack() {
        when (wizardStep) {
            WizardStep.SOURCE -> Unit
            WizardStep.WEB -> showSourceStep()
            WizardStep.CAST -> when (castBackStep) {
                WizardStep.SOURCE -> showSourceStep()
                WizardStep.WEB -> showWebStep(sharedWeb, intent = mediaIntent)
                else -> finish()
            }
            WizardStep.NETWORK -> showSourceStep()
        }
    }

    private fun updateWebEmptyText() {
        val res = when {
            mediaIntent == MediaIntent.VIDEO && sharedWeb -> R.string.empty_streams_video_share
            mediaIntent == MediaIntent.VIDEO -> R.string.empty_streams_video_web
            mediaIntent == MediaIntent.AUDIO && sharedWeb -> R.string.empty_streams_audio_share
            mediaIntent == MediaIntent.AUDIO -> R.string.empty_streams_audio_web
            sharedWeb -> R.string.empty_streams_share
            else -> R.string.empty_streams_web
        }
        binding.emptyStreamsText.setText(res)
    }

    private fun renderCastTarget() {
        val target = castTarget ?: return
        when (target) {
            is CastTarget.Candidate -> {
                val candidate = target.candidate
                binding.castSelectedTitle.text = candidate.title
                binding.castSelectedSubtitle.text = getString(
                    R.string.cast_selected_candidate,
                    kindLabel(candidate.kind),
                    candidateSubtitle(candidate),
                )
                val showMode = !candidate.isLocal
                val modeVisibility = if (showMode) View.VISIBLE else View.GONE
                binding.castOptionsLabel.visibility = modeVisibility
                binding.castOptionsHint.visibility = modeVisibility
                binding.castModeRow.visibility = View.VISIBLE
                binding.castProxyButton.visibility = modeVisibility
                binding.castDirectButton.visibility = modeVisibility
                styleToggle(binding.castProxyButton, candidate.proxied)
                styleToggle(binding.castDirectButton, !candidate.proxied)
            }

            CastTarget.ScreenShare -> {
                binding.castSelectedTitle.setText(R.string.screen_share_label)
                binding.castSelectedSubtitle.setText(R.string.cast_screen_subtitle)
                binding.castOptionsLabel.visibility = View.GONE
                binding.castOptionsHint.visibility = View.GONE
                binding.castModeRow.visibility = View.GONE
            }

            CastTarget.CameraShare -> {
                binding.castSelectedTitle.setText(R.string.camera_share_label)
                binding.castSelectedSubtitle.setText(R.string.camera_share_subtitle)
                binding.castOptionsLabel.visibility = View.GONE
                binding.castOptionsHint.visibility = View.GONE
                binding.castModeRow.visibility = View.GONE
            }
        }
    }

    private fun renderCastDevices(ui: DiscoveryUiState) {
        binding.castDevicesContainer.removeAllViews()
        val selectable = castTarget is CastTarget.Candidate || castTarget is CastTarget.CameraShare
        if (selectable) {
            val validKeys = ui.devices.map { locationKey(it.protocol, it) }.toSet()
            selectedLocations.retainAll(validKeys)
        }
        val inflater = layoutInflater
        for (device in ui.devices) {
            val row = ItemDeviceBinding.inflate(inflater, binding.castDevicesContainer, false)
            row.deviceName.text = device.name
            row.deviceDetail.text = device.detail
            row.deviceProtocol.text = protocolLabel(device.protocol)
            if (selectable) {
                val selected = locationKey(device.protocol, device) in selectedLocations
                row.deviceCheck.visibility = if (selected) View.VISIBLE else View.GONE
                row.root.setOnClickListener { toggleCastLocation(device.protocol, device) }
            } else {
                row.deviceCheck.visibility = View.GONE
                row.root.setOnClickListener { onCastLocationPicked(device.protocol, device) }
            }
            binding.castDevicesContainer.addView(row.root)
        }
        val scanningText = getString(R.string.sheet_scanning)
        val notes = ui.notes.joinToString("\n")
        val hint = if (selectable && ui.devices.isNotEmpty() && wizardStep == WizardStep.CAST) {
            getString(R.string.cast_select_hint)
        } else {
            ""
        }
        val status = when {
            ui.devices.isEmpty() && notes.isNotEmpty() ->
                notes + if (ui.scanning) "\n$scanningText" else ""
            ui.devices.isEmpty() && ui.scanComplete -> getString(R.string.sheet_no_devices)
            ui.devices.isEmpty() -> scanningText
            ui.scanning && !ui.scanComplete -> scanningText
            notes.isNotEmpty() -> if (hint.isNotEmpty()) "$notes\n$hint" else notes
            hint.isNotEmpty() -> hint
            else -> ""
        }
        binding.castDevicesStatus.text = status
        binding.castDevicesStatus.visibility = if (status.isEmpty()) View.GONE else View.VISIBLE
        updateCastSelectionUi()
    }

    private fun locationKey(protocol: CastProtocol, device: CastDevice): String =
        "${protocol.name}:${device.id.ifBlank { device.name }}"

    private fun toggleCastLocation(protocol: CastProtocol, device: CastDevice) {
        val key = locationKey(protocol, device)
        if (!selectedLocations.remove(key)) selectedLocations.add(key)
        renderCastDevices(discoveryUi)
    }

    private fun updateCastSelectionUi() {
        val show = wizardStep == WizardStep.CAST &&
            (castTarget is CastTarget.Candidate || castTarget is CastTarget.CameraShare) &&
            selectedLocations.isNotEmpty()
        binding.castSelectedButton.visibility = if (show) View.VISIBLE else View.GONE
        if (show) {
            binding.castSelectedButton.text = if (selectedLocations.size == 1) {
                getString(R.string.cast_to_one)
            } else {
                getString(R.string.cast_to_many, selectedLocations.size.toString())
            }
        }
    }

    private fun castSelectedLocations() {
        val candidate = (castTarget as? CastTarget.Candidate)?.candidate
        val camera = castTarget is CastTarget.CameraShare
        if (candidate == null && !camera) return
        val destinations = discoveryUi.devices
            .filter { locationKey(it.protocol, it) in selectedLocations }
            .map { CastDestination(it.protocol, it) }
        if (destinations.isEmpty()) return
        if (destinations.count { it.protocol == CastProtocol.AIRPLAY } > 1) {
            setStatus(getString(R.string.cast_airplay_multi))
            return
        }
        selectedLocations.clear()
        renderCastDevices(discoveryUi)
        if (camera) {
            startCameraShareToDestinations(destinations)
        } else if (candidate != null) {
            castCandidateToDestinations(candidate, destinations)
        }
    }

    private fun startNetworkCastPolling() {
        stopNetworkCastPolling()
        networkCastJob = lifecycleScope.launch {
            while (isActive) {
                val devices = discoveryUi.devices
                if (devices.isNotEmpty()) {
                    val snapshots = app.castManager.auditDevices(devices)
                    if (!isActive) break
                    val keys = devices.map { auditDeviceKey(it) }.toSet()
                    networkDeviceStates.keys.retainAll(keys)
                    for (snapshot in snapshots) {
                        networkDeviceStates[auditDeviceKey(snapshot.device)] = snapshot
                    }
                    if (wizardStep == WizardStep.NETWORK && binding.networkPanel.isVisible &&
                        networkCastUiKey(devices) != networkRowsUiKey
                    ) {
                        renderNetworkDevices(discoveryUi)
                    }
                } else {
                    networkDeviceStates.clear()
                }
                delay(NETWORK_CAST_POLL_MS)
            }
        }
    }

    private fun stopNetworkCastPolling() {
        networkCastJob?.cancel()
        networkCastJob = null
    }

    private fun networkCastUiKey(devices: List<CastDevice>): String = buildString {
        for (device in devices) {
            val key = auditDeviceKey(device)
            val casting = CastDeviceActivity.isCasting(device, lastActives, networkDeviceStates[key])
            append(key).append('=').append(if (casting) '1' else '0').append(';')
        }
        append("stopping=").append(networkDeviceStoppingKey.orEmpty())
        append(";guard=").append(guardState.active)
    }

    private fun renderNetworkDevices(ui: DiscoveryUiState) {
        if (!::binding.isInitialized) return
        binding.networkDevicesContainer.removeAllViews()
        val inflater = layoutInflater
        val guardActive = guardState.active
        for (device in ui.devices) {
            val row = ItemNetworkDeviceBinding.inflate(inflater, binding.networkDevicesContainer, false)
            val key = auditDeviceKey(device)
            val stopping = networkDeviceStoppingKey == key
            val actionsEnabled = !guardActive && networkDeviceStoppingKey == null
            val casting = CastDeviceActivity.isCasting(
                device = device,
                actives = lastActives,
                snapshot = networkDeviceStates[key],
            )
            row.networkDeviceName.text = device.name
            row.networkDeviceDetail.text = device.detail
            row.networkDeviceProtocol.text = protocolLabel(device.protocol)
            row.networkDeviceTestAction.setOnClickListener {
                sendNetworkImage(listOf(device), NetworkImageKind.TEST)
            }
            row.networkDeviceWarningAction.setOnClickListener {
                sendNetworkImage(listOf(device), NetworkImageKind.WARNING)
            }
            row.networkDeviceTestAction.isEnabled = actionsEnabled
            row.networkDeviceWarningAction.isEnabled = actionsEnabled
            row.networkDeviceBlockAction.setOnClickListener { confirmBlockDevice(device) }
            row.networkDeviceBlockAction.isEnabled = actionsEnabled
            val showStop = casting && !guardActive
            row.networkDeviceStopCastAction.visibility = if (showStop) View.VISIBLE else View.GONE
            row.networkDeviceStopCastAction.isEnabled = showStop && networkDeviceStoppingKey == null
            row.networkDeviceStopCastAction.text = getString(
                if (stopping) R.string.network_device_stopping_button
                else R.string.network_device_stop_cast,
            )
            row.networkDeviceStopCastAction.setOnClickListener { stopCastOnDevice(device) }
            binding.networkDevicesContainer.addView(row.root)
        }
        val notes = ui.notes.joinToString("\n")
        val scanningText = getString(R.string.network_scanning)
        val status = when {
            ui.devices.isEmpty() && notes.isNotEmpty() ->
                notes + if (ui.scanning) "\n$scanningText" else ""
            ui.devices.isEmpty() && ui.scanComplete -> getString(R.string.network_no_devices)
            ui.devices.isEmpty() -> scanningText
            ui.scanning && !ui.scanComplete -> getString(R.string.network_devices_found_scanning, ui.devices.size.toString())
            else -> {
                val found = getString(R.string.network_devices_found, ui.devices.size.toString())
                if (notes.isNotEmpty()) "$found\n$notes" else found
            }
        }
        binding.networkScanStatus.text = status
        binding.networkScanStatus.visibility = if (status.isBlank()) View.GONE else View.VISIBLE
        val showDevices = ui.devices.isNotEmpty()
        binding.networkDevicesContainer.visibility = if (showDevices) View.VISIBLE else View.GONE
        binding.networkActionsCard.visibility = if (showDevices) View.VISIBLE else View.GONE
        updateNetworkActionButtons()
        networkRowsUiKey = networkCastUiKey(ui.devices)
    }

    private fun updateNetworkActionButtons() {
        val guardActive = guardState.active
        val showStopBroadcast = networkSendKeepAll && networkSendKind != null
        binding.networkStopBroadcastButton.visibility = if (showStopBroadcast) View.VISIBLE else View.GONE
        binding.networkStopBroadcastButton.isEnabled = showStopBroadcast && !guardActive
        binding.networkTestAllButton.isEnabled = !guardActive
        binding.networkWarningAllBailButton.isEnabled = !guardActive
        binding.networkWarningAllKeepButton.isEnabled = !guardActive
        binding.networkStopAllButton.isEnabled = !guardActive
        binding.networkBlockAllButton.isEnabled = !guardActive
        binding.networkGuardOffButton.visibility = if (guardActive) View.VISIBLE else View.GONE
        val turningOff = guardState.phase == CastGuardPhase.STOPPING
        binding.networkGuardOffButton.isEnabled = guardActive && !turningOff
        binding.networkGuardOffButton.text = when {
            turningOff -> getString(R.string.network_guard_stopping)
            guardState.mode == CastGuardMode.BLOCK -> getString(R.string.network_guard_off_block)
            guardState.mode == CastGuardMode.STOP -> getString(R.string.network_guard_off_stop)
            else -> getString(R.string.network_guard_off)
        }
    }

    private fun guardStatusText(state: CastGuardState, includeStopped: Boolean): String =
        when (state.phase) {
            CastGuardPhase.IDLE -> ""
            CastGuardPhase.STARTING -> getString(
                R.string.network_guard_starting,
                state.total.toString(),
            )
            CastGuardPhase.RUNNING -> {
                val ready = state.ready.toString()
                when {
                    state.total > 0 && state.ready == state.total -> getString(
                        if (state.mode == CastGuardMode.BLOCK) R.string.network_guard_block_on
                        else R.string.network_guard_stop_on,
                        ready,
                    )
                    state.failed.isNotEmpty() -> getString(
                        R.string.network_guard_partial,
                        ready,
                        state.total.toString(),
                        state.failed.joinToString("; "),
                    )
                    else -> getString(
                        R.string.network_guard_on_count,
                        ready,
                        state.total.toString(),
                    )
                }
            }
            CastGuardPhase.STOPPING -> getString(R.string.network_guard_stopping)
            CastGuardPhase.STOPPED -> when {
                !includeStopped -> ""
                state.failed.isEmpty() -> getString(R.string.network_guard_stopped)
                else -> getString(
                    R.string.network_guard_stopped_clear_failed,
                    state.failed.size.toString(),
                    state.failed.joinToString("; "),
                )
            }
            CastGuardPhase.FAILED -> getString(
                R.string.network_guard_failed,
                state.message?.takeIf { it.isNotBlank() }
                    ?: state.failed.joinToString("; ").ifBlank {
                        getString(R.string.error_cast_generic)
                    },
            )
        }

    private fun setNetworkTestStatus(message: String) {
        binding.networkTestStatus.text = message
        binding.networkTestStatus.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
    }

    private fun networkTargetKey(destination: CastDestination): String =
        "${destination.protocol.name}:${destination.device.id.ifBlank { destination.device.name }}"

    private fun sendNetworkImage(
        devices: List<CastDevice>,
        kind: NetworkImageKind,
        disconnectAfterSend: Boolean = false,
        keepConnectionAll: Boolean = false,
    ) {
        if (devices.isEmpty()) return
        if (guardState.active) {
            setNetworkTestStatus(guardStatusText(guardState, includeStopped = true))
            return
        }
        if (app.pageCast.running.value) {
            val wasNetworkSend = networkSendKind != null
            app.pageCast.stop()
            if (wasNetworkSend) {
                clearNetworkSend()
                setNetworkTestStatus("")
            }
        }
        if (app.castManager.actives.value.isNotEmpty()) app.castManager.stop()
        requestNotificationPermissionIfNeeded()
        networkSendKind = kind
        networkSendTargets = devices.map { CastDestination(it.protocol, it) }
        networkSendConfirmed.clear()
        networkSendFailed.clear()
        networkSendDisconnect = disconnectAfterSend
        networkSendKeepAll = keepConnectionAll
        networkSendDetached = false
        networkSendAirplayKept = false
        updateNetworkActionButtons()
        if (keepConnectionAll) {
            AppLog.i("PageCast", "${kind.logLabel} keep connection requested displays=${networkSendTargets.size}")
        } else if (networkSendDisconnect) {
            AppLog.i("PageCast", "${kind.logLabel} disconnect after send requested displays=${networkSendTargets.size}")
        }
        setNetworkTestStatus(networkSendingMessage(kind, networkSendTargets))
        val targets = networkSendTargets
        val keepConnectionRequested = keepConnectionAll
        val disconnectRequested = networkSendDisconnect
        lifecycleScope.launch {
            val pngs = withContext(Dispatchers.Default) {
                runCatching {
                    when (kind) {
                        NetworkImageKind.TEST -> targets.map { target ->
                            TestImage.png(this@MainActivity, target.device.name)
                        }
                        NetworkImageKind.WARNING -> {
                            val network = NetworkUtils.wifiSsid(this@MainActivity)
                                ?: getString(R.string.warning_network_fallback)
                            listOf(WarningImage.png(this@MainActivity, network))
                        }
                    }
                }.getOrNull()
            }
            if (networkSendKind != kind || networkSendTargets != targets ||
                networkSendKeepAll != keepConnectionRequested ||
                networkSendDisconnect != disconnectRequested
            ) {
                return@launch
            }
            if (pngs == null || pngs.isEmpty() || pngs.any { it.isEmpty() }) {
                clearNetworkSend()
                setNetworkTestStatus(
                    getString(
                        if (kind == NetworkImageKind.TEST) R.string.network_test_make_failed
                        else R.string.network_warning_make_failed,
                    ),
                )
                AppLog.w("PageCast", "${kind.logLabel} render failed")
                return@launch
            }
            val summary = networkTargetSummary(targets)
            val sizes = pngs.joinToString(",") { it.size.toString() }
            AppLog.i("PageCast", "${kind.logLabel} png bytes=$sizes targets=$summary")
            val title = getString(
                if (kind == NetworkImageKind.TEST) R.string.network_test_title
                else R.string.network_warning_title,
            )
            val mode = if (kind == NetworkImageKind.TEST) PageImageMode.TEST else PageImageMode.WARNING
            if (kind == NetworkImageKind.TEST && targets.size > 1) {
                app.pageCast.sendImages(targets.zip(pngs), title, mode)
            } else {
                app.pageCast.sendImage(targets, title, pngs.first(), mode)
            }
        }
    }

    private fun networkTargetSummary(targets: List<CastDestination>): String {
        if (targets.size == 1) return targets.first().device.name
        val names = targets.take(3).joinToString(", ") { it.device.name }
        val more = if (targets.size > 3) " +${targets.size - 3} more" else ""
        return "${targets.size} displays: $names$more"
    }

    private fun networkSendingMessage(kind: NetworkImageKind, targets: List<CastDestination>): String {
        val count = targets.size
        return if (count <= 1) {
            getString(
                if (kind == NetworkImageKind.TEST) R.string.network_test_sending
                else R.string.network_warning_sending,
                targets.firstOrNull()?.device?.name.orEmpty(),
            )
        } else {
            getString(
                if (kind == NetworkImageKind.TEST) R.string.network_test_sending_many
                else R.string.network_warning_sending_many,
                count.toString(),
            )
        }
    }

    private fun networkResultMessage(kind: NetworkImageKind, targets: List<CastDestination>): String {
        val sendingRes = if (kind == NetworkImageKind.TEST) R.string.network_test_sending else R.string.network_warning_sending
        val sendingManyRes = if (kind == NetworkImageKind.TEST) R.string.network_test_sending_many else R.string.network_warning_sending_many
        val sentRes = if (kind == NetworkImageKind.TEST) R.string.network_test_sent else R.string.network_warning_sent
        val sentManyRes = if (kind == NetworkImageKind.TEST) R.string.network_test_sent_many else R.string.network_warning_sent_many
        val failedRes = if (kind == NetworkImageKind.TEST) R.string.network_test_failed else R.string.network_warning_failed
        val total = targets.size
        val failed = targets.filter { networkTargetKey(it) in networkSendFailed }
        val confirmed = targets.count { networkTargetKey(it) in networkSendConfirmed }
        val pending = total - confirmed - failed.size
        if (pending > 0) {
            return if (total == 1) {
                getString(sendingRes, targets.first().device.name)
            } else {
                getString(sendingManyRes, total.toString())
            }
        }
        if (failed.isEmpty()) {
            return if (total == 1) {
                getString(sentRes, targets.first().device.name)
            } else {
                getString(sentManyRes, total.toString())
            }
        }
        if (total == 1) {
            val target = targets.first()
            return getString(
                failedRes,
                target.device.name,
                networkSendFailed[networkTargetKey(target)] ?: getString(R.string.error_cast_generic),
            )
        }
        val detail = failed.joinToString("; ") { target ->
            "${target.device.name}: ${networkSendFailed[networkTargetKey(target)] ?: ""}"
        }
        return getString(R.string.network_sent_partial, confirmed.toString(), total.toString(), detail)
    }

    private fun updateNetworkSendStatusFromActives(actives: List<ActiveCast>) {
        val kind = networkSendKind ?: return
        val targets = networkSendTargets
        if (targets.isEmpty()) return
        val title = getString(
            if (kind == NetworkImageKind.TEST) R.string.network_test_title else R.string.network_warning_title,
        )
        for (target in targets) {
            val key = networkTargetKey(target)
            if (key in networkSendConfirmed || key in networkSendFailed) continue
            val active = actives.firstOrNull { cast ->
                cast.protocol == target.protocol &&
                    (cast.device.id == target.device.id || cast.device.name == target.device.name) &&
                    (cast.mediaTitle == null || cast.mediaTitle == title)
            } ?: continue
            when (active.status) {
                PlaybackStatus.PAUSED, PlaybackStatus.PLAYING -> networkSendConfirmed.add(key)
                PlaybackStatus.ERROR -> {
                    networkSendFailed[key] = active.error ?: getString(R.string.error_cast_generic)
                }
                else -> Unit
            }
        }
        val pending = targets.size - networkSendConfirmed.size - networkSendFailed.size
        if (pending <= 0 && networkSendDisconnect && !networkSendDetached) {
            networkSendDetached = true
            networkSendAirplayKept = !app.castManager.detach(targets)
            suppressCastStoppedStatus = true
            AppLog.i(
                "PageCast",
                "${kind.logLabel} send-and-disconnect confirmed=${networkSendConfirmed.size} " +
                    "failed=${networkSendFailed.size} airplayKept=$networkSendAirplayKept",
            )
            if (app.pageCast.running.value) {
                app.pageCast.stop(keepImageMs = DETACH_IMAGE_KEEP_MS)
            } else {
                val text = networkDisconnectedMessage(kind, targets)
                clearNetworkSend()
                setNetworkTestStatus(text)
            }
            return
        }
        val keptAllClear = networkSendKeepAll && kind == NetworkImageKind.WARNING &&
            pending <= 0 && networkSendConfirmed.isNotEmpty() && networkSendFailed.isEmpty()
        val text = if (keptAllClear) {
            val count = networkSendConfirmed.size
            getString(
                if (count == 1) R.string.network_warning_kept else R.string.network_warning_kept_many,
                count.toString(),
            )
        } else {
            networkResultMessage(kind, targets)
        }
        setNetworkTestStatus(text)
    }

    private fun stopKeptWarningBroadcast() {
        val kind = networkSendKind ?: return
        if (!networkSendKeepAll) return
        AppLog.i("PageCast", "${kind.logLabel} stop kept broadcast displays=${networkSendTargets.size}")
        val hadPageCast = app.pageCast.running.value
        if (hadPageCast) app.pageCast.stop()
        app.castManager.stop()
        if (!hadPageCast && networkSendKind != null) {
            clearNetworkSend()
            setNetworkTestStatus(getString(R.string.network_warning_kept_stopped))
        }
    }

    private fun networkDisconnectedMessage(kind: NetworkImageKind, targets: List<CastDestination>): String {
        val failed = targets.filter { networkTargetKey(it) in networkSendFailed }
        val confirmed = targets.filter { networkTargetKey(it) in networkSendConfirmed }
        if (confirmed.isEmpty()) return networkResultMessage(kind, targets)
        if (failed.isNotEmpty()) {
            val detail = failed.joinToString("; ") { target ->
                "${target.device.name}: ${networkSendFailed[networkTargetKey(target)] ?: getString(R.string.error_cast_generic)}"
            }
            return getString(
                R.string.network_sent_disconnected_partial,
                confirmed.size.toString(),
                targets.size.toString(),
                detail,
            )
        }
        if (networkSendAirplayKept) {
            return getString(R.string.network_sent_airplay_kept, confirmed.size.toString())
        }
        return if (confirmed.size == 1) {
            getString(R.string.network_sent_disconnected, confirmed.first().device.name)
        } else {
            getString(R.string.network_sent_disconnected_many, confirmed.size.toString())
        }
    }

    private fun stopCastOnDevice(device: CastDevice) {
        if (guardState.active || networkDeviceStoppingKey != null) return
        val key = auditDeviceKey(device)
        if (networkSendKind != null && networkSendTargets.any { networkTargetKey(it) == key }) {
            clearNetworkSend()
        }
        val destination = CastDestination(device.protocol, device)
        val ownCasting = CastDeviceActivity.isActive(
            CastDeviceActivity.activeCast(device, app.castManager.actives.value),
        )
        networkDeviceStoppingKey = key
        renderNetworkDevices(discoveryUi)
        setNetworkTestStatus(getString(R.string.network_device_stopping, device.name))
        AppLog.i(
            "Cast",
            "device stop requested ${device.name} (${device.protocol.name}) own=$ownCasting",
        )
        lifecycleScope.launch {
            val ok: Boolean
            val hadCast: Boolean
            var error: String? = null
            if (ownCasting) {
                app.castManager.stopDevices(listOf(destination))
                ok = true
                hadCast = true
            } else {
                val result = app.castManager.stopOrBlockAll(listOf(destination), null).firstOrNull()
                ok = result?.ok == true
                hadCast = result?.hadActiveCast == true
                error = result?.error
            }
            val snapshot = networkDeviceStates[key]
            if (ok && snapshot != null) {
                networkDeviceStates[key] = snapshot.copy(
                    ok = true,
                    state = "idle",
                    appName = null,
                    appId = null,
                    title = null,
                    contentType = null,
                    url = null,
                    note = null,
                    error = null,
                    playableUrl = null,
                )
            }
            networkDeviceStoppingKey = null
            if (wizardStep == WizardStep.NETWORK && binding.networkPanel.isVisible) {
                renderNetworkDevices(discoveryUi)
            }
            val text = when {
                !ok -> getString(
                    R.string.network_device_stop_failed,
                    device.name,
                    error?.takeIf { it.isNotBlank() } ?: getString(R.string.error_cast_generic),
                )
                !hadCast -> getString(R.string.network_device_no_cast, device.name)
                else -> getString(R.string.network_device_stopped, device.name)
            }
            setNetworkTestStatus(text)
            AppLog.i("Cast", "device stop result ${device.name} ok=$ok hadCast=$hadCast")
        }
    }

    private fun confirmBlockDevice(device: CastDevice) {
        if (guardState.active || networkDeviceStoppingKey != null) return
        AlertDialog.Builder(this)
            .setTitle(R.string.network_device_block_confirm_title)
            .setMessage(getString(R.string.network_device_block_confirm_body, device.name))
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.network_block_confirm_action) { _, _ ->
                runBlockDevice(device)
            }
            .show()
    }

    private fun runBlockDevice(device: CastDevice) {
        if (guardState.active) return
        val key = auditDeviceKey(device)
        val destination = CastDestination(device.protocol, device)
        if (networkSendKind != null && networkSendTargets.any { networkTargetKey(it) == key }) {
            val single = networkSendTargets.size == 1
            clearNetworkSend()
            if (single && app.pageCast.running.value) app.pageCast.stop()
        }
        val own = CastDeviceActivity.activeCast(device, app.castManager.actives.value)
        if (CastDeviceActivity.isActive(own)) {
            suppressCastStoppedStatus = true
            app.castManager.stopDevices(listOf(destination))
        }
        requestNotificationPermissionIfNeeded()
        AppLog.i("Cast", "guard service start requested mode=block displays=1 device=${device.name}")
        CastGuardService.start(this, CastGuardMode.BLOCK, listOf(destination))
        setNetworkTestStatus(getString(R.string.network_guard_starting, "1"))
        renderNetworkDevices(discoveryUi)
    }

    private fun confirmKillSwitch(blockAll: Boolean) {
        if (guardState.active) return
        val count = discoveryUi.devices.size
        if (count == 0) {
            setNetworkTestStatus(getString(R.string.network_no_devices))
            return
        }
        AlertDialog.Builder(this)
            .setTitle(
                if (blockAll) R.string.network_block_confirm_title
                else R.string.network_stop_confirm_title,
            )
            .setMessage(
                getString(
                    if (blockAll) R.string.network_block_confirm_body
                    else R.string.network_stop_confirm_body,
                    count.toString(),
                ),
            )
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(
                if (blockAll) R.string.network_block_confirm_action
                else R.string.network_stop_confirm_action,
            ) { _, _ -> runKillSwitch(blockAll) }
            .show()
    }

    private fun runKillSwitch(blockAll: Boolean) {
        if (guardState.active) return
        val devices = discoveryUi.devices
        if (devices.isEmpty()) {
            setNetworkTestStatus(getString(R.string.network_no_devices))
            return
        }
        val targets = devices.map { CastDestination(it.protocol, it) }
        clearNetworkSend()
        if (app.pageCast.running.value) app.pageCast.stop()
        suppressCastStoppedStatus = true
        if (app.castManager.actives.value.isNotEmpty()) app.castManager.stop()
        requestNotificationPermissionIfNeeded()
        val mode = if (blockAll) CastGuardMode.BLOCK else CastGuardMode.STOP
        AppLog.i("Cast", "guard service start requested mode=${mode.logLabel} displays=${targets.size}")
        CastGuardService.start(this, mode, targets)
        setNetworkTestStatus(getString(R.string.network_guard_starting, targets.size.toString()))
    }

    private fun clearNetworkSend() {
        networkSendKind = null
        networkSendTargets = emptyList()
        networkSendConfirmed.clear()
        networkSendFailed.clear()
        networkSendDisconnect = false
        networkSendKeepAll = false
        networkSendDetached = false
        networkSendAirplayKept = false
        if (::binding.isInitialized) updateNetworkActionButtons()
    }

    private fun onCastLocationPicked(protocol: CastProtocol, device: CastDevice) {
        when (val target = castTarget) {
            is CastTarget.Candidate ->
                castCandidateToDestinations(target.candidate, listOf(CastDestination(protocol, device)))
            CastTarget.ScreenShare -> startScreenShareToDevice(device)
            CastTarget.CameraShare -> Unit
            null -> Unit
        }
    }

    private fun protocolLabel(protocol: CastProtocol): String = when (protocol) {
        CastProtocol.GOOGLE_CAST -> getString(R.string.protocol_google_cast)
        CastProtocol.AIRPLAY -> getString(R.string.protocol_airplay)
        CastProtocol.DLNA -> getString(R.string.protocol_dlna)
    }

    // ---------------------------------------------------------------- ingress

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val type = intent.type.orEmpty().lowercase(Locale.US)
                val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                if (stream != null && isDocumentShare(stream, type)) {
                    openDocumentPreview(stream)
                    return
                }
                if ((type.startsWith("video/") || type.startsWith("audio/")) && stream != null) {
                    openSharedLocalFile(stream, intent.type)
                    return
                }
                val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.dataString
                val url = extractHttpUrl(text)
                if (url != null) {
                    binding.urlInput.setText(url)
                    openSharedUrl(url, mediaIntentForMime(type), type)
                } else if (!text.isNullOrBlank()) {
                    showSourceStep()
                    setStatus(getString(R.string.status_invalid_url))
                }
            }

            Intent.ACTION_VIEW -> {
                val uri = intent.data ?: return
                val scheme = uri.scheme?.lowercase(Locale.US)
                if (scheme == "content" || scheme == "file") {
                    val mime = intent.type.orEmpty().lowercase(Locale.US)
                    if (isDocumentShare(uri, mime)) {
                        openDocumentPreview(uri)
                    } else {
                        openSharedLocalFile(uri, intent.type)
                    }
                } else if (scheme == "http" || scheme == "https") {
                    val url = uri.toString()
                    binding.urlInput.setText(url)
                    val mime = intent.type.orEmpty().lowercase(Locale.US)
                    openSharedUrl(url, mediaIntentForMime(mime), mime)
                }
            }
        }
    }

    /** Shared MIME type narrows the intent when it is explicit; plain text shares keep ANY. */
    private fun mediaIntentForMime(mime: String): MediaIntent = when {
        MediaUrlMatcher.isHlsMime(mime) || MediaUrlMatcher.isDashMime(mime) ||
            mime.startsWith("video/") -> MediaIntent.VIDEO
        mime.startsWith("audio/") -> MediaIntent.AUDIO
        else -> MediaIntent.ANY
    }

    private fun openSharedUrl(url: String, intent: MediaIntent, mime: String) {
        mediaIntent = intent
        sniffer.setIntent(intent)
        val mimeHit = if (
            mime.startsWith("video/") || mime.startsWith("audio/") ||
            MediaUrlMatcher.isHlsMime(mime) || MediaUrlMatcher.isDashMime(mime)
        ) {
            DetectedMedia(MediaUrlMatcher.kindForMime(mime), mime)
        } else {
            null
        }
        val detected = MediaUrlMatcher.detect(url) ?: mimeHit
        if (detected != null) {
            if (!MediaUrlMatcher.matchesIntent(detected.kind, intent)) {
                candidates.clear()
                showSourceStep()
                setStatus(getString(intentMismatchRes(intent)))
                return
            }
            candidates.clear()
            val candidate = addDirectCandidate(url, detected)
            showCastStep(CastTarget.Candidate(candidate), back = null)
            return
        }
        lastPageUrl = url
        showWebStep(share = true, intent = intent)
        openUrl(url)
    }

    private fun intentMismatchRes(intent: MediaIntent): Int =
        if (intent == MediaIntent.AUDIO) R.string.status_intent_mismatch_audio
        else R.string.status_intent_mismatch_video

    private fun openSharedLocalFile(uri: Uri, mimeFromIntent: String?) {
        candidates.clear()
        val candidate = addLocalFile(uri, mimeFromIntent = mimeFromIntent)
        showCastStep(CastTarget.Candidate(candidate), back = null)
    }

    private fun isDocumentMime(mime: String?): Boolean {
        val value = mime.orEmpty().lowercase(Locale.US)
        return value == PDF_MIME || value == ODP_MIME
    }

    private fun looksLikeDocument(uri: Uri): Boolean {
        if (isDocumentMime(contentResolver.getType(uri))) return true
        val lower = displayName(uri).lowercase(Locale.US)
        return lower.endsWith(".pdf") || lower.endsWith(".odp")
    }

    private fun isDocumentShare(uri: Uri, mime: String?): Boolean {
        if (isDocumentMime(mime)) return true
        val value = mime.orEmpty().lowercase(Locale.US)
        val generic = value.isEmpty() || value == "*/*" ||
            value == "application/octet-stream" || value == "application/zip"
        return generic && looksLikeDocument(uri)
    }

    private fun handleUrlInput() {
        val raw = binding.urlInput.text?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) return
        val url = normalizeHttpUrl(raw)
        if (url == null) {
            setStatus(getString(R.string.status_invalid_url))
            return
        }
        binding.urlInput.setText(url)
        hideKeyboard()
        if (wizardStep == WizardStep.WEB && webMode == WebMode.PAGE) {
            openPagePreview(url)
        } else {
            openUrl(url)
        }
    }

    private fun normalizeHttpUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return trimmed
        }
        if (trimmed.contains("://")) return null
        return "https://$trimmed"
    }

    private fun openPagePreview(url: String) {
        lastPageUrl = url
        setStatus("")
        AppLog.i("Ingress", "page source ${AppLog.safeUrl(url)}")
        startPageCastOverlay(url)
    }

    private fun openUrl(url: String) {
        hideKeyboard()
        val direct = MediaUrlMatcher.detect(url)
        if (direct != null) {
            if (!MediaUrlMatcher.matchesIntent(direct.kind, mediaIntent)) {
                candidates.clear()
                renderCandidates()
                updateWebEmptyText()
                setStatus(getString(intentMismatchRes(mediaIntent)))
                AppLog.i(
                    "Ingress",
                    "stream rejected kind=${direct.kind} intent=${mediaIntent.logLabel}",
                )
                return
            }
            candidates.clear()
            val candidate = addDirectCandidate(url, direct)
            showCastStep(CastTarget.Candidate(candidate), WizardStep.WEB)
            return
        }
        lastPageUrl = url
        candidates.clear()
        renderCandidates()
        updateWebEmptyText()
        setStatus(getString(R.string.status_sniffing, hostOf(url)))
        AppLog.i(
            "Ingress",
            "sniff page ${AppLog.safeUrl(url)} desktop=$desktopMode intent=${mediaIntent.logLabel}",
        )
        sniffer.loadPage(url, desktopMode)
    }

    private fun extractHttpUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val match = Regex("https?://[^\\s\"'<>]+", RegexOption.IGNORE_CASE).find(text) ?: return null
        return match.value.trimEnd('.', ',', ';', ')', ']', '}')
    }

    private fun hostOf(url: String): String = hostOrNull(url) ?: url

    private fun hostOrNull(url: String): String? =
        runCatching { URI(url).host }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun setDesktopMode(desktop: Boolean, reload: Boolean = true) {
        desktopMode = desktop
        styleToggle(binding.uaMobileButton, !desktop)
        styleToggle(binding.uaDesktopButton, desktop)
        if (reload) sniffer.setDesktopUserAgent(desktop)
    }

    // ---------------------------------------------------------------- candidates

    private fun addCandidate(candidate: MediaCandidate) {
        if (!MediaUrlMatcher.matchesIntent(candidate.kind, mediaIntent)) return
        if (candidates.any { it.id == candidate.id }) return
        candidates.add(candidate)
        renderCandidates()
        if (!candidate.isLocal) {
            val pageStreams = candidates.count { !it.isLocal && it.pageUrl != null }
            setStatus(streamsFoundMessage(pageStreams))
        }
    }

    private fun streamsFoundMessage(count: Int): String = when (mediaIntent) {
        MediaIntent.VIDEO -> getString(R.string.status_video_found, count.toString())
        MediaIntent.AUDIO -> getString(R.string.status_audio_found, count.toString())
        MediaIntent.ANY -> getString(R.string.status_streams_found, count)
    }

    private fun addDirectCandidate(url: String, hit: DetectedMedia): MediaCandidate {
        val candidate = MediaCandidate(
            id = url,
            title = MediaUrlMatcher.titleFromUrl(url),
            url = url,
            mimeType = hit.mimeType,
            kind = hit.kind,
            pageUrl = null,
        )
        val existing = candidates.firstOrNull { it.id == candidate.id }
        if (existing == null) {
            candidates.add(candidate)
            renderCandidates()
        }
        setStatus(getString(R.string.status_stream_added))
        return existing ?: candidate
    }

    private fun addLocalFile(uri: Uri, mimeFromIntent: String? = null): MediaCandidate {
        runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val name = displayName(uri)
        val mime = mimeFromIntent?.takeIf { it.isNotBlank() }
            ?: contentResolver.getType(uri)
            ?: MediaUrlMatcher.mimeForName(name)
            ?: "video/mp4"
        val candidate = MediaCandidate(
            id = "local:$uri",
            title = name.ifBlank { getString(R.string.candidate_local_title) },
            localUri = uri.toString(),
            mimeType = mime,
            kind = MediaUrlMatcher.kindForMime(mime),
        )
        val existing = candidates.firstOrNull { it.id == candidate.id }
        if (existing == null) {
            candidates.add(candidate)
            renderCandidates()
        }
        setStatus(getString(R.string.status_local_added))
        return existing ?: candidate
    }

    private fun displayName(uri: Uri): String {
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) {
                        cursor.getString(index)?.let { if (it.isNotBlank()) return it }
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/').orEmpty()
    }

    private fun renderCandidates() {
        binding.candidatesContainer.removeAllViews()
        binding.emptyStreamsText.visibility = if (candidates.isEmpty()) View.VISIBLE else View.GONE
        binding.streamCountText.text = if (candidates.isEmpty()) "" else getString(R.string.stream_count, candidates.size)
        val inflater = layoutInflater
        for (candidate in candidates) {
            val row = ItemCandidateBinding.inflate(inflater, binding.candidatesContainer, false)
            row.candidateTitle.text = candidate.title
            row.candidateBadge.text = kindLabel(candidate.kind)
            row.candidateIcon.visibility = View.VISIBLE
            row.candidateIcon.setImageResource(this.candidateIcon(candidate.kind))
            row.candidateSubtitle.text = candidateSubtitle(candidate)
            row.root.setOnClickListener { selectCandidate(candidate) }
            binding.candidatesContainer.addView(row.root)
        }
    }

    private fun candidateSubtitle(candidate: MediaCandidate): String = when {
        candidate.isLocal -> getString(R.string.candidate_subtitle_local)
        candidate.proxied -> getString(R.string.candidate_subtitle_proxied, sourceLabel(candidate))
        else -> getString(R.string.candidate_subtitle_direct, sourceLabel(candidate))
    }

    private fun updateProxied(id: String, proxied: Boolean) {
        val index = candidates.indexOfFirst { it.id == id }
        if (index < 0) return
        if (candidates[index].proxied == proxied) return
        val updated = candidates[index].copy(proxied = proxied)
        candidates[index] = updated
        AppLog.i("Ingress", "candidate mode set: ${updated.title} proxied=$proxied")
        val target = castTarget
        if (target is CastTarget.Candidate && target.candidate.id == id) {
            castTarget = CastTarget.Candidate(updated)
        }
        renderCandidates()
        renderCastTarget()
    }

    private fun kindLabel(kind: MediaKind): String = when (kind) {
        MediaKind.HLS -> getString(R.string.kind_hls)
        MediaKind.DASH -> getString(R.string.kind_dash)
        MediaKind.VIDEO -> getString(R.string.kind_video)
        MediaKind.AUDIO -> getString(R.string.kind_audio)
    }

    private fun candidateIcon(kind: MediaKind): Int = when (kind) {
        MediaKind.HLS, MediaKind.DASH -> R.drawable.ic_stream
        MediaKind.VIDEO -> R.drawable.ic_video
        MediaKind.AUDIO -> R.drawable.ic_audio
    }

    private fun sourceLabel(candidate: MediaCandidate): String =
        if (candidate.pageUrl != null) getString(R.string.source_page) else getString(R.string.source_direct)

    private fun onSniffEvent(event: SniffEvent) {
        when (event) {
            is SniffEvent.Started -> setStatus(getString(R.string.status_sniffing, hostOf(event.url)))
            is SniffEvent.Finished -> {
                val pageStreams = candidates.count { !it.isLocal && it.pageUrl != null }
                setStatus(
                    when {
                        pageStreams > 0 -> streamsFoundMessage(pageStreams)
                        mediaIntent == MediaIntent.VIDEO -> getString(R.string.status_no_video_found)
                        mediaIntent == MediaIntent.AUDIO -> getString(R.string.status_no_audio_found)
                        else -> getString(R.string.status_page_loaded)
                    },
                )
            }

            is SniffEvent.Failed -> setStatus(getString(R.string.status_page_failed, event.reason))
        }
    }

    // ---------------------------------------------------------------- casting

    private fun castCandidateToDestinations(
        candidate: MediaCandidate,
        destinations: List<CastDestination>,
    ) {
        requestNotificationPermissionIfNeeded()
        AppLog.i(
            "Ingress",
            "cast candidate to displays=${destinations.size} " +
                destinations.joinToString(",") { "${it.protocol.label}:${it.device.name}" },
        )
        lifecycleScope.launch {
            val media = resolveForCast(candidate)
            if (media == null) return@launch
            app.castManager.castMany(destinations, media)
        }
    }

    private suspend fun resolveForCast(candidate: MediaCandidate): CastMedia? {
        if (candidate.isLocal) {
            val session = app.localHttpProxy.ensureStarted()
            if (session == null) {
                setStatus(getString(R.string.status_no_wifi_proxy))
                return null
            }
            return CastMedia(
                url = session.localUrl(candidate.localUri.orEmpty()),
                mimeType = candidate.mimeType,
                title = candidate.title,
                isHls = false,
                isDash = false,
                artworkUrl = if (wantsArtwork(candidate.kind)) session.artworkUrl else null,
            )
        }
        val rawUrl = candidate.url ?: return null
        val wantsArt = wantsArtwork(candidate.kind)
        if (candidate.proxied) {
            val session = app.localHttpProxy.ensureStarted()
            if (session == null) {
                setStatus(getString(R.string.status_no_wifi_proxy))
                return null
            }
            app.localHttpProxy.setProfile(freshHeaders(candidate), hostOrNull(rawUrl))
            setStatus(getString(R.string.status_proxy_profile, session.lanIp))
            val artId = if (wantsArt) sourceArtworkId(candidate) else null
            return CastMedia(
                url = session.proxyUrl(rawUrl, artId),
                mimeType = candidate.mimeType,
                title = candidate.title,
                isHls = candidate.isHls,
                isDash = candidate.isDash,
                artworkUrl = artworkUrlFor(session, artId, wantsArt),
                artworkId = artId,
            )
        }
        // Direct audio/HLS still gets artwork: start the proxy only to host the artwork.
        val session = if (wantsArt) app.localHttpProxy.ensureStarted() else null
        val artId = if (wantsArt) sourceArtworkId(candidate) else null
        return CastMedia(
            url = rawUrl,
            mimeType = candidate.mimeType,
            title = candidate.title,
            isHls = candidate.isHls,
            isDash = candidate.isDash,
            artworkUrl = if (session != null) artworkUrlFor(session, artId, wantsArt) else null,
            artworkId = artId,
        )
    }

    /** Web audio gets its site favicon/social logo when found; local audio keeps headphones. */
    private suspend fun sourceArtworkId(candidate: MediaCandidate): String? {
        val png = SourceArtwork.png(this, candidate) ?: return null
        return app.localHttpProxy.putArtwork(png)
    }

    private fun artworkUrlFor(
        session: dev.casttoall.app.proxy.LocalHttpProxy.Session,
        artId: String?,
        wantsArt: Boolean,
    ): String? = when {
        artId != null -> session.artUrl(artId)
        wantsArt -> session.artworkUrl
        else -> null
    }

    /** Audio cards and HLS streams carry artwork (HLS can be audio-only). */
    private fun wantsArtwork(kind: MediaKind): Boolean = kind == MediaKind.AUDIO || kind == MediaKind.HLS

    private fun openExternal(candidate: MediaCandidate) {
        lifecycleScope.launch {
            val url: String
            val mime = candidate.mimeType
            if (candidate.isLocal) {
                url = candidate.localUri.orEmpty()
            } else {
                val raw = candidate.url ?: return@launch
                url = if (candidate.proxied) {
                    val session = app.localHttpProxy.ensureStarted()
                    if (session != null) {
                        app.localHttpProxy.setProfile(freshHeaders(candidate), hostOrNull(raw))
                        session.proxyUrl(raw)
                    } else {
                        raw
                    }
                } else {
                    raw
                }
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(url.toUri(), mime)
                if (candidate.isLocal) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(Intent.EXTRA_TITLE, candidate.title)
            }
            try {
                val chooser = Intent.createChooser(intent, getString(R.string.action_open)).apply {
                    // Our own VIEW filter also matches media URLs; never offer Cast to All as an external player.
                    putExtra(
                        Intent.EXTRA_EXCLUDE_COMPONENTS,
                        arrayOf(ComponentName(this@MainActivity, MainActivity::class.java)),
                    )
                }
                startActivity(chooser)
            } catch (_: Exception) {
                setStatus(getString(R.string.status_no_apps))
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < 33 || askedNotificationPermission) return
        askedNotificationPermission = true
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    // ---------------------------------------------------------------- now playing

    private fun renderActives(actives: List<ActiveCast>) {
        if (actives.isEmpty()) {
            binding.nowPlayingPanel.visibility = View.GONE
            return
        }
        binding.nowPlayingPanel.visibility = View.VISIBLE
        if (actives.size == 1) {
            val active = actives.first()
            binding.nowPlayingTitle.text = active.mediaTitle ?: active.device.name
            binding.nowPlayingStatus.text = when (active.status) {
                PlaybackStatus.CONNECTING -> getString(R.string.now_playing_connecting, active.device.name)
                PlaybackStatus.LOADING -> getString(R.string.now_playing_loading, active.device.name)
                PlaybackStatus.PLAYING -> getString(R.string.now_playing_playing, active.device.name, active.protocol.label)
                PlaybackStatus.PAUSED -> getString(R.string.now_playing_paused, active.device.name, active.protocol.label)
                PlaybackStatus.IDLE -> getString(R.string.now_playing_idle, active.device.name, active.protocol.label)
                PlaybackStatus.ERROR -> getString(
                    R.string.now_playing_error,
                    active.device.name,
                    active.error ?: getString(R.string.error_cast_generic),
                )
            }
        } else {
            val count = actives.size.toString()
            binding.nowPlayingTitle.text = actives.firstNotNullOfOrNull { it.mediaTitle }
                ?: getString(R.string.now_playing_multi_title, count)
            val errorCount = actives.count { it.status == PlaybackStatus.ERROR }
            val statuses = actives.map { it.status }
            binding.nowPlayingStatus.text = when {
                errorCount > 0 -> getString(R.string.now_playing_multi_error, errorCount.toString(), count)
                statuses.all { it == PlaybackStatus.CONNECTING } ->
                    getString(R.string.now_playing_multi_connecting, count)
                statuses.any { it == PlaybackStatus.CONNECTING || it == PlaybackStatus.LOADING } ->
                    getString(R.string.now_playing_multi_loading, count)
                statuses.all { it == PlaybackStatus.PAUSED } ->
                    getString(R.string.now_playing_multi_paused, count)
                statuses.any { it == PlaybackStatus.PLAYING } ->
                    getString(R.string.now_playing_multi_playing, count)
                else -> getString(R.string.now_playing_multi_idle, count)
            }
        }
        val showPause = actives.any {
            it.status == PlaybackStatus.PLAYING ||
                it.status == PlaybackStatus.LOADING ||
                it.status == PlaybackStatus.CONNECTING
        }
        binding.playPauseButton.setImageResource(if (showPause) R.drawable.ic_pause else R.drawable.ic_play)
        binding.playPauseButton.contentDescription = getString(if (showPause) R.string.action_pause else R.string.action_play)

        val timed = actives.firstOrNull { (it.durationMs ?: 0L) > 0L && (it.positionMs ?: 0L) >= 0L }
            ?: actives.firstOrNull { (it.durationMs ?: 0L) > 0L }
        val duration = timed?.durationMs?.takeIf { it > 0 }
        val position = timed?.positionMs?.takeIf { it >= 0 } ?: 0L
        if (duration != null) {
            binding.seekRow.visibility = View.VISIBLE
            val barMax = duration.coerceAtMost(Int.MAX_VALUE.toLong()).toInt().coerceAtLeast(1)
            binding.seekBar.max = barMax
            if (!isUserSeeking) {
                binding.seekBar.progress = position.coerceIn(0L, duration).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                binding.positionText.text = formatTime(position)
                binding.durationText.text = formatTime(duration)
            }
        } else {
            binding.seekRow.visibility = View.GONE
        }
    }

    private fun handleSecretPrompt(active: ActiveCast?) {
        val prompt = active?.prompt
        if (prompt == null) {
            secretDialog?.dismiss()
            secretDialog = null
            secretDialogKey = null
            return
        }
        val key = "${active.device.id}:${prompt.kind}:${prompt.rejected}"
        if (key == secretDialogKey) return
        secretDialog?.dismiss()
        secretDialogKey = key

        val input = EditText(this).apply {
            hint = getString(R.string.prompt_hint)
            inputType = if (prompt.kind == SecretKind.PIN) {
                InputType.TYPE_CLASS_NUMBER
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            setSingleLine()
            setTextColor(ContextCompat.getColor(context, R.color.white))
            setHintTextColor(ContextCompat.getColor(context, R.color.text_hint))
        }
        val container = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
        }
        val title = if (prompt.kind == SecretKind.PIN) {
            getString(R.string.prompt_pin_title)
        } else {
            getString(R.string.prompt_password_title)
        }
        val message = if (prompt.kind == SecretKind.PIN) {
            getString(R.string.prompt_pin_message, prompt.deviceName)
        } else {
            getString(R.string.prompt_password_message, prompt.deviceName)
        }
        if (prompt.rejected > 0) {
            setStatus(getString(R.string.prompt_rejected))
        }
        val dialog = AlertDialog.Builder(this, R.style.Theme_CastToAll_Dialog)
            .setTitle(title)
            .setMessage(message)
            .setView(container)
            .setPositiveButton(R.string.action_ok) { _, _ ->
                app.castManager.submitSecret(input.text?.toString()?.trim().orEmpty())
            }
            .setNegativeButton(R.string.action_cancel) { _, _ -> app.castManager.stop() }
            .setOnCancelListener { app.castManager.stop() }
            .create()
        secretDialog = dialog
        dialog.show()
    }

    // ---------------------------------------------------------------- sign-in (session carryover)

    private fun startSignIn() {
        val url = signInTargetUrl()
        if (url == null) {
            setStatus(getString(R.string.status_need_page))
            return
        }
        showSignIn(url)
    }

    private fun signInTargetUrl(): String? {
        if (wizardStep == WizardStep.WEB && webMode == WebMode.PAGE) {
            return normalizeHttpUrl(binding.urlInput.text?.toString().orEmpty())
        }
        lastPageUrl?.takeIf { it.startsWith("http", ignoreCase = true) }?.let { return it }
        sniffer.currentPageUrl?.takeIf { it.startsWith("http", ignoreCase = true) }?.let { return it }
        return normalizeHttpUrl(binding.urlInput.text?.toString().orEmpty())
    }

    /**
     * Visible WebView overlay for logging in to the current page. It shares the CookieManager jar
     * with the hidden sniffer WebView, so after Done the re-sniffed stream requests carry the
     * session cookies and the proxy receives them as captured headers.
     */
    @SuppressLint("SetJavaScriptEnabled")
    private fun showSignIn(targetUrl: String) {
        val dialogBinding = DialogSignInBinding.inflate(layoutInflater)
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(dialogBinding.root)
        dialog.window?.apply {
            setBackgroundDrawable(Color.BLACK.toDrawable())
            statusBarColor = Color.BLACK
            navigationBarColor = Color.BLACK
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        dialogBinding.signInHost.text = hostOf(targetUrl)
        val webView = dialogBinding.loginWebView
        webView.setBackgroundColor(Color.BLACK)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }
        webView.webViewClient = WebViewClient()
        dialogBinding.signInDoneButton.setOnClickListener {
            dialog.dismiss()
            AppLog.i("Ingress", "sign-in done; reload page ${AppLog.safeUrl(targetUrl)}")
            if (wizardStep == WizardStep.WEB && webMode == WebMode.PAGE) {
                binding.urlInput.setText(targetUrl)
                openPagePreview(targetUrl)
            } else {
                openUrl(targetUrl)
            }
        }
        dialogBinding.signInCancelButton.setOnClickListener { dialog.dismiss() }
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP && webView.canGoBack()) {
                webView.goBack()
                true
            } else {
                false
            }
        }
        dialog.setOnDismissListener {
            AppLog.i("Ingress", "sign-in closed")
            runCatching { webView.stopLoading() }
            (webView.parent as? ViewGroup)?.removeView(webView)
            runCatching { webView.destroy() }
        }
        AppLog.i("Ingress", "sign-in open ${AppLog.safeUrl(targetUrl)}")
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        webView.loadUrl(targetUrl)
    }

    /** Fresh CookieManager cookie for the stream URL, on top of the headers captured while sniffing. */
    private fun freshHeaders(candidate: MediaCandidate): Map<String, String> {
        val url = candidate.url ?: return candidate.headers
        val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        if (cookie.isNullOrBlank()) return candidate.headers
        return candidate.headers + ("Cookie" to cookie)
    }

    // ---------------------------------------------------------------- slides (PDF/ODP) preview

    private fun openDocumentPreview(uri: Uri) {
        runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val name = displayName(uri)
        val mime = contentResolver.getType(uri).orEmpty().lowercase(Locale.US)
        val lowerName = name.lowercase(Locale.US)
        AppLog.i("PageCast", "document chosen name=${name.take(80)}")
        when {
            mime == PDF_MIME || lowerName.endsWith(".pdf") -> openPdfPreview(uri, name)
            mime == ODP_MIME || lowerName.endsWith(".odp") -> openOdpPreview(uri, name)
            else -> setStatus(getString(R.string.status_unsupported_document))
        }
    }

    private fun prepareSlideOverlay() {
        binding.pageCastTitle.text = docTitle
        binding.pageWebView.stopLoading()
        updatePageCastUi(casting = false)
        binding.pageCastOverlay.visibility = View.VISIBLE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        pageCastBackCallback.isEnabled = true
        setPageCastSystemBarsHidden(true)
    }

    private fun openPdfPreview(uri: Uri, name: String) {
        val pfd = runCatching { contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
        if (pfd == null) {
            AppLog.w("PageCast", "pdf open failed: no descriptor")
            setStatus(getString(R.string.status_could_not_open_file))
            return
        }
        val renderer = runCatching { PdfRenderer(pfd) }.getOrNull()
        if (renderer == null) {
            runCatching { pfd.close() }
            AppLog.w("PageCast", "pdf open failed: unreadable")
            setStatus(getString(R.string.status_could_not_open_file))
            return
        }
        val count = runCatching { renderer.pageCount }.getOrDefault(0)
        if (count <= 0) {
            runCatching { renderer.close() }
            runCatching { pfd.close() }
            AppLog.w("PageCast", "pdf open failed: no pages")
            setStatus(getString(R.string.status_could_not_open_file))
            return
        }
        closePdfRenderer()
        docLoadToken++
        odpBytes = null
        odpViewerReady = false
        pdfRenderer = renderer
        pdfPfd = pfd
        pdfPageCount = count
        pdfPageIndex = -1
        docTitle = name.trim().ifEmpty { getString(R.string.slides_label) }
        slideSource = SlideSource.PDF
        binding.pageWebView.visibility = View.GONE
        binding.pdfPageView.visibility = View.VISIBLE
        prepareSlideOverlay()
        AppLog.i("PageCast", "pdf preview open name=${docTitle.orEmpty().take(80)} pages=$count")
        showPdfPage(0)
    }

    private fun showPdfPage(index: Int) {
        val renderer = pdfRenderer ?: return
        if (pdfPageCount <= 0) return
        val target = ((index % pdfPageCount) + pdfPageCount) % pdfPageCount
        if (target == pdfPageIndex) return
        val page = runCatching { renderer.openPage(target) }.getOrNull()
        if (page == null) {
            AppLog.w("PageCast", "pdf page open failed index=$target")
            return
        }
        try {
            val width: Int
            val height: Int
            if (page.width >= page.height) {
                width = PDF_RENDER_MAX_DIM
                height = (PDF_RENDER_MAX_DIM.toLong() * page.height / page.width).toInt().coerceAtLeast(1)
            } else {
                height = PDF_RENDER_MAX_DIM
                width = (PDF_RENDER_MAX_DIM.toLong() * page.width / page.height).toInt().coerceAtLeast(1)
            }
            val bitmap = createBitmap(width, height)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            val old = pdfBitmap
            pdfBitmap = bitmap
            binding.pdfPageView.setImageBitmap(bitmap)
            old?.recycle()
            pdfPageIndex = target
            AppLog.i("PageCast", "pdf page ${target + 1}/$pdfPageCount")
        } catch (e: Exception) {
            AppLog.w("PageCast", "pdf render failed: ${e.message}")
        } finally {
            runCatching { page.close() }
        }
    }

    private fun closePdfRenderer() {
        runCatching { pdfRenderer?.close() }
        pdfRenderer = null
        runCatching { pdfPfd?.close() }
        pdfPfd = null
        pdfPageCount = 0
        pdfPageIndex = -1
        binding.pdfPageView.setImageDrawable(null)
        val bitmap = pdfBitmap
        pdfBitmap = null
        bitmap?.recycle()
    }

    private fun openOdpPreview(uri: Uri, name: String) {
        closePdfRenderer()
        docLoadToken++
        val token = docLoadToken
        odpBytes = null
        odpViewerReady = false
        docTitle = name.trim().ifEmpty { getString(R.string.slides_label) }
        slideSource = SlideSource.ODP
        binding.pdfPageView.visibility = View.GONE
        binding.pageWebView.visibility = View.VISIBLE
        configurePageWebView()
        binding.pageCastTitle.text = docTitle
        prepareSlideOverlay()
        AppLog.i("PageCast", "odp preview open name=${docTitle.orEmpty().take(80)}")
        binding.pageWebView.loadUrl(ODP_VIEWER_URL)
        lifecycleScope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }.getOrNull()
            }
            if (token != docLoadToken || slideSource != SlideSource.ODP) return@launch
            if (bytes == null || bytes.isEmpty()) {
                AppLog.w("PageCast", "odp read failed")
                setStatus(getString(R.string.status_could_not_open_file))
                teardownPageCastPreview()
                return@launch
            }
            AppLog.i("PageCast", "odp read bytes=${bytes.size}")
            odpBytes = bytes
            uploadOdpToViewerIfReady()
        }
    }

    private fun uploadOdpToViewerIfReady() {
        val bytes = odpBytes ?: return
        if (!odpViewerReady || slideSource != SlideSource.ODP) return
        odpBytes = null
        val token = docLoadToken
        lifecycleScope.launch {
            var offset = 0
            while (offset < bytes.size) {
                if (token != docLoadToken || slideSource != SlideSource.ODP) return@launch
                val end = minOf(offset + ODP_CHUNK_BYTES, bytes.size)
                val chunk = bytes.copyOfRange(offset, end)
                val b64 = withContext(Dispatchers.Default) {
                    Base64.encodeToString(chunk, Base64.NO_WRAP)
                }
                if (token != docLoadToken || slideSource != SlideSource.ODP) return@launch
                binding.pageWebView.evaluateJavascript(
                    "window.__odpAppendChunk && window.__odpAppendChunk('$b64');",
                    null,
                )
                offset = end
            }
            if (token == docLoadToken && slideSource == SlideSource.ODP) {
                binding.pageWebView.evaluateJavascript(
                    "window.__odpRenderChunks && window.__odpRenderChunks();",
                    null,
                )
            }
        }
    }

    // ---------------------------------------------------------------- page as video

    private fun startPageCastOverlay(urlOverride: String? = null) {
        val url = urlOverride ?: signInTargetUrl()
        if (url == null) {
            setStatus(getString(R.string.status_need_page_cast))
            return
        }
        closePdfRenderer()
        docLoadToken++
        slideSource = SlideSource.WEB
        docTitle = null
        odpBytes = null
        odpViewerReady = false
        binding.pdfPageView.visibility = View.GONE
        binding.pageWebView.visibility = View.VISIBLE
        binding.pageCastTitle.text = getString(R.string.page_cast_title_host, hostOf(url))
        configurePageWebView()
        prepareSlideOverlay()
        AppLog.i("PageCast", "page preview open ${AppLog.safeUrl(url)}")
        binding.pageWebView.loadUrl(url)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configurePageWebView() {
        val webView = binding.pageWebView
        webView.setBackgroundColor(Color.BLACK)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (slideSource == SlideSource.ODP && url?.endsWith("odp_viewer.html") == true) {
                    odpViewerReady = true
                    uploadOdpToViewerIfReady()
                }
            }
        }
    }

    private fun startPageCastFlow() {
        if (app.pageCast.running.value) {
            if (networkSendKind != null) {
                // Stop the network image first. Keep networkSendKind set during stop() so the
                // onEnded callback does not tear down the page preview that is now open.
                app.pageCast.stop()
                clearNetworkSend()
                setNetworkTestStatus("")
            } else {
                return
            }
        }
        val source = slideSource
        val mediaTitle = if (source == SlideSource.PDF || source == SlideSource.ODP) {
            docTitle ?: getString(R.string.slides_label)
        } else {
            val url = signInTargetUrl()
            if (url == null) {
                setStatus(getString(R.string.status_need_page_cast))
                return
            }
            getString(R.string.page_cast_media_title, hostOf(url))
        }
        val sheet = DevicePickerSheet(
            activity = this,
            castManager = app.castManager,
            mediaTitle = mediaTitle,
            scope = lifecycleScope,
            onPick = pick@{ destinations ->
                if (destinations.any { it.protocol != CastProtocol.GOOGLE_CAST }) {
                    val picked = destinations.joinToString { "${it.protocol.label} ${it.device.name}" }
                    AppLog.i("PageCast", "page cast needs Chromecast; picked $picked")
                    setStatus(getString(R.string.status_page_cast_needs_chromecast))
                    return@pick
                }
                requestNotificationPermissionIfNeeded()
                app.pageCast.requestStart(destinations, mediaTitle)
                updatePageCastUi(casting = true)
                startSlideCapture()
            },
        )
        sheet.show()
    }

    private fun handlePageCastEnded(message: String?) {
        val kind = networkSendKind
        if (kind != null) {
            val targets = networkSendTargets
            val detached = networkSendDetached
            val text: String
            if (message != null) {
                for (target in targets) {
                    val key = networkTargetKey(target)
                    if (key !in networkSendConfirmed && key !in networkSendFailed) {
                        networkSendFailed[key] = message
                    }
                }
                text = networkResultMessage(kind, targets)
            } else if (detached) {
                text = networkDisconnectedMessage(kind, targets)
            } else if (networkSendKeepAll && kind == NetworkImageKind.WARNING) {
                text = getString(R.string.network_warning_kept_stopped)
            } else {
                text = getString(
                    when (kind) {
                        NetworkImageKind.TEST -> R.string.network_test_stopped
                        NetworkImageKind.WARNING -> R.string.network_warning_stopped
                    },
                )
            }
            clearNetworkSend()
            setNetworkTestStatus(text)
            return
        }
        if (binding.pageCastOverlay.visibility != View.VISIBLE) return
        teardownPageCastPreview()
        setStatus(message ?: getString(R.string.status_page_cast_stopped))
    }

    private fun closePageCastOverlay(stopIfCasting: Boolean) {
        if (app.pageCast.running.value) {
            app.pageCast.stop()
            if (stopIfCasting) {
                app.castManager.stop()
                return
            }
        }
        if (binding.pageCastOverlay.visibility != View.VISIBLE) return
        teardownPageCastPreview()
    }

    private fun teardownPageCastPreview() {
        binding.root.removeCallbacks(rehideBarsRunnable)
        stopSlideCapture()
        docLoadToken++
        val wasOdp = slideSource == SlideSource.ODP
        slideSource = SlideSource.NONE
        docTitle = null
        odpBytes = null
        odpViewerReady = false
        closePdfRenderer()
        binding.pdfPageView.visibility = View.GONE
        binding.pageWebView.visibility = View.VISIBLE
        pageCastBackCallback.isEnabled = false
        binding.pageCastOverlay.visibility = View.GONE
        if (wasOdp) {
            binding.pageWebView.loadUrl("about:blank")
        } else {
            binding.pageWebView.stopLoading()
        }
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setPageCastSystemBarsHidden(false)
        // Some devices (e.g. Samsung) persist the activity-forced landscape as the system
        // user rotation, so plain UNSPECIFIED leaves the main screen rotated. Return to the
        // portrait main screen explicitly.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        AppLog.i("PageCast", "page preview closed")
    }

    private fun updatePageCastUi(casting: Boolean) {
        // While casting only the page is on screen: hide the preview bar and keep the system
        // bars hidden (a dialog or swipe can bring them back). Back or the Cast notification
        // stop the cast.
        binding.pageCastBar.visibility = if (casting) View.GONE else View.VISIBLE
        binding.pageCastCastButton.visibility = if (casting) View.GONE else View.VISIBLE
        binding.pageCastCancelButton.text = getString(if (casting) R.string.action_stop else R.string.action_cancel)
        binding.root.removeCallbacks(rehideBarsRunnable)
        if (casting) {
            setPageCastSystemBarsHidden(true)
            binding.root.postDelayed(rehideBarsRunnable, IMMERSIVE_REHIDE_MS)
        }
    }

    // ---------------------------------------------------------------- page slides (PNG)

    private val snapshotRunnable = object : Runnable {
        override fun run() {
            if (!slidesCasting || !app.pageCast.running.value ||
                binding.pageCastOverlay.visibility != View.VISIBLE
            ) {
                return
            }
            captureSlide()
            snapshotHandler.postDelayed(this, SLIDES_POLL_MS)
        }
    }

    private fun startSlideCapture() {
        snapshotToken++
        slidesCasting = true
        imageEncoding = false
        pendingSlide = null
        snapshotInFlight = false
        snapshotGate.reset()
        snapshotHandler.removeCallbacks(snapshotRunnable)
        snapshotHandler.postDelayed(snapshotRunnable, SLIDES_FIRST_DELAY_MS)
    }

    /** Stops polling but keeps the session state (activity paused: the TV keeps the last slide). */
    private fun pauseSlideCapture() {
        snapshotHandler.removeCallbacks(snapshotRunnable)
    }

    private fun stopSlideCapture() {
        snapshotToken++
        slidesCasting = false
        imageEncoding = false
        pendingSlide = null
        snapshotInFlight = false
        snapshotHandler.removeCallbacks(snapshotRunnable)
        snapshotGate.reset()
        snapshotBitmap = null
        snapshotPixels = null
        snapshotPixelsSize = 0
    }

    private fun captureSlide() {
        if (snapshotInFlight) return
        val decor = window.decorView
        val width = decor.width
        val height = decor.height
        if (width <= 0 || height <= 0) return
        var bitmap = snapshotBitmap
        if (bitmap == null || bitmap.width != width || bitmap.height != height) {
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            snapshotBitmap = bitmap
        }
        val target = bitmap
        val token = snapshotToken
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            // PixelCopy from a Window is API 26+; older devices draw the view tree into the bitmap.
            window.decorView.draw(Canvas(target))
            onSnapshotCaptured(target)
            return
        }
        snapshotInFlight = true
        PixelCopy.request(
            window,
            target,
            { result ->
                if (token != snapshotToken) return@request
                snapshotInFlight = false
                if (result != PixelCopy.SUCCESS) {
                    AppLog.w("PageCast", "slide snapshot failed code=$result")
                    return@request
                }
                onSnapshotCaptured(target)
            },
            snapshotHandler,
        )
    }

    private fun onSnapshotCaptured(bitmap: Bitmap) {
        val width = bitmap.width
        val height = bitmap.height
        val count = width * height
        var pixels = snapshotPixels
        if (pixels == null || snapshotPixelsSize != count) {
            pixels = IntArray(count)
            snapshotPixels = pixels
            snapshotPixelsSize = count
        }
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        if (!snapshotGate.onFrame(pixels, width, height)) return
        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false)
        if (copy == null) {
            AppLog.w("PageCast", "slide copy failed")
            snapshotGate.forgetSent()
            return
        }
        if (imageEncoding) {
            pendingSlide = copy
        } else {
            imageEncoding = true
            encodeSlide(copy, snapshotToken)
        }
    }

    private fun encodeSlide(bitmap: Bitmap, token: Int) {
        app.appScope.launch(Dispatchers.Default) {
            val out = ByteArrayOutputStream()
            val ok = runCatching { bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }.getOrDefault(false)
            val png = if (ok) out.toByteArray() else null
            withContext(Dispatchers.Main) {
                if (token != snapshotToken) return@withContext
                imageEncoding = false
                if (png != null && slidesCasting && app.pageCast.running.value) {
                    if (app.pageCast.publishImage(png)) {
                        AppLog.d("PageCast", "slide png bytes=${png.size}")
                    } else {
                        snapshotGate.forgetSent()
                    }
                } else if (png == null) {
                    AppLog.w("PageCast", "slide encode failed")
                    snapshotGate.forgetSent()
                }
                val next = pendingSlide
                pendingSlide = null
                if (next != null && slidesCasting && app.pageCast.running.value) {
                    imageEncoding = true
                    encodeSlide(next, token)
                }
            }
        }
    }

    // ---------------------------------------------------------------- live screen share

    private fun startScreenShareToDevice(device: CastDevice) {
        if (app.screenShare.running.value) {
            setStatus(getString(R.string.status_screen_share_running))
            return
        }
        if (app.cameraShare.running.value) {
            setStatus(getString(R.string.status_camera_share_running))
            return
        }
        val mediaTitle = getString(R.string.screen_share_label)
        pendingScreenDevice = device
        pendingScreenTitle = mediaTitle
        requestNotificationPermissionIfNeeded()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            launchScreenCaptureConsent()
        } else {
            runCatching { audioPermission.launch(Manifest.permission.RECORD_AUDIO) }
                .onFailure {
                    clearPendingScreen()
                    setStatus(getString(R.string.status_screen_share_audio_denied))
                }
        }
    }

    private fun handleAudioPermission(granted: Boolean) {
        if (pendingScreenDevice == null) return
        if (granted) {
            launchScreenCaptureConsent()
        } else {
            AppLog.i("ScreenShare", "audio permission denied")
            clearPendingScreen()
            setStatus(getString(R.string.status_screen_share_audio_denied))
        }
    }

    private fun launchScreenCaptureConsent() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        if (manager == null) {
            clearPendingScreen()
            setStatus(getString(R.string.status_screen_share_failed))
            return
        }
        try {
            screenCaptureLauncher.launch(manager.createScreenCaptureIntent())
        } catch (e: Exception) {
            AppLog.w("ScreenShare", "screen capture intent failed: ${e.javaClass.simpleName}: ${e.message}")
            clearPendingScreen()
            setStatus(getString(R.string.status_screen_share_failed))
        }
    }

    private fun handleScreenShareConsent(resultCode: Int, data: Intent?) {
        val device = pendingScreenDevice
        val title = pendingScreenTitle
        clearPendingScreen()
        if (resultCode != Activity.RESULT_OK || data == null || device == null || title == null) {
            AppLog.i("ScreenShare", "screen capture consent not granted (result=$resultCode)")
            setStatus(getString(R.string.status_page_cast_denied))
            return
        }
        val metrics = resources.displayMetrics
        app.screenShare.requestStart(
            resultCode = resultCode,
            data = data,
            protocol = device.protocol,
            device = device,
            title = title,
            width = metrics.widthPixels,
            height = metrics.heightPixels,
            dpi = metrics.densityDpi,
        )
        setStatus(getString(R.string.status_screen_share_started, device.name))
    }

    private fun clearPendingScreen() {
        pendingScreenDevice = null
        pendingScreenTitle = null
    }

    private fun handleScreenShareEnded(message: String?) {
        setStatus(message ?: getString(R.string.status_screen_share_stopped))
    }

    // ---------------------------------------------------------------- live camera share

    private fun startCameraShareToDestinations(destinations: List<CastDestination>) {
        if (destinations.isEmpty()) return
        if (app.cameraShare.running.value) {
            setStatus(getString(R.string.status_camera_share_running))
            return
        }
        if (app.screenShare.running.value) {
            setStatus(getString(R.string.status_screen_share_running))
            return
        }
        pendingCameraDestinations = destinations
        pendingCameraTitle = getString(R.string.camera_share_title)
        val missing = ArrayList<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            missing.add(Manifest.permission.CAMERA)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            missing.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 && !askedNotificationPermission &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            askedNotificationPermission = true
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isEmpty()) {
            launchCameraShare()
        } else {
            runCatching { cameraPermissions.launch(missing.toTypedArray()) }
                .onFailure {
                    clearPendingCamera()
                    setStatus(getString(R.string.status_camera_share_permissions_denied))
                }
        }
    }

    private fun handleCameraPermissions() {
        if (pendingCameraDestinations.isEmpty()) return
        val cameraOk = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        val audioOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        AppLog.i("CameraShare", "camera permissions camera=$cameraOk audio=$audioOk")
        if (cameraOk && audioOk) {
            launchCameraShare()
        } else {
            clearPendingCamera()
            setStatus(getString(R.string.status_camera_share_permissions_denied))
        }
    }

    private fun launchCameraShare() {
        val destinations = pendingCameraDestinations
        val title = pendingCameraTitle
        clearPendingCamera()
        if (destinations.isEmpty() || title == null) return
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            setStatus(getString(R.string.status_camera_share_unavailable))
            return
        }
        if (!app.cameraShare.requestStart(destinations, title)) {
            setStatus(getString(R.string.status_camera_share_running))
            return
        }
        val label = if (destinations.size == 1) {
            destinations.first().device.name
        } else {
            getString(R.string.camera_share_target_count, destinations.size.toString())
        }
        setStatus(getString(R.string.status_camera_share_started, label))
    }

    private fun clearPendingCamera() {
        pendingCameraDestinations = emptyList()
        pendingCameraTitle = null
    }

    private fun handleCameraShareEnded(message: String?) {
        setStatus(message ?: getString(R.string.status_camera_share_stopped))
    }

    private fun setPageCastSystemBarsHidden(hidden: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (hidden) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    // ---------------------------------------------------------------- display audit

    private fun auditDeviceKey(device: CastDevice): String =
        "${device.protocol.name}:${device.id.ifBlank { device.name }}"

    private fun showDisplayAuditDialog() {
        if (auditDialog?.isShowing == true) return
        val views = DialogDisplayAuditBinding.inflate(layoutInflater)
        auditBinding = views
        auditDevices = discoveryUi.devices
        auditWatching = true
        auditPausedByBackground = false
        auditCards.clear()
        views.auditWatchButton.setOnClickListener { toggleAuditWatching() }
        views.auditCopyButton.setOnClickListener { copyDisplayAuditLog() }
        val dialog = AlertDialog.Builder(this, R.style.Theme_CastToAll_Dialog)
            .setTitle(R.string.audit_title)
            .setView(views.root)
            .setPositiveButton(R.string.audit_save_button, null)
            .setNegativeButton(R.string.action_close, null)
            .create()
        auditDialog = dialog
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                saveDisplayAuditLog()
            }
        }
        dialog.setOnDismissListener {
            stopAuditPolling()
            streamPlayerDialog?.dismiss()
            streamPlayerDialog = null
            auditDialog = null
            auditBinding = null
            auditCards.clear()
            auditWatching = false
            auditPausedByBackground = false
            AppLog.i("Audit", "display audit closed events=${auditEvents.size}")
        }
        dialog.show()
        renderDisplayAudit()
        AppLog.i("Audit", "display audit opened devices=${auditDevices.size}")
        startAuditPolling()
    }

    private fun startAuditPolling() {
        stopAuditPolling()
        if (auditDialog?.isShowing != true || !auditWatching) return
        renderDisplayAudit()
        auditJob = lifecycleScope.launch {
            while (isActive) {
                val devices = discoveryUi.devices
                auditDevices = devices
                val snapshots = if (devices.isEmpty()) {
                    emptyList()
                } else {
                    app.castManager.auditDevices(devices)
                }
                if (!isActive) break
                applyAuditSnapshots(devices, snapshots)
                renderDisplayAudit()
                delay(AUDIT_POLL_MS)
            }
        }
    }

    private fun stopAuditPolling() {
        auditJob?.cancel()
        auditJob = null
    }

    private fun toggleAuditWatching() {
        if (auditDialog?.isShowing != true) return
        auditWatching = !auditWatching
        if (auditWatching) {
            auditPausedByBackground = false
            AppLog.i("Audit", "display audit watching")
            startAuditPolling()
        } else {
            stopAuditPolling()
            renderDisplayAudit()
            AppLog.i("Audit", "display audit paused")
        }
    }

    private fun applyAuditSnapshots(
        devices: List<CastDevice>,
        snapshots: List<DisplayAuditSnapshot>,
    ) {
        val clock = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val byKey = snapshots.associateBy { auditDeviceKey(it.device) }
        val currentKeys = devices.map { auditDeviceKey(it) }.toSet()
        for (key in auditLastSignatures.keys.toList()) {
            if (key in currentKeys) continue
            val name = auditSnapshots[key]?.device?.name ?: key
            addAuditEvent("$clock  $name: left the network")
            AppLog.i("Audit", "$name left the network")
            auditLastSignatures.remove(key)
            auditSnapshots.remove(key)
        }
        for (device in devices) {
            val key = auditDeviceKey(device)
            val snapshot = byKey[key] ?: DisplayAuditSnapshot(
                device = device,
                ok = false,
                state = "error",
                error = getString(R.string.error_display_no_response),
            )
            val summary = snapshot.summary()
            val signature = snapshot.signature()
            val previous = auditLastSignatures[key]
            auditSnapshots[key] = snapshot
            if (previous == null) {
                addAuditEvent("$clock  ${device.name}: $summary")
                AppLog.i("Audit", "${device.name}: $summary")
                auditLastSignatures[key] = signature
            } else if (previous != signature) {
                addAuditEvent("$clock  ${device.name} changed: $summary")
                AppLog.i("Audit", "${device.name} changed: $summary")
                auditLastSignatures[key] = signature
            }
        }
    }

    private fun addAuditEvent(line: String) {
        while (auditEvents.size >= AUDIT_MAX_EVENTS) auditEvents.removeFirst()
        auditEvents.addLast(line)
    }

    private fun renderDisplayAudit() {
        val views = auditBinding ?: return
        views.auditWatchButton.setText(
            if (auditWatching) R.string.audit_pause_button else R.string.audit_watch_button,
        )
        views.auditStatusText.text = when {
            !auditWatching -> getString(R.string.audit_status_paused)
            auditPausedByBackground -> getString(R.string.audit_status_background)
            auditDevices.isEmpty() -> getString(R.string.audit_status_no_devices)
            else -> getString(R.string.audit_status_watching, auditDevices.size.toString())
        }
        val log = if (auditEvents.isEmpty()) {
            getString(R.string.audit_log_empty)
        } else {
            auditEvents.joinToString("\n")
        }
        if (views.auditLogText.text.toString() != log) views.auditLogText.text = log
        val keys = auditDevices.map { auditDeviceKey(it) }
        if (keys != auditCards.keys.toList()) {
            views.auditDisplaysContainer.removeAllViews()
            auditCards.clear()
            for (device in auditDevices) {
                val card = ItemAuditDisplayBinding.inflate(
                    layoutInflater,
                    views.auditDisplaysContainer,
                    false,
                )
                views.auditDisplaysContainer.addView(card.root)
                auditCards[auditDeviceKey(device)] = card
            }
        }
        val empty = auditDevices.isEmpty()
        views.auditEmptyText.isVisible = empty
        views.auditDisplaysContainer.isVisible = !empty
        if (empty) views.auditEmptyText.text = getString(R.string.audit_status_no_devices)
        for (device in auditDevices) {
            val card = auditCards[auditDeviceKey(device)] ?: continue
            bindAuditCard(card, device, auditSnapshots[auditDeviceKey(device)])
        }
    }

    private fun bindAuditCard(
        card: ItemAuditDisplayBinding,
        device: CastDevice,
        snapshot: DisplayAuditSnapshot?,
    ) {
        card.auditDeviceName.text = device.name
        card.auditDeviceDetail.text = buildAuditDeviceDetail(device)
        val stateText: String
        val badgeBg: Int
        val badgeColor: Int
        if (snapshot == null) {
            stateText = getString(R.string.audit_state_checking)
            badgeBg = R.drawable.bg_pill_outline
            badgeColor = R.color.text_secondary
        } else if (!snapshot.ok || snapshot.state == "error") {
            stateText = getString(R.string.audit_state_error)
            badgeBg = R.drawable.bg_pill_outline
            badgeColor = R.color.white
        } else {
            stateText = when (snapshot.state) {
                "playing" -> getString(R.string.audit_state_playing)
                "paused" -> getString(R.string.audit_state_paused)
                "loading" -> getString(R.string.audit_state_loading)
                "buffering" -> getString(R.string.audit_state_buffering)
                "app" -> getString(R.string.audit_state_app)
                "unknown" -> getString(R.string.audit_state_unknown)
                "idle" -> getString(R.string.audit_state_idle)
                else -> getString(R.string.audit_state_idle)
            }
            val highlighted = snapshot.state == "playing" ||
                snapshot.state == "loading" || snapshot.state == "buffering"
            badgeBg = if (highlighted) R.drawable.bg_pill_white else R.drawable.bg_pill_outline
            badgeColor = when {
                highlighted -> R.color.black
                snapshot.state == "paused" -> R.color.white
                else -> R.color.text_secondary
            }
        }
        card.auditDeviceState.text = stateText
        card.auditDeviceState.setBackgroundResource(badgeBg)
        card.auditDeviceState.setTextColor(ContextCompat.getColor(this, badgeColor))
        val title = snapshot?.title?.takeIf { it.isNotBlank() }
        card.auditDeviceTitle.isVisible = title != null
        if (title != null) card.auditDeviceTitle.text = title
        val meta = auditCardMeta(snapshot)
        card.auditDeviceMeta.isVisible = !meta.isNullOrBlank()
        if (!meta.isNullOrBlank()) card.auditDeviceMeta.text = meta
        val stream = snapshot?.openableStreamUrl()
        card.auditStreamButton.isVisible = snapshot != null && stream != null
        if (snapshot != null && stream != null) {
            card.auditStreamButton.setText(
                if (snapshot.isAudioStream()) R.string.audit_open_stream_audio
                else R.string.audit_open_stream_video,
            )
            card.auditStreamButton.setOnClickListener { openAuditStream(device, snapshot) }
        } else {
            card.auditStreamButton.setOnClickListener(null)
        }
    }

    private fun buildAuditDeviceDetail(device: CastDevice): String {
        val label = device.protocol.label
        val detail = device.detail.trim()
        return if (detail.isNotBlank() && !detail.equals(label, ignoreCase = true)) {
            "$label · $detail"
        } else {
            label
        }
    }

    private fun auditCardMeta(snapshot: DisplayAuditSnapshot?): String? {
        if (snapshot == null) return null
        val parts = ArrayList<String>()
        if (!snapshot.ok || snapshot.state == "error") {
            parts.add(
                snapshot.error?.takeIf { it.isNotBlank() }
                    ?: getString(R.string.error_display_no_response),
            )
        } else {
            snapshot.appName?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
            snapshot.contentType?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
            snapshot.url?.takeIf { it.isNotBlank() }?.let { AuditFormat.safeUrl(it) }?.let { parts.add(it) }
            snapshot.note?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        }
        return parts.joinToString(" · ").takeIf { it.isNotBlank() }
    }

    private fun copyDisplayAuditLog() {
        val text = buildDisplayAuditReport()
        if (auditSnapshots.isEmpty() && auditEvents.isEmpty()) {
            Toast.makeText(this, R.string.audit_checking, Toast.LENGTH_SHORT).show()
            return
        }
        val copied = runCatching {
            val clipboard = getSystemService(ClipboardManager::class.java)
            clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.audit_title), text))
        }.isSuccess
        if (copied) {
            AppLog.i("Audit", "display audit log copied chars=${text.length}")
            Toast.makeText(this, R.string.audit_copied, Toast.LENGTH_SHORT).show()
        } else {
            AppLog.w("Audit", "display audit log copy failed")
            Toast.makeText(this, R.string.audit_copy_failed, Toast.LENGTH_SHORT).show()
        }
    }

    @OptIn(UnstableApi::class)
    private fun openAuditStream(device: CastDevice, snapshot: DisplayAuditSnapshot) {
        val url = snapshot.openableStreamUrl() ?: return
        if (streamPlayerDialog?.isShowing == true) return
        val views = DialogStreamPlayerBinding.inflate(layoutInflater)
        streamPlayerBinding = views
        val title = snapshot.title?.takeIf { it.isNotBlank() } ?: device.name
        views.streamPlayerTitle.text = title
        val subtitle = listOfNotNull(
            device.name,
            snapshot.contentType?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        views.streamPlayerSubtitle.text = subtitle
        views.streamPlayerStatus.setText(R.string.stream_player_loading)
        views.streamPlayerCloseButton.setOnClickListener { streamPlayerDialog?.dismiss() }
        val dialog = AlertDialog.Builder(this, R.style.Theme_CastToAll_Dialog)
            .setView(views.root)
            .create()
        streamPlayerDialog = dialog
        dialog.setOnDismissListener {
            releaseAuditPlayer()
            streamPlayerDialog = null
            streamPlayerBinding = null
        }
        val player = ExoPlayer.Builder(this).build()
        auditPlayer = player
        views.streamPlayerView.player = player
        val itemBuilder = MediaItem.Builder()
            .setUri(url)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
        snapshot.contentType?.trim()?.takeIf { it.isNotBlank() }?.let { itemBuilder.setMimeType(it) }
        player.setMediaSource(buildAuditMediaSource(url, snapshot, itemBuilder.build()))
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                val status = when (playbackState) {
                    Player.STATE_BUFFERING -> R.string.stream_player_loading
                    Player.STATE_READY -> if (player.isPlaying) {
                        R.string.stream_player_playing
                    } else {
                        R.string.stream_player_ready
                    }
                    Player.STATE_ENDED -> R.string.stream_player_ended
                    else -> null
                }
                if (status != null) streamPlayerBinding?.streamPlayerStatus?.setText(status)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (player.playbackState != Player.STATE_READY) return
                streamPlayerBinding?.streamPlayerStatus?.setText(
                    if (isPlaying) R.string.stream_player_playing else R.string.stream_player_paused,
                )
            }

            override fun onPlayerError(error: PlaybackException) {
                AppLog.w("Audit", "stream player error device=${device.name} code=${error.errorCode}")
                streamPlayerBinding?.streamPlayerStatus?.setText(R.string.stream_player_error)
            }
        })
        dialog.show()
        player.prepare()
        player.playWhenReady = true
        AppLog.i(
            "Audit",
            "stream player opened device=${device.name} type=${snapshot.contentType ?: "unknown"}",
        )
    }

    @OptIn(UnstableApi::class)
    private fun buildAuditMediaSource(
        url: String,
        snapshot: DisplayAuditSnapshot,
        mediaItem: MediaItem,
    ): MediaSource {
        val type = snapshot.contentType?.trim()?.lowercase(Locale.US).orEmpty()
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        val http = DefaultHttpDataSource.Factory().setUserAgent("CastToAll")
        return when {
            type == "application/vnd.apple.mpegurl" ||
                type == "application/x-mpegurl" ||
                type == "audio/mpegurl" ||
                type == "audio/x-mpegurl" ||
                path.endsWith(".m3u8") -> HlsMediaSource.Factory(http).createMediaSource(mediaItem)
            type == "application/dash+xml" || path.endsWith(".mpd") ->
                DashMediaSource.Factory(http).createMediaSource(mediaItem)
            else -> ProgressiveMediaSource.Factory(http).createMediaSource(mediaItem)
        }
    }

    private fun releaseAuditPlayer() {
        streamPlayerBinding?.streamPlayerView?.player = null
        auditPlayer?.release()
        auditPlayer = null
    }

    private fun buildDisplayAuditReport(): String {
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        return buildString {
            appendLine(getString(R.string.audit_report_title))
            appendLine(getString(R.string.audit_report_generated, now))
            appendLine(getString(R.string.audit_report_displays, auditDevices.size.toString()))
            appendLine(getString(R.string.audit_report_note))
            appendLine()
            appendLine(getString(R.string.audit_section_current))
            if (auditSnapshots.isEmpty()) {
                appendLine(
                    getString(
                        if (auditDevices.isEmpty()) R.string.audit_status_no_devices
                        else R.string.audit_checking,
                    ),
                )
            } else {
                for (device in auditDevices) {
                    auditSnapshots[auditDeviceKey(device)]?.let { appendLine(it.reportBlock()) }
                }
            }
            appendLine()
            appendLine(getString(R.string.audit_section_log))
            if (auditEvents.isEmpty()) {
                appendLine(getString(R.string.audit_log_empty))
            } else {
                for (event in auditEvents) appendLine(event)
            }
        }
    }

    private fun saveDisplayAuditLog() {
        val text = buildDisplayAuditReport()
        if (auditSnapshots.isEmpty() && auditEvents.isEmpty()) {
            Toast.makeText(this, R.string.audit_checking, Toast.LENGTH_SHORT).show()
            return
        }
        auditPendingSaveText = text
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        runCatching { auditSaveLauncher.launch("cast-audit-$stamp.txt") }
            .onFailure {
                auditPendingSaveText = null
                AppLog.w("Audit", "display audit save picker failed")
                Toast.makeText(this, R.string.audit_save_failed, Toast.LENGTH_SHORT).show()
            }
    }

    private fun handleAuditSaveResult(uri: Uri?) {
        val text = auditPendingSaveText
        auditPendingSaveText = null
        if (uri == null || text == null) return
        val bytes = text.toByteArray(Charsets.UTF_8)
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val stream = contentResolver.openOutputStream(uri, "w")
                        ?: error("no output stream")
                    stream.use { it.write(bytes) }
                }.isSuccess
            }
            if (saved) {
                AppLog.i("Audit", "display audit log saved bytes=${bytes.size}")
                Toast.makeText(this@MainActivity, R.string.audit_saved, Toast.LENGTH_SHORT).show()
            } else {
                AppLog.w("Audit", "display audit log save failed")
                Toast.makeText(this@MainActivity, R.string.audit_save_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---------------------------------------------------------------- logs & helpers

    private fun showLogsDialog() {
        val textView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 10.5f
            setTextColor(ContextCompat.getColor(context, R.color.white))
            setTextIsSelectable(true)
            text = AppLog.snapshot().ifBlank { getString(R.string.logs_empty) }
        }
        val scroll = ScrollView(this).apply { addView(textView) }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(360)))
        }
        AlertDialog.Builder(this, R.style.Theme_CastToAll_Dialog)
            .setTitle(R.string.logs_title)
            .setView(container)
            .setPositiveButton(R.string.action_copy) { _, _ -> copyLogs() }
            .setNeutralButton(R.string.action_clear) { _, _ ->
                AppLog.clear()
                Toast.makeText(this, R.string.logs_cleared, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.action_close, null)
            .create()
            .also { dialog ->
                dialog.show()
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }
    }

    private fun copyLogs() {
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("Cast to All logs", AppLog.snapshot()))
        Toast.makeText(this, R.string.logs_copied, Toast.LENGTH_SHORT).show()
    }

    private fun styleToggle(button: MaterialButton, selected: Boolean) {
        val white = ContextCompat.getColor(this, R.color.white)
        val black = ContextCompat.getColor(this, R.color.black)
        val stroke = ContextCompat.getColor(this, R.color.stroke)
        button.backgroundTintList = ColorStateList.valueOf(if (selected) white else Color.TRANSPARENT)
        button.setTextColor(if (selected) black else white)
        button.iconTint = ColorStateList.valueOf(if (selected) black else white)
        button.strokeColor = ColorStateList.valueOf(if (selected) white else stroke)
    }

    private fun setStatus(message: String) {
        binding.statusText.text = message
        binding.statusText.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
    }

    private fun hideKeyboard() {
        val imm = getSystemService(InputMethodManager::class.java) ?: return
        imm.hideSoftInputFromWindow(binding.urlInput.windowToken, 0)
        binding.urlInput.clearFocus()
    }

    private fun formatTime(ms: Long): String {
        val totalSeconds = ms.coerceAtLeast(0) / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val STARTUP_NETWORK_CHECK_MS = 4000L
        private const val DETACH_IMAGE_KEEP_MS = 5000L
        private const val STARTUP_NETWORK_POLL_MS = 200L
        private const val IMMERSIVE_REHIDE_MS = 750L
        private const val SLIDES_POLL_MS = 500L
        private const val AUDIT_POLL_MS = 4000L
        private const val NETWORK_CAST_POLL_MS = 4000L
        private const val AUDIT_MAX_EVENTS = 300
        private const val SLIDES_FIRST_DELAY_MS = 300L
        private const val SWIPE_MIN_PX = 60f
        private const val PDF_RENDER_MAX_DIM = 1600
        private const val ODP_CHUNK_BYTES = 192 * 1024
        private const val PDF_MIME = "application/pdf"
        private const val ODP_MIME = "application/vnd.oasis.opendocument.presentation"
        private const val ODP_VIEWER_URL = "file:///android_asset/odp_viewer.html"
        private const val VIEWER_LOG_PREFIX = "[CastToAll]"
    }
}
