package com.tucana.camera.core

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.hardware.camera2.params.RggbChannelVector
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Software processing & fallback engine ensuring every camera mode produces real,
 * high-quality results even when proprietary MIUI HAL pipelines are unavailable.
 */
object ImageProcessingEngine {

    fun decodeAndOrient(
        bytes: ByteArray,
        mirrorHorizontal: Boolean = false,
        maxPixels: Long = 32_000_000L
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sampleSize = 1
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            var pixels = bounds.outWidth.toLong() * bounds.outHeight.toLong()
            while (pixels > maxPixels && sampleSize < 16) {
                sampleSize *= 2
                pixels /= 4
            }
        }
        val raw = try {
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (oom: OutOfMemoryError) {
            TucanaLogger.warn("OOM", "decodeByteArray OOM at sample=$sampleSize, retrying x2", "${bounds.outWidth}x${bounds.outHeight}")
            try {
                val opts = BitmapFactory.Options().apply { inSampleSize = (sampleSize * 2).coerceAtMost(16) }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            } catch (oom2: OutOfMemoryError) {
                TucanaLogger.error("OOM", "decodeByteArray fatal OOM", "${bounds.outWidth}x${bounds.outHeight}", oom2)
                return null
            }
        } ?: return null

        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(bytes))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
        }
        if (mirrorHorizontal) {
            matrix.postScale(-1f, 1f)
        }

        if (matrix.isIdentity) return raw
        return try {
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true).also {
                if (it !== raw) raw.recycle()
            }
        } catch (oom: OutOfMemoryError) {
            TucanaLogger.warn("OOM", "Matrix rotate OOM, returning unrotated bitmap", "${raw.width}x${raw.height}")
            raw
        }
    }

    fun applyFilter(source: Bitmap, preset: FilterPreset, intensity: Float): Bitmap {
        if (preset == FilterPreset.NATURAL || intensity <= 0.01f) return source
        return try {
            val t = intensity.coerceIn(0f, 1f)
            val cm = buildColorMatrix(preset, t)
            val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(cm)
            }
            canvas.drawBitmap(source, 0f, 0f, paint)
            out
        } catch (oom: OutOfMemoryError) {
            TucanaLogger.warn("OOM", "applyFilter skipped due to low heap", "${source.width}x${source.height}")
            source
        }
    }

    fun buildColorMatrix(preset: FilterPreset, intensity: Float): ColorMatrix {
        val t = intensity.coerceIn(0f, 1f)
        val sat = 1f + (preset.saturation - 1f) * t
        val contrast = 1f + (preset.contrast - 1f) * t
        val warmth = preset.warmth * t * 48f
        val green = preset.tintGreen * t * 28f
        val fade = preset.fade * t * 30f
        val translate = (-0.5f * contrast + 0.5f) * 255f + fade

        val satMatrix = ColorMatrix().apply { setSaturation(sat) }
        val toneMatrix = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate + warmth,
                0f, contrast, 0f, 0f, translate + green,
                0f, 0f, contrast, 0f, translate - warmth,
                0f, 0f, 0f, 1f, 0f
            )
        )
        satMatrix.postConcat(toneMatrix)
        return satMatrix
    }

    /**
     * Software bokeh fallback using radial sharp center mask blended over a downscaled
     * multi-pass box-blurred background (fast, OOM-safe even on 27 MP images).
     */
    fun applySoftwareBokeh(source: Bitmap, fNumber: Float, focusX: Float = 0.5f, focusY: Float = 0.45f): Bitmap {
        val blurStrength = ((16f - fNumber.coerceIn(1.4f, 16f)) / 14.6f).coerceIn(0f, 1f)
        if (blurStrength <= 0.05f) return source

        var small: Bitmap? = null
        var blurred: Bitmap? = null
        var sharpLayer: Bitmap? = null
        return try {
            val scale = (0.12f + (1f - blurStrength) * 0.2f).coerceIn(0.08f, 0.35f)
            val smallW = max(24, (source.width * scale).toInt())
            val smallH = max(24, (source.height * scale).toInt())
            small = Bitmap.createScaledBitmap(source, smallW, smallH, true)
            blurred = Bitmap.createScaledBitmap(small, source.width, source.height, true)
            small.recycle()
            small = null

            val result = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(result)
            canvas.drawBitmap(blurred, 0f, 0f, null)

            // Mask the sharp subject on top with feathered radial gradient
            sharpLayer = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
            val sharpCanvas = Canvas(sharpLayer)
            sharpCanvas.drawBitmap(source, 0f, 0f, null)

            val cx = source.width * focusX.coerceIn(0.15f, 0.85f)
            val cy = source.height * focusY.coerceIn(0.15f, 0.85f)
            val radius = min(source.width, source.height) * (0.28f + (1f - blurStrength) * 0.24f)

            val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                shader = RadialGradient(
                    cx,
                    cy,
                    radius * 1.45f,
                    intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.56f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            sharpCanvas.drawRect(0f, 0f, source.width.toFloat(), source.height.toFloat(), maskPaint)
            canvas.drawBitmap(sharpLayer, 0f, 0f, null)
            result
        } catch (oom: OutOfMemoryError) {
            TucanaLogger.warn("OOM", "applySoftwareBokeh skipped due to low heap", "${source.width}x${source.height}")
            source
        } finally {
            small?.recycle()
            blurred?.recycle()
            sharpLayer?.recycle()
        }
    }

    /**
     * Exposure fusion for HDR bracketing (-2 / 0 / +2 EV) or Night frame stacking.
     * Downscales temporarily if needed to keep RAM usage strictly bounded.
     */
    fun fuseFrames(frames: List<Bitmap>, liftShadows: Boolean = false): Bitmap {
        require(frames.isNotEmpty()) { "At least one frame required" }
        if (frames.size == 1) return frames.first()

        val scaledFrames = mutableListOf<Bitmap>()
        return try {
            val maxDim = 2560
            val base = frames.first()
            val ratio = min(1f, maxDim.toFloat() / max(base.width, base.height).toFloat())
            val w = max(1, (base.width * ratio).toInt())
            val h = max(1, (base.height * ratio).toInt())

            frames.forEach { f ->
                scaledFrames.add(if (f.width == w && f.height == h) f else Bitmap.createScaledBitmap(f, w, h, true))
            }
            val size = w * h
            val accR = FloatArray(size)
            val accG = FloatArray(size)
            val accB = FloatArray(size)
            val accW = FloatArray(size)
            val row = IntArray(w)

            scaledFrames.forEach { bmp ->
                for (y in 0 until h) {
                    bmp.getPixels(row, 0, w, 0, y, w, 1)
                    val offset = y * w
                    for (x in 0 until w) {
                        val c = row[x]
                        val r = (c shr 16) and 0xFF
                        val g = (c shr 8) and 0xFF
                        val b = c and 0xFF
                        val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                        // Bell-curve weight favoring well-exposed midtones (Mertens-inspired)
                        val diff = lum - 0.5f
                        val weight = if (liftShadows) {
                            1.0f + (1f - lum) * 0.35f
                        } else {
                            max(0.05f, kotlin.math.exp(-(diff * diff) / (2f * 0.22f * 0.22f)))
                        }
                        val idx = offset + x
                        accR[idx] += r * weight
                        accG[idx] += g * weight
                        accB[idx] += b * weight
                        accW[idx] += weight
                    }
                }
            }

            val outPixels = IntArray(size)
            val gamma = if (liftShadows) 0.86 else 1.0
            for (i in 0 until size) {
                val invW = 1f / max(0.0001f, accW[i])
                var r = (accR[i] * invW / 255f).coerceIn(0f, 1f)
                var g = (accG[i] * invW / 255f).coerceIn(0f, 1f)
                var b = (accB[i] * invW / 255f).coerceIn(0f, 1f)
                if (liftShadows) {
                    r = r.toDouble().pow(gamma).toFloat()
                    g = g.toDouble().pow(gamma).toFloat()
                    b = b.toDouble().pow(gamma).toFloat()
                }
                outPixels[i] = Color.rgb((r * 255f).toInt(), (g * 255f).toInt(), (b * 255f).toInt())
            }
            Bitmap.createBitmap(outPixels, w, h, Bitmap.Config.ARGB_8888)
        } catch (oom: OutOfMemoryError) {
            TucanaLogger.warn("OOM", "fuseFrames OOM, returning base frame", "${frames.first().width}x${frames.first().height}")
            frames.first()
        } finally {
            scaledFrames.forEachIndexed { i, bmp ->
                if (i < frames.size && bmp !== frames[i]) runCatching { bmp.recycle() }
            }
        }
    }

    /**
     * Lightweight on-device scene classifier fallback when HAL AI ASD tags are unavailable.
     */
    fun analyzeSceneFromSample(sample: Bitmap): AiSceneResult {
        val stepX = max(1, sample.width / 32)
        val stepY = max(1, sample.height / 32)
        var sumLum = 0f
        var sumSat = 0f
        var greenHits = 0
        var blueSkyHits = 0
        var warmHits = 0
        var total = 0
        val hsv = FloatArray(3)

        for (y in 0 until sample.height step stepY) {
            for (x in 0 until sample.width step stepX) {
                val px = sample.getPixel(x, y)
                Color.colorToHSV(px, hsv)
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                sumLum += lum
                sumSat += hsv[1]
                if (hsv[0] in 75f..160f && hsv[1] > 0.2f && lum > 0.15f) greenHits++
                if (y < sample.height / 2 && hsv[0] in 185f..245f && hsv[1] > 0.18f && lum > 0.3f) blueSkyHits++
                if (r > b + 35 && lum > 0.25f) warmHits++
                total++
            }
        }

        if (total == 0) {
            return AiSceneResult("Standard", "App", 0.5f, 0, 1.0f, 1.0f)
        }
        val avgLum = sumLum / total
        val skyRatio = blueSkyHits.toFloat() / total
        val greenRatio = greenHits.toFloat() / total
        val warmRatio = warmHits.toFloat() / total

        return when {
            avgLum < 0.18f -> AiSceneResult("Nuit / Basse lumière", "App", 0.84f, 1, 1.12f, 1.04f)
            skyRatio > 0.16f && greenRatio > 0.12f -> AiSceneResult("Paysage", "App", 0.82f, 0, 1.08f, 1.18f)
            skyRatio > 0.22f -> AiSceneResult("Ciel / Extérieur", "App", 0.78f, -1, 1.06f, 1.14f)
            greenRatio > 0.28f -> AiSceneResult("Végétation", "App", 0.80f, 0, 1.05f, 1.16f)
            warmRatio > 0.42f && avgLum > 0.35f -> AiSceneResult("Coucher / Intérieur chaud", "App", 0.75f, 0, 1.07f, 1.08f)
            else -> AiSceneResult("Équilibré", "App", 0.70f, 0, 1.03f, 1.05f)
        }
    }

    fun computeHistogram(sample: Bitmap, bins: Int = 32): FloatArray {
        val hist = FloatArray(bins)
        val stepX = max(1, sample.width / 48)
        val stepY = max(1, sample.height / 48)
        for (y in 0 until sample.height step stepY) {
            for (x in 0 until sample.width step stepX) {
                val px = sample.getPixel(x, y)
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                val idx = (lum * (bins - 1)).toInt().coerceIn(0, bins - 1)
                hist[idx] += 1f
            }
        }
        val peak = hist.maxOrNull()?.coerceAtLeast(1f) ?: 1f
        for (i in hist.indices) hist[i] /= peak
        return hist
    }

    fun applyWatermark(source: Bitmap, lensLabel: String, focalMm: Float, aperture: Float, isoText: String): Bitmap {
        return try {
            val barHeight = max(84, (source.height * 0.065f).toInt())
            val out = Bitmap.createBitmap(source.width, source.height + barHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(Color.rgb(12, 14, 18))
            canvas.drawBitmap(source, 0f, 0f, null)

            val textSize = max(24f, barHeight * 0.30f)
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                this.textSize = textSize
                isFakeBoldText = true
            }
            val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(190, 198, 210)
                this.textSize = textSize * 0.78f
            }
            val pad = barHeight * 0.45f
            val baseline = source.height + barHeight * 0.62f
            canvas.drawText("TucanaCam · $lensLabel", pad, baseline, titlePaint)

            val dateStr = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.FRANCE).format(Date())
            val meta = String.format(Locale.US, "%.2fmm  f/%.2f  %s  ·  %s", focalMm, aperture, isoText, dateStr)
            val metaWidth = metaPaint.measureText(meta)
            canvas.drawText(meta, out.width - pad - metaWidth, baseline, metaPaint)
            out
        } catch (oom: OutOfMemoryError) {
            TucanaLogger.warn("OOM", "applyWatermark skipped due to low heap", "${source.width}x${source.height}")
            source
        }
    }

    /**
     * Converts Kelvin temperature (2000K..10000K) to approximate Camera2 RggbChannelVector gains.
     */
    fun kelvinToRggb(kelvin: Int): RggbChannelVector {
        val t = kelvin.coerceIn(2000, 10000) / 100.0
        val r = if (t <= 66.0) 255.0 else 329.698727446 * (t - 60.0).pow(-0.1332047592)
        val g = if (t <= 66.0) 99.4708025861 * kotlin.math.ln(t) - 161.1195681661
        else 288.1221695283 * (t - 60.0).pow(-0.0755148492)
        val b = when {
            t >= 66.0 -> 255.0
            t <= 19.0 -> 0.0
            else -> 138.5177312231 * kotlin.math.ln(t - 10.0) - 305.0447927307
        }
        val gNorm = max(1.0, g.coerceIn(1.0, 255.0))
        val rGain = (r.coerceIn(1.0, 255.0) / gNorm).toFloat().coerceIn(0.6f, 3.0f)
        val bGain = (b.coerceIn(1.0, 255.0) / gNorm).toFloat().coerceIn(0.6f, 3.0f)
        return RggbChannelVector(rGain, 1.0f, 1.0f, bGain)
    }

    fun compressJpeg(bitmap: Bitmap, quality: Int = 95): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(60, 100), out)
        return out.toByteArray()
    }

    fun mapHalSceneName(code: Int): String = when (abs(code)) {
        1 -> "Fleur"
        2 -> "Nourriture"
        3 -> "Coucher de soleil"
        4 -> "Plante"
        5 -> "Ciel bleu"
        6 -> "Nuit"
        7 -> "Portrait"
        10 -> "Texte / Document"
        15 -> "Neige"
        16 -> "Plage"
        25 -> "Automne"
        35 -> "Lune"
        else -> "Scène #$code"
    }
}
