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
    private val prefs = context.getSharedPreferences("tucana_hal_probe", Context.MODE_PRIVATE)
    private val rejected = mutableSetOf<Int>()
    private val accepted = mutableSetOf<Int>()
    val logs = CopyOnWriteArrayList<SessionAttemptLog>()

    init {
        prefs.getStringSet("rejected_sessions", emptySet())
            ?.mapNotNull { it.toIntOrNull() }
            ?.let { rejected.addAll(it) }
        prefs.getStringSet("accepted_sessions", emptySet())
            ?.mapNotNull { it.toIntOrNull() }
            ?.let { accepted.addAll(it) }
    }

    fun getRejected(): Set<Int> = rejected.toSet()
    fun getAccepted(): Set<Int> = accepted.toSet()

    fun resetCache() {
        rejected.clear()
        accepted.clear()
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

        val tryProprietary = preferredSessionType != SessionTypes.NORMAL &&
            preferredSessionType !in rejected

        if (tryProprietary) {
            attemptSession(
                device = device,
                modeName = modeName,
                sessionType = preferredSessionType,
                surfaces = validSurfaces,
                executor = executor,
                onSuccess = { session ->
                    accepted.add(preferredSessionType)
                    persist()
                    recordLog(modeName, device.id, preferredSessionType, preferredSessionType, "HAL_OK", "Accepté par la HAL")
                    onConfigured(session, preferredSessionType)
                },
                onError = { reason ->
                    rejected.add(preferredSessionType)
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
                accepted.add(SessionTypes.NORMAL)
                recordLog(modeName, device.id, requestedType, SessionTypes.NORMAL, "PUBLIC_OK", "Session normale active")
                onConfigured(session, SessionTypes.NORMAL)
            },
            onError = { reason ->
                recordLog(modeName, device.id, requestedType, SessionTypes.NORMAL, "ERROR", reason)
                onFailed("Échec session Camera2: $reason")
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
                            onSuccess(session)
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        if (!settled) {
                            settled = true
                            onError("onConfigureFailed (sessionType=$sessionType, mode=$modeName)")
                        }
                    }
                }
            )
            device.createCaptureSession(cfg)
        } catch (t: Throwable) {
            if (!settled) {
                settled = true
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
        while (logs.size > 40) {
            logs.removeAt(logs.lastIndex)
        }
    }

    private fun persist() {
        prefs.edit()
            .putStringSet("rejected_sessions", rejected.map { it.toString() }.toSet())
            .putStringSet("accepted_sessions", accepted.map { it.toString() }.toSet())
            .apply()
    }
}
