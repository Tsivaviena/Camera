package com.tucana.camera.core

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.media.ImageReader
import android.media.MediaRecorder
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class TucanaCameraController(private val context: Context) {

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    val sessionFactory = SafeSessionFactory(context)

    private val _state = MutableStateFlow(CameraUiState())
    val state: StateFlow<CameraUiState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null
    private val bgExecutor = Executor { runnable -> backgroundHandler?.post(runnable) }

    private var devices: List<CamDeviceInfo> = emptyList()
    @Volatile
    private var cameraDevice: CameraDevice? = null
    @Volatile
    private var captureSession: CameraCaptureSession? = null
    @Volatile
    private var previewBuilder: CaptureRequest.Builder? = null
    private var jpegReader: ImageReader? = null
    private var rawReader: ImageReader? = null
    private var mediaRecorder: MediaRecorder? = null
    private var videoOutputFile: File? = null
    private var previewTextureView: TextureView? = null
    private var previewSurface: Surface? = null

    @Volatile
    private var lastRawCaptureResult: TotalCaptureResult? = null
    private val rawResultsByTimestamp = ConcurrentHashMap<Long, TotalCaptureResult>()
    private val bracketLock = Any()
    private var pendingBracketFrames = mutableListOf<Bitmap>()
    private var expectedBracketCount = 0
    private var bracketIsNight = false
    @Volatile
    private var activeSessionType = SessionTypes.NORMAL
    private var lastSampleMs = 0L
    @Volatile
    private var lastCaptureStartedMs = 0L
    @Volatile
    private var lastAutoIso = 200
    @Volatile
    private var lastAutoExposureNs = 8_333_333L
    private var zoomSwitchJob: Job? = null
    private var zoomGestureIdleJob: Job? = null
    private var recordingTimerJob: Job? = null
    private var captureWatchdogJob: Job? = null
    private var cameraServerRetryJob: Job? = null
    private var openSettleJob: Job? = null
    private var openingWatchdogJob: Job? = null
    private var frameFreezeWatchdogJob: Job? = null
    @Volatile
    private var cameraServerRetryCount = 0
    @Volatile
    private var lastFrameAtMs = 0L
    @Volatile
    private var lastVendorProbeAtMs = 0L
    @Volatile
    private var freezeLoggedForSession = false
    @Volatile
    private var isPaused = false
    private val openingLock = AtomicBoolean(false)
    private val openGeneration = AtomicInteger(0)
    @Volatile
    private var pendingOpenRequest: Pair<String, Int>? = null
    @Volatile
    private var isZoomGestureActive = false
    @Volatile
    private var lastAppliedZoomRatio = 1.0f
    private val failedLogicalCameraIds: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private fun postBg(block: () -> Unit) {
        val h = backgroundHandler
        if (h == null) return
        if (Thread.currentThread() === backgroundThread) {
            block()
        } else {
            h.post(block)
        }
    }

    fun startThread() {
        if (backgroundThread != null) return
        backgroundThread = HandlerThread("TucanaCameraBg").apply {
            start()
            backgroundHandler = Handler(looper)
        }
        failedLogicalCameraIds.addAll(sessionFactory.getFailedLogicalCameraIds())
        devices = TucanaInventory.scan(cameraManager)
        val physicals = devices.filter { it.isStandalone }
        val hasSat = TucanaInventory.pickContinuousSatDevice(devices, isVideo = false) != null ||
            TucanaInventory.pickContinuousSatDevice(devices, isVideo = true) != null
        val hasBokeh = TucanaInventory.pickLogicalBokehDevice(devices) != null
        val hasRaw = physicals.any { it.supportsRaw }
        val hasQcfa = devices.any { it.supportsQcfaTag }
        _state.update {
            it.copy(
                availablePhysicalLenses = physicals,
                hasHalSat = hasSat && VendorTagBridge.isReflectionAvailable,
                hasHalBokeh = hasBokeh && VendorTagBridge.isReflectionAvailable,
                hasHalQcfa = hasQcfa && VendorTagBridge.isReflectionAvailable,
                hasHalNight = VendorTagBridge.isReflectionAvailable,
                hasHalRaw = hasRaw,
                maxZoomRatio = if (it.experimentalLogicalMultiCam && hasSat && VendorTagBridge.isReflectionAvailable) {
                    TucanaInventory.pickContinuousSatDevice(devices, isVideo = false)?.zoomRatioMax?.coerceAtLeast(10f) ?: 50f
                } else 10f
            )
        }
    }

    fun attachTextureView(view: TextureView) {
        previewTextureView = view
        view.setTransform(null)
        if (view.isAvailable) {
            openCameraForCurrentState()
        } else {
            view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    openCameraForCurrentState()
                }
                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit
                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                    TucanaLogger.info("LIFECYCLE", "SurfaceTexture destroyed — closing camera async")
                    closeSessionAndDeviceAsync()
                    return true
                }
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                    val now = System.currentTimeMillis()
                    if (now - lastSampleMs > 450L) {
                        lastSampleMs = now
                        val st = _state.value
                        if (st.mode == CameraMode.PRO || st.mode == CameraMode.AI_CAM) {
                            runCatching { view.getBitmap(96, 72) }.getOrNull()?.let { sample ->
                                scope.launch(Dispatchers.Default) {
                                    val hist = if (st.mode == CameraMode.PRO) {
                                        ImageProcessingEngine.computeHistogram(sample)
                                    } else null
                                    val scene = if (st.mode == CameraMode.AI_CAM && st.aiScene?.source != "HAL") {
                                        ImageProcessingEngine.analyzeSceneFromSample(sample)
                                    } else null
                                    sample.recycle()
                                    _state.update { cur ->
                                        cur.copy(
                                            histogram = hist ?: cur.histogram,
                                            aiScene = scene ?: cur.aiScene
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    fun setMode(mode: CameraMode) {
        if (_state.value.isRecording) stopVideoRecording()
        _state.update { cur ->
            val nextZoom = when {
                cur.isFrontCamera -> 1.0f
                mode == CameraMode.ULTRA_108MP -> 1.0f
                mode == CameraMode.PORTRAIT -> if (cur.zoomRatio < 1.5f && cur.activeLens != LensKind.MACRO) 1.0f else 2.0f
                else -> cur.zoomRatio
            }
            val nextLens = when {
                cur.isFrontCamera -> LensKind.FRONT
                mode == CameraMode.ULTRA_108MP -> LensKind.MAIN
                mode == CameraMode.PORTRAIT -> if (nextZoom < 1.5f) LensKind.MAIN else LensKind.TELE_2X
                mode == CameraMode.VIDEO || mode == CameraMode.NIGHT ->
                    if (cur.activeLens == LensKind.MACRO) LensKind.MAIN else cur.activeLens
                else -> cur.activeLens
            }
            cur.copy(
                mode = mode,
                zoomRatio = nextZoom,
                activeLens = nextLens,
                usingSatZoom = if (mode == CameraMode.ULTRA_108MP || mode == CameraMode.PORTRAIT) false else cur.usingSatZoom,
                errorMessage = null,
                lastCaptureMessage = null
            )
        }
        openCameraForCurrentState()
    }

    fun toggleFrontCamera() {
        if (_state.value.isRecording) stopVideoRecording()
        val front = !_state.value.isFrontCamera
        _state.update {
            it.copy(
                isFrontCamera = front,
                zoomRatio = 1.0f,
                screenLightActive = false
            )
        }
        openCameraForCurrentState()
    }

    fun selectMacroLens() {
        val st = _state.value
        if (st.mode == CameraMode.ULTRA_108MP || st.mode == CameraMode.PORTRAIT) return
        val macro = devices.firstOrNull { it.lensKind == LensKind.MACRO && it.isStandalone } ?: return
        _state.update {
            it.copy(
                isFrontCamera = false,
                activeCameraId = macro.id,
                activeLens = LensKind.MACRO,
                zoomRatio = 1.0f,
                usingSatZoom = false
            )
        }
        openSpecificCamera(macro.id, SessionTypes.NORMAL)
    }

    fun finishZoomGesture() {
        zoomGestureIdleJob?.cancel()
        if (!isZoomGestureActive) return
        isZoomGestureActive = false
        val st = _state.value
        if (st.usingSatZoom && !st.isFrontCamera) {
            applyZoomToRepeatingRequest(st.zoomRatio, usingSat = true, isZooming = false)
        }
    }

    fun updateZoom(newRatio: Float, isZooming: Boolean = false) {
        val st = _state.value
        if (st.isFrontCamera) {
            val clamped = newRatio.coerceIn(1.0f, 3.0f)
            _state.update { it.copy(zoomRatio = clamped) }
            applyZoomToRepeatingRequest(clamped, usingSat = false, isZooming = false)
            return
        }

        // 108 MP mode is hardware-locked to main sensor ID 0 at 1.0x (only QCFA sensor on rear)
        if (st.mode == CameraMode.ULTRA_108MP) {
            if (st.zoomRatio != 1.0f || st.activeLens != LensKind.MAIN) {
                _state.update { it.copy(zoomRatio = 1.0f, activeLens = LensKind.MAIN, usingSatZoom = false) }
            }
            return
        }

        // Portrait mode follows MIUI Camera: strictly 1x (main) or 2x (tele 2x)
        if (st.mode == CameraMode.PORTRAIT) {
            val snapped = if (newRatio < 1.5f) 1.0f else 2.0f
            val targetLens = if (snapped < 1.5f) LensKind.MAIN else LensKind.TELE_2X
            val bokehDev = if (st.experimentalLogicalMultiCam && st.hasHalBokeh) {
                TucanaInventory.pickLogicalBokehDevice(devices, failedLogicalCameraIds)
            } else null
            val targetId = bokehDev?.id ?: if (snapped < 1.5f) {
                devices.firstOrNull { it.lensKind == LensKind.MAIN && it.isStandalone }?.id ?: "0"
            } else {
                devices.firstOrNull { it.lensKind == LensKind.TELE_2X && it.isStandalone }?.id ?: "0"
            }
            _state.update { it.copy(zoomRatio = snapped, activeLens = targetLens, usingSatZoom = false) }
            if (targetId == cameraDevice?.id) {
                applyZoomToRepeatingRequest(1.0f, usingSat = false, isZooming = false)
            } else {
                zoomSwitchJob?.cancel()
                zoomSwitchJob = scope.launch {
                    delay(60L)
                    openSpecificCamera(targetId, preferredSessionTypeForMode(CameraMode.PORTRAIT, targetId))
                }
            }
            return
        }

        val isVideo = st.mode == CameraMode.VIDEO
        val satCandidate = TucanaInventory.pickContinuousSatDevice(devices, isVideo, failedLogicalCameraIds)
        val satPossible = st.experimentalLogicalMultiCam &&
            st.hasHalSat &&
            satCandidate != null &&
            (st.mode == CameraMode.PHOTO || st.mode == CameraMode.AI_CAM || st.mode == CameraMode.VIDEO)
        val resolution = TucanaInventory.resolveZoom(
            requestedRatio = newRatio,
            devices = devices,
            preferSat = satPossible,
            satAvailable = satPossible,
            isVideo = isVideo,
            failedLogicalIds = failedLogicalCameraIds
        )

        // Exact MiuiCamera anti-spam tolerance (0.01f) while actively pinching/sliding on the same session
        val sameDevice = resolution.cameraId == cameraDevice?.id
        if (sameDevice && isZooming &&
            kotlin.math.abs(resolution.requestedRatio - lastAppliedZoomRatio) < TucanaInventory.ZOOM_CHANGE_TOLERANCE &&
            resolution.requestedRatio != lastAppliedZoomRatio
        ) {
            return
        }
        isZoomGestureActive = isZooming
        lastAppliedZoomRatio = resolution.requestedRatio
        zoomGestureIdleJob?.cancel()
        if (isZooming && resolution.usingSat) {
            zoomGestureIdleJob = scope.launch {
                delay(260L)
                finishZoomGesture()
            }
        }

        _state.update {
            it.copy(
                zoomRatio = resolution.requestedRatio,
                activeLens = resolution.lensKind,
                usingSatZoom = resolution.usingSat
            )
        }

        if (sameDevice) {
            applyZoomToRepeatingRequest(resolution.effectiveDeviceZoom, resolution.usingSat, isZooming)
        } else {
            zoomSwitchJob?.cancel()
            zoomSwitchJob = scope.launch {
                // Debounce lens switch only on physical fallback to prevent rapid open/close thrashing
                delay(if (resolution.usingSat) 0L else 90L)
                openSpecificCamera(
                    resolution.cameraId,
                    preferredSessionTypeForMode(st.mode, resolution.cameraId)
                )
            }
        }
    }

    fun cycleHdrMode() {
        val next = when (_state.value.hdrMode) {
            HdrMode.OFF -> HdrMode.AUTO
            HdrMode.AUTO -> HdrMode.ON
            HdrMode.ON -> HdrMode.OFF
        }
        _state.update { it.copy(hdrMode = next) }
        pushRepeatingRequest()
    }

    fun cycleFlashMode() {
        val next = when (_state.value.flashMode) {
            FlashMode.OFF -> FlashMode.AUTO
            FlashMode.AUTO -> FlashMode.ON
            FlashMode.ON -> FlashMode.TORCH
            FlashMode.TORCH -> FlashMode.OFF
        }
        _state.update { it.copy(flashMode = next) }
        pushRepeatingRequest()
    }

    fun setPortraitFNumber(f: Float) {
        _state.update { it.copy(portraitFNumber = f.coerceIn(1.4f, 16f)) }
        pushRepeatingRequest()
    }

    fun setFilter(preset: FilterPreset) {
        _state.update { it.copy(activeFilter = preset) }
        pushRepeatingRequest()
    }

    fun setFilterIntensity(value: Float) {
        _state.update { it.copy(filterIntensity = value.coerceIn(0f, 1f)) }
    }

    fun toggleWatermark() = _state.update { it.copy(watermarkEnabled = !it.watermarkEnabled) }
    fun toggleGrid() = _state.update { it.copy(gridEnabled = !it.gridEnabled) }
    fun toggleMirrorFront() = _state.update { it.copy(mirrorFront = !it.mirrorFront) }
    fun toggleVideo4k() {
        _state.update { it.copy(video4k = !it.video4k) }
        if (_state.value.mode == CameraMode.VIDEO) openCameraForCurrentState()
    }
    fun toggleEis() {
        _state.update { it.copy(eisEnabled = !it.eisEnabled) }
        pushRepeatingRequest()
    }

    fun updateProParams(transform: (ProParams) -> ProParams) {
        _state.update { it.copy(proParams = transform(it.proParams)) }
        pushRepeatingRequest()
    }

    fun clearMessage() = _state.update { it.copy(lastCaptureMessage = null, errorMessage = null) }

    fun getProbeReport(): ProbeReport {
        val st = _state.value
        val activeSnap = linkedMapOf<String, Any?>(
            "activeMode" to st.mode.name,
            "activeCameraId" to st.activeCameraId,
            "activeSessionType" to activeSessionType,
            "zoomRatio" to st.zoomRatio,
            "usingSatZoom" to st.usingSatZoom,
            "hdrMode" to st.hdrMode.name,
            "flashMode" to st.flashMode.name,
            "eisEnabled" to st.eisEnabled,
            "video4k" to st.video4k,
            "watermarkEnabled" to st.watermarkEnabled,
            "isCapturing" to st.isCapturing,
            "isRecording" to st.isRecording,
            "hasHalSat" to st.hasHalSat,
            "hasHalBokeh" to st.hasHalBokeh,
            "hasHalQcfa" to st.hasHalQcfa,
            "experimentalLogicalMultiCam" to st.experimentalLogicalMultiCam,
            "previewAspectRatio" to st.previewAspectRatio,
            "lastAutoIso" to lastAutoIso,
            "lastAutoExposureNs" to lastAutoExposureNs
        )
        return HalCapabilityProbe.buildReport(
            context = context,
            devices = devices,
            sessionFactory = sessionFactory,
            failedLogicalCameraIds = failedLogicalCameraIds.toList(),
            activeSnapshot = activeSnap
        )
    }

    fun toggleExperimentalLogicalMultiCam() {
        val next = !_state.value.experimentalLogicalMultiCam
        val satDev = TucanaInventory.pickContinuousSatDevice(devices, isVideo = false, failedLogicalCameraIds)
        val hasSat = satDev != null || TucanaInventory.pickContinuousSatDevice(devices, isVideo = true, failedLogicalCameraIds) != null
        val maxSat = satDev?.zoomRatioMax?.coerceAtLeast(10f) ?: 50f
        _state.update {
            it.copy(
                experimentalLogicalMultiCam = next,
                maxZoomRatio = if (next && hasSat && VendorTagBridge.isReflectionAvailable) maxSat else 10f,
                zoomRatio = if (next) it.zoomRatio else it.zoomRatio.coerceAtMost(10f),
                usingSatZoom = if (next) it.usingSatZoom else false,
                satMasterCameraId = null,
                lastCaptureMessage = if (next) {
                    val label = satDev?.let { d -> "ID ${d.id}" } ?: "auto"
                    "Zoom continu SAT activé ($label · max ${maxSat.toInt()}x)"
                } else {
                    "Mode capteurs physiques stables (0/1/20/21/22/23)"
                }
            )
        }
        TucanaLogger.info("HAL", "experimentalLogicalMultiCam=$next sat=${satDev?.id ?: "none"}")
        openCameraForCurrentState()
    }

    fun resetHalProbeCache() {
        failedLogicalCameraIds.clear()
        VendorTagBridge.resetDiagnostics()
        sessionFactory.resetCache()
        cameraServerRetryCount = 0
        TucanaLogger.info("HAL", "Reset HAL probe cache and failed logical camera list")
        val satDev = TucanaInventory.pickContinuousSatDevice(devices, isVideo = false)
        val hasSat = satDev != null || TucanaInventory.pickContinuousSatDevice(devices, isVideo = true) != null
        val hasBokeh = TucanaInventory.pickLogicalBokehDevice(devices) != null
        _state.update {
            it.copy(
                hasHalSat = hasSat && VendorTagBridge.isReflectionAvailable,
                hasHalBokeh = hasBokeh && VendorTagBridge.isReflectionAvailable,
                maxZoomRatio = if (it.experimentalLogicalMultiCam && hasSat && VendorTagBridge.isReflectionAvailable) {
                    satDev?.zoomRatioMax?.coerceAtLeast(10f) ?: 50f
                } else 10f
            )
        }
        openCameraForCurrentState()
    }

    private fun preferredSessionTypeForMode(mode: CameraMode, targetCameraId: String = _state.value.activeCameraId): Int {
        if (_state.value.isFrontCamera) {
            return if (mode == CameraMode.ULTRA_108MP) SessionTypes.ULTRA_PIXEL_SELF else SessionTypes.MIUI_FRONT
        }
        val targetInfo = devices.firstOrNull { it.id == targetCameraId }
        if (targetInfo?.lensKind == LensKind.MACRO || targetCameraId == "4") {
            return SessionTypes.NORMAL
        }
        val isLogicalSat = TucanaInventory.isLogicalSatDevice(targetInfo) ||
            targetCameraId == "6" || targetCameraId == "8" || targetCameraId == "10" || targetCameraId == "11"
        val isLogicalBokeh = TucanaInventory.isLogicalBokehDevice(targetInfo) ||
            targetCameraId == "7" || targetCameraId == "9"
        val safeMiuiBack = if (sessionFactory.isPairRejected(targetCameraId, SessionTypes.MIUI_BACK)) {
            SessionTypes.NORMAL
        } else {
            SessionTypes.MIUI_BACK
        }
        return when (mode) {
            CameraMode.ULTRA_108MP -> {
                val canQcfa = targetInfo?.supportsQcfaTag == true &&
                    !sessionFactory.isPairRejected(targetCameraId, SessionTypes.QCFA)
                if (canQcfa) SessionTypes.QCFA else safeMiuiBack
            }
            CameraMode.NIGHT -> {
                if (targetCameraId == "0" && !sessionFactory.isPairRejected("0", SessionTypes.SUPER_NIGHT)) {
                    SessionTypes.SUPER_NIGHT
                } else {
                    safeMiuiBack
                }
            }
            CameraMode.VIDEO -> {
                val isVideoSat = targetInfo?.roleId == TucanaRoles.VIDEO_SAT || targetCameraId == "8"
                if (_state.value.eisEnabled && isVideoSat && !sessionFactory.isPairRejected(targetCameraId, SessionTypes.VIDEO_SUPEREIS)) {
                    SessionTypes.VIDEO_SUPEREIS
                } else {
                    SessionTypes.VIDEO
                }
            }
            CameraMode.PORTRAIT -> {
                // Only send ALGO_UP_DUAL_BOKEH on actual logical bokeh devices (role 61/63 or ID 7/9);
                // sending 36864 on camera 0 causes Broken pipe (-32) on Tucana CamX HAL.
                if (isLogicalBokeh && !sessionFactory.isPairRejected(targetCameraId, SessionTypes.ALGO_UP_DUAL_BOKEH)) {
                    SessionTypes.ALGO_UP_DUAL_BOKEH
                } else {
                    safeMiuiBack
                }
            }
            CameraMode.PHOTO, CameraMode.AI_CAM -> {
                // Logical SAT devices (180/120/60) accept ALGO_UP_SAT (36866), falling back cleanly via SafeSessionFactory
                if (isLogicalSat && !sessionFactory.isPairRejected(targetCameraId, SessionTypes.ALGO_UP_SAT)) {
                    SessionTypes.ALGO_UP_SAT
                } else {
                    safeMiuiBack
                }
            }
            else -> {
                val pref = mode.preferredSessionType
                if (pref != SessionTypes.NORMAL && sessionFactory.isPairRejected(targetCameraId, pref)) {
                    SessionTypes.NORMAL
                } else {
                    pref
                }
            }
        }
    }

    private fun pickTargetCameraId(st: CameraUiState): String {
        if (st.isFrontCamera) {
            return devices.firstOrNull { it.lensKind == LensKind.FRONT && it.isStandalone }?.id ?: "1"
        }
        if (st.mode == CameraMode.ULTRA_108MP) {
            return devices.firstOrNull { it.lensKind == LensKind.MAIN && it.isStandalone }?.id ?: "0"
        }
        if (st.mode == CameraMode.PORTRAIT) {
            if (st.experimentalLogicalMultiCam && st.hasHalBokeh) {
                TucanaInventory.pickLogicalBokehDevice(devices, failedLogicalCameraIds)?.let { return it.id }
            }
            return if (st.zoomRatio < 1.5f) {
                devices.firstOrNull { it.lensKind == LensKind.MAIN && it.isStandalone }?.id ?: "0"
            } else {
                devices.firstOrNull { it.lensKind == LensKind.TELE_2X && it.isStandalone }?.id
                    ?: devices.firstOrNull { it.lensKind == LensKind.MAIN && it.isStandalone }?.id
                    ?: "0"
            }
        }
        if (st.activeLens == LensKind.MACRO && st.mode != CameraMode.VIDEO && st.mode != CameraMode.NIGHT) {
            devices.firstOrNull { it.lensKind == LensKind.MACRO && it.isStandalone }?.let { return it.id }
        }
        val isVideo = st.mode == CameraMode.VIDEO
        val satCandidate = TucanaInventory.pickContinuousSatDevice(devices, isVideo, failedLogicalCameraIds)
        val satPossible = st.experimentalLogicalMultiCam &&
            st.hasHalSat &&
            satCandidate != null &&
            (st.mode == CameraMode.PHOTO || st.mode == CameraMode.AI_CAM || st.mode == CameraMode.VIDEO)
        return TucanaInventory.resolveZoom(
            requestedRatio = st.zoomRatio,
            devices = devices,
            preferSat = satPossible,
            satAvailable = satPossible,
            isVideo = isVideo,
            failedLogicalIds = failedLogicalCameraIds
        ).cameraId
    }

    fun openCameraForCurrentState() {
        if (devices.isEmpty()) return
        val st = _state.value
        val targetId = pickTargetCameraId(st)
        openSpecificCamera(targetId, preferredSessionTypeForMode(st.mode, targetId))
    }

    @SuppressLint("MissingPermission")
    private fun openSpecificCamera(cameraId: String, preferredSessionType: Int, forceReopen: Boolean = false) {
        val textureView = previewTextureView ?: return
        if (!textureView.isAvailable) return
        isPaused = false

        // Skip redundant teardown/reopen when the exact same sensor & session are already running
        if (!forceReopen && !openingLock.get() &&
            cameraDevice?.id == cameraId &&
            captureSession != null &&
            activeSessionType == preferredSessionType
        ) {
            return
        }

        if (openingLock.getAndSet(true)) {
            // Queue latest request instead of silently dropping rapid mode/lens switches
            pendingOpenRequest = cameraId to preferredSessionType
            TucanaLogger.info("CAMERA", "Queued open request while busy", "id=$cameraId req=$preferredSessionType")
            return
        }

        val myGen = openGeneration.incrementAndGet()
        cameraServerRetryJob?.cancel()
        frameFreezeWatchdogJob?.cancel()
        openingWatchdogJob?.cancel()
        freezeLoggedForSession = false
        // Reset previous sensor's auto exposure telemetry so diagnostics stay accurate per lens
        lastAutoIso = 0
        lastAutoExposureNs = 0L

        val devInfo = devices.firstOrNull { it.id == cameraId }
        val supportsAf = devInfo?.availableAfModes?.any { it != 0 } ?: true
        val isoMin = devInfo?.isoRange?.lower ?: 100
        val isoMax = devInfo?.isoRange?.upper ?: 3200
        val expMin = devInfo?.exposureRangeNs?.lower ?: 100_000L
        val expMax = devInfo?.exposureRangeNs?.upper ?: 32_000_000_000L
        val minFocus = devInfo?.minFocusDistance ?: 0f
        _state.update {
            it.copy(
                activeCameraId = cameraId,
                activeLens = devInfo?.lensKind ?: it.activeLens,
                activeSensorSupportsRaw = devInfo?.supportsRaw == true,
                activeSensorSupportsAf = supportsAf,
                activeSensorIsoMin = isoMin,
                activeSensorIsoMax = isoMax.coerceAtLeast(isoMin + 1),
                activeSensorExposureMinNs = expMin.coerceAtLeast(1_000L),
                activeSensorExposureMaxNs = expMax.coerceAtLeast(expMin + 1_000L),
                activeSensorMinFocusDistance = minFocus,
                proParams = it.proParams.copy(
                    captureRaw = it.proParams.captureRaw && (devInfo?.supportsRaw == true),
                    autoFocus = if (!supportsAf || minFocus <= 0f) true else it.proParams.autoFocus
                ),
                errorMessage = null
            )
        }

        fun drainPendingOpen() {
            openingWatchdogJob?.cancel()
            val next = pendingOpenRequest
            pendingOpenRequest = null
            if (next != null && !isPaused) {
                scope.launch { openSpecificCamera(next.first, next.second) }
            }
        }

        // Safety watchdog: never allow openingLock to remain permanently stuck if CamX hangs silently
        openingWatchdogJob = scope.launch {
            delay(4500L)
            if (openingLock.get() && openGeneration.get() == myGen) {
                TucanaLogger.warn("CAMERA", "openingLock watchdog expired for ID $cameraId", "req=$preferredSessionType")
                openingLock.set(false)
                drainPendingOpen()
            }
        }

        val hadActiveDevice = cameraDevice != null
        postBg {
            if (isPaused || openGeneration.get() != myGen) {
                openingLock.set(false)
                drainPendingOpen()
                return@postBg
            }
            closeSessionAndDeviceInternal()
            TucanaLogger.info("CAMERA", "Opening ID $cameraId", "mode=${_state.value.mode.name} req=$preferredSessionType")
            val launchOpen = {
                if (isPaused || openGeneration.get() != myGen || pendingOpenRequest != null) {
                    openingLock.set(false)
                    drainPendingOpen()
                } else {
                    try {
                        cameraManager.openCamera(
                            cameraId,
                            object : CameraDevice.StateCallback() {
                                override fun onOpened(device: CameraDevice) {
                                    openingLock.set(false)
                                    openingWatchdogJob?.cancel()
                                    cameraServerRetryCount = 0
                                    if (isPaused || openGeneration.get() != myGen || pendingOpenRequest != null) {
                                        runCatching { device.close() }
                                        drainPendingOpen()
                                        return
                                    }
                                    cameraDevice = device
                                    TucanaLogger.info("CAMERA", "Opened ID ${device.id}")
                                    createPreviewSession(device, preferredSessionType)
                                }

                                override fun onDisconnected(device: CameraDevice) {
                                    openingLock.set(false)
                                    openingWatchdogJob?.cancel()
                                    TucanaLogger.warn("CAMERA", "Disconnected ID ${device.id}")
                                    runCatching { device.close() }
                                    if (cameraDevice === device) {
                                        cameraDevice = null
                                        captureSession = null
                                        activeSessionType = SessionTypes.NORMAL
                                    }
                                    drainPendingOpen()
                                }

                                override fun onError(device: CameraDevice, error: Int) {
                                    openingLock.set(false)
                                    openingWatchdogJob?.cancel()
                                    val failedSession = if (activeSessionType != SessionTypes.NORMAL) activeSessionType else preferredSessionType
                                    TucanaLogger.error("CAMERA", "CameraDevice.onError ID ${device.id}", "code=$error session=$failedSession")
                                    runCatching { device.close() }
                                    if (cameraDevice === device) {
                                        cameraDevice = null
                                        captureSession = null
                                        activeSessionType = SessionTypes.NORMAL
                                    }
                                    val fatalHalError = error == CameraDevice.StateCallback.ERROR_CAMERA_DEVICE ||
                                        error == CameraDevice.StateCallback.ERROR_CAMERA_SERVICE
                                    if (fatalHalError && failedSession != SessionTypes.NORMAL) {
                                        sessionFactory.markPairRejected(device.id, failedSession, "CameraDevice.onError code=$error")
                                        _state.update {
                                            it.copy(
                                                errorMessage = null,
                                                lastCaptureMessage = "Protection HAL : session $failedSession désactivée sur ID ${device.id} (repli sûr)"
                                            )
                                        }
                                        if (pendingOpenRequest != null) {
                                            drainPendingOpen()
                                        } else if (!isPaused) {
                                            cameraServerRetryJob?.cancel()
                                            cameraServerRetryJob = scope.launch {
                                                delay(1400L)
                                                openSpecificCamera(device.id, SessionTypes.NORMAL, forceReopen = true)
                                            }
                                        }
                                        return
                                    }
                                    _state.update { it.copy(errorMessage = "Erreur Camera2 (#$error) sur ID $cameraId") }
                                    drainPendingOpen()
                                }
                            },
                            backgroundHandler
                        )
                    } catch (t: Throwable) {
                        openingLock.set(false)
                        openingWatchdogJob?.cancel()
                        val msg = t.message ?: ""
                        val isServiceRestarting = t is IllegalArgumentException &&
                            (msg.contains("unknown device", ignoreCase = true) ||
                                msg.contains("No such file or directory", ignoreCase = true))
                        TucanaLogger.error("CAMERA", "openCamera threw for ID $cameraId", "", t)
                        if (isServiceRestarting && cameraServerRetryCount < 3 && !isPaused) {
                            val attempt = ++cameraServerRetryCount
                            _state.update { it.copy(errorMessage = "Redémarrage du service caméra… tentative $attempt/3") }
                            cameraServerRetryJob?.cancel()
                            cameraServerRetryJob = scope.launch {
                                delay(1200L * attempt)
                                openSpecificCamera(cameraId, preferredSessionType, forceReopen = true)
                            }
                        } else {
                            _state.update { it.copy(errorMessage = "Ouverture impossible: ${t.message}") }
                            drainPendingOpen()
                        }
                    }
                }
            }
            if (hadActiveDevice) {
                backgroundHandler?.postDelayed({ launchOpen() }, 90L)
            } else {
                launchOpen()
            }
        }
    }

    private fun createPreviewSession(
        device: CameraDevice,
        preferredSessionType: Int,
        forceStandardJpeg: Boolean = false
    ) {
        val texture = previewTextureView?.surfaceTexture ?: return
        val devInfo = devices.firstOrNull { it.id == device.id }
        val isVideo = _state.value.mode == CameraMode.VIDEO
        val previewSize = choosePreviewSize(devInfo, isVideo = isVideo)
        // Camera sensor outputs landscape buffer (e.g. 1440x1080 or 1920x1080) rotated 90° in portrait
        val portraitAspect = (previewSize.height.toFloat() / previewSize.width.toFloat()).coerceIn(0.45f, 1.0f)
        _state.update { it.copy(previewAspectRatio = portraitAspect) }
        texture.setDefaultBufferSize(previewSize.width, previewSize.height)
        previewSurface?.release()
        previewSurface = Surface(texture)

        val fallbackJpeg = devInfo?.maxJpegSize ?: Size(4000, 3000)
        val qcfaAllowed = preferredSessionType == SessionTypes.QCFA &&
            devInfo?.supportsQcfaTag == true &&
            !sessionFactory.isPairRejected(device.id, SessionTypes.QCFA)
        val jpegSize = if (!forceStandardJpeg && _state.value.mode == CameraMode.ULTRA_108MP && qcfaAllowed) {
            devInfo?.qcfaMaxJpegSize ?: devInfo?.xiaomiMaxJpegSize ?: fallbackJpeg
        } else {
            fallbackJpeg
        }
        val usingExtendedJpeg = jpegSize.width != fallbackJpeg.width || jpegSize.height != fallbackJpeg.height
        val isUltraSize = jpegSize.width.toLong() * jpegSize.height.toLong() > 40_000_000L
        val jpegMaxImages = if (isUltraSize) 2 else 4

        jpegReader?.close()
        jpegReader = runCatching {
            ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, jpegMaxImages)
        }.onFailure { t ->
            TucanaLogger.warn("IMAGE", "jpegReader extended size failed, falling back", "${jpegSize.width}x${jpegSize.height}: ${t.message}")
        }.getOrElse {
            ImageReader.newInstance(fallbackJpeg.width, fallbackJpeg.height, ImageFormat.JPEG, 4)
        }.apply {
            setOnImageAvailableListener({ reader ->
                val image = runCatching { reader.acquireNextImage() }.getOrNull() ?: return@setOnImageAvailableListener
                try {
                    if (image.planes.isEmpty()) return@setOnImageAvailableListener
                    val buf = image.planes[0].buffer
                    val bytes = ByteArray(buf.remaining())
                    buf.get(bytes)
                    val w = image.width
                    val h = image.height
                    handleCapturedJpeg(bytes, w, h)
                } catch (t: Throwable) {
                    TucanaLogger.error("CAPTURE", "JPEG callback failed", "", t)
                    finishCaptureWithError("Erreur lecture JPEG: ${t.message}")
                } finally {
                    runCatching { image.close() }
                }
            }, backgroundHandler)
        }

        val pSurface = previewSurface ?: return
        val jSurface = jpegReader?.surface ?: return
        val surfaces = mutableListOf(pSurface, jSurface)
        if (_state.value.mode == CameraMode.PRO && devInfo?.supportsRaw == true && _state.value.proParams.captureRaw) {
            val rawSize = chooseRawSize(devInfo) ?: devInfo.pixelArraySize
            runCatching { rawReader?.close() }
            rawReader = null
            runCatching {
                ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 2).apply {
                    setOnImageAvailableListener({ reader ->
                        val image = runCatching { reader.acquireNextImage() }.getOrNull() ?: return@setOnImageAvailableListener
                        try {
                            saveRawDng(device.id, image)
                        } catch (t: Throwable) {
                            TucanaLogger.error("RAW", "RAW callback failed", "id=${device.id}", t)
                        } finally {
                            runCatching { image.close() }
                        }
                    }, backgroundHandler)
                }
            }.onFailure { t ->
                TucanaLogger.error("RAW", "Failed to create RAW ImageReader", "${rawSize.width}x${rawSize.height}", t)
            }.getOrNull()?.let { reader ->
                rawReader = reader
                surfaces.add(reader.surface)
            }
        } else {
            runCatching { rawReader?.close() }
            rawReader = null
        }

        sessionFactory.createSessionSafe(
            device = device,
            modeName = _state.value.mode.name,
            preferredSessionType = preferredSessionType,
            surfaces = surfaces,
            executor = bgExecutor,
            onConfigured = { session, actualType ->
                captureSession = session
                activeSessionType = actualType
                val label = if (actualType == SessionTypes.NORMAL) {
                    "Camera2 Public"
                } else {
                    "HAL session $actualType"
                }
                val sizeTag = if (usingExtendedJpeg && !forceStandardJpeg) " · ${jpegSize.width}×${jpegSize.height}" else ""
                _state.update { it.copy(activePipelineLabel = "$label$sizeTag") }
                startRepeatingPreview(device, session)
            },
            onFailed = { reason ->
                if (usingExtendedJpeg && !forceStandardJpeg && cameraDevice === device &&
                    !reason.contains("CAMERA_DISCONNECTED", ignoreCase = true) &&
                    !reason.contains("CAMERA_ERROR", ignoreCase = true)
                ) {
                    createPreviewSession(device, preferredSessionType, forceStandardJpeg = true)
                    return@createSessionSafe
                }

                // If a logical multi-camera device (6 PHOTO_SAT, 7 BOKEH, 8 VIDEO_SAT, etc.) fails
                // even on NORMAL session, fall back automatically to the matching standalone physical lens!
                if (devInfo != null && !devInfo.isStandalone) {
                    failedLogicalCameraIds.add(devInfo.id)
                    sessionFactory.markLogicalCameraFailed(devInfo.id)
                    val st = _state.value
                    val fallbackZoom = TucanaInventory.resolveZoom(
                        requestedRatio = st.zoomRatio.coerceAtMost(TucanaInventory.ZOOM_PUBLIC_MAX),
                        devices = devices,
                        preferSat = false,
                        satAvailable = false,
                        isVideo = st.mode == CameraMode.VIDEO
                    )
                    val fallbackId = if (st.mode == CameraMode.PORTRAIT) {
                        devices.firstOrNull { it.lensKind == LensKind.TELE_2X && it.isStandalone }?.id ?: "0"
                    } else {
                        fallbackZoom.cameraId
                    }
                    val noSatLeft = TucanaInventory.pickContinuousSatDevice(devices, isVideo = false, failedLogicalCameraIds) == null &&
                        TucanaInventory.pickContinuousSatDevice(devices, isVideo = true, failedLogicalCameraIds) == null
                    _state.update {
                        it.copy(
                            usingSatZoom = false,
                            satMasterCameraId = null,
                            hasHalSat = if (noSatLeft) false else it.hasHalSat,
                            maxZoomRatio = if (noSatLeft) 10f else it.maxZoomRatio,
                            zoomRatio = it.zoomRatio.coerceAtMost(10f),
                            errorMessage = null,
                            lastCaptureMessage = "Repli auto → capteur physique ID $fallbackId (ID ${devInfo.id} refusé)"
                        )
                    }
                    scope.launch {
                        delay(120L)
                        openSpecificCamera(fallbackId, preferredSessionTypeForMode(st.mode, fallbackId))
                    }
                    return@createSessionSafe
                }

                _state.update { it.copy(errorMessage = reason) }
                if (preferredSessionType != SessionTypes.NORMAL &&
                    (reason.contains("Broken pipe", ignoreCase = true) || reason.contains("CAMERA_DISCONNECTED", ignoreCase = true))
                ) {
                    scope.launch {
                        delay(250L)
                        openSpecificCamera(device.id, SessionTypes.NORMAL)
                    }
                }
            }
        )
    }

    private fun startRepeatingPreview(device: CameraDevice, session: CameraCaptureSession) {
        val surface = previewSurface ?: return
        val template = if (_state.value.mode == CameraMode.VIDEO) {
            CameraDevice.TEMPLATE_RECORD
        } else {
            CameraDevice.TEMPLATE_PREVIEW
        }
        runCatching {
            val b = device.createCaptureRequest(template)
            b.addTarget(surface)
            previewBuilder = b
            applyAllSettingsToBuilder(b, forCapture = false)
            session.setRepeatingRequest(b.build(), captureCallback, backgroundHandler)
            lastFrameAtMs = System.currentTimeMillis()
            freezeLoggedForSession = false
            startFrameFreezeWatchdog(device.id, activeSessionType)
        }.onFailure { err ->
            _state.update { it.copy(errorMessage = "Aperçu interrompu: ${err.message}") }
        }
    }

    private fun startFrameFreezeWatchdog(cameraId: String, sessionType: Int) {
        frameFreezeWatchdogJob?.cancel()
        frameFreezeWatchdogJob = scope.launch {
            while (!isPaused && captureSession != null) {
                delay(2000L)
                val st = _state.value
                val silentMs = System.currentTimeMillis() - lastFrameAtMs
                if (silentMs > 5000L && !st.isCapturing && !isPaused && !freezeLoggedForSession) {
                    freezeLoggedForSession = true
                    TucanaLogger.warn(
                        "FREEZE",
                        "No preview frame for ${silentMs}ms on ID $cameraId",
                        "mode=${st.mode.name} session=$sessionType iso=$lastAutoIso expNs=$lastAutoExposureNs"
                    )
                    if (sessionType != SessionTypes.NORMAL && cameraDevice?.id == cameraId) {
                        sessionFactory.markPairRejected(cameraId, sessionType, "FREEZE ${silentMs}ms")
                        _state.update {
                            it.copy(
                                errorMessage = null,
                                lastCaptureMessage = "Repli auto → mode sûr sur ID $cameraId (aperçu figé)"
                            )
                        }
                        openSpecificCamera(cameraId, SessionTypes.NORMAL, forceReopen = true)
                        return@launch
                    }
                }
            }
        }
    }

    private fun pushRepeatingRequest() {
        postBg {
            val session = captureSession ?: return@postBg
            val b = previewBuilder ?: return@postBg
            runCatching {
                applyAllSettingsToBuilder(b, forCapture = false)
                session.setRepeatingRequest(b.build(), captureCallback, backgroundHandler)
            }
        }
    }

    private fun applyZoomToRepeatingRequest(zoomRatio: Float, usingSat: Boolean, isZooming: Boolean) {
        postBg {
            val b = previewBuilder ?: return@postBg
            val session = captureSession ?: return@postBg
            val info = devices.firstOrNull { it.id == cameraDevice?.id }
            runCatching {
                if (usingSat) {
                    applySatZoomTags(b, zoomRatio, info, isZooming = isZooming, forCapture = false)
                } else {
                    applyDigitalZoom(b, zoomRatio)
                }
                session.setRepeatingRequest(b.build(), captureCallback, backgroundHandler)
            }
        }
    }

    /**
     * Exact MiuiCamera SAT continuous zoom request sequence (§3.4, §4.1, §6.1, §8.2):
     * 1. xiaomi.sat.targetzoom (Float) FIRST
     * 2. CONTROL_ZOOM_RATIO clamped to device range (SDK >= 30)
     * 3. SCALER_CROP_REGION computed unclamped so ratio < 1.0 (e.g. 0.6x) triggers UW switch
     * 4. Byte vendor tags (1/0): satIsZooming, smoothTransition.enabled, smoothTransition.fallback
     * 5. ExtendedMaxZoom (Float) & capturefusion.isFusionOn (Byte, capture only)
     */
    private fun applySatZoomTags(
        b: CaptureRequest.Builder,
        zoomRatio: Float,
        info: CamDeviceInfo?,
        isZooming: Boolean,
        forCapture: Boolean
    ) {
        // 1. targetZoom FIRST (boxed Float class required by CaptureRequest.Key)
        VendorTagBridge.setReq(b, VendorTagBridge.Tags.SAT_TARGET_ZOOM, Float::class.javaObjectType, zoomRatio)

        // 2. Standard API 30+ CONTROL_ZOOM_RATIO (clamped to range [1.0, 50.0])
        if (info != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                b.set(
                    CaptureRequest.CONTROL_ZOOM_RATIO,
                    zoomRatio.coerceIn(info.zoomRatioMin, info.zoomRatioMax)
                )
            }
        }

        // 3. Unclamped SCALER_CROP_REGION — critical on tucana where range starts at 1.0 & isZoomRatioSupported=false
        if (info != null && info.activeArrayRect.width() > 0 && info.activeArrayRect.height() > 0) {
            val crop = TucanaInventory.toCropRegion(zoomRatio, info.activeArrayRect)
            runCatching { b.set(CaptureRequest.SCALER_CROP_REGION, crop) }
        }

        // 4. Exact Byte tags (NOT Boolean!) matching live CamX HAL definitions
        val zoomingByte: Byte = if (isZooming && !forCapture) 1 else 0
        VendorTagBridge.setReq(b, VendorTagBridge.Tags.SAT_IS_ZOOMING, Byte::class.javaObjectType, zoomingByte)
        VendorTagBridge.setReq(b, VendorTagBridge.Tags.ST_ENABLED, Byte::class.javaObjectType, 1.toByte())
        VendorTagBridge.setReq(b, VendorTagBridge.Tags.ST_FALLBACK, Byte::class.javaObjectType, 1.toByte())
        if (info != null) {
            VendorTagBridge.setReq(b, VendorTagBridge.Tags.EXTENDED_MAX_ZOOM, Float::class.javaObjectType, info.zoomRatioMax)
        }

        // 5. Fusion tag only on still capture
        if (forCapture) {
            VendorTagBridge.setReq(b, VendorTagBridge.Tags.SAT_FUSION_ON, Byte::class.javaObjectType, 1.toByte())
        }
    }

    private fun applyDigitalZoom(b: CaptureRequest.Builder, zoom: Float) {
        val info = devices.firstOrNull { it.id == cameraDevice?.id } ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val safeRatio = zoom.coerceIn(info.zoomRatioMin, info.zoomRatioMax)
            val applied = runCatching {
                b.set(CaptureRequest.CONTROL_ZOOM_RATIO, safeRatio)
                true
            }.getOrDefault(false)
            if (applied) return
        }
        val safeZoom = zoom.coerceIn(1.0f, info.maxDigitalZoom)
        val active = info.activeArrayRect
        val cropW = (active.width() / safeZoom).toInt().coerceAtLeast(64)
        val cropH = (active.height() / safeZoom).toInt().coerceAtLeast(64)
        val left = active.left + (active.width() - cropW) / 2
        val top = active.top + (active.height() - cropH) / 2
        b.set(CaptureRequest.SCALER_CROP_REGION, Rect(left, top, left + cropW, top + cropH))
    }

    private fun pickBestAfMode(devInfo: CamDeviceInfo?, desired: Int): Int {
        val available = devInfo?.availableAfModes.orEmpty()
        if (available.isEmpty()) return desired
        if (desired in available) return desired
        if (CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE in available) return CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
        if (CaptureRequest.CONTROL_AF_MODE_AUTO in available) return CaptureRequest.CONTROL_AF_MODE_AUTO
        return CaptureRequest.CONTROL_AF_MODE_OFF
    }

    private fun applyAllSettingsToBuilder(b: CaptureRequest.Builder, forCapture: Boolean) {
        val st = _state.value
        val devInfo = devices.firstOrNull { it.id == cameraDevice?.id }

        // Zoom
        if (st.usingSatZoom) {
            applySatZoomTags(
                b = b,
                zoomRatio = st.zoomRatio,
                info = devInfo,
                isZooming = !forCapture && isZoomGestureActive,
                forCapture = forCapture
            )
        } else {
            val eff = if (st.isFrontCamera || st.activeLens == LensKind.MACRO) st.zoomRatio else {
                TucanaInventory.resolveZoom(st.zoomRatio, devices, false, false, st.mode == CameraMode.VIDEO, failedLogicalCameraIds).effectiveDeviceZoom
            }
            applyDigitalZoom(b, eff)
        }

        // Hardware OIS (confirmed on both ID 0 Main and ID 5 Tele 5x)
        if (devInfo?.hasOis == true) {
            runCatching {
                b.set(
                    CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                    CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON
                )
            }
        }

        // Standard 3A & Pro Mode
        if (st.mode == CameraMode.PRO) {
            val p = st.proParams
            val sensorIsoMin = devInfo?.isoRange?.lower ?: 100
            val sensorExpMin = devInfo?.exposureRangeNs?.lower ?: 100_000L
            b.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            if (!p.autoIso || !p.autoShutter) {
                b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                val targetIso = if (p.autoIso) lastAutoIso.coerceAtLeast(sensorIsoMin) else p.iso
                val targetExp = if (p.autoShutter) lastAutoExposureNs.coerceAtLeast(sensorExpMin) else p.shutterNs
                val isoClamped = devInfo?.isoRange?.let { targetIso.coerceIn(it.lower, it.upper) } ?: targetIso
                val expClamped = devInfo?.exposureRangeNs?.let { targetExp.coerceIn(it.lower, it.upper) } ?: targetExp
                b.set(CaptureRequest.SENSOR_SENSITIVITY, isoClamped)
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, expClamped)
            } else {
                b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, clampEv(devInfo, p.evStep))
            }
            val canManualFocus = (devInfo?.minFocusDistance ?: 0f) > 0f &&
                (devInfo?.availableAfModes?.any { it != 0 } ?: true)
            if (p.autoFocus || !canManualFocus) {
                b.set(
                    CaptureRequest.CONTROL_AF_MODE,
                    pickBestAfMode(devInfo, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                )
            } else {
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                val maxDist = devInfo?.minFocusDistance ?: 10f
                b.set(CaptureRequest.LENS_FOCUS_DISTANCE, p.focusDistance.coerceIn(0f, maxDist))
            }
            if (p.autoWb) {
                b.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
            } else {
                b.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
                b.set(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
                b.set(CaptureRequest.COLOR_CORRECTION_GAINS, ImageProcessingEngine.kelvinToRggb(p.wbKelvin))
                VendorTagBridge.setReq(b, VendorTagBridge.Tags.PRO_CUSTOM_WB_CCT, Int::class.java, p.wbKelvin)
            }
        } else {
            b.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            val desiredAf = if (st.mode == CameraMode.VIDEO) {
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
            } else {
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            }
            b.set(CaptureRequest.CONTROL_AF_MODE, pickBestAfMode(devInfo, desiredAf))
            b.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
            applyFlashMode(b, st, devInfo, forCapture)
        }

        // EIS on Video
        if (st.mode == CameraMode.VIDEO) {
            b.set(
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                if (st.eisEnabled) CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
                else CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF
            )
        }

        // Optional HAL Vendor Tags (safe no-op if blocked or unsupported)
        when (st.mode) {
            CameraMode.ULTRA_108MP -> {
                // Only signal remosaic on still capture; sending remosaic/superResolution on preview
                // triggers CamX code=4 / cameraserver crash on SM7150 tucana Android 16 port.
                if (forCapture && activeSessionType == SessionTypes.QCFA) {
                    VendorTagBridge.setReq(b, VendorTagBridge.Tags.REMOSAIC_ENABLED, Boolean::class.java, true)
                }
            }
            CameraMode.PORTRAIT -> {
                // Only send Xiaomi bokeh vendor tags on actual logical bokeh devices (7/9);
                // physical lenses (0/2/5) use software bokeh.
                if (devInfo != null && !devInfo.isStandalone) {
                    VendorTagBridge.setReq(b, VendorTagBridge.Tags.BOKEH_SINGLE_ENABLED, Boolean::class.java, true)
                    VendorTagBridge.setReq(b, VendorTagBridge.Tags.BOKEH_DUAL_ENABLED, Boolean::class.java, !st.isFrontCamera)
                    VendorTagBridge.setReq(
                        b,
                        VendorTagBridge.Tags.BOKEH_F_NUMBER,
                        String::class.java,
                        String.format(Locale.US, "%.1f", st.portraitFNumber)
                    )
                    VendorTagBridge.setReq(b, VendorTagBridge.Tags.BOKEH_HDR_ENABLED, Boolean::class.java, st.hdrMode != HdrMode.OFF)
                }
            }
            CameraMode.NIGHT -> {
                if (forCapture) {
                    VendorTagBridge.setReq(b, VendorTagBridge.Tags.SUPER_NIGHT_ENABLED, Boolean::class.java, true)
                    VendorTagBridge.setReq(b, VendorTagBridge.Tags.MFNR_ENABLED, Boolean::class.java, true)
                    VendorTagBridge.setReq(b, VendorTagBridge.Tags.HHT_ENABLED, Boolean::class.java, true)
                }
            }
            CameraMode.AI_CAM -> {
                VendorTagBridge.setReq(b, VendorTagBridge.Tags.AI_SCENE_ENABLED, Boolean::class.java, true)
                VendorTagBridge.setReq(b, VendorTagBridge.Tags.COLOR_ENHANCE_ENABLED, Boolean::class.java, true)
                if (st.zoomRatio >= 15f) {
                    VendorTagBridge.setReq(b, VendorTagBridge.Tags.AI_MOON_EFFECT, Boolean::class.java, true)
                }
            }
            CameraMode.FILTERS -> {
                VendorTagBridge.setReq(b, VendorTagBridge.Tags.COLOR_ENHANCE_ENABLED, Boolean::class.java, st.activeFilter != FilterPreset.NATURAL)
            }
            else -> Unit
        }

        if (st.hdrMode != HdrMode.OFF && st.mode != CameraMode.ULTRA_108MP) {
            VendorTagBridge.setReq(b, VendorTagBridge.Tags.HDR_CHECKER_ENABLED, Boolean::class.java, true)
            VendorTagBridge.setReq(b, VendorTagBridge.Tags.HDR_ENABLED, Boolean::class.java, st.hdrMode == HdrMode.ON)
        }
        if (st.activeLens == LensKind.ULTRA_WIDE) {
            VendorTagBridge.setReq(b, VendorTagBridge.Tags.UW_DISTORTION_ENABLE, Boolean::class.java, true)
        }
        if (st.isFrontCamera) {
            VendorTagBridge.setReq(b, VendorTagBridge.Tags.FRONT_MIRROR, Boolean::class.java, st.mirrorFront)
        }
    }

    private fun applyFlashMode(
        b: CaptureRequest.Builder,
        st: CameraUiState,
        devInfo: CamDeviceInfo?,
        forCapture: Boolean
    ) {
        if (st.isFrontCamera || devInfo?.hasFlash != true) {
            b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            b.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            return
        }
        when (st.flashMode) {
            FlashMode.OFF -> {
                b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                b.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            }
            FlashMode.AUTO -> {
                b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH)
            }
            FlashMode.ON -> {
                b.set(
                    CaptureRequest.CONTROL_AE_MODE,
                    if (forCapture) CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH else CaptureRequest.CONTROL_AE_MODE_ON
                )
            }
            FlashMode.TORCH -> {
                b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                b.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
            }
        }
    }

    private fun clampEv(info: CamDeviceInfo?, ev: Int): Int {
        val r = info?.aeCompRange ?: return ev.coerceIn(-4, 4)
        return ev.coerceIn(r.lower, r.upper)
    }

    private fun finishCaptureWithError(msg: String) {
        captureWatchdogJob?.cancel()
        synchronized(bracketLock) {
            pendingBracketFrames.forEach { runCatching { it.recycle() } }
            pendingBracketFrames.clear()
            expectedBracketCount = 0
        }
        _state.update {
            it.copy(isCapturing = false, screenLightActive = false, errorMessage = msg)
        }
    }

    private fun computeJpegOrientation(devInfo: CamDeviceInfo?, isFront: Boolean): Int {
        val rotation = runCatching { previewTextureView?.display?.rotation }.getOrNull() ?: Surface.ROTATION_0
        val deviceDegrees = when (rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        val sensorOrientation = devInfo?.sensorOrientation ?: if (isFront) 270 else 90
        return if (isFront) {
            (sensorOrientation + deviceDegrees) % 360
        } else {
            (sensorOrientation - deviceDegrees + 360) % 360
        }
    }

    fun capturePhoto() {
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        val jpegSurface = jpegReader?.surface ?: return
        val devInfo = devices.firstOrNull { it.id == device.id }
        val st = _state.value
        if (st.isCapturing) return

        scope.launch {
            lastCaptureStartedMs = System.currentTimeMillis()
            _state.update { it.copy(isCapturing = true, lastCaptureMessage = null, errorMessage = null) }
            val timeoutMs = if (st.mode == CameraMode.ULTRA_108MP || st.mode == CameraMode.NIGHT) 30_000L else 15_000L
            captureWatchdogJob?.cancel()
            captureWatchdogJob = scope.launch {
                delay(timeoutMs)
                if (_state.value.isCapturing) {
                    TucanaLogger.error("CAPTURE", "Capture watchdog timeout (${timeoutMs}ms)", "mode=${st.mode.name} id=${device.id} session=$activeSessionType")
                    finishCaptureWithError("Capture expirée (HAL trop lente ou trame perdue)")
                }
            }

            // Front camera screen-light fallback when flash ON
            if (st.isFrontCamera && st.flashMode == FlashMode.ON) {
                _state.update { it.copy(screenLightActive = true) }
                delay(280L)
            }

            if (cameraDevice !== device || captureSession !== session) {
                TucanaLogger.warn("CAPTURE", "Camera/session changed before capture dispatch")
                finishCaptureWithError("Caméra modifiée pendant la capture")
                return@launch
            }

            try {
                val jpegOrientation = computeJpegOrientation(devInfo, st.isFrontCamera)
                val useSoftwareBracket = activeSessionType == SessionTypes.NORMAL &&
                    (st.mode == CameraMode.NIGHT || (st.hdrMode == HdrMode.ON && st.mode != CameraMode.PRO))

                if (useSoftwareBracket) {
                    val rawOffsets = if (st.mode == CameraMode.NIGHT) listOf(0, 2, 4) else listOf(-4, 0, 4)
                    val evOffsets = rawOffsets.map { clampEv(devInfo, it) }
                    synchronized(bracketLock) {
                        pendingBracketFrames.forEach { runCatching { it.recycle() } }
                        pendingBracketFrames.clear()
                        expectedBracketCount = evOffsets.size
                        bracketIsNight = st.mode == CameraMode.NIGHT
                    }
                    val requests = evOffsets.map { ev ->
                        device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                            addTarget(jpegSurface)
                            set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation)
                            applyAllSettingsToBuilder(this, forCapture = true)
                            set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, ev)
                        }.build()
                    }
                    TucanaLogger.info("CAPTURE", "Starting burst capture", "mode=${st.mode.name} id=${device.id} ev=$evOffsets orient=$jpegOrientation")
                    session.captureBurst(requests, captureCallback, backgroundHandler)
                } else {
                    synchronized(bracketLock) { expectedBracketCount = 0 }
                    val b = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                        addTarget(jpegSurface)
                        set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation)
                        val activeSupportsRaw = devInfo?.supportsRaw == true
                        if (st.mode == CameraMode.PRO && st.proParams.captureRaw && activeSupportsRaw) {
                            rawReader?.surface?.let { addTarget(it) }
                        }
                        applyAllSettingsToBuilder(this, forCapture = true)
                    }
                    TucanaLogger.info("CAPTURE", "Starting still capture", "mode=${st.mode.name} id=${device.id} session=$activeSessionType orient=$jpegOrientation raw=${st.mode == CameraMode.PRO && st.proParams.captureRaw}")
                    session.capture(b.build(), captureCallback, backgroundHandler)
                }
            } catch (t: Throwable) {
                TucanaLogger.error("CAPTURE", "session.capture threw", "mode=${st.mode.name} id=${device.id}", t)
                finishCaptureWithError("Capture échouée: ${t.message}")
            }
        }
    }

    private fun handleCapturedJpeg(bytes: ByteArray, imgW: Int, imgH: Int) {
        val st = _state.value
        val elapsedMs = if (lastCaptureStartedMs > 0L) System.currentTimeMillis() - lastCaptureStartedMs else -1L
        val isBracket = synchronized(bracketLock) { expectedBracketCount > 0 }
        val needsSoftwareBokeh = st.mode == CameraMode.PORTRAIT && activeSessionType == SessionTypes.NORMAL
        val needsFilter = st.mode == CameraMode.FILTERS || st.activeFilter != FilterPreset.NATURAL
        val needsAiAdjust = st.mode == CameraMode.AI_CAM && st.aiScene != null && st.aiScene.source == "App"
        val isUltraRes = imgW.toLong() * imgH.toLong() > 40_000_000L

        // Fast OOM-safe path: save raw HAL JPEG directly (preserves full 108 MP, EXIF & 0 MB Bitmap decode!)
        if (!isBracket && !needsSoftwareBokeh && !needsFilter && !needsAiAdjust && (!st.watermarkEnabled || isUltraRes)) {
            captureWatchdogJob?.cancel()
            val savedName = saveJpegToMediaStore(bytes, st.mode.name)
            val note = if (isUltraRes && st.watermarkEnabled) " (filigrane ignoré en 108 MP)" else ""
            TucanaLogger.info(
                "CAPTURE",
                "Direct JPEG saved: ${imgW}x${imgH} (${bytes.size / 1024} KB)",
                "mode=${st.mode.name} session=$activeSessionType ${elapsedMs}ms file=$savedName"
            )
            _state.update {
                it.copy(
                    isCapturing = false,
                    screenLightActive = false,
                    lastCaptureMessage = if (savedName != null) {
                        "Enregistré · ${st.mode.label} · ${imgW}×${imgH}$note"
                    } else {
                        "Erreur d'écriture MediaStore"
                    }
                )
            }
            return
        }

        val decoded = ImageProcessingEngine.decodeAndOrient(
            bytes,
            mirrorHorizontal = st.isFrontCamera && st.mirrorFront,
            maxPixels = if (isUltraRes) 24_000_000L else 32_000_000L
        ) ?: run {
            TucanaLogger.error("CAPTURE", "JPEG decode failed, attempting direct save", "${imgW}x${imgH} ${bytes.size}B")
            val fallbackSave = saveJpegToMediaStore(bytes, st.mode.name)
            captureWatchdogJob?.cancel()
            _state.update {
                it.copy(
                    isCapturing = false,
                    screenLightActive = false,
                    lastCaptureMessage = if (fallbackSave != null) "Enregistré brut (${imgW}×${imgH})" else null,
                    errorMessage = if (fallbackSave == null) "Décodage et sauvegarde JPEG impossibles" else null
                )
            }
            return
        }

        if (isBracket) {
            var liftNight = false
            val batch: List<Bitmap> = synchronized(bracketLock) {
                pendingBracketFrames.add(decoded)
                if (pendingBracketFrames.size < expectedBracketCount) {
                    return
                }
                val frames = pendingBracketFrames.toList()
                pendingBracketFrames.clear()
                expectedBracketCount = 0
                liftNight = bracketIsNight
                frames
            }
            val fused = ImageProcessingEngine.fuseFrames(batch, liftShadows = liftNight)
            batch.forEach { if (it !== fused) runCatching { it.recycle() } }
            finalizeAndSave(fused, st, if (liftNight) "Nuit multi-images" else "HDR bracketing", elapsedMs)
            return
        }

        finalizeAndSave(decoded, st, st.mode.label, elapsedMs)
    }

    private fun finalizeAndSave(bitmap: Bitmap, st: CameraUiState, pipelineTag: String, elapsedMs: Long) {
        captureWatchdogJob?.cancel()
        var current = bitmap
        if (st.mode == CameraMode.PORTRAIT && activeSessionType == SessionTypes.NORMAL) {
            val bokeh = ImageProcessingEngine.applySoftwareBokeh(current, st.portraitFNumber)
            if (bokeh !== current) runCatching { current.recycle() }
            current = bokeh
        }
        if (st.mode == CameraMode.FILTERS || st.activeFilter != FilterPreset.NATURAL) {
            val filtered = ImageProcessingEngine.applyFilter(current, st.activeFilter, st.filterIntensity)
            if (filtered !== current) runCatching { current.recycle() }
            current = filtered
        }
        if (st.mode == CameraMode.AI_CAM && st.aiScene != null && st.aiScene.source == "App") {
            val aiContrast = st.aiScene.suggestedContrast
            val aiSat = st.aiScene.suggestedSaturation
            val adjusted = runCatching {
                val out = Bitmap.createBitmap(current.width, current.height, Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(out)
                val paint = android.graphics.Paint().apply {
                    val cm = android.graphics.ColorMatrix().apply { setSaturation(aiSat) }
                    val translate = (-0.5f * aiContrast + 0.5f) * 255f
                    cm.postConcat(
                        android.graphics.ColorMatrix(
                            floatArrayOf(
                                aiContrast, 0f, 0f, 0f, translate,
                                0f, aiContrast, 0f, 0f, translate,
                                0f, 0f, aiContrast, 0f, translate,
                                0f, 0f, 0f, 1f, 0f
                            )
                        )
                    )
                    colorFilter = android.graphics.ColorMatrixColorFilter(cm)
                }
                canvas.drawBitmap(current, 0f, 0f, paint)
                out
            }.getOrNull()
            if (adjusted != null) {
                runCatching { current.recycle() }
                current = adjusted
            }
        }

        val info = devices.firstOrNull { it.id == st.activeCameraId }
        if (st.watermarkEnabled) {
            val isoText = if (st.mode == CameraMode.PRO && !st.proParams.autoIso) "ISO ${st.proParams.iso}" else "Auto"
            val wm = ImageProcessingEngine.applyWatermark(
                current,
                st.activeLens.shortLabel,
                info?.focalLengthMm ?: 6.74f,
                info?.aperture ?: 1.69f,
                isoText
            )
            if (wm !== current) runCatching { current.recycle() }
            current = wm
        }

        val dims = "${current.width}×${current.height}"
        val outBytes = try {
            ImageProcessingEngine.compressJpeg(current, quality = 95)
        } catch (oom: OutOfMemoryError) {
            TucanaLogger.error("OOM", "compressJpeg failed", dims, oom)
            null
        }
        runCatching { current.recycle() }

        val savedName = if (outBytes != null) saveJpegToMediaStore(outBytes, st.mode.name) else null
        TucanaLogger.info(
            "CAPTURE",
            "Processed JPEG saved=$savedName $dims (${(outBytes?.size ?: 0) / 1024} KB)",
            "pipeline=$pipelineTag ${elapsedMs}ms"
        )

        _state.update {
            it.copy(
                isCapturing = false,
                screenLightActive = false,
                lastCaptureMessage = if (savedName != null) {
                    "Enregistré · $pipelineTag · $dims"
                } else {
                    "Erreur d'écriture MediaStore"
                }
            )
        }
    }

    private fun saveJpegToMediaStore(bytes: ByteArray, modeTag: String): String? {
        val fileName = "TUCANA_${modeTag}_${System.currentTimeMillis()}.jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/TucanaCam")
        }
        return runCatching {
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            fileName
        }.onFailure { t ->
            TucanaLogger.error("STORAGE", "saveJpegToMediaStore failed", fileName, t)
        }.getOrNull()
    }

    private fun saveRawDng(cameraId: String, image: android.media.Image) {
        val result = rawResultsByTimestamp[image.timestamp] ?: lastRawCaptureResult ?: run {
            TucanaLogger.warn("RAW", "No matching CaptureResult for DNG", "ts=${image.timestamp}")
            return
        }
        val chars = runCatching { cameraManager.getCameraCharacteristics(cameraId) }.getOrNull() ?: return
        val fileName = "TUCANA_RAW_${System.currentTimeMillis()}.dng"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/x-adobe-dng")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/TucanaCam")
        }
        runCatching {
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return
            context.contentResolver.openOutputStream(uri)?.use { out ->
                DngCreator(chars, result).use { creator -> creator.writeImage(out, image) }
            }
            TucanaLogger.info("RAW", "DNG saved: $fileName", "${image.width}x${image.height} id=$cameraId")
        }.onFailure { t ->
            TucanaLogger.error("RAW", "DngCreator write failed", "id=$cameraId ${image.width}x${image.height}", t)
        }
    }

    fun toggleVideoRecording() {
        if (_state.value.isRecording) stopVideoRecording() else startVideoRecording()
    }

    private fun startVideoRecording() {
        val device = cameraDevice ?: return
        val texture = previewTextureView?.surfaceTexture ?: return
        val st = _state.value
        val devInfo = devices.firstOrNull { it.id == device.id }
        val videoSize = chooseVideoSize(devInfo, st.video4k)
        val is4kActual = videoSize.width >= 3840
        val tempFile = File(context.cacheDir, "tucana_vid_${System.currentTimeMillis()}.mp4")
        videoOutputFile = tempFile

        runCatching {
            captureSession?.close()
            captureSession = null

            val hasMic = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasMic) {
                TucanaLogger.warn("VIDEO", "RECORD_AUDIO denied — recording video-only")
            }

            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            recorder.apply {
                if (hasMic) setAudioSource(MediaRecorder.AudioSource.MIC)
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(tempFile.absolutePath)
                setVideoEncodingBitRate(if (is4kActual) 35_000_000 else 16_000_000)
                setVideoFrameRate(30)
                setVideoSize(videoSize.width, videoSize.height)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                if (hasMic) setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setOrientationHint(if (st.isFrontCamera) 270 else (devInfo?.sensorOrientation ?: 90))
                prepare()
            }
            TucanaLogger.info("VIDEO", "MediaRecorder prepared", "${videoSize.width}x${videoSize.height} audio=$hasMic id=${device.id}")
            mediaRecorder = recorder

            val recPreviewSize = choosePreviewSize(devInfo, isVideo = true)
            _state.update {
                it.copy(previewAspectRatio = (recPreviewSize.height.toFloat() / recPreviewSize.width.toFloat()).coerceIn(0.45f, 1.0f))
            }
            texture.setDefaultBufferSize(recPreviewSize.width, recPreviewSize.height)
            previewSurface?.release()
            previewSurface = Surface(texture)

            val pSurface = previewSurface
            if (pSurface == null) {
                releaseRecorder()
                runCatching { tempFile.delete() }
            } else {
                val surfaces = listOf(pSurface, recorder.surface)
                sessionFactory.createSessionSafe(
                    device = device,
                    modeName = "VIDEO_REC",
                    preferredSessionType = preferredSessionTypeForMode(CameraMode.VIDEO, device.id),
                    surfaces = surfaces,
                    executor = bgExecutor,
                    onConfigured = { session, actualType ->
                        if (cameraDevice !== device || mediaRecorder !== recorder) {
                            runCatching { session.close() }
                        } else {
                            runCatching {
                                captureSession = session
                                activeSessionType = actualType
                                val b = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                                    addTarget(pSurface)
                                    addTarget(recorder.surface)
                                    applyAllSettingsToBuilder(this, forCapture = false)
                                }
                                session.setRepeatingRequest(b.build(), captureCallback, backgroundHandler)
                                recorder.start()
                                _state.update { it.copy(isRecording = true, recordingSeconds = 0) }
                                recordingTimerJob?.cancel()
                                recordingTimerJob = scope.launch {
                                    while (_state.value.isRecording) {
                                        delay(1000L)
                                        _state.update { s -> s.copy(recordingSeconds = s.recordingSeconds + 1) }
                                    }
                                }
                            }.onFailure { err ->
                                TucanaLogger.error("VIDEO", "recorder.start or repeating request failed", "id=${device.id}", err)
                                releaseRecorder()
                                runCatching { tempFile.delete() }
                                _state.update { it.copy(errorMessage = "Démarrage vidéo impossible: ${err.message}", isRecording = false) }
                                scope.launch { openCameraForCurrentState() }
                            }
                        }
                    },
                    onFailed = { err ->
                        TucanaLogger.error("VIDEO", "Video session configure failed", err)
                        _state.update { it.copy(errorMessage = err, isRecording = false) }
                        releaseRecorder()
                        runCatching { tempFile.delete() }
                    }
                )
            }
        }.onFailure { err ->
            _state.update { it.copy(errorMessage = "Vidéo impossible: ${err.message}", isRecording = false) }
            releaseRecorder()
        }
    }

    private fun stopVideoRecording(reopenPreview: Boolean = true) {
        recordingTimerJob?.cancel()
        val file = videoOutputFile
        val stopOk = runCatching {
            mediaRecorder?.stop()
            true
        }.onFailure { t ->
            TucanaLogger.warn("VIDEO", "MediaRecorder.stop failed (too short?)", t.message ?: "")
        }.getOrDefault(false)
        releaseRecorder()
        _state.update { it.copy(isRecording = false, recordingSeconds = 0) }

        if (stopOk && file != null && file.exists() && file.length() > 0L) {
            val fileName = "TUCANA_VID_${System.currentTimeMillis()}.mp4"
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/TucanaCam")
            }
            val saved = runCatching {
                val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().use { inp -> inp.copyTo(out) }
                }
                true
            }.onFailure { t ->
                TucanaLogger.error("STORAGE", "Video MediaStore save failed", fileName, t)
            }.getOrDefault(false)
            TucanaLogger.info("VIDEO", "Recording saved=$saved $fileName", "${file.length() / 1024} KB")
            file.delete()
            _state.update {
                it.copy(lastCaptureMessage = if (saved) "Vidéo enregistrée · $fileName" else "Erreur sauvegarde vidéo")
            }
        } else if (file != null && file.exists()) {
            file.delete()
        }
        if (reopenPreview) openCameraForCurrentState()
    }

    private fun releaseRecorder() {
        runCatching { mediaRecorder?.reset() }
        runCatching { mediaRecorder?.release() }
        mediaRecorder = null
    }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            if (captureSession !== session) return
            val now = System.currentTimeMillis()
            lastFrameAtMs = now
            freezeLoggedForSession = false
            lastRawCaptureResult = result
            result.get(CaptureResult.SENSOR_TIMESTAMP)?.let { ts ->
                rawResultsByTimestamp[ts] = result
                if (rawResultsByTimestamp.size > 12) {
                    val oldest = rawResultsByTimestamp.keys.minOrNull()
                    if (oldest != null) rawResultsByTimestamp.remove(oldest)
                }
            }
            result.get(CaptureResult.SENSOR_SENSITIVITY)?.let { lastAutoIso = it }
            result.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let { lastAutoExposureNs = it }

            // Throttle vendor result tag reflection to ~2.5 Hz to prevent per-frame Binder/stat churn
            if (now - lastVendorProbeAtMs < 400L) return
            lastVendorProbeAtMs = now

            val st = _state.value
            if (st.usingSatZoom) {
                val master = VendorTagBridge.getRes(result, VendorTagBridge.Tags.RES_SAT_MASTER_CAMERA_ID, Int::class.javaObjectType)
                    ?: VendorTagBridge.getRes(result, VendorTagBridge.Tags.RES_SAT_MASTER_CAMERA_ID, Byte::class.javaObjectType)?.toInt()
                if (master != null && master != st.satMasterCameraId) {
                    _state.update { it.copy(satMasterCameraId = master) }
                }
                VendorTagBridge.getRes(result, VendorTagBridge.Tags.RES_OPTICAL_ZOOM_META, Int::class.javaObjectType)
            }
            if (st.mode == CameraMode.ULTRA_108MP) {
                VendorTagBridge.getRes(result, VendorTagBridge.Tags.RES_REMOSAIC_DETECTED, Boolean::class.java)
            }
            if (st.mode == CameraMode.NIGHT) {
                VendorTagBridge.getRes(result, VendorTagBridge.Tags.RES_SUPER_NIGHT_CHECKER, ByteArray::class.java)
            }
            if (st.hdrMode != HdrMode.OFF && st.mode != CameraMode.ULTRA_108MP) {
                VendorTagBridge.getRes(result, VendorTagBridge.Tags.RES_HDR_DETECTED, Int::class.java)
            }
            if (st.mode == CameraMode.AI_CAM) {
                val halScene = VendorTagBridge.getRes(result, VendorTagBridge.Tags.RES_AI_SCENE_DETECTED, Int::class.java)
                if (halScene != null && halScene != 0) {
                    _state.update {
                        it.copy(
                            aiScene = AiSceneResult(
                                sceneName = ImageProcessingEngine.mapHalSceneName(halScene),
                                source = "HAL",
                                confidence = 0.95f,
                                suggestedEvDelta = 0,
                                suggestedContrast = 1.0f,
                                suggestedSaturation = 1.0f,
                                lensDirtyWarning = false
                            )
                        )
                    }
                }
            }
        }

        override fun onCaptureFailed(
            session: CameraCaptureSession,
            request: CaptureRequest,
            failure: CaptureFailure
        ) {
            if (captureSession !== session) return
            if (_state.value.isCapturing) {
                TucanaLogger.error("CAPTURE", "onCaptureFailed", "reason=${failure.reason} frame=${failure.frameNumber} seq=${failure.sequenceId}")
                finishCaptureWithError("Échec capture HAL (reason=${failure.reason})")
            }
        }

        override fun onCaptureSequenceAborted(session: CameraCaptureSession, sequenceId: Int) {
            if (captureSession !== session) return
            if (_state.value.isCapturing) {
                TucanaLogger.warn("CAPTURE", "onCaptureSequenceAborted", "seq=$sequenceId")
                finishCaptureWithError("Séquence de capture interrompue")
            }
        }
    }

    private fun chooseRawSize(info: CamDeviceInfo): Size? {
        val sizes = runCatching {
            cameraManager.getCameraCharacteristics(info.id)
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(ImageFormat.RAW_SENSOR)
        }.getOrNull().orEmpty()
        return sizes.maxByOrNull { it.width.toLong() * it.height.toLong() }
    }

    private fun choosePreviewSize(info: CamDeviceInfo?, isVideo: Boolean = false): Size {
        val ratioTarget = if (isVideo) 16f / 9f else 4f / 3f
        val sizes = info?.let {
            runCatching {
                cameraManager.getCameraCharacteristics(it.id)
                    .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    ?.getOutputSizes(SurfaceTexture::class.java)
            }.getOrNull()
        } ?: emptyArray()

        return sizes
            .filter { it.width <= 1920 && it.height <= 1440 && it.width >= 960 }
            .minByOrNull { kotlin.math.abs((it.width.toFloat() / it.height.toFloat()) - ratioTarget) }
            ?: if (isVideo) Size(1920, 1080) else Size(1440, 1080)
    }

    private fun chooseVideoSize(info: CamDeviceInfo?, want4k: Boolean): Size {
        val target = if (want4k) Size(3840, 2160) else Size(1920, 1080)
        val sizes = info?.let {
            runCatching {
                cameraManager.getCameraCharacteristics(it.id)
                    .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    ?.getOutputSizes(MediaRecorder::class.java)
            }.getOrNull()
        }.orEmpty()

        if (sizes.isEmpty()) return target
        sizes.firstOrNull { it.width == target.width && it.height == target.height }?.let { return it }

        val targetArea = target.width.toLong() * target.height.toLong()
        return sizes
            .filter { it.width.toLong() * it.height.toLong() <= targetArea && it.width <= 4096 }
            .maxByOrNull { it.width.toLong() * it.height.toLong() }
            ?: sizes.minByOrNull { kotlin.math.abs(it.width.toLong() * it.height.toLong() - targetArea) }
            ?: Size(1920, 1080)
    }

    fun onPause() {
        isPaused = true
        openGeneration.incrementAndGet()
        zoomSwitchJob?.cancel()
        zoomGestureIdleJob?.cancel()
        captureWatchdogJob?.cancel()
        cameraServerRetryJob?.cancel()
        openSettleJob?.cancel()
        openingWatchdogJob?.cancel()
        frameFreezeWatchdogJob?.cancel()
        pendingOpenRequest = null
        openingLock.set(false)
        if (_state.value.isRecording) {
            stopVideoRecording(reopenPreview = false)
        }
        synchronized(bracketLock) {
            pendingBracketFrames.forEach { runCatching { it.recycle() } }
            pendingBracketFrames.clear()
            expectedBracketCount = 0
        }
        _state.update { it.copy(isCapturing = false, screenLightActive = false) }
        closeSessionAndDeviceAsync()
    }

    fun closeSessionAndDeviceAsync() {
        postBg { closeSessionAndDeviceInternal() }
    }

    private fun closeSessionAndDeviceInternal() {
        val s = captureSession
        captureSession = null
        previewBuilder = null
        activeSessionType = SessionTypes.NORMAL
        runCatching { s?.close() }
        val d = cameraDevice
        cameraDevice = null
        runCatching { d?.close() }
        val p = previewSurface
        previewSurface = null
        runCatching { p?.release() }
        val j = jpegReader
        jpegReader = null
        runCatching { j?.close() }
        val r = rawReader
        rawReader = null
        runCatching { r?.close() }
    }

    fun shutdown() {
        isPaused = true
        openGeneration.incrementAndGet()
        zoomSwitchJob?.cancel()
        zoomGestureIdleJob?.cancel()
        recordingTimerJob?.cancel()
        captureWatchdogJob?.cancel()
        cameraServerRetryJob?.cancel()
        openSettleJob?.cancel()
        openingWatchdogJob?.cancel()
        frameFreezeWatchdogJob?.cancel()
        releaseRecorder()
        val h = backgroundHandler
        if (h != null && Thread.currentThread() !== backgroundThread) {
            val latch = CountDownLatch(1)
            h.post {
                closeSessionAndDeviceInternal()
                latch.countDown()
            }
            runCatching { latch.await(800L, TimeUnit.MILLISECONDS) }
        } else {
            closeSessionAndDeviceInternal()
        }
        scope.cancel()
        backgroundThread?.quitSafely()
        backgroundThread = null
        backgroundHandler = null
    }
}
