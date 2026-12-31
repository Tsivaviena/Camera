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
    private val charKeyCache = ConcurrentHashMap<String, CameraCharacteristics.Key<*>?>()
    private val reqKeyCache = ConcurrentHashMap<String, CaptureRequest.Key<*>?>()
    private val resKeyCache = ConcurrentHashMap<String, CaptureResult.Key<*>?>()

    @Volatile
    private var reflectionBlocked: Boolean = false

    val isReflectionAvailable: Boolean
        get() = !reflectionBlocked

    private val charConstructor: Constructor<CameraCharacteristics.Key<*>>? by lazy {
        runCatching {
            CameraCharacteristics.Key::class.java
                .getDeclaredConstructor(String::class.java, Class::class.java)
                .apply { isAccessible = true }
        }.onFailure {
            reflectionBlocked = true
        }.getOrNull()
    }

    private val reqConstructor: Constructor<CaptureRequest.Key<*>>? by lazy {
        runCatching {
            CaptureRequest.Key::class.java
                .getDeclaredConstructor(String::class.java, Class::class.java)
                .apply { isAccessible = true }
        }.onFailure {
            reflectionBlocked = true
        }.getOrNull()
    }

    private val resConstructor: Constructor<CaptureResult.Key<*>>? by lazy {
        runCatching {
            CaptureResult.Key::class.java
                .getDeclaredConstructor(String::class.java, Class::class.java)
                .apply { isAccessible = true }
        }.onFailure {
            reflectionBlocked = true
        }.getOrNull()
    }

    @Suppress("UNCHECKED_CAST")
    fun <T> getChar(
        characteristics: CameraCharacteristics,
        name: String,
        type: Class<T>
    ): T? {
        if (reflectionBlocked) return null
        val cacheId = "$name|${type.name}"
        val key = charKeyCache.getOrPut(cacheId) {
            runCatching {
                charConstructor?.newInstance(name, type)
            }.getOrNull()
        } ?: return null

        return runCatching {
            characteristics.get(key as CameraCharacteristics.Key<T>)
        }.getOrNull()
    }

    @Suppress("UNCHECKED_CAST")
    fun <T> setReq(
        builder: CaptureRequest.Builder,
        name: String,
        type: Class<T>,
        value: T
    ): Boolean {
        if (reflectionBlocked) return false
        val cacheId = "$name|${type.name}"
        val key = reqKeyCache.getOrPut(cacheId) {
            runCatching {
                reqConstructor?.newInstance(name, type)
            }.getOrNull()
        } ?: return false

        return runCatching {
            builder.set(key as CaptureRequest.Key<T>, value)
            true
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
        val key = resKeyCache.getOrPut(cacheId) {
            runCatching {
                resConstructor?.newInstance(name, type)
            }.getOrNull()
        } ?: return null

        return runCatching {
            result.get(key as CaptureResult.Key<T>)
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
        const val SAT_IS_ZOOMING = "xiaomi.satIsZooming.satIsZooming"
        const val SAT_TARGET_ZOOM = "xiaomi.sat.targetzoom"
        const val SAT_FUSION_ON = "xiaomi.capturefusion.isFusionOn"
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
        const val RES_HDR_DETECTED = "xiaomi.hdr.hdrDetected"
        const val RES_SUPER_NIGHT_CHECKER = "xiaomi.supernight.checker"
    }
}
