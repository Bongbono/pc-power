package app.pcpower

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import kotlin.math.min

/** 첫 화면의 하늘. 꺼져 있으면 달, 켜져 있으면 해가 뜨고, 바뀌는 동안에는 해가 능선에 반쯤 걸린다. */
class SkyView(context: Context) : View(context) {
    enum class Look(internal val sun: Float, internal val moon: Float, internal val day: Float, internal val stars: Float, internal val clear: Float) {
        /** 아직 모르거나 확인할 수 없으면 달도 해도 아닌 흐린 동그라미만 보인다. */
        UNKNOWN(290f, 0f, 0f, .5f, 0f),
        NIGHT(290f, 0f, 0f, 1f, 1f), CHANGING(145f, 290f, .45f, .4f, 1f), DAY(0f, 290f, 1f, 0f, 1f)
    }

    var look = Look.UNKNOWN
        private set
    private var from = values(look); private var now = values(look)
    private var anim: ValueAnimator? = null
    private fun values(l: Look) = floatArrayOf(l.sun, l.moon, l.day, l.stars, l.clear)

    /** 그림의 좌표는 폭 300을 기준으로 한다. 가운데는 150, W의 맨 아래는 440이다. */
    private var k = 1f; private var left = 0f; private var top = 0f
    val orbX get() = left + 150 * k
    val orbY get() = top + 170 * k
    val orbR get() = 54 * k

    fun place(scale: Float, bottom: Float) {
        k = scale; left = width / 2f - 150 * k; top = bottom - 440 * k
        val horizon = top + 410 * k
        night.shader = LinearGradient(0f, 0f, 0f, horizon, 0xFF0D0F33.toInt(), 0xFF3A3478.toInt(), Shader.TileMode.CLAMP)
        day.shader = LinearGradient(0f, 0f, 0f, horizon, intArrayOf(0xFF28277A.toInt(), 0xFF8A4C93.toInt(), 0xFFFF9A6C.toInt()), floatArrayOf(0f, .44f, .85f), Shader.TileMode.CLAMP)
        invalidate()
    }

    fun show(next: Look, smooth: Boolean = true) {
        if (next == look && smooth) return
        look = next; from = now.copyOf(); val to = values(next)
        anim?.cancel()
        if (!smooth || !isLaidOut) { now = to; invalidate(); return }
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1500; interpolator = PathInterpolator(.4f, 0f, .2f, 1f)
            addUpdateListener { a -> val t = a.animatedValue as Float; now = FloatArray(to.size) { from[it] + (to[it] - from[it]) * t }; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() { anim?.end(); super.onDetachedFromWindow() }

    private fun paint(color: Long = 0xFFFFFFFF) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toInt() }
    private fun up(y1: Float, y2: Float, a: Long, b: Long) = paint().apply { shader = LinearGradient(0f, y1, 0f, y2, a.toInt(), b.toInt(), Shader.TileMode.CLAMP) }
    private fun glow(a: Long, b: Long) = paint().apply { shader = RadialGradient(150f, 170f, 110f, intArrayOf(a.toInt(), a.toInt(), b.toInt()), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP) }
    private val night = Paint(); private val day = Paint(); private val star = paint()
    private val sun = up(116f, 224f, 0xFFFFF3C4, 0xFFFFD27A); private val sunGlow = glow(0x99FFDF9A, 0x00FFB27A)
    private val moon = up(116f, 224f, 0xFFFFFFFF, 0xFFC9CDF5); private val moonGlow = glow(0x73CFD4FF, 0x00CFD4FF)
    private val ground = paint(GROUND); private val light = paint(0xFFFFFAF3); private val cold = paint(0xFFAAA4EA); private val warm = up(290f, 440f, 0xFFFFCF9F, 0xFFF58F78)
    private fun shape(vararg all: List<Float>) = Path().apply { for (p in all) { moveTo(p[0], p[1]); for (i in 2 until p.size step 2) lineTo(p[i], p[i + 1]); close() } }
    private val ridge = shape(listOf(-977f, 2410f, 48f, 290f, 99f, 377f, 150f, 311f, 201f, 377f, 252f, 290f, 1277f, 2410f))
    private val bright = shape(listOf(48f, 290f, 99f, 377f, 99f, 440f, 29f, 329f), listOf(150f, 311f, 201f, 377f, 201f, 440f, 150f, 374f))
    private val shade = shape(listOf(252f, 290f, 201f, 377f, 201f, 440f, 271f, 329f), listOf(150f, 311f, 99f, 377f, 99f, 440f, 150f, 374f))
    /** 폭과 지평선까지의 높이에 대한 자리, 크기 */
    private val stars = listOf(.15f, .23f, 1.6f, .31f, .39f, 1.2f, .83f, .21f, 1.8f, .74f, .52f, 1.2f, .2f, .57f, 1.5f, .9f, .41f, 1.3f, .55f, .16f, 1.1f, .08f, .42f, 1.1f)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val (sunY, moonY, light1, stars1, clear) = now
        c.drawRect(0f, 0f, w, h, night)
        star.alpha = (stars1 * 255).toInt()
        for (i in stars.indices step 3) c.drawCircle(stars[i] * w, stars[i + 1] * (top + 410 * k), stars[i + 2] * k, star)
        if (light1 > 0) { day.alpha = (light1 * 255).toInt(); c.drawRect(0f, 0f, w, h, day) }
        c.save(); c.translate(left, top); c.scale(k, k)
        fun ball(y: Float, halo: Paint, body: Paint, alpha: Float) {
            if (y >= 289f) return
            c.save(); c.translate(0f, y)
            halo.alpha = (alpha * 255).toInt(); body.alpha = ((.22f + .78f * alpha) * 255).toInt()
            c.drawCircle(150f, 170f, 110f, halo); c.drawCircle(150f, 170f, 54f, body)
            c.restore()
        }
        ball(moonY, moonGlow, moon, clear); ball(sunY, sunGlow, sun, 1f)
        c.drawPath(ridge, ground); c.drawPath(shade, cold)
        warm.alpha = (light1 * 255).toInt(); c.drawPath(shade, warm); c.drawPath(bright, light)
        c.restore()
    }

    companion object { const val GROUND = 0xFF211B52 }
}

/** 첫 화면의 배치. 위에 이름과 설정, 가운데에 누르는 해나 달, 능선 아래에 상태와 알림을 둔다. 알림이 길면 그림이 위로 물러난다. */
@SuppressLint("ViewConstructor")
class HomeView(context: Context, val bar: View, val orb: View, val foot: View) : ViewGroup(context) {
    val sky = SkyView(context)
    var insetTop = 0; var insetBottom = 0
    private val d = resources.displayMetrics.density

    init { addView(sky); addView(orb); addView(foot); addView(bar) }

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws); val h = MeasureSpec.getSize(hs)
        fun exact(n: Int) = MeasureSpec.makeMeasureSpec(n, MeasureSpec.EXACTLY)
        fun upTo(n: Int) = MeasureSpec.makeMeasureSpec(n, MeasureSpec.AT_MOST)
        sky.measure(exact(w), exact(h))
        bar.measure(exact(w), upTo(h))
        foot.measure(exact(min(w, (440 * d).toInt())), upTo(((h - insetTop - insetBottom) * .58f).toInt()))
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l; val h = b - t
        sky.layout(0, 0, w, h)
        bar.layout(0, insetTop, w, insetTop + bar.measuredHeight)
        val room = maxOf(foot.measuredHeight + 40 * d, h * .2f)
        val ridge = h - insetBottom - room
        sky.place(min(w / 300f, maxOf(.2f, (ridge - bar.bottom) / 340f)), ridge)
        val x = (w - foot.measuredWidth) / 2; val y = (ridge + 24 * d).toInt()
        foot.layout(x, y, x + foot.measuredWidth, y + foot.measuredHeight)
        val o = (sky.orbR * 1.15f).toInt()
        orb.measure(MeasureSpec.makeMeasureSpec(o * 2, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(o * 2, MeasureSpec.EXACTLY))
        orb.layout(sky.orbX.toInt() - o, sky.orbY.toInt() - o, sky.orbX.toInt() + o, sky.orbY.toInt() + o)
    }
}
