package app.pcpower

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.Toast
import app.pcpower.core.By
import app.pcpower.core.Diary
import app.pcpower.core.Event
import app.pcpower.core.Link
import app.pcpower.core.Refused
import app.pcpower.core.RelayClient
import app.pcpower.core.Watch
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 한 PC의 사용 이력. 집에 두는 폰이면 이 폰 안에서, 아니면 집에 두는 폰에 물어서 읽는다. 네트워크를 쓰므로 뒤에서 부른다. */
class History(private val context: Context, private val store: Store, private val link: Link) {
    private val here = store.role == Role.HOME

    /** 최근 30일. 집에 두는 폰이 없으면 PC가 켜져 있을 때 PC에서 바로 읽는다. */
    fun list(): List<Event> = Diary.read(ask("/diary").getJSONArray("list")).sortedByDescending { it.at }
    fun clear() { ask("/diary/clear") }

    private fun ask(path: String): JSONObject = when {
        here -> watch(context).serve(link.id, path)
        link.relays.isNotEmpty() -> known(K("집에 두는 폰의 앱을 먼저 업데이트해 주세요.")) { RelayClient(link.relays, link.room).ask(path, "") }
        else -> known(K("PC 프로그램을 먼저 업데이트해 주세요.")) { Net.remote(context, store, link.id).askDirect(path, "") } ?: throw IOException(K("PC를 켜고 같은 와이파이에서 열면 볼 수 있어요."))
    }
    /** v1.0.2까지는 이력을 모른다. */
    private fun <T> known(old: String, work: () -> T): T = try { work() } catch (e: Refused) { throw if (e.reason == "not_found") IOException(old) else e }

    companion object {
        @Volatile private var eye: Watch? = null
        /** 이 폰이 집에 두는 폰일 때 적어 두는 이력. 화면과 [RelayService]가 함께 쓴다. */
        @Synchronized fun watch(context: Context): Watch = eye ?: context.applicationContext.let { app ->
            val store = Store(app); val file = app.getSharedPreferences("diary", Context.MODE_PRIVATE)
            Watch(store::link, { Net.remote(app, store, it) }, Diary({ file.getString("all", null) }, { file.edit().putString("all", it).apply() }))
        }.also { eye = it }
        /** 시험할 때 저장된 값을 다시 읽게 한다. */
        @Synchronized internal fun forget() { eye = null }
    }
}

/** 사용 이력 화면. 화면의 부품은 [MainActivity]의 것을 함께 쓴다. */
internal class HistoryPage(private val a: MainActivity, private val store: Store) {
    private fun dp(v: Int) = a.dp(v)

    fun show(link: Link) {
        a.title.text = L("사용 이력"); a.state.visibility = View.GONE; a.note.text = L("{0}, 최근 30일", link.name)
        val history = History(a.applicationContext, store, link)
        val wait = a.text(16f, R.color.sub).apply { text = L("확인하는 중"); gravity = Gravity.CENTER; minHeight = dp(120) }
        a.body.addView(wait)
        a.background({ history.list() }, { e -> wait.text = a.whole(a.why(e).second) }) { all ->
            a.body.removeView(wait)
            val version = store.link(link.id)?.version ?: link.version
            if (version.isNotEmpty() && Net.older(version, "1.1.0")) a.body.addView(a.text(14f, R.color.sub).apply { text = a.whole(L("PC의 WakeRidge를 업데이트하면 누가 켜고 껐는지 볼 수 있어요.")) }, a.gap(0))
            if (all.isEmpty()) a.body.addView(a.text(16f, R.color.sub).apply { text = L("아직 기록이 없어요."); gravity = Gravity.CENTER; minHeight = dp(120) })
            for ((day, some) in all.groupBy { day(it.at) }) a.group(day).let { g -> some.forEach { line(g, it) } }
            a.body.addView(a.text(14f, R.color.sub).apply { text = a.whole(L("우리 집 기기에만 저장하고, 연결된 폰에서만 보여요.")); gravity = Gravity.CENTER }, a.gap(24))
            if (all.isNotEmpty()) a.body.addView(a.small(L("이력 지우기"), R.color.power_off) {
                a.confirm(L("{0}의 사용 이력을 모두 지울까요?", link.name), L("지우기")) { a.background({ history.clear() }, { e -> Toast.makeText(a, a.why(e).second, Toast.LENGTH_LONG).show() }) { a.show() } }
            }, a.gap(12))
        }
    }

    private fun line(group: LinearLayout, e: Event) {
        a.line(group)
        val bad = e.why.isNotEmpty() && e.why != "canceled"
        group.addView(LinearLayout(a).apply {
            setPadding(dp(18), dp(14), dp(18), dp(14)); isFocusable = true
            addView(a.text(14f, R.color.sub).apply { text = at(e.at).toLocalTime().format(form("a h:mm", "h:mm a")) }, LinearLayout.LayoutParams(dp(78), WRAP_CONTENT).apply { topMargin = dp(2) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(a.text(16f, if (bad) R.color.power_off else R.color.ink, bad).apply { text = did(e) })
                if (bad) addView(a.text(14f, R.color.sub).apply { text = a.whole(reason(e.why)) }, a.gap(2))
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(a.text(14f, R.color.sub).apply { text = who(e.by); gravity = Gravity.END; maxWidth = dp(130) }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(12); topMargin = dp(2) })
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun form(ko: String, en: String) = DateTimeFormatter.ofPattern(if (Words.now == "ko") ko else en, if (Words.now == "ko") Locale.KOREAN else Locale.ENGLISH)
    private fun at(t: Long) = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault())
    private fun day(t: Long): String = at(t).toLocalDate().let { d -> val today = LocalDate.now(); if (d == today) L("오늘") else if (d == today.minusDays(1)) L("어제") else d.format(form("M월 d일 EEEE", "EEEE, MMMM d")) }
    private fun act(a: String) = when (a) { "on" -> L("켜기"); "sleep" -> L("절전"); "hibernate" -> L("최대 절전"); "shutdown" -> L("완전히 끄기"); else -> L("다시 시작") }

    /** 되지 않은 이유 */
    private fun reason(w: String) = when (w) {
        "wifi" -> L("집에 두는 폰이 와이파이에 연결되어 있지 않았어요")
        "none" -> L("PC에 랜선이 꽂혀 있지 않아요")
        "apart" -> L("PC와 집에 두는 폰의 네트워크가 달라요")
        "refused" -> L("PC와 다시 연결해야 해요")
        "blocked" -> L("다른 프로그램이 절전을 막았어요")
        else -> L("PC가 응답하지 않았어요")
    }

    private fun who(b: By) = when (b.kind) { "phone" -> b.name.ifEmpty { L("폰") }; "pc" -> b.name.ifEmpty { L("다른 PC") }; "ai" -> b.name.ifEmpty { "AI" }; else -> L("PC에서 직접") }

    private fun did(e: Event) = when {
        e.why.isEmpty() -> when (e.what) { "on" -> L("켜짐"); "sleep" -> L("절전"); "hibernate" -> L("최대 절전"); "restart" -> L("다시 시작"); else -> L("꺼짐") }
        e.why == "canceled" -> L("{0} 취소", act(e.what)); else -> L("{0} 실패", act(e.what))
    }
}
