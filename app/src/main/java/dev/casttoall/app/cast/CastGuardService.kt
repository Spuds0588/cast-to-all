package dev.casttoall.app.cast

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.casttoall.app.CastToAllApp
import dev.casttoall.app.MainActivity
import dev.casttoall.app.R
import dev.casttoall.app.pagecast.BlockedImage
import dev.casttoall.app.util.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class CastGuardMode(val logLabel: String) {
    STOP("stop"),
    BLOCK("block"),
}

enum class CastGuardPhase {
    IDLE,
    STARTING,
    RUNNING,
    STOPPING,
    STOPPED,
    FAILED,
}

/** State of the persistent stop/block cast guard service, shared with the activity. */
data class CastGuardState(
    val phase: CastGuardPhase = CastGuardPhase.IDLE,
    val mode: CastGuardMode? = null,
    val total: Int = 0,
    val ready: Int = 0,
    val failed: List<String> = emptyList(),
    val message: String? = null,
) {
    val active: Boolean
        get() = phase == CastGuardPhase.STARTING ||
            phase == CastGuardPhase.RUNNING ||
            phase == CastGuardPhase.STOPPING
}

/**
 * Foreground service that keeps blocking new casts on the selected displays until the user turns
 * it off or all displays fail. Chromecast displays use persistent CASTV2 guard connections;
 * DLNA renderers are polled with AVTransport commands. AirPlay is not supported.
 *
 * STOP mode keeps displays with no running receiver app. BLOCK mode keeps the CAST BLOCKED image
 * up and replaces any app or media another sender starts. Turning the service off clears the
 * displays with one-shot stop commands.
 */
class CastGuardService : Service() {
    private enum class DeviceStatus { PENDING, READY, FAILED }

    private data class DeviceEntry(
        val destination: CastDestination,
        var status: DeviceStatus = DeviceStatus.PENDING,
        var error: String? = null,
    )

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val devices = LinkedHashMap<String, DeviceEntry>()
    private var guardScope: CoroutineScope? = null
    private var guardJobs: List<Job> = emptyList()
    private var startJob: Job? = null
    private var runningMode: CastGuardMode? = null
    private var runningTargets: List<CastDestination> = emptyList()
    private var imageChannelId: String? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var setupError: String? = null
    private var foregroundStarted = false
    private var startInProgress = false
    private var stopping = false
    private var terminal = false
    private var anyReady = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_TURN_OFF -> handleTurnOff()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent) {
        if (stopping || startInProgress) {
            AppLog.w("Cast", "guard service start ignored; already starting or stopping")
            return
        }
        if (runningMode != null && !terminal) {
            AppLog.w("Cast", "guard service start ignored; already active")
            return
        }
        if (terminal) resetForRestart()

        val mode = CastGuardMode.entries.firstOrNull {
            it.name == intent.getStringExtra(EXTRA_MODE)
        }
        val targets = parseTargets(intent)
        if (mode == null || targets.isEmpty()) {
            val state = CastGuardState(phase = CastGuardPhase.STARTING, mode = mode)
            _state.value = state
            if (enterForeground(state)) {
                failService(getString(R.string.error_guard_no_targets))
            } else {
                finishTerminal(CastGuardState(
                    phase = CastGuardPhase.FAILED,
                    mode = mode,
                    message = getString(R.string.network_guard_start_failed),
                ), postFailure = false)
            }
            return
        }

        runningMode = mode
        runningTargets = targets
        devices.clear()
        for (target in targets) devices[deviceKey(target)] = DeviceEntry(target)
        startInProgress = true
        anyReady = false
        setupError = null

        val state = CastGuardState(
            phase = CastGuardPhase.STARTING,
            mode = mode,
            total = targets.size,
        )
        _state.value = state
        AppLog.i("Cast", "guard service start mode=${mode.logLabel} displays=${targets.size}")
        if (!enterForeground(state)) {
            startInProgress = false
            failService(getString(R.string.network_guard_start_failed))
            return
        }
        runCatching {
            getSystemService(NotificationManager::class.java)?.cancel(FAILED_NOTIFICATION_ID)
        }
        acquireWakeLock()
        startJob = serviceScope.launch {
            try {
                beginGuard(mode, targets)
            } finally {
                startInProgress = false
            }
        }
    }

    private suspend fun beginGuard(mode: CastGuardMode, targets: List<CastDestination>) {
        if (stopping || terminal) return
        val blockMedia = if (mode == CastGuardMode.BLOCK) {
            prepareBlockMedia()
        } else {
            null
        }
        if (mode == CastGuardMode.BLOCK && blockMedia == null) {
            failService(setupError ?: getString(R.string.network_block_make_failed))
            return
        }
        if (stopping || terminal || !currentCoroutineContext().isActive) return
        for ((key, entry) in devices.toList()) {
            if (entry.destination.protocol == CastProtocol.AIRPLAY) {
                handleFailedInternal(key, getString(R.string.error_kill_airplay_unsupported))
            }
        }
        if (stopping || terminal) return
        if (devices.isNotEmpty() && devices.values.all { it.status == DeviceStatus.FAILED }) {
            failService(failedSummary())
            return
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        guardScope = scope
        val jobs = ArrayList<Job>()
        for ((key, entry) in devices.toList()) {
            if (entry.status == DeviceStatus.FAILED) continue
            val destination = entry.destination
            jobs += scope.launch {
                when (destination.protocol) {
                    CastProtocol.GOOGLE_CAST ->
                        runGoogleGuard(key, destination.device, mode, blockMedia)
                    CastProtocol.DLNA ->
                        runDlnaGuard(key, destination.device, mode, blockMedia)
                    CastProtocol.AIRPLAY -> Unit
                }
            }
        }
        guardJobs = jobs
        AppLog.i("Cast", "guard service active mode=${mode.logLabel} displays=${devices.size}")
    }

    private suspend fun prepareBlockMedia(): CastMedia? {
        val app = application as CastToAllApp
        val png = withContext(Dispatchers.Default) {
            runCatching { BlockedImage.png(app) }.getOrNull()
        }
        if (png == null || png.isEmpty()) {
            setupError = getString(R.string.network_block_make_failed)
            AppLog.w("Cast", "guard block image render failed")
            return null
        }
        val session = app.localHttpProxy.ensureStarted()
        if (session == null) {
            setupError = getString(R.string.status_no_wifi_proxy)
            return null
        }
        val channel = app.localHttpProxy.createImageChannel()
        if (channel == null) {
            setupError = getString(R.string.status_page_cast_failed)
            return null
        }
        imageChannelId = channel.id
        val gen = channel.publish(png)
        AppLog.i("Cast", "guard block image bytes=${png.size} gen=$gen")
        return CastMedia(
            url = session.imageUrl(channel.id, gen),
            mimeType = "image/png",
            title = getString(R.string.network_block_title),
            isHls = false,
            isDash = false,
            isImage = true,
        )
    }

    private suspend fun runGoogleGuard(
        key: String,
        device: CastDevice,
        mode: CastGuardMode,
        blockMedia: CastMedia?,
    ) {
        val app = application as CastToAllApp
        try {
            CastV2Guard(
                context = app,
                device = device,
                discover = { app.castManager.findCastV2(it) },
                mode = mode,
                blockMedia = blockMedia,
            ).run {
                onDeviceReady(key)
            }
            if (!stopping && !terminal) {
                onDeviceFailed(key, getString(R.string.error_display_no_response))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!stopping && !terminal) {
                onDeviceFailed(key, e.message ?: getString(R.string.error_cast_generic))
            }
        }
    }

    private suspend fun runDlnaGuard(
        key: String,
        device: CastDevice,
        mode: CastGuardMode,
        blockMedia: CastMedia?,
    ) {
        val app = application as CastToAllApp
        var failures = 0
        var readyOnce = false
        try {
            while (currentCoroutineContext().isActive) {
                val result = app.castManager.guardDlnaDevice(device, blockMedia)
                if (result.ok) {
                    if (!readyOnce) {
                        readyOnce = true
                        AppLog.i("DLNA", "guard ${mode.logLabel} ${device.name} ready")
                        onDeviceReady(key)
                    } else if (result.changed) {
                        AppLog.i("DLNA", "guard ${mode.logLabel} ${device.name} override")
                    }
                    failures = 0
                    delay(DLNA_GUARD_POLL_MS)
                } else {
                    failures++
                    val error = result.error ?: getString(R.string.error_cast_generic)
                    AppLog.w(
                        "DLNA",
                        "guard ${mode.logLabel} ${device.name} attempt=$failures failed: $error",
                    )
                    if (failures >= MAX_GUARD_ATTEMPTS) {
                        if (!stopping && !terminal) onDeviceFailed(key, error)
                        return
                    }
                    delay(RETRY_DELAY_MS * failures)
                }
            }
        } catch (e: CancellationException) {
            throw e
        }
    }

    private fun onDeviceReady(key: String) {
        serviceScope.launch { handleReadyInternal(key) }
    }

    private fun onDeviceFailed(key: String, error: String) {
        serviceScope.launch { handleFailedInternal(key, error) }
    }

    private fun handleReadyInternal(key: String) {
        if (stopping || terminal) return
        val entry = devices[key] ?: return
        if (entry.status == DeviceStatus.FAILED || entry.status == DeviceStatus.READY) return
        entry.status = DeviceStatus.READY
        entry.error = null
        anyReady = true
        AppLog.i("Cast", "guard display ready ${entry.destination.device.name}")
        publishRunningState()
    }

    private fun handleFailedInternal(key: String, error: String) {
        if (stopping || terminal) return
        val entry = devices[key] ?: return
        entry.status = DeviceStatus.FAILED
        entry.error = error
        AppLog.w("Cast", "guard display failed ${entry.destination.device.name}: $error")
        if (devices.isNotEmpty() && devices.values.all { it.status == DeviceStatus.FAILED }) {
            failService(failedSummary())
        } else {
            publishRunningState()
        }
    }

    private fun publishRunningState() {
        if (stopping || terminal) return
        val ready = devices.values.count { it.status == DeviceStatus.READY }
        val failed = failedSummaryList()
        val phase = if (ready > 0 || anyReady) CastGuardPhase.RUNNING else CastGuardPhase.STARTING
        val state = CastGuardState(
            phase = phase,
            mode = runningMode,
            total = devices.size,
            ready = ready,
            failed = failed,
        )
        _state.value = state
        if (foregroundStarted) updateNotification(state)
    }

    private fun failedSummaryList(): List<String> = devices.values
        .filter { it.status == DeviceStatus.FAILED }
        .map { "${it.destination.device.name}: ${it.error ?: getString(R.string.error_cast_generic)}" }

    private fun failedSummary(): String = failedSummaryList().joinToString("; ")

    private fun failService(reason: String) {
        if (terminal || stopping) return
        terminal = true
        startJob?.cancel()
        startJob = null
        cancelGuardScope()
        removeImageChannel()
        val failed = failedSummaryList()
        val state = CastGuardState(
            phase = CastGuardPhase.FAILED,
            mode = runningMode,
            total = devices.size,
            ready = 0,
            failed = failed,
            message = reason,
        )
        _state.value = state
        AppLog.w(
            "Cast",
            "guard service failed mode=${runningMode?.logLabel} reason=$reason",
        )
        finishForeground()
        postFailureNotification(state)
        stopSelf()
    }

    private fun handleTurnOff() {
        if (stopping || terminal) return
        val mode = runningMode
        if (mode == null) {
            stopSelf()
            return
        }
        stopping = true
        AppLog.i("Cast", "guard service turn off requested mode=${mode.logLabel}")
        val ready = devices.values.count { it.status == DeviceStatus.READY }
        val stoppingState = CastGuardState(
            phase = CastGuardPhase.STOPPING,
            mode = mode,
            total = devices.size,
            ready = ready,
            failed = failedSummaryList(),
        )
        _state.value = stoppingState
        if (foregroundStarted) updateNotification(stoppingState)

        val pendingStart = startJob
        startJob = null
        pendingStart?.cancel()
        val scope = guardScope
        val jobs = guardJobs
        guardScope = null
        guardJobs = emptyList()
        scope?.cancel()
        val targets = runningTargets

        serviceScope.launch {
            withTimeoutOrNull(CANCEL_JOIN_TIMEOUT_MS) {
                pendingStart?.join()
                jobs.joinAll()
            }
            val clearTargets = targets.filter { it.protocol != CastProtocol.AIRPLAY }
            AppLog.i(
                "Cast",
                "guard service clearing displays mode=${mode.logLabel} displays=${clearTargets.size}",
            )
            val results = if (clearTargets.isEmpty()) {
                emptyList()
            } else {
                withTimeoutOrNull(CLEAR_TIMEOUT_MS) {
                    (application as CastToAllApp).castManager.stopOrBlockAll(clearTargets, null)
                }
            }
            val clearFailed = if (results == null) {
                listOf(getString(R.string.error_display_no_response))
            } else {
                results.filter { !it.ok && it.destination.protocol != CastProtocol.AIRPLAY }
                    .map { "${it.destination.device.name}: ${it.error ?: getString(R.string.error_cast_generic)}" }
            }
            removeImageChannel()
            val stopped = CastGuardState(
                phase = CastGuardPhase.STOPPED,
                mode = mode,
                total = targets.size,
                ready = 0,
                failed = clearFailed,
            )
            _state.value = stopped
            terminal = true
            AppLog.i(
                "Cast",
                "guard service stopped mode=${mode.logLabel} " +
                    "cleared=${results?.count { it.ok } ?: 0} failed=${clearFailed.size}",
            )
            finishForeground()
            stopSelf()
        }
    }

    private fun cancelGuardScope() {
        guardScope?.cancel()
        guardScope = null
        guardJobs = emptyList()
    }

    private fun removeImageChannel() {
        val id = imageChannelId ?: return
        imageChannelId = null
        runCatching {
            (application as CastToAllApp).localHttpProxy.removeImageChannel(id)
        }
    }

    private fun resetForRestart() {
        terminal = false
        foregroundStarted = false
        stopping = false
        startInProgress = false
        runningMode = null
        runningTargets = emptyList()
        devices.clear()
        guardScope = null
        guardJobs = emptyList()
        startJob = null
        imageChannelId = null
        setupError = null
        anyReady = false
    }

    private fun finishTerminal(state: CastGuardState, postFailure: Boolean) {
        terminal = true
        cancelGuardScope()
        removeImageChannel()
        _state.value = state
        finishForeground()
        if (postFailure) postFailureNotification(state)
        stopSelf()
    }

    private fun finishForeground() {
        releaseWakeLock()
        if (!foregroundStarted) return
        foregroundStarted = false
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        runCatching {
            val power = getSystemService(PowerManager::class.java)
            wakeLock = power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CastToAll:guard")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            AppLog.i("Cast", "guard holding wake lock while active")
        }.onFailure { e ->
            AppLog.w(
                "Cast",
                "guard wake lock failed: ${e.javaClass.simpleName}: ${e.message}",
            )
        }
    }

    private fun releaseWakeLock() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
    }

    private fun enterForeground(state: CastGuardState): Boolean {
        if (foregroundStarted) {
            updateNotification(state)
            return true
        }
        return try {
            val type = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST
                else -> 0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(state), type)
            foregroundStarted = true
            true
        } catch (e: Exception) {
            AppLog.w(
                "Cast",
                "guard foreground service failed: ${e.javaClass.simpleName}: ${e.message}",
            )
            false
        }
    }

    private fun updateNotification(state: CastGuardState) {
        if (!foregroundStarted) return
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.notify(NOTIFICATION_ID, buildNotification(state))
        }
    }

    private fun buildNotification(state: CastGuardState): Notification {
        val block = state.mode == CastGuardMode.BLOCK
        val title = getString(
            if (block) R.string.notif_guard_block_title else R.string.notif_guard_stop_title,
        )
        val text = when {
            state.phase == CastGuardPhase.STOPPING -> getString(R.string.notif_guard_stopping)
            state.phase == CastGuardPhase.STARTING && state.ready == 0 ->
                getString(R.string.notif_guard_starting)
            state.total > 0 && state.ready < state.total -> getString(
                R.string.notif_guard_text_partial,
                state.ready.toString(),
                state.total.toString(),
            )
            else -> getString(R.string.notif_guard_text, state.total.toString())
        }
        val openIntent = Intent(this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP,
        )
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val turnOffIntent = Intent(this, CastGuardService::class.java)
            .setAction(ACTION_TURN_OFF)
        val turnOffPending = PendingIntent.getService(
            this,
            2,
            turnOffIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(if (block) R.drawable.ic_block else R.drawable.ic_stop)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(0, getString(R.string.notif_guard_turn_off), turnOffPending)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
    }

    private fun postFailureNotification(state: CastGuardState) {
        val reason = state.message?.takeIf { it.isNotBlank() }
            ?: getString(R.string.error_cast_generic)
        val openIntent = Intent(this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP,
        )
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(
                if (state.mode == CastGuardMode.BLOCK) R.drawable.ic_block else R.drawable.ic_stop,
            )
            .setContentTitle(getString(R.string.notif_guard_failed_title))
            .setContentText(getString(R.string.notif_guard_failed_text, reason))
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(getString(R.string.notif_guard_failed_text, reason)),
            )
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.notify(FAILED_NOTIFICATION_ID, notification)
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_guard_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notif_guard_channel_desc)
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun parseTargets(intent: Intent): List<CastDestination> {
        val protocols = intent.getStringArrayExtra(EXTRA_PROTOCOLS) ?: return emptyList()
        val ids = intent.getStringArrayExtra(EXTRA_IDS) ?: return emptyList()
        val names = intent.getStringArrayExtra(EXTRA_NAMES) ?: return emptyList()
        val details = intent.getStringArrayExtra(EXTRA_DETAILS) ?: return emptyList()
        if (protocols.size != ids.size || protocols.size != names.size ||
            protocols.size != details.size
        ) {
            return emptyList()
        }
        val out = ArrayList<CastDestination>(protocols.size)
        for (i in protocols.indices) {
            val protocol = CastProtocol.entries.firstOrNull { it.name == protocols[i] } ?: continue
            out.add(
                CastDestination(
                    protocol,
                    CastDevice(ids[i], names[i], details[i], protocol),
                ),
            )
        }
        return out.distinctBy { deviceKey(it) }
    }

    override fun onDestroy() {
        startJob?.cancel()
        startJob = null
        guardScope?.cancel()
        guardScope = null
        guardJobs = emptyList()
        if (!stopping && !terminal && runningMode != null) {
            val failed = failedSummaryList()
            val state = CastGuardState(
                phase = CastGuardPhase.FAILED,
                mode = runningMode,
                total = devices.size,
                ready = 0,
                failed = failed,
                message = getString(R.string.error_cast_service_stopped),
            )
            _state.value = state
            AppLog.w("Cast", "guard service destroyed unexpectedly mode=${runningMode?.logLabel}")
            finishForeground()
            postFailureNotification(state)
        } else {
            finishForeground()
        }
        removeImageChannel()
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "cast_guard"
        private const val NOTIFICATION_ID = 4203
        private const val FAILED_NOTIFICATION_ID = 4204
        private const val ACTION_START = "dev.casttoall.app.action.GUARD_START"
        private const val ACTION_TURN_OFF = "dev.casttoall.app.action.GUARD_TURN_OFF"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_PROTOCOLS = "protocols"
        private const val EXTRA_IDS = "ids"
        private const val EXTRA_NAMES = "names"
        private const val EXTRA_DETAILS = "details"
        private const val DLNA_GUARD_POLL_MS = 1500L
        private const val RETRY_DELAY_MS = 1000L
        private const val MAX_GUARD_ATTEMPTS = 3
        private const val CANCEL_JOIN_TIMEOUT_MS = 1500L
        private const val CLEAR_TIMEOUT_MS = 8000L

        private val _state = MutableStateFlow(CastGuardState())
        val state: StateFlow<CastGuardState> = _state.asStateFlow()

        private fun deviceKey(destination: CastDestination): String =
            "${destination.protocol.name}:${destination.device.id.ifBlank { destination.device.name }}"

        fun start(context: Context, mode: CastGuardMode, destinations: List<CastDestination>) {
            if (destinations.isEmpty()) return
            _state.value = CastGuardState(
                phase = CastGuardPhase.STARTING,
                mode = mode,
                total = destinations.size,
            )
            runCatching {
                context.getSystemService(NotificationManager::class.java)
                    ?.cancel(FAILED_NOTIFICATION_ID)
            }
            val intent = Intent(context, CastGuardService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_MODE, mode.name)
                .putExtra(EXTRA_PROTOCOLS, destinations.map { it.protocol.name }.toTypedArray())
                .putExtra(EXTRA_IDS, destinations.map { it.device.id }.toTypedArray())
                .putExtra(EXTRA_NAMES, destinations.map { it.device.name }.toTypedArray())
                .putExtra(EXTRA_DETAILS, destinations.map { it.device.detail }.toTypedArray())
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { e ->
                    AppLog.w(
                        "Cast",
                        "guard service start failed: ${e.javaClass.simpleName}: ${e.message}",
                    )
                    _state.value = CastGuardState(
                        phase = CastGuardPhase.FAILED,
                        mode = mode,
                        total = destinations.size,
                        message = context.getString(R.string.network_guard_start_failed),
                    )
                }
        }

        fun turnOff(context: Context) {
            val intent = Intent(context, CastGuardService::class.java)
                .setAction(ACTION_TURN_OFF)
            runCatching { context.startService(intent) }
                .onFailure { e ->
                    AppLog.w(
                        "Cast",
                        "guard service turn off failed: ${e.javaClass.simpleName}: ${e.message}",
                    )
                }
        }
    }
}
