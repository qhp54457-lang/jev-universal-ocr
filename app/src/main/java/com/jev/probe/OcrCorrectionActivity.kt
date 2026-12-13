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
import androidx.appcompat.app.AppCompatActivity
import com.jev.probe.core.Msg
import com.jev.probe.core.kb.KbStore
import kotlin.math.roundToInt

/** In-process bridge between [ChatCaptureService] and [OcrCorrectionActivity]. */
internal object OcrCorrectionBridge {
    data class Draft(
        val pkg: String,
        val title: String?,
        val messages: List<Msg>
    )

    @Volatile var pending: Draft? = null
    @Volatile var onApply: ((pkg: String, title: String?, messages: List<Msg>) -> Unit)? = null
}

/**
 * Interactive OCR correction screen:
 * Lets the user inspect every recognized chat message (`对方` / `我`), fix OCR
 * typos, flip speaker side with 1 tap, delete wallpaper noise, add missed lines
 * or sticker descriptions, or pick/edit the contact nickname — then re-run Jev
 * judgment & reply generation immediately on the corrected conversation.
 */
class OcrCorrectionActivity : AppCompatActivity() {

    private val bg = Color.parseColor("#F4F6FA")
    private val indigo = Color.parseColor("#4F46E5")
    private val indigoDark = Color.parseColor("#4338CA")
    private val indigoSoft = Color.parseColor("#EEF2FF")
    private val indigoBorder = Color.parseColor("#C7D2FE")
    private val border = Color.parseColor("#E2E8F0")
    private val ink = Color.parseColor("#0F172A")
    private val sub = Color.parseColor("#475569")
    private val muted = Color.parseColor("#94A3B8")
    private val otherBg = Color.parseColor("#F1F5F9")
    private val red = Color.parseColor("#DC2626")
    private val redSoft = Color.parseColor("#FEE2E2")

    private class RowState(
        var side: String,
        val edit: EditText,
        val view: View
    )

    private val rows = ArrayList<RowState>()
    private lateinit var rowsHost: LinearLayout
    private lateinit var titleEdit: EditText
    private var targetPkg: String = ""

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val draft = OcrCorrectionBridge.pending
        if (draft == null) {
            finish()
            return
        }
        targetPkg = draft.pkg
        window.decorView.setBackgroundColor(bg)

        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        outer.padForSystemBars()

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(20))
        }
        scroll.addView(content)
        outer.addView(scroll)

        // Header
        content.addView(text("核对与纠正识别内容", 21f, ink, bold = true))
        content.addView(
            text(
                "以下是本机 OCR 喂给 Jev 的对话内容。可以直接改错字、点「对方/我」切换归属、删掉杂字或补充漏认的句子与表情包含义。",
                12f, sub
            ).apply {
                setPadding(0, dp(5), 0, dp(10))
                setLineSpacing(dp(3).toFloat(), 1f)
            }
        )

        // Section 1: Contact name + quick-pick saved contacts
        val contactCard = card()
        contactCard.addView(text("当前聊天对象（用于匹配专属性格与回复语气）", 13f, ink, bold = true))
        titleEdit = edit(draft.title.orEmpty(), "例如：小美 / 王总（留空则按未识别对象处理）")
        contactCard.addView(titleEdit)

        val savedContacts = runCatching { KbStore.get(this).contacts() }.getOrDefault(emptyList())
        if (savedContacts.isNotEmpty()) {
            contactCard.addView(text("快速点选已存联系人：", 11.5f, muted).apply {
                setPadding(0, dp(8), 0, dp(4))
            })
            val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            savedContacts.take(12).forEach { c ->
                chipRow.addView(TextView(this).apply {
                    text = c.name
                    textSize = 12f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(indigo)
                    background = round(dp(10), indigoSoft, strokeColor = indigoBorder)
                    setPadding(dp(11), dp(6), dp(11), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { rightMargin = dp(6) }
                    setOnClickListener {
                        titleEdit.setText(c.name)
                        titleEdit.setSelection(c.name.length)
                    }
                })
            }
            contactCard.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(chipRow)
            })
        }
        content.addView(contactCard)

        // Section 2: Editable message list
        val msgCard = card()
        msgCard.addView(text("识别到的对话内容（按从上到下顺序）", 13f, ink, bold = true))
        msgCard.addView(text("点左侧按钮可切换「对方 ↔ 我」，点右侧 × 删除误识行。", 11.5f, muted).apply {
            setPadding(0, dp(3), 0, dp(8))
        })

        rowsHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        msgCard.addView(rowsHost)

        if (draft.messages.isEmpty()) {
            addMessageRow("other", "")
        } else {
            draft.messages.forEach { m -> addMessageRow(m.side, m.text) }
        }

        // Quick-add row buttons
        val addRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        addRow.addView(smallActionBtn("＋ 补加对方消息") {
            val row = addMessageRow("other", "")
            row.edit.requestFocus()
        })
        addRow.addView(smallActionBtn("＋ 补加我方消息") {
            val row = addMessageRow("me", "")
            row.edit.requestFocus()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).leftMargin = dp(8)
        })
        msgCard.addView(addRow)
        content.addView(msgCard)

        // Sticky bottom action bar
        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.WHITE)
            elevation = dp(8).toFloat()
            setPadding(dp(16), dp(12), dp(16), dp(14))
        }
        val cancelBtn = TextView(this).apply {
            text = "取消"
            textSize = 14.5f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(sub)
            background = round(dp(12), otherBg, strokeColor = border)
            setPadding(dp(18), dp(12), dp(18), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnClickListener { finish() }
        }
        val applyBtn = TextView(this).apply {
            text = "确认修正并重新分析"
            textSize = 15f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(indigoDark, indigo)
            ).apply { cornerRadius = dp(12).toFloat() }
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(10)
            }
            setOnClickListener { submitCorrection() }
        }
        bottomBar.addView(cancelBtn)
        bottomBar.addView(applyBtn)
        outer.addView(bottomBar)

        setContentView(outer)
    }

    private fun addMessageRow(initialSide: String, initialText: String): RowState {
        val rowView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(0, dp(4), 0, dp(4))
        }

        val sideBtn = TextView(this).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(8), dp(9), dp(8), dp(9))
            layoutParams = LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            }
        }

        val editBox = EditText(this).apply {
            setText(initialText)
            hint = "输入消息内容或表情包含义…"
            textSize = 14f
            setTextColor(ink)
            setHintTextColor(muted)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 4
            background = round(dp(10), Color.parseColor("#F8FAFC"), strokeColor = border)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(6)
                rightMargin = dp(6)
            }
        }

        val delBtn = TextView(this).apply {
            text = "×"
            textSize = 16f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(red)
            background = round(dp(10), redSoft)
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(36)).apply {
                topMargin = dp(2)
            }
        }

        val state = RowState(initialSide, editBox, rowView)
        fun paintSide() {
            val isMe = state.side == "me"
            sideBtn.text = if (isMe) "我" else "对方"
            sideBtn.setTextColor(if (isMe) Color.WHITE else sub)
            sideBtn.background = round(dp(10), if (isMe) indigo else otherBg, strokeColor = if (isMe) null else border)
        }
        paintSide()
        sideBtn.setOnClickListener {
            state.side = if (state.side == "me") "other" else "me"
            paintSide()
        }
        delBtn.setOnClickListener {
            rows.remove(state)
            rowsHost.removeView(rowView)
        }

        rowView.addView(sideBtn)
        rowView.addView(editBox)
        rowView.addView(delBtn)
        rows.add(state)
        rowsHost.addView(rowView)
        return state
    }

    private fun submitCorrection() {
        val cleaned = rows.mapNotNull { r ->
            val t = r.edit.text.toString().trim()
            if (t.isEmpty()) null else Msg(r.side, t)
        }
        if (cleaned.isEmpty()) {
            Toast.makeText(this, "请至少保留一条聊天内容", Toast.LENGTH_SHORT).show()
            return
        }
        val title = titleEdit.text.toString().trim().takeIf { it.isNotEmpty() }
        OcrCorrectionBridge.pending = null
        OcrCorrectionBridge.onApply?.invoke(targetPkg, title, cleaned)
        finish()
    }

    private fun smallActionBtn(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 12.5f
        gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(indigo)
        background = round(dp(10), indigoSoft, strokeColor = indigoBorder)
        setPadding(dp(10), dp(8), dp(10), dp(8))
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        setOnClickListener { onClick() }
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = round(dp(16), Color.WHITE, strokeColor = border)
        setPadding(dp(14), dp(13), dp(14), dp(13))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }
    }

    private fun edit(value: String, hintText: String) = EditText(this).apply {
        setText(value)
        hint = hintText
        textSize = 14f
        setTextColor(ink)
        setHintTextColor(muted)
        background = round(dp(10), Color.parseColor("#F8FAFC"), strokeColor = border)
        setPadding(dp(11), dp(10), dp(11), dp(10))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) }
    }

    private fun text(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun round(radius: Int, color: Int, strokeColor: Int? = null) = GradientDrawable().apply {
        cornerRadius = radius.toFloat()
        setColor(color)
        if (strokeColor != null) setStroke(dp(1), strokeColor)
    }
}
