package com.jev.probe.jev

import com.jev.probe.core.Analysis
import com.jev.probe.core.ChatSnapshot
import com.jev.probe.core.Choice
import com.jev.probe.core.Msg
import com.jev.probe.core.Score
import com.jev.probe.core.kb.ChatContext
import com.jev.probe.core.kb.Contact
import com.jev.probe.core.kb.LogEntry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyPromptBuilderTest {

    @Test
    fun injectsContactPersonaAndOverridesDefaultPartnerRelationship() {
        val contact = Contact(
            id = "c1",
            name = "陈总",
            relationship = "直属领导",
            personality = "直爽看重结果，讨厌拖泥带水",
            replyStyle = "先说结论再补节点，简洁专业不卑微，不用表情包"
        )
        val history = listOf(
            LogEntry("other", "上周说的Q4方案这周三前给我", 100L, "com.tencent.mm"),
            LogEntry("me", "好的陈总，我周二晚上发您初稿", 200L, "com.tencent.mm")
        )
        val screenMsgs = (1..14).map { i ->
            Msg(if (i % 2 == 0) "me" else "other", "第${i}条上下文对话内容")
        }
        val judgment = Analysis(
            trueIntent = Choice("request_action", 0.91, emptyMap()),
            dangerLevel = Score(4.0, 0.85, 9),
            sheNeeds = Choice("action", 0.88, emptyMap()),
            shouldReplyNow = 0.9,
            bestAction = Choice("give_commitment", 0.87, emptyMap()),
            tensionResolved = 0.2,
            literalQuestion = 0.8,
            rankedReplies = emptyList(),
            latencyMs = 500L
        )

        val (sys, user) = ReplyClient.buildPrompts(
            snapshot = ChatSnapshot("陈总", screenMsgs),
            defaultRelationship = "对方是我的伴侣",
            ctx = ChatContext(contact, history, emptyList()),
            count = 3,
            judgment = judgment
        )

        // Persona injected with highest priority
        assertTrue(sys.contains("陈总"))
        assertTrue(sys.contains("直爽看重结果"))
        assertTrue(sys.contains("先说结论再补节点"))
        assertTrue(sys.contains("严禁只盯着最后一句孤立作答"))

        // Contact relationship overrides global default ("伴侣" must NOT pollute work chat!)
        assertTrue(user.contains("双方关系：直属领导"))
        assertFalse(user.contains("对方是我的伴侣"))

        // Prior history + all 14 visible messages + Jev judgment all present
        assertTrue(user.contains("上周说的Q4方案这周三前给我"))
        assertTrue(user.contains("第1条上下文对话内容"))
        assertTrue(user.contains("第14条上下文对话内容"))
        assertTrue(user.contains("给出具体可落地的承诺/时间"))
    }
}
