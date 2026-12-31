package com.tucana.camera.core

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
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
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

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
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewBuilder: CaptureRequest.Builder? = null
    private var jpegReader: ImageReader? = null
    private var rawReader: ImageReader? = null
    private var mediaRecorder: MediaRecorder? = null
    private var videoOutputFile: File? = null
    private var previewTextureView: TextureView? = null
    private var previewSurface: Surface? = null

    private var lastRawCaptureResult: TotalCaptureResult? = null
    private var pendingBracketFrames = mutableListOf<Bitmap>()
    private var expectedBracketCount = 0
    private var bracketIsNight = false
    private var activeSessionType = SessionTypes.NORMAL
    private var lastSampleMs = 0L
    private var zoomSwitchJob: Job? = null
    private var recordingTimerJob: Job? = null
    private val openingLock = AtomicBoolean(false)

    fun startThread() {
        if (backgroundThread != null) return
        backgroundThread = HandlerThread("TucanaCameraBg").apply {
            start()
            backgroundHandler = Handler(looper)
        }
        devices = TucanaInventory.scan(cameraManager)
        val physicals = devices.filter { it.isStandalone }
        val hasSat = devices.any { it.roleId == TucanaRoles.PHOTO_SAT || it.id == "6" }
        val hasBokeh = devices.any { it.roleId == TucanaRoles.BOKEH || it.id == "7" }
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
                maxZoomRatio = if (hasSat && VendorTagBridge.isReflectionAvailable) 50f else 10f
            )
        }
    }

    fun attachTextureView(view: TextureView) {
        previewTextureView = view
        if (view.isAvailable) {
            openCameraForCurrentState()
        } else {
            view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    openCameraForCurrentState()
                }
                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit
                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true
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
        _state.update { it.copy(mode = mode, errorMessage = null, lastCaptureMessage = null) }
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

    fun updateZoom(newRatio: Float) {
        val st = _state.value
        if (st.isFrontCamera) {
            val clamped = newRatio.coerceIn(1.0f, 3.0f)
            _state.update { it.copy(zoomRatio = clamped) }
            applyZoomToRepeatingRequest(clamped, false)
            return
        }

        val satPossible = st.hasHalSat && (st.mode == CameraMode.PHOTO || st.mode == CameraMode.AI_CAM || st.mode == CameraMode.VIDEO)
        val resolution = TucanaInventory.resolveZoom(
            requestedRatio = newRatio,
            devices = devices,
            preferSat = satPossible,
            satAvailable = satPossible,
            isVideo = st.mode == CameraMode.VIDEO
        )
        _state.update {
            it.copy(
                zoomRatio = resolution.requestedRatio,
                activeLens = resolution.lensKind,
                usingSatZoom = resolution.usingSat
            )
        }

        if (resolution.cameraId == cameraDevice?.id) {
            applyZoomToRepeatingRequest(resolution.effectiveDeviceZoom, resolution.usingSat)
        } else {
            zoomSwitchJob?.cancel()
            zoomSwitchJob = scope.launch {
                // Debounce lens switch to prevent rapid open/close thrashing during pinch gestures
                delay(90L)
                openSpecificCamera(resolution.cameraId, preferredSessionTypeForMode(st.mode))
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

    fun getProbeReport(): ProbeReport = HalCapabilityProbe.buildReport(context, devices, sessionFactory)

    fun resetHalProbeCache() {
        sessionFactory.resetCache()
        openCameraForCurrentState()
    }

    private fun preferredSessionTypeForMode(mode: CameraMode, targetCameraId: String = _state.value.activeCameraId): Int {
        if (_state.value.isFrontCamera) {
            return if (mode == CameraMode.ULTRA_108MP) SessionTypes.ULTRA_PIXEL_SELF else SessionTypes.MIUI_FRONT
        }
        return when (mode) {
            CameraMode.VIDEO -> if (_state.value.eisEnabled) SessionTypes.VIDEO_SUPEREIS else SessionTypes.VIDEO
            CameraMode.PORTRAIT -> {
                // Only send ALGO_UP_DUAL_BOKEH on actual logical bokeh devices (7 or 9);
                // sending 36864 on camera 0 causes Broken pipe (-32) on Tucana CamX HAL.
                if (targetCameraId == "7" || targetCameraId == "9") SessionTypes.ALGO_UP_DUAL_BOKEH
                else SessionTypes.MIUI_BACK
            }
            CameraMode.AI_CAM -> {
                if (targetCameraId == "6" || targetCameraId == "10") SessionTypes.ALGO_UP_SAT
                else SessionTypes.MIUI_BACK
            }
            else -> mode.preferredSessionType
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
            if (st.hasHalBokeh) {
                devices.firstOrNull { it.roleId == TucanaRoles.BOKEH || it.id == "7" }?.let { return it.id }
            }
            return devices.firstOrNull { it.lensKind == LensKind.TELE_2X && it.isStandalone }?.id ?: "0"
        }
        val satPossible = st.hasHalSat && (st.mode == CameraMode.PHOTO || st.mode == CameraMode.AI_CAM || st.mode == CameraMode.VIDEO)
        return TucanaInventory.resolveZoom(
            requestedRatio = st.zoomRatio,
            devices = devices,
            preferSat = satPossible,
            satAvailable = satPossible,
            isVideo = st.mode == CameraMode.VIDEO
        ).cameraId
    }

    fun openCameraForCurrentState() {
        if (devices.isEmpty()) return
        val st = _state.value
        val targetId = pickTargetCameraId(st)
        openSpecificCamera(targetId, preferredSessionTypeForMode(st.mode, targetId))
    }

    @SuppressLint("MissingPermission")
    private fun openSpecificCamera(cameraId: String, preferredSessionType: Int) {
        val textureView = previewTextureView ?: return
        if (!textureView.isAvailable) return
        if (openingLock.getAndSet(true)) return

        closeSessionAndDevice()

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

        try {
            cameraManager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) {
                        openingLock.set(false)
                        cameraDevice = device
                        createPreviewSession(device, preferredSessionType)
                    }

                    override fun onDisconnected(device: CameraDevice) {
                        openingLock.set(false)
                        device.close()
                        if (cameraDevice === device) cameraDevice = null
                    }

                    override fun onError(device: CameraDevice, error: Int) {
                        openingLock.set(false)
                        device.close()
                        if (cameraDevice === device) cameraDevice = null
                        _state.update { it.copy(errorMessage = "Erreur Camera2 (#$error) sur ID $cameraId") }
                    }
                },
                backgroundHandler
            )
        } catch (t: Throwable) {
            openingLock.set(false)
            _state.update { it.copy(errorMessage = "Ouverture impossible: ${t.message}") }
        }
    }

    private fun createPreviewSession(
        device: CameraDevice,
        preferredSessionType: Int,
        forceStandardJpeg: Boolean = false
    ) {
        val texture = previewTextureView?.surfaceTexture ?: return
        val devInfo = devices.firstOrNull { it.id == device.id }
        val previewSize = choosePreviewSize(devInfo)
        texture.setDefaultBufferSize(previewSize.width, previewSize.height)
        previewSurface?.release()
        previewSurface = Surface(texture)

        val fallbackJpeg = devInfo?.maxJpegSize ?: Size(4000, 3000)
        val jpegSize = if (!forceStandardJpeg && _state.value.mode == CameraMode.ULTRA_108MP) {
            devInfo?.qcfaMaxJpegSize ?: devInfo?.xiaomiMaxJpegSize ?: fallbackJpeg
        } else {
            fallbackJpeg
        }
        val usingExtendedJpeg = jpegSize.width != fallbackJpeg.width || jpegSize.height != fallbackJpeg.height

        jpegReader?.close()
        jpegReader = runCatching {
            ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 4)
        }.getOrElse {
            ImageReader.newInstance(fallbackJpeg.width, fallbackJpeg.height, ImageFormat.JPEG, 4)
        }.apply {
            setOnImageAvailableListener({ reader ->
                val image = reader.acquireNextImage() ?: return@setOnImageAvailableListener
                try {
                    val buf = image.planes[0].buffer
                    val bytes = ByteArray(buf.remaining())
                    buf.get(bytes)
                    handleCapturedJpeg(bytes)
                } finally {
                    image.close()
                }
            }, backgroundHandler)
        }

        val surfaces = mutableListOf(previewSurface!!, jpegReader!!.surface)
        if (_state.value.mode == CameraMode.PRO && devInfo?.supportsRaw == true && _state.value.proParams.captureRaw) {
            val rawSize = devInfo.pixelArraySize
            rawReader?.close()
            runCatching {
                ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 2).apply {
                    setOnImageAvailableListener({ reader ->
                        val image = reader.acquireNextImage() ?: return@setOnImageAvailableListener
                        try {
                            saveRawDng(device.id, image)
                        } finally {
                            image.close()
                        }
                    }, backgroundHandler)
                }
            }.getOrNull()?.let { reader ->
                rawReader = reader
                surfaces.add(reader.surface)
            }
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
        }.onFailure { err ->
            _state.update { it.copy(errorMessage = "Aperçu interrompu: ${err.message}") }
        }
    }

    private fun pushRepeatingRequest() {
        val session = captureSession ?: return
        val b = previewBuilder ?: return
        runCatching {
            applyAllSettingsToBuilder(b, forCapture = false)
            session.setRepeatingRequest(b.build(), captureCallback, backgroundHandler)
        }
    }

    private fun applyZoomToRepeatingRequest(zoomRatio: Float, usingSat: Boolean) {
        val b = previewBuilder ?: return
        val session = captureSession ?: return
        val info = devices.firstOrNull { it.id == cameraDevice?.id }
        runCatching {
            if (usingSat) {
                applySatZoomTags(b, zoomRatio, info)
            } else {
                applyDigitalZoom(b, zoomRatio)
            }
            session.setRepeatingRequest(b.build(), captureCallback, backgroundHandler)
        }
    }

    private fun applySatZoomTags(b: CaptureRequest.Builder, zoomRatio: Float, info: CamDeviceInfo?) {
        VendorTagBridge.setReq(b, VendorTagBridge.Tags.ST_ENABLED, Boolean::class.java, true)
        VendorTagBridge.setReq(b, VendorTagBridge.Tags.ST_FALLBACK, Boolean::class.java, true)
        VendorTagBridge.setReq(b, VendorTagBridge.Tags.SAT_FUSION_ON, Boolean::class.java, true)
        VendorTagBridge.setReq(b, VendorTagBridge.Tags.SAT_IS_ZOOMING, Boolean::class.java, true)
        VendorTagBridge.setReq(b, VendorTagBridge.Tags.SAT_TARGET_ZOOM, Float::class.java, zoomRatio)
        // Only write CONTROL_ZOOM_RATIO when inside the HAL-advertised range (logical IDs start at 1.0f)
        if (info != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && zoomRatio >= info.zoomRatioMin) {
            runCatching {
                b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoomRatio.coerceIn(info.zoomRatioMin, info.zoomRatioMax))
            }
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
            applySatZoomTags(b, st.zoomRatio, devInfo)
        } else {
            val eff = if (st.isFrontCamera) st.zoomRatio else {
                TucanaInventory.resolveZoom(st.zoomRatio, devices, false, false, st.mode == CameraMode.VIDEO).effectiveDeviceZoom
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
            b.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            if (!p.autoIso || !p.autoShutter) {
                b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                val isoClamped = devInfo?.isoRange?.let { p.iso.coerceIn(it.lower, it.upper) } ?: p.iso
                val expClamped = devInfo?.exposureRangeNs?.let { p.shutterNs.coerceIn(it.lower, it.upper) } ?: p.shutterNs
                b.set(CaptureRequest.SENSOR_SENSITIVITY, isoClamped)
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, expClamped)
            } else {
                b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, p.evStep)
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
                VendorTagBridge.setReq(b, VendorTagBridge.Tags.REMOSAIC_ENABLED, Boolean::class.java, true)
                VendorTagBridge.setReq(b, VendorTagBridge.Tags.SUPER_RESOLUTION_ENABLED, Boolean::class.java, true)
            }
            CameraMode.PORTRAIT -> {
                VendorTagBridge.setReq(b, VendorTagBridge.Tags.BOKEH_SINGLE_ENABLED, Boolean::class.java, true)
                VendorTagBridge.setReq(b, VendorTagBridge.Tags.BOKEH_DUAL_ENABLED, Boolean::class.java, !st.isFrontCamera)
                VendorTagBridge.setReq(b, VendorTagBridge.Tags.BOKEH_F_NUMBER, String::class.java, String.format("%.1f", st.portraitFNumber))
                VendorTagBridge.setReq(b, VendorTagBridge.Tags.BOKEH_HDR_ENABLED, Boolean::class.java, st.hdrMode != HdrMode.OFF)
            }
            CameraMode.NIGHT -> {
                VendorTagBridge.setReq(b, VendorTagBridge.Tags.SUPER_NIGHT_ENABLED, Boolean::class.java, true)
                VendorTagBridge.setReq(b, VendorTagBridge.Tags.MFNR_ENABLED, Boolean::class.java, true)
                VendorTagBridge.setReq(b, VendorTagBridge.Tags.HHT_ENABLED, Boolean::class.java, true)
            }
            CameraMode.AI_CAM -> {
                VendorTagBridge.setReq(b, VendorTagBridge.Tags.AI_SCENE_ENABLED, Boolean::class.java, true)
                VendorTagBridge.setReq(b, VendorTagBridge.Tags.LENS_DIRTY_DETECT, Boolean::class.java, true)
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

        if (st.hdrMode != HdrMode.OFF) {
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

    fun capturePhoto() {
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        val jpegSurface = jpegReader?.surface ?: return
        val st = _state.value
        if (st.isCapturing) return

        scope.launch {
            _state.update { it.copy(isCapturing = true, lastCaptureMessage = null) }
            // Front camera screen-light fallback when flash ON
            if (st.isFrontCamera && st.flashMode == FlashMode.ON) {
                _state.update { it.copy(screenLightActive = true) }
                delay(280L)
            }

            try {
                val useSoftwareBracket = activeSessionType == SessionTypes.NORMAL &&
                    (st.mode == CameraMode.NIGHT || (st.hdrMode == HdrMode.ON && st.mode != CameraMode.PRO))

                if (useSoftwareBracket) {
                    val evOffsets = if (st.mode == CameraMode.NIGHT) listOf(0, 2, 4) else listOf(-4, 0, 4)
                    pendingBracketFrames.clear()
                    expectedBracketCount = evOffsets.size
                    bracketIsNight = st.mode == CameraMode.NIGHT
                    val requests = evOffsets.map { ev ->
                        device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                            addTarget(jpegSurface)
                            applyAllSettingsToBuilder(this, forCapture = true)
                            set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, ev)
                        }.build()
                    }
                    session.captureBurst(requests, captureCallback, backgroundHandler)
                } else {
                    expectedBracketCount = 0
                    val b = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                        addTarget(jpegSurface)
                        val activeSupportsRaw = devices.firstOrNull { it.id == device.id }?.supportsRaw == true
                        if (st.mode == CameraMode.PRO && st.proParams.captureRaw && activeSupportsRaw) {
                            rawReader?.surface?.let { addTarget(it) }
                        }
                        applyAllSettingsToBuilder(this, forCapture = true)
                    }
                    session.capture(b.build(), captureCallback, backgroundHandler)
                }
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        isCapturing = false,
                        screenLightActive = false,
                        errorMessage = "Capture échouée: ${t.message}"
                    )
                }
            }
        }
    }

    private fun handleCapturedJpeg(bytes: ByteArray) {
        val st = _state.value
        val decoded = ImageProcessingEngine.decodeAndOrient(
            bytes,
            mirrorHorizontal = st.isFrontCamera && st.mirrorFront
        ) ?: run {
            _state.update { it.copy(isCapturing = false, screenLightActive = false, errorMessage = "Décodage JPEG impossible") }
            return
        }

        if (expectedBracketCount > 0) {
            pendingBracketFrames.add(decoded)
            if (pendingBracketFrames.size < expectedBracketCount) return
            val batch = pendingBracketFrames.toList()
            pendingBracketFrames.clear()
            expectedBracketCount = 0
            val fused = ImageProcessingEngine.fuseFrames(batch, liftShadows = bracketIsNight)
            batch.forEach { if (it !== fused) it.recycle() }
            finalizeAndSave(fused, st, if (bracketIsNight) "Nuit multi-images" else "HDR bracketing")
            return
        }

        finalizeAndSave(decoded, st, st.mode.label)
    }

    private fun finalizeAndSave(bitmap: Bitmap, st: CameraUiState, pipelineTag: String) {
        var current = bitmap
        if (st.mode == CameraMode.PORTRAIT && activeSessionType == SessionTypes.NORMAL) {
            val bokeh = ImageProcessingEngine.applySoftwareBokeh(current, st.portraitFNumber)
            if (bokeh !== current) current.recycle()
            current = bokeh
        }
        if (st.mode == CameraMode.FILTERS || st.activeFilter != FilterPreset.NATURAL) {
            val filtered = ImageProcessingEngine.applyFilter(current, st.activeFilter, st.filterIntensity)
            if (filtered !== current) current.recycle()
            current = filtered
        }
        if (st.mode == CameraMode.AI_CAM && st.aiScene != null && st.aiScene.source == "App") {
            val aiContrast = st.aiScene.suggestedContrast
            val aiSat = st.aiScene.suggestedSaturation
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
            current.recycle()
            current = out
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
            if (wm !== current) current.recycle()
            current = wm
        }

        val outBytes = ImageProcessingEngine.compressJpeg(current, quality = 95)
        val savedName = saveJpegToMediaStore(outBytes, st.mode.name)
        val dims = "${current.width}×${current.height}"
        current.recycle()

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
        }.getOrNull()
    }

    private fun saveRawDng(cameraId: String, image: android.media.Image) {
        val result = lastRawCaptureResult ?: return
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

            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(tempFile.absolutePath)
                setVideoEncodingBitRate(if (is4kActual) 35_000_000 else 16_000_000)
                setVideoFrameRate(30)
                setVideoSize(videoSize.width, videoSize.height)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setOrientationHint(if (st.isFrontCamera) 270 else 90)
                prepare()
            }
            mediaRecorder = recorder

            texture.setDefaultBufferSize(1920, 1080)
            previewSurface?.release()
            previewSurface = Surface(texture)

            val surfaces = listOf(previewSurface!!, recorder.surface)
            sessionFactory.createSessionSafe(
                device = device,
                modeName = "VIDEO_REC",
                preferredSessionType = preferredSessionTypeForMode(CameraMode.VIDEO),
                surfaces = surfaces,
                executor = bgExecutor,
                onConfigured = { session, actualType ->
                    captureSession = session
                    activeSessionType = actualType
                    val b = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                        addTarget(previewSurface!!)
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
                },
                onFailed = { err ->
                    _state.update { it.copy(errorMessage = err, isRecording = false) }
                    releaseRecorder()
                }
            )
        }.onFailure { err ->
            _state.update { it.copy(errorMessage = "Vidéo impossible: ${err.message}", isRecording = false) }
            releaseRecorder()
        }
    }

    private fun stopVideoRecording() {
        recordingTimerJob?.cancel()
        val file = videoOutputFile
        runCatching {
            mediaRecorder?.stop()
        }
        releaseRecorder()
        _state.update { it.copy(isRecording = false, recordingSeconds = 0) }

        if (file != null && file.exists() && file.length() > 0L) {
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
            }.getOrDefault(false)
            file.delete()
            _state.update {
                it.copy(lastCaptureMessage = if (saved) "Vidéo enregistrée · $fileName" else "Erreur sauvegarde vidéo")
            }
        }
        openCameraForCurrentState()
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
            lastRawCaptureResult = result
            if (_state.value.mode == CameraMode.AI_CAM) {
                val halScene = VendorTagBridge.getRes(result, VendorTagBridge.Tags.RES_AI_SCENE_DETECTED, Int::class.java)
                val dirty = VendorTagBridge.getRes(result, VendorTagBridge.Tags.RES_LENS_DIRTY_DETECTED, Boolean::class.java) ?: false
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
                                lensDirtyWarning = dirty
                            )
                        )
                    }
                }
            }
        }
    }

    private fun choosePreviewSize(info: CamDeviceInfo?): Size {
        val ratioTarget = 4f / 3f
        val sizes = info?.let {
            runCatching {
                cameraManager.getCameraCharacteristics(it.id)
                    .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    ?.getOutputSizes(SurfaceTexture::class.java)
            }.getOrNull()
        } ?: emptyArray()

        return sizes
            .filter { it.width <= 1920 && it.height <= 1440 }
            .minByOrNull { kotlin.math.abs((it.width.toFloat() / it.height.toFloat()) - ratioTarget) }
            ?: Size(1440, 1080)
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

    fun closeSessionAndDevice() {
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        previewSurface?.release()
        previewSurface = null
        jpegReader?.close()
        jpegReader = null
        rawReader?.close()
        rawReader = null
    }

    fun shutdown() {
        zoomSwitchJob?.cancel()
        recordingTimerJob?.cancel()
        releaseRecorder()
        closeSessionAndDevice()
        scope.cancel()
        backgroundThread?.quitSafely()
        backgroundThread = null
        backgroundHandler = null
    }
}
