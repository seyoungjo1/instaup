package kr.penmemo

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MainActivity : Activity(), NoteView.Listener {

    private lateinit var settings: Settings
    private lateinit var store: Store
    private lateinit var note: NoteView
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var followToday = true
    private var dirty = false

    private lateinit var root: FrameLayout
    private lateinit var bar: LinearLayout
    private lateinit var row1: LinearLayout
    private lateinit var row2: FrameLayout
    private lateinit var centerSlot: FrameLayout
    private lateinit var toolPill: LinearLayout
    private lateinit var dateMain: TextView
    private lateinit var dateBadge: TextView
    private lateinit var btnToday: TextView
    private lateinit var btnUndo: View
    private lateinit var btnRedo: View
    private val penDots = ArrayList<PenDot>()
    private lateinit var hlBtn: FrameLayout
    private lateinit var hlBar: View
    private lateinit var eraserBtn: FrameLayout
    private lateinit var pageCtl: LinearLayout
    private lateinit var pageInd: TextView
    private lateinit var toastView: TextView
    private var popup: PopupWindow? = null

    private lateinit var drawer: FrameLayout
    private lateinit var drawerPanel: LinearLayout
    private lateinit var monthGrid: MonthGrid
    private lateinit var monthTitle: TextView
    private lateinit var drawerList: LinearLayout
    private var drawerOpen = false
    private var insetTop = 0
    private var insetBottom = 0

    /* =========================================================
       시작
       ========================================================= */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this).apply { load() }
        store = Store(filesDir)
        note = NoteView(this, settings)
        note.listener = this
        buildUi()
        setContentView(root)
        openDay(Dates.today())
        main.postDelayed(tick, 60_000)
    }

    private val tick = object : Runnable {
        override fun run() {
            checkNewDay()
            main.postDelayed(this, 60_000)
        }
    }

    override fun onResume() {
        super.onResume()
        checkNewDay()
    }

    override fun onPause() {
        saveNow()
        runCatching { io.submit(Runnable {}).get(3, TimeUnit.SECONDS) }
        super.onPause()
    }

    override fun onDestroy() {
        main.removeCallbacks(tick)
        io.shutdown()
        super.onDestroy()
    }

    private fun checkNewDay() {
        val t = Dates.today()
        if (followToday && note.day.date != t) openDay(t) else updateHeader()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        popup?.dismiss()
        placeToolPill()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (drawerOpen) closeDrawer() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.isCtrlPressed) {
            when (keyCode) {
                KeyEvent.KEYCODE_Z -> { if (event.isShiftPressed) note.redo() else note.undo(); return true }
                KeyEvent.KEYCODE_Y -> { note.redo(); return true }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    /* =========================================================
       화면 구성
       ========================================================= */
    private fun buildUi() {
        root = FrameLayout(this).apply { setBackgroundColor(DESK) }

        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(column, FrameLayout.LayoutParams(-1, -1))

        // ---- 위 막대 ----
        bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.LayerDrawable(arrayOf(
                android.graphics.drawable.ColorDrawable(C.LINE),
                android.graphics.drawable.ColorDrawable(C.WHITE)
            )).apply { setLayerInset(1, 0, 0, 0, dpi(1f)) }
            elevation = dp(1f)
        }
        column.addView(bar, LinearLayout.LayoutParams(-1, -2))

        row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(8f), dpi(6f), dpi(8f), dpi(6f))
        }
        bar.addView(row1, LinearLayout.LayoutParams(-1, -2))

        // 왼쪽: 달력 · ‹ 날짜 › · 오늘
        row1.addView(iconButton(this, R.drawable.ic_cal, "날짜 목록").apply { setOnClickListener { openDrawer() } })
        row1.addView(iconButton(this, R.drawable.ic_left, "전날", 40f).apply { setOnClickListener { openDay(Dates.add(note.day.date, -1)) } })
        val dateBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(6f), 0, dpi(6f), 0)
            background = ripple(this@MainActivity, null, dp(10f))
            setOnClickListener { openDrawer() }
        }
        dateMain = label(this, "", 17f, C.TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        dateBadge = label(this, "오늘", 11.5f, C.ACCENT, true).apply {
            background = rounded(C.ACCENT_SOFT, dp(8f))
            setPadding(dpi(7f), dpi(3f), dpi(7f), dpi(3f))
        }
        dateBox.addView(dateMain)
        dateBox.addView(dateBadge, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dpi(7f) })
        row1.addView(dateBox, LinearLayout.LayoutParams(-2, dpi(40f)))
        row1.addView(iconButton(this, R.drawable.ic_right, "다음날", 40f).apply { setOnClickListener { openDay(Dates.add(note.day.date, 1)) } })
        btnToday = label(this, "오늘로", 13.5f, C.ACCENT, true).apply {
            gravity = Gravity.CENTER
            setPadding(dpi(12f), 0, dpi(12f), 0)
            background = ripple(this@MainActivity, rounded(C.ACCENT_SOFT, dp(10f)), dp(10f))
            setOnClickListener { openDay(Dates.today()) }
        }
        row1.addView(btnToday, LinearLayout.LayoutParams(-2, dpi(34f)).apply { leftMargin = dpi(4f) })

        row1.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        centerSlot = FrameLayout(this)
        row1.addView(centerSlot, LinearLayout.LayoutParams(-2, -2))
        row1.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        // 오른쪽: 실행 취소 · 다시 실행 · 종이 · 더보기
        btnUndo = iconButton(this, R.drawable.ic_undo, "실행 취소").apply { setOnClickListener { note.undo() } }
        btnRedo = iconButton(this, R.drawable.ic_redo, "다시 실행").apply { setOnClickListener { note.redo() } }
        row1.addView(btnUndo); row1.addView(btnRedo)
        row1.addView(iconButton(this, R.drawable.ic_paper, "종이").apply { setOnClickListener { showPaperPop(this) } })
        row1.addView(iconButton(this, R.drawable.ic_more, "더보기").apply { setOnClickListener { showMorePop(this) } })

        row2 = FrameLayout(this).apply { setPadding(0, 0, 0, dpi(8f)) }
        bar.addView(row2, LinearLayout.LayoutParams(-1, -2))

        // ---- 도구 알약: 펜 4개 | 형광펜 · 지우개 ----
        toolPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(C.PILL, dp(14f))
            setPadding(dpi(4f), dpi(3f), dpi(4f), dpi(3f))
        }
        for (i in 0 until 4) {
            val d = PenDot(this).apply {
                contentDescription = "펜 ${i + 1}"
                background = ripple(this@MainActivity, null, dp(10f))
                setOnClickListener { onPenTap(i, this) }
            }
            penDots.add(d)
            toolPill.addView(d, LinearLayout.LayoutParams(dpi(44f), dpi(42f)))
        }
        toolPill.addView(View(this).apply { setBackgroundColor(0xFFD5D9DF.toInt()) },
            LinearLayout.LayoutParams(dpi(1f), dpi(22f)).apply { leftMargin = dpi(4f); rightMargin = dpi(4f) })
        hlBtn = toolButton(R.drawable.ic_hl, "형광펜") { onHlTap(it) }
        hlBar = View(this)
        hlBtn.addView(hlBar, FrameLayout.LayoutParams(dpi(16f), dpi(3.5f), Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM).apply { bottomMargin = dpi(6f) })
        toolPill.addView(hlBtn, LinearLayout.LayoutParams(dpi(44f), dpi(42f)))
        eraserBtn = toolButton(R.drawable.ic_eraser, "지우개") { onEraserTap(it) }
        toolPill.addView(eraserBtn, LinearLayout.LayoutParams(dpi(44f), dpi(42f)))

        // ---- 필기 화면 ----
        val stage = FrameLayout(this)
        column.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
        stage.addView(note, FrameLayout.LayoutParams(-1, -1))

        pageCtl = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(C.WHITE, dp(14f), dpi(1f), C.LINE)
            elevation = dp(3f)
            setPadding(dpi(12f), 0, dpi(2f), 0)
        }
        pageInd = label(this, "1 / 1", 13f, C.SUB, true)
        pageCtl.addView(pageInd)
        pageCtl.addView(iconButton(this, R.drawable.ic_plus, "쪽 추가", 40f).apply { setOnClickListener { addPage() } })
        stage.addView(pageCtl, FrameLayout.LayoutParams(-2, dpi(44f), Gravity.END or Gravity.BOTTOM).apply {
            rightMargin = dpi(16f); bottomMargin = dpi(16f)
        })

        toastView = label(this, "", 14f, C.WHITE).apply {
            background = rounded(0xE61F2328.toInt(), dp(12f))
            setPadding(dpi(16f), dpi(10f), dpi(16f), dpi(10f))
            visibility = View.GONE
            elevation = dp(6f)
        }
        stage.addView(toastView, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM).apply { bottomMargin = dpi(24f) })

        buildDrawer()

        root.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int; val bottom: Int; val left: Int; val right: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                top = b.top; bottom = b.bottom; left = b.left; right = b.right
            } else {
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
                @Suppress("DEPRECATION")
                left = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                right = insets.systemWindowInsetRight
            }
            insetTop = top; insetBottom = bottom
            bar.setPadding(left, top, right, 0)
            (pageCtl.layoutParams as FrameLayout.LayoutParams).bottomMargin = dpi(16f) + bottom
            pageCtl.requestLayout()
            (toastView.layoutParams as FrameLayout.LayoutParams).bottomMargin = dpi(24f) + bottom
            drawerPanel.setPadding(left, top, 0, bottom)
            insets
        }

        placeToolPill()
        refreshTools()
    }

    private fun toolButton(icon: Int, desc: String, onClick: (View) -> Unit): FrameLayout =
        FrameLayout(this).apply {
            contentDescription = desc
            background = ripple(this@MainActivity, null, dp(10f))
            val iv = ImageView(this@MainActivity).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(C.ICON)
            }
            addView(iv, FrameLayout.LayoutParams(dpi(22f), dpi(22f), Gravity.CENTER))
            setOnClickListener { onClick(this) }
        }

    /** 좁은 화면(세로)에서는 도구를 두 번째 줄에, 넓으면 첫 줄 가운데에 */
    private fun placeToolPill() {
        (toolPill.parent as? ViewGroup)?.removeView(toolPill)
        if (resources.configuration.screenWidthDp < 900) {
            row2.addView(toolPill, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            row2.visibility = View.VISIBLE
        } else {
            centerSlot.addView(toolPill, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            row2.visibility = View.GONE
        }
    }

    private fun refreshTools() {
        for (i in 0 until 4) {
            penDots[i].color = parseHex(settings.pens[i].c)
            penDots[i].widthMm = settings.pens[i].w
            penDots[i].active = settings.tool == Tool.PEN && settings.activePen == i
        }
        hlBar.background = rounded(parseHex(settings.hlColor), dp(2f))
        hlBtn.background = ripple(this, if (settings.tool == Tool.HL) rounded(C.WHITE, dp(10f)) else null, dp(10f))
        eraserBtn.background = ripple(this, if (settings.tool == Tool.ERASER) rounded(C.WHITE, dp(10f)) else null, dp(10f))
        (hlBtn.getChildAt(0) as ImageView).imageTintList = ColorStateList.valueOf(if (settings.tool == Tool.HL) C.ACCENT else C.ICON)
        (eraserBtn.getChildAt(0) as ImageView).imageTintList = ColorStateList.valueOf(if (settings.tool == Tool.ERASER) C.ACCENT else C.ICON)
    }

    private fun updateHeader() {
        val ds = note.day.date
        val d = Dates.parse(ds)
        val isToday = ds == Dates.today()
        dateMain.text = if (d.year == LocalDate.now().year) Dates.short(ds) else Dates.long(ds)
        dateBadge.visibility = if (isToday) View.VISIBLE else View.GONE
        btnToday.visibility = if (isToday) View.GONE else View.VISIBLE
    }

    /* =========================================================
       날짜 열기 · 저장
       ========================================================= */
    private fun openDay(ds: String) {
        saveNow()
        popup?.dismiss()
        // 저장과 같은 대기열에서 읽어야 방금 넣은 저장이 끝난 뒤의 파일을 읽는다
        val d = runCatching { io.submit(Callable { store.load(ds, settings.paper) }).get(5, TimeUnit.SECONDS) }.getOrNull()
            ?: Day.blank(ds, settings.paper)
        note.setDay(d)
        followToday = ds == Dates.today()
        updateHeader()
        if (drawerOpen) refreshDrawer()
    }

    private val saveRunnable = Runnable { saveNow() }

    private fun markDirty() {
        dirty = true
        main.removeCallbacks(saveRunnable)
        main.postDelayed(saveRunnable, 900)
    }

    private fun saveNow() {
        main.removeCallbacks(saveRunnable)
        if (!dirty) return
        dirty = false
        val date = note.day.date
        val pages = note.day.pages
        io.execute {
            try {
                if (pages.any { it.hasContent() }) {
                    val upd = System.currentTimeMillis()
                    store.save(date, Day(date, pages, upd).toJson().toString(), pages.size, upd)
                    writeThumb(date, pages[0])
                } else if (store.has(date)) {
                    store.delete(date)
                }
                main.post { if (drawerOpen) refreshDrawer() }
            } catch (e: Exception) {
                main.post { dirty = true; toast("저장하지 못했어요: ${e.message}") }
            }
        }
    }

    private val thumbRenderer by lazy { PageRenderer() }

    private fun writeThumb(date: String, pg: Page) {
        val w = 160
        val h = (w * PAGE_H / PAGE_W).toInt()
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val f = w / PAGE_W
        c.scale(f, f)
        thumbRenderer.drawPage(c, pg, 0, date, 1f / f)
        store.thumbFile(date).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        b.recycle()
    }

    /* ---------- NoteView.Listener ---------- */
    override fun onContentChanged() = markDirty()

    override fun onHistoryChanged() {
        btnUndo.alpha = if (note.canUndo) 1f else 0.35f
        btnRedo.alpha = if (note.canRedo) 1f else 0.35f
    }

    override fun onPageChanged(cur: Int, total: Int) {
        pageInd.text = "${cur + 1} / $total"
    }

    /* =========================================================
       도구
       ========================================================= */
    private fun onPenTap(i: Int, v: View) {
        if (settings.tool == Tool.PEN && settings.activePen == i) { showPenPop(i, v); return }
        settings.tool = Tool.PEN; settings.activePen = i
        settings.save(); refreshTools()
    }

    private fun onHlTap(v: View) {
        if (settings.tool == Tool.HL) { showHlPop(v); return }
        settings.tool = Tool.HL; settings.save(); refreshTools()
    }

    private fun onEraserTap(v: View) {
        if (settings.tool == Tool.ERASER) { showEraserPop(v); return }
        settings.tool = Tool.ERASER; settings.save(); refreshTools()
    }

    /* ---------- 팝오버 ---------- */
    private fun popPanel(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dpi(16f), dpi(14f), dpi(16f), dpi(14f))
        background = rounded(C.WHITE, dp(16f), dpi(1f), C.LINE)
    }

    private fun showPop(anchor: View, content: View) {
        popup?.dismiss()
        val pw = PopupWindow(content, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            elevation = dp(10f)
            isOutsideTouchable = true
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }
        content.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val loc = IntArray(2)
        anchor.getLocationInWindow(loc)
        val w = content.measuredWidth
        var x = loc[0] + anchor.width / 2 - w / 2
        x = x.coerceAtMost(root.width - w - dpi(8f)).coerceAtLeast(dpi(8f))
        val y = loc[1] + anchor.height + dpi(6f)
        pw.showAtLocation(root, Gravity.TOP or Gravity.START, x, y)
        popup = pw
    }

    private fun section(parent: LinearLayout, title: String) {
        parent.addView(label(this, title, 12.5f, C.SUB, true), LinearLayout.LayoutParams(-2, -2).apply {
            topMargin = if (parent.childCount == 0) 0 else dpi(14f); bottomMargin = dpi(8f)
        })
    }

    private fun row(parent: LinearLayout): LinearLayout {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        // 세로 LinearLayout 은 폭이 MATCH_PARENT 인 자식을 '내용에 맞춘 폭' 계산에서 빼므로 WRAP 으로 넣음
        parent.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return r
    }

    private fun swatchRow(parent: LinearLayout, colors: List<String>, current: String, perRow: Int, onPick: (String) -> Unit) {
        var r: LinearLayout? = null
        colors.forEachIndexed { i, c ->
            if (i % perRow == 0) r = row(parent)
            val s = Swatch(this, parseHex(c), c.equals(current, true)).apply {
                contentDescription = c
                setOnClickListener { onPick(c) }
            }
            r!!.addView(s, LinearLayout.LayoutParams(dpi(44f), dpi(44f)))
        }
    }

    private fun showPenPop(slot: Int, anchor: View) {
        val p = popPanel()
        val pen = settings.pens[slot]
        section(p, "펜 ${slot + 1} 색")
        swatchRow(p, Pal.PEN, pen.c, 6) { c -> pen.c = c; settings.save(); refreshTools(); showPenPop(slot, anchor) }
        section(p, "굵기")
        val r = row(p)
        for (w in Pal.PEN_WIDTHS) {
            r.addView(WidthDot(this, w, parseHex(pen.c), w == pen.w).apply {
                contentDescription = "${w}mm"
                setOnClickListener { pen.w = w; settings.save(); refreshTools(); showPenPop(slot, anchor) }
            }, LinearLayout.LayoutParams(dpi(44f), dpi(40f)))
        }
        showPop(anchor, p)
    }

    private fun showHlPop(anchor: View) {
        val p = popPanel()
        section(p, "형광펜 색")
        swatchRow(p, Pal.HL, settings.hlColor, 6) { c -> settings.hlColor = c; settings.save(); refreshTools(); showHlPop(anchor) }
        section(p, "굵기")
        val r = row(p)
        for ((w, name) in Pal.HL_WIDTHS) r.addView(chip(this, name, w == settings.hlWidth) {
            settings.hlWidth = w; settings.save(); showHlPop(anchor)
        })
        showPop(anchor, p)
    }

    private fun showEraserPop(anchor: View) {
        val p = popPanel()
        section(p, "지우개")
        val r = row(p)
        r.addView(chip(this, "획 지우개", !settings.eraserPartial) { settings.eraserPartial = false; settings.save(); showEraserPop(anchor) })
        r.addView(chip(this, "부분 지우개", settings.eraserPartial) { settings.eraserPartial = true; settings.save(); showEraserPop(anchor) })
        section(p, "크기")
        val r2 = row(p)
        for ((k, name) in listOf("s" to "작게", "m" to "보통", "l" to "크게")) r2.addView(chip(this, name, settings.eraserSize == k) {
            settings.eraserSize = k; settings.save(); showEraserPop(anchor)
        })
        p.addView(label(this, "펜 옆 버튼을 누른 채 쓰면 언제든 지우개가 돼요.", 12.5f, C.SUB).apply {
            setPadding(0, dpi(12f), 0, 0)
        })
        showPop(anchor, p)
    }

    /** 종이: 지금 보는 쪽에 바로 적용(실행 취소 가능). '새 쪽에도'가 켜져 있으면 기본값도 바꿈. */
    private fun showPaperPop(anchor: View) {
        val pi = note.currentPage()
        val cur = note.day.pages.getOrNull(pi)?.paper ?: settings.paper
        val p = popPanel()
        fun apply(np: Paper) {
            note.editPages(note.day.pages.toMutableList().also { it[pi] = it[pi].withPaper(np) })
            if (settings.paperForNew) { settings.paper = np.copy(bg = null); settings.save() }
            showPaperPop(anchor)
        }
        section(p, "종이")
        val t1 = row(p)
        val t2 = row(p).apply { setPadding(0, dpi(6f), 0, 0) }
        Pal.PAPER_TYPES.forEachIndexed { i, (k, name) ->
            (if (i < 3) t1 else t2).addView(chip(this, name, cur.type == k) { apply(cur.copy(type = k)) })
        }
        section(p, "줄 간격")
        val s = row(p)
        for (sp in Pal.SPACINGS) s.addView(chip(this, "${sp.toInt()}mm", cur.spacing == sp) { apply(cur.copy(spacing = sp)) })
        section(p, "줄 색 · 진하기")
        val lc = row(p)
        for ((c, _) in Pal.LINE_COLORS) lc.addView(Swatch(this, parseHex(c), c == cur.line).apply {
            setOnClickListener { apply(cur.copy(line = c)) }
        }, LinearLayout.LayoutParams(dpi(44f), dpi(44f)))
        lc.addView(View(this), LinearLayout.LayoutParams(dpi(8f), 1))
        for ((a, name) in Pal.LINE_ALPHAS) lc.addView(chip(this, name, kotlin.math.abs(cur.alpha - a) < 0.05f) { apply(cur.copy(alpha = a)) })
        section(p, "종이 색")
        val pc = row(p)
        for ((c, _) in Pal.PAPER_COLORS) pc.addView(Swatch(this, parseHex(c), c == cur.color).apply {
            setOnClickListener { apply(cur.copy(color = c)) }
        }, LinearLayout.LayoutParams(dpi(44f), dpi(44f)))
        pc.addView(View(this), LinearLayout.LayoutParams(dpi(8f), 1))
        pc.addView(chip(this, "여백선", cur.margin) { apply(cur.copy(margin = !cur.margin)) })

        section(p, "적용")
        val ap = row(p)
        ap.addView(chip(this, "이 날의 모든 쪽에", false) {
            note.editPages(note.day.pages.map { it.withPaper(cur.copy(bg = it.paper.bg)) })
            toast("모든 쪽에 적용했어요")
        })
        ap.addView(chip(this, "새 쪽에도 사용", settings.paperForNew) {
            settings.paperForNew = !settings.paperForNew
            if (settings.paperForNew) settings.paper = cur.copy(bg = null)
            settings.save(); showPaperPop(anchor)
        })
        showPop(anchor, ScrollView(this).apply { addView(p) })
    }

    private fun menuItem(parent: LinearLayout, icon: Int, text: String, color: Int = C.TEXT, right: String? = null, onClick: () -> Unit) {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(10f), 0, dpi(10f), 0)
            background = ripple(this@MainActivity, null, dp(10f))
            setOnClickListener { onClick() }
        }
        r.addView(ImageView(this).apply {
            setImageResource(icon); imageTintList = ColorStateList.valueOf(if (color == C.TEXT) C.ICON else color)
        }, LinearLayout.LayoutParams(dpi(20f), dpi(20f)))
        r.addView(label(this, text, 15f, color), LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dpi(12f) })
        if (right != null) r.addView(label(this, right, 13.5f, if (right == "켜짐") C.ACCENT else C.SUB, true))
        parent.addView(r, LinearLayout.LayoutParams(dpi(300f), dpi(46f)))
    }

    private fun divider(parent: LinearLayout) {
        parent.addView(View(this).apply { setBackgroundColor(C.LINE) },
            LinearLayout.LayoutParams(-1, dpi(1f)).apply { topMargin = dpi(6f); bottomMargin = dpi(6f) })
    }

    private fun showMorePop(anchor: View) {
        val p = popPanel().apply { setPadding(dpi(6f), dpi(8f), dpi(6f), dpi(10f)) }
        menuItem(p, R.drawable.ic_plus, "쪽 추가") { popup?.dismiss(); addPage() }
        menuItem(p, R.drawable.ic_trash, "이 쪽 삭제", C.DANGER) {
            popup?.dismiss()
            val n = note.currentPage() + 1
            confirm("${n}쪽을 삭제할까요?\n실행 취소로 되돌릴 수 있어요.", "삭제") {
                note.deleteCurrentPage(settings.paper); toast("${n}쪽을 삭제했어요")
            }
        }
        menuItem(p, R.drawable.ic_trash, "이 날 메모 모두 삭제", C.DANGER) {
            popup?.dismiss()
            confirm("${Dates.long(note.day.date)} 메모를 모두 삭제할까요?\n되돌릴 수 없어요.", "모두 삭제") {
                val ds = note.day.date
                dirty = false
                io.execute { store.delete(ds); main.post { openDay(ds); toast("삭제했어요") } }
            }
        }
        divider(p)
        menuItem(p, R.drawable.ic_download, "백업 파일 내보내기") { popup?.dismiss(); startExport() }
        menuItem(p, R.drawable.ic_upload, "백업 가져오기") { popup?.dismiss(); startImport() }
        divider(p)
        menuItem(p, R.drawable.ic_hand, "손가락으로 쓰기", right = if (settings.fingerDraw) "켜짐" else "꺼짐") {
            settings.fingerDraw = !settings.fingerDraw; settings.save(); showMorePop(anchor)
        }
        menuItem(p, R.drawable.ic_fit, "멈추면 도형으로 보정", right = if (settings.shapeSnap) "켜짐" else "꺼짐") {
            settings.shapeSnap = !settings.shapeSnap; settings.save(); showMorePop(anchor)
        }
        menuItem(p, R.drawable.ic_bolt, "저지연 모드(프런트 버퍼)", right = if (settings.lowLatency) "켜짐" else "꺼짐") {
            settings.lowLatency = !settings.lowLatency; settings.save()
            note.setupRenderer(settings.lowLatency)
            if (settings.lowLatency && !note.lowLatencyActive) toast("이 기기에서는 저지연 모드를 쓸 수 없어 보통 모드로 그려요")
            showMorePop(anchor)
        }
        divider(p)
        val ver = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: ""
        val diag = buildString {
            append("화면에 바로 그리기(프런트 버퍼): ").append(if (note.lowLatencyActive) "켜짐" else "꺼짐").append('\n')
            append("펜 입력 즉시 받기: ").append(if (note.unbufferedSupported) "켜짐" else "지원 안 함").append('\n')
            append("펜 끝 예측: ").append(if (note.lowLatencyActive) "쓰지 않음(바로 그리기 사용 중)" else "켜짐").append('\n')
            append("마지막 입력: ").append(note.lastInputKind).append("  (펜으로 써도 안 써지면 '손가락으로 쓰기'를 켜세요)").append('\n')
            append("Android ").append(Build.VERSION.RELEASE).append(" · 펜 메모 ").append(ver)
        }
        p.addView(label(this, diag, 12f, C.SUB).apply { setLineSpacing(dp(3f), 1f); setPadding(dpi(10f), dpi(4f), dpi(10f), 0) })
        showPop(anchor, p)
    }

    private fun addPage() {
        val base = if (settings.paperForNew) settings.paper
        else note.day.pages.getOrNull(note.currentPage())?.paper?.copy(bg = null) ?: settings.paper
        note.addPage(base)
        toast("${note.currentPage() + 1}쪽을 추가했어요")
    }

    private fun confirm(msg: String, ok: String, onOk: () -> Unit) {
        AlertDialog.Builder(this, R.style.Theme_PenMemo_Dialog)
            .setMessage(msg)
            .setPositiveButton(ok) { _, _ -> onOk() }
            .setNegativeButton("취소", null)
            .show()
    }

    private val hideToast = Runnable { toastView.animate().alpha(0f).setDuration(180).withEndAction { toastView.visibility = View.GONE } }

    private fun toast(msg: String) {
        toastView.text = msg
        toastView.animate().cancel()
        toastView.alpha = 1f
        toastView.visibility = View.VISIBLE
        main.removeCallbacks(hideToast)
        main.postDelayed(hideToast, 1800)
    }

    /* =========================================================
       백업
       ========================================================= */
    private fun startExport() {
        saveNow()
        if (store.metas().isEmpty() && !note.day.hasContent()) { toast("아직 저장된 메모가 없어요"); return }
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "펜메모_백업_${Dates.today()}.json")
        }
        @Suppress("DEPRECATION") startActivityForResult(i, REQ_EXPORT)
    }

    private fun startImport() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "application/octet-stream"))
        }
        @Suppress("DEPRECATION") startActivityForResult(i, REQ_IMPORT)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            REQ_EXPORT -> io.execute {
                val r = runCatching { contentResolver.openOutputStream(uri, "wt")!!.use { store.exportTo(it) } }
                main.post {
                    r.onSuccess { n -> toast("${n}일치 메모를 내보냈어요") }
                        .onFailure { toast("내보내지 못했어요: ${it.message}") }
                }
            }
            REQ_IMPORT -> io.execute {
                val days = runCatching {
                    contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
                }.getOrNull()?.let { Store.parseBackup(it, settings.paper) }
                main.post {
                    if (days == null) { toast("펜 메모 백업 파일이 아니에요"); return@post }
                    if (days.isEmpty()) { toast("가져올 메모가 없어요"); return@post }
                    confirm("${days.size}일치 메모를 가져올까요?\n같은 날짜의 메모는 백업 내용으로 바뀌어요.", "가져오기") { importDays(days) }
                }
            }
        }
    }

    private fun importDays(days: List<Day>) {
        saveNow()
        io.execute {
            for (d in days) {
                val upd = if (d.updated > 0) d.updated else System.currentTimeMillis()
                if (!d.hasContent()) continue
                store.save(d.date, Day(d.date, d.pages, upd).toJson().toString(), d.pages.size, upd)
                runCatching { writeThumb(d.date, d.pages[0]) }
            }
            main.post { openDay(note.day.date); toast("백업을 가져왔어요") }
        }
    }

    /* =========================================================
       날짜 서랍
       ========================================================= */
    private fun buildDrawer() {
        drawer = FrameLayout(this).apply { visibility = View.GONE }
        val scrim = View(this).apply {
            setBackgroundColor(0x66101418)
            setOnClickListener { closeDrawer() }
        }
        drawer.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        drawerPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C.WHITE)
            elevation = dp(12f)
            isClickable = true
        }
        drawer.addView(drawerPanel, FrameLayout.LayoutParams(dpi(360f), -1, Gravity.START))

        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(16f), dpi(12f), dpi(16f), 0)
        }
        drawerPanel.addView(inner, LinearLayout.LayoutParams(-1, -2))
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        monthTitle = label(this, "", 18f, C.TEXT, true)
        head.addView(monthTitle, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dpi(6f) })
        head.addView(iconButton(this, R.drawable.ic_left, "이전 달", 40f).apply { setOnClickListener { monthGrid.month = monthGrid.month.minusMonths(1); updateMonthTitle() } })
        head.addView(iconButton(this, R.drawable.ic_right, "다음 달", 40f).apply { setOnClickListener { monthGrid.month = monthGrid.month.plusMonths(1); updateMonthTitle() } })
        head.addView(iconButton(this, R.drawable.ic_x, "닫기", 40f).apply { setOnClickListener { closeDrawer() } })
        inner.addView(head)
        monthGrid = MonthGrid(this).apply { onPick = { ds -> openDay(ds); closeDrawer() } }
        inner.addView(monthGrid, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(8f) })
        inner.addView(View(this).apply { setBackgroundColor(C.LINE) }, LinearLayout.LayoutParams(-1, dpi(1f)).apply { topMargin = dpi(8f) })
        inner.addView(label(this, "메모한 날", 13f, C.SUB, true), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dpi(14f); bottomMargin = dpi(4f) })

        drawerList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(10f), 0, dpi(10f), dpi(16f)) }
        drawerPanel.addView(ScrollView(this).apply { addView(drawerList) }, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(drawer, FrameLayout.LayoutParams(-1, -1))
    }

    private fun updateMonthTitle() {
        monthTitle.text = "${monthGrid.month.year}년 ${monthGrid.month.monthValue}월"
    }

    private fun openDrawer() {
        popup?.dismiss()
        saveNow()
        monthGrid.month = YearMonth.from(Dates.parse(note.day.date))
        refreshDrawer()
        drawer.visibility = View.VISIBLE
        drawerOpen = true
        drawerPanel.translationX = -dp(360f)
        drawerPanel.animate().translationX(0f).setDuration(200).start()
        drawer.getChildAt(0).alpha = 0f
        drawer.getChildAt(0).animate().alpha(1f).setDuration(200).start()
    }

    private fun closeDrawer() {
        if (!drawerOpen) return
        drawerOpen = false
        drawerPanel.animate().translationX(-dp(360f)).setDuration(180).withEndAction { drawer.visibility = View.GONE }.start()
        drawer.getChildAt(0).animate().alpha(0f).setDuration(180).start()
    }

    private fun refreshDrawer() {
        val metas = store.metas().toMutableList()
        val cur = note.day.date
        val marked = metas.map { it.date }.toMutableSet()
        if (note.day.hasContent()) marked.add(cur)
        monthGrid.marked = marked
        monthGrid.selected = cur
        updateMonthTitle()

        drawerList.removeAllViews()
        if (metas.isEmpty()) {
            drawerList.addView(label(this, "아직 메모한 날이 없어요.\n펜으로 쓰면 자동으로 저장돼요.", 14f, C.SUB).apply {
                setPadding(dpi(6f), dpi(12f), 0, 0); setLineSpacing(dp(4f), 1f)
            })
            return
        }
        var lastMonth = ""
        for (m in metas.sortedByDescending { it.date }) {
            val ym = m.date.substring(0, 7)
            if (ym != lastMonth) {
                lastMonth = ym
                val d = Dates.parse(m.date)
                drawerList.addView(label(this, "${d.year}년 ${d.monthValue}월", 12.5f, C.SUB, true),
                    LinearLayout.LayoutParams(-2, -2).apply { topMargin = dpi(12f); bottomMargin = dpi(6f); leftMargin = dpi(6f) })
            }
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dpi(6f), dpi(6f), dpi(6f), dpi(6f))
                background = ripple(this@MainActivity, if (m.date == cur) rounded(C.ACCENT_SOFT, dp(12f)) else null, dp(12f))
                setOnClickListener { openDay(m.date); closeDrawer() }
            }
            val thumb = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = rounded(C.WHITE, dp(4f), dpi(1f), C.LINE)
                setPadding(dpi(1f), dpi(1f), dpi(1f), dpi(1f))
                val f = store.thumbFile(m.date)
                if (f.exists()) setImageBitmap(BitmapFactory.decodeFile(f.path))
            }
            r.addView(thumb, LinearLayout.LayoutParams(dpi(52f), dpi(73f)))
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(label(this, Dates.short(m.date), 15f, C.TEXT, true))
            col.addView(label(this, "${m.pages}쪽 · ${fmtTime(m.updated)}", 12.5f, C.SUB).apply { setPadding(0, dpi(6f), 0, 0) })
            r.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dpi(14f) })
            if (m.date == Dates.today()) r.addView(label(this, "오늘", 11.5f, C.ACCENT, true).apply {
                background = rounded(C.WHITE, dp(8f)); setPadding(dpi(7f), dpi(3f), dpi(7f), dpi(3f))
            })
            drawerList.addView(r, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dpi(2f) })
        }
    }

    private fun fmtTime(ts: Long): String {
        if (ts <= 0) return ""
        val t = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault())
        val h = t.hour
        val time = "${if (h < 12) "오전" else "오후"} ${if (h % 12 == 0) 12 else h % 12}:${t.minute.toString().padStart(2, '0')}"
        return if (t.toLocalDate() == LocalDate.now()) "$time 수정" else "${t.monthValue}/${t.dayOfMonth} $time 수정"
    }

    companion object {
        private const val REQ_EXPORT = 11
        private const val REQ_IMPORT = 12
    }
}
