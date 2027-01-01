package com.tucana.camera.core

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaRecorder
import android.util.Size
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.hypot
import kotlin.math.round

/**
 * Discovers all 15 HAL devices on Tucana and safely classifies the 6 physical lenses
 * using vendor roles when privileged or optical heuristics in public mode.
 */
object TucanaInventory {
    const val ZOOM_UW_MAX = 0.99f
    const val ZOOM_TELE_2X_MIN = 2.0f
    const val ZOOM_TELE_5X_MIN = 3.7f
    const val ZOOM_PUBLIC_MAX = 10.0f
    const val ZOOM_SAT_MAX = 50.0f
    const val ZOOM_CHANGE_TOLERANCE = 0.01f

    // True optical ratios measured from Tucana HAL (equiv35mm / 24.24mm main sensor)
    const val OPTICAL_UW = 0.65f        // Role 21 (ID 3): 15.70mm equiv
    const val OPTICAL_TELE_2X = 2.06f   // Role 20 (ID 2): 50.04mm equiv
    const val OPTICAL_TELE_5X = 3.79f   // Role 23 (ID 5): 91.95mm equiv (MIUI crops 1.32x for "5x")

    // Xiaomi remapid role IDs observed live on tucana Android 16 ROM
    private val KNOWN_ROLE_IDS = listOf(0, 1, 20, 21, 22, 23, 60, 61, 62, 63, 100, 101, 102, 120, 180)

    var lastListedCameraIds: List<String> = emptyList()
        private set
    var lastHiddenProbeErrors: Map<String, String> = emptyMap()
        private set

    fun scan(cameraManager: CameraManager): List<CamDeviceInfo> {
        VendorTagBridge.probeReflection()
        val listedIds = runCatching { cameraManager.cameraIdList }.getOrDefault(emptyArray()).toList()
        lastListedCameraIds = listedIds

        val probeSet = LinkedHashSet<String>()
        probeSet.addAll(listedIds)
        // Probe both sequential IDs (0..14) and remapid Xiaomi role IDs (20..180)
        for (i in 0..14) probeSet.add(i.toString())
        for (role in KNOWN_ROLE_IDS) probeSet.add(role.toString())

        val hiddenErrors = LinkedHashMap<String, String>()
        val rawInfos = probeSet.mapNotNull { id ->
            val inList = id in listedIds
            val attempt = runCatching {
                val c = cameraManager.getCameraCharacteristics(id)
                buildInfo(id, c, listedInIdList = inList)
            }
            attempt.onFailure { t ->
                if (!inList) {
                    hiddenErrors[id] = "${t.javaClass.simpleName}: ${t.message ?: "refusé"}"
                }
            }
            attempt.getOrNull()
        }
        lastHiddenProbeErrors = hiddenErrors
        TucanaLogger.info(
            "INVENTORY",
            "Scan complete: ${rawInfos.size} cameras (${listedIds.size} listed)",
            if (hiddenErrors.isEmpty()) "hiddenErrors=0" else "hiddenErrors=${hiddenErrors.keys.joinToString()}"
        )
        return classifyWithHeuristics(rawInfos)
    }

    private fun buildInfo(id: String, c: CameraCharacteristics, listedInIdList: Boolean): CamDeviceInfo {
        val rolesArray = VendorTagBridge.getChar(
            c,
            VendorTagBridge.Tags.CAMERA_ROLE_IDS,
            IntArray::class.java
        )
        val role = rolesArray?.firstOrNull() ?: VendorTagBridge.getChar(
            c,
            VendorTagBridge.Tags.CAMERA_ROLE_ID,
            Int::class.java
        ) ?: -1

        val logicalType = VendorTagBridge.getChar(
            c,
            VendorTagBridge.Tags.LOGICAL_CAMERA_TYPE,
            Byte::class.java
        )?.toInt() ?: 0

        // ETAPE1 §1.3: real HAL exposes org.codeaurora.qcamera3.quadra_cfa.is_qcfa_sensor (Byte = 1)
        val qtiQcfaByte = VendorTagBridge.getChar(
            c,
            VendorTagBridge.Tags.QTI_IS_QCFA_SENSOR,
            Byte::class.java
        )?.toInt() ?: -1

        val qcfaSupported = (qtiQcfaByte == 1) ||
            (VendorTagBridge.getChar(c, VendorTagBridge.Tags.IS_QCFA_SENSOR, Boolean::class.java) == true) ||
            (VendorTagBridge.getChar(c, VendorTagBridge.Tags.IS_QCFA_SENSOR, Byte::class.java)?.toInt() == 1) ||
            (VendorTagBridge.getChar(c, VendorTagBridge.Tags.IS_QCFA_SENSOR, Int::class.java) == 1)

        val facing = c.get(CameraCharacteristics.LENS_FACING)
            ?: CameraCharacteristics.LENS_FACING_BACK
        val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 4.0f
        val aperture = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull() ?: 2.0f
        val phys = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val physW = phys?.width ?: 5.0f
        val physH = phys?.height ?: 3.75f
        val pixelArray = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE) ?: Size(4000, 3000)
        val activeRect = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            ?: Rect(0, 0, pixelArray.width, pixelArray.height)
        val maxZoom = c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 10.0f
        val zoomRange = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        } else null
        val minFocus = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0.0f
        val afModes = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.toList().orEmpty()
        val oisModes = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
        val hasOis = oisModes?.contains(CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON) == true
        val hasFlash = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        val supportsRaw = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)
        val supportsHighSpeed = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO)
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val jpegSizes = runCatching { map?.getOutputSizes(ImageFormat.JPEG) }.getOrNull().orEmpty()
            .sortedByDescending { it.width.toLong() * it.height.toLong() }
        val maxJpeg = jpegSizes.firstOrNull()
        val jpegSummary = jpegSizes.take(6).map { "${it.width}x${it.height}" }

        val qcfaConfigs = VendorTagBridge.getChar(c, VendorTagBridge.Tags.QCFA_STREAM_CONFIGS, IntArray::class.java)
        val xiaomiConfigs = VendorTagBridge.getChar(c, VendorTagBridge.Tags.XIAOMI_STREAM_CONFIGS, IntArray::class.java)
        val xiaomiSrConfigs = VendorTagBridge.getChar(c, VendorTagBridge.Tags.XIAOMI_SR_STREAM_CONFIGS, IntArray::class.java)
        val qcfaMaxJpeg = parseMaxOutputSize(qcfaConfigs, ImageFormat.JPEG)
            ?: parseMaxOutputSize(qcfaConfigs, ImageFormat.YUV_420_888)
        val xiaomiMaxJpeg = parseMaxOutputSize(xiaomiConfigs, ImageFormat.JPEG)
        val xiaomiSrMaxJpeg = parseMaxOutputSize(xiaomiSrConfigs, ImageFormat.JPEG)

        val rawSizes = runCatching { map?.getOutputSizes(ImageFormat.RAW_SENSOR) }.getOrNull().orEmpty()
            .sortedByDescending { it.width.toLong() * it.height.toLong() }
            .take(4).map { "${it.width}x${it.height}" }
        val videoSizes = runCatching { map?.getOutputSizes(MediaRecorder::class.java) }.getOrNull().orEmpty()
            .sortedByDescending { it.width.toLong() * it.height.toLong() }
            .take(6).map { "${it.width}x${it.height}" }
        val previewSizes = runCatching { map?.getOutputSizes(SurfaceTexture::class.java) }.getOrNull().orEmpty()
            .filter { it.width <= 1920 }
            .sortedByDescending { it.width.toLong() * it.height.toLong() }
            .take(6).map { "${it.width}x${it.height}" }

        val sensorOrientation = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val hwLevel = when (c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
            else -> "UNKNOWN"
        }
        val aeCompRange = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        val aeCompStep = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f
        val videoStabModes = c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.toList().orEmpty()
        val controlModes = c.get(CameraCharacteristics.CONTROL_AVAILABLE_MODES)?.toList().orEmpty()
        val edgeModes = c.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)?.toList().orEmpty()
        val nrModes = c.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)?.toList().orEmpty()
        val maxStreams = "${c.get(CameraCharacteristics.REQUEST_MAX_NUM_OUTPUT_RAW) ?: -1}/" +
            "${c.get(CameraCharacteristics.REQUEST_MAX_NUM_OUTPUT_PROC) ?: -1}/" +
            "${c.get(CameraCharacteristics.REQUEST_MAX_NUM_OUTPUT_PROC_STALLING) ?: -1}"

        val isoRange = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val expRange = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val fpsRanges = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList().orEmpty()

        val diagMm = hypot(physW.toDouble(), physH.toDouble()).toFloat().coerceAtLeast(0.01f)
        val dfovDeg = (2.0 * atan((diagMm / (2.0 * focal.coerceAtLeast(0.01f))).toDouble()) * 180.0 / PI).toFloat()
        val equiv35 = focal * 43.2666153f / diagMm

        return CamDeviceInfo(
            id = id,
            roleId = role,
            logicalCameraType = logicalType,
            facing = facing,
            lensKind = mapRoleToLens(role, facing),
            focalLengthMm = focal,
            aperture = aperture,
            physicalWidthMm = physW,
            physicalHeightMm = physH,
            pixelArraySize = pixelArray,
            activeArrayRect = activeRect,
            maxDigitalZoom = maxZoom,
            zoomRatioMin = zoomRange?.lower ?: 1.0f,
            zoomRatioMax = zoomRange?.upper ?: maxZoom,
            minFocusDistance = minFocus,
            availableAfModes = afModes,
            hasOis = hasOis,
            hasFlash = hasFlash,
            supportsRaw = supportsRaw,
            supportsHighSpeed = supportsHighSpeed,
            supportsQcfaTag = qcfaSupported,
            qtiQcfaValue = qtiQcfaByte,
            isoRange = isoRange,
            exposureRangeNs = expRange,
            availableFpsRanges = fpsRanges,
            maxJpegSize = maxJpeg,
            jpegSizesSummary = jpegSummary,
            qcfaMaxJpegSize = qcfaMaxJpeg,
            xiaomiMaxJpegSize = xiaomiMaxJpeg,
            dfovDeg = dfovDeg,
            equiv35mm = equiv35,
            listedInIdList = listedInIdList,
            sensorOrientation = sensorOrientation,
            hardwareLevel = hwLevel,
            aeCompRange = aeCompRange,
            aeCompStep = aeCompStep,
            vendorRoleIds = rolesArray?.toList().orEmpty(),
            rawSizesSummary = rawSizes,
            videoSizesSummary = videoSizes,
            previewSizesSummary = previewSizes,
            xiaomiSrMaxJpegSize = xiaomiSrMaxJpeg,
            availableVideoStabModes = videoStabModes,
            availableControlModes = controlModes,
            availableEdgeModes = edgeModes,
            availableNoiseReductionModes = nrModes,
            maxOutputStreamsRawProcStall = maxStreams
        )
    }

    /**
     * Parses Qualcomm/Xiaomi int[] stream configuration arrays:
     * quadruplets [format, width, height, input(1)/output(0)].
     */
    private fun parseMaxOutputSize(raw: IntArray?, targetFormat: Int): Size? {
        if (raw == null || raw.size < 4) return null
        var best: Size? = null
        var bestArea = 0L
        var i = 0
        while (i + 3 < raw.size) {
            val fmt = raw[i]
            val w = raw[i + 1]
            val h = raw[i + 2]
            val isInput = raw[i + 3]
            if (isInput == 0 && (fmt == targetFormat || targetFormat == ImageFormat.JPEG && fmt == 33)) {
                val area = w.toLong() * h.toLong()
                if (w > 0 && h > 0 && area > bestArea) {
                    bestArea = area
                    best = Size(w, h)
                }
            }
            i += 4
        }
        return best
    }

    private fun mapRoleToLens(role: Int, facing: Int): LensKind = when (role) {
        TucanaRoles.MAIN_BACK -> LensKind.MAIN
        TucanaRoles.MAIN_FRONT -> LensKind.FRONT
        TucanaRoles.ULTRA_WIDE -> LensKind.ULTRA_WIDE
        TucanaRoles.TELE_2X -> LensKind.TELE_2X
        TucanaRoles.TELE_5X -> LensKind.TELE_5X
        TucanaRoles.MACRO -> LensKind.MACRO
        TucanaRoles.PHOTO_SAT,
        TucanaRoles.VIDEO_SAT,
        TucanaRoles.TRIPLE_SAT,
        TucanaRoles.STANDALONE_SAT -> LensKind.LOGICAL_SAT
        TucanaRoles.BOKEH,
        TucanaRoles.ULTRA_WIDE_BOKEH -> LensKind.LOGICAL_BOKEH
        TucanaRoles.VIRTUAL_BACK,
        TucanaRoles.VIRTUAL_FRONT,
        TucanaRoles.PARALLEL_VIRTUAL -> LensKind.LOGICAL_VIRTUAL
        else -> if (facing == CameraCharacteristics.LENS_FACING_FRONT) LensKind.FRONT else LensKind.MAIN
    }

    private fun classifyWithHeuristics(devices: List<CamDeviceInfo>): List<CamDeviceInfo> {
        // If vendor role tags already resolved meaningfully, trust them directly
        val hasRoles = devices.any { it.roleId >= 0 }
        if (hasRoles) return devices

        // Public heuristic fallback: group by optical signature, keep smallest maxZoom as standalone
        val grouped = devices.filter { it.facing == CameraCharacteristics.LENS_FACING_BACK }
            .groupBy { d ->
                "${round(d.focalLengthMm * 100)}_${round(d.physicalWidthMm * 100)}_${round(d.pixelArraySize.width.toFloat())}"
            }

        val standaloneBackIds = grouped.values.map { group ->
            group.minByOrNull { it.maxDigitalZoom }?.id ?: group.first().id
        }.toSet()

        val standaloneBack = devices.filter { it.id in standaloneBackIds }
        val sortedByFov = standaloneBack.sortedByDescending { it.dfovDeg }

        val assigned = mutableMapOf<String, LensKind>()
        sortedByFov.forEach { d ->
            val diag = hypot(d.physicalWidthMm.toDouble(), d.physicalHeightMm.toDouble())
            when {
                diag < 2.5 || (d.pixelArraySize.width <= 1600 && d.pixelArraySize.height <= 1200) ->
                    assigned[d.id] = LensKind.MACRO
                d.dfovDeg >= 92f ->
                    assigned[d.id] = LensKind.ULTRA_WIDE
                d.dfovDeg <= 32f ->
                    assigned[d.id] = LensKind.TELE_5X
                d.dfovDeg <= 55f ->
                    assigned[d.id] = LensKind.TELE_2X
                else ->
                    assigned[d.id] = LensKind.MAIN
            }
        }

        return devices.map { d ->
            when {
                d.facing == CameraCharacteristics.LENS_FACING_FRONT -> {
                    val isVirtual = d.maxDigitalZoom > 15f
                    d.copy(
                        lensKind = if (isVirtual) LensKind.LOGICAL_VIRTUAL else LensKind.FRONT,
                        logicalCameraType = if (isVirtual) 6 else 0
                    )
                }
                d.id in assigned -> d.copy(lensKind = assigned[d.id]!!, logicalCameraType = 0)
                else -> {
                    val logicalKind = when {
                        d.id == "7" || d.id == "9" -> LensKind.LOGICAL_BOKEH
                        d.maxDigitalZoom >= 40f -> LensKind.LOGICAL_SAT
                        else -> LensKind.LOGICAL_VIRTUAL
                    }
                    d.copy(
                        lensKind = logicalKind,
                        logicalCameraType = if (logicalKind == LensKind.LOGICAL_BOKEH) 1 else 2
                    )
                }
            }
        }
    }

    /**
     * Exact unclamped crop formula from MiuiCamera HybridZoomingSystem.toCropRegion().
     * Intentionally allows negative coordinates when ratio < 1.0f on logical SAT devices
     * (e.g. 0.6x on 6016x4512 -> Rect(-2005,-1503,8021,6015)) so CamX switches master to UW.
     */
    fun toCropRegion(ratio: Float, active: Rect): Rect {
        val safeRatio = ratio.coerceAtLeast(0.1f)
        val cx = active.width() / 2
        val cy = active.height() / 2
        val hw = (active.width() / (2f * safeRatio)).toInt()
        val hh = (active.height() / (2f * safeRatio)).toInt()
        return Rect(cx - hw, cy - hh, cx + hw, cy + hh)
    }

    fun isLogicalSatDevice(info: CamDeviceInfo?): Boolean {
        if (info == null) return false
        return info.lensKind == LensKind.LOGICAL_SAT ||
            info.roleId == TucanaRoles.STANDALONE_SAT ||
            info.roleId == TucanaRoles.TRIPLE_SAT ||
            info.roleId == TucanaRoles.PHOTO_SAT ||
            info.roleId == TucanaRoles.VIDEO_SAT
    }

    fun isLogicalBokehDevice(info: CamDeviceInfo?): Boolean {
        if (info == null) return false
        return info.lensKind == LensKind.LOGICAL_BOKEH ||
            info.roleId == TucanaRoles.BOKEH ||
            info.roleId == TucanaRoles.ULTRA_WIDE_BOKEH
    }

    /**
     * Picks the single logical SAT device matching MiuiCamera live priority:
     * Photo/AI: 180 (STANDALONE_SAT) -> 120 (TRIPLE_SAT) -> 60 (PHOTO_SAT) -> fallback ID "6"
     * Video:    62 (VIDEO_SAT) -> 180 (STANDALONE_SAT) -> fallback ID "8"
     * Never selects bokeh logical devices (61 / 63).
     */
    fun pickContinuousSatDevice(
        devices: List<CamDeviceInfo>,
        isVideo: Boolean,
        failedLogicalIds: Set<String> = emptySet()
    ): CamDeviceInfo? {
        val roleOrder = if (isVideo) {
            listOf(TucanaRoles.VIDEO_SAT, TucanaRoles.STANDALONE_SAT)
        } else {
            listOf(TucanaRoles.STANDALONE_SAT, TucanaRoles.TRIPLE_SAT, TucanaRoles.PHOTO_SAT)
        }
        for (role in roleOrder) {
            val found = devices.firstOrNull {
                it.roleId == role &&
                    it.id !in failedLogicalIds &&
                    !isLogicalBokehDevice(it)
            }
            if (found != null) return found
        }
        val legacyFallbackId = if (isVideo) "8" else "6"
        return devices.firstOrNull {
            it.id == legacyFallbackId &&
                !it.isStandalone &&
                !isLogicalBokehDevice(it) &&
                it.id !in failedLogicalIds
        }
    }

    fun pickLogicalBokehDevice(
        devices: List<CamDeviceInfo>,
        failedLogicalIds: Set<String> = emptySet()
    ): CamDeviceInfo? =
        devices.firstOrNull { it.roleId == TucanaRoles.BOKEH && it.id !in failedLogicalIds }
            ?: devices.firstOrNull { it.id == "7" && !it.isStandalone && it.id !in failedLogicalIds }

    fun resolveZoom(
        requestedRatio: Float,
        devices: List<CamDeviceInfo>,
        preferSat: Boolean,
        satAvailable: Boolean,
        isVideo: Boolean,
        failedLogicalIds: Set<String> = emptySet()
    ): ZoomResolution {
        val ratio = requestedRatio.coerceIn(0.6f, if (preferSat && satAvailable) ZOOM_SAT_MAX else ZOOM_PUBLIC_MAX)
        val satDev = pickContinuousSatDevice(devices, isVideo, failedLogicalIds)

        if (preferSat && satAvailable && satDev != null) {
            return ZoomResolution(
                cameraId = satDev.id,
                lensKind = lensForDisplayRatio(ratio),
                requestedRatio = ratio,
                effectiveDeviceZoom = ratio,
                usingSat = true
            )
        }

        val uw = devices.firstOrNull { it.lensKind == LensKind.ULTRA_WIDE && it.isStandalone }
        val main = devices.firstOrNull { it.lensKind == LensKind.MAIN && it.isStandalone } ?: devices.firstOrNull()
        val tele2x = devices.firstOrNull { it.lensKind == LensKind.TELE_2X && it.isStandalone }
        val tele5x = devices.firstOrNull { it.lensKind == LensKind.TELE_5X && it.isStandalone }

        return when {
            ratio <= ZOOM_UW_MAX && uw != null -> ZoomResolution(
                cameraId = uw.id,
                lensKind = LensKind.ULTRA_WIDE,
                requestedRatio = ratio,
                effectiveDeviceZoom = (ratio / OPTICAL_UW).coerceIn(1.0f, uw.maxDigitalZoom),
                usingSat = false
            )
            ratio >= ZOOM_TELE_5X_MIN && tele5x != null -> ZoomResolution(
                cameraId = tele5x.id,
                lensKind = LensKind.TELE_5X,
                requestedRatio = ratio,
                effectiveDeviceZoom = (ratio / OPTICAL_TELE_5X).coerceIn(1.0f, tele5x.maxDigitalZoom),
                usingSat = false
            )
            ratio >= ZOOM_TELE_2X_MIN && tele2x != null -> ZoomResolution(
                cameraId = tele2x.id,
                lensKind = LensKind.TELE_2X,
                requestedRatio = ratio,
                effectiveDeviceZoom = (ratio / OPTICAL_TELE_2X).coerceIn(1.0f, tele2x.maxDigitalZoom),
                usingSat = false
            )
            else -> ZoomResolution(
                cameraId = main?.id ?: "0",
                lensKind = LensKind.MAIN,
                requestedRatio = ratio,
                effectiveDeviceZoom = ratio.coerceIn(1.0f, main?.maxDigitalZoom ?: 10.0f),
                usingSat = false
            )
        }
    }

    private fun lensForDisplayRatio(ratio: Float): LensKind = when {
        ratio <= ZOOM_UW_MAX -> LensKind.ULTRA_WIDE
        ratio >= ZOOM_TELE_5X_MIN -> LensKind.TELE_5X
        ratio >= ZOOM_TELE_2X_MIN -> LensKind.TELE_2X
        else -> LensKind.MAIN
    }
}
