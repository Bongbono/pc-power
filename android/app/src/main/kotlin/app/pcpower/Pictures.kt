package app.pcpower

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

private const val SUN = 0xFFFFE39C.toInt()
private const val MOON = 0xFFE6E8FF.toInt()
private const val FRAME = 0xFFF1F0FF.toInt()
private const val SCREEN = 0xFF3A3478.toInt()

/** 안내에 쓰는 그림. 화면을 읽어 주는 기능에는 옆의 글로 충분하므로 알리지 않는다. */
abstract class Picture(context: Context) : View(context) {
    protected val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    protected fun Canvas.box(x: Float, y: Float, w: Float, h: Float, r: Float, color: Int) { p.color = color; p.style = Paint.Style.FILL; drawRoundRect(x, y, x + w, y + h, r, r, p) }
    protected fun Canvas.ball(x: Float, y: Float, r: Float, color: Int) { p.color = color; p.style = Paint.Style.FILL; drawCircle(x, y, r, p) }
}

/** PC 모니터. 화면에 달이나 해가 있고, 찾는 중이면 아래에 점 세 개가 차례로 밝아진다. */
@SuppressLint("ViewConstructor")
class MonitorView(context: Context, private val sun: Boolean, private val looking: Boolean = false) : Picture(context) {
    private val stand = Path().apply { moveTo(82f, 96f); lineTo(118f, 96f); lineTo(124f, 122f); lineTo(76f, 122f); close() }
    override fun onDraw(c: Canvas) {
        val high = if (looking) 160f else 124f; val k = minOf(width / 200f, height / high)
        c.translate((width - 200 * k) / 2, (height - high * k) / 2); c.scale(k, k)
        p.color = 0xFFC9C5EE.toInt(); p.style = Paint.Style.FILL; c.drawPath(stand, p)
        c.box(25f, 2f, 150f, 96f, 12f, FRAME); c.box(35f, 12f, 130f, 76f, 6f, SCREEN); c.ball(100f, 50f, 18f, if (sun) SUN else MOON)
        if (!looking) return
        val now = (System.currentTimeMillis() / 400 % 3).toInt()
        for (i in 0..2) c.ball(82f + 18 * i, 150f, 4.5f, if (i == now) -1 else 0x59FFFFFF)
        postInvalidateDelayed(200)
    }
}

/** 폰 한 대. 들고 다닐 폰에는 해, 집에 둘 폰에는 달을 넣는다. */
@SuppressLint("ViewConstructor")
class PhoneView(context: Context, private val sun: Boolean) : Picture(context) {
    override fun onDraw(c: Canvas) {
        val k = height / 120f
        c.translate((width - 68 * k) / 2, 0f); c.scale(k, k)
        c.box(0f, 0f, 68f, 120f, 13f, FRAME); c.box(6f, 6f, 56f, 108f, 8f, SCREEN); c.ball(34f, 56f, 13f, if (sun) SUN else MOON)
    }
}

/** PC 목록의 작은 하늘. 켜져 있으면 해, 꺼져 있으면 달, 모르면 흐린 동그라미 */
class OrbView(context: Context) : Picture(context) {
    var on: Boolean? = null
        set(v) { field = v; invalidate() }
    override fun onDraw(c: Canvas) {
        c.box(0f, 0f, width.toFloat(), height.toFloat(), width * .29f, if (on == true) 0xFFB8628A.toInt() else 0xFF0D0F33.toInt())
        c.ball(width / 2f, height / 2f, width * .25f, when (on) { true -> SUN; false -> MOON; null -> 0x40E6E8FF })
    }
}

/** PC가 모뎀에 바로 꽂혀 있는 집의 그림. PC 프로그램의 NetPicture와 같은 좌표를 쓴다. */
@SuppressLint("ViewConstructor")
class NetView(context: Context, private val after: Boolean) : Picture(context) {
    private val dark = !context.resources.getBoolean(R.bool.light_bars)
    private fun pick(light: Long, night: Long) = (if (dark) night else light).toInt()
    private val wire = 0xFF8D86A8.toInt(); private val gone = 0xFFC4BFD4.toInt(); private val red = 0xFFD6453D.toInt()
    private val blue = pick(0xFF2F6FB3, 0xFF86B9EE); private val orange = pick(0xFFB5661C, 0xFFF0A35E); private val green = pick(0xFF1B8F55, 0xFF5CCB92); private val violet = pick(0xFF6A4BC4, 0xFF8F75E0)
    private val bold = resources.getFont(R.font.pretendard).let { android.graphics.Typeface.create(it, android.graphics.Typeface.BOLD) }
    private lateinit var c: Canvas

    override fun onMeasure(ws: Int, hs: Int) { val w = MeasureSpec.getSize(ws); setMeasuredDimension(w, (minOf(w / 360f, 1.2f * resources.displayMetrics.density) * 312).toInt()) }

    override fun onDraw(canvas: Canvas) {
        c = canvas
        val k = height / 312f
        c.translate((width - 360 * k) / 2, -24 * k); c.scale(k, k)
        if (after) after() else before()
    }

    private fun before() {
        zone(18f, 144f, blue, L("PC가 쓰는 인터넷")); zone(196f, 152f, orange, L("집폰이 쓰는 와이파이"))
        line(wire, 3f, false, 206, 73, 206, 100, 270, 100, 270, 130)
        line(blue, 3f, false, 154, 73, 154, 100, 90, 100, 90, 244)
        line(wire, 2f, true, 270, 176, 270, 244)
        boxes()
        arrow(red, 268, 244, 268, 212, 206, 212)
        signal(268f, red)
        line(red, 3f, true, 179, 112, 179, 306)
        line(red, 4f, false, 171, 202, 187, 218); line(red, 4f, false, 187, 202, 171, 218)
    }

    private fun after() {
        zone(18f, 330f, green, L("같은 공유기로 이어짐"))
        line(wire, 3f, false, 206, 73, 206, 88, 300, 88, 300, 130)
        line(wire, 2f, true, 270, 176, 270, 244)
        line(gone, 2.5f, true, 154, 84, 154, 97)
        line(green, 5f, false, 258, 130, 258, 106, 90, 106, 90, 244)
        boxes()
        arrow(violet, 244, 244, 244, 212, 120, 212, 120, 239)
        for ((x, y, color) in listOf(Triple(154f, 72f, gone), Triple(206f, 72f, wire), Triple(258f, 120f, green), Triple(300f, 120f, wire))) c.box(x - 9, y, 18f, 11f, 3f, color)
        letter(L("① 여기서 빼서"), 140f, 86f, 130f, 13f, context.getColor(R.color.sub), Paint.Align.RIGHT)
        letter(L("② 여기에 꽂기"), 202f, 136f, 110f, 13f, green, Paint.Align.RIGHT)
        signal(244f, violet)
    }

    private fun boxes() { box(180f, 50f, 104f, L("모뎀")); box(270f, 153f, 128f, L("WiFi 공유기")); box(90f, 267f, 104f, "PC"); box(270f, 267f, 104f, L("집폰")) }
    private fun zone(x: Float, w: Float, color: Int, name: String) {
        c.box(x, 112f, w, 194f, 16f, color and 0xFFFFFF or ((if (dark) 46 else 34) shl 24)); letter(name, x + w / 2, 321f, w + 18, 14f, color)
    }
    private fun box(x: Float, y: Float, w: Float, name: String) {
        c.box(x - w / 2, y - 23, w, 46f, 12f, context.getColor(R.color.card))
        p.color = wire; p.style = Paint.Style.STROKE; p.strokeWidth = 2f; c.drawRoundRect(RectF(x - w / 2, y - 23, x + w / 2, y + 23), 12f, 12f, p)
        letter(name, x, y, w - 8, 16f, context.getColor(R.color.ink))
    }
    private fun signal(x: Float, color: Int) { c.box(x - 43, 198f, 86f, 28f, 14f, color); letter(L("켜기 신호"), x, 212f, 78f, 14f, -1) }
    /** 영어처럼 긴 말은 칸에 맞게 줄인다. */
    private fun letter(s: String, x: Float, y: Float, w: Float, size: Float, color: Int, at: Paint.Align = Paint.Align.CENTER) {
        p.style = Paint.Style.FILL; p.typeface = bold; p.color = color; p.textAlign = at; p.textSize = size
        while (p.textSize > 8 && p.measureText(s) > w) p.textSize -= .5f
        c.drawText(s, x, y - (p.ascent() + p.descent()) / 2, p)
    }
    private fun line(color: Int, w: Float, dots: Boolean, vararg at: Int) {
        p.color = color; p.style = Paint.Style.STROKE; p.strokeWidth = w; p.strokeJoin = Paint.Join.ROUND; if (dots) p.pathEffect = DashPathEffect(floatArrayOf(3 * w, 2 * w), 0f)
        c.drawPath(Path().apply { for (i in at.indices step 2) if (i == 0) moveTo(at[0].toFloat(), at[1].toFloat()) else lineTo(at[i].toFloat(), at[i + 1].toFloat()) }, p); p.pathEffect = null
    }
    private fun arrow(color: Int, vararg at: Int) {
        line(color, 4f, false, *at)
        val n = at.size; val x = at[n - 2].toFloat(); val y = at[n - 1].toFloat(); val dx = (at[n - 2] - at[n - 4]).coerceIn(-1, 1); val dy = (at[n - 1] - at[n - 3]).coerceIn(-1, 1)
        p.style = Paint.Style.FILL
        c.drawPath(Path().apply { moveTo(x + dx * 6, y + dy * 6); lineTo(x - dx * 6 + dy * 7, y - dy * 6 + dx * 7); lineTo(x - dx * 6 - dy * 7, y - dy * 6 - dx * 7); close() }, p)
    }
}
