package com.jev.probe.capture.ocr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * On-device OCR via ML Kit's bundled Chinese + Latin recognizers.
 *
 * - [recognizeChatBody] splits tall chat screens into 2 overlapping tiles so
 *   ML Kit sees each character at ~2x higher effective resolution (critical for
 *   handwritten fonts & short 1-char bubbles like "嗯"), then samples bubble
 *   background pixels on the original bitmap to separate real chat bubbles
 *   (white / dark-gray / WeChat green / QQ blue) from busy wallpapers/stickers.
 * - [recognizeTitle] applies 2.5x upscaling + grayscale contrast + edge padding
 *   with Chinese + Latin dual-recognizer fallback for short nicknames like "ab".
 */
class MlKitOcr : OcrEngine {

    @Volatile var scaleX: Float = 1f
    @Volatile var scaleY: Float = 1f
    @Volatile var originX: Int = 0
    @Volatile var originY: Int = 0

    private val main = Handler(Looper.getMainLooper())

    override fun recognize(bitmap: Bitmap, region: Rect?, cb: (List<OcrLine>) -> Unit) {
        EXEC.execute {
            try {
                runSingleCrop(bitmap, region, sampleBg = false) { lines ->
                    main.post { cb(lines) }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "ocr recognize error: ${t.javaClass.simpleName}")
                main.post { cb(emptyList()) }
            }
        }
    }

    /**
     * High-accuracy chat body OCR:
     * 1. Splits tall chat regions (> 900px) into 2 overlapping horizontal tiles
     *    (0%..56% and 44%..100%) to prevent ML Kit's internal downscaler from
     *    blurring small/handwritten Chinese strokes.
     * 2. Samples pixel color statistics immediately around each recognized box
     *    on the original [bitmap] to tag [BubbleBg] (WeChat green / neutral
     *    bubble / noisy wallpaper).
     * 3. Deduplicates lines captured twice inside the 44%..56% overlap band.
     */
    fun recognizeChatBody(bitmap: Bitmap, region: Rect, cb: (List<OcrLine>) -> Unit) {
        EXEC.execute {
            try {
                if (bitmap.isRecycled) {
                    main.post { cb(emptyList()) }; return@execute
                }
                val r = Rect(region)
                if (!r.intersect(0, 0, bitmap.width, bitmap.height) || r.width() < 16 || r.height() < 16) {
                    main.post { cb(emptyList()) }; return@execute
                }

                if (r.height() <= 900) {
                    runSingleCrop(bitmap, r, sampleBg = true) { lines ->
                        main.post { cb(lines) }
                    }
                    return@execute
                }

                val topEnd = r.top + (r.height() * 0.56f).roundToInt()
                val botStart = r.top + (r.height() * 0.44f).roundToInt()
                val topRect = Rect(r.left, r.top, r.right, topEnd.coerceIn(r.top + 16, r.bottom))
                val botRect = Rect(r.left, botStart.coerceIn(r.top, r.bottom - 16), r.right, r.bottom)

                runSingleCrop(bitmap, topRect, sampleBg = true) { topLines ->
                    EXEC.execute {
                        try {
                            runSingleCrop(bitmap, botRect, sampleBg = true) { botLines ->
                                val merged = runCatching { mergeOverlappingSlices(topLines, botLines) }
                                    .getOrElse { topLines + botLines }
                                main.post { cb(merged) }
                            }
                        } catch (t: Throwable) {
                            Log.w(TAG, "ocr bot slice error: ${t.javaClass.simpleName}")
                            main.post { cb(topLines) }
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "ocr body error: ${t.javaClass.simpleName}")
                main.post { cb(emptyList()) }
            }
        }
    }

    /**
     * Enhanced title-bar recognition:
     * 2.5x upscale + grayscale contrast boost + edge-matched solid padding +
     * Chinese & Latin dual-recognizer fallback.
     */
    fun recognizeTitle(bitmap: Bitmap, region: Rect, cb: (List<OcrLine>) -> Unit) {
        EXEC.execute {
            var enhanced: Bitmap? = null
            try {
                if (bitmap.isRecycled) {
                    main.post { cb(emptyList()) }; return@execute
                }
                val r = Rect(region)
                if (!r.intersect(0, 0, bitmap.width, bitmap.height) || r.width() < 8 || r.height() < 8) {
                    main.post { cb(emptyList()) }; return@execute
                }
                val croppedBmp = try {
                    Bitmap.createBitmap(bitmap, r.left, r.top, r.width(), r.height())
                } catch (t: Throwable) {
                    Log.w(TAG, "title crop failed: ${t.javaClass.simpleName}")
                    main.post { cb(emptyList()) }; return@execute
                }

                val padPx = TITLE_PAD_PX
                val upScale = TITLE_UPSCALE
                val proc = try {
                    preprocessTitle(croppedBmp, upScale, padPx)
                } catch (t: Throwable) {
                    Log.w(TAG, "title preprocess failed: ${t.javaClass.simpleName}")
                    croppedBmp
                }
                enhanced = proc
                if (proc !== croppedBmp) runCatching { croppedBmp.recycle() }

                val sx = if (scaleX > 0f) scaleX else 1f
                val sy = if (scaleY > 0f) scaleY else 1f
                val wx = originX
                val wy = originY
                val ox = r.left
                val oy = r.top
                val actualUp = if (proc === croppedBmp) 1f else upScale
                val actualPad = if (proc === croppedBmp) 0 else padPx

                val image = try {
                    InputImage.fromBitmap(proc, 0)
                } catch (t: Throwable) {
                    runCatching { proc.recycle() }
                    main.post { cb(emptyList()) }; return@execute
                }

                fun runLatinFallback() {
                    try {
                        latinClient.process(image)
                            .addOnSuccessListener { latinText ->
                                val lines = runCatching {
                                    extractLines(latinText, bitmap, ox, oy, sx, sy, wx, wy, actualPad, actualUp, sampleBg = false)
                                }.getOrDefault(emptyList())
                                runCatching { proc.recycle() }
                                main.post { cb(lines) }
                            }
                            .addOnFailureListener {
                                runCatching { proc.recycle() }
                                main.post { cb(emptyList()) }
                            }
                    } catch (t: Throwable) {
                        Log.w(TAG, "latin ocr fallback failed: ${t.javaClass.simpleName}")
                        runCatching { proc.recycle() }
                        main.post { cb(emptyList()) }
                    }
                }

                try {
                    client.process(image)
                        .addOnSuccessListener { zhText ->
                            val zhLines = runCatching {
                                extractLines(zhText, bitmap, ox, oy, sx, sy, wx, wy, actualPad, actualUp, sampleBg = false)
                            }.getOrDefault(emptyList())
                            if (zhLines.isNotEmpty()) {
                                runCatching { proc.recycle() }
                                main.post { cb(zhLines) }
                            } else {
                                runLatinFallback()
                            }
                        }
                        .addOnFailureListener {
                            runLatinFallback()
                        }
                } catch (t: Throwable) {
                    Log.w(TAG, "zh title ocr failed: ${t.javaClass.simpleName}")
                    runLatinFallback()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "recognizeTitle error: ${t.javaClass.simpleName}")
                runCatching { enhanced?.recycle() }
                main.post { cb(emptyList()) }
            }
        }
    }

    /** Executes one ML Kit Chinese pass on a crop; runs callback safely even on Throwable. */
    private fun runSingleCrop(
        fullBitmap: Bitmap,
        region: Rect?,
        sampleBg: Boolean,
        cb: (List<OcrLine>) -> Unit
    ) {
        if (fullBitmap.isRecycled) {
            cb(emptyList()); return
        }
        val src: Bitmap
        val ox: Int
        val oy: Int
        val cropped: Boolean
        if (region != null) {
            val r = Rect(region)
            if (!r.intersect(0, 0, fullBitmap.width, fullBitmap.height) || r.width() < 8 || r.height() < 8) {
                cb(emptyList()); return
            }
            src = try {
                Bitmap.createBitmap(fullBitmap, r.left, r.top, r.width(), r.height())
            } catch (t: Throwable) {
                Log.w(TAG, "ocr crop failed: ${t.javaClass.simpleName}")
                cb(emptyList()); return
            }
            ox = r.left; oy = r.top; cropped = true
        } else {
            src = fullBitmap; ox = 0; oy = 0; cropped = false
        }

        val sx = if (scaleX > 0f) scaleX else 1f
        val sy = if (scaleY > 0f) scaleY else 1f
        val wx = originX
        val wy = originY
        val image = try {
            InputImage.fromBitmap(src, 0)
        } catch (t: Throwable) {
            if (cropped) runCatching { src.recycle() }
            cb(emptyList()); return
        }

        try {
            client.process(image)
                .addOnSuccessListener { text ->
                    val lines = runCatching {
                        extractLines(text, fullBitmap, ox, oy, sx, sy, wx, wy, padPx = 0, upScale = 1f, sampleBg = sampleBg)
                    }.getOrDefault(emptyList())
                    if (cropped) runCatching { src.recycle() }
                    cb(lines)
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "ocr failed: ${e.javaClass.simpleName}")
                    if (cropped) runCatching { src.recycle() }
                    cb(emptyList())
                }
        } catch (t: Throwable) {
            Log.w(TAG, "ocr process threw: ${t.javaClass.simpleName}")
            if (cropped) runCatching { src.recycle() }
            cb(emptyList())
        }
    }

    /** Deduplicate OCR lines that appeared in both the top and bottom overlapping tiles. */
    private fun mergeOverlappingSlices(top: List<OcrLine>, bottom: List<OcrLine>): List<OcrLine> {
        val out = ArrayList<OcrLine>(top.size + bottom.size)
        out.addAll(top)
        for (b in bottom) {
            val dupIdx = out.indexOfFirst { a -> isSameOverlayBox(a, b) }
            if (dupIdx < 0) {
                out.add(b)
            } else if (b.text.length > out[dupIdx].text.length) {
                // Prefer the fuller recognition if one slice partially clipped the line
                out[dupIdx] = b
            }
        }
        out.sortWith(compareBy<OcrLine> { it.bounds.top }.thenBy { it.bounds.left })
        return out
    }

    private fun isSameOverlayBox(a: OcrLine, b: OcrLine): Boolean {
        val ar = a.bounds
        val br = b.bounds
        val yOverlap = min(ar.bottom, br.bottom) - max(ar.top, br.top)
        val minH = max(1, min(ar.height(), br.height()))
        val xOverlap = min(ar.right, br.right) - max(ar.left, br.left)
        val minW = max(1, min(ar.width(), br.width()))
        if (yOverlap >= minH * 0.5f && xOverlap >= minW * 0.45f) return true
        // Same text at nearly identical Y position
        val cyDiff = abs((ar.top + ar.bottom) / 2 - (br.top + br.bottom) / 2)
        return cyDiff <= minH * 0.6f && a.text.trim() == b.text.trim()
    }

    private fun preprocessTitle(src: Bitmap, scale: Float, pad: Int): Bitmap {
        if (src.isRecycled || src.width <= 0 || src.height <= 0 || src.config == Bitmap.Config.HARDWARE) {
            return src
        }
        val scaledW = (src.width * scale).roundToInt().coerceAtLeast(16)
        val scaledH = (src.height * scale).roundToInt().coerceAtLeast(16)
        val out = Bitmap.createBitmap(scaledW + pad * 2, scaledH + pad * 2, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val bgPixel = runCatching { src.getPixel(0, 0) }.getOrDefault(Color.WHITE)
        canvas.drawColor(bgPixel)

        val gray = ColorMatrix().apply { setSaturation(0f) }
        val contrast = 1.55f
        val translate = (-0.5f * contrast + 0.5f) * 255f
        val boost = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        gray.postConcat(boost)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(gray)
        }
        canvas.drawBitmap(src, null, Rect(pad, pad, pad + scaledW, pad + scaledH), paint)
        return out
    }

    private fun extractLines(
        text: Text,
        fullBitmap: Bitmap,
        ox: Int,
        oy: Int,
        sx: Float,
        sy: Float,
        wx: Int,
        wy: Int,
        padPx: Int,
        upScale: Float,
        sampleBg: Boolean
    ): List<OcrLine> {
        val lines = ArrayList<OcrLine>()
        for (block in text.textBlocks) {
            for (line in block.lines) {
                val b = line.boundingBox ?: continue
                val t = line.text.trim()
                if (t.isEmpty()) continue
                val origLeft = ((b.left - padPx) / upScale).coerceAtLeast(0f)
                val origTop = ((b.top - padPx) / upScale).coerceAtLeast(0f)
                val origRight = ((b.right - padPx) / upScale).coerceAtLeast(origLeft + 1f)
                val origBottom = ((b.bottom - padPx) / upScale).coerceAtLeast(origTop + 1f)

                val bmpLeft = (origLeft + ox).roundToInt()
                val bmpTop = (origTop + oy).roundToInt()
                val bmpRight = (origRight + ox).roundToInt()
                val bmpBottom = (origBottom + oy).roundToInt()

                val bg = if (sampleBg && !fullBitmap.isRecycled && fullBitmap.config != Bitmap.Config.HARDWARE) {
                    runCatching { classifyBubbleBg(fullBitmap, bmpLeft, bmpTop, bmpRight, bmpBottom) }
                        .getOrDefault(BubbleBg.UNKNOWN)
                } else {
                    BubbleBg.UNKNOWN
                }

                lines.add(
                    OcrLine(
                        text = t,
                        bounds = Rect(
                            (bmpLeft / sx).toInt() + wx,
                            (bmpTop / sy).toInt() + wy,
                            (bmpRight / sx).toInt() + wx,
                            (bmpBottom / sy).toInt() + wy
                        ),
                        bg = bg
                    )
                )
            }
        }
        lines.sortBy { it.bounds.top }
        return lines
    }

    /**
     * Samples a ring of pixels 4-7px outside the text bounding box (still inside
     * the bubble's padding!) to determine whether the text sits on a solid
     * neutral bubble, a solid WeChat green / QQ blue outgoing bubble, or a
     * high-variance colorful anime/photo wallpaper.
     */
    private fun classifyBubbleBg(bmp: Bitmap, left: Int, top: Int, right: Int, bottom: Int): BubbleBg {
        val w = bmp.width
        val h = bmp.height
        if (w < 16 || h < 16) return BubbleBg.UNKNOWN

        val margin = max(3, min(8, (bottom - top) / 4))
        val l = (left - margin).coerceIn(0, w - 1)
        val r = (right + margin).coerceIn(0, w - 1)
        val t = (top - margin).coerceIn(0, h - 1)
        val b = (bottom + margin).coerceIn(0, h - 1)
        val midY = ((top + bottom) / 2).coerceIn(0, h - 1)

        val xs = intArrayOf(
            l, (l + r) / 3, (l + r) * 2 / 3, r,
            l, (l + r) / 3, (l + r) * 2 / 3, r,
            l, r, l, r
        )
        val ys = intArrayOf(
            t, t, t, t,
            b, b, b, b,
            midY, midY, ((t + midY) / 2), ((b + midY) / 2)
        )

        val n = xs.size
        var sumR = 0.0; var sumG = 0.0; var sumB = 0.0
        var sumR2 = 0.0; var sumG2 = 0.0; var sumB2 = 0.0
        var meColoredCount = 0
        var neutralCount = 0

        for (i in 0 until n) {
            val px = bmp.getPixel(xs[i], ys[i])
            val rv = Color.red(px)
            val gv = Color.green(px)
            val bv = Color.blue(px)
            sumR += rv; sumG += gv; sumB += bv
            sumR2 += rv * rv; sumG2 += gv * gv; sumB2 += bv * bv

            val maxC = max(rv, max(gv, bv))
            val minC = min(rv, min(gv, bv))
            val sat = maxC - minC

            val isWeChatGreenLight = gv - rv >= 22 && gv - bv >= 35 && gv >= 115
            val isWeChatGreenDark = gv - rv >= 16 && gv - bv >= 18 && gv in 70..195 && rv <= 130
            val isChatBlue = bv - rv >= 28 && bv >= 135 && rv <= 185
            val isNeutralLight = sat <= 28 && minC >= 195
            val isNeutralDark = sat <= 24 && maxC <= 95

            if (isWeChatGreenLight || isWeChatGreenDark || isChatBlue) {
                meColoredCount++
            } else if (isNeutralLight || isNeutralDark) {
                neutralCount++
            }
        }

        val meanR = sumR / n; val meanG = sumG / n; val meanB = sumB / n
        val varR = (sumR2 / n - meanR * meanR).coerceAtLeast(0.0)
        val varG = (sumG2 / n - meanG * meanG).coerceAtLeast(0.0)
        val varB = (sumB2 / n - meanB * meanB).coerceAtLeast(0.0)
        val avgStd = (sqrt(varR) + sqrt(varG) + sqrt(varB)) / 3.0

        return when {
            meColoredCount >= n * 0.55 -> BubbleBg.ME_COLORED
            neutralCount >= n * 0.55 && avgStd <= 38.0 -> BubbleBg.UNIFORM_NEUTRAL
            avgStd >= 48.0 && (meColoredCount + neutralCount) <= n * 0.25 -> BubbleBg.NOISY_WALLPAPER
            else -> BubbleBg.UNKNOWN
        }
    }

    companion object {
        private const val TAG = "JEVASSIST"
        private const val TITLE_UPSCALE = 2.5f
        private const val TITLE_PAD_PX = 24

        private val EXEC = Executors.newSingleThreadExecutor { r ->
            Thread(r, "jev-ocr").apply { isDaemon = true }
        }

        private val client: TextRecognizer by lazy {
            TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        }

        private val latinClient: TextRecognizer by lazy {
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        }

        fun warmUp() {
            runCatching { client }
            runCatching { latinClient }
        }
    }
}
