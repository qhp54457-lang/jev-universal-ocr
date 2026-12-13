package com.jev.probe.core.kb

import com.jev.probe.core.Msg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SessionHistoryBufferTest {

    @Before
    fun reset() {
        SessionHistoryBuffer.clearAll()
    }

    @Test
    fun stitchesCrossScreenMessagesWithFuzzyOcrTolerance() {
        val screen1 = listOf(
            Msg("other", "周末去吃火锅吧？"),
            Msg("me", "行啊，你不吃太辣对吧"),
            Msg("other", "对，微辣或者番茄锅")
        )
        val prior1 = SessionHistoryBuffer.recordAndGetPrior("com.tencent.mm", "小美", screen1, nowMs = 1000L)
        assertTrue(prior1.isEmpty())

        // Screen 2 scrolled down: first line overlaps screen1's last line (with minor OCR punctuation diff)
        val screen2 = listOf(
            Msg("other", "对, 微辣或者番茄锅"),
            Msg("me", "那我去订海底捞"),
            Msg("other", "你定吧，别太晚了")
        )
        val prior2 = SessionHistoryBuffer.recordAndGetPrior("com.tencent.mm", "小美", screen2, nowMs = 5000L)
        assertEquals(2, prior2.size)
        assertEquals("周末去吃火锅吧？", prior2[0].text)
        assertEquals("行啊，你不吃太辣对吧", prior2[1].text)
    }

    @Test
    fun isolatesDifferentContactsCompletely() {
        SessionHistoryBuffer.recordAndGetPrior(
            "com.tencent.mm", "陈总",
            listOf(Msg("other", "周报今天发我")),
            nowMs = 1000L
        )
        val otherContactPrior = SessionHistoryBuffer.recordAndGetPrior(
            "com.tencent.mm", "小美",
            listOf(Msg("other", "晚上吃啥")),
            nowMs = 2000L
        )
        assertTrue(otherContactPrior.isEmpty())
    }
}
