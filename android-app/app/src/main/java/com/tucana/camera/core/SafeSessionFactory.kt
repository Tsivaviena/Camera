package com.tucana.camera.core

import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.view.Surface
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor

/**
 * Crash-proof CaptureSession factory.
 * Tries MIUI proprietary sessionType once; caches rejected values so subsequent switches
 * immediately use SESSION_TYPE_NORMAL (0) with zero lag or crash loop.
 */
class SafeSessionFactory(context: Context) {
    private val prefs = context.getSharedPreferences("tucana_hal_probe_v2", Context.MODE_PRIVATE)
    private val rejectedPairs = mutableSetOf<String>()
    private val acceptedPairs = mutableSetOf<String>()
    private val failedLogicalIds = mutableSetOf<String>()
    val logs = CopyOnWriteArrayList<SessionAttemptLog>()

    init {
        prefs.getStringSet("rejected_session_pairs", emptySet())
            ?.let { rejectedPairs.addAll(it) }
        prefs.getStringSet("accepted_session_pairs", emptySet())
            ?.let { acceptedPairs.addAll(it) }
        prefs.getStringSet("failed_logical_camera_ids", emptySet())
            ?.let { failedLogicalIds.addAll(it) }
    }

    private fun pairKey(cameraId: String, sessionType: Int): String = "$cameraId:$sessionType"

    fun getRejected(): Set<Int> = rejectedPairs.mapNotNull { it.substringAfter(':', "").toIntOrNull() }.toSet()
    fun getAccepted(): Set<Int> = acceptedPairs.mapNotNull { it.substringAfter(':', "").toIntOrNull() }.toSet()
    fun getRejectedPairs(): Set<String> = rejectedPairs.toSet()
    fun getAcceptedPairs(): Set<String> = acceptedPairs.toSet()
    fun getFailedLogicalCameraIds(): Set<String> = failedLogicalIds.toSet()

    fun isPairRejected(cameraId: String, sessionType: Int): Boolean =
        pairKey(cameraId, sessionType) in rejectedPairs

    fun markPairRejected(cameraId: String, sessionType: Int, reason: String) {
        if (sessionType == SessionTypes.NORMAL) return
        val key = pairKey(cameraId, sessionType)
        acceptedPairs.remove(key)
        rejectedPairs.add(key)
        persist()
        TucanaLogger.warn("SESSION", "Blacklisted unstable pair $key", reason)
    }

    fun markLogicalCameraFailed(cameraId: String) {
        if (failedLogicalIds.add(cameraId)) {
            persist()
            TucanaLogger.warn("SESSION", "Persisted failed logical camera ID=$cameraId")
        }
    }

    fun resetCache() {
        rejectedPairs.clear()
        acceptedPairs.clear()
        failedLogicalIds.clear()
        prefs.edit().clear().apply()
    }

    fun createSessionSafe(
        device: CameraDevice,
        modeName: String,
        preferredSessionType: Int,
        surfaces: List<Surface>,
        executor: Executor,
        onConfigured: (CameraCaptureSession, Int) -> Unit,
        onFailed: (String) -> Unit
    ) {
        val validSurfaces = surfaces.filter { it.isValid }
        if (validSurfaces.isEmpty()) {
            onFailed("Aucune surface valide pour créer la session.")
            return
        }

        val key = pairKey(device.id, preferredSessionType)
        val tryProprietary = preferredSessionType != SessionTypes.NORMAL &&
            key !in rejectedPairs

        if (tryProprietary) {
            attemptSession(
                device = device,
                modeName = modeName,
                sessionType = preferredSessionType,
                surfaces = validSurfaces,
                executor = executor,
                onSuccess = { session ->
                    acceptedPairs.add(key)
                    persist()
                    recordLog(modeName, device.id, preferredSessionType, preferredSessionType, "HAL_OK", "Accepté par la HAL")
                    onConfigured(session, preferredSessionType)
                },
                onError = { reason ->
                    rejectedPairs.add(key)
                    persist()
                    recordLog(modeName, device.id, preferredSessionType, SessionTypes.NORMAL, "FALLBACK", reason)
                    val isFatalDisconnect = reason.contains("Broken pipe", ignoreCase = true) ||
                        reason.contains("CAMERA_DISCONNECTED", ignoreCase = true) ||
                        reason.contains("CAMERA_ERROR", ignoreCase = true)
                    if (isFatalDisconnect) {
                        onFailed("HAL a fermé la session ($reason) — réouverture en mode normal")
                    } else {
                        // Immediately fall back to standard public session on the same device
                        createNormalSession(device, modeName, preferredSessionType, validSurfaces, executor, onConfigured, onFailed)
                    }
                }
            )
        } else {
            createNormalSession(device, modeName, preferredSessionType, validSurfaces, executor, onConfigured, onFailed)
        }
    }

    private fun createNormalSession(
        device: CameraDevice,
        modeName: String,
        requestedType: Int,
        surfaces: List<Surface>,
        executor: Executor,
        onConfigured: (CameraCaptureSession, Int) -> Unit,
        onFailed: (String) -> Unit
    ) {
        attemptSession(
            device = device,
            modeName = modeName,
            sessionType = SessionTypes.NORMAL,
            surfaces = surfaces,
            executor = executor,
            onSuccess = { session ->
                acceptedPairs.add(pairKey(device.id, SessionTypes.NORMAL))
                persist()
                recordLog(modeName, device.id, requestedType, SessionTypes.NORMAL, "PUBLIC_OK", "Session normale active")
                onConfigured(session, SessionTypes.NORMAL)
            },
            onError = { reason ->
                recordLog(modeName, device.id, requestedType, SessionTypes.NORMAL, "ERROR", reason)
                onFailed("Échec session Camera2 (ID ${device.id}): $reason")
            }
        )
    }

    private fun attemptSession(
        device: CameraDevice,
        modeName: String,
        sessionType: Int,
        surfaces: List<Surface>,
        executor: Executor,
        onSuccess: (CameraCaptureSession) -> Unit,
        onError: (String) -> Unit
    ) {
        var settled = false
        val startedMs = System.currentTimeMillis()
        try {
            val outputs = surfaces.map { OutputConfiguration(it) }
            val cfg = SessionConfiguration(
                sessionType,
                outputs,
                executor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (!settled) {
                            settled = true
                            val elapsed = System.currentTimeMillis() - startedMs
                            TucanaLogger.info("SESSION", "Configured ID ${device.id} type=$sessionType ($modeName)", "${elapsed}ms · surfaces=${surfaces.size}")
                            onSuccess(session)
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        if (!settled) {
                            settled = true
                            val elapsed = System.currentTimeMillis() - startedMs
                            TucanaLogger.warn("SESSION", "ConfigureFailed ID ${device.id} type=$sessionType ($modeName)", "${elapsed}ms · surfaces=${surfaces.size}")
                            onError("onConfigureFailed (sessionType=$sessionType, mode=$modeName)")
                        }
                    }
                }
            )
            device.createCaptureSession(cfg)
        } catch (t: Throwable) {
            if (!settled) {
                settled = true
                TucanaLogger.error("SESSION", "Exception ID ${device.id} type=$sessionType ($modeName)", "", t)
                onError("${t.javaClass.simpleName}: ${t.message ?: "refusé"}")
            }
        }
    }

    private fun recordLog(
        mode: String,
        cameraId: String,
        requested: Int,
        actual: Int,
        status: String,
        detail: String
    ) {
        logs.add(0, SessionAttemptLog(mode, cameraId, requested, actual, status, detail))
        while (logs.size > 60) {
            logs.removeAt(logs.lastIndex)
        }
        val lvl = when (status) {
            "ERROR" -> "ERROR"
            "FALLBACK" -> "WARN"
            else -> "INFO"
        }
        TucanaLogger.log(lvl, "SESSION", "[$status] $mode ID=$cameraId req=$requested -> $actual", detail)
    }

    private fun persist() {
        prefs.edit()
            .putStringSet("rejected_session_pairs", rejectedPairs.toSet())
            .putStringSet("accepted_session_pairs", acceptedPairs.toSet())
            .putStringSet("failed_logical_camera_ids", failedLogicalIds.toSet())
            .apply()
    }
}
