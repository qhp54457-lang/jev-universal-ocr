package com.jev.probe

import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.jev.probe.capture.ChatCaptureService
import com.jev.probe.core.CrashDiagnostics
import com.jev.probe.core.Prefs
import kotlin.math.roundToInt

/**
 * Modern home dashboard:
 * - Hero readiness banner with live model summary
 * - 3-step visual workflow strip explaining one-tap capture & ↻ contact-switch refresh
 * - Clear permission checklist & quick settings / knowledge base access
 */
class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var container: LinearLayout

    private val bg = Color.parseColor("#F4F6FA")
    private val indigo = Color.parseColor("#4F46E5")
    private val indigoDark = Color.parseColor("#312E81")
    private val indigoSoft = Color.parseColor("#EEF2FF")
    private val border = Color.parseColor("#E2E8F0")
    private val green = Color.parseColor("#16A34A")
    private val greenSoft = Color.parseColor("#DCFCE7")
    private val amber = Color.parseColor("#D97706")
    private val amberSoft = Color.parseColor("#FEF3C7")
    private val red = Color.parseColor("#DC2626")
    private val redSoft = Color.parseColor("#FEE2E2")
    private val ink = Color.parseColor("#0F172A")
    private val sub = Color.parseColor("#475569")
    private val muted = Color.parseColor("#94A3B8")

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        window.decorView.setBackgroundColor(bg)

        val scroll = ScrollView(this)
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(30))
        }
        container.padForSystemBars()
        scroll.addView(container)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        build()
    }

    private fun build() {
        container.removeAllViews()

        val a11ySetting = isA11yEnabled()
        val a11yLive = ChatCaptureService.isConnected
        val a11yFault = a11ySetting && !a11yLive
        val a11y = a11ySetting && a11yLive
        val overlay = Settings.canDrawOverlays(this)
        val key = prefs.hasKey()
        val ready = a11y && overlay && key && prefs.enabled

        // 1) Hero banner card
        container.addView(heroCard(ready, a11y, overlay, key))

        // 1.5) Live health alert when OS says enabled but accessibility binding faulted/disconnected
        if (a11yFault) {
            container.addView(faultBannerCard())
        }

        // 1.6) Local crash diagnostic card (shown only if a caught error was recorded)
        CrashDiagnostics.read(this)?.let { crashText ->
            container.addView(crashBannerCard(crashText))
        }

        // 2) 3-step quick interaction guide (first-principles mental model)
        container.addView(sectionLabel("极简三步用法"))
        container.addView(guideStrip())

        // 3) Permission checklist
        container.addView(sectionLabel("运行权限"))
        container.addView(
            permCard(
                "无障碍服务",
                if (a11yFault) "系统开关已开但服务未连通：请点右侧进入无障碍，先关掉开关再重新打开" else "仅在你点悬浮球或 ↻ 时离线识屏",
                granted = a11y,
                customActionText = if (a11yFault) "去重开关" else null
            ) {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        )
        container.addView(permCard("悬浮窗权限", "在微信、QQ 等任意聊天页显示副驾卡片", overlay) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        container.addView(permCard("后台保活（自启动 + 省电无限制）", "小米/澎湃 OS 建议开启，防止切应用后悬浮球消失", null) {
            runCatching {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        })

        // 4) Configuration & Knowledge base
        container.addView(sectionLabel("模型与个性化"))
        container.addView(actionRow("悬浮窗生效应用（严格限定）", "当前仅在：${prefs.allowedAppsSummary()}") {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
        container.addView(actionRow("接口与模型设置", "判断：${prefs.judgeModel.ifBlank { "未设" }} · 回复：${prefs.replyModel.ifBlank { "未设" }}") {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
        container.addView(actionRow("联系人性格与回复语气", "按微信昵称设置不同性格与专属回复风格（含 5 套一键模板）") {
            startActivity(Intent(this, KnowledgeActivity::class.java))
        })

        // 5) Master toggle
        val toggle = bigToggle(prefs.enabled)
        toggle.setOnClickListener {
            prefs.enabled = !prefs.enabled
            build()
        }
        container.addView(toggle)

        // Footer safety note
        container.addView(text(
            "安全边界：截图仅在手机内存做离线 OCR 绝不上传；文本仅走 HTTPS 官方加密接口；绝不自动发消息。基于 MIT 开源项目 jev-chat-jarvis 二次开发。",
            11f, muted
        ).apply {
            setPadding(dp(4), dp(14), dp(4), 0)
            setLineSpacing(dp(3).toFloat(), 1f)
        })
    }

    private fun heroCard(ready: Boolean, a11y: Boolean, overlay: Boolean, key: Boolean): View {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(indigoDark, indigo)
            ).apply { cornerRadius = dp(22).toFloat() }
            elevation = dp(6).toFloat()
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(text("Jev 离线副驾", 22f, Color.WHITE, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val badgeText = when {
            !prefs.enabled -> "● 已暂停"
            ready -> "● 已就绪"
            else -> "● 待配置"
        }
        val badgeBg = when {
            !prefs.enabled -> Color.argb(60, 255, 255, 255)
            ready -> Color.argb(230, 22, 163, 74)
            else -> Color.argb(220, 217, 119, 6)
        }
        topRow.addView(TextView(this).apply {
            text = badgeText
            textSize = 11.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = roundBg(dp(12), badgeBg)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        })
        c.addView(topRow)

        c.addView(text(
            "全应用离线 OCR 读屏 · 看懂意图再回消息",
            13f, Color.argb(215, 255, 255, 255)
        ).apply { setPadding(0, dp(6), 0, dp(14)) })

        // Status chips row
        val chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chips.addView(heroChip("无障碍", a11y))
        chips.addView(heroChip("悬浮窗", overlay).apply {
            (layoutParams as LinearLayout.LayoutParams).leftMargin = dp(8)
        })
        chips.addView(heroChip("接口密钥", key).apply {
            (layoutParams as LinearLayout.LayoutParams).leftMargin = dp(8)
        })
        c.addView(chips)
        return c
    }

    private fun heroChip(label: String, ok: Boolean): View = TextView(this).apply {
        text = (if (ok) "✓ " else "✗ ") + label
        textSize = 11.5f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(if (ok) Color.WHITE else Color.argb(210, 254, 226, 226))
        background = roundBg(dp(10), Color.argb(if (ok) 55 else 40, 255, 255, 255))
        setPadding(dp(10), dp(5), dp(10), dp(5))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun guideStrip(): View {
        val c = cardBox()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        row.addView(guideStep("1", "进聊天", "打开微信/QQ 等"))
        row.addView(guideStep("2", "点球 / ↻", "换人点 ↻ 秒刷新"))
        row.addView(guideStep("3", "选回复", "点候选填入/复制"))
        c.addView(row)
        return c
    }

    private fun guideStep(num: String, title: String, desc: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(4), dp(2), dp(4), dp(2))
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        addView(TextView(this@MainActivity).apply {
            text = num
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(indigo)
            background = roundBg(dp(12), indigoSoft)
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
        })
        addView(text(title, 13f, ink, bold = true).apply { setPadding(0, dp(6), 0, dp(2)) })
        addView(text(desc, 11f, muted).apply { gravity = Gravity.CENTER })
    }

    private fun faultBannerCard(): View {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg(dp(16), amberSoft, strokeColor = amber)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        c.addView(text("⚠ 无障碍服务需要重新开关一次", 14f, amber, bold = true))
        c.addView(text(
            "覆盖安装新版或系统曾提示“此服务出现故障”时，系统不会自动重连服务。请点下方进入无障碍，把「使用“Jev离线副驾”」先关掉再重新打开即可恢复。",
            12f, ink
        ).apply {
            setPadding(0, dp(4), 0, dp(10))
            setLineSpacing(dp(2).toFloat(), 1f)
        })
        c.addView(TextView(this).apply {
            text = "去无障碍设置重启开关"
            textSize = 13f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = roundBg(dp(10), amber)
            setPadding(dp(14), dp(9), dp(14), dp(9))
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        })
        return c
    }

    private fun crashBannerCard(crashText: String): View {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg(dp(16), redSoft, strokeColor = red)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        c.addView(text("最近拦截到的异常记录（不含聊天内容）", 13f, red, bold = true))
        c.addView(text(crashText, 11f, ink).apply {
            setPadding(0, dp(5), 0, dp(8))
            setLineSpacing(dp(2).toFloat(), 1f)
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(TextView(this).apply {
            text = "复制诊断信息"
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = roundBg(dp(9), red)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            setOnClickListener {
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("jev_diag", crashText))
                Toast.makeText(this@MainActivity, "已复制诊断信息", Toast.LENGTH_SHORT).show()
            }
        })
        row.addView(TextView(this).apply {
            text = "清除"
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(sub)
            background = roundBg(dp(9), Color.WHITE, strokeColor = border)
            setPadding(dp(14), dp(7), dp(14), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(8) }
            setOnClickListener {
                CrashDiagnostics.clear(this@MainActivity)
                build()
            }
        })
        c.addView(row)
        return c
    }

    private fun permCard(
        title: String,
        desc: String,
        granted: Boolean?,
        customActionText: String? = null,
        onClick: () -> Unit
    ): View {
        val c = cardBox()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        left.addView(text(title, 14.5f, ink, bold = true))
        left.addView(text(desc, 12f, sub).apply { setPadding(0, dp(3), 0, 0) })
        row.addView(left)

        val pillText = customActionText ?: when (granted) {
            true -> "✓ 已开启"
            false -> "去开启"
            null -> "去检查"
        }
        val pillBg = when {
            customActionText != null -> amber
            granted == true -> greenSoft
            granted == false -> indigo
            else -> indigoSoft
        }
        val pillFg = when {
            customActionText != null -> Color.WHITE
            granted == true -> green
            granted == false -> Color.WHITE
            else -> indigo
        }
        row.addView(TextView(this).apply {
            text = pillText
            textSize = 12.5f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(pillFg)
            background = roundBg(dp(12), pillBg)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { onClick() }
        })
        c.addView(row)
        return c
    }

    private fun actionRow(title: String, desc: String, onClick: () -> Unit): View {
        val c = cardBox()
        c.setOnClickListener { onClick() }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        left.addView(text(title, 14.5f, ink, bold = true))
        left.addView(text(desc, 12f, sub).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, 0)
        })
        row.addView(left)
        row.addView(text("›", 22f, muted))
        c.addView(row)
        return c
    }

    private fun bigToggle(on: Boolean): View = TextView(this).apply {
        text = if (on) "副驾运行中 · 点击暂停" else "副驾已暂停 · 点击开启"
        textSize = 15f
        gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(if (on) Color.WHITE else indigo)
        background = if (on) {
            GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(indigoDark, indigo)
            ).apply { cornerRadius = dp(16).toFloat() }
        } else {
            roundBg(dp(16), Color.WHITE, strokeColor = indigo)
        }
        elevation = dp(2).toFloat()
        setPadding(dp(16), dp(15), dp(16), dp(15))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(18) }
    }

    // ---------------------------------------------------------------- atoms

    private fun cardBox(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundBg(dp(16), Color.WHITE, strokeColor = border)
        setPadding(dp(15), dp(13), dp(15), dp(13))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(9) }
    }

    private fun sectionLabel(t: String) = text(t, 12f, muted, bold = true).apply {
        setPadding(dp(4), dp(18), 0, dp(2))
    }

    private fun text(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun roundBg(radius: Int, color: Int, strokeColor: Int? = null) = GradientDrawable().apply {
        cornerRadius = radius.toFloat()
        setColor(color)
        if (strokeColor != null) setStroke(dp(1), strokeColor)
    }

    private fun isA11yEnabled(): Boolean {
        val enabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val cn = ComponentName(this, com.jev.probe.capture.ChatCaptureService::class.java)
        return enabled.contains(cn.flattenToString()) || enabled.contains(cn.flattenToShortString())
    }
}
