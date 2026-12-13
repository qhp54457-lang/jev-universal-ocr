package com.jev.probe.capture.ocr

import com.jev.probe.capture.ocr.OcrChatParser.LineBox
import org.junit.Assert.assertEquals
import org.junit.Test

class OcrChatParserTest {

    private val w = 1080

    @Test
    fun splitsLeftAndRightBubblesIncludingMultiLineRightBubble() {
        val lines = listOf(
            // Centered timestamp should be ignored
            LineBox("昨天 21:30", left = 440, top = 260, right = 640, bottom = 300),
            // Left ("other") short bubble
            LineBox("明天有空吗？", left = 180, top = 360, right = 440, bottom = 415),
            // Right ("me") multi-line bubble: line 2 is short and left-aligned inside right bubble!
            LineBox("有的，下午两点以后我都比较方便，", left = 260, top = 500, right = 900, bottom = 555),
            LineBox("你想去哪？", left = 264, top = 570, right = 460, bottom = 625),
            // Left ("other") multi-line bubble
            LineBox("我想去看那个新开的展览，顺便", left = 180, top = 720, right = 800, bottom = 775),
            LineBox("吃顿饭。", left = 182, top = 790, right = 340, bottom = 845),
            // Right ("me") short bubble
            LineBox("没问题", left = 740, top = 940, right = 900, bottom = 995),
            // System notice and bottom input-bar chrome should be ignored
            LineBox("对方撤回了一条消息", left = 360, top = 1080, right = 720, bottom = 1120),
            LineBox("按住说话", left = 420, top = 1200, right = 660, bottom = 1250),
            LineBox("发送", left = 840, top = 1200, right = 940, bottom = 1250)
        )

        val msgs = OcrChatParser.parseMessages(lines, w)
        assertEquals(4, msgs.size)
        assertEquals("other", msgs[0].side)
        assertEquals("明天有空吗？", msgs[0].text)

        assertEquals("me", msgs[1].side)
        assertEquals("有的，下午两点以后我都比较方便，你想去哪？", msgs[1].text)

        assertEquals("other", msgs[2].side)
        assertEquals("我想去看那个新开的展览，顺便吃顿饭。", msgs[2].text)

        assertEquals("me", msgs[3].side)
        assertEquals("没问题", msgs[3].text)
    }

    @Test
    fun extractsTitleIgnoringStatusBarNoise() {
        val topLines = listOf(
            LineBox("09:05", left = 40, top = 20, right = 140, bottom = 60),
            LineBox("5G", left = 920, top = 20, right = 980, bottom = 60),
            LineBox("<", left = 30, top = 110, right = 70, bottom = 160),
            LineBox("产品讨论群(12)", left = 370, top = 110, right = 710, bottom = 165)
        )
        assertEquals("产品讨论群(12)", OcrChatParser.extractTitle(topLines, w))
    }

    @Test
    fun extractsShortLatinNicknameAndStripsUnreadAndEarpieceIconNoise() {
        val topLines = listOf(
            LineBox("17", left = 110, top = 110, right = 175, bottom = 160),
            LineBox("ab ?", left = 490, top = 110, right = 600, bottom = 162)
        )
        assertEquals("ab", OcrChatParser.extractTitle(topLines, w))
        assertEquals("ab", OcrChatParser.matchKnownContactTitle("ab 8", listOf("ab", "王总")))
        assertEquals("ab", OcrChatParser.matchKnownContactTitle("abS", listOf("ab", "王总")))
    }

    @Test
    fun filtersVerticalAndNoisyWallpaperTextAndUsesBubbleColorForSide() {
        val lines = listOf(
            // Vertical poster wallpaper text (height >> width) must be dropped
            LineBox("POSTER_TEXT", left = 130, top = 400, right = 195, bottom = 760, bg = BubbleBg.NOISY_WALLPAPER),
            // Noisy wallpaper ASCII timestamp must be dropped
            LineBox("PM 08:00", left = 440, top = 780, right = 560, bottom = 840, bg = BubbleBg.NOISY_WALLPAPER),
            // White left bubble ("other")
            LineBox("周末去吃火锅吗", left = 175, top = 420, right = 480, bottom = 475, bg = BubbleBg.UNIFORM_NEUTRAL),
            // Green right bubble ("me")
            LineBox("行啊，你定个位置我准时到", left = 260, top = 620, right = 890, bottom = 675, bg = BubbleBg.ME_COLORED)
        )
        val msgs = OcrChatParser.parseMessages(lines, w)
        assertEquals(2, msgs.size)
        assertEquals("other", msgs[0].side)
        assertEquals("周末去吃火锅吗", msgs[0].text)
        assertEquals("me", msgs[1].side)
        assertEquals("行啊，你定个位置我准时到", msgs[1].text)
    }

    @Test
    fun keepsAsciiSpacesBetweenWrappedEnglishLines() {
        val lines = listOf(
            LineBox("Are you free", left = 180, top = 360, right = 500, bottom = 415),
            LineBox("tomorrow?", left = 182, top = 430, right = 420, bottom = 485)
        )
        val msgs = OcrChatParser.parseMessages(lines, w)
        assertEquals(1, msgs.size)
        assertEquals("other", msgs[0].side)
        assertEquals("Are you free tomorrow?", msgs[0].text)
    }

    @Test
    fun filters12HourAmPmTimestampsWithoutDroppingRealBottomMessage() {
        val lines = listOf(
            LineBox("收到", left = 180, top = 300, right = 300, bottom = 355, bg = BubbleBg.UNIFORM_NEUTRAL),
            LineBox("3:04 PM", left = 460, top = 400, right = 620, bottom = 440, bg = BubbleBg.UNKNOWN),
            LineBox("今天会议改到下午三点了", left = 180, top = 480, right = 540, bottom = 535, bg = BubbleBg.UNIFORM_NEUTRAL),
            LineBox("3:07 PM", left = 460, top = 600, right = 620, bottom = 640, bg = BubbleBg.UNKNOWN),
            LineBox("Yesterday 11:20 AM", left = 380, top = 660, right = 700, bottom = 700, bg = BubbleBg.UNKNOWN),
            LineBox("明白，那我先把材料整理好", left = 240, top = 760, right = 900, bottom = 815, bg = BubbleBg.ME_COLORED),
            // Real message that mentions a time must NOT be dropped
            LineBox("我3:04到", left = 180, top = 860, right = 400, bottom = 915, bg = BubbleBg.UNIFORM_NEUTRAL),
            // Separate bottom-most bubble right above input bar (~95px inter-bubble gap)
            LineBox("待会楼下见", left = 180, top = 1010, right = 480, bottom = 1065, bg = BubbleBg.UNIFORM_NEUTRAL)
        )
        val msgs = OcrChatParser.parseMessages(lines, w)
        assertEquals(5, msgs.size)
        assertEquals("other", msgs[0].side)
        assertEquals("收到", msgs[0].text)
        assertEquals("other", msgs[1].side)
        assertEquals("今天会议改到下午三点了", msgs[1].text)
        assertEquals("me", msgs[2].side)
        assertEquals("明白，那我先把材料整理好", msgs[2].text)
        assertEquals("other", msgs[3].side)
        assertEquals("我3:04到", msgs[3].text)
        assertEquals("other", msgs[4].side)
        assertEquals("待会楼下见", msgs[4].text)
    }
}
