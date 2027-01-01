package com.tucana.camera.core

import android.graphics.Rect
import android.util.Range
import android.util.Size

enum class CameraMode(
    val label: String,
    val preferredSessionType: Int,
    val sessionModeName: String
) {
    ULTRA_108MP("108 MP", SessionTypes.QCFA, "QCFA"),
    PORTRAIT("Portrait", SessionTypes.ALGO_UP_DUAL_BOKEH, "ALGO_UP_DUAL_BOKEH"),
    PHOTO("Photo", SessionTypes.MIUI_BACK, "MIUI_BACK"),
    PRO("Pro", SessionTypes.MANUAL, "MANUAL"),
    VIDEO("Vidéo", SessionTypes.VIDEO, "VIDEO"),
    NIGHT("Nuit", SessionTypes.SUPER_NIGHT, "SUPER_NIGHT"),
    FILTERS("Filtres", SessionTypes.MIUI_BACK, "MIUI_BACK"),
    AI_CAM("AI Cam", SessionTypes.ALGO_UP_SAT, "ALGO_UP_SAT")
}

object SessionTypes {
    const val NORMAL = 0
    const val HIGH_SPEED = 1
    const val MIUI_BACK = 32769
    const val PORTRAIT = 32770
    const val MANUAL = 32771
    const val VIDEO = 32772
    const val MIUI_FRONT = 32773
    const val QCFA = 32775
    const val PANORAMA = 32776
    const val VIDEO_BEAUTY = 32777
    const val SUPER_NIGHT = 32778
    const val VIDEO_SUPEREIS = 32781
    const val VIDEO_SUPEREISPRO = 32783
    const val HDR10 = 32804
    const val VIDEO_SUPER_NIGHT = 32817
    const val NORMAL_ULTRA_PIXEL = 33011
    const val AUTO_ZOOM = 33012
    const val PROFESSIONAL_ULTRA_PIXEL = 33013
    const val ALGO_UP_DUAL_BOKEH = 36864
    const val ALGO_UP_QCFA = 36865
    const val ALGO_UP_SAT = 36866
    const val ALGO_UP_SINGLE_BOKEH = 36867
    const val ALGO_UP_MANUAL = 36872
    const val ULTRA_PIXEL_SELF = 36873
    const val VIDEO_HDR = 61442
}

object TucanaRoles {
    const val MAIN_BACK = 0
    const val MAIN_FRONT = 1
    const val TELE_2X = 20
    const val ULTRA_WIDE = 21
    const val MACRO = 22
    const val TELE_5X = 23
    const val PHOTO_SAT = 60
    const val BOKEH = 61
    const val VIDEO_SAT = 62
    const val ULTRA_WIDE_BOKEH = 63
    const val VIRTUAL_BACK = 100
    const val VIRTUAL_FRONT = 101
    const val PARALLEL_VIRTUAL = 102
    const val TRIPLE_SAT = 120
    const val STANDALONE_SAT = 180
}

enum class LensKind(val shortLabel: String) {
    ULTRA_WIDE("0.6x"),
    MAIN("1x"),
    TELE_2X("2x"),
    TELE_5X("5x"),
    MACRO("Macro"),
    FRONT("Front"),
    LOGICAL_SAT("SAT"),
    LOGICAL_BOKEH("Bokeh"),
    LOGICAL_VIRTUAL("Virt")
}

enum class HdrMode(val label: String) {
    OFF("HDR Off"),
    AUTO("HDR Auto"),
    ON("HDR On")
}

enum class FlashMode(val label: String) {
    OFF("Flash Off"),
    AUTO("Auto"),
    ON("On"),
    TORCH("Torche")
}

enum class FilterPreset(
    val id: String,
    val label: String,
    val contrast: Float,
    val saturation: Float,
    val warmth: Float,
    val tintGreen: Float,
    val fade: Float,
    val mono: Boolean = false
) {
    NATURAL("natural", "Naturel", 1.0f, 1.0f, 0.0f, 0.0f, 0.0f),
    VIVID("vivid", "Éclatant", 1.12f, 1.28f, 0.03f, 0.0f, 0.0f),
    CINEMA("cinema", "Cinéma", 1.18f, 0.88f, -0.06f, 0.03f, 0.04f),
    GOLDEN("golden", "Heure dorée", 1.08f, 1.14f, 0.14f, -0.02f, 0.02f),
    NORDIC("nordic", "Nordique", 1.06f, 0.78f, -0.12f, 0.04f, 0.05f),
    MONO_CLASSIC("mono", "N&B Leica", 1.26f, 0.0f, 0.0f, 0.0f, 0.02f, mono = true),
    KODACHROME("kodak", "Argentique", 1.15f, 1.12f, 0.09f, 0.01f, 0.06f),
    NIGHT_NEON("night_neon", "Nocturne", 1.22f, 1.2f, -0.08f, -0.04f, 0.0f)
}

data class CamDeviceInfo(
    val id: String,
    val roleId: Int,
    val logicalCameraType: Int,
    val facing: Int,
    val lensKind: LensKind,
    val focalLengthMm: Float,
    val aperture: Float,
    val physicalWidthMm: Float,
    val physicalHeightMm: Float,
    val pixelArraySize: Size,
    val activeArrayRect: Rect,
    val maxDigitalZoom: Float,
    val zoomRatioMin: Float,
    val zoomRatioMax: Float,
    val minFocusDistance: Float,
    val availableAfModes: List<Int>,
    val hasOis: Boolean,
    val hasFlash: Boolean,
    val supportsRaw: Boolean,
    val supportsHighSpeed: Boolean,
    val supportsQcfaTag: Boolean,
    val qtiQcfaValue: Int,
    val isoRange: Range<Int>?,
    val exposureRangeNs: Range<Long>?,
    val availableFpsRanges: List<Range<Int>>,
    val maxJpegSize: Size?,
    val jpegSizesSummary: List<String>,
    val qcfaMaxJpegSize: Size?,
    val xiaomiMaxJpegSize: Size?,
    val dfovDeg: Float,
    val equiv35mm: Float,
    val listedInIdList: Boolean = true,
    val sensorOrientation: Int = 90,
    val hardwareLevel: String = "UNKNOWN",
    val aeCompRange: Range<Int>? = null,
    val aeCompStep: Float = 0f,
    val vendorRoleIds: List<Int> = emptyList(),
    val rawSizesSummary: List<String> = emptyList(),
    val videoSizesSummary: List<String> = emptyList(),
    val previewSizesSummary: List<String> = emptyList(),
    val xiaomiSrMaxJpegSize: Size? = null,
    val availableVideoStabModes: List<Int> = emptyList(),
    val availableControlModes: List<Int> = emptyList(),
    val availableEdgeModes: List<Int> = emptyList(),
    val availableNoiseReductionModes: List<Int> = emptyList(),
    val maxOutputStreamsRawProcStall: String = ""
) {
    val isStandalone: Boolean
        get() = logicalCameraType == 0
}

data class ZoomResolution(
    val cameraId: String,
    val lensKind: LensKind,
    val requestedRatio: Float,
    val effectiveDeviceZoom: Float,
    val usingSat: Boolean
)

data class ProParams(
    val autoIso: Boolean = true,
    val iso: Int = 200,
    val autoShutter: Boolean = true,
    val shutterNs: Long = 8_333_333L, // 1/120s
    val autoFocus: Boolean = true,
    val focusDistance: Float = 0.0f,
    val autoWb: Boolean = true,
    val wbKelvin: Int = 5500,
    val evStep: Int = 0,
    val captureRaw: Boolean = false
)

data class AiSceneResult(
    val sceneName: String,
    val source: String, // "HAL" or "App"
    val confidence: Float,
    val suggestedEvDelta: Int,
    val suggestedContrast: Float,
    val suggestedSaturation: Float,
    val lensDirtyWarning: Boolean = false
)

data class SessionAttemptLog(
    val mode: String,
    val cameraId: String,
    val requestedSessionType: Int,
    val actualSessionType: Int,
    val status: String,
    val detail: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class DiagLogEntry(
    val timestampMs: Long,
    val level: String,
    val category: String,
    val message: String,
    val detail: String = ""
)

data class VendorTagDiag(
    val kind: String,
    val name: String,
    val okCount: Int,
    val missCount: Int,
    val failCount: Int,
    val lastValue: String = "",
    val lastError: String = ""
)

data class ProbeReport(
    val deviceModel: String,
    val androidVersion: String,
    val sdkInt: Int,
    val packageName: String,
    val vendorTagReflectionAllowed: Boolean,
    val systemCameraGranted: Boolean,
    val listedCameraIds: List<String>,
    val auxSystemProps: Map<String, String>,
    val hiddenIdProbeErrors: Map<String, String>,
    val cameras: List<CamDeviceInfo>,
    val rejectedSessionTypes: Set<Int>,
    val acceptedSessionTypes: Set<Int>,
    val rejectedSessionPairs: Set<String> = emptySet(),
    val acceptedSessionPairs: Set<String> = emptySet(),
    val recentLogs: List<SessionAttemptLog>,
    val failedLogicalCameraIds: List<String> = emptyList(),
    val vendorTagStats: List<VendorTagDiag> = emptyList(),
    val diagEvents: List<DiagLogEntry> = emptyList(),
    val runtimeSnapshot: Map<String, Any?> = emptyMap(),
    val lastCrash: String? = null,
    val processExitReasons: List<String> = emptyList(),
    val vendorTagReflectionError: String = "",
    val generatedAtMs: Long = System.currentTimeMillis()
)

data class CameraUiState(
    val mode: CameraMode = CameraMode.PHOTO,
    val activeCameraId: String = "0",
    val activeLens: LensKind = LensKind.MAIN,
    val isFrontCamera: Boolean = false,
    val zoomRatio: Float = 1.0f,
    val maxZoomRatio: Float = 10.0f,
    val usingSatZoom: Boolean = false,
    val activePipelineLabel: String = "Camera2 Public",
    val hdrMode: HdrMode = HdrMode.AUTO,
    val flashMode: FlashMode = FlashMode.OFF,
    val portraitFNumber: Float = 2.0f,
    val activeFilter: FilterPreset = FilterPreset.NATURAL,
    val filterIntensity: Float = 0.85f,
    val watermarkEnabled: Boolean = true,
    val gridEnabled: Boolean = true,
    val mirrorFront: Boolean = true,
    val screenLightActive: Boolean = false,
    val isRecording: Boolean = false,
    val recordingSeconds: Int = 0,
    val video4k: Boolean = true,
    val eisEnabled: Boolean = true,
    val isCapturing: Boolean = false,
    val lastCaptureMessage: String? = null,
    val aiScene: AiSceneResult? = null,
    val proParams: ProParams = ProParams(),
    val histogram: FloatArray = FloatArray(32),
    val errorMessage: String? = null,
    val availablePhysicalLenses: List<CamDeviceInfo> = emptyList(),
    val hasHalQcfa: Boolean = false,
    val hasHalSat: Boolean = false,
    val hasHalBokeh: Boolean = false,
    val hasHalNight: Boolean = false,
    val hasHalRaw: Boolean = false,
    val activeSensorSupportsRaw: Boolean = false,
    val activeSensorSupportsAf: Boolean = true,
    val activeSensorIsoMin: Int = 100,
    val activeSensorIsoMax: Int = 3200,
    val activeSensorExposureMinNs: Long = 100_000L,
    val activeSensorExposureMaxNs: Long = 32_000_000_000L,
    val activeSensorMinFocusDistance: Float = 10.0f,
    val previewAspectRatio: Float = 3f / 4f,
    val experimentalLogicalMultiCam: Boolean = false,
    val satMasterCameraId: Int? = null
)
