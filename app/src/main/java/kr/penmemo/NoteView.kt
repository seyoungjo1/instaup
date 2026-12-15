package kr.penmemo

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RenderNode
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.VelocityTracker
import android.view.View
import android.widget.FrameLayout
import android.widget.OverScroller
import androidx.graphics.lowlatency.CanvasFrontBufferedRenderer
import androidx.graphics.surface.SurfaceControlCompat
import androidx.input.motionprediction.MotionEventPredictor
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

const val DESK = 0xFFE9EBEF.toInt()

/** 한 번 그릴 장면(바꾸지 않음 → 그리는 스레드로 넘겨도 안전) */
class Scene(
    val date: String,
    val pages: List<Page>,
    val z: Float, val tx: Float, val ty: Float,
    val w: Int, val h: Int,
    val wet: Stroke?, val wetPage: Int,
    val cursorX: Float, val cursorY: Float, val cursorR: Float,
)

/** 펜 끝 바로 아래에 즉시 그리는 짧은 선분(프런트 버퍼용) */
class Seg(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val w: Float, val color: Int, val hl: Boolean)

fun hairFor(z: Float): Float {
    val h = 1f / z
    return if (h <= 1.2f) 1.2f else (h * 4f).roundToInt() / 4f
}

/** 장면 그리기. 쪽마다 RenderNode(그리기 목록)를 만들어 두고 바뀐 쪽만 다시 기록한다. */
class SceneDrawer {
    private val pr = PageRenderer()
    private class Entry(val page: Page, val pi: Int, val date: String, val hair: Float, val node: RenderNode)
    private val nodes = HashMap<String, Entry>()
    private val used = HashSet<String>()
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cursorFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x59FFFFFF }
    private val cursorLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = 0x8C1E232D.toInt()
    }

    fun draw(c: Canvas, s: Scene, density: Float) {
        c.drawColor(DESK)
        if (s.pages.isEmpty() || s.w == 0) return
        val hw = c.isHardwareAccelerated
        val pitch = (PAGE_H + GAP) * s.z
        val first = max(0, floor(-s.ty / pitch).toInt())
        val last = min(s.pages.size - 1, floor((s.h - s.ty) / pitch).toInt())
        val hair = hairFor(s.z)
        used.clear()
        shadow.setShadowLayer(10f * density, 0f, 2f * density, 0x26000000)
        for (i in first..last) {
            val pg = s.pages[i]
            val left = s.tx
            val top = s.ty + i * pitch
            shadow.color = parseHex(pg.paper.color)
            c.drawRect(left, top, left + PAGE_W * s.z, top + PAGE_H * s.z, shadow)
            c.save()
            c.translate(left, top)
            c.scale(s.z, s.z)
            if (hw) c.drawRenderNode(node(pg, i, s.date, hair)) else pr.drawPage(c, pg, i, s.date, hair)
            val wet = s.wet
            if (wet != null && s.wetPage == i) {
                c.clipRect(0f, 0f, PAGE_W, PAGE_H)
                val dark = isDark(pg.paper.color)
                if (wet.isHl) {
                    c.saveLayerAlpha(0f, 0f, PAGE_W, PAGE_H, (HL_ALPHA * 255).toInt())
                    pr.drawStroke(c, wet, dark)
                    c.restore()
                } else pr.drawStroke(c, wet, dark)
            }
            c.restore()
        }
        if (s.cursorR > 0f) {
            c.drawCircle(s.cursorX, s.cursorY, s.cursorR, cursorFill)
            cursorLine.strokeWidth = 1.3f * density
            c.drawCircle(s.cursorX, s.cursorY, s.cursorR, cursorLine)
        }
        if (hw && nodes.size > used.size) {
            val it = nodes.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (e.key !in used) { e.value.node.discardDisplayList(); it.remove() }
            }
        }
    }

    private fun node(pg: Page, pi: Int, date: String, hair: Float): RenderNode {
        used.add(pg.id)
        val e = nodes[pg.id]
        if (e != null && e.page === pg && e.pi == pi && e.date == date && e.hair == hair) return e.node
        val node = e?.node ?: RenderNode("page")
        node.setPosition(0, 0, PAGE_W.toInt(), PAGE_H.toInt())
        val rc = node.beginRecording(PAGE_W.toInt(), PAGE_H.toInt())
        try {
            pr.drawPage(rc, pg, pi, date, hair)
        } finally {
            node.endRecording()
        }
        nodes[pg.id] = Entry(pg, pi, date, hair, node)
        return node
    }
}

/**
 * 필기 화면.
 * - 저지연 모드: SurfaceView + 프런트 버퍼(CanvasFrontBufferedRenderer). 펜이 움직이면 새 선분만
 *   화면에 바로 보이는 버퍼에 그리고, 펜을 떼면 쪽에 확정해 여러 버퍼 층에 다시 그린다.
 * - 보통 모드: 일반 View + 펜 끝 예측(MotionEventPredictor).
 * 두 모드 모두 펜이 닿으면 입력을 화면 주기에 묶지 않고 바로 받는다(requestUnbufferedDispatch).
 */
@SuppressLint("ViewConstructor")
class NoteView(context: Context, private val settings: Settings) : FrameLayout(context) {

    interface Listener {
        fun onContentChanged()
        fun onHistoryChanged()
        fun onPageChanged(cur: Int, total: Int)
    }

    var listener: Listener? = null
    var day: Day = Day.blank(Dates.today(), settings.paper)
        private set

    private val dp = resources.displayMetrics.density

    /* ---------- 화면 변환: 화면 = 세계 * z + (tx, ty), 세계 y = 쪽번호 * (PAGE_H + GAP) + 쪽 안 y ---------- */
    private var z = 1f
    private var tx = 0f
    private var ty = 0f
    private var fitted = false
    private val pad get() = 16f * dp
    private fun fitZ() = min(width - 2 * pad, 980f * dp) / PAGE_W

    /* ---------- 그리기 ---------- */
    private var surface: SurfaceView? = null
    private var front: CanvasFrontBufferedRenderer<Any>? = null
    private var dry: DryView? = null
    @Volatile private var scene: Scene? = null
    private val rtDrawer = SceneDrawer()
    private val uiDrawer = SceneDrawer()
    private var framePending = false
    // 그리는 스레드가 아직 앞 장면을 그리는 중이면 새 요청을 쌓지 않고 끝난 뒤 한 번만 다시 그림
    @Volatile private var rtBusySince = 0L
    private var rtAgain = false
    private var predictor: MotionEventPredictor? = null
    var lowLatencyActive = false
        private set
    val unbufferedSupported get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /* ---------- 실행 취소 ---------- */
    private class Edit(val before: List<Page>, val after: List<Page>)
    private val undoStack = ArrayDeque<Edit>()
    private val redoStack = ArrayDeque<Edit>()
    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    /* ---------- 입력 상태 ---------- */
    private class Ink(val mode: Tool, val pi: Int, val before: List<Page>, val isTouch: Boolean) {
        var k = "pen"; var c = "#1f1f23"; var w = 0.5f
        val pts = FloatList(1024)
        var lastSx = 0f; var lastSy = 0f; var lastPr = 0.5f
        var snapped: FloatArray? = null
        var holdX = 0f; var holdY = 0f; var holdArmed = false
        var changed = false
    }

    private var ink: Ink? = null
    private var penId = -1
    /** 진단용: 마지막으로 화면에 닿은 입력의 종류 */
    var lastInputKind = "아직 없음"
        private set
    private var lastPenNear = 0L
    private var lastPenUp = 0L
    private var cursorX = 0f; private var cursorY = 0f; private var cursorR = 0f

    private class TP(var x: Float, var y: Float, val x0: Float, val y0: Float)
    private val touches = HashMap<Int, TP>()
    private val ignored = HashSet<Int>()
    private var gStart = 0L
    private var maxFingers = 0
    private var moved = false
    private var prevCx = 0f; private var prevCy = 0f; private var prevD = 0f
    private var velocity: VelocityTracker? = null
    private val scroller = OverScroller(context)
    private var lastPage = -1
    private val palmPx get() = 100f * dp
    private val slop get() = 10f * dp

    /* =========================================================
       그리기 준비
       ========================================================= */
    fun setupRenderer(lowLatency: Boolean) {
        front?.release(true)
        front = null
        removeAllViews()
        surface = null; dry = null; predictor = null
        lowLatencyActive = false
        if (lowLatency) {
            try {
                val sv = SurfaceView(context)
                addView(sv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                front = CanvasFrontBufferedRenderer(sv, frontCallback)
                surface = sv
                lowLatencyActive = true
            } catch (t: Throwable) {
                Log.w("PenMemo", "프런트 버퍼를 쓸 수 없어 보통 모드로 그립니다", t)
                removeAllViews()
                front = null; surface = null
            }
        }
        if (!lowLatencyActive) {
            val v = DryView(context)
            addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            dry = v
            predictor = runCatching { MotionEventPredictor.newInstance(this) }.getOrNull()
        }
        render()
    }

    private val frontCallback = object : CanvasFrontBufferedRenderer.Callback<Any> {
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDrawFrontBufferedLayer(canvas: Canvas, bufferWidth: Int, bufferHeight: Int, param: Any) {
            val s = param as? Seg ?: return
            // 형광펜은 같은 층 안에서 겹친 곳이 진해지지 않도록 덮어쓰기(SRC)
            val mode = if (s.hl) BlendMode.SRC else BlendMode.SRC_OVER
            if (s.x0 == s.x1 && s.y0 == s.y1) {
                dot.color = s.color; dot.blendMode = mode
                canvas.drawCircle(s.x1, s.y1, s.w / 2f, dot)
            } else {
                line.color = s.color; line.strokeWidth = s.w; line.blendMode = mode
                canvas.drawLine(s.x0, s.y0, s.x1, s.y1, line)
            }
        }

        override fun onDrawMultiBufferedLayer(canvas: Canvas, bufferWidth: Int, bufferHeight: Int, params: Collection<Any>) {
            val s = scene
            if (s == null) canvas.drawColor(DESK) else rtDrawer.draw(canvas, s, dp)
        }

        override fun onMultiBufferedLayerRenderComplete(
            frontBufferedLayerSurfaceControl: SurfaceControlCompat,
            multiBufferedLayerSurfaceControl: SurfaceControlCompat,
            transaction: SurfaceControlCompat.Transaction
        ) {
            post {
                rtBusySince = 0L
                if (rtAgain) { rtAgain = false; render() }
            }
        }
    }

    private inner class DryView(ctx: Context) : View(ctx) {
        private val pred = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            val s = buildScene()
            scene = s
            uiDrawer.draw(canvas, s, dp)
            drawPrediction(canvas)
        }

        private fun drawPrediction(canvas: Canvas) {
            val k = ink ?: return
            if (k.snapped != null || k.pts.size == 0 || (k.mode != Tool.PEN && k.mode != Tool.HL)) return
            val p = predictor ?: return
            val ev = runCatching { p.predict() }.getOrNull() ?: return
            try {
                val idx = ev.findPointerIndex(penId).let { if (it < 0) 0 else it }
                val dark = isDark(day.pages[k.pi].paper.color)
                var col = parseHex(if (k.k == "hl") k.c else inkColor(k.c, dark))
                if (k.k == "hl") col = (col and 0x00FFFFFF) or ((HL_ALPHA * 255).toInt() shl 24)
                pred.color = col
                pred.strokeWidth = if (k.k == "hl") k.w * MM * z else Geom.segW(k.w, k.lastPr, k.lastPr) * z
                var x0 = k.lastSx; var y0 = k.lastSy
                for (h in 0 until ev.historySize) {
                    val x = ev.getHistoricalX(idx, h); val y = ev.getHistoricalY(idx, h)
                    canvas.drawLine(x0, y0, x, y, pred); x0 = x; y0 = y
                }
                canvas.drawLine(x0, y0, ev.getX(idx), ev.getY(idx), pred)
            } finally {
                ev.recycle()
            }
        }
    }

    private fun buildScene(): Scene {
        val k = ink
        var wet: Stroke? = null
        var wp = -1
        if (k != null && (k.mode == Tool.PEN || k.mode == Tool.HL)) {
            val snap = k.snapped
            if (snap != null) { wet = Stroke(k.k, k.c, k.w, snap, k.k == "pen"); wp = k.pi }
            else if (k.pts.size > 0) { wet = Stroke(k.k, k.c, k.w, k.pts.toArray()); wp = k.pi }
        }
        return Scene(day.date, day.pages, z, tx, ty, width, height, wet, wp, cursorX, cursorY, cursorR)
    }

    /** 지금 바로 다시 그림 */
    fun render() {
        scene = buildScene()
        val f = front
        if (f != null) {
            val now = SystemClock.uptimeMillis()
            if (rtBusySince != 0L && now - rtBusySince < 150) {
                rtAgain = true
            } else {
                rtBusySince = now
                f.renderMultiBufferedLayer(emptyList())
            }
        } else dry?.invalidate()
        notifyPage()
    }

    /** 다음 화면 주기에 한 번 다시 그림 */
    private fun requestRender() {
        if (framePending) return
        framePending = true
        postOnAnimation { framePending = false; render() }
    }

    override fun onDetachedFromWindow() {
        front?.release(true)
        super.onDetachedFromWindow()
    }

    /* =========================================================
       하루·쪽
       ========================================================= */
    fun setDay(d: Day) {
        cancelInk()
        cancelGesture()
        day = d
        undoStack.clear(); redoStack.clear()
        if (width > 0) { z = fitZ(); ty = pad; clampView() }
        lastPage = -1
        render()
        listener?.onHistoryChanged()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w == 0 || h == 0) return
        if (!fitted || oldw == 0) {
            z = fitZ(); ty = pad; fitted = true
        } else {
            // 같은 확대 비율과 위쪽 위치를 유지
            val oldFit = min(oldw - 2 * pad, 980f * dp) / PAGE_W
            val rel = z / oldFit
            val wy = (pad - ty) / z
            z = rel * fitZ()
            ty = pad - wy * z
        }
        clampView()
        render()
    }

    private fun clampView() {
        if (width == 0) return
        z = z.coerceIn(fitZ() * 0.4f, fitZ() * 5f)
        val cw = PAGE_W * z
        tx = if (cw + 2 * pad <= width) (width - cw) / 2f else tx.coerceIn(width - cw - pad, pad)
        val ch = (day.pages.size * (PAGE_H + GAP) - GAP) * z
        val minTy = min(pad, height - ch - 96f * dp)
        ty = ty.coerceIn(minTy, pad)
    }

    private fun pageAtY(sy: Float): Int {
        val wy = (sy - ty) / z
        return floor((wy + GAP / 2f) / (PAGE_H + GAP)).toInt().coerceIn(0, day.pages.size - 1)
    }

    fun currentPage(): Int = if (height == 0) 0 else pageAtY(height * 0.4f)

    private fun notifyPage() {
        val cur = currentPage()
        if (cur != lastPage) { lastPage = cur; listener?.onPageChanged(cur, day.pages.size) }
    }

    fun scrollToPage(i: Int) {
        ty = pad - i * (PAGE_H + GAP) * z
        clampView()
        lastPage = -1
        render()
    }

    private fun setPages(p: List<Page>) { day.pages = p }

    private fun replacePage(pi: Int, np: Page) {
        setPages(day.pages.toMutableList().also { it[pi] = np })
    }

    private fun pushUndo(before: List<Page>, after: List<Page>) {
        undoStack.addLast(Edit(before, after))
        if (undoStack.size > 200) undoStack.removeFirst()
        redoStack.clear()
        listener?.onContentChanged()
        listener?.onHistoryChanged()
    }

    /** 바깥(메뉴)에서 쪽 목록을 바꿀 때: 실행 취소에 남김 */
    fun editPages(after: List<Page>) {
        cancelInk()
        val before = day.pages
        setPages(after)
        pushUndo(before, after)
        clampView()
        lastPage = -1
        render()
    }

    fun addPage(paper: Paper) {
        val at = currentPage() + 1
        editPages(day.pages.toMutableList().also { it.add(at, Page.blank(paper)) })
        scrollToPage(at)
    }

    fun deleteCurrentPage(blankPaper: Paper) {
        val i = currentPage()
        if (day.pages.size <= 1) editPages(listOf(Page.blank(blankPaper)))
        else editPages(day.pages.toMutableList().also { it.removeAt(i) })
    }

    fun undo(): Boolean {
        cancelInk()
        val e = undoStack.removeLastOrNull() ?: return false
        setPages(e.before); redoStack.addLast(e)
        clampView(); lastPage = -1; render()
        listener?.onContentChanged(); listener?.onHistoryChanged()
        return true
    }

    fun redo(): Boolean {
        cancelInk()
        val e = redoStack.removeLastOrNull() ?: return false
        setPages(e.after); undoStack.addLast(e)
        clampView(); lastPage = -1; render()
        listener?.onContentChanged(); listener?.onHistoryChanged()
        return true
    }

    /* =========================================================
       입력
       ========================================================= */
    private fun isPen(tt: Int) = tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER

    private fun pressureOf(ev: MotionEvent, i: Int, h: Int): Float {
        if (!isPen(ev.getToolType(i))) return 0.5f
        val p = if (h < 0) ev.getPressure(i) else ev.getHistoricalPressure(i, h)
        return if (p <= 0f) 0.5f else min(p, 1f)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (ev.pointerCount > 0 && isPen(ev.getToolType(0))) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_EXIT -> {
                    lastPenNear = ev.eventTime
                    // 펜이 가까이 오면 그 사이 닿아 있던 손바닥 터치는 버림
                    if (touches.isNotEmpty()) cancelGesture()
                    return true
                }
            }
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        predictor?.let { p -> if (ink != null) runCatching { p.record(ev) } }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = ev.actionIndex
                val tt = ev.getToolType(i)
                lastInputKind = when (tt) {
                    MotionEvent.TOOL_TYPE_STYLUS -> "펜"
                    MotionEvent.TOOL_TYPE_ERASER -> "펜(지우개 끝)"
                    MotionEvent.TOOL_TYPE_FINGER -> "손가락"
                    MotionEvent.TOOL_TYPE_MOUSE -> "마우스"
                    else -> "알 수 없음"
                }
                if (isPen(tt)) penDown(ev, i)
                else fingerDown(ev, i)
            }
            MotionEvent.ACTION_MOVE -> {
                val k = ink
                if (k != null && penId >= 0) {
                    val i = ev.findPointerIndex(penId)
                    if (i >= 0) {
                        for (h in 0 until ev.historySize) addPoint(ev.getHistoricalX(i, h), ev.getHistoricalY(i, h), pressureOf(ev, i, h))
                        addPoint(ev.getX(i), ev.getY(i), pressureOf(ev, i, -1))
                        if (front == null) dry?.invalidate()
                    }
                }
                if (touches.isNotEmpty()) fingerMove(ev)
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                val i = ev.actionIndex
                val id = ev.getPointerId(i)
                if (id == penId) {
                    val canceled = Build.VERSION.SDK_INT >= 33 && (ev.flags and MotionEvent.FLAG_CANCELED) != 0
                    if (canceled) cancelInk() else finishInk()
                    penId = -1
                } else fingerUp(ev, i)
                if (ev.actionMasked == MotionEvent.ACTION_UP) { ignored.clear() }
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelInk(); penId = -1
                cancelGesture(); ignored.clear()
            }
        }
        return true
    }

    private fun penDown(ev: MotionEvent, i: Int) {
        if (ink != null) {
            if (ink?.isTouch == true) cancelInk() else return
        }
        cancelGesture()
        scroller.forceFinished(true)
        penId = ev.getPointerId(i)
        lastPenNear = ev.eventTime
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) requestUnbufferedDispatch(ev)
        val eraserBtn = ev.getToolType(i) == MotionEvent.TOOL_TYPE_ERASER ||
            (ev.buttonState and (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY or MotionEvent.BUTTON_SECONDARY)) != 0
        val mode = if (eraserBtn) Tool.ERASER else settings.tool
        startInk(ev.getX(i), ev.getY(i), pressureOf(ev, i, -1), mode, false)
    }

    private fun startInk(sx: Float, sy: Float, pr: Float, mode: Tool, isTouch: Boolean) {
        if (day.pages.isEmpty() || width == 0) return
        val pi = pageAtY(sy)
        val k = Ink(mode, pi, day.pages, isTouch)
        when (mode) {
            Tool.PEN -> { val p = settings.pens[settings.activePen]; k.k = "pen"; k.c = p.c; k.w = p.w }
            Tool.HL -> { k.k = "hl"; k.c = settings.hlColor; k.w = settings.hlWidth }
            Tool.ERASER -> {}
        }
        ink = k
        addPoint(sx, sy, pr)
        if (front == null) dry?.invalidate()
    }

    private fun addPoint(sx: Float, sy: Float, pr0: Float) {
        val k = ink ?: return
        val lx = (sx - tx) / z
        val ly = (sy - ty) / z - k.pi * (PAGE_H + GAP)
        if (k.mode == Tool.ERASER) {
            val rPx = settings.eraserPx * dp
            val pg = day.pages[k.pi]
            Geom.erase(pg.strokes, lx, ly, rPx / z, settings.eraserPartial)?.let {
                replacePage(k.pi, pg.withStrokes(it)); k.changed = true
            }
            cursorX = sx; cursorY = sy; cursorR = rPx
            requestRender()
            return
        }
        if (k.snapped != null) return
        val x = r1(lx).toFloat()
        val y = r1(ly).toFloat()
        val p = k.pts
        val n = p.size / 3
        var pr = pr0
        if (n > 0) {
            val dx = x - p[p.size - 3]; val dy = y - p[p.size - 2]
            val minD = 0.6f / z
            if (dx * dx + dy * dy < minD * minD) return
            pr = k.lastPr * 0.5f + pr * 0.5f
        }
        pr = (pr * 100f).roundToInt() / 100f
        p.add(x); p.add(y); p.add(pr)
        val f = front
        if (f != null) {
            val hl = k.k == "hl"
            val dark = isDark(day.pages[k.pi].paper.color)
            var col = parseHex(if (hl) k.c else inkColor(k.c, dark))
            if (hl) col = (col and 0x00FFFFFF) or ((HL_ALPHA * 255).toInt() shl 24)
            val wpx = when {
                hl -> k.w * MM * z
                n == 0 -> Geom.segW(k.w, pr, pr) * z
                else -> Geom.segW(k.w, k.lastPr, pr) * z
            }
            f.renderFrontBufferedLayer(
                if (n == 0) Seg(sx, sy, sx, sy, wpx, col, hl) else Seg(k.lastSx, k.lastSy, sx, sy, wpx, col, hl)
            )
        }
        k.lastSx = sx; k.lastSy = sy; k.lastPr = pr
        holdCheck(sx, sy)
    }

    private val holdRunnable = Runnable { trySnap() }

    private fun holdCheck(sx: Float, sy: Float) {
        val k = ink ?: return
        if (!settings.shapeSnap || k.snapped != null) return
        if (!k.holdArmed || hypot(sx - k.holdX, sy - k.holdY) > 5f * dp) {
            k.holdX = sx; k.holdY = sy; k.holdArmed = true
            removeCallbacks(holdRunnable)
            postDelayed(holdRunnable, 600)
        }
    }

    private fun trySnap() {
        val k = ink ?: return
        if (k.snapped != null || (k.mode != Tool.PEN && k.mode != Tool.HL)) return
        val shape = Geom.recognize(k.pts.toArray()) ?: return
        k.snapped = shape
        front?.cancel()
        render()
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    private fun finishInk() {
        val k = ink ?: return
        ink = null
        removeCallbacks(holdRunnable)
        if (!k.isTouch) lastPenUp = SystemClock.uptimeMillis()
        when (k.mode) {
            Tool.PEN, Tool.HL -> {
                val pts = k.snapped ?: k.pts.toArray()
                if (pts.isNotEmpty() && k.pi < day.pages.size) {
                    val s = Stroke(k.k, k.c, k.w, pts, k.snapped != null && k.k == "pen")
                    val pg = day.pages[k.pi]
                    replacePage(k.pi, pg.withStrokes(pg.strokes + s))
                    pushUndo(k.before, day.pages)
                }
                scene = buildScene()
                val f = front
                if (f != null) f.commit() else dry?.invalidate()
            }
            Tool.ERASER -> {
                cursorR = 0f
                if (k.changed) pushUndo(k.before, day.pages)
                render()
            }
        }
    }

    private fun cancelInk() {
        val k = ink ?: return
        ink = null
        removeCallbacks(holdRunnable)
        if (k.mode == Tool.ERASER && k.changed) setPages(k.before)
        cursorR = 0f
        front?.cancel()
        render()
    }

    /* ---------- 손가락: 이동·확대, 두 손가락 탭 = 실행 취소, 세 손가락 탭 = 다시 실행 ---------- */
    private fun fingerDown(ev: MotionEvent, i: Int) {
        val id = ev.getPointerId(i)
        val now = ev.eventTime
        val k = ink
        if (k != null && !k.isTouch) { ignored.add(id); return }
        if (now - lastPenNear < 300 || now - lastPenUp < 300 || ev.getTouchMajor(i) > palmPx) {
            ignored.add(id); return
        }
        if (k != null && k.isTouch) {
            // 손가락으로 쓰는 중 두 번째 손가락 → 쓰기를 취소하고 이동·확대로
            cancelInk(); penId = -1
            for (j in 0 until ev.pointerCount) {
                val pid = ev.getPointerId(j)
                if (pid != id && pid !in ignored && !isPen(ev.getToolType(j))) {
                    touches[pid] = TP(ev.getX(j), ev.getY(j), ev.getX(j), ev.getY(j))
                }
            }
            gStart = now; maxFingers = touches.size; moved = false
        }
        if (settings.fingerDraw && touches.isEmpty() && ev.actionMasked == MotionEvent.ACTION_DOWN) {
            penId = id
            startInk(ev.getX(i), ev.getY(i), 0.5f, settings.tool, true)
            gStart = now; maxFingers = 1; moved = false
            return
        }
        scroller.forceFinished(true)
        if (touches.isEmpty()) {
            gStart = now; maxFingers = 0; moved = false
            velocity?.recycle(); velocity = VelocityTracker.obtain()
        }
        touches[id] = TP(ev.getX(i), ev.getY(i), ev.getX(i), ev.getY(i))
        maxFingers = max(maxFingers, touches.size)
        velocity?.addMovement(ev)
        resetPinch()
    }

    private fun resetPinch() {
        if (touches.isEmpty()) return
        var cx = 0f; var cy = 0f
        for (t in touches.values) { cx += t.x; cy += t.y }
        cx /= touches.size; cy /= touches.size
        var d = 0f
        for (t in touches.values) d += hypot(t.x - cx, t.y - cy)
        prevCx = cx; prevCy = cy; prevD = d / touches.size
    }

    private fun fingerMove(ev: MotionEvent) {
        velocity?.addMovement(ev)
        for ((id, t) in touches) {
            val i = ev.findPointerIndex(id)
            if (i < 0) continue
            t.x = ev.getX(i); t.y = ev.getY(i)
            if (hypot(t.x - t.x0, t.y - t.y0) > slop) moved = true
        }
        if (!moved) return
        var cx = 0f; var cy = 0f
        for (t in touches.values) { cx += t.x; cy += t.y }
        cx /= touches.size; cy /= touches.size
        var d = 0f
        for (t in touches.values) d += hypot(t.x - cx, t.y - cy)
        d /= touches.size
        val oldZ = z
        if (touches.size >= 2 && prevD > 8f && d > 8f) z = (z * d / prevD)
        z = z.coerceIn(fitZ() * 0.4f, fitZ() * 5f)
        // 이전 중심 아래의 세계 점이 새 중심 아래에 오도록
        val wx = (prevCx - tx) / oldZ
        val wy = (prevCy - ty) / oldZ
        tx = cx - wx * z
        ty = cy - wy * z
        prevCx = cx; prevCy = cy; prevD = d
        clampView()
        requestRender()
    }

    private fun fingerUp(ev: MotionEvent, i: Int) {
        val id = ev.getPointerId(i)
        if (ignored.remove(id)) return
        val k = ink
        if (k != null && k.isTouch && id == penId) { finishInk(); penId = -1; return }
        if (touches.remove(id) == null) return
        velocity?.addMovement(ev)
        if (touches.isEmpty()) {
            val dur = ev.eventTime - gStart
            if (!moved && dur < 350 && maxFingers == 2) undo()
            else if (!moved && dur < 450 && maxFingers == 3) redo()
            else if (moved && maxFingers == 1) fling()
            velocity?.recycle(); velocity = null
        } else resetPinch()
    }

    private fun cancelGesture() {
        for (id in touches.keys) ignored.add(id)
        touches.clear()
        velocity?.recycle(); velocity = null
    }

    private fun fling() {
        val v = velocity ?: return
        v.computeCurrentVelocity(1000)
        val vx = v.xVelocity; val vy = v.yVelocity
        if (hypot(vx, vy) < 300f) return
        val cw = PAGE_W * z
        val ch = (day.pages.size * (PAGE_H + GAP) - GAP) * z
        val minX = if (cw + 2 * pad <= width) tx.toInt() else (width - cw - pad).toInt()
        val maxX = if (cw + 2 * pad <= width) tx.toInt() else pad.toInt()
        val minY = min(pad, height - ch - 96f * dp).toInt()
        scroller.fling(tx.toInt(), ty.toInt(), vx.toInt(), vy.toInt(), minX, maxX, minY, pad.toInt())
        postOnAnimation(flingStep)
    }

    private val flingStep = object : Runnable {
        override fun run() {
            if (!scroller.computeScrollOffset()) return
            tx = scroller.currX.toFloat(); ty = scroller.currY.toFloat()
            clampView()
            render()
            postOnAnimation(this)
        }
    }

    // 모든 속성(frontCallback 등)이 초기화된 뒤에 그리기 준비
    init {
        setWillNotDraw(true)
        isFocusable = true
        setupRenderer(settings.lowLatency)
    }
}
