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
        sessionFactory: SafeSessionFactory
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
            "vendor.camera.remapid" to readSystemProp("vendor.camera.remapid")
        )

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
            recentLogs = sessionFactory.logs.toList()
        )
    }

    fun toJson(report: ProbeReport): String {
        val root = JSONObject()
        root.put("deviceModel", report.deviceModel)
        root.put("androidVersion", report.androidVersion)
        root.put("sdkInt", report.sdkInt)
        root.put("packageName", report.packageName)
        root.put("vendorTagReflectionAllowed", report.vendorTagReflectionAllowed)
        root.put("systemCameraGranted", report.systemCameraGranted)
        root.put("listedCameraIds", JSONArray(report.listedCameraIds))
        root.put("auxSystemProps", JSONObject(report.auxSystemProps))
        root.put("hiddenIdProbeErrors", JSONObject(report.hiddenIdProbeErrors))
        root.put("generatedAtMs", report.generatedAtMs)

        val camerasArr = JSONArray()
        report.cameras.forEach { c ->
            camerasArr.put(JSONObject().apply {
                put("id", c.id)
                put("listedInIdList", c.listedInIdList)
                put("roleId", c.roleId)
                put("logicalCameraType", c.logicalCameraType)
                put("lensKind", c.lensKind.name)
                put("focalMm", c.focalLengthMm)
                put("aperture", c.aperture)
                put("pixelArray", "${c.pixelArraySize.width}x${c.pixelArraySize.height}")
                put("maxJpeg", c.maxJpegSize?.let { "${it.width}x${it.height}" } ?: "none")
                put("maxDigitalZoom", c.maxDigitalZoom)
                put("zoomRatioRange", "[${c.zoomRatioMin}, ${c.zoomRatioMax}]")
                put("dfovDeg", c.dfovDeg)
                put("equiv35mm", c.equiv35mm)
                put("availableAfModes", JSONArray(c.availableAfModes))
                put("hasOis", c.hasOis)
                put("hasFlash", c.hasFlash)
                put("supportsRaw", c.supportsRaw)
                put("supportsHighSpeed", c.supportsHighSpeed)
                put("supportsQcfaTag", c.supportsQcfaTag)
                put("qtiQcfaValue", c.qtiQcfaValue)
                put("jpegSizes", JSONArray(c.jpegSizesSummary))
                put("qcfaMaxJpeg", c.qcfaMaxJpegSize?.let { "${it.width}x${it.height}" } ?: "none")
                put("xiaomiMaxJpeg", c.xiaomiMaxJpegSize?.let { "${it.width}x${it.height}" } ?: "none")
                put("isoRange", c.isoRange?.toString() ?: "n/a")
                put("exposureRangeNs", c.exposureRangeNs?.toString() ?: "n/a")
            })
        }
        root.put("cameras", camerasArr)
        root.put("acceptedSessionTypes", JSONArray(report.acceptedSessionTypes.sorted()))
        root.put("rejectedSessionTypes", JSONArray(report.rejectedSessionTypes.sorted()))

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
