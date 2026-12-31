package com.tucana.camera.core

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * Persistent ring-buffer diagnostic logger with uncaught crash capture.
 * Logs survive app restarts and crashes so every exported JSON contains full history.
 */
object TucanaLogger {
    private const val MAX_EVENTS = 250
    private const val LOG_FILE_NAME = "tucana_diag_log.jsonl"
    private const val CRASH_FILE_NAME = "tucana_last_crash.txt"

    private val events = CopyOnWriteArrayList<DiagLogEntry>()
    private val fileLock = Any()
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "TucanaLogIO").apply { isDaemon = true }
    }

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var initialized = false

    @Volatile
    private var crashHandlerInstalled = false

    fun init(context: Context) {
        if (initialized) return
        val ctx = context.applicationContext
        appContext = ctx
        synchronized(fileLock) {
            if (initialized) return
            initialized = true
            runCatching {
                val f = File(ctx.filesDir, LOG_FILE_NAME)
                if (f.exists()) {
                    val lines = f.readLines(Charsets.UTF_8).takeLast(MAX_EVENTS)
                    lines.forEach { line ->
                        parseLine(line)?.let { events.add(it) }
                    }
                }
            }
        }
    }

    fun installCrashHandler(context: Context) {
        init(context)
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val stack = stackTraceToString(throwable)
                val header = "FATAL on thread=${thread.name} (${System.currentTimeMillis()})\n" +
                    "${throwable.javaClass.name}: ${throwable.message ?: ""}\n$stack"
                appContext?.let { ctx ->
                    File(ctx.filesDir, CRASH_FILE_NAME).writeText(header, Charsets.UTF_8)
                }
                appendEntrySync(
                    DiagLogEntry(
                        timestampMs = System.currentTimeMillis(),
                        level = "FATAL",
                        category = "CRASH",
                        message = "${throwable.javaClass.simpleName}: ${throwable.message ?: "crash"}",
                        detail = "thread=${thread.name}\n${stack.take(2500)}"
                    )
                )
            }
            previous?.uncaughtException(thread, throwable)
        }
        info("LIFECYCLE", "Crash handler installed", "SDK ${Build.VERSION.SDK_INT} · ${Build.MODEL}")
    }

    fun info(category: String, message: String, detail: String = "") =
        log("INFO", category, message, detail)

    fun warn(category: String, message: String, detail: String = "") =
        log("WARN", category, message, detail)

    fun error(category: String, message: String, detail: String = "", throwable: Throwable? = null) {
        val fullDetail = if (throwable != null) {
            val st = stackTraceToString(throwable).take(1600)
            if (detail.isBlank()) st else "$detail\n$st"
        } else {
            detail
        }
        log("ERROR", category, message, fullDetail)
    }

    fun log(level: String, category: String, message: String, detail: String = "") {
        val entry = DiagLogEntry(
            timestampMs = System.currentTimeMillis(),
            level = level,
            category = category,
            message = message,
            detail = detail
        )
        appendEntrySync(entry)
    }

    private fun appendEntrySync(entry: DiagLogEntry) {
        events.add(entry)
        while (events.size > MAX_EVENTS) {
            runCatching { events.removeAt(0) }
        }
        val writeBlock = {
            val ctx = appContext
            if (ctx != null) {
                synchronized(fileLock) {
                    runCatching {
                        val f = File(ctx.filesDir, LOG_FILE_NAME)
                        f.appendText(toJsonLine(entry) + "\n", Charsets.UTF_8)
                        // Compact periodically when file gets larger than 2 * MAX_EVENTS
                        if (f.length() > 380_000L) {
                            val tail = events.toList().takeLast(MAX_EVENTS)
                            f.writeText(tail.joinToString("\n") { toJsonLine(it) } + "\n", Charsets.UTF_8)
                        }
                    }
                }
            }
        }
        if (entry.level == "FATAL") {
            writeBlock()
        } else {
            runCatching { ioExecutor.execute(writeBlock) }
        }
    }

    fun getEvents(): List<DiagLogEntry> = events.toList().asReversed()

    fun getLastCrash(): String? {
        val ctx = appContext ?: return null
        return runCatching {
            val f = File(ctx.filesDir, CRASH_FILE_NAME)
            if (f.exists() && f.length() > 0L) f.readText(Charsets.UTF_8) else null
        }.getOrNull()
    }

    fun getHistoricalExitReasons(context: Context): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.getHistoricalProcessExitReasons(context.packageName, 0, 8).map { info ->
                val reasonName = when (info.reason) {
                    1 -> "EXIT_SELF"
                    2 -> "SIGNALED"
                    3 -> "LOW_MEMORY"
                    4 -> "CRASH"
                    5 -> "CRASH_NATIVE"
                    6 -> "ANR"
                    7 -> "INITIALIZATION_FAILURE"
                    8 -> "PERMISSION_CHANGE"
                    9 -> "EXCESSIVE_RESOURCE_USAGE"
                    10 -> "USER_REQUESTED"
                    11 -> "USER_STOPPED"
                    12 -> "DEPENDENCY_DIED"
                    13 -> "OTHER"
                    14 -> "FREEZER"
                    15 -> "PACKAGE_STATE_CHANGE"
                    16 -> "PACKAGE_UPDATED"
                    else -> "UNKNOWN(${info.reason})"
                }
                val desc = info.description?.replace('\n', ' ')?.take(200).orEmpty()
                val traceHint = if (info.reason == 5 || info.reason == 6) {
                    runCatching {
                        info.traceInputStream?.bufferedReader()?.useLines { lines ->
                            lines.take(8).joinToString(" | ").take(360)
                        }.orEmpty()
                    }.getOrDefault("")
                } else ""
                val extra = listOfNotNull(
                    desc.takeIf { it.isNotBlank() },
                    traceHint.takeIf { it.isNotBlank() }?.let { "trace=$it" }
                ).joinToString(" · ")
                "ts=${info.timestamp} reason=$reasonName status=${info.status} pss=${info.pss / 1024}MB" +
                    if (extra.isNotBlank()) " · $extra" else ""
            }
        }.getOrDefault(emptyList())
    }

    fun clearLogs() {
        events.clear()
        val ctx = appContext ?: return
        synchronized(fileLock) {
            runCatching { File(ctx.filesDir, LOG_FILE_NAME).delete() }
            runCatching { File(ctx.filesDir, CRASH_FILE_NAME).delete() }
        }
        info("LIFECYCLE", "Diagnostic logs cleared")
    }

    fun buildEnvironmentSnapshot(context: Context): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        val rt = Runtime.getRuntime()
        val maxMb = rt.maxMemory() / (1024 * 1024)
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        map["heapUsedMb"] = usedMb
        map["heapMaxMb"] = maxMb
        map["heapFreeMb"] = max(0L, maxMb - usedMb)

        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            map["deviceRamAvailMb"] = mi.availMem / (1024 * 1024)
            map["deviceRamTotalMb"] = mi.totalMem / (1024 * 1024)
            map["deviceLowMemory"] = mi.lowMemory
        }

        runCatching {
            val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            map["appVersionName"] = pInfo.versionName ?: "unknown"
            map["appVersionCode"] = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pInfo.versionCode.toLong()
            }
        }

        val perms = listOf(
            "android.permission.CAMERA",
            "android.permission.RECORD_AUDIO",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.SYSTEM_CAMERA",
            "android.permission.WRITE_MEDIA_STORAGE",
            "android.permission.READ_MEDIA_IMAGES",
            "android.permission.READ_MEDIA_VIDEO"
        )
        val permMap = LinkedHashMap<String, Boolean>()
        perms.forEach { p ->
            permMap[p] = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
        }
        map["permissions"] = permMap

        runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            map["storageFreeMb"] = stat.availableBytes / (1024 * 1024)
            map["storageTotalMb"] = stat.totalBytes / (1024 * 1024)
        }

        runCatching {
            val dm = context.resources.displayMetrics
            map["screenPx"] = "${dm.widthPixels}x${dm.heightPixels}"
            map["densityDpi"] = dm.densityDpi
        }

        map["buildFingerprint"] = Build.FINGERPRINT
        map["buildDisplay"] = Build.DISPLAY
        map["socModel"] = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else Build.HARDWARE
        map["abis"] = Build.SUPPORTED_ABIS.joinToString(",")
        return map
    }

    private fun stackTraceToString(t: Throwable): String {
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        return sw.toString()
    }

    private fun toJsonLine(e: DiagLogEntry): String {
        return JSONObject().apply {
            put("ts", e.timestampMs)
            put("lvl", e.level)
            put("cat", e.category)
            put("msg", e.message)
            if (e.detail.isNotEmpty()) put("dtl", e.detail)
        }.toString()
    }

    private fun parseLine(line: String): DiagLogEntry? {
        if (line.isBlank()) return null
        return runCatching {
            val obj = JSONObject(line)
            DiagLogEntry(
                timestampMs = obj.optLong("ts", 0L),
                level = obj.optString("lvl", "INFO"),
                category = obj.optString("cat", "APP"),
                message = obj.optString("msg", ""),
                detail = obj.optString("dtl", "")
            )
        }.getOrNull()
    }
}
