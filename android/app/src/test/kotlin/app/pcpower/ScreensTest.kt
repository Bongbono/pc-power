package app.pcpower

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.view.View
import android.widget.TextView
import app.pcpower.core.Link
import app.pcpower.core.Mode
import app.pcpower.Widgets.Kind.*
import app.pcpower.Widgets.Scene.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** 화면을 그려 build/screens 에 저장하고, 화면마다 꼭 있어야 할 글을 확인한다. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ko-w393dp-h800dp-xhdpi")
class ScreensTest {
    private val store by lazy { Store(RuntimeEnvironment.getApplication()) }
    private val link = Link("192.168.0.10", 47110, "d", "00".repeat(32), "pc", "거실 PC", listOf("02fc00000001"), "11".repeat(32), "서랍 폰", listOf("http://127.0.0.1:1"), relayId = "h")

    @Before fun clean() { store.links.forEach { store.remove(it.id) }; store.role = null; store.relay = false; store.paused = false; store.language = "auto"; store.fresh = emptySet(); store.seen = "1.1.1"; store.agreed = true; store.last = null; store.theme = "auto"; store.ai = null; store.expiry = -1; store.expiryLater = false; store.loggedIn = false; Ais.forget(); listOf("diary").forEach { RuntimeEnvironment.getApplication().getSharedPreferences(it, 0).edit().clear().commit() }; History.forget(); relay(RelayService.State.STARTING) }

    private fun relay(state: RelayService.State, detail: String = "", since: Long = 0) {
        RelayService::class.java.getDeclaredField("status").run { isAccessible = true; set(null, state to detail) }
        RelayService::class.java.getDeclaredField("waitingSince").run { isAccessible = true; setLong(null, since) }
    }

    private fun texts(v: View): List<String> = when {
        v.visibility != View.VISIBLE -> emptyList()
        v is TextView -> listOf(v.text.toString().replace("\u2060", ""))
        v is android.view.ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun shoot(name: String, intent: Intent = Intent(Intent.ACTION_MAIN), before: (MainActivity) -> Unit = {}): String {
        val a = Robolectric.buildActivity(MainActivity::class.java, intent).create().start().resume().visible().get()
        before(a)
        val v = a.window.decorView
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        v.measure(View.MeasureSpec.makeMeasureSpec(v.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(v.height, View.MeasureSpec.EXACTLY)); v.layout(0, 0, v.width, v.height)
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return texts(v).joinToString("\n")
    }

    private fun apply(a: MainActivity, on: Boolean, pc: String = "pc") {
        val c = MainActivity::class.java
        val live = c.getDeclaredMethod("live", String::class.java).run { isAccessible = true; invoke(a, pc) }
        c.getDeclaredMethod("apply", live.javaClass, app.pcpower.core.Status::class.java, Boolean::class.java)
            .run { isAccessible = true; invoke(a, live, app.pcpower.core.Status(on, Mode.SLEEP, false), true) }
    }

    private fun call(a: MainActivity, name: String, vararg args: Any?) { val m = MainActivity::class.java.declaredMethods.first { it.name.substringBefore("$") == name && it.parameterCount == args.size && !it.isSynthetic }; m.isAccessible = true; m.invoke(a, *args) }
    private fun put(a: MainActivity, name: String, value: Any?) = MainActivity::class.java.getDeclaredField(name).run { isAccessible = true; set(a, value) }
    private fun pc(id: String, name: String, used: Boolean = false) = app.pcpower.core.Found("192.0.2.1", 1, id, name, used = used)

    /** 처음에는 아무것도 묻지 않고 PC부터 찾는다. 못 찾으면 설치 안내, 그래도 안 되면 해 볼 것을 보여 준다. */
    @Test fun firstRun() {
        store.agreed = false
        var t = shoot("1-hello-first"); assertTrue(t, "안녕하세요" in t && "동의하고 시작" in t.lines() && "개인정보 처리방침" in t.lines())
        shoot("x") { press(it, "개인정보 처리방침"); assertFalse(store.agreed); press(it, "동의하고 시작"); assertTrue(store.agreed) }
        store.agreed = false // QR로 열어도 동의부터 받는다.
        t = shoot("x", Intent(Intent.ACTION_VIEW, android.net.Uri.parse("pcpower://start?pc=a&role=carry"))); assertTrue(t, "동의하고 시작" in t.lines())
        store.agreed = true
        t = shoot("1-hello"); assertTrue(t, "안녕하세요" in t && "시작" in t.lines() && "어떤 폰" !in t)
        t = shoot("2-find") { press(it, "시작") }; assertTrue(t, "PC를 찾고 있어요" in t && "PC에 아직 설치 안 했어요" in t)
        t = shoot("2-install") { press(it, "시작"); press(it, "PC에 아직 설치 안 했어요") }; assertTrue(t, "wakeridge.github.io" in t.lines() && "주소 복사하기" in t && "설치하면 저절로 찾아요" in t)
        t = shoot("2-copied") { press(it, "시작"); press(it, "PC에 아직 설치 안 했어요"); press(it, "주소 복사하기"); assertTrue("복사했어요" in texts(it.window.decorView)) }
        t = shoot("2-help") { press(it, "시작"); press(it, "PC에 아직 설치 안 했어요"); press(it, "설치했는데 연결이 안 돼요") }; assertTrue(t, "이렇게 해 보세요" in t && "그래도 안 되면 QR 찍기" in t && "다시 찾기" in t)
        shoot("x") { press(it, "시작"); press(it, "PC에 아직 설치 안 했어요"); @Suppress("DEPRECATION") it.onBackPressed(); assertTrue("안녕하세요" in texts(it.window.decorView)); assertFalse(it.isFinishing) }
        t = shoot("2-found") { press(it, "시작"); put(it, "found", listOf(pc("a", "DESKTOP-7K2"))); call(it, "foundPage") }; assertTrue(t, "PC를 찾았어요" in t && "DESKTOP-7K2" in t && "연결" in t.lines())
        t = shoot("2-found-two") { press(it, "시작"); put(it, "found", listOf(pc("a", "DESKTOP-7K2"), pc("b", "LIVING-PC"))); call(it, "foundPage") }; assertTrue(t, "PC가 2대 있어요" in t && t.lines().count { it == "연결" } == 2)
        t = shoot("2-use") { press(it, "시작"); call(it, "connectTo", pc("a", "거실 PC", true)) }; assertTrue(t, "이 폰을 어떻게 쓸까요?" in t && "거실 PC에 이미 연결된 폰이 있어요" in t && "들고 다닐 폰" in t && "집에 둘 폰" in t)
        t = shoot("2-allow") { press(it, "시작"); call(it, "connectTo", pc("a", "거실 PC")) }; assertFalse(t, "어떻게 쓸까요" in t); assertNull(store.role)
    }

    @Test fun afterFirstPc() {
        store.role = Role.CARRY; store.add(link.copy(relays = emptyList(), relayId = "", relayName = ""))
        var t = shoot("1-next") { put(it, "page", "next"); call(it, "show") }; assertTrue(t, "이제 집에서 켤 수 있어요" in t && "들고 다닐 폰" in t && "나중에 하기" in t)
        t = shoot("1-spare") { put(it, "page", "next"); call(it, "show"); press(it, "집에 둘 폰 연결하기") }; assertTrue(t, "집에 둘 폰의 카메라로 QR 찍기" in t)
        t = shoot("1-more") { press(it, "설정"); find(it, "PC 더 연결하기").performClick() }; assertTrue(t, "같은 집에 있는 PC" in t && "사무실, 부모님 댁" in t && "그곳에 둘 안 쓰는 폰 한 대 연결하기" in t)
    }

    /** 왼쪽 위 이름을 누르면 장소별로 모든 PC가 나오고, 고르면 바로 바뀐다. */
    @Test fun manyPcs() {
        store.role = Role.CARRY; three()
        var t = shoot("6-many") { apply(it, false) }; assertTrue(t, "거실 PC · 우리 집  ▾" in t)
        t = shoot("6-pcs") { press(it, "거실 PC · 우리 집  ▾"); apply(it, false); apply(it, true, "b"); apply(it, true, "c") }
        assertTrue(t, "어떤 PC를 볼까요?" in t && "사무실" in t.lines() && t.lines().count { it == "켜져 있어요" } == 2 && t.lines().count { it == "꺼져 있어요" } == 1)
        t = shoot("6-office") { press(it, "거실 PC · 우리 집  ▾"); find(it, "회사 PC").performClick() }; assertTrue(t, "회사 PC · 사무실  ▾" in t); assertEquals("c", store.last)
    }
    private fun three() { store.add(link.copy(placeId = "h", place = app.pcpower.core.Named("우리 집"))); store.add(link.copy(id = "b", name = "작업실 PC", placeId = "h", place = app.pcpower.core.Named("우리 집"))); store.add(link.copy(id = "c", name = "회사 PC", placeId = "o", place = app.pcpower.core.Named("사무실"), relayId = "h2", relays = listOf("http://127.0.0.1:2"))) }

    /** 집에 두는 폰의 배터리가 적거나 PC에 랜선이 없으면 알려 준다. */
    @Test fun batteryAndCable() {
        store.role = Role.CARRY; store.add(link.copy(battery = 15, charging = false, cable = "none"))
        val t = shoot("9-battery") { apply(it, false) }; assertTrue(t, "집에 두는 폰의 배터리가 15%예요" in t)
        assertFalse("배터리" in shoot("x") { store.edit("pc") { l -> l.copy(charging = true) }; apply(it, false) })
        fun said() = org.robolectric.Shadows.shadowOf(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog())
        shoot("x") { apply(it, false); orb(it).performClick(); assertTrue("랜선이 꽂혀 있지 않아요" in said().message.toString()) }
        shoot("9-move") { a -> store.edit("pc") { it.copy(cable = "apart") }; apply(a, false); orb(a).performClick(); assertEquals("PC 랜선을 옮겨 꽂아 주세요", said().title.toString())
            for (after in listOf(false, true)) { val v = NetView(a, after); v.measure(View.MeasureSpec.makeMeasureSpec(660, View.MeasureSpec.EXACTLY), 0); v.layout(0, 0, v.measuredWidth, v.measuredHeight)
                val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); Canvas(b).apply { drawColor(-1); v.draw(this) }; File("build/screens/9-net-$after.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
    }

    @Test fun invitationSetsRole() {
        val t = shoot("2-search", Intent(Intent.ACTION_VIEW, Uri.parse("pcpower://start?role=home&pc=abc")))
        assertEquals(Role.HOME, store.role); assertTrue(t, "PC를 찾고 있어요" in t)
    }

    @Test fun invitationDoesNotChangeConnectedPhone() {
        store.role = Role.CARRY; store.add(link)
        shoot("x", Intent(Intent.ACTION_VIEW, Uri.parse("pcpower://start?role=home&pc=abc")))
        assertEquals(Role.CARRY, store.role)
    }

    @Test fun carryOn() { store.role = Role.CARRY; store.add(link); val t = shoot("3-on") { apply(it, true) }; assertTrue(t, "켜져 있어요" in t && "해를 누르면 꺼져요" in t && "거실 PC" in t.lines()) }

    @Test @Config(qualifiers = "+night") fun carryOffNight() { store.role = Role.CARRY; store.add(link.copy(mode = Mode.HIBERNATE)); val t = shoot("4-off-night") { apply(it, false) }; assertTrue(t, "꺼져 있어요" in t && "달을 누르면 켜져요" in t) }

    @Test fun homePhone() { store.role = Role.HOME; store.add(link.copy(relayName = "", relays = emptyList())); val t = shoot("5-home") { apply(it, true) }; assertTrue(t, "Tailscale 로그인하기" in t && "이미 쓰는" !in t) }

    private fun press(a: MainActivity, label: String) {
        fun find(v: View): View? = if (v.visibility == View.VISIBLE && (v is TextView && v.text.toString() == label || v is android.widget.ImageView && v.contentDescription == label)) v
            else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        assertTrue("$label 버튼이 있어야 한다", (find(a.window.decorView) ?: error("$label 버튼이 없음: " + texts(a.window.decorView))).performClick())
    }

    /** 멈춘 뒤에도 다시 시작할 수 있고, 연결 방법과 PC 연결이 남아 있다. */
    @Test fun pausedHomePhoneCanStartAgain() {
        store.role = Role.HOME; store.add(link.copy(home = true)); store.relay = true; store.paused = true
        val t = shoot("7-paused") { apply(it, true) }
        assertTrue(t, "잠시 멈췄어요" in t && "다시 시작" in t)
        shoot("x") { press(it, "다시 시작") }
        assertFalse(store.paused); assertTrue(store.relaying); assertTrue(store.relay); assertEquals(1, store.links.size)
    }

    /** 쓰던 Tailscale 앱으로 이어 쓰던 폰은 업데이트하면 로그인 안내를 본다. */
    @Test fun ownTailscaleMovesToLogin() {
        RuntimeEnvironment.getApplication().getSharedPreferences("store", 0).edit().putString("relay", "TAILSCALE_APP").commit()
        store.role = Role.HOME; store.add(link.copy(home = true)); relay(RelayService.State.LOGIN, "https://login.example")
        val t = shoot("15-login") { apply(it, true) }
        assertTrue(store.relaying); assertTrue(t, "Tailscale에 로그인해 주세요" in t && "로그인하기" in t && "다른 방법" !in t)
    }

    /** 첫 시험판에서 그만하기를 눌러 막힌 폰은 업데이트하면 풀린다. */
    @Test fun stuckTrialPhoneRecovers() {
        store.role = Role.CARRY; store.add(link.copy(home = true))
        val t = shoot("x") { apply(it, true) }
        assertEquals(Role.HOME, store.role); assertTrue(t, "Tailscale 로그인하기" in t)
    }

    @Test fun settingsPage() { store.role = Role.CARRY; store.add(link); val t = shoot("8-settings") { press(it, "설정") }; assertTrue(t, listOf("이 폰", "역할", "연결된 PC", "거실 PC", "PC 더 연결하기", "연결된 AI", "+ AI 연결", "화면", "언어", "앱", "지금 확인", "자동 업데이트", "확인 주기", "일주일", "바뀐 점").all { it in t.lines() }) }

    /** 줄을 누르면 PC 화면으로 가고, 화살표로 설정으로 돌아온다. */
    @Test fun pcPage() {
        store.role = Role.CARRY; store.add(link)
        val t = shoot("16-pc") { pressRow(it, "거실 PC") }
        assertTrue(t, listOf("←", "이름", "장소", "서랍 폰", "끄기 방식", "절전", "PC 다시 시작", "연결 끊기").all { it in t.lines() } && "켜기" !in t)
        assertTrue("PC 더 연결하기" in shoot("x") { pressRow(it, "거실 PC"); press(it, "←") })
    }

    private fun pressRow(a: MainActivity, label: String) {
        press(a, "설정")
        fun find(v: View): View? = if (v is TextView && v.text.toString() == label) v else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        var v = find(a.window.decorView)!!; while (!v.isClickable) v = v.parent as View
        v.performClick()
    }

    // ---- 연결된 AI ----

    private fun withAi(url: String = "https://a.example/mcp") {
        store.role = Role.HOME; store.add(link.copy(home = true)); store.relay = true; relay(RelayService.State.READY, "https://a.example"); store.expiry = 0
        val t = System.currentTimeMillis()
        val did = (0..6).map { app.pcpower.core.Did("pc", "거실 PC", it % 2 == 0, t - 300_000 - it * 5_000_000L) }
        store.ai = org.json.JSONObject().put("secret", "22".repeat(32)).put("ais", org.json.JSONArray(listOf(app.pcpower.core.Ai("a1", "Claude", url, null, t, t - 300_000, did, refresh = "x").toJson()))).toString()
    }

    /** 뒤에서 읽은 결과가 화면에 나올 때까지 기다린다. */
    private fun until(a: MainActivity, label: String) { for (i in 1..60) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); if (texts(a.window.decorView).any { label in it }) return; Thread.sleep(50) } }

    @Test fun aiList() {
        withAi()
        var t = shoot("17-settings-ai") { press(it, "설정"); until(it, "Claude") }
        assertTrue(t, "Claude" in t && "5분 전에 PC를 켰어요" in t)
        t = shoot("18-ai") { press(it, "설정"); until(it, "Claude"); find(it, "Claude").performClick(); until(it, "연결 끊기") }
        assertTrue(t, "연결 끊기" in t && "최근에 한 일" in t)
    }

    @Test fun aiWithOldAddress() { withAi("https://old.example/mcp"); val t = shoot("x") { press(it, "설정"); until(it, "Claude") }; assertTrue(t, "새 주소를 넣어 주세요" in t) }

    private fun find(a: MainActivity, label: String): View {
        fun look(v: View): View? = if (v is TextView && v.text.toString() == label) v else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { look(g.getChildAt(it)) } }
        var v = look(a.window.decorView)!!; while (!v.isClickable) v = v.parent as View
        return v
    }

    @Test fun connectAi() {
        withAi()
        var t = shoot("19-connect") { press(it, "설정"); find(it, "+ AI 연결").performClick(); until(it, "어떤 AI를 쓰세요?") }
        assertTrue(t, "커스텀 커넥터 추가" in t && "주소 복사하고 Claude 열기" in t && "어려우면 AI에게 물어보기" in t)
        for ((ai, word) in listOf("ChatGPT" to "PC에서만 추가할 수 있어요", "Gemini" to "지금은 미국에서", "다른 AI" to "주소 복사")) { t = shoot("19-connect-$ai") { press(it, "설정"); find(it, "+ AI 연결").performClick(); until(it, "어떤 AI를"); press(it, ai) }; assertTrue(t, word in t && "주소 복사하고" !in t) }
        // AI가 연결을 요청했으면 앱을 열기만 해도 숫자를 보여 주고, 허용하면 해 볼 말을 알려 준다.
        val book = Ais.book(RuntimeEnvironment.getApplication())
        fun call(name: String, vararg a: Any): Any = book.javaClass.methods.first { it.name.startsWith(name) && it.parameterCount == a.size && it.name != "getState" }.invoke(book, *a)!!
        call("ask\u0024", call("register\u0024", "Claude", listOf("https://claude.ai/cb")), "https://claude.ai/cb", "s", "c")
        val number = book.also { it.open() }.state(null).asks.single().number
        t = shoot("20-ask") { until(it, "연결할까요") }
        assertTrue(t, "Claude를 연결할까요?" in t && "두 자리 숫자" in t && "허용" in t.lines() && "거절" in t.lines() && "claude.ai" in t)
        t = shoot("21-connected") { until(it, "연결할까요")
            fun box(v: View): android.widget.EditText? = v as? android.widget.EditText ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { i -> box(g.getChildAt(i)) } }
            box(it.window.decorView)!!.setText(if (number == 10) "11" else "10"); press(it, "허용"); assertEquals("다른 숫자로는 허용되지 않는다", 1, book.state(null).asks.size)
            box(it.window.decorView)!!.setText("$number"); press(it, "허용"); until(it, "연결됐어요") }
        assertTrue(t, "Claude가 연결됐어요" in t && "내 PC 켜져 있어?" in t)
    }

    @Test fun connectAiNeedsHomePhone() { store.role = Role.CARRY; store.add(link.copy(relays = emptyList(), relayId = "", relayName = "")); val t = shoot("x") { press(it, "설정"); find(it, "+ AI 연결").performClick() }; assertTrue(t, "집에 두는 폰을 먼저 연결해 주세요" in t || org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog() != null) }

    // ---- Tailscale 로그인 ----

    @Test fun loginWillExpire() {
        withAi(); store.expiry = System.currentTimeMillis() / 1000 + 179 * 86400L
        var t = shoot("22-expiry")
        assertTrue(t, "마지막으로 하나만 해 주세요" in t && "a 찾기" in t && "페이지 열기" in t && "나중에 하기" in t)
        t = shoot("23-kept") { store.expiry = 0; org.robolectric.shadows.ShadowLooper.idleMainLooper(1500, java.util.concurrent.TimeUnit.MILLISECONDS) }
        assertTrue(t, "✓ 다 됐어요" in t)
        store.expiry = System.currentTimeMillis() / 1000 + 179 * 86400L
        t = shoot("24-later") { press(it, "나중에 하기"); apply(it, true) }
        assertTrue(t, "켜져 있어요" in t && "끊기지 않게 하기" in t)
    }

    @Test fun loginExpired() {
        withAi(); store.loggedIn = true; relay(RelayService.State.LOGIN, "https://login.example")
        val t = shoot("25-expired") { apply(it, true) }
        assertTrue(t, "다시 로그인하기" in t && "집 와이파이에서는 그대로 쓸 수 있어요" in t)
    }

    /** PC가 켜기에 문제가 있다고 알려 줬으면 AI에게 물어볼 글을 복사할 수 있다. */
    @Test fun askAiWhenStuck() {
        store.role = Role.CARRY; store.add(link)
        assertFalse("AI에게 물어보기" in shoot("x") { apply(it, false) })
        store.edit("pc") { it.copy(facts = "메인보드: PRIME B760M-A D4", stuck = true) }
        val t = shoot("26-stuck") { apply(it, false); press(it, "안 켜지면 AI에게 물어보기") }
        assertTrue(t, "안 켜지면 AI에게 물어보기" in t)
        val copied = RuntimeEnvironment.getApplication().getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        assertTrue(copied, "PRIME B760M-A D4" in copied && "거실 PC" !in copied && "192.168" !in copied && "02fc" !in copied)
    }

    /** 절전에 들어가지 못했으면 끈 것처럼 보이지 않는다. */
    @Test fun sleepFailed() {
        store.role = Role.CARRY; store.add(link)
        val t = shoot("27-awake") { a ->
            val c = MainActivity::class.java
            val live = c.getDeclaredMethod("live", String::class.java).run { isAccessible = true; invoke(a, "pc") }
            live.javaClass.getDeclaredField("goal").run { isAccessible = true; set(live, false) }
            c.getDeclaredMethod("apply", live.javaClass, app.pcpower.core.Status::class.java, Boolean::class.java)
                .run { isAccessible = true; invoke(a, live, app.pcpower.core.Status(true, Mode.SLEEP, false, awake = true), true) }
        }
        assertTrue(t, "절전에 들어가지 못했어요" in t && "켜져 있어요" in t)
    }

    private fun set(a: MainActivity, vararg fields: Pair<String, Any?>) {
        val c = MainActivity::class.java
        val live = c.getDeclaredMethod("live", String::class.java).run { isAccessible = true; invoke(a, "pc") }
        for ((k, v) in fields) live.javaClass.getDeclaredField(k).run { isAccessible = true; set(live, v) }
        c.getDeclaredMethod("paint", live.javaClass).run { isAccessible = true; invoke(a, live) }
    }

    private fun orb(a: MainActivity): View { fun look(v: View): View? = if (v is HomeView) v.orb else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { look(g.getChildAt(it)) } }
        return look(a.window.decorView)!! }

    /** 해와 달은 실제로 확인된 뒤에만 바뀐다. 하는 동안에는 눌리지 않고, 실패하면 돌아가서 이유를 보여 준다. */
    @Test fun sunAndMoon() {
        store.role = Role.CARRY; store.add(link)
        var t = shoot("30-unknown"); assertTrue(t, "확인하는 중" in t)
        t = shoot("31-turning-on") { apply(it, false); set(it, "goal" to true, "goalUntil" to Long.MAX_VALUE); assertFalse(orb(it).isEnabled) }; assertTrue(t, "켜는 중이에요" in t)
        t = shoot("32-turning-off") { apply(it, true); set(it, "goal" to false, "goalUntil" to Long.MAX_VALUE, "offAt" to System.currentTimeMillis() + 7900) }; assertTrue(t, "8초 뒤 꺼져요" in t && "PC에서 취소할 수 있어요" in t)
        t = shoot("33-late") { apply(it, false); set(it, "goal" to true, "goalUntil" to 1L); apply(it, false); assertEquals("켜기", orb(it).contentDescription) }; assertTrue(t, "꺼져 있어요" in t && "아직 켜지지 않았어요" in t && "왜 안 될까요?" in t && "AI에게 물어보기" !in t)
        t = shoot("34-silent") { set(it, "on" to null, "state" to "집에 두는 폰이 응답하지 않아요", "note" to "집에 두는 폰의 전원과 와이파이를 확인해 주세요."); assertEquals("다시 확인", orb(it).contentDescription) }; assertTrue(t, "응답하지 않아요" in t)
        t = shoot("35-broken") { set(it, "broken" to true, "state" to "PC와 다시 연결해야 해요", "note" to "집 와이파이에서 다시 연결하고 PC에서 허용을 눌러 주세요.") }; assertTrue(t, "다시 연결" in t.lines())
        store.edit("pc") { it.copy(relayProblem = "집에 두는 폰의 전원과 와이파이를 확인해 주세요.") }
        t = shoot("36-relay-problem") { apply(it, true) }; assertTrue(t, "지금은 밖에서 쓸 수 없어요" in t)
    }

    /** PC가 이제 꺼진다고 알려 온 뒤에는 한 번 답이 없으면 꺼진 것이다. 알려 오지 않았으면 두 번을 본다. */
    @Test fun offIsSeenSooner() {
        store.role = Role.CARRY; store.add(link)
        val none = app.pcpower.core.Status(false, null, true)
        fun send(a: MainActivity, s: app.pcpower.core.Status) { val c = MainActivity::class.java; val live = c.getDeclaredMethod("live", String::class.java).run { isAccessible = true; invoke(a, "pc") }; c.getDeclaredMethod("apply", live.javaClass, app.pcpower.core.Status::class.java, Boolean::class.java).run { isAccessible = true; invoke(a, live, s, true) } }
        val far = "goalUntil" to Long.MAX_VALUE
        assertTrue("꺼져 있어요" in shoot("x") { apply(it, true); set(it, "goal" to false, far); send(it, app.pcpower.core.Status(true, Mode.SLEEP, true, left = 0)); send(it, none) })
        assertFalse("꺼져 있어요" in shoot("x") { apply(it, true); set(it, "goal" to false, far); send(it, none) })
        assertTrue("꺼져 있어요" in shoot("x") { apply(it, true); set(it, "goal" to false, far); send(it, none); send(it, none) })
    }

    /** 작은 폰과 큰 글자에서도 첫 화면의 해와 글이 겹치지 않는다. */
    @Test @Config(qualifiers = "ko-w320dp-h533dp-xhdpi", fontScale = 1.3f) fun smallPhone() {
        store.role = Role.CARRY; store.add(link)
        shoot("37-small") { apply(it, false); set(it, "late" to true, "note" to "아직 켜지지 않았어요. PC 프로그램의 설정에서 '정상 작동 테스트'를 해 주세요.") }
    }

    @Test fun contact() {
        store.role = Role.CARRY; store.add(link)
        val t = shoot("39-contact") { press(it, "설정"); find(it, "문의하기").performClick() }
        assertTrue(t, listOf("메일 보내기", "bongbono.dev@gmail.com", "GitHub에 글 남기기", "보안 문제는 메일로 알려 주세요.").all { it in t.lines() })
        shoot("x") { a ->
            press(a, "설정"); find(a, "문의하기").performClick(); press(a, "메일 보내기")
            val i = org.robolectric.Shadows.shadowOf(a).nextStartedActivity; assertEquals(Intent.ACTION_SENDTO, i.action)
            assertEquals("mailto:bongbono.dev@gmail.com?subject=WakeRidge 문의&body=\n\n\nWakeRidge v1.1.1, Android 14", Uri.decode(i.dataString))
            @Suppress("DEPRECATION") a.onBackPressed(); assertTrue("오픈소스 정보" in texts(a.window.decorView))
        }
    }

    /** 실제로 요청을 주고받으며 화면을 몇 초 지켜본다. */
    private fun watch(seconds: Int, press: (MainActivity) -> Unit = {}): String {
        val a = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).create().start().resume().visible().get()
        val end = System.currentTimeMillis() + seconds * 1000; var pressed = false
        while (System.currentTimeMillis() < end) {
            Thread.sleep(100); org.robolectric.shadows.ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!pressed && System.currentTimeMillis() > end - seconds * 500) { pressed = true; press(a) }
        }
        return texts(a.window.decorView).joinToString("\n").also { a.finish() }
    }
    private fun desk(port: Int, room: String, on: () -> Boolean, asked: MutableList<String> = mutableListOf()) =
        app.pcpower.core.RelayServer({ mapOf("pc" to room) }, port) { _, path, _ -> asked += path; org.json.JSONObject().put("on", on()).put("mode", "sleep").put("left", -1) }.also { it.start() }
    private val far get() = link.copy(host = "127.0.0.1", port = 9, relays = listOf("http://127.0.0.1:47941"), placeId = "h")

    /** 회사나 카페의 와이파이. PC는 바로 닿지 않지만 집에 두는 폰이 켜져 있다고 한다. */
    @Test fun awayWifiKeepsWhatHomePhoneSays() {
        store.role = Role.CARRY; store.add(far); assertNotNull(Net.here(RuntimeEnvironment.getApplication())); val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        var on = true; val s = desk(47941, link.room, { on }, asked)
        try {
            var t = watch(12); assertTrue(t, "켜져 있어요" in t); assertEquals(true, store.widgetSeen("pc").on)
            t = watch(14) { orb(it).performClick(); on = false }; assertTrue("끄기를 눌러 집에 두는 폰을 거쳐 꺼짐\n$t", "꺼져 있어요" in t && "/do/sleep" in asked && "/wake" !in asked)
            t = watch(14) { orb(it).performClick(); on = true }; assertTrue("켜기도 같은 길로\n$t", "켜져 있어요" in t && "/wake" in asked)
        } finally { s.stop() }
    }

    /** PC에서 다른 폰을 끊어 함께 쓰는 열쇠가 바뀌었는데, 이 폰만 모른다. 집 안이면 자는 PC를 켤 수 있어야 한다. */
    @Test fun staleRoomIsNotBroken() {
        store.role = Role.CARRY; store.add(far); val s = desk(47941, "22".repeat(32), { false })
        try {
            val t = watch(10) { orb(it).performClick() }
            assertTrue(t, "다시 연결해야 해요" !in t && "켜는 중이에요" in t)
        } finally { s.stop() }
    }

    @Test fun sameNetwork() {
        val me = byteArrayOf(192.toByte(), 168.toByte(), 0, 20)
        assertTrue(Net.same(me, listOf(192, 168, 0, 10), 24)); assertFalse(Net.same(me, listOf(192, 168, 1, 10), 24)); assertTrue(Net.same(me, listOf(192, 168, 1, 10), 16)); assertFalse(Net.same(me, listOf(192, 168, 0, 200), 25))
    }

    @Test fun openSource() {
        store.role = Role.CARRY; store.add(link)
        val t = shoot("38-open") { press(it, "설정"); find(it, "오픈소스 정보").performClick(); find(it, "QRCoder").performClick() }
        assertTrue(t, "Pretendard" in t && "tailscale.com" in t && "Kotlin" in t)
        assertTrue("Permission is hereby granted" in org.robolectric.Shadows.shadowOf(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()).message)
    }

    // ---- 위젯 ----

    private val ctx get() = RuntimeEnvironment.getApplication()
    private val manager get() = android.appwidget.AppWidgetManager.getInstance(ctx)
    private fun place(kind: Widgets.Kind, w: Int, h: Int): Int = org.robolectric.Shadows.shadowOf(manager).createWidget(kind.provider, R.layout.widget_all).also { id ->
        store.widget(id, "pc")
        manager.updateAppWidgetOptions(id, android.os.Bundle().apply { putInt("appWidgetMinWidth", w); putInt("appWidgetMaxWidth", w); putInt("appWidgetMinHeight", h); putInt("appWidgetMaxHeight", h) })
    }

    /** 홈 화면이 그리는 것과 같은 방법으로 그리고, 글이 한 줄로 다 보이는지 확인한다. */
    private fun draw(name: String, id: Int, kind: Widgets.Kind, w: Int, h: Int, nameToo: Boolean = true): View {
        val v = Widgets.view(ctx, store, id, kind).apply(ctx, android.widget.FrameLayout(ctx))
        val d = ctx.resources.displayMetrics.density; val x = (w * d).toInt(); val y = (h * d).toInt()
        repeat(2) { v.measure(View.MeasureSpec.makeMeasureSpec(x, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(y, View.MeasureSpec.EXACTLY)); v.layout(0, 0, x, y); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
        val b = Bitmap.createBitmap(x, y, Bitmap.Config.ARGB_8888); Canvas(b).apply { drawColor(0xFF7090B0.toInt()); v.draw(this) }
        File("build/screens").mkdirs(); File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        fun check(q: View) {
            if (q.visibility != View.VISIBLE) return
            if (q is android.view.ViewGroup) return (0 until q.childCount).forEach { check(q.getChildAt(it)) }
            if (q !is TextView || !nameToo && q.id == R.id.name) return
            assertEquals("$name '${q.text}'", 1, q.layout.lineCount); assertEquals("$name '${q.text}'", 0, q.layout.getEllipsisCount(0))
            assertTrue("$name '${q.text}' ${q.layout.getLineWidth(0)} > ${q.width}", q.layout.getLineWidth(0) <= q.width - q.paddingLeft - q.paddingRight + 1)
            assertTrue("$name '${q.text}' 높이 ${q.layout.height} > ${q.height}", q.layout.height <= q.height + 1)
            assertTrue("$name '${q.text}' 밖으로 나감", (q.parent as View).let { q.top >= 0 && q.bottom <= it.height })
        }
        check(v); return v
    }

    /** 넓고 좁은 칸, 두 언어에서 상태마다 글이 잘리지 않는다. */
    @Test fun widgetsFit() {
        store.role = Role.CARRY; store.add(link)
        val doing = Widgets::class.java.getDeclaredField("doing").run { isAccessible = true; @Suppress("UNCHECKED_CAST") (get(null) as java.util.concurrent.ConcurrentHashMap<String, Any>) }
        val make = Class.forName("app.pcpower.Widgets\$Doing").declaredConstructors.first { it.parameterCount == 6 }.apply { isAccessible = true }
        for (lang in listOf("ko", "en")) {
            store.language = lang; Words.use(ctx, lang)
            fun all(state: String, words: List<String>, button: String = "") {
                for ((kind, w, h) in listOf(Triple(WIDE, 330, 80), Triple(WIDE, 200, 50), Triple(WIDE, 240, 57), Triple(SMALL, 74, 110), Triple(SMALL, 57, 58), Triple(SMALL, 80, 90), Triple(SMALL, 150, 170))) {
                    val wide = kind == WIDE; val t = texts(draw("w-$lang-$state-$kind-$w", place(kind, w, h), kind, w, h))
                    for (x in words) assertTrue("$state $t", t.any { it.contains(L(x)) })
                    if (wide) assertEquals("$state $w", if (button.isEmpty()) emptyList() else listOf(L(button)), t.filter { it == L("켜기") || it == L("끄기#동작") })
                    if (!wide && state == "on") assertEquals(listOf("거실 PC", L("켜짐")), t)
                }
            }
            val at = java.util.Calendar.getInstance().apply { set(2026, 0, 1, 22, 8) }.timeInMillis
            store.widgetSeen("pc", Widgets.Seen(null, 0)); all("unknown", listOf("눌러서 확인"))
            store.widgetSeen("pc", Widgets.Seen(true, at)); all("on", listOf("켜짐"), "끄기#동작")
            store.widgetSeen("pc", Widgets.Seen(false, at)); all("off", listOf("꺼짐"), "켜기")
            store.widgetSeen("pc", Widgets.Seen(false, at, "이유", "on")); all("failed", listOf("안 켜졌어요"))
            store.widgetSeen("pc", Widgets.Seen(true, at))
            for ((k, x, scene) in listOf(Triple("turning-on", "켜는 중", UP), Triple("turning-off", "끄는 중", DOWN), Triple("checking", "확인 중", REST), Triple("done-off", "꺼졌어요", SET), Triple("done-on", "켜졌어요", RISEN), Triple("canceled", "취소했어요", RISEN))) {
                doing["pc"] = make.newInstance(L(x), scene == SET || scene == RISEN, 0, L(x), scene, false); all(k, listOf(x)); doing.clear()
            }
            doing["pc"] = make.newInstance(L("끄는 중"), false, 10, "", DOWN, false); all("count", listOf("10")); doing.clear()
            for ((x, y) in listOf("이미 켜져 있어요" to "이미 켜짐", "이미 꺼져 있어요" to "이미 꺼짐")) { doing["pc"] = make.newInstance(L(x), true, 0, L(y), REST, false); all("already", emptyList()); doing.clear() }
            for ((kind, w) in listOf(WIDE to 240, SMALL to 80)) { val id = place(kind, w, 80); store.widget(id, null); assertTrue(L("PC 고르기") in texts(draw("w-$lang-none-$kind", id, kind, w, 80))) }
        }
    }

    /** 장면마다 달과 해가 끝까지 움직여 제자리에 멈추고, 같은 장면에서 글만 바뀌면 다시 움직이지 않는다. */
    @Test fun widgetMoves() {
        for ((name, x, y, w, h) in listOf(listOf("small", 48, 0, 96, 130), listOf("row", 34, 0, 330, 80))) for (scene in listOf("up", "risen", "down", "set")) {
            val layout = ctx.resources.getIdentifier("widget_${name}_$scene", "layout", "app.pcpower"); val d = ctx.resources.displayMetrics.density
            val r = android.widget.RemoteViews("app.pcpower", layout); val box = android.widget.FrameLayout(ctx); val v = r.apply(ctx, box)
            Robolectric.buildActivity(android.app.Activity::class.java).setup().get().setContentView(box); box.addView(v) // 움직임은 창에 붙어 있어야 흐른다.
            val a = (w as Int * d).toInt(); val b = (h as Int * d).toInt()
            fun frame(): Bitmap {
                View::class.java.getDeclaredField("mAttachInfo").run { isAccessible = true; get(v) }!!.let { i -> i.javaClass.getDeclaredField("mDrawingTime").run { isAccessible = true; setLong(i, android.os.SystemClock.uptimeMillis()) } }
                org.robolectric.shadows.ShadowLooper.idleMainLooper(); v.measure(View.MeasureSpec.makeMeasureSpec(a, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(b, View.MeasureSpec.EXACTLY)); v.layout(0, 0, a, b); return Bitmap.createBitmap(a, b, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
            }
            val sheet = Bitmap.createBitmap(a * 6, b, Bitmap.Config.ARGB_8888); var last = frame()
            for (i in 0..5) { last = frame(); Canvas(sheet).drawBitmap(last, a * i.toFloat(), 0f, null); org.robolectric.shadows.ShadowLooper.idleMainLooper(500, java.util.concurrent.TimeUnit.MILLISECONDS) }
            File("build/screens/m-$name-$scene.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val orbs = (0 until b).map { last.getPixel(((x as Int) * d).toInt(), it) }; val sun = 0xFFFFE39C.toInt() in orbs; val moon = 0xFFE6E8FF.toInt() in orbs
            assertEquals("$name $scene", (scene != "set") to (scene == "set"), sun to moon)
        }
    }

    /** 모든 PC가 한 줄씩 나오고, 장소는 두 곳부터 적는다. 자리가 모자라면 몇 대가 더 있는지 적는다. */
    @Test fun widgetWithEveryPc() {
        store.role = Role.CARRY; val at = System.currentTimeMillis()
        assertTrue(L("PC 연결하기") in texts(draw("w-all-none", place(ALL, 330, 170), ALL, 330, 170)))
        store.add(link); store.widgetSeen("pc", Widgets.Seen(false, at)); assertEquals(listOf("거실 PC", "꺼짐", "켜기"), texts(draw("w-all-one", place(ALL, 330, 170), ALL, 330, 170)))
        three(); store.widgetSeen("b", Widgets.Seen(true, at)); store.widgetSeen("c", Widgets.Seen(true, at))
        val id = place(ALL, 330, 250)
        assertEquals(listOf("거실 PC", "우리 집 · 꺼짐", "켜기", "작업실 PC", "우리 집 · 켜짐", "끄기", "회사 PC", "사무실 · 켜짐", "끄기"), texts(draw("w-all-three", id, ALL, 330, 250)))
        assertTrue("1대 더 보기" in texts(draw("w-all-less", place(ALL, 330, 160), ALL, 330, 160)))
        assertEquals(3, texts(draw("w-all-tight", place(ALL, 330, 182), ALL, 330, 182)).count { it.endsWith("PC") })
    }

    @Test fun widgetPicker() {
        store.role = Role.CARRY; three(); val id = place(SMALL, 74, 110); store.widget(id, "c")
        val a = Robolectric.buildActivity(WidgetActivity::class.java, Intent().putExtra("appWidgetId", id)).setup().get(); val v = a.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); File("build/screens/w-pick.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(texts(v).containsAll(listOf("어떤 PC를 켜고 끌까요?", "우리 집", "작업실 PC", "사무실")))
        fun at(q: View): View? = if (q is TextView && q.text.toString() == "작업실 PC") q else (q as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { at(g.getChildAt(it)) } }
        at(v)!!.performClick(); assertEquals("b", store.widget(id)); assertTrue(a.isFinishing)
    }

    /** 홈 화면에서 실제로 누르는 길 그대로: 위젯 그림을 누르면 서비스가 켜지고, 그 서비스가 집에 두는 폰을 거쳐 PC에 전한다. */
    private inner class Home(var on: Boolean = true, val after: Home.(String) -> Unit) {
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        @Volatile var canceled = false; @Volatile var awake = false; @Volatile var left = -1; @Volatile var slow = 0L
        val port = java.net.ServerSocket(0).use { it.localPort }
        val server = app.pcpower.core.RelayServer({ mapOf("pc" to link.room) }, port) { _, path, _ ->
            if (path != "/status") { asked += path; after(path) } else Thread.sleep(slow)
            org.json.JSONObject().put("on", on).put("mode", "sleep").put("canceled", canceled).put("awake", awake).put("left", left)
        }
        val id: Int; val shown = mutableListOf<String>()
        init {
            Words.use(ctx, "ko"); Widgets.showMs = 300; Widgets.moveMs = 0; Widgets.stepMs = 60; Widgets.fastMs = 60; Widgets.onMs = 1500; Widgets.offMs = 1500
            store.role = Role.CARRY; store.add(link.copy(relays = listOf("http://127.0.0.1:$port"))); store.widgetSeen("pc", Widgets.Seen(on, System.currentTimeMillis()))
            server.start(); id = place(SMALL, 74, 110); Widgets.paint(ctx, store)
        }
        fun view(): View = org.robolectric.Shadows.shadowOf(manager).getViewFor(id)
        fun state() = texts(view()).last()
        fun press() {
            while (org.robolectric.Shadows.shadowOf(ctx).nextStartedService != null) { }
            assertTrue(view().performClick()); org.robolectric.shadows.ShadowLooper.idleMainLooper()
            val i = org.robolectric.Shadows.shadowOf(ctx).nextStartedService
            assertEquals(WidgetService::class.java.name, i.component!!.className)
            val s = Robolectric.buildService(WidgetService::class.java, i).create().startCommand(0, 1).get()
            assertNotNull(org.robolectric.Shadows.shadowOf(s).lastForegroundNotification)
        }
        /** 원래 모습으로 돌아올 때까지 지나간 글 */
        fun follow(until: Set<String> = setOf("켜짐", "꺼짐", "안 꺼졌어요"), within: Long = 10_000): List<String> {
            val end = System.currentTimeMillis() + within; var begun = false
            while (System.currentTimeMillis() < end) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                val t = state(); if (t != shown.lastOrNull()) shown += t
                // 시험에서는 그림이 뒤에서 바뀌므로, 누를 곳까지 다 바뀔 때까지 잠깐 기다린다.
                if (t !in until) begun = true else if (begun) { Thread.sleep(if (t == "안 꺼졌어요") 500 else 200); return shown }
                Thread.sleep(10)
            }
            error("끝나지 않음 $shown")
        }
    }

    @Test fun widgetTurnsOffWithOnePress() {
        val h = Home { on = false }
        try {
            h.press(); Thread.sleep(30); h.press() // 두 번 눌러도 한 번만 보낸다.
            assertEquals(listOf("끄는 중", "꺼졌어요", "꺼짐"), h.follow().dropWhile { it == "켜짐" || it == "확인 중" }); assertEquals(listOf("/do/sleep"), h.asked)
            h.shown.clear(); Widgets.onMs = 8000
            kotlin.concurrent.thread { Thread.sleep(3500); h.on = true }
            h.press(); assertEquals(listOf("켜는 중", "켜졌어요", "켜짐"), h.follow().dropWhile { it == "꺼짐" }); assertEquals("/wake", h.asked.last())
        } finally { h.server.stop() }
    }

    /** 위젯에 보이던 상태가 틀렸으면 아무것도 바꾸지 않고 표시만 고친다. */
    @Test fun widgetLooksBeforeActing() {
        val h = Home { }
        try {
            h.on = false; h.press(); assertEquals(listOf("이미 꺼짐", "꺼짐"), h.follow().dropWhile { it == "켜짐" || it == "확인 중" }); assertEquals(emptyList<String>(), h.asked)
            h.on = true; h.shown.clear(); h.press(); assertEquals(listOf("이미 켜짐", "켜짐"), h.follow().dropWhile { it == "꺼짐" || it == "켜는 중" })
        } finally { h.server.stop() }
    }

    /** 남은 초를 보여 주고, PC가 이제 꺼진다고 알려 오면 답이 한 번 없어도 바로 알린다. */
    @Test fun widgetCountsDown() {
        val h = Home { left = 2; kotlin.concurrent.thread { Thread.sleep(1000); left = 1; Thread.sleep(700); left = 0; Thread.sleep(300); on = false } }
        try {
            Widgets.offMs = 6000; Widgets.stepMs = 5000 // 두 번째 확인까지 가면 시간이 넘는다.
            h.press(); val t = h.follow().dropWhile { it == "켜짐" || it == "확인 중" }.distinct()
            assertEquals(listOf("끄는 중", "2초 뒤 꺼져요", "1초 뒤 꺼져요", "꺼졌어요", "꺼짐"), t)
        } finally { h.server.stop() }
    }

    @Test fun widgetTellsCancel() {
        val h = Home { canceled = true }
        try { h.press(); assertEquals(listOf("끄는 중", "취소했어요", "켜짐"), h.follow().dropWhile { it == "켜짐" || it == "확인 중" }) } finally { h.server.stop() }
    }

    /** 끄지 못했으면 꺼졌다고 하지 않고, 누르면 앱이 이유를 보여 준다. */
    @Test fun widgetFailureOpensAppWithReason() {
        val h = Home { }
        try {
            h.press(); assertEquals(listOf("끄는 중", "안 꺼졌어요"), h.follow().dropWhile { it == "켜짐" || it == "확인 중" })
            h.view().performClick(); val i = org.robolectric.Shadows.shadowOf(ctx).nextStartedActivity
            assertEquals(MainActivity::class.java.name, i.component!!.className)
            val t = shoot("40-widget-why", i); assertTrue(t, "PC가 아직 켜져 있어요" in t); assertEquals("켜짐", h.state())
        } finally { h.server.stop() }
    }

    @Test fun widgetTellsWhenHomePhoneIsSilent() {
        val h = Home { }; h.server.stop()
        h.press(); assertEquals("안 꺼졌어요", h.follow().last()); assertEquals("집에 두는 폰이 응답하지 않아요", store.widgetSeen("pc").why)
    }

    /** 연결이 늦으면 10초쯤에 그만두고, 뒤늦게 답이 와도 끄지 않는다. */
    @Test fun widgetGivesUpWhenSlow() {
        val h = Home { }; h.slow = 12_000
        try {
            val from = System.currentTimeMillis(); h.press(); assertEquals("안 꺼졌어요", h.follow(within = 14_000).last())
            assertTrue(System.currentTimeMillis() - from in 9_000..12_000); assertEquals("연결이 늦어서 보내지 않았어요. 다시 눌러 주세요.", store.widgetSeen("pc").why)
            Thread.sleep(3000); assertEquals(emptyList<String>(), h.asked)
        } finally { h.server.stop() }
    }

    /** 집에 두는 폰은 밖에서 연결이 끊기면 그대로 알리고, 누르면 할 일을 말해 준다. */
    @Test fun lostOutside() {
        store.role = Role.HOME; store.add(link.copy(home = true)); store.relay = true; relay(RelayService.State.LOST, "https://a.example")
        val t = shoot("59-lost") { apply(it, true) }
        assertTrue(t, "밖에서 연결이 끊겼어요" in t && "앱을 지우지 마세요" in t && "왜 안 될까요?" in t && "다시 시도" in t && "충전기에 꽂아 두세요" !in t)
        org.robolectric.shadows.ShadowAlertDialog.reset()
        shoot("x") { a -> press(a, "왜 안 될까요?"); for (i in 1..240) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); if (org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog() != null) break; Thread.sleep(50) } }
        val d = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()!!; val m = org.robolectric.Shadows.shadowOf(d).message.toString().replace("\u2060", ""); assertTrue(m, "인터넷" in m || "와이파이" in m || "Tailscale" in m)
        store.language = "en"; val e = shoot("60-lost-english") { apply(it, true) }; assertFalse(e, Regex("[가-힣]").containsMatchIn(e.replace("거실 PC", "").replace("서랍 폰", "")))
    }

    /** 공식 상태에 문제가 있다고 나올 때만 장애라고 하고, 알 수 없으면 알 수 없는 대로 할 일을 말한다. */
    @Test fun outageIsToldOnlyWhenOfficial() {
        store.role = Role.CARRY; store.add(link.copy(host = "127.0.0.1", port = 9, relays = listOf("http://127.0.0.1:1"), battery = 90))
        fun ask(trouble: Boolean?): Pair<String, List<String>> { val said = ArrayList<String>(); return Why(ctx, store, "pc") { trouble }.check { w, g -> said += (if (g) "O " else "X ") + w }.todo to said }
        ask(true).let { (t, s) -> assertTrue(t, "Tailscale에 문제가 생겼어요" in t && "앱을 지우지 마세요" in t && "와이파이" !in t); assertTrue("$s", "X Tailscale" in s) }
        ask(false).let { (t, s) -> assertTrue(t, "와이파이에 연결돼 있는지" in t && "방금 생긴 Tailscale 장애일 수도" in t); assertTrue("$s", "O Tailscale" in s) }
        ask(null).let { (t, s) -> assertTrue(t, "와이파이에 연결돼 있는지" in t && "Tailscale" !in t); assertTrue("$s", s.none { "Tailscale" in it }) }
    }

    /** 로그인한 뒤에는 기다리면 된다는 것을 알려 주고, 오래 걸리면 다시 시도할 수 있다. */
    @Test fun waitingAfterLogin() {
        store.role = Role.HOME; store.add(link.copy(home = true)); store.relay = true
        relay(RelayService.State.CHECK, "https://a.example", System.currentTimeMillis())
        var t = shoot("9-waiting") { apply(it, true) }
        assertTrue(t, "로그인 완료!" in t && "5분 정도" in t && "✓  밖에서 쓸 준비" in t && "다시 시도" !in t)
        relay(RelayService.State.CHECK, "https://a.example", System.currentTimeMillis() - 400_000)
        t = shoot("10-slow") { apply(it, true) }
        assertTrue(t, "예상보다 오래 걸리고 있어요" in t && "다시 시도" in t)
        relay(RelayService.State.READY, "https://a.example")
        t = shoot("11-ready") { apply(it, true) }
        assertTrue(t, "충전기에 꽂아 두세요" in t && "켜져 있어요" in t)
    }

    /** 바뀐 점 창만 그린다. */
    private fun picture(name: String) {
        shoot("x") { call(it, "changes") }
        val v = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()!!.window!!.decorView
        val max = View.MeasureSpec.makeMeasureSpec(resourcesWidth(), View.MeasureSpec.EXACTLY)
        v.measure(max, View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.AT_MOST)); v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); b.eraseColor(0xFF808080.toInt())
        v.draw(Canvas(b))
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun resourcesWidth() = RuntimeEnvironment.getApplication().resources.displayMetrics.widthPixels

    /** 업데이트한 뒤 바뀐 점을 한 번만 보여 준다. */
    @Test fun changesAreToldOnce() {
        store.role = Role.CARRY; store.add(link); store.seen = "0.1.1"
        fun told(): String? { org.robolectric.shadows.ShadowAlertDialog.reset(); shoot("x"); return org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()?.let { texts(it.window!!.decorView).joinToString("\n") } }
        val t = told()!!
        assertTrue(t, "v1.1.1" in t.lines() && "고쳤어요" in t.lines() && "확인" in t.lines() && "v1.1.0" !in t); assertNull(told())
        picture("40-changes"); store.theme = "dark"; picture("41-changes-dark"); store.language = "en"; picture("42-changes-english")
    }

    @Test fun newerVersionIsFound() {
        store.add(link.copy(version = "1.1.2")); assertEquals(1, Net.older(RuntimeEnvironment.getApplication(), store).size)
        store.edit("pc") { it.copy(version = "0.1.10") }; assertEquals(0, Net.older(RuntimeEnvironment.getApplication(), store).size)
        store.edit("pc") { it.copy(version = "0.1.1") }; assertEquals(0, Net.older(RuntimeEnvironment.getApplication(), store).size)
    }

    @Test fun languageAndThemeCanBeChosen() {
        store.role = Role.CARRY; store.add(link); store.language = "en"; store.theme = "dark"
        val t = shoot("12-english-dark") { apply(it, true) }
        assertTrue(t, "Your PC is on" in t && "Tap the sun" in t); assertFalse(t, Regex("[가-힣]").containsMatchIn(t.replace("거실 PC", "").replace("서랍 폰", "").replace("우리 집", "")))
        val e = shoot("13-english-settings") { press(it, "Settings") }; assertTrue(e, "Appearance" in e && "Dark" in e.lines())
    }

    @Test @Config(qualifiers = "fr-w393dp-h800dp-xhdpi") fun otherLanguagesSeeEnglish() { val t = shoot("14-french-phone"); assertTrue(t, "Hello" in t) }

    @Test fun severalPcs() {
        store.role = Role.CARRY; store.add(link); store.add(link.copy(id = "pc2", name = "작업실 PC", mode = Mode.SHUTDOWN))
        var t = shoot("6-several") { apply(it, true); apply(it, false, "pc2") }
        assertTrue(t, "거실 PC  ▾" in t && "켜져 있어요" in t && "꺼져 있어요" !in t)
        // 이름을 누르면 그 PC로 바뀌고, 다음에 열 때도 그 PC를 보여 준다.
        t = shoot("6-several-2") { press(it, "거실 PC  ▾"); find(it, "작업실 PC").performClick(); apply(it, false, "pc2") }; assertTrue(t, "꺼져 있어요" in t)
        t = shoot("x") { apply(it, false, "pc2") }; assertTrue(t, "꺼져 있어요" in t)
    }

    @Test fun placesAreGrouped() {
        store.add(link); store.add(link.copy(id = "b", placeId = "x", place = app.pcpower.core.Named("사무실")))
        store.add(link.copy(id = "c", placeId = "y", relayId = "", relayName = "")); store.add(link.copy(id = "d", placeId = "z", relayId = "", relayName = ""))
        assertEquals(listOf(listOf("pc"), listOf("b"), listOf("c", "d")), store.places().map { p -> p.map { it.id } })
    }

    @Test fun trialSettingsAreKept() {
        val p = RuntimeEnvironment.getApplication().getSharedPreferences("store", 0)
        p.edit().remove("links").putString("link", link.toJson()).putString("mode", "hibernate").commit()
        assertEquals(listOf(link.copy(mode = Mode.HIBERNATE)), store.links)
        store.edit("pc") { it.copy(name = "새 이름") }; assertEquals("새 이름", store.link("pc")!!.name); assertFalse(p.contains("link"))
    }

    // ---- 사용 이력 ----

    private fun tap(a: MainActivity, label: String) { var v = find(a, label); while (!v.isClickable) v = v.parent as View; v.performClick(); org.robolectric.shadows.ShadowLooper.idleMainLooper() }

    @Test fun usageHistory() {
        store.role = Role.HOME; store.relay = true; store.add(link.copy(home = true, version = "1.1.1")); relay(RelayService.State.READY, "https://a.example")
        val d = History.watch(RuntimeEnvironment.getApplication()).diary; val t = System.currentTimeMillis(); val by = app.pcpower.core.By("pc", "작업실 PC")
        d.add("pc", app.pcpower.core.Event(t - 1000, "on", app.pcpower.core.By("phone", "내 폰"))); d.add("pc", app.pcpower.core.Event(t - 86_400_000, "on", by, "none")); d.add("pc", app.pcpower.core.Event(t - 86_500_000, "sleep", app.pcpower.core.By("ai", "Claude"))); d.add("pc", app.pcpower.core.Event(t - 3 * 86_400_000L, "shutdown", app.pcpower.core.By("self")))
        val s = shoot("55-history") { pressRow(it, "거실 PC"); tap(it, "사용 이력"); until(it, "이력 지우기") }
        assertTrue(s, listOf("사용 이력", "거실 PC, 최근 30일", "오늘", "켜짐", "내 폰", "켜기 실패", "PC에 랜선이 꽂혀 있지 않아요", "작업실 PC", "Claude", "PC에서 직접", "이력 지우기").all { it in s })
    }

    @Test @Config(qualifiers = "en-w393dp-h800dp-xhdpi") fun usageHistoryInEnglish() {
        store.role = Role.HOME; store.relay = true; store.add(link.copy(home = true, version = "1.1.1")); relay(RelayService.State.READY, "https://a.example")
        History.watch(RuntimeEnvironment.getApplication()).diary.add("pc", app.pcpower.core.Event(System.currentTimeMillis() - 1000, "on", app.pcpower.core.By("local")))
        val s = shoot("56-history-english") { call(it, "go", "history", "pc"); until(it, "Delete history") }; assertFalse(s, Regex("[가-힣]").containsMatchIn(s.replace("거실 PC", "")))
    }

    /** 예약은 앱에 없다. */
    @Test fun noSchedules() { withAi(); val t = shoot("40-home") + shoot("41-pc") { pressRow(it, "거실 PC") } + shoot("42-ai") { press(it, "설정"); until(it, "Claude"); tap(it, "Claude"); until(it, "할 수 있는 일") }; assertFalse(t, "예약" in t) }

    /** 켜지지 않으면 그 자리에서 점검한다. */
    @Test fun whyNot() {
        store.role = Role.CARRY; store.add(far.copy(cable = "apart")); val s = desk(47941, link.room, { false })
        try {
            val t = shoot("57-why") { a ->
                val live = MainActivity::class.java.getDeclaredMethod("live", String::class.java).run { isAccessible = true; invoke(a, "pc") }
                live.javaClass.getDeclaredField("late").run { isAccessible = true; set(live, true) }
                apply(a, false); press(a, "왜 안 될까요?"); until(a, "옮겨 꽂아")
            }
            assertTrue(t, "✓  이 폰의 인터넷" in t && "✓  집에 두는 폰" in t && "✕  PC의 랜선" in t && "방법 보기" in t && "192.168" !in t)
        } finally { s.stop() }
        store.edit("pc") { it.copy(relays = listOf("http://127.0.0.1:1"), battery = 4, charging = false) }
        val u = shoot("58-why-silent") { a -> val live = MainActivity::class.java.getDeclaredMethod("live", String::class.java).run { isAccessible = true; invoke(a, "pc") }; live.javaClass.getDeclaredField("late").run { isAccessible = true; set(live, true) }; apply(a, false); press(a, "왜 안 될까요?"); until(a, "배터리") }
        assertTrue(u, "✕  집에 두는 폰" in u && "충전기에 꽂아 주세요" in u)
    }

    /** v1.0.2가 잠그지 않고 저장한 연결은 그대로 이어지고, 잠근 것이 열리는 것을 본 뒤에만 옛것을 지운다. */
    @Test fun linksAreSealed() {
        val p = RuntimeEnvironment.getApplication().getSharedPreferences("store", android.content.Context.MODE_PRIVATE)
        store.role = Role.CARRY; store.add(link); val was = Vault.key
        assertNotNull("여기서는 잠글 수 없어 예전처럼 저장한다", p.getString("links", null))
        try {
            Vault.forget(); val k = javax.crypto.spec.SecretKeySpec(ByteArray(32) { 7 }, "AES"); Vault.key = { k }
            assertEquals(link.key, Store(RuntimeEnvironment.getApplication()).links.single().key)
            assertNull(p.getString("links", null)); assertFalse(p.all.toString(), link.key in p.all.toString() || link.room in p.all.toString())
            Vault.forget(); assertEquals(link.key, Store(RuntimeEnvironment.getApplication()).links.single().key)
            Vault.forget(); Vault.key = { throw java.security.KeyStoreException("바쁨") }; Store(RuntimeEnvironment.getApplication()).edit("pc") { it.copy(name = "x") }
            Vault.forget(); Vault.key = { k }; assertEquals("잠깐 못 읽었다고 지우지 않는다", link.key, Store(RuntimeEnvironment.getApplication()).links.single().key)
        } finally { store.remove("pc"); Vault.key = was; Vault.forget() }
    }
}
