package com.tucana.camera.core

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

object HalCapabilityProbe {

    private fun readSystemProp(key: String): String {
        return runCatching {
            val cls = Class.forName("android.os.SystemProperties")
            val m = cls.getMethod("get", String::class.java, String::class.java)
            (m.invoke(null, key, "") as? String).orEmpty()
        }.getOrDefault("")
    }

    fun buildReport(
        context: Context,
        devices: List<CamDeviceInfo>,
        sessionFactory: SafeSessionFactory,
        failedLogicalCameraIds: List<String> = emptyList(),
        activeSnapshot: Map<String, Any?> = emptyMap()
    ): ProbeReport {
        val sysCamGranted = ContextCompat.checkSelfPermission(
            context,
            "android.permission.SYSTEM_CAMERA"
        ) == PackageManager.PERMISSION_GRANTED

        val props = linkedMapOf(
            "vendor.camera.aux.packagelist" to readSystemProp("vendor.camera.aux.packagelist"),
            "persist.vendor.camera.privapp.list" to readSystemProp("persist.vendor.camera.privapp.list"),
            "camera.aux.packagelist" to readSystemProp("camera.aux.packagelist"),
            "vendor.camera.aux.packageblacklist" to readSystemProp("vendor.camera.aux.packageblacklist"),
            "vendor.camera.remapid" to readSystemProp("vendor.camera.remapid"),
            "camera.disable_zsl_mode" to readSystemProp("camera.disable_zsl_mode"),
            "persist.vendor.camera.expose.aux" to readSystemProp("persist.vendor.camera.expose.aux"),
            "ro.product.device" to readSystemProp("ro.product.device"),
            "ro.build.version.security_patch" to readSystemProp("ro.build.version.security_patch")
        )

        val runtime = LinkedHashMap<String, Any?>()
        runtime.putAll(TucanaLogger.buildEnvironmentSnapshot(context))
        runtime.putAll(activeSnapshot)

        return ProbeReport(
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})",
            androidVersion = Build.VERSION.RELEASE ?: "unknown",
            sdkInt = Build.VERSION.SDK_INT,
            packageName = context.packageName,
            vendorTagReflectionAllowed = VendorTagBridge.isReflectionAvailable,
            systemCameraGranted = sysCamGranted,
            listedCameraIds = TucanaInventory.lastListedCameraIds,
            auxSystemProps = props,
            hiddenIdProbeErrors = TucanaInventory.lastHiddenProbeErrors,
            cameras = devices,
            rejectedSessionTypes = sessionFactory.getRejected(),
            acceptedSessionTypes = sessionFactory.getAccepted(),
            rejectedSessionPairs = sessionFactory.getRejectedPairs(),
            acceptedSessionPairs = sessionFactory.getAcceptedPairs(),
            recentLogs = sessionFactory.logs.toList(),
            failedLogicalCameraIds = failedLogicalCameraIds,
            vendorTagStats = VendorTagBridge.getDiagnostics(),
            diagEvents = TucanaLogger.getEvents(),
            runtimeSnapshot = runtime,
            lastCrash = TucanaLogger.getLastCrash(),
            processExitReasons = TucanaLogger.getHistoricalExitReasons(context),
            vendorTagReflectionError = VendorTagBridge.reflectionError
        )
    }

    fun toJson(report: ProbeReport): String {
        val root = JSONObject()
        root.put("schemaVersion", 2)
        root.put("deviceModel", report.deviceModel)
        root.put("androidVersion", report.androidVersion)
        root.put("sdkInt", report.sdkInt)
        root.put("packageName", report.packageName)
        root.put("vendorTagReflectionAllowed", report.vendorTagReflectionAllowed)
        root.put("vendorTagReflectionError", report.vendorTagReflectionError)
        root.put("systemCameraGranted", report.systemCameraGranted)
        root.put("listedCameraIds", JSONArray(report.listedCameraIds))
        root.put("failedLogicalCameraIds", JSONArray(report.failedLogicalCameraIds))
        root.put("auxSystemProps", JSONObject(report.auxSystemProps))
        root.put("hiddenIdProbeErrors", JSONObject(report.hiddenIdProbeErrors))
        root.put("generatedAtMs", report.generatedAtMs)

        val runtimeObj = JSONObject()
        report.runtimeSnapshot.forEach { (k, v) ->
            when (v) {
                is Map<*, *> -> {
                    val sub = JSONObject()
                    v.forEach { (mk, mv) ->
                        if (mk != null) sub.put(mk.toString(), mv ?: JSONObject.NULL)
                    }
                    runtimeObj.put(k, sub)
                }
                is Collection<*> -> {
                    val arr = JSONArray()
                    v.forEach { item -> arr.put(item ?: JSONObject.NULL) }
                    runtimeObj.put(k, arr)
                }
                null -> runtimeObj.put(k, JSONObject.NULL)
                else -> runtimeObj.put(k, v)
            }
        }
        root.put("runtimeSnapshot", runtimeObj)
        root.put("lastCrash", report.lastCrash ?: JSONObject.NULL)
        root.put("processExitReasons", JSONArray(report.processExitReasons))

        val camerasArr = JSONArray()
        report.cameras.forEach { c ->
            camerasArr.put(JSONObject().apply {
                put("id", c.id)
                put("listedInIdList", c.listedInIdList)
                put("roleId", c.roleId)
                put("vendorRoleIds", JSONArray(c.vendorRoleIds))
                put("logicalCameraType", c.logicalCameraType)
                put("lensKind", c.lensKind.name)
                put("hardwareLevel", c.hardwareLevel)
                put("sensorOrientation", c.sensorOrientation)
                put("focalMm", c.focalLengthMm)
                put("aperture", c.aperture)
                put("pixelArray", "${c.pixelArraySize.width}x${c.pixelArraySize.height}")
                put("activeArray", "${c.activeArrayRect.width()}x${c.activeArrayRect.height()}")
                put("maxJpeg", c.maxJpegSize?.let { "${it.width}x${it.height}" } ?: "none")
                put("maxDigitalZoom", c.maxDigitalZoom)
                put("zoomRatioRange", "[${c.zoomRatioMin}, ${c.zoomRatioMax}]")
                put("dfovDeg", c.dfovDeg)
                put("equiv35mm", c.equiv35mm)
                put("minFocusDistance", c.minFocusDistance)
                put("availableAfModes", JSONArray(c.availableAfModes))
                put("availableVideoStabModes", JSONArray(c.availableVideoStabModes))
                put("availableControlModes", JSONArray(c.availableControlModes))
                put("availableEdgeModes", JSONArray(c.availableEdgeModes))
                put("availableNoiseReductionModes", JSONArray(c.availableNoiseReductionModes))
                put("availableFpsRanges", JSONArray(c.availableFpsRanges.map { it.toString() }))
                put("aeCompRange", c.aeCompRange?.toString() ?: "n/a")
                put("aeCompStep", c.aeCompStep)
                put("maxOutputStreamsRawProcStall", c.maxOutputStreamsRawProcStall)
                put("hasOis", c.hasOis)
                put("hasFlash", c.hasFlash)
                put("supportsRaw", c.supportsRaw)
                put("supportsHighSpeed", c.supportsHighSpeed)
                put("supportsQcfaTag", c.supportsQcfaTag)
                put("qtiQcfaValue", c.qtiQcfaValue)
                put("jpegSizes", JSONArray(c.jpegSizesSummary))
                put("rawSizes", JSONArray(c.rawSizesSummary))
                put("videoSizes", JSONArray(c.videoSizesSummary))
                put("previewSizes", JSONArray(c.previewSizesSummary))
                put("qcfaMaxJpeg", c.qcfaMaxJpegSize?.let { "${it.width}x${it.height}" } ?: "none")
                put("xiaomiMaxJpeg", c.xiaomiMaxJpegSize?.let { "${it.width}x${it.height}" } ?: "none")
                put("xiaomiSrMaxJpeg", c.xiaomiSrMaxJpegSize?.let { "${it.width}x${it.height}" } ?: "none")
                put("isoRange", c.isoRange?.toString() ?: "n/a")
                put("exposureRangeNs", c.exposureRangeNs?.toString() ?: "n/a")
            })
        }
        root.put("cameras", camerasArr)
        root.put("acceptedSessionTypes", JSONArray(report.acceptedSessionTypes.sorted()))
        root.put("rejectedSessionTypes", JSONArray(report.rejectedSessionTypes.sorted()))
        root.put("acceptedSessionPairs", JSONArray(report.acceptedSessionPairs.sorted()))
        root.put("rejectedSessionPairs", JSONArray(report.rejectedSessionPairs.sorted()))

        val vendorArr = JSONArray()
        report.vendorTagStats.forEach { t ->
            vendorArr.put(JSONObject().apply {
                put("kind", t.kind)
                put("name", t.name)
                put("ok", t.okCount)
                put("miss", t.missCount)
                put("fail", t.failCount)
                if (t.lastValue.isNotEmpty()) put("lastValue", t.lastValue)
                if (t.lastError.isNotEmpty()) put("lastError", t.lastError)
            })
        }
        root.put("vendorTagStats", vendorArr)

        val logsArr = JSONArray()
        report.recentLogs.forEach { l ->
            logsArr.put(JSONObject().apply {
                put("mode", l.mode)
                put("cameraId", l.cameraId)
                put("requestedSessionType", l.requestedSessionType)
                put("actualSessionType", l.actualSessionType)
                put("status", l.status)
                put("detail", l.detail)
                put("timestampMs", l.timestampMs)
            })
        }
        root.put("recentLogs", logsArr)

        val eventsArr = JSONArray()
        report.diagEvents.forEach { e ->
            eventsArr.put(JSONObject().apply {
                put("ts", e.timestampMs)
                put("level", e.level)
                put("category", e.category)
                put("message", e.message)
                if (e.detail.isNotEmpty()) put("detail", e.detail)
            })
        }
        root.put("diagEvents", eventsArr)
        return root.toString(2)
    }

    fun exportToDownloads(context: Context, report: ProbeReport): Uri? {
        val json = toJson(report)
        val fileName = "tucanacam_probe_${System.currentTimeMillis()}.json"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, "application/json")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        return runCatching {
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            uri?.also {
                context.contentResolver.openOutputStream(it)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                }
            }
        }.getOrNull()
    }
}
