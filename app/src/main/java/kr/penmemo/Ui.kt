package kr.penmemo

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.min

object C {
    const val ACCENT = 0xFF2F6FED.toInt()
    const val ACCENT_SOFT = 0xFFE8F0FE.toInt()
    const val TEXT = 0xFF1F2328.toInt()
    const val SUB = 0xFF6B7280.toInt()
    const val ICON = 0xFF3A3F47.toInt()
    const val LINE = 0xFFE3E6EA.toInt()
    const val PILL = 0xFFEEF0F3.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val DANGER = 0xFFD93036.toInt()
}

fun Context.dp(v: Float): Float = v * resources.displayMetrics.density
fun Context.dpi(v: Float): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun rounded(color: Int, radius: Float, strokeW: Int = 0, strokeColor: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
        if (strokeW > 0) setStroke(strokeW, strokeColor)
    }

fun ripple(ctx: Context, content: Drawable?, radius: Float): RippleDrawable =
    RippleDrawable(ColorStateList.valueOf(0x1F000000), content, rounded(C.WHITE, radius))

fun iconButton(ctx: Context, icon: Int, desc: String, size: Float = 44f): ImageButton =
    ImageButton(ctx).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(C.ICON)
        background = ripple(ctx, null, ctx.dp(12f))
        contentDescription = desc
        val p = ctx.dpi(10f)
        setPadding(p, p, p, p)
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        layoutParams = LinearLayout.LayoutParams(ctx.dpi(size), ctx.dpi(size))
    }

fun label(ctx: Context, text: String, sizeSp: Float = 14f, color: Int = C.TEXT, bold: Boolean = false): TextView =
    TextView(ctx).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        includeFontPadding = false
    }

/** 글자 칩(선택 표시) */
fun chip(ctx: Context, text: String, selected: Boolean, onClick: () -> Unit): TextView =
    label(ctx, text, 14f, if (selected) C.ACCENT else C.TEXT, selected).apply {
        gravity = Gravity.CENTER
        val ph = ctx.dpi(12f)
        setPadding(ph, 0, ph, 0)
        minWidth = ctx.dpi(52f)
        background = ripple(
            ctx,
            rounded(if (selected) C.ACCENT_SOFT else C.PILL, ctx.dp(10f), if (selected) ctx.dpi(1.5f) else 0, C.ACCENT),
            ctx.dp(10f)
        )
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ctx.dpi(38f)).apply {
            rightMargin = ctx.dpi(6f)
        }
        setOnClickListener { onClick() }
    }

/** 도구막대의 펜 버튼: 색 점(굵기에 따라 크기) */
@SuppressLint("ViewConstructor")
class PenDot(ctx: Context) : View(ctx) {
    var color = 0xFF1F2328.toInt(); set(v) { field = v; invalidate() }
    var widthMm = 0.5f; set(v) { field = v; invalidate() }
    var active = false; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        if (active) {
            p.style = Paint.Style.FILL; p.color = C.WHITE
            c.drawRoundRect(3 * d, 3 * d, width - 3 * d, height - 3 * d, 10 * d, 10 * d, p)
        }
        val r = (4f + widthMm * 3.2f) * d
        p.style = Paint.Style.FILL; p.color = color
        c.drawCircle(cx, cy, r, p)
        if (hexLumInt(color) > 0.85f) {
            p.style = Paint.Style.STROKE; p.strokeWidth = 1 * d; p.color = 0xFFB8BEC6.toInt()
            c.drawCircle(cx, cy, r, p)
        }
        if (active) {
            p.style = Paint.Style.FILL; p.color = C.ACCENT
            c.drawCircle(cx, height - 7.5f * d, 2f * d, p)
        }
    }
}

fun hexLumInt(n: Int): Float =
    (0.299f * ((n shr 16) and 255) + 0.587f * ((n shr 8) and 255) + 0.114f * (n and 255)) / 255f

/** 색 고르기 동그라미 */
@SuppressLint("ViewConstructor")
class Swatch(ctx: Context, val color: Int, var selected: Boolean) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density
    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val r = min(width, height) / 2f - 5 * d
        p.style = Paint.Style.FILL; p.color = color
        c.drawCircle(cx, cy, r, p)
        if (hexLumInt(color) > 0.85f) {
            p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = 0xFFB8BEC6.toInt()
            c.drawCircle(cx, cy, r, p)
        }
        if (selected) {
            p.style = Paint.Style.STROKE; p.strokeWidth = 2.2f * d; p.color = C.ACCENT
            c.drawCircle(cx, cy, r + 3.2f * d, p)
        }
    }
}

/** 굵기 고르기(점 크기로 표시) */
@SuppressLint("ViewConstructor")
class WidthDot(ctx: Context, val mm: Float, val color: Int, var selected: Boolean) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density
    override fun onDraw(c: Canvas) {
        if (selected) {
            p.style = Paint.Style.FILL; p.color = C.ACCENT_SOFT
            c.drawRoundRect(2 * d, 2 * d, width - 2 * d, height - 2 * d, 10 * d, 10 * d, p)
        }
        p.style = Paint.Style.FILL; p.color = if (hexLumInt(color) > 0.85f) 0xFF9AA1AB.toInt() else color
        c.drawCircle(width / 2f, height / 2f, (1.2f + mm * 3.4f) * d, p)
    }
}

/** 날짜 서랍의 달력 */
class MonthGrid(ctx: Context) : View(ctx) {
    var month: YearMonth = YearMonth.now(); set(v) { field = v; invalidate() }
    var marked: Set<String> = emptySet(); set(v) { field = v; invalidate() }
    var selected: String = ""; set(v) { field = v; invalidate() }
    var onPick: ((String) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val head = 28f
    private val cellH = 42f
    private var downX = 0f; private var downY = 0f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, ((head + cellH * 6) * d).toInt())
    }

    private fun first(): LocalDate = month.atDay(1)
    private fun offset() = Dates.sundayIndex(first())

    override fun onDraw(c: Canvas) {
        val cw = width / 7f
        val names = arrayOf("일", "월", "화", "수", "목", "금", "토")
        p.textSize = 12f * d; p.typeface = Typeface.DEFAULT
        for (i in 0 until 7) {
            p.color = when (i) { 0 -> 0xFFD9534F.toInt(); 6 -> 0xFF3B74D9.toInt(); else -> C.SUB }
            c.drawText(names[i], cw * i + cw / 2, 18f * d, p)
        }
        val today = Dates.today()
        val off = offset()
        val n = month.lengthOfMonth()
        for (day in 1..n) {
            val idx = off + day - 1
            val col = idx % 7; val row = idx / 7
            val cx = cw * col + cw / 2
            val cy = (head + cellH * row + cellH / 2) * d
            val ds = month.atDay(day).toString()
            val r = 16f * d
            if (ds == selected) {
                p.style = Paint.Style.FILL; p.color = C.ACCENT
                c.drawCircle(cx, cy - 2 * d, r, p)
            } else if (ds == today) {
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * d; p.color = C.ACCENT
                c.drawCircle(cx, cy - 2 * d, r, p)
            }
            p.style = Paint.Style.FILL
            p.textSize = 14f * d
            p.typeface = if (ds == today || ds == selected) Typeface.create(Typeface.DEFAULT, 600, false) else Typeface.DEFAULT
            p.color = if (ds == selected) C.WHITE else if (ds == today) C.ACCENT else C.TEXT
            c.drawText(day.toString(), cx, cy + 3 * d, p)
            if (ds in marked) {
                p.color = if (ds == selected) C.WHITE else C.ACCENT
                c.drawCircle(cx, cy + 9.5f * d, 2.2f * d, p)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; return true }
            MotionEvent.ACTION_UP -> {
                if (kotlin.math.hypot(e.x - downX, e.y - downY) > 12 * d) return true
                val col = (e.x / (width / 7f)).toInt().coerceIn(0, 6)
                val row = ((e.y / d - head) / cellH).toInt()
                if (e.y / d < head || row < 0) return true
                val day = row * 7 + col - offset() + 1
                if (day in 1..month.lengthOfMonth()) {
                    playSoundEffect(android.view.SoundEffectConstants.CLICK)
                    onPick?.invoke(month.atDay(day).toString())
                }
                return true
            }
        }
        return true
    }
}
