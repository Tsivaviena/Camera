package com.tucana.camera.core

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import java.lang.reflect.Constructor
import java.util.concurrent.ConcurrentHashMap

/**
 * Safe reflection bridge for Qualcomm/Xiaomi vendor tags.
 * Never throws: unsupported keys or blocked hiddenapi constructors are cached once.
 */
object VendorTagBridge {
    private object MissingKey
    private val charKeyCache = ConcurrentHashMap<String, Any>()
    private val reqKeyCache = ConcurrentHashMap<String, Any>()
    private val resKeyCache = ConcurrentHashMap<String, Any>()

    private class MutableTagStat(
        val kind: String,
        val name: String,
        @Volatile var okCount: Int = 0,
        @Volatile var nullOrMissCount: Int = 0,
        @Volatile var failCount: Int = 0,
        @Volatile var lastValue: String = "",
        @Volatile var lastError: String = ""
    )

    private val tagStats = ConcurrentHashMap<String, MutableTagStat>()

    @Volatile
    private var reflectionBlocked: Boolean = false

    @Volatile
    var reflectionError: String = ""
        private set

    val isReflectionAvailable: Boolean
        get() = !reflectionBlocked

    private fun recordTag(kind: String, name: String, ok: Boolean, miss: Boolean = false, value: String? = null, error: String? = null) {
        val id = "$kind|$name"
        val stat = tagStats.getOrPut(id) { MutableTagStat(kind, name) }
        if (ok) {
            stat.okCount++
            if (value != null) stat.lastValue = value.take(120)
        } else if (miss) {
            stat.nullOrMissCount++
        } else {
            stat.failCount++
        }
        if (!error.isNullOrBlank()) stat.lastError = error.take(160)
    }

    fun getDiagnostics(): List<VendorTagDiag> = tagStats.values
        .map {
            VendorTagDiag(
                kind = it.kind,
                name = it.name,
                okCount = it.okCount,
                missCount = it.nullOrMissCount,
                failCount = it.failCount,
                lastValue = it.lastValue,
                lastError = it.lastError
            )
        }
        .sortedWith(compareBy({ it.kind }, { it.name }))

    fun resetDiagnostics() {
        tagStats.clear()
    }

    private val charConstructor: Constructor<CameraCharacteristics.Key<*>>? by lazy {
        runCatching {
            CameraCharacteristics.Key::class.java
                .getDeclaredConstructor(String::class.java, Class::class.java)
                .apply { isAccessible = true }
        }.onFailure { t ->
            reflectionBlocked = true
            reflectionError = "${t.javaClass.simpleName}: ${t.message ?: ""}"
        }.getOrNull()
    }

    private val reqConstructor: Constructor<CaptureRequest.Key<*>>? by lazy {
        runCatching {
            CaptureRequest.Key::class.java
                .getDeclaredConstructor(String::class.java, Class::class.java)
                .apply { isAccessible = true }
        }.onFailure { t ->
            reflectionBlocked = true
            reflectionError = "${t.javaClass.simpleName}: ${t.message ?: ""}"
        }.getOrNull()
    }

    private val resConstructor: Constructor<CaptureResult.Key<*>>? by lazy {
        runCatching {
            CaptureResult.Key::class.java
                .getDeclaredConstructor(String::class.java, Class::class.java)
                .apply { isAccessible = true }
        }.onFailure { t ->
            reflectionBlocked = true
            reflectionError = "${t.javaClass.simpleName}: ${t.message ?: ""}"
        }.getOrNull()
    }

    @Suppress("UNCHECKED_CAST")
    fun <T> getChar(
        characteristics: CameraCharacteristics,
        name: String,
        type: Class<T>
    ): T? {
        if (reflectionBlocked) {
            recordTag("CHAR", name, ok = false, error = reflectionError.ifBlank { "reflection blocked" })
            return null
        }
        val cacheId = "$name|${type.name}"
        val cached = charKeyCache[cacheId]
        val key: CameraCharacteristics.Key<*> = if (cached != null) {
            if (cached === MissingKey) return null
            cached as CameraCharacteristics.Key<*>
        } else {
            val created = runCatching {
                charConstructor?.newInstance(name, type)
            }.onFailure { t ->
                recordTag("CHAR", name, ok = false, error = "${t.javaClass.simpleName}: ${t.message}")
            }.getOrNull()
            if (created == null) {
                charKeyCache[cacheId] = MissingKey
                return null
            }
            charKeyCache[cacheId] = created
            created
        }

        return runCatching {
            val v = characteristics.get(key as CameraCharacteristics.Key<T>)
            if (v != null) {
                val summary = if (v is IntArray) v.take(12).joinToString(",") else v.toString()
                recordTag("CHAR", name, ok = true, value = summary)
            } else {
                recordTag("CHAR", name, ok = false, miss = true)
            }
            v
        }.onFailure { t ->
            recordTag("CHAR", name, ok = false, error = "${t.javaClass.simpleName}: ${t.message}")
        }.getOrNull()
    }

    @Suppress("UNCHECKED_CAST")
    fun <T> setReq(
        builder: CaptureRequest.Builder,
        name: String,
        type: Class<T>,
        value: T
    ): Boolean {
        if (reflectionBlocked) {
            recordTag("REQ", name, ok = false, error = reflectionError.ifBlank { "reflection blocked" })
            return false
        }
        val cacheId = "$name|${type.name}"
        val cached = reqKeyCache[cacheId]
        val key: CaptureRequest.Key<*> = if (cached != null) {
            if (cached === MissingKey) return false
            cached as CaptureRequest.Key<*>
        } else {
            val created = runCatching {
                reqConstructor?.newInstance(name, type)
            }.onFailure { t ->
                recordTag("REQ", name, ok = false, error = "${t.javaClass.simpleName}: ${t.message}")
            }.getOrNull()
            if (created == null) {
                reqKeyCache[cacheId] = MissingKey
                return false
            }
            reqKeyCache[cacheId] = created
            created
        }

        return runCatching {
            builder.set(key as CaptureRequest.Key<T>, value)
            recordTag("REQ", name, ok = true, value = value?.toString())
            true
        }.onFailure { t ->
            recordTag("REQ", name, ok = false, error = "${t.javaClass.simpleName}: ${t.message}")
        }.getOrDefault(false)
    }

    @Suppress("UNCHECKED_CAST")
    fun <T> getRes(
        result: CaptureResult,
        name: String,
        type: Class<T>
    ): T? {
        if (reflectionBlocked) return null
        val cacheId = "$name|${type.name}"
        val cached = resKeyCache[cacheId]
        val key: CaptureResult.Key<*> = if (cached != null) {
            if (cached === MissingKey) return null
            cached as CaptureResult.Key<*>
        } else {
            val created = runCatching {
                resConstructor?.newInstance(name, type)
            }.getOrNull()
            if (created == null) {
                resKeyCache[cacheId] = MissingKey
                return null
            }
            resKeyCache[cacheId] = created
            created
        }

        return runCatching {
            val v = result.get(key as CaptureResult.Key<T>)
            if (v != null) {
                recordTag("RES", name, ok = true, value = v.toString())
            } else {
                recordTag("RES", name, ok = false, miss = true)
            }
            v
        }.onFailure { t ->
            recordTag("RES", name, ok = false, error = "${t.javaClass.simpleName}: ${t.message}")
        }.getOrNull()
    }

    fun probeReflection() {
        // Trigger lazy constructor lookup once safely
        charConstructor
        reqConstructor
        resConstructor
    }

    // Exact Tucana vendor tag names from TUCANA_CAMERA_LOGIQUES analysis
    object Tags {
        const val CAMERA_ROLE_ID = "com.xiaomi.cameraid.role.cameraId"
        const val CAMERA_ROLE_IDS = "com.xiaomi.cameraid.role.cameraIds"
        const val LOGICAL_CAMERA_TYPE = "org.codeaurora.qcamera3.logicalCameraType.logical_camera_type"
        const val IS_QCFA_SENSOR = "com.xiaomi.qcfa.supported"
        const val QTI_IS_QCFA_SENSOR = "org.codeaurora.qcamera3.quadra_cfa.is_qcfa_sensor"
        const val QCFA_ACTIVE_ARRAY = "org.codeaurora.qcamera3.quadra_cfa.activeArraySize"
        const val QCFA_STREAM_CONFIGS = "org.codeaurora.qcamera3.quadra_cfa.availableStreamConfigurations"
        const val XIAOMI_STREAM_CONFIGS = "com.xiaomi.scaler.availableStreamConfigurations"
        const val XIAOMI_SR_STREAM_CONFIGS = "com.xiaomi.scaler.availableSuperResolutionStreamConfigurations"
        const val TELE_OIS_SUPPORTED = "com.xiaomi.camera.supportedfeatures.TeleOisSupported"
        const val SUPPORT_SAT_FUSION = "xiaomi.capturefusion.supportCPFusion"
        const val MIVI_SUPER_NIGHT_MASK = "xiaomi.capabilities.MIVISuperNightSupportMask"
        const val EIS_PREVIEW_SUPPORTED = "com.xiaomi.capabilities.videoStabilization.previewSupported"
        const val SUPPORTED_HDR_TYPE = "com.xiaomi.camera.supportedfeatures.supportedAlgoEngineHdr"

        // CaptureRequest vendor tags
        const val REMOSAIC_ENABLED = "xiaomi.remosaic.enabled"
        const val SUPER_RESOLUTION_ENABLED = "xiaomi.superResolution.enabled"
        const val MFNR_ENABLED = "xiaomi.mfnr.enabled"
        const val MFNR_FRAME_NUM = "xiaomi.mfnr.frameNum"
        const val HHT_ENABLED = "xiaomi.hht.enabled"
        const val ST_ENABLED = "xiaomi.smoothTransition.enabled"
        const val ST_FALLBACK = "xiaomi.smoothTransition.fallback"
        const val ST_FAST_ZOOM_IN = "xiaomi.smoothTransition.fastZoomIn"
        const val ST_DISABLE_FALLBACK = "xiaomi.smoothTransition.disablefallback"
        const val SAT_IS_ZOOMING = "xiaomi.satIsZooming.satIsZooming"
        const val SAT_TARGET_ZOOM = "xiaomi.sat.targetzoom"
        const val SAT_FUSION_ON = "xiaomi.capturefusion.isFusionOn"
        const val SAT_FUSION_IMAGE_TYPE = "xiaomi.capturefusion.imageType"
        const val EXTENDED_MAX_ZOOM = "org.codeaurora.qcamera3.sessionParameters.ExtendedMaxZoom"
        const val UW_DISTORTION_ENABLE = "xiaomi.distortion.ultraWideDistortionEnable"
        const val UW_DISTORTION_LEVEL = "xiaomi.distortion.ultraWideDistortionLevel"
        const val MACRO_MODE_ENABLED = "xiaomi.MacroMode.enabled"
        const val BOKEH_SINGLE_ENABLED = "xiaomi.bokeh.enabled"
        const val BOKEH_DUAL_ENABLED = "xiaomi.bokehrear.enabled"
        const val BOKEH_F_NUMBER = "xiaomi.bokeh.fNumberApplied"
        const val BOKEH_HDR_ENABLED = "xiaomi.bokeh.hdrEnabled"
        const val HDR_ENABLED = "xiaomi.hdr.enabled"
        const val HDR_CHECKER_ENABLED = "xiaomi.hdr.hdrChecker.enabled"
        const val HDR_MODE = "xiaomi.hdr.hdrMode"
        const val SUPER_NIGHT_ENABLED = "xiaomi.supernight.enabled"
        const val SUPER_NIGHT_RAW_ENABLED = "xiaomi.supernight.raw.enabled"
        const val VIDEO_FILTER_ID = "xiaomi.videofilter.filterApplied"
        const val COLOR_ENHANCE_ENABLED = "xiaomi.colorenhancement.enabled"
        const val AI_SCENE_ENABLED = "xiaomi.ai.asd.enabled"
        const val AI_MOON_EFFECT = "xiaomi.ai.asd.AiMoonEffectEnabled"
        const val LENS_DIRTY_DETECT = "xiaomi.ai.add.enabled"
        const val FRONT_MIRROR = "xiaomi.flip.enabled"
        const val SCREEN_LIGHT_HINT = "xiaomi.snapshot.front.ScreenLighting.enabled"
        const val PRO_SHARPNESS = "org.codeaurora.qcamera3.sharpness.strength"
        const val PRO_CONTRAST = "org.codeaurora.qcamera3.contrast.level"
        const val PRO_SATURATION = "org.codeaurora.qcamera3.saturation.use_saturation"
        const val PRO_CUSTOM_WB_CCT = "xiaomi.camera.awb.cct"
        const val WATERMARK_TIME = "xiaomi.watermark.time"

        // CaptureResult vendor tags
        const val RES_REMOSAIC_DETECTED = "xiaomi.remosaic.detected"
        const val RES_AI_SCENE_DETECTED = "xiaomi.ai.asd.sceneDetected"
        const val RES_LENS_DIRTY_DETECTED = "xiaomi.ai.add.lensDirtyDetected"
        const val RES_SAT_MASTER_CAMERA_ID = "xiaomi.smoothTransition.masterCameraId"
        const val RES_ST_DETECTED = "xiaomi.smoothTransition.detected"
        const val RES_OPTICAL_ZOOM_META = "com.qti.chi.multicameraoutputmetadata.OutputMetadataOpticalZoom"
        const val RES_HDR_DETECTED = "xiaomi.hdr.hdrDetected"
        const val RES_SUPER_NIGHT_CHECKER = "xiaomi.supernight.checker"
        const val CAP_IS_ZOOM_RATIO_SUPPORTED = "xiaomi.capabilities.isZoomRatioSupported"
        const val CAP_SAT_ADAPTIVE_SNAPSHOT = "xiaomi.capabilities.satAdaptiveSnapshotSizeSupported"
    }
}
