package com.jev.probe.overlay

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.jev.probe.KnowledgeActivity
import com.jev.probe.SettingsActivity
import com.jev.probe.core.Analysis
import com.jev.probe.core.Msg
import com.jev.probe.core.Prefs
import com.jev.probe.core.RankedReply
import com.jev.probe.core.kb.Contact
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Floating copilot HUD with two forms:
 *
 * - **Bubble** (idle): a compact translucent-ring indigo pill; single tap
 *   immediately triggers offline OCR + analysis, long-press opens the menu.
 * - **Card** (active): a refined floating panel whose compact header always
 *   exposes one-tap **↻ refresh** (re-screenshot & analyze the newly opened
 *   chat without expanding or long-pressing) and **− minimize** back to bubble,
 *   alongside risk pill, intent summary, and expand/collapse chevron.
 *
 * Expanded view includes a collapsible OCR transcript preview so the user can
 * verify which contact and left/right messages were read, structured insight
 * chips, and tactile candidate reply cards (top pick highlighted). Never sends.
 */
class OverlayController(private val ctx: Context) {

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = Prefs(ctx)
    private val main = Handler(Looper.getMainLooper())

    private enum class Mode { BUBBLE, CARD }

    private var root: FrameLayout? = null
    private var lp: WindowManager.LayoutParams? = null
    private var mode: Mode? = null

    // Card views
    private var cardView: LinearLayout? = null
    private var riskPill: TextView? = null
    private var headText: TextView? = null
    private var subHeadText: TextView? = null
    private var statusText: TextView? = null
    private var refreshBtn: TextView? = null
    private var chevron: TextView? = null
    private var bodyScroll: MaxHeightScroll? = null
    private var body: LinearLayout? = null
    private var menuView: View? = null
    private var expanded = false
    private var showOcrPreview = false

    /** Header tap with nothing to show yet (or after an error): analyze the open chat. */
    var onManualAnalyze: (() -> Unit)? = null

    /** "换一组" / retry: draft a new set of candidates for the same judgment. */
    var onRegenerate: (() -> Unit)? = null

    /** Menu → file the open conversation as a knowledge-base contact. */
    var onSaveContact: (() -> Unit)? = null

    /** Single tap on bubble / header ↻ / footer 重截 → one-shot offline OCR + analysis. */
    var onOcrCapture: (() -> Unit)? = null

    /** Tap ✏️ 纠错重算 → open interactive OCR correction editor and re-run on corrected chat. */
    var onEditCorrection: (() -> Unit)? = null

    // State
    private var app: String? = null
    private var judgment: Analysis? = null
    private var replies: List<RankedReply>? = null
    private var replyError: String? = null
    private var errorMsg: String? = null
    private var ocrScanning = false
    private var judgeWaiting = false
    private var repliesWaiting = false
    private var waitStart = 0L
    private var lastFill: ((String) -> Unit)? = null
    private var ctxNotes = 0
    private var ctxHistory = 0
    private var noteText: String? = null
    private var snapshotTitle: String? = null
    private var snapshotMessages: List<Msg> = emptyList()
    private var activeContact: Contact? = null
    private var activeContactTitle: String? = null
    private var activeContactPkg: String? = null

    private val waitLabels = ArrayList<Pair<TextView, String>>()

    fun isShowing(): Boolean = root != null

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics
    ).roundToInt()

    private fun canOverlay(): Boolean = Settings.canDrawOverlays(ctx)

    private val screenW get() = ctx.resources.displayMetrics.widthPixels
    private val screenH get() = ctx.resources.displayMetrics.heightPixels
    private val cardW get() = minOf(screenW - dp(16), dp(376))

    private fun panelBg(): Int {
        val a = (prefs.overlayOpacity / 100f * 255).roundToInt().coerceIn(175, 255)
        return Color.argb(a, 255, 255, 255)
    }

    private fun roundedBox(
        radiusDp: Int,
        color: Int,
        strokeColor: Int? = null,
        strokeWidthDp: Int = 1
    ) = GradientDrawable().apply {
        cornerRadius = dp(radiusDp).toFloat()
        setColor(color)
        if (strokeColor != null) setStroke(dp(strokeWidthDp), strokeColor)
    }

    private fun gradientPill(radiusDp: Int, startColor: Int, endColor: Int, strokeColor: Int? = null) =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(startColor, endColor)).apply {
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }

    // ---------------------------------------------------------------- window

    private fun ensureWindow(): Boolean {
        if (root != null) return true
        if (!canOverlay()) {
            android.util.Log.w("JEVASSIST", "overlay: canDrawOverlays=false")
            return false
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        lp = params
        val r = FrameLayout(ctx)
        root = r
        mode = null
        try {
            wm.addView(r, params)
        } catch (e: Exception) {
            android.util.Log.e("JEVASSIST", "overlay addView failed: ${e.message}")
            root = null
            return false
        }
        return true
    }

    private fun updateLayout() {
        root?.let { r -> lp?.let { runCatching { wm.updateViewLayout(r, it) } } }
    }

    private fun setMode(m: Mode) {
        val r = root ?: return
        if (mode == m && r.childCount > 0) return
        mode = m
        dismissMenu()
        r.removeAllViews()
        clearCardRefs()
        val params = lp ?: return
        if (m == Mode.BUBBLE) {
            r.addView(buildBubble())
            params.x = if (prefs.bubbleX in 0..(screenW - dp(50))) prefs.bubbleX else dp(10)
            params.y = if (prefs.bubbleY >= 0) prefs.bubbleY else dp(160)
        } else {
            r.addView(buildCard())
            placeCard(params)
        }
        updateLayout()
    }

    private fun placeCard(params: WindowManager.LayoutParams) {
        val (x, y) = app?.let { prefs.cardPosition(it) } ?: (dp(8) to dp(76))
        params.x = x.coerceIn(dp(4), maxOf(dp(4), screenW - cardW - dp(4)))
        params.y = y.coerceIn(dp(24), screenH - dp(120))
    }

    private fun clearCardRefs() {
        cardView = null; riskPill = null; headText = null; subHeadText = null
        statusText = null; refreshBtn = null; chevron = null
        bodyScroll = null; body = null; expanded = false; waitLabels.clear()
    }

    // ---------------------------------------------------------------- bubble

    private fun buildBubble(): View {
        val b = TextView(ctx).apply {
            text = "Jev"
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            textSize = 13f
            letterSpacing = 0.03f
            setTypeface(typeface, Typeface.BOLD)
            alpha = 0.9f
            elevation = dp(8).toFloat()
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(COLOR_INDIGO_DARK, COLOR_INDIGO)
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), Color.argb(145, 255, 255, 255))
            }
            layoutParams = FrameLayout.LayoutParams(dp(48), dp(48))
        }
        attachDrag(b, widthPx = { dp(48) }, onTap = { onOcrCapture?.invoke() }) { x, y ->
            prefs.bubbleX = x; prefs.bubbleY = y
        }
        return b
    }

    // ------------------------------------------------------------------ card

    private fun buildCard(): View {
        val c = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBox(20, panelBg(), strokeColor = COLOR_BORDER, strokeWidthDp = 1)
            elevation = dp(10).toFloat()
            layoutParams = FrameLayout.LayoutParams(cardW, FrameLayout.LayoutParams.WRAP_CONTENT)
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(8), dp(8))
        }

        val pill = TextView(ctx).apply {
            textSize = 11.5f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            maxLines = 1
        }

        val titleCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(9), 0, dp(6), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val head = TextView(ctx).apply {
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(COLOR_INK)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val subHead = TextView(ctx).apply {
            textSize = 11f
            setTextColor(COLOR_MUTED)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        titleCol.addView(head)
        titleCol.addView(subHead)

        val status = TextView(ctx).apply {
            textSize = 11.5f
            setTextColor(COLOR_INDIGO)
            setPadding(0, 0, dp(4), 0)
        }

        // First-principles primary action: 1-tap refresh directly on the header bar
        val refresh = headerIconBtn("↻", "换人或新消息时点击重截") {
            onOcrCapture?.invoke()
        }

        // Quick minimize back to compact floating bubble
        val minimize = headerIconBtn("−", "收起为悬浮球") {
            showIdle(null)
        }

        val chev = TextView(ctx).apply {
            textSize = 14f
            setTextColor(COLOR_SUB)
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(4), dp(4), dp(4))
        }

        header.addView(pill)
        header.addView(titleCol)
        header.addView(status)
        header.addView(refresh)
        header.addView(minimize)
        header.addView(chev)

        attachDrag(header, widthPx = { cardW }, onTap = { onHeaderTap() }) { x, y ->
            app?.let { prefs.saveCardPosition(it, x, y) }
        }

        val scroll = MaxHeightScroll(ctx).apply {
            isVerticalScrollBarEnabled = false
            visibility = View.GONE
        }
        val b = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(12), dp(12))
        }
        scroll.addView(b)
        c.addView(header)
        c.addView(scroll)

        cardView = c
        riskPill = pill
        headText = head
        subHeadText = subHead
        statusText = status
        refreshBtn = refresh
        chevron = chev
        bodyScroll = scroll
        body = b
        render()
        return c
    }

    private fun headerIconBtn(symbol: String, desc: String, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            text = symbol
            contentDescription = desc
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(COLOR_SUB)
            gravity = Gravity.CENTER
            background = roundedBox(15, COLOR_SURFACE_SUB)
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                leftMargin = dp(4)
            }
            setOnClickListener { onClick() }
        }

    private fun onHeaderTap() {
        if (ocrScanning) return
        val nothingYet = judgment == null && replies.isNullOrEmpty() && !judgeWaiting
        if (nothingYet || (judgment == null && errorMsg != null)) {
            onOcrCapture?.invoke()
            return
        }
        setExpanded(!expanded)
    }

    private fun setExpanded(v: Boolean) {
        val s = bodyScroll ?: return
        expanded = v
        if (v) {
            val y = lp?.y ?: dp(76)
            s.maxH = minOf((screenH * 0.56f).roundToInt(), screenH - y - dp(120)).coerceAtLeast(dp(200))
        }
        s.visibility = if (v) View.VISIBLE else View.GONE
        render()
        updateLayout()
    }

    // ---------------------------------------------------------------- gestures

    private fun attachDrag(v: View, widthPx: () -> Int, onTap: () -> Unit, onDrop: (Int, Int) -> Unit) {
        var startX = 0; var startY = 0; var touchX = 0f; var touchY = 0f
        var moved = false; var longFired = false
        val longPress = Runnable { if (!moved) { longFired = true; showMenu(dp(50)) } }
        v.setOnTouchListener { _, e ->
            val p = lp ?: return@setOnTouchListener false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = p.x; startY = p.y; touchX = e.rawX; touchY = e.rawY
                    moved = false; longFired = false
                    v.postDelayed(longPress, 520)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - touchX).toInt()
                    val dy = (e.rawY - touchY).toInt()
                    if (!moved && (abs(dx) > dp(6) || abs(dy) > dp(6))) {
                        moved = true
                        v.removeCallbacks(longPress)
                    }
                    if (moved) {
                        p.x = (startX + dx).coerceIn(dp(4), maxOf(dp(4), screenW - widthPx() - dp(4)))
                        p.y = (startY + dy).coerceIn(dp(24), screenH - dp(120))
                        updateLayout()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.removeCallbacks(longPress)
                    when {
                        longFired -> Unit
                        moved -> onDrop(p.x, p.y)
                        else -> onTap()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(longPress)
                    true
                }
                else -> false
            }
        }
    }

    private fun showMenu(top: Int) {
        val r = root ?: return
        dismissMenu()
        val menu = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBox(16, panelBg(), strokeColor = COLOR_BORDER, strokeWidthDp = 1)
            elevation = dp(12).toFloat()
            setPadding(dp(6), dp(6), dp(6), dp(6))
            layoutParams = FrameLayout.LayoutParams(dp(204), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = top
            }
        }
        menu.addView(menuItem("↻  重新截屏识别") { dismissMenu(); onOcrCapture?.invoke() })
        menu.addView(menuItem("✏️ 核对与纠正识别内容") { dismissMenu(); onEditCorrection?.invoke() })
        if (mode == Mode.CARD) {
            menu.addView(menuItem("−  收起为悬浮球") { dismissMenu(); showIdle(null) })
        }
        menu.addView(menuItem("🎭 设置此人性格与回复语气") { dismissMenu(); openPersonaEditor() })
        menu.addView(menuItem("＋  把当前对象存为联系人") { dismissMenu(); onSaveContact?.invoke() })
        menu.addView(menuItem("⚙  打开设置") { dismissMenu(); openSettings() })
        menu.addView(menuItem("✕  暂时隐藏（本次）") { hide() })
        menu.addView(menuItem("取消", muted = true) { dismissMenu() })
        menuView = menu
        r.addView(menu)
    }

    private fun dismissMenu() {
        menuView?.let { root?.removeView(it) }
        menuView = null
    }

    private fun menuItem(label: String, muted: Boolean = false, onClick: () -> Unit) = TextView(ctx).apply {
        text = label
        setTextColor(if (muted) COLOR_MUTED else COLOR_INK)
        textSize = 13.5f
        setPadding(dp(12), dp(10), dp(12), dp(10))
        setOnClickListener { onClick() }
    }

    private fun openSettings() {
        runCatching {
            ctx.startActivity(Intent(ctx, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        if (expanded) setExpanded(false)
    }

    private fun openPersonaEditor() {
        runCatching {
            val intent = Intent(ctx, KnowledgeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val title = activeContact?.name?.takeIf { it.isNotBlank() }
                ?: activeContactTitle?.takeIf { it.isNotBlank() }
                ?: snapshotTitle?.takeIf { it.isNotBlank() }
            if (title != null) intent.putExtra(KnowledgeActivity.EXTRA_OPEN_CONTACT_TITLE, title)
            val pkg = activeContactPkg ?: app
            if (!pkg.isNullOrBlank()) intent.putExtra(KnowledgeActivity.EXTRA_OPEN_CONTACT_APP, pkg)
            ctx.startActivity(intent)
        }
        if (expanded) setExpanded(false)
    }

    // ------------------------------------------------------------ public API

    fun setApp(pkg: String?) {
        if (pkg == app) return
        app = pkg
        if (mode == Mode.CARD) lp?.let { placeCard(it); updateLayout() }
    }

    fun showIdle(title: String?) {
        if (!ensureWindow()) return
        setMode(if (title == null) Mode.BUBBLE else Mode.CARD)
        if (mode == Mode.CARD) render()
    }

    /** Called immediately after the screenshot completes, while ML Kit OCR is running (~0.4s). */
    fun showOcrScanning() {
        if (!ensureWindow()) return
        setMode(Mode.CARD)
        ocrScanning = true
        errorMsg = null
        render()
    }

    fun resetForNewConversation() {
        judgment = null; replies = null; replyError = null; errorMsg = null
        ocrScanning = false; judgeWaiting = false; repliesWaiting = false; stopTicker()
        lastFill = null; noteText = null; ctxNotes = 0; ctxHistory = 0
        snapshotTitle = null; snapshotMessages = emptyList(); showOcrPreview = false
        activeContact = null; activeContactTitle = null; activeContactPkg = null
        if (expanded) setExpanded(false)
        if (mode == Mode.CARD) render()
    }

    /** Clears previous contact's stale judgment/replies while preserving whether the user has the card open. */
    fun clearStaleResults() {
        judgment = null; replies = null; replyError = null; errorMsg = null
        lastFill = null; showOcrPreview = false
        if (mode == Mode.CARD) render()
    }

    fun beginRound() {
        if (!ensureWindow()) return
        setMode(Mode.CARD)
        ocrScanning = false
        errorMsg = null; replyError = null
        judgeWaiting = true; repliesWaiting = true
        ctxNotes = 0; ctxHistory = 0
        startTicker()
        render()
    }

    fun beginRegenerate() {
        replyError = null
        repliesWaiting = true
        startTicker()
        render()
    }

    fun currentReplyTexts(): List<String> = replies.orEmpty().map { it.text }

    fun setContextInfo(notes: Int, history: Int) { ctxNotes = notes; ctxHistory = history }

    /** Records the matched contact persona so the HUD can display tone status and open quick-edit. */
    fun setActiveContact(contact: Contact?, fallbackTitle: String?, pkg: String?) {
        activeContact = contact
        activeContactTitle = fallbackTitle
        activeContactPkg = pkg
        if (mode == Mode.CARD) render()
    }

    fun setNote(note: String?) { noteText = note }

    /** Stores OCR/captured conversation metadata so the user can verify who & what was read. */
    fun setSnapshotMeta(title: String?, messages: List<Msg>) {
        snapshotTitle = title?.takeIf { it.isNotBlank() }
        snapshotMessages = messages.takeLast(12)
        if (mode == Mode.CARD) render()
    }

    fun setHiddenForShot(hidden: Boolean) {
        root?.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
    }

    fun showError(msg: String) {
        if (!ensureWindow()) return
        setMode(Mode.CARD)
        ocrScanning = false
        errorMsg = msg
        judgeWaiting = false; repliesWaiting = false; stopTicker()
        render()
    }

    fun showJudgment(a: Analysis) {
        judgment = a; errorMsg = null; ocrScanning = false; judgeWaiting = false
        stopTickerIfIdle()
        render()
        flashIfCollapsed()
    }

    fun showReplies(ranked: List<RankedReply>, error: String? = null, onFill: (String) -> Unit) {
        lastFill = onFill
        replies = ranked
        replyError = error
        repliesWaiting = false
        stopTickerIfIdle()
        // Auto-expand on first completion if user hasn't collapsed manually? Keep unobtrusive:
        // expand only if card is already open, otherwise flash header border to signal readiness.
        render()
        flashIfCollapsed()
    }

    fun toast(msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

    fun hide() {
        val r = root ?: return
        stopTicker()
        runCatching { wm.removeView(r) }
        root = null; mode = null; menuView = null
        clearCardRefs()
    }

    // ---------------------------------------------------------------- ticker

    private val ticker = object : Runnable {
        override fun run() {
            if (!judgeWaiting && !repliesWaiting) return
            val s = ((SystemClock.elapsedRealtime() - waitStart) / 1000).toInt()
            if (s >= UI_LIMIT_S) { giveUp(); return }
            statusText?.text = "${s}s"
            waitLabels.forEach { (tv, label) -> tv.text = "$label ${s}s" }
            main.postDelayed(this, 1000)
        }
    }

    private fun startTicker() {
        waitStart = SystemClock.elapsedRealtime()
        main.removeCallbacks(ticker)
        main.post(ticker)
    }

    private fun stopTicker() { main.removeCallbacks(ticker) }

    private fun stopTickerIfIdle() { if (!judgeWaiting && !repliesWaiting) stopTicker() }

    private fun giveUp() {
        if (judgeWaiting) { judgeWaiting = false; if (judgment == null) errorMsg = "分析超时，点 ↻ 重试" }
        if (repliesWaiting) { repliesWaiting = false; if (replies.isNullOrEmpty()) replyError = "生成超时" }
        stopTicker()
        render()
    }

    private fun flashIfCollapsed() {
        val c = cardView ?: return
        if (expanded) return
        c.background = roundedBox(20, panelBg(), strokeColor = COLOR_INDIGO, strokeWidthDp = 2)
        main.postDelayed({
            cardView?.background = roundedBox(20, panelBg(), strokeColor = COLOR_BORDER, strokeWidthDp = 1)
        }, 900)
    }

    // --------------------------------------------------------------- rendering

    private fun render() {
        renderHeader()
        if (expanded) renderBody()
    }

    private fun renderHeader() {
        val pill = riskPill ?: return
        val a = judgment
        val lvl = a?.dangerLevel?.score?.roundToInt()
        when {
            ocrScanning -> {
                pill.text = "识屏"
                pill.setTextColor(Color.WHITE)
                pill.background = gradientPill(12, COLOR_INDIGO_DARK, COLOR_INDIGO)
            }
            lvl != null -> {
                pill.text = "${dangerWord(lvl)} $lvl/${a.dangerLevel.maxLevel}"
                pill.setTextColor(Color.WHITE)
                pill.background = roundedBox(12, dangerColor(lvl))
            }
            errorMsg != null -> {
                pill.text = "异常"
                pill.setTextColor(Color.WHITE)
                pill.background = roundedBox(12, COLOR_RED)
            }
            else -> {
                pill.text = "Jev"
                pill.setTextColor(Color.WHITE)
                pill.background = gradientPill(12, COLOR_INDIGO_DARK, COLOR_INDIGO)
            }
        }

        headText?.text = when {
            ocrScanning -> "离线识屏中…"
            a?.trueIntent != null -> INTENT[a.trueIntent.choice] ?: a.trueIntent.choice
            errorMsg != null -> errorMsg
            judgeWaiting -> "正在判读对话…"
            a != null -> "分析完成"
            else -> "点 ↻ 识别当前聊天"
        }

        // Subtitle shows the currently recognized contact & message count so user always knows who is analyzed
        val sub = subHeadText
        if (sub != null) {
            val parts = ArrayList<String>()
            val shownTitle = activeContact?.name?.takeIf { it.isNotBlank() } ?: snapshotTitle
            if (shownTitle != null) parts.add(shownTitle)
            else if (snapshotMessages.isNotEmpty()) parts.add("未识别对象")
            if (snapshotMessages.isNotEmpty()) parts.add("已识 ${snapshotMessages.size} 条")
            val rCount = replies?.size ?: 0
            if (!repliesWaiting && rCount > 0 && !expanded) parts.add("$rCount 条回复 · 点开查看")
            if (parts.isNotEmpty()) {
                sub.text = parts.joinToString(" · ")
                sub.visibility = View.VISIBLE
            } else {
                sub.visibility = View.GONE
            }
        }

        val waiting = judgeWaiting || repliesWaiting
        statusText?.visibility = if (waiting || (a != null && errorMsg != null)) View.VISIBLE else View.GONE
        if (!waiting && a != null && errorMsg != null) statusText?.text = "更新失败"

        refreshBtn?.alpha = if (ocrScanning) 0.4f else 1f
        val hasContent = a != null || !replies.isNullOrEmpty() || snapshotMessages.isNotEmpty()
        chevron?.visibility = if (hasContent) View.VISIBLE else View.GONE
        chevron?.text = if (expanded) "▴" else "▾"
    }

    private fun renderBody() {
        val b = body ?: return
        b.removeAllViews()
        waitLabels.clear()
        b.addView(divider())

        // 1) Compact meta strip + collapsible OCR transcript preview
        val metaRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(6))
        }
        val otherCnt = snapshotMessages.count { it.side != "me" }
        val meCnt = snapshotMessages.count { it.side == "me" }
        val metaParts = ArrayList<String>()
        val shownName = activeContact?.name?.takeIf { it.isNotBlank() } ?: snapshotTitle
        if (shownName != null) metaParts.add("对象：$shownName")
        else if (snapshotMessages.isNotEmpty()) metaParts.add("对象：未识别")
        if (snapshotMessages.isNotEmpty()) metaParts.add("本屏 ${snapshotMessages.size} 条(对方$otherCnt/我$meCnt)")
        if (ctxHistory > 0) metaParts.add("衔上文 $ctxHistory 条")
        if (ctxNotes > 0) metaParts.add("笔记 $ctxNotes")
        val metaLabel = TextView(ctx).apply {
            text = if (metaParts.isNotEmpty()) metaParts.joinToString(" · ") else (noteText ?: "离线 OCR 读屏")
            textSize = 11.5f
            setTextColor(COLOR_MUTED)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        metaRow.addView(metaLabel)
        b.addView(metaRow)

        // Quick persona badge bar: shows active tone or 1-tap setup for current WeChat nickname
        if (!shownName.isNullOrBlank()) {
            val hasPersona = activeContact != null &&
                (activeContact!!.personality.isNotBlank() || activeContact!!.replyStyle.isNotBlank() ||
                    activeContact!!.relationship.isNotBlank())
            val personaRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(7))
            }
            val badge = TextView(ctx).apply {
                text = if (hasPersona) {
                    val hint = activeContact?.replyStyle?.takeIf { it.isNotBlank() }
                        ?: activeContact?.personality?.takeIf { it.isNotBlank() }
                        ?: activeContact?.relationship.orEmpty()
                    "🎭 已套用「${activeContact?.name}」人设：${hint.replace("\n", " ").take(18)}"
                } else {
                    "＋ 给「$shownName」设置性格与专属回复语气"
                }
                textSize = 11.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(if (hasPersona) COLOR_INDIGO else COLOR_SUB)
                background = roundedBox(10, if (hasPersona) COLOR_INDIGO_SOFT else COLOR_SURFACE_SUB, strokeColor = if (hasPersona) COLOR_INDIGO_BORDER else COLOR_BORDER)
                setPadding(dp(10), dp(5), dp(10), dp(5))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
                setOnClickListener { openPersonaEditor() }
            }
            personaRow.addView(badge)
            b.addView(personaRow)
        }

        // Live recognized-chat box: always visible so user immediately sees what Jev read
        // from the other person, with a prominent 1-tap "✏️ 纠错" button to fix & re-analyze.
        if (snapshotMessages.isNotEmpty()) {
            val ocrBox = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBox(12, COLOR_SURFACE_SUB, strokeColor = COLOR_BORDER)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            val ocrHead = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(4))
            }
            val latestOther = snapshotMessages.lastOrNull { it.side != "me" }
            ocrHead.addView(TextView(ctx).apply {
                text = if (latestOther != null) "Jev 识别到的对话" else "Jev 识别到的内容（未检出对方气泡）"
                textSize = 11.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(COLOR_SUB)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (snapshotMessages.size > 3) {
                ocrHead.addView(TextView(ctx).apply {
                    text = if (showOcrPreview) "收起 ▴" else "全部 ${snapshotMessages.size} 条 ▾"
                    textSize = 11f
                    setTextColor(COLOR_MUTED)
                    setPadding(dp(6), dp(2), dp(8), dp(2))
                    setOnClickListener {
                        showOcrPreview = !showOcrPreview
                        renderBody()
                        updateLayout()
                    }
                })
            }
            ocrHead.addView(TextView(ctx).apply {
                text = "✏️ 纠错"
                textSize = 11.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(COLOR_INDIGO)
                background = roundedBox(9, COLOR_INDIGO_SOFT, strokeColor = COLOR_INDIGO_BORDER)
                setPadding(dp(9), dp(3), dp(9), dp(3))
                setOnClickListener {
                    if (expanded) setExpanded(false)
                    onEditCorrection?.invoke()
                }
            })
            ocrBox.addView(ocrHead)

            val shownLines = if (showOcrPreview) snapshotMessages.takeLast(12) else snapshotMessages.takeLast(3)
            shownLines.forEach { m ->
                val tag = if (m.side == "me") "我" else "对方"
                val col = if (m.side == "me") COLOR_INDIGO else COLOR_INK
                ocrBox.addView(TextView(ctx).apply {
                    text = "[$tag] ${m.text}"
                    textSize = 12.5f
                    setTextColor(col)
                    maxLines = if (showOcrPreview) 4 else 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(2), 0, dp(2))
                })
            }
            b.addView(ocrBox)
        }

        // 2) Judgment insight block
        val a = judgment
        if (a != null) {
            val insightBox = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBox(14, COLOR_SURFACE_SUB)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            a.trueIntent?.let { intent ->
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(TextView(ctx).apply {
                    text = "真实意图：${INTENT[intent.choice] ?: intent.choice}"
                    textSize = 14f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(COLOR_INK)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(chip("把握 ${(intent.confidence * 100).roundToInt()}%", COLOR_INDIGO_SOFT, COLOR_INDIGO))
                insightBox.addView(row)
            }

            val chips = ArrayList<Pair<String, Boolean>>()
            a.sheNeeds?.let { chips.add("需要：${NEEDS[it.choice] ?: it.choice}" to false) }
            a.bestAction?.let { chips.add("建议：${ACTION[it.choice] ?: it.choice}" to true) }
            a.shouldReplyNow?.let {
                chips.add((if (it >= 0.5) "可给实质" else "先别给实质") to false)
            }
            a.tensionResolved?.let { if (it >= 0.7) chips.add("✓ 紧张已缓解" to true) }

            if (chips.isNotEmpty()) {
                val chipRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(7), 0, 0)
                }
                chips.take(3).forEachIndexed { idx, (label, accent) ->
                    chipRow.addView(
                        chip(
                            label,
                            if (accent) COLOR_INDIGO_SOFT else Color.WHITE,
                            if (accent) COLOR_INDIGO else COLOR_SUB
                        ).apply {
                            if (idx > 0) (layoutParams as LinearLayout.LayoutParams).leftMargin = dp(6)
                        }
                    )
                }
                insightBox.addView(chipRow)
            }
            b.addView(insightBox)
        } else if (judgeWaiting) {
            b.addView(waitHint("Jev 判读中"))
        }

        errorMsg?.let {
            if (a != null) b.addView(line("本轮更新失败：$it", COLOR_RED, 12f))
        }

        // 3) Candidate replies
        val list = replies.orEmpty()
        val ranked = list.size > 1
        b.addView(TextView(ctx).apply {
            text = if (ranked) "候选回复（按 Jev 契合度排序 · 点一下即填入/复制）" else "候选回复"
            textSize = 11.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(COLOR_MUTED)
            setPadding(dp(2), dp(4), 0, dp(2))
        })

        when {
            list.isNotEmpty() -> list.forEachIndexed { i, r ->
                b.addView(replyCard(i + 1, r.text, (r.prob * 100).roundToInt(), ranked))
            }
            repliesWaiting -> b.addView(waitHint("正在起草候选回复"))
            else -> {
                val msg = when {
                    replyError == "生成超时" -> "生成超时，可点下方「重试」"
                    replyError != null -> "回复接口出错：$replyError"
                    else -> "（未生成候选回复）"
                }
                b.addView(line(msg, COLOR_RED, 12.5f))
            }
        }

        // 4) Action footer
        val footer = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        val left = TextView(ctx).apply {
            textSize = 11.5f
            setTextColor(COLOR_MUTED)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        if (repliesWaiting && list.isNotEmpty()) {
            left.text = "换一组中…"
            waitLabels.add(left to "换一组中")
        } else {
            left.text = if (list.isNotEmpty()) "永不自动发送" else ""
        }
        footer.addView(left)
        if (!repliesWaiting && !judgeWaiting && !ocrScanning) {
            footer.addView(pill("↻ 重截", primary = false) { onOcrCapture?.invoke() })
            footer.addView(pill(if (list.isEmpty()) "重试" else "换一组", primary = false) { onRegenerate?.invoke() })
        }
        b.addView(footer)
    }

    private fun waitHint(label: String): TextView =
        line("$label…", COLOR_INDIGO, 12.5f).also {
            it.setPadding(dp(2), dp(6), 0, dp(6))
            waitLabels.add(it to label)
        }

    private fun replyCard(rank: Int, text: String, pct: Int, ranked: Boolean): View {
        val top = rank == 1 && ranked
        val c = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = if (top) {
                roundedBox(14, COLOR_INDIGO_TINT, strokeColor = COLOR_INDIGO_BORDER, strokeWidthDp = 1)
            } else {
                roundedBox(14, COLOR_SURFACE_SUB, strokeColor = COLOR_BORDER, strokeWidthDp = 1)
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(7) }
        }

        if (ranked) {
            val tagRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            tagRow.addView(
                chip(
                    if (top) "★ 最佳推荐 · ${pct}%" else "备选 #$rank · ${pct}%",
                    if (top) COLOR_INDIGO else Color.WHITE,
                    if (top) Color.WHITE else COLOR_SUB
                )
            )
            c.addView(tagRow)
        }

        val bodyTv = TextView(ctx).apply {
            this.text = text
            setTextColor(COLOR_INK)
            textSize = 14.5f
            setPadding(0, dp(6), 0, dp(9))
            setLineSpacing(dp(3).toFloat(), 1f)
            // Tapping the reply body directly triggers fill/copy for effortless one-thumb UX
            setOnClickListener {
                lastFill?.invoke(text)
                if (expanded) setExpanded(false)
            }
        }
        c.addView(bodyTv)

        val btns = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        btns.addView(pill("复制", primary = false) { copy(text) })
        btns.addView(pill("填入", primary = true) {
            lastFill?.invoke(text)
            if (expanded) setExpanded(false)
        })
        c.addView(btns)
        return c
    }

    private fun chip(label: String, bg: Int, fg: Int) = TextView(ctx).apply {
        text = label
        textSize = 11f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(fg)
        background = roundedBox(8, bg)
        setPadding(dp(8), dp(3), dp(8), dp(3))
        maxLines = 1
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun pill(label: String, primary: Boolean, onClick: () -> Unit) = TextView(ctx).apply {
        text = label
        textSize = 12.5f
        gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(if (primary) Color.WHITE else COLOR_INDIGO)
        background = if (primary) {
            gradientPill(18, COLOR_INDIGO_DARK, COLOR_INDIGO)
        } else {
            roundedBox(18, Color.WHITE, strokeColor = COLOR_INDIGO_BORDER, strokeWidthDp = 1)
        }
        setPadding(dp(15), dp(6), dp(15), dp(6))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(8) }
        setOnClickListener { onClick() }
    }

    // --------------------------------------------------------------- helpers

    private fun line(text: String, color: Int, size: Float, bold: Boolean = false) =
        TextView(ctx).apply {
            this.text = text
            setTextColor(color)
            textSize = size
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(2), 0, dp(2))
        }

    private fun divider() = View(ctx).apply {
        setBackgroundColor(COLOR_BORDER)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = dp(2); bottomMargin = dp(6)
        }
    }

    private fun copy(text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("jev_reply", text))
        toast("已复制，长按输入框粘贴")
    }

    private fun dangerColor(lvl: Int): Int = when {
        lvl >= 6 -> COLOR_RED
        lvl >= 3 -> COLOR_AMBER
        else -> COLOR_GREEN
    }

    private fun dangerWord(lvl: Int): String = when {
        lvl >= 8 -> "高危"
        lvl >= 6 -> "偏危"
        lvl >= 3 -> "留神"
        else -> "安全"
    }

    private class MaxHeightScroll(ctx: Context) : ScrollView(ctx) {
        var maxH = Int.MAX_VALUE
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST))
        }
    }

    companion object {
        private const val UI_LIMIT_S = 40

        private val COLOR_INK = Color.parseColor("#0F172A")
        private val COLOR_SUB = Color.parseColor("#475569")
        private val COLOR_MUTED = Color.parseColor("#94A3B8")
        private val COLOR_BORDER = Color.parseColor("#E2E8F0")
        private val COLOR_SURFACE_SUB = Color.parseColor("#F8FAFC")
        private val COLOR_INDIGO = Color.parseColor("#4F46E5")
        private val COLOR_INDIGO_DARK = Color.parseColor("#4338CA")
        private val COLOR_INDIGO_SOFT = Color.parseColor("#EEF2FF")
        private val COLOR_INDIGO_TINT = Color.parseColor("#F5F7FF")
        private val COLOR_INDIGO_BORDER = Color.parseColor("#C7D2FE")
        private val COLOR_GREEN = Color.parseColor("#16A34A")
        private val COLOR_AMBER = Color.parseColor("#D97706")
        private val COLOR_RED = Color.parseColor("#DC2626")

        private val INTENT = mapOf(
            "confirm_you_care" to "确认你在不在乎",
            "vent_anger" to "在发泄情绪",
            "request_action" to "要你办事",
            "seek_explanation" to "要个解释",
            "casual_chat" to "随便聊聊",
            "close_topic" to "事情过去了"
        )
        private val NEEDS = mapOf(
            "apology" to "道歉",
            "action" to "具体行动",
            "explanation" to "解释",
            "care" to "你的在乎",
            "nothing" to "无需动作"
        )
        private val ACTION = mapOf(
            "check_history" to "翻聊天记录",
            "apologize" to "先道歉",
            "give_commitment" to "给承诺",
            "explain" to "解释清楚",
            "acknowledge" to "接住情绪",
            "say_less" to "少说两句",
            "make_plan" to "定个安排"
        )
    }
}
