package com.jev.probe

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.jev.probe.core.kb.Contact
import com.jev.probe.core.kb.KbStore
import com.jev.probe.core.kb.Note
import kotlin.math.roundToInt

/**
 * Per-contact personality & reply tone manager + local knowledge notes.
 *
 * Everything lives strictly in app-private `filesDir/kb` JSON files.
 * Supports one-tap launch from the floating HUD via [EXTRA_OPEN_CONTACT_TITLE]
 * so the user can configure any WeChat nickname's personality & reply style in seconds.
 */
class KnowledgeActivity : AppCompatActivity() {

    private lateinit var store: KbStore
    private lateinit var container: LinearLayout

    /** 0 = contacts & tone personas (default), 1 = notes. */
    private var tab = 0

    private val bg = Color.parseColor("#F4F6FA")
    private val accent = Color.parseColor("#4F46E5")
    private val accentSoft = Color.parseColor("#EEF2FF")
    private val accentBorder = Color.parseColor("#C7D2FE")
    private val border = Color.parseColor("#E2E8F0")
    private val ink = Color.parseColor("#0F172A")
    private val sub = Color.parseColor("#475569")
    private val muted = Color.parseColor("#94A3B8")
    private val red = Color.parseColor("#DC2626")

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = KbStore.get(this)
        window.decorView.setBackgroundColor(bg)

        val scroll = ScrollView(this)
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(28))
        }
        container.padForSystemBars()
        scroll.addView(container)
        setContentView(scroll)

        val openTitle = intent?.getStringExtra(EXTRA_OPEN_CONTACT_TITLE)?.trim()
        val openApp = intent?.getStringExtra(EXTRA_OPEN_CONTACT_APP)?.trim().orEmpty()
        tab = 0
        render()

        if (!openTitle.isNullOrBlank()) {
            val cleanName = KbStore.displayName(openTitle)
            val existing = store.findContact(openTitle, openApp)
            if (existing != null) {
                editContactDialog(existing, prefillName = null, prefillApp = openApp)
            } else {
                editContactDialog(null, prefillName = cleanName, prefillApp = openApp)
            }
        }
    }

    // --------------------------------------------------------------- screens

    private fun render() {
        container.removeAllViews()
        container.addView(text("联系人语气与知识库", 23f, ink, bold = true))
        container.addView(
            text(
                "按微信/QQ 昵称自动匹配性格与专属回复语气提示词，回复更贴近你面对不同人的真实口吻。全部只存本机。",
                12f, sub
            ).apply { setPadding(0, dp(6), 0, dp(4)) }
        )
        container.addView(tabs())
        if (tab == 0) renderContacts() else renderNotes()
    }

    private fun tabs(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        listOf("联系人与语气", "知识笔记").forEachIndexed { i, name ->
            val pill = TextView(this).apply {
                text = name
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(dp(18), dp(8), dp(18), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(8) }
                setTextColor(if (i == tab) Color.WHITE else sub)
                setTypeface(typeface, if (i == tab) Typeface.BOLD else Typeface.NORMAL)
                background = round(dp(10), if (i == tab) accent else accentSoft)
                setOnClickListener { tab = i; render() }
            }
            row.addView(pill)
        }
        return row
    }

    // -------------------------------------------------------------- contacts

    private fun renderContacts() {
        val contacts = store.contacts().sortedByDescending { it.updatedAt }
        container.addView(twoButtons("＋ 新建联系人语气", { editContactDialog(null, null, "") }, null, null))
        if (contacts.isEmpty()) {
            container.addView(
                emptyCard(
                    "还没有设置联系人专属语气。\n点上方「新建联系人语气」填写对方的微信昵称/备注名，或在微信聊天时展开悬浮卡片点「＋ 给某人设置性格与专属回复语气」一键直达。"
                )
            )
            return
        }
        contacts.forEach { container.addView(contactRow(it)) }
        container.addView(
            text(
                "点卡片编辑性格与语气，长按删除。识屏时只要顶部微信昵称/备注名等于「昵称」或任一「别名」（自动忽略大小写与群人数后缀），即自动套用专属语气。",
                11.5f, muted
            ).apply { setPadding(dp(2), dp(12), 0, 0) }
        )
    }

    private fun contactRow(c0: Contact): View {
        val c = card()
        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headRow.addView(text(c0.name.ifBlank { "（无名）" }, 15.5f, ink, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (c0.relationship.isNotBlank()) {
            headRow.addView(tagBadge(c0.relationship.replace("\n", " ").take(12), accentSoft, accent))
        }
        c.addView(headRow)

        if (c0.personality.isNotBlank()) {
            c.addView(
                text("性格：" + c0.personality.replace("\n", " ").take(46), 12.5f, sub)
                    .apply { setPadding(0, dp(6), 0, 0) }
            )
        }
        if (c0.replyStyle.isNotBlank()) {
            c.addView(
                text("语气：" + c0.replyStyle.replace("\n", " ").take(56), 12.5f, accent, bold = true)
                    .apply { setPadding(0, dp(4), 0, 0) }
            )
        }
        if (c0.aliases.isNotEmpty()) {
            c.addView(
                text("别名：" + c0.aliases.joinToString("、"), 11.5f, muted)
                    .apply { setPadding(0, dp(4), 0, 0) }
            )
        }
        if (c0.notes.isNotBlank()) {
            c.addView(
                text("备注：" + c0.notes.replace("\n", " ").take(44), 11.5f, muted)
                    .apply { setPadding(0, dp(3), 0, 0) }
            )
        }
        if (c0.apps.isNotEmpty()) {
            c.addView(
                text("来源：" + c0.apps.joinToString("、") { appLabel(it) }, 11.5f, muted)
                    .apply { setPadding(0, dp(3), 0, 0) }
            )
        }

        val logN = store.logSize(c0.id)
        if (logN > 0) {
            val clear = TextView(this).apply {
                text = "清空此人本地历史（$logN 条）"
                textSize = 12f
                setTextColor(red)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(10), 0, dp(2))
                setOnClickListener {
                    confirm("清空历史", "删掉「${c0.name}」的 $logN 条本地聊天历史？性格与语气设置保留。") {
                        store.clearLog(c0.id)
                        render()
                    }
                }
            }
            c.addView(clear)
        }
        c.setOnClickListener { editContactDialog(c0, null, "") }
        c.setOnLongClickListener {
            confirm("删除联系人", "删除「${c0.name}」的性格语气配置及历史？不可恢复。") {
                store.deleteContact(c0.id)
                render()
            }
            true
        }
        return c
    }

    private fun editContactDialog(existing: Contact?, prefillName: String?, prefillApp: String) {
        val box = dialogBox()

        val nameEdit = edit(existing?.name ?: prefillName.orEmpty(), "填微信顶部显示的昵称或备注名，例如：陈总 / 小美")
        val relEdit = edit(existing?.relationship ?: "", "例如：直属领导 / 伴侣 / 死党 / 客户 / 妈妈")
        val personalityEdit = edit(
            existing?.personality ?: "",
            "例如：直爽怕麻烦、看重结论；或者：敏感细腻、嘴硬心软"
        ).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            gravity = Gravity.TOP
        }
        val styleEdit = edit(
            existing?.replyStyle ?: "",
            "告诉模型我对 TA 怎么说话，例如：熟络松弛带点调侃，用短句、别客套、不要像客服"
        ).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            gravity = Gravity.TOP
        }
        val aliasEdit = edit(
            existing?.aliases?.joinToString("\n") ?: "",
            "可选，每行一个（如 QQ/飞书里的另一个名字）"
        ).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            gravity = Gravity.TOP
        }
        val notesEdit = edit(existing?.notes ?: "", "可选，需要记住的事实（如忌口、项目背景、忌讳）").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            gravity = Gravity.TOP
        }

        // One-tap persona templates so the user doesn't have to write prompts from scratch
        box.addView(label("一键套用常见人设模板（套用后可自由修改）"))
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        PERSONA_TEMPLATES.forEach { tpl ->
            presetRow.addView(TextView(this).apply {
                text = tpl.label
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(accent)
                background = round(dp(10), accentSoft, stroke = true)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(6) }
                setOnClickListener {
                    relEdit.setText(tpl.relationship)
                    personalityEdit.setText(tpl.personality)
                    styleEdit.setText(tpl.replyStyle)
                    toast("已填入「${tpl.label}」模板")
                }
            })
        }
        box.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(presetRow)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        })

        box.addView(label("微信昵称 / 备注名（必填，用于自动识别匹配）"))
        box.addView(nameEdit)
        box.addView(label("双方关系"))
        box.addView(relEdit)
        box.addView(label("对方性格与沟通习惯"))
        box.addView(personalityEdit)
        box.addView(label("我对 TA 的回复语气提示词（核心）"))
        box.addView(styleEdit)
        box.addView(label("跨 App 别名（每行一个，可选）"))
        box.addView(aliasEdit)
        box.addView(label("事实备注（可选）"))
        box.addView(notesEdit)

        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "新建联系人性格与语气" else "编辑「${existing.name}」的语气")
            .setView(wrapScroll(box))
            .setPositiveButton("保存") { _, _ ->
                val name = nameEdit.text.toString().trim()
                if (name.isBlank()) {
                    toast("昵称不能为空")
                    return@setPositiveButton
                }
                val mergedApps = (existing?.apps ?: emptyList()).let { base ->
                    if (prefillApp.isNotBlank() && prefillApp !in base) base + prefillApp else base
                }
                store.saveContact(
                    Contact(
                        id = existing?.id ?: KbStore.newId(),
                        name = name,
                        aliases = aliasEdit.text.toString().split("\n")
                            .map { it.trim() }.filter { it.isNotEmpty() },
                        apps = mergedApps,
                        relationship = relEdit.text.toString().trim(),
                        personality = personalityEdit.text.toString().trim(),
                        replyStyle = styleEdit.text.toString().trim(),
                        notes = notesEdit.text.toString().trim(),
                        autoSummary = existing?.autoSummary ?: ""
                    )
                )
                toast("已保存「$name」的专属语气，回聊天点 ↻ 即生效")
                render()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ----------------------------------------------------------------- notes

    private fun renderNotes() {
        val notes = store.notes().sortedByDescending { it.updatedAt }
        container.addView(twoButtons("新建笔记", { editNoteDialog(null) }, "从文本导入", { importNotesDialog() }))
        if (notes.isEmpty()) {
            container.addView(emptyCard("还没有笔记。可以记下常用事实：忌口、行程安排、项目代号等，命中关键词时自动带入回复。"))
            return
        }
        notes.forEach { container.addView(noteRow(it)) }
        container.addView(
            text("点条目编辑，长按删除。命中规则：任一标签或标题出现在会话标题或最近 6 条消息里。", 11.5f, muted)
                .apply { setPadding(dp(2), dp(12), 0, 0) }
        )
    }

    private fun noteRow(n: Note): View {
        val c = card()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val head = n.title.ifBlank { "（无标题）" } + if (n.alwaysOn) "  · 常驻" else ""
        left.addView(text(head, 15f, ink, bold = true))
        left.addView(
            text(if (n.tags.isEmpty()) "无标签" else "标签：" + n.tags.joinToString("、"), 12f, muted)
                .apply { setPadding(0, dp(3), 0, 0) }
        )
        left.addView(
            text(n.content.replace("\n", " ").take(46), 12.5f, sub)
                .apply { setPadding(0, dp(3), 0, 0) }
        )
        row.addView(left)
        row.addView(smallToggle(n.enabled) {
            store.saveNote(n.copy(enabled = !n.enabled))
            render()
        })
        c.addView(row)
        c.setOnClickListener { editNoteDialog(n) }
        c.setOnLongClickListener {
            confirm("删除笔记", "删除「${n.title}」？不可恢复。") {
                store.deleteNote(n.id)
                render()
            }
            true
        }
        return c
    }

    private fun editNoteDialog(existing: Note?) {
        val box = dialogBox()
        val titleEdit = edit(existing?.title ?: "", "标题，例如：口味忌口")
        val contentEdit = edit(existing?.content ?: "", "正文，写清楚事实本身").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 4
            gravity = Gravity.TOP
        }
        val tagsEdit = edit(existing?.tags?.joinToString("，") ?: "", "逗号分隔，例如：吃饭，周末")
        val alwaysRow = toggleRow("常驻（每次分析都带上）", existing?.alwaysOn ?: false)
        val enabledRow = toggleRow("启用", existing?.enabled ?: true)
        box.addView(label("标题")); box.addView(titleEdit)
        box.addView(label("正文")); box.addView(contentEdit)
        box.addView(label("标签")); box.addView(tagsEdit)
        box.addView(alwaysRow); box.addView(enabledRow)

        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "新建笔记" else "编辑笔记")
            .setView(wrapScroll(box))
            .setPositiveButton("保存") { _, _ ->
                val title = titleEdit.text.toString().trim()
                val content = contentEdit.text.toString().trim()
                if (title.isBlank() && content.isBlank()) {
                    toast("标题和正文不能都空着")
                    return@setPositiveButton
                }
                store.saveNote(
                    Note(
                        id = existing?.id ?: KbStore.newId(),
                        title = title,
                        content = content,
                        tags = splitTags(tagsEdit.text.toString()),
                        alwaysOn = (alwaysRow.tag as? Boolean) ?: false,
                        enabled = (enabledRow.tag as? Boolean) ?: true
                    )
                )
                render()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun importNotesDialog() {
        val box = dialogBox()
        box.addView(text("按空行分段，每段第一行当标题，其余当正文。", 12f, sub))
        val input = edit("", "口味忌口\n不吃香菜，海鲜过敏\n\n项目代号\n内部叫小蓝").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 8
            gravity = Gravity.TOP
        }
        box.addView(input)
        AlertDialog.Builder(this)
            .setTitle("从文本导入")
            .setView(wrapScroll(box))
            .setPositiveButton("导入") { _, _ ->
                val chunks = input.text.toString().split(Regex("\\r?\\n[ \\t]*\\r?\\n"))
                var n = 0
                chunks.forEach { chunk ->
                    val lines = chunk.trim().split("\n").map { it.trim() }.filter { it.isNotEmpty() }
                    if (lines.isNotEmpty()) {
                        store.saveNote(
                            Note(
                                id = KbStore.newId(),
                                title = lines.first(),
                                content = lines.drop(1).joinToString("\n")
                            )
                        )
                        n++
                    }
                }
                toast(if (n == 0) "没解析出内容" else "已导入 $n 条")
                render()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun splitTags(raw: String): List<String> =
        raw.split(",", "，", "、").map { it.trim() }.filter { it.isNotEmpty() }

    private fun appLabel(pkg: String): String = when (pkg) {
        "com.tencent.mm" -> "微信"
        "com.tencent.mobileqq" -> "QQ"
        "com.alibaba.android.rimet" -> "钉钉"
        "com.ss.android.lark" -> "飞书"
        "com.xingin.xhs" -> "小红书"
        "com.whatsapp" -> "WhatsApp"
        "org.telegram.messenger" -> "Telegram"
        "com.twitter.android" -> "X"
        else -> pkg
    }

    // ----------------------------------------------------------------- atoms

    private fun confirm(title: String, msg: String, onYes: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title).setMessage(msg)
            .setPositiveButton("确定") { _, _ -> onYes() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    private fun dialogBox() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(8), dp(18), dp(4))
    }

    private fun wrapScroll(v: View) = ScrollView(this).apply { addView(v) }

    private fun twoButtons(a: String, onA: () -> Unit, b: String?, onB: (() -> Unit)?): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        row.addView(wideBtn(a, true, onA))
        if (b != null && onB != null) row.addView(wideBtn(b, false, onB))
        return row
    }

    private fun wideBtn(labelText: String, primary: Boolean, onClick: () -> Unit) = TextView(this).apply {
        text = labelText
        textSize = 14f
        gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(if (primary) Color.WHITE else accent)
        background = round(dp(12), if (primary) accent else Color.WHITE, stroke = !primary)
        setPadding(dp(12), dp(11), dp(12), dp(11))
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            .apply { rightMargin = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun tagBadge(label: String, bgColor: Int, fgColor: Int) = TextView(this).apply {
        text = label
        textSize = 11f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(fgColor)
        background = round(dp(8), bgColor)
        setPadding(dp(8), dp(3), dp(8), dp(3))
    }

    private fun smallToggle(on: Boolean, onClick: () -> Unit) = TextView(this).apply {
        text = if (on) "开" else "关"
        textSize = 13f
        gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(if (on) Color.WHITE else sub)
        background = round(dp(10), if (on) accent else Color.parseColor("#E2E8F0"))
        setPadding(dp(16), dp(6), dp(16), dp(6))
        setOnClickListener { onClick() }
    }

    private fun toggleRow(labelText: String, initial: Boolean): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(2))
            tag = initial
        }
        val lab = text(labelText, 14f, ink).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val sw = TextView(this).apply {
            text = if (initial) "开" else "关"
            textSize = 13f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (initial) Color.WHITE else sub)
            background = round(dp(10), if (initial) accent else Color.parseColor("#E2E8F0"))
            setPadding(dp(18), dp(6), dp(18), dp(6))
        }
        sw.setOnClickListener {
            val now = !((row.tag as? Boolean) ?: true)
            row.tag = now
            sw.text = if (now) "开" else "关"
            sw.setTextColor(if (now) Color.WHITE else sub)
            sw.background = round(dp(10), if (now) accent else Color.parseColor("#E2E8F0"))
        }
        row.addView(lab)
        row.addView(sw)
        return row
    }

    private fun emptyCard(msg: String): View = card().apply {
        addView(text(msg, 13f, sub).apply { setLineSpacing(dp(3).toFloat(), 1f) })
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(Color.WHITE)
            setStroke(dp(1), border)
        }
        setPadding(dp(15), dp(13), dp(15), dp(13))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }
    }

    private fun label(t: String) = text(t, 13f, ink, bold = true).apply { setPadding(0, dp(12), 0, dp(4)) }

    private fun edit(value: String, hintText: String) = EditText(this).apply {
        setText(value)
        hint = hintText
        textSize = 14f
        setTextColor(ink)
        setHintTextColor(muted)
        background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(Color.parseColor("#F8FAFC"))
            setStroke(dp(1), border)
        }
        setPadding(dp(11), dp(10), dp(11), dp(10))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(3) }
    }

    private fun text(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun round(radius: Int, color: Int, stroke: Boolean = false) = GradientDrawable().apply {
        cornerRadius = radius.toFloat()
        setColor(color)
        if (stroke) setStroke(dp(1), accentBorder)
    }

    private data class PersonaTemplate(
        val label: String,
        val relationship: String,
        val personality: String,
        val replyStyle: String
    )

    companion object {
        const val EXTRA_OPEN_CONTACT_TITLE = "open_contact_title"
        const val EXTRA_OPEN_CONTACT_APP = "open_contact_app"

        private val PERSONA_TEMPLATES = listOf(
            PersonaTemplate(
                label = "👔 领导/上级",
                relationship = "直属领导/上级",
                personality = "看重结果和执行效率，喜欢先听结论，不喜欢推诿和过多铺垫",
                replyStyle = "先说结论再补关键节点，简洁靠谱、礼貌但不卑微，不用网络梗和花哨表情"
            ),
            PersonaTemplate(
                label = "💼 同事/客户",
                relationship = "工作同事/合作方",
                personality = "注重协作细节和明确交付时间，沟通偏务实",
                replyStyle = "专业友好、言简意赅，确认清楚时间和分工，有礼貌但保持清晰边界"
            ),
            PersonaTemplate(
                label = "💕 伴侣/心动",
                relationship = "伴侣/亲密对象",
                personality = "在意情绪回应和细节，有时会口是心非或小傲娇",
                replyStyle = "先接住情绪再回应事情，温柔松弛有生活感，短句亲昵自然，不讲大道理、不油腻"
            ),
            PersonaTemplate(
                label = "🍻 死党/好友",
                relationship = "很熟的朋友/死党",
                personality = "直爽幽默、爱开玩笑，不需要客套寒暄",
                replyStyle = "轻松随意、极短口语，可适度调侃玩梗，像平时真人打字，千万别像客服"
            ),
            PersonaTemplate(
                label = "🏡 父母/长辈",
                relationship = "父母/家中长辈",
                personality = "容易操心和反复叮嘱，很看重关心和报平安",
                replyStyle = "温和耐心、用大白话，多顺着说多安抚报平安，少争辩少说教"
            )
        )
    }
}
