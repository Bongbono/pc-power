package app.pcpower

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.text.SpannableString
import android.text.format.DateFormat
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RemoteViews
import android.widget.ScrollView
import android.widget.TextView
import app.pcpower.core.Link
import app.pcpower.core.Refused
import app.pcpower.core.RelaySilent
import app.pcpower.core.Status
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import kotlin.concurrent.thread
import org.json.JSONObject

/** 홈 화면 위젯. 한 번 누르면 바로 켜거나 끄고, 진행과 결과를 보여 준 뒤 원래 모습으로 돌아온다. */
object Widgets {
    /** 위젯의 종류. ALL에는 모든 PC가 한 줄씩 나온다. */
    enum class Kind(val provider: Class<out PcWidget>) { SMALL(SmallWidget::class.java), WIDE(WideWidget::class.java), ALL(AllWidget::class.java) }
    /** 마지막으로 본 상태와 그 시각. why가 있으면 마지막 일이 실패한 이유이고 tried는 그 일(on, off)이다. 앱이 꺼져도 남는다. */
    class Seen(val on: Boolean?, val at: Long, val why: String = "", val tried: String = "") {
        fun toJson() = JSONObject().put("on", on).put("at", at).put("why", why).put("tried", tried).toString()
        companion object {
            fun of(text: String?) = text?.let(::JSONObject)?.let { Seen(if (it.has("on")) it.getBoolean("on") else null, it.getLong("at"), it.getString("why"), it.optString("tried")) } ?: Seen(null, 0)
        }
    }
    /** 장면마다 배치가 따로 있고, 장면이 바뀌면 움직인다(widgets.py). REST는 멈춰 있는 해나 달이다. */
    enum class Scene { REST, UP, RISEN, DOWN, SET }
    /** 누른 일이 진행 중이면 그 글, 끝났으면 몇 초 동안 보여 줄 결과(done). PC가 꺼지기를 세는 중이면 남은 초(left). bad면 안 된 것이다. */
    private class Doing(val text: String, val done: Boolean = false, val left: Int = 0, val short: String = text, val scene: Scene = Scene.REST, val bad: Boolean = false)
    private val doing = ConcurrentHashMap<String, Doing>()

    /** 결과를 보여 주는 시간, 상태를 다시 보는 간격, 켜지거나 꺼지기를 기다리는 시간. 시험할 때만 줄인다. */
    internal var showMs = 3000L
    /** 해나 달이 다 움직이는 시간. 그 전에는 다음 장면으로 넘어가지 않는다. */
    internal var moveMs = 2200L
    internal var stepMs = 2500L
    internal var fastMs = 1000L
    internal var onMs = 100_000L
    internal var offMs = 75_000L

    fun ids(context: Context, kind: Kind): IntArray = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, kind.provider))

    // ---- 그리기 ----

    /** 위젯은 앱이 꺼져 있을 때 눌리므로 서비스를 바로 켠다. 방송 수신기는 앞의 일이 끝나야 다음 것을 받아서 쓰지 않는다. */
    private fun press(context: Context, pc: String, what: String): PendingIntent =
        PendingIntent.getForegroundService(context, (pc + what).hashCode(), WidgetService.intent(context, pc, what), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private const val EDIT = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    private fun open(context: Context, number: Int, intent: Intent) = PendingIntent.getActivity(context, number, intent, EDIT)

    fun view(context: Context, store: Store, id: Int, kind: Kind): RemoteViews {
        val (w, h) = size(context, id)
        if (kind == Kind.ALL) return all(context, store, h)
        val link = store.widget(id)?.let(store::link)
        val name = if (kind == Kind.WIDE) "row" else if (h in 1..73) "small_tiny" else if (h in 74..107) "small_low" else "small"
        return if (link == null) empty(context, name, L("PC 고르기"), open(context, id, Intent(context, WidgetActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))) else one(context, store, link, name, w)
    }

    private fun layout(context: Context, name: String, scene: Scene): RemoteViews = RemoteViews(context.packageName, LAYOUTS.getValue(name)[scene.ordinal])

    private fun empty(context: Context, name: String, title: String, press: PendingIntent) = layout(context, name, Scene.REST).apply {
        setImageViewResource(R.id.sky, R.drawable.w_night); setImageViewResource(R.id.orb, R.drawable.w_moon)
        setTextViewText(R.id.name, title); setTextViewText(R.id.state, L("누르세요"))
        if (name == "row" || name == "line") setViewVisibility(R.id.pill, View.GONE)
        setOnClickPendingIntent(android.R.id.background, press)
    }

    /** 모든 PC를 장소 차례로 한 줄씩. 칸이 모자라면 줄을 조금 낮추고, 그래도 모자라면 몇 대가 더 있는지 적는다. */
    private fun all(context: Context, store: Store, h: Int): RemoteViews {
        val v = RemoteViews(context.packageName, R.layout.widget_all); v.removeAllViews(R.id.list)
        // 안드로이드 12부터는 있던 줄을 이어 쓰게 해서, 글만 바뀌었을 때 다시 움직이지 않는다.
        fun put(row: RemoteViews, key: String) { if (Build.VERSION.SDK_INT >= 31) v.addStableView(R.id.list, row, key.hashCode()) else v.addView(R.id.list, row) }
        val links = store.places().flatten()
        if (links.isEmpty()) return v.also { put(empty(context, "line", L("PC 연결하기"), open(context, 0, Intent(context, MainActivity::class.java))), "") }
        val low = if (Build.VERSION.SDK_INT >= 31) 54 else 74
        fun fits(n: Int, extra: Int) = h == 0 || n * low + (n - 1) * 8 + extra <= h
        val count = if (fits(links.size, 0)) links.size else maxOf(1, (links.size - 1 downTo 1).firstOrNull { fits(it, 34) } ?: 1)
        val more = links.size - count
        val high = if (h == 0) 74 else ((h - (if (more > 0) 34 else 0) - (count - 1) * 8) / count).coerceIn(low, 74)
        links.take(count).forEachIndexed { i, l ->
            if (i > 0) put(RemoteViews(context.packageName, R.layout.widget_gap), "gap$i")
            put(one(context, store, l, "line", 0).apply { if (Build.VERSION.SDK_INT >= 31) setViewLayoutHeight(android.R.id.background, high.toFloat(), android.util.TypedValue.COMPLEX_UNIT_DIP) }, l.id)
        }
        if (more > 0) put(RemoteViews(context.packageName, R.layout.widget_more).apply {
            setTextViewText(R.id.name, L("{0}대 더 보기", more))
            setOnClickPendingIntent(R.id.name, open(context, 1, Intent(context, MainActivity::class.java).putExtra("page", "pcs")))
        }, "more")
        return v
    }

    /** PC 한 대. row와 line에는 켜거나 끄는 버튼이 따로 있고, 작은 위젯은 어디를 눌러도 된다. */
    private fun one(context: Context, store: Store, link: Link, name: String, w: Int): RemoteViews {
        val wide = name == "row" || name == "line"
        val now = doing[link.id]; val seen = store.widgetSeen(link.id); val failed = now == null && seen.why.isNotEmpty(); val free = now == null && !failed
        val v = layout(context, name, now?.scene ?: Scene.REST)
        if (now == null || now.scene == Scene.REST) {
            setSky(v, if (failed && seen.on == null) false else seen.on)
        }
        v.setTextViewText(R.id.name, link.name)
        val said = when {
            now != null && now.left > 0 -> if (wide || w == 0 || w >= 70) L("{0}초 뒤 꺼져요", now.left) else L("{0}초 뒤", now.left)
            now != null -> if (wide) now.text else now.short
            failed -> bad(seen.tried)
            else -> when (seen.on) { true -> L("켜짐"); false -> L("꺼짐"); null -> L("눌러서 확인") }
        }
        val place = if (wide && free && seen.on != null && link.place.name.isNotEmpty() && store.places().size > 1) link.place.name + " · " else ""
        v.setTextViewText(R.id.state, if (failed || now?.bad == true) SpannableString(said).apply { setSpan(ForegroundColorSpan(0xFFFFC58A.toInt()), 0, length, 0) }
            else place + said + if (name == "row" && free && seen.on != null) " · " + time(context, seen.at) + " ↻" else "")
        val back = android.R.id.background
        if (wide) {
            v.setViewVisibility(R.id.pill, if (free && seen.on != null) View.VISIBLE else View.GONE)
            v.setTextViewText(R.id.pill_text, if (seen.on == true) L("끄기#동작") else L("켜기"))
            v.setOnClickPendingIntent(R.id.pill, press(context, link.id, if (seen.on == true) "off" else "on"))
        }
        when {
            failed -> v.setOnClickPendingIntent(back, open(context, link.id.hashCode(), Intent(context, MainActivity::class.java).putExtra("widget", link.id)))
            // 끝날 때까지는 눌러도 무시한다. 하던 중에 앱이 꺼져 이 모습이 남았으면 다시 확인하게 된다.
            !free || wide -> v.setOnClickPendingIntent(back, press(context, link.id, "look"))
            // 위젯에 보이는 상태의 반대로 한다. 상태를 모르면 먼저 확인만 한다.
            else -> v.setOnClickPendingIntent(back, press(context, link.id, when (seen.on) { true -> "off"; false -> "on"; null -> "look" }))
        }
        return v
    }

    private fun setSky(v: RemoteViews, on: Boolean?) {
        v.setImageViewResource(R.id.sky, if (on == true) R.drawable.w_day else R.drawable.w_night)
        v.setImageViewResource(R.id.orb, when (on) { true -> R.drawable.w_sun; false -> R.drawable.w_moon; null -> R.drawable.w_unknown })
    }

    private fun bad(tried: String) = when (tried) { "on" -> L("안 켜졌어요"); "off" -> L("안 꺼졌어요"); else -> L("실패했어요") }

    private val LAYOUTS = mapOf(
        "small" to intArrayOf(R.layout.widget_small_rest, R.layout.widget_small_up, R.layout.widget_small_risen, R.layout.widget_small_down, R.layout.widget_small_set),
        "small_low" to intArrayOf(R.layout.widget_small_low_rest, R.layout.widget_small_low_up, R.layout.widget_small_low_risen, R.layout.widget_small_low_down, R.layout.widget_small_low_set),
        "small_tiny" to intArrayOf(R.layout.widget_small_tiny_rest, R.layout.widget_small_tiny_up, R.layout.widget_small_tiny_risen, R.layout.widget_small_tiny_down, R.layout.widget_small_tiny_set),
        "row" to intArrayOf(R.layout.widget_row_rest, R.layout.widget_row_up, R.layout.widget_row_risen, R.layout.widget_row_down, R.layout.widget_row_set),
        "line" to intArrayOf(R.layout.widget_line_rest, R.layout.widget_line_up, R.layout.widget_line_risen, R.layout.widget_line_down, R.layout.widget_line_set))

    /** 지금 화면 방향에서 위젯의 폭과 높이(dp). 알 수 없으면 0 */
    private fun size(context: Context, id: Int): Pair<Int, Int> {
        val o = AppWidgetManager.getInstance(context).getAppWidgetOptions(id) ?: return 0 to 0
        val tall = context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        return o.getInt(if (tall) AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH) to o.getInt(if (tall) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
    }

    /** 오전, 오후를 붙이면 길어서 숫자만 적는다. */
    private fun time(context: Context, at: Long) = DateFormat.format(if (DateFormat.is24HourFormat(context)) "H:mm" else "h:mm", at)

    fun paint(context: Context, store: Store = Store(context)) {
        val m = AppWidgetManager.getInstance(context)
        for (kind in Kind.entries) for (id in ids(context, kind)) m.updateAppWidget(id, view(context, store, id, kind))
    }

    // ---- 누른 일 ----

    private class Failed(val why: String) : Exception()

    /** 위젯에서 누른 일(look, on, off)을 끝까지 한다. 네트워크를 쓰므로 뒤에서 부른다. 이미 하고 있는 일이 있으면 무시한다. */
    fun act(context: Context, pc: String, what: String) {
        val store = Store(context); val link = store.link(pc) ?: return paint(context, store)
        if (doing.putIfAbsent(pc, if (what == "on") Doing(L("켜는 중"), scene = Scene.UP) else Doing(L("확인 중"))) != null) return
        try {
            paint(context, store)
            val begun = System.currentTimeMillis()
            fun show(result: Doing) {
                if (doing[pc]?.scene.let { it != null && it != Scene.REST }) Thread.sleep(maxOf(0, moveMs - (System.currentTimeMillis() - begun)))
                doing[pc] = result; paint(context, store); Thread.sleep(showMs)
            }
            try {
                when (what) { "on" -> show(on(context, store, link)); "off" -> show(off(context, store, link)); else -> see(store, pc, look(context, store, link)) }
            } catch (e: Failed) {
                val on = store.widgetSeen(pc).on
                // 켜거나 끄는 모습이었으면 제자리로 돌아간다.
                if (doing[pc]?.scene.let { it == Scene.UP || it == Scene.DOWN }) show(Doing(bad(what), true, scene = if (on == true) Scene.RISEN else Scene.SET, bad = true))
                store.widgetSeen(pc, Seen(on, System.currentTimeMillis(), e.why, what))
            }
        } finally { doing.remove(pc); paint(context, store) }
    }

    /** 스스로 상태를 볼 때. 알 수 없으면 있던 모습을 그대로 둔다. */
    fun quietLook(context: Context, pc: String) {
        val store = Store(context); val link = store.link(pc) ?: return
        val on = try { look(context, store, link) } catch (e: Failed) { return }
        if (!doing.containsKey(pc)) { see(store, pc, on); paint(context, store) }
    }

    private fun see(store: Store, pc: String, on: Boolean) = store.widgetSeen(pc, Seen(on, System.currentTimeMillis()))

    /** 켜져 있는지. 알 수 없으면 이유와 함께 [Failed] */
    private fun look(context: Context, store: Store, link: Link): Boolean = status(context, store, link)?.on ?: false

    /**
     * 집에서 PC가 답하지 않으면 null이다. 다른 와이파이에 있을 수도 있으므로, 집에 두는 폰이 있으면 그 폰의 답이 있어야 한다.
     * 방금까지 PC와 바로 통했으면(near) 집 안이 확실하므로 그 답이 없어도 된다.
     */
    private fun status(context: Context, store: Store, link: Link, near: Boolean = false, going: Boolean = false, until: Long = 0): Status? = tried {
        val r = Net.remote(context, store, link.id); r.until = until
        val s = r.status(!(near && going)) // 꺼지는 PC와 바로 통하던 중이면 다른 길로 묻느라 기다리지 않는다.
        if (s == null && Net.lan(context) == null) throw Failed(L("집 와이파이에 연결되어 있지 않아요"))
        if (s == null && !near && link.relays.isNotEmpty()) throw r.silent ?: RelaySilent(null)
        s?.mode?.let { m -> store.edit(link.id) { if (it.pendingMode == null) it.copy(mode = m) else it } }
        s
    }

    private fun <T> tried(work: () -> T): T = try { work() } catch (e: RelaySilent) { throw Failed(L("집에 두는 폰이 응답하지 않아요")) }
        catch (e: IOException) { throw Failed(e.message?.let { L(it) } ?: L("인터넷 연결을 확인해 주세요.")) }
        catch (e: Refused) { throw Failed(when (e.reason) {
            "not_paired" -> if (e.far) L("집 와이파이에서, PC가 켜져 있을 때 이 앱을 한 번 열어 주세요.") else L("PC와 다시 연결해야 해요")
            "late" -> L("연결이 늦어서 보내지 않았어요. 다시 눌러 주세요.")
            "no_hibernate" -> L("이 PC는 최대 절전이 꺼져 있어요. PC 프로그램에서 최대 절전을 골라 켜 주세요.")
            "pc_unreachable" -> L("PC가 꺼져 있거나 프로그램이 실행되고 있지 않아요.")
            else -> L("PC가 요청을 거절했어요.")
        }) }

    /** 켜기 신호는 켜져 있는 PC에 아무 일도 하지 않으므로, 기다리지 않게 확인과 함께 보낸다. */
    private fun on(context: Context, store: Store, link: Link): Doing {
        val begun = System.currentTimeMillis()
        val wake = FutureTask { Net.remote(context, store, link.id).wake() }.also { thread { it.run() } }
        if (try { look(context, store, link) } catch (e: Failed) { false }) {
            see(store, link.id, true)
            // 답이 늦게 왔으면 그 사이에 방금 보낸 신호로 켜진 것일 수 있다.
            return if (System.currentTimeMillis() - begun < 2500) Doing(L("이미 켜져 있어요"), true, short = L("이미 켜짐"), scene = Scene.RISEN) else { Net.woke(context, store, link.id); Doing(L("켜졌어요"), true, scene = Scene.RISEN) }
        }
        tried { try { wake.get() } catch (e: ExecutionException) { throw e.cause!! } }
        val until = System.currentTimeMillis() + onMs
        while (true) {
            // 켜지는 동안에는 연결이 잠깐 안 될 수 있어, 시간이 다 될 때까지는 다시 본다.
            val on = try { look(context, store, link) } catch (e: Failed) { if (System.currentTimeMillis() > until) throw e; false }
            if (on) { see(store, link.id, true); Net.woke(context, store, link.id); return Doing(L("켜졌어요"), true, scene = Scene.RISEN) }
            if (System.currentTimeMillis() > until) { see(store, link.id, false); throw Failed(L("아직 켜지지 않았어요. PC 프로그램의 설정에서 '정상 작동 테스트'를 해 주세요.")) }
            Thread.sleep(stepMs)
        }
    }

    private fun off(context: Context, store: Store, link: Link): Doing {
        // 누른 지 한참 지나서 꺼지면 안 된다. 이때까지 끄라고 전하지 못하면 그만둔다.
        val hurry = System.currentTimeMillis() + SOON
        val before = status(context, store, link, until = hurry)
        if (before?.on != true) { see(store, link.id, false); return Doing(L("이미 꺼져 있어요"), true, short = L("이미 꺼짐")) }
        doing[link.id] = Doing(L("끄는 중"), scene = Scene.DOWN); paint(context, store)
        val mode = store.link(link.id)?.mode ?: link.mode
        // 보냈는데 답만 받지 못했으면 꺼지는지 지켜본다.
        tried { try { Net.remote(context, store, link.id).also { it.until = hurry }.send("/do/${mode.id}") } catch (e: RelaySilent) { if (!e.sent) throw e } }
        val until = System.currentTimeMillis() + offMs
        // PC는 취소했다는 것을 2분 동안 알려 주므로, 지난번 것과 이번 것을 가린다.
        var canceled = before.canceled; var awake = before.awake; var gone = 0
        // 꺼지기 시작하는 시각과, PC가 이제 꺼진다고 알려 왔는지. 옛 PC 프로그램은 알려 주지 않는다.
        var offAt = 0L; var going = false
        while (true) {
            val left = ((offAt - System.currentTimeMillis() + 999) / 1000).toInt()
            if (doing[link.id]?.left != maxOf(left, 0)) { doing[link.id] = Doing(L("끄는 중"), left = maxOf(left, 0), scene = Scene.DOWN); paint(context, store) }
            Thread.sleep(if (gone > 0) stepMs else fastMs)
            val s = try { status(context, store, link, !before.viaRelay, going, System.currentTimeMillis() + SOON) } catch (e: Failed) { if (System.currentTimeMillis() > until) throw e; continue }
            if (s?.on == true) {
                gone = 0
                if (s.canceled && !canceled) { see(store, link.id, true); return Doing(L("취소했어요"), true, scene = Scene.RISEN) }
                if (s.awake && !awake) { see(store, link.id, true); throw Failed(L("다른 프로그램이 막아서 PC가 절전에 들어가지 못했어요. PC 화면에서 '해결하기'를 눌러 주세요.")) }
                canceled = s.canceled; awake = s.awake
                if (s.left >= 0) offAt = System.currentTimeMillis() + s.left * 1000L
                if (s.left == 0) going = true
            // 한 번 답하지 않은 것만으로 꺼졌다고 하지 않는다. 이제 꺼진다고 알려 왔으면 한 번으로 충분하다.
            } else if (++gone == 2 || going) { see(store, link.id, false); return Doing(L("꺼졌어요"), true, scene = Scene.SET) }
            if (System.currentTimeMillis() > until) { see(store, link.id, true); throw Failed(L("PC가 아직 켜져 있어요. 저장하지 않은 작업이 있는지 확인해 주세요.")) }
        }
    }

    /** 앱 화면에서 본 상태를 위젯에도 적는다. */
    fun seen(context: Context, store: Store, pc: String, on: Boolean?) {
        if (on == null || doing.containsKey(pc)) return
        val s = store.widgetSeen(pc)
        if (s.on == on && s.why.isEmpty() && System.currentTimeMillis() - s.at < 60_000) return
        see(store, pc, on)
        if (Kind.entries.any { ids(context, it).isNotEmpty() }) paint(context, store)
    }

    /** 실패한 이유를 앱에서 보여 줄 때 부른다. 위젯은 원래 모습으로 돌아온다. */
    fun takeWhy(context: Context, store: Store, pc: String): String {
        val s = store.widgetSeen(pc)
        store.widgetSeen(pc, Seen(s.on, s.at)); paint(context, store)
        return s.why
    }
}

abstract class PcWidget : AppWidgetProvider() {
    /** 위젯을 놓았을 때와 30분마다 */
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val store = Store(context)
        Words.use(context, store.language)
        Widgets.paint(context, store)
        val done = goAsync()
        val pcs = if (this is AllWidget) store.links.map { it.id } else ids.toList().mapNotNull { store.widget(it) }
        thread { try { pcs.toSet().filter { store.widgetSeen(it).why.isEmpty() }.forEach { Widgets.quietLook(context, it) } } finally { done?.finish() } }
    }
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        val store = Store(context)
        Words.use(context, store.language)
        manager.updateAppWidget(id, Widgets.view(context, store, id, Widgets.Kind.entries.first { it.provider == javaClass }))
    }
    override fun onDeleted(context: Context, ids: IntArray) { val store = Store(context); ids.forEach { store.widget(it, null) } }
}
class SmallWidget : PcWidget()
class WideWidget : PcWidget()
class AllWidget : PcWidget()

/** 위젯을 눌렀을 때 결과가 나올 때까지(길면 2분쯤) 앱이 멈추지 않게 붙잡는다. */
class WidgetService : Service() {
    private var left = 0
    private lateinit var awake: PowerManager.WakeLock

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        Words.use(this, Store(this).language)
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("widget", L("위젯"), NotificationManager.IMPORTANCE_LOW))
        awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pcpower:widget").apply { acquire(150_000) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = Notification.Builder(this, "widget").setSmallIcon(R.drawable.ic_note).setContentTitle(L("위젯에서 누른 일을 하고 있어요")).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(8, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE) else startForeground(8, n)
        val pc = intent?.getStringExtra("pc"); val what = intent?.action
        left++
        thread {
            try { if (pc != null && what != null) Widgets.act(applicationContext, pc, what) }
            finally { android.os.Handler(mainLooper).post { if (--left == 0) stopSelf() } }
        }
        return START_NOT_STICKY
    }

    /** 안드로이드가 정한 3분이 지나면 멈춰야 한다. */
    override fun onTimeout(startId: Int) = stopSelf()
    override fun onDestroy() { if (awake.isHeld) awake.release(); super.onDestroy() }

    companion object { fun intent(context: Context, pc: String, what: String): Intent = Intent(context, WidgetService::class.java).setAction(what).putExtra("pc", pc) }
}

/** 위젯을 놓을 때 어느 PC인지 고르는 화면. 한 대뿐이면 묻지 않는다. */
class WidgetActivity : Activity() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        val s = Store(base)
        Words.use(base, s.language)
        Words.night(base.resources.configuration, s.theme)?.let(::applyOverrideConfiguration)
    }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        setResult(RESULT_CANCELED, result)
        val store = Store(this); val links = store.links
        fun pick(link: Link) {
            store.widget(id, link.id)
            Widgets.paint(this, store)
            startForegroundService(WidgetService.intent(this, link.id, "look"))
            setResult(RESULT_OK, result); finish()
        }
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()
        if (links.size == 1) return pick(links[0])
        val d = resources.displayMetrics.density; fun dp(n: Int) = (n * d).toInt()
        fun gap(top: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }
        val bold = android.graphics.Typeface.create(resources.getFont(R.font.pretendard), android.graphics.Typeface.BOLD)
        fun text(size: Float, color: Int, say: String) = TextView(this).apply { textSize = size; setTextColor(getColor(color)); typeface = bold; text = say }
        fun button(say: String, chosen: Boolean, click: () -> Unit) = Button(this).apply {
            isAllCaps = false; textSize = 17f; typeface = bold; text = say; stateListAnimator = null; minHeight = dp(56); gravity = Gravity.CENTER_VERTICAL or Gravity.START; setPadding(dp(20), dp(8), dp(20), dp(8)); setOnClickListener { click() }
            setTextColor(getColor(if (chosen) R.color.on_accent else R.color.ink))
            background = RippleDrawable(ColorStateList.valueOf(0x33808080), GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(getColor(if (chosen) R.color.accent else R.color.card)); if (!chosen) setStroke(dp(1), getColor(R.color.line)) }, null)
        }
        setContentView(ScrollView(this).apply { addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; dp(24).let { setPadding(it, it, it, it) }
            addView(text(24f, R.color.ink, if (links.isEmpty()) L("먼저 앱에서 PC를 연결해 주세요") else L("어떤 PC를 켜고 끌까요?")))
            val places = store.places(); val now = store.widget(id) // 길게 눌러 바꿀 때는 지금 고른 PC를 진하게 보여 준다.
            for (place in places) {
                if (places.size > 1) addView(text(14f, R.color.sub, place[0].place.name), gap(24)) else addView(View(context), LinearLayout.LayoutParams(1, dp(12)))
                for (l in place) addView(button(l.name, l.id == now) { pick(l) }, gap(10))
            }
            if (links.isEmpty()) addView(button(L("앱 열기"), true) { startActivity(Intent(context, MainActivity::class.java)); finish() }, gap(20))
        }) })
    }
}
