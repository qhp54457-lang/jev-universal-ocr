package com.jev.probe.jev

import com.jev.probe.core.Analysis
import com.jev.probe.core.ChatSnapshot
import com.jev.probe.core.Prefs
import com.jev.probe.core.kb.ChatContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * The generative route: any OpenAI-compatible `/chat/completions` endpoint.
 * Drafts 1..3 context-aware candidate replies tailored to the matched contact's
 * personality & custom reply tone prompt, guided by Jev's judgment and full
 * rolling conversation context.
 */
class ReplyClient(private val prefs: Prefs) {

    fun draft(
        snapshot: ChatSnapshot,
        relationship: String,
        ctx: ChatContext? = null,
        count: Int = 3,
        avoid: List<String> = emptyList(),
        judgment: Analysis? = null
    ): List<String> {
        val n = count.coerceIn(1, 3)
        val (sys, user) = buildPrompts(
            snapshot = snapshot,
            defaultRelationship = relationship,
            ctx = ctx,
            count = n,
            avoid = avoid,
            judgment = judgment,
            historyLimit = prefs.contextHistoryCount.coerceIn(10, 100)
        )
        return parseN(chat(sys, user, temperature = if (avoid.isEmpty()) 0.78 else 0.92), n)
    }

    fun ping(): String =
        chat("你是连通性测试助手，只按要求回答，不要解释。", "请只回复两个字：收到", temperature = 0.0).trim()

    fun summarize(text: String): String {
        if (text.isBlank()) return ""
        val sys = "你是中文摘要助手。把给到的聊天记录压缩成不超过 120 字的第三人称要点摘要，" +
            "只保留事实、偏好、承诺和待办，不要评论，不要编造。直接输出摘要正文。"
        return chat(sys, text, temperature = 0.2).trim()
    }

    private fun chat(system: String, user: String, temperature: Double): String {
        val url = prefs.replyEndpoint()
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", user))
        val body = JSONObject()
            .put("model", prefs.replyModel)
            .put("messages", messages)
            .put("temperature", temperature)
            .put("stream", false)
        val resp = HttpJson.post(url, prefs.effectiveReplyKey(), body, Route.REPLY, HttpJson.headersFor(url))
        return resp.optJSONArray("choices")?.optJSONObject(0)
            ?.optJSONObject("message")?.optString("content") ?: ""
    }

    private fun parseN(content: String, n: Int): List<String> {
        val start = content.indexOf('[')
        val end = content.lastIndexOf(']')
        if (start >= 0 && end > start) {
            try {
                val arr = JSONArray(content.substring(start, end + 1))
                val out = ArrayList<String>()
                for (i in 0 until arr.length()) arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { out.add(it) }
                if (out.isNotEmpty()) return out.take(n)
            } catch (_: Exception) { }
        }
        return content.split("\n")
            .map { it.trim().trimStart('-', '*', '1', '2', '3', '.', ' ', '"').trimEnd('"', ',') }
            .filter { it.isNotBlank() && it != "[" && it != "]" }
            .take(n)
    }

    companion object {
        /** Max on-screen messages sent to the reply model (previously 10, now 20 to preserve context). */
        const val MAX_SCREEN_MESSAGES = 20

        /** Pure-Kotlin prompt builder (unit-tested on JVM). */
        fun buildPrompts(
            snapshot: ChatSnapshot,
            defaultRelationship: String,
            ctx: ChatContext? = null,
            count: Int = 3,
            avoid: List<String> = emptyList(),
            judgment: Analysis? = null,
            historyLimit: Int = 30
        ): Pair<String, String> {
            val n = count.coerceIn(1, 3)
            val contact = ctx?.contact
            val effectiveRel = contact?.relationship?.trim()?.takeIf { it.isNotEmpty() }
                ?: defaultRelationship.trim()

            val sys = buildString {
                append("你是用户的私人即时通讯回复代笔。只输出一个 JSON 字符串数组，含且仅含 ").append(n).append(" 条可直接发送的候选回复。\n")
                if (n > 1) {
                    append("策略梯度：第 1 条最稳妥自然且紧扣上下文，第 2 条更主动推进/给具体行动，第 3 条简短松弛或更贴合当前人设。\n")
                }
                append("\n【核心规则（必须全部遵守）】\n")
                append("1. 完整上下文强衔接：必须先通读从上到下的全部聊天记录（含更早上文回顾）再写回复，严禁只盯着最后一句孤立作答！必须自然承接前文已经提到的主题、时间、地点、人名、情绪转折和尚未回答的问题，绝不重复询问前文刚说过的信息。\n")
                append("2. 合并回应连发消息：若对方连续发了多条消息，要一次性自然接住核心诉求，而不是只接最后半句。\n")
                append("3. 严格贴合真人语气：回复必须像真人在微信里自然聊天，口语简短（中文一般 6～45 字，英文不超过 35 词），不要客服腔、不要说教、不要编造前文和知识库里没有的事实。\n")
                append("4. 语言一致：对方用中文就用中文，用英文就用自然英文。\n")
                append("5. 格式纯净：只输出 JSON 数组，例如 [\"回复1\", \"回复2\", \"回复3\"]，不要解释，不要 Markdown 代码块。\n")

                if (contact != null && (contact.personality.isNotBlank() || contact.replyStyle.isNotBlank())) {
                    append("\n【针对「").append(contact.name).append("」的专属性格与回复语气要求（最高优先级）】\n")
                    if (contact.personality.isNotBlank()) {
                        append("- 对方性格与沟通特点：").append(contact.personality.trim()).append('\n')
                    }
                    if (contact.replyStyle.isNotBlank()) {
                        append("- 我的回复语气与风格提示：").append(contact.replyStyle.trim()).append('\n')
                    }
                    append("所有候选回复必须明显体现上述面对「").append(contact.name).append("」的专属口吻与分寸。\n")
                }
            }

            val user = buildString {
                val displayName = contact?.name?.takeIf { it.isNotBlank() }
                    ?: snapshot.title?.takeIf { it.isNotBlank() }
                if (displayName != null) append("当前聊天对象：").append(displayName).append('\n')
                if (effectiveRel.isNotEmpty()) append("双方关系：").append(effectiveRel).append('\n')

                // Contact notes + auto-summary + matched knowledge notes (without duplicating relationship)
                val extraFacts = buildExtraFacts(ctx)
                if (extraFacts.isNotBlank()) {
                    append("\n【背景与知识库（回复必须与之一致，勿编造未提及事实）】\n")
                    append(extraFacts).append('\n')
                }

                // Jev judgment guidance (if already returned)
                val jevHint = formatJudgmentHint(judgment)
                if (jevHint.isNotBlank()) {
                    append("\n【Jev 实时判读参考】\n")
                    append(jevHint).append('\n')
                }

                // Prior cross-screen / saved history
                val history = ctx?.history.orEmpty().takeLast(historyLimit)
                if (history.isNotEmpty()) {
                    append("\n【更早上文回顾（按时间从早到晚，请务必记住前文讨论的主题与约定）】\n")
                    history.forEachIndexed { idx, h ->
                        val who = if (h.side == "me") "我" else "对方"
                        append(idx + 1).append(". ").append(who).append("：").append(h.text).append('\n')
                    }
                }

                // Current visible screen (up to 20 messages, clearly numbered with trailing marker)
                val visible = snapshot.messages.takeLast(MAX_SCREEN_MESSAGES)
                append("\n【当前屏幕对话（按时间从上到下，越靠下越新；请结合上文连贯回应）】\n")
                visible.forEachIndexed { idx, m ->
                    val who = if (m.side == "me") "我" else "对方"
                    val marker = if (idx == visible.lastIndex) "（最新）" else ""
                    append(idx + 1).append(". ").append(who).append(marker).append("：").append(m.text).append('\n')
                }

                if (avoid.isNotEmpty()) {
                    append("\n下面这些回复已经给过，请换全新角度和表达，不要重复：\n")
                    avoid.forEach { append("- ").append(it).append('\n') }
                }

                append("\n请结合全部上下文与语气要求，直接输出 ").append(n).append(" 条最自然、衔接最顺畅的候选回复（JSON 数组）。")
            }

            return sys to user
        }

        private fun buildExtraFacts(ctx: ChatContext?): String {
            ctx ?: return ""
            val sb = StringBuilder()
            ctx.contact?.let { c ->
                if (c.notes.isNotBlank()) sb.append("关于").append(c.name).append("的备注：").append(c.notes.trim()).append('\n')
                if (c.autoSummary.isNotBlank()) sb.append("过往摘要：").append(c.autoSummary.trim()).append('\n')
            }
            ctx.notes.forEach { n ->
                sb.append(n.title.trim()).append("：").append(n.content.trim()).append('\n')
            }
            return sb.toString().trim()
        }

        private fun formatJudgmentHint(a: Analysis?): String {
            if (a == null || a.error != null) return ""
            val parts = ArrayList<String>()
            a.trueIntent?.let { parts.add("对方真实意图：${INTENT_ZH[it.choice] ?: it.choice}") }
            a.dangerLevel?.let { parts.add("冲突风险：${it.score.roundToInt()}/${it.maxLevel}") }
            a.sheNeeds?.let { parts.add("对方此刻需要：${NEEDS_ZH[it.choice] ?: it.choice}") }
            a.bestAction?.let { parts.add("建议策略：${ACTION_ZH[it.choice] ?: it.choice}") }
            a.shouldReplyNow?.let {
                parts.add(if (it >= 0.5) "可给出实质信息/明确回复" else "先接情绪或留余地，勿凭空编造/过度承诺")
            }
            return parts.joinToString("；")
        }

        private val INTENT_ZH = mapOf(
            "confirm_you_care" to "确认你在不在乎/是否记得",
            "vent_anger" to "宣泄情绪",
            "request_action" to "需要你办事/给安排",
            "seek_explanation" to "需要事实解释",
            "casual_chat" to "轻松闲聊",
            "close_topic" to "事情已翻篇收尾"
        )
        private val NEEDS_ZH = mapOf(
            "apology" to "真诚道歉",
            "action" to "具体行动或时间安排",
            "explanation" to "把原因说清楚",
            "care" to "被记住和在乎的感觉",
            "nothing" to "无需额外动作，自然收尾即可"
        )
        private val ACTION_ZH = mapOf(
            "check_history" to "核实前文事实，勿瞎编",
            "apologize" to "先真诚道歉",
            "give_commitment" to "给出具体可落地的承诺/时间",
            "explain" to "平实解释原因",
            "acknowledge" to "先接住情绪表达理解",
            "say_less" to "言简意赅，少说多留白",
            "make_plan" to "确认或提出具体安排"
        )
    }
}
