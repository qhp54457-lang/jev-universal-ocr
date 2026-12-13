package com.jev.probe.capture.ocr

import android.graphics.Bitmap
import android.graphics.Rect

/** Visual background classification sampled from pixels immediately around an OCR line. */
enum class BubbleBg {
    UNKNOWN,
    /** Uniform white or dark-gray chat bubble (typical incoming "other" bubble). */
    UNIFORM_NEUTRAL,
    /** Uniform colored outgoing bubble (WeChat green / dark green, QQ/Feishu/DingTalk blue). */
    ME_COLORED,
    /** High-variance colorful background (anime wallpaper or photo sticker), not a solid bubble. */
    NOISY_WALLPAPER
}

/** One recognized text line. [bounds] is already in SCREEN coordinates. */
data class OcrLine(
    val text: String,
    val bounds: Rect,
    val bg: BubbleBg = BubbleBg.UNKNOWN
)

/**
 * Text recognition over a screenshot.
 *
 * [region] is in BITMAP coordinates; null means the whole bitmap. The callback
 * is delivered on the main thread and always fires.
 */
interface OcrEngine {
    fun recognize(bitmap: Bitmap, region: Rect?, cb: (List<OcrLine>) -> Unit)
}
