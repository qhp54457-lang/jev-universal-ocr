package com.jev.probe.capture.ocr

import com.jev.probe.core.Msg
import kotlin.math.abs

/**
 * Pure-Kotlin geometric parser for whole-screen chat OCR.
 *
 * Groups raw OCR lines into chat bubbles, filters centered timestamps/system
 * banners, and classifies each bubble as "me" (right-aligned) vs "other"
 * (left-aligned) using horizontal margins — completely independent of any app's
 * view IDs or accessibility tree.
 */
object OcrChatParser {

    /** Platform-independent bounding box so this parser can be unit-tested on JVM. */
    data class LineBox(
        val text: String,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val bg: BubbleBg = BubbleBg.UNKNOWN
    ) {
        val width: Int get() = (right - left).coerceAtLeast(1)
        val height: Int get() = (bottom - top).coerceAtLeast(1)
        val centerX: Float get() = (left + right) / 2f
    }

    /** Extract the conversation title from OCR lines cropped from the top bar. */
    fun extractTitle(titleLines: List<LineBox>, screenWidth: Int): String? {
        if (titleLines.isEmpty() || screenWidth <= 0) return null
        val w = screenWidth.toFloat()
        val candidates = titleLines
            .map { it.copy(text = cleanTitleIcons(it.text)) }
            .filter { line ->
                val t = line.text
                t.isNotEmpty() &&
                    !isStatusNoise(t) &&
                    !isPureTime(t) &&
                    !isNavSymbol(t) &&
                    !isUnreadBadge(t) &&
                    // Ignore icons hugging extreme left (< 17) / right (...) corners
                    line.right > (w * 0.18f) &&
                    line.left < (w * 0.82f)
            }
        if (candidates.isEmpty()) return null
        // Prefer the line closest to horizontal center (standard title position),
        // breaking ties by larger text height (main title over subtitle like "对方正在输入…").
        val best = candidates.minWithOrNull(
            compareBy<LineBox> { abs(it.centerX - w / 2f) / w }
                .thenByDescending { it.height }
        ) ?: return null
        return best.text.take(32)
    }

    /**
     * Strips trailing WeChat earpiece/mute icon artifacts (e.g. "ab ?", "ab 8",
     * "ab S") and stray leading back arrows occasionally glued onto a nickname.
     */
    internal fun cleanTitleIcons(raw: String): String {
        var t = raw.trim()
        // Drop stray leading navigation symbols like "< " or "← "
        while (t.isNotEmpty() && t.first() in LEADING_NAV_CHARS) {
            t = t.substring(1).trimStart()
        }
        // Drop trailing space + single icon-like glyph (earpiece icon 👂 often OCRs as ?, 8, 9, S, P, 0, o, 。)
        val lastSpace = t.lastIndexOf(' ')
        if (lastSpace > 0) {
            val tail = t.substring(lastSpace + 1).trim()
            if (tail.length == 1 && tail[0] in TITLE_TAIL_ICON_CHARS) {
                t = t.substring(0, lastSpace).trimEnd()
            }
        }
        // Drop trailing standalone symbol punctuation
        while (t.isNotEmpty() && t.last() in TRAILING_SYM_CHARS) {
            t = t.dropLast(1).trimEnd()
        }
        return t
    }

    /**
     * Snaps a noisy OCR title (e.g. "ab 8" or "abS") to an existing saved contact
     * name when it cleanly matches or starts with that saved name plus 1-2 stray
     * icon characters. Returns [rawTitle] unchanged if no saved contact matches.
     */
    fun matchKnownContactTitle(rawTitle: String?, knownNames: List<String>): String? {
        val cleaned = rawTitle?.let { cleanTitleIcons(it) }?.takeIf { it.isNotEmpty() } ?: return null
        if (knownNames.isEmpty()) return cleaned
        val normRaw = cleaned.lowercase()
        // 1. Exact case-insensitive match
        knownNames.firstOrNull { it.trim().lowercase() == normRaw }?.let { return it.trim() }
        // 2. Prefix match where 1-2 icon artifacts were glued onto the right (e.g. "ab" -> "ab8" / "ab ?")
        val sortedByLen = knownNames.map { it.trim() }.filter { it.isNotEmpty() }.sortedByDescending { it.length }
        for (name in sortedByLen) {
            val nn = name.lowercase()
            if (normRaw.startsWith(nn)) {
                val tail = normRaw.removePrefix(nn).trim()
                if (isIconTailOnly(tail)) {
                    return name
                }
            }
        }
        return cleaned
    }

    /**
     * Parse chat body OCR lines into ordered [Msg] items with "me" / "other" sides.
     */
    fun parseMessages(lines: List<LineBox>, screenWidth: Int): List<Msg> {
        if (lines.isEmpty() || screenWidth <= 0) return emptyList()
        val w = screenWidth.toFloat()

        val usable = lines
            .map { it.copy(text = it.text.trim()) }
            .filter { line -> !isNoiseLine(line, w) }
            .sortedWith(compareBy<LineBox> { it.top }.thenBy { it.left })

        if (usable.isEmpty()) return emptyList()

        data class BubbleGroup(
            val lines: MutableList<LineBox>,
            var minLeft: Int,
            var maxRight: Int,
            var lastBottom: Int,
            var lastHeight: Int
        )

        val groups = ArrayList<BubbleGroup>()
        for (line in usable) {
            val prev = groups.lastOrNull()
            val sameBubble = if (prev != null) {
                val gap = line.top - prev.lastBottom
                val refHeight = maxOf(prev.lastHeight, line.height, 1)
                // Wrapped lines inside the same chat bubble share nearly the same
                // left margin, compatible bubble background color, and small vertical spacing.
                val verticallyClose = gap <= refHeight * 1.15f && gap >= -refHeight * 0.5f
                val leftAligned = abs(line.left - prev.minLeft) <= w * 0.065f
                val bgCompatible = !oppositeBubbleBg(prev.lines.last().bg, line.bg)
                // Also handle single-line horizontal splits (ML Kit occasionally splits
                // one visual line into two segments on the same row).
                val sameVisualRow = abs(line.top - prev.lines.last().top) <= refHeight * 0.45f &&
                    (line.left - prev.maxRight) <= w * 0.12f &&
                    (line.left - prev.maxRight) >= -refHeight
                bgCompatible && ((verticallyClose && leftAligned) || sameVisualRow)
            } else {
                false
            }

            if (sameBubble && prev != null) {
                prev.lines.add(line)
                prev.minLeft = minOf(prev.minLeft, line.left)
                prev.maxRight = maxOf(prev.maxRight, line.right)
                prev.lastBottom = maxOf(prev.lastBottom, line.bottom)
                prev.lastHeight = line.height
            } else {
                groups.add(
                    BubbleGroup(
                        lines = mutableListOf(line),
                        minLeft = line.left,
                        maxRight = line.right,
                        lastBottom = line.bottom,
                        lastHeight = line.height
                    )
                )
            }
        }

        val out = ArrayList<Msg>(groups.size)
        for (g in groups) {
            val joined = joinLines(g.lines)
            if (joined.isBlank()) continue
            if (isSystemNotice(joined)) continue

            val leftMargin = g.minLeft / w
            val rightMargin = (w - g.maxRight) / w

            // Filter centered single-line system chips that survived initial pass
            val groupWidth = (g.maxRight - g.minLeft) / w
            val groupCenter = (g.minLeft + g.maxRight) / 2f / w
            if (g.lines.size == 1 && abs(groupCenter - 0.5f) < 0.06f &&
                groupWidth < 0.48f && isLikelyBanner(joined)
            ) {
                continue
            }

            // Chat apps cap bubble max-width around 65–72% of screen width:
            // - Color-assisted boost: solid WeChat green / QQ blue on the right half is definitively "me".
            // - Otherwise use geometric left vs right margin asymmetry.
            val hasMeColor = g.lines.any { it.bg == BubbleBg.ME_COLORED }
            val hasNeutralColor = g.lines.any { it.bg == BubbleBg.UNIFORM_NEUTRAL }
            val side = when {
                hasMeColor && rightMargin <= 0.36f -> "me"
                hasNeutralColor && !hasMeColor && leftMargin <= 0.24f && leftMargin < rightMargin -> "other"
                rightMargin + 0.02f < leftMargin -> "me"
                else -> "other"
            }
            out.add(Msg(side, joined))
        }
        return out
    }

    private fun joinLines(lines: List<LineBox>): String {
        val sb = StringBuilder()
        for (line in lines) {
            val t = cleanTrailingStatus(line.text)
            if (t.isEmpty()) continue
            if (sb.isNotEmpty()) {
                val lastChar = sb.last()
                val firstChar = t.first()
                // Avoid inserting artificial spaces between CJK characters wrapped across lines.
                if (isAsciiWordChar(lastChar) && isAsciiWordChar(firstChar)) {
                    sb.append(' ')
                }
            }
            sb.append(t)
        }
        return sb.toString().trim()
    }

    private fun isAsciiWordChar(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'

    private fun cleanTrailingStatus(raw: String): String {
        var t = raw.trim()
        for (tail in arrayOf("已读", "未读")) {
            if (t.endsWith(tail) && t.length > tail.length + 1) {
                t = t.removeSuffix(tail).trim()
            }
        }
        return t
    }

    private fun oppositeBubbleBg(a: BubbleBg, b: BubbleBg): Boolean =
        (a == BubbleBg.ME_COLORED && b == BubbleBg.UNIFORM_NEUTRAL) ||
            (a == BubbleBg.UNIFORM_NEUTRAL && b == BubbleBg.ME_COLORED)

    private fun isNoiseLine(line: LineBox, screenWidth: Float): Boolean {
        val t = line.text
        if (t.isEmpty()) return true
        // Tiny avatar badges or icons hugging extreme outer edges
        if (line.right <= screenWidth * 0.11f || line.left >= screenWidth * 0.89f) return true
        // Vertical wallpaper/poster text (e.g. rotated poster banners or decorative timestamps):
        // normal horizontal chat lines with >=3 chars never have height > 1.6x width.
        if (t.length >= 3 && line.height > line.width * 1.6f) return true
        // Chaotic colorful wallpaper/sticker graphics that don't sit on a solid chat bubble
        if (line.bg == BubbleBg.NOISY_WALLPAPER && (isAsciiGraphics(t) || line.width < screenWidth * 0.36f)) {
            return true
        }
        if (isPureTime(t) || isDateTimeLine(t)) return true
        if (isSystemNotice(t) || UI_CHROME_NOISE.contains(t)) return true

        val center = line.centerX / screenWidth
        val widthRatio = line.width / screenWidth
        // Centered short timestamp/status pill (e.g. "昨天 21:30", "12月10日 下午3:10", "刚刚")
        if (abs(center - 0.5f) < 0.08f && widthRatio < 0.45f && isLikelyBanner(t)) {
            return true
        }
        return false
    }

    private fun isAsciiGraphics(t: String): Boolean {
        val stripped = t.replace(" ", "")
        if (stripped.isEmpty()) return true
        return stripped.all { it.code < 128 }
    }

    private fun isSystemNotice(t: String): Boolean =
        SYSTEM_KEYWORDS.any { t.contains(it) }

    private fun isLikelyBanner(t: String): Boolean =
        isPureTime(t) ||
            isDateTimeLine(t) ||
            BANNER_KEYWORDS.any { t.contains(it) }

    /**
     * Compile optional patterns without ever taking `<clinit>` down on Android ICU
     * regex quirks (mirroring KbStore.safeRegex). All simple character checks use
     * pure Kotlin instead of regex.
     */
    private fun safeRegex(pattern: String, vararg options: RegexOption): Regex? =
        runCatching { Regex(pattern, options.toSet()) }.getOrNull()

    private fun isPureTime(t: String): Boolean {
        var core = t.trim().lowercase()
        if (core.isEmpty()) return false
        var stripped = true
        while (stripped && core.isNotEmpty()) {
            stripped = false
            for (p in TIME_PREFIXES) {
                if (core.startsWith(p)) {
                    core = core.removePrefix(p).trimStart(' ', ',', '，', '·')
                    stripped = true
                }
            }
            for (s in TIME_SUFFIXES) {
                if (core.endsWith(s)) {
                    core = core.removeSuffix(s).trimEnd(' ', ',', '，', '·')
                    stripped = true
                }
            }
        }
        val sepIdx = core.indexOf(':').takeIf { it >= 0 } ?: core.indexOf('：')
        if (sepIdx !in 1..2) return false
        val h = core.substring(0, sepIdx)
        val m = core.substring(sepIdx + 1)
        return m.length == 2 && h.all { it in '0'..'9' } && m.all { it in '0'..'9' }
    }

    private fun isNavSymbol(t: String): Boolean =
        t.isNotEmpty() && t.all { it in NAV_SYMBOL_CHARS }

    private fun isUnreadBadge(t: String): Boolean {
        val core = if (t.endsWith('+')) t.dropLast(1) else t
        return core.length in 1..3 && core.all { it in '0'..'9' }
    }

    private fun isIconTailOnly(tail: String): Boolean =
        tail.length in 1..2 && tail.all { it in ICON_TAIL_CHARS }

    private fun isStatusNoise(t: String): Boolean =
        STATUS_NOISE?.matches(t) == true

    private fun isDateTimeLine(t: String): Boolean =
        DATE_TIME_LINE?.matches(t) == true

    private val TIME_PREFIXES = listOf(
        "yesterday", "today", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
        "昨天", "今天", "前天", "刚刚", "上午", "下午", "晚上", "凌晨", "am", "pm"
    )
    private val TIME_SUFFIXES = listOf("am", "pm", "上午", "下午", "晚上", "凌晨")

    private val LEADING_NAV_CHARS = setOf('<', '＜', '←')
    private val TITLE_TAIL_ICON_CHARS = setOf('?', '？', '8', '9', '0', 'S', 'P', 'o', 'O', '。', '·', '•')
    private val TRAILING_SYM_CHARS = setOf('?', '？', '⋯', '…', '⋮')
    private val NAV_SYMBOL_CHARS = setOf('<', '＜', '←', '>', '＞', '⋯', '…', '⋮', '·', '•', '✕', '×', '+')
    private val ICON_TAIL_CHARS = setOf(
        '?', '？', '8', '9', '0', 's', 'p', 'o', 'a', 'S', 'P', 'O', 'A',
        '。', '·', '•', '(', ')', '[', ']', '（', '）'
    )

    private val DATE_TIME_LINE = safeRegex(
        """^((今天|昨天|前天|星期[一二三四五六日天]|周[一二三四五六日天]|刚刚|上午|下午|晚上|凌晨|\d{4}年|\d{1,2}月\d{1,2}日|\d{1,2}/\d{1,2})[\s,，]*)+(\d{1,2}[:：]\d{2})?$"""
    )
    private val STATUS_NOISE = safeRegex(
        """^(\d{1,3}%|5G|4G|3G|Wi-?Fi|HD|VoLTE|VPN|\d{1,2}:\d{2})$""",
        RegexOption.IGNORE_CASE
    )

    private val SYSTEM_KEYWORDS = listOf(
        "以下为新消息",
        "撤回了一条消息",
        "拍了拍",
        "以上是打招呼的内容",
        "你已添加了",
        "你们已经成为好友",
        "开启了朋友验证",
        "发送了朋友验证",
        "消息已发出，但被对方拒收"
    )

    /** Bottom input-bar chrome that occasionally bleeds into OCR on tall/short aspect screens. */
    private val UI_CHROME_NOISE = setOf(
        "按住说话", "按住 说话", "发送", "语音输入", "发消息", "输入消息"
    )

    private val BANNER_KEYWORDS = listOf(
        "今天", "昨天", "前天", "星期", "刚刚", "上午", "下午", "晚上", "凌晨",
        "年", "月", "日", "新消息", "撤回", "已读", "未读"
    )
}
