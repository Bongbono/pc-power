package app.pcpower

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import app.pcpower.core.AiAsk
import app.pcpower.core.AiState
import app.pcpower.core.AiView
import app.pcpower.core.Client
import app.pcpower.core.Found
import app.pcpower.core.RelaySilent
import app.pcpower.core.Link
import app.pcpower.core.Mode
import app.pcpower.core.Named
import app.pcpower.core.Refused
import app.pcpower.core.Status
import java.io.IOException
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var store: Store
    private val main = Handler(Looper.getMainLooper())
    // 응답이 없는 PC 하나 때문에 다른 PC의 화면이 늦어지지 않게 한다.
    private val io = Executors.newFixedThreadPool(4)
    private var visible = false
    /** 위젯에서 누른 일이 실패해 앱을 열었으면, 그 PC와 이유 */
    private var told: Pair<String, String>? = null
    private var round = 0 // 화면을 바꾸거나 벗어나면 늘려서, 예전 작업의 결과를 버린다.

    internal lateinit var title: TextView
    internal lateinit var state: TextView
    internal lateinit var note: TextView
    internal lateinit var body: LinearLayout

    /** 첫 화면에서 보고 있는 PC */
    private var open: String? = null
    /** 연결할 PC를 찾는 중이면, QR에서 알려 준 PC의 id 또는 빈 글자 */
    private var adding: String? = null
    /** QR에서 알려 준 PC의 주소 */
    private var where: java.net.InetAddress? = null
    /** 처음 안내에서 보고 있는 화면: 빈 글자(인사), find(찾는 중), found(찾음), install(PC에 설치), help(연결이 안 될 때), busy(묻거나 연결하는 중) */
    private var step = ""
    private var stepAt = 0L
    private var found: List<Found> = emptyList()

    /** PC 한 대의 지금 상태와, 그 상태를 보여 주는 화면 부품 */
    internal class Live(val id: String) {
        var turn = 0 // 버튼을 누르면 늘려서, 그 전에 물어본 결과를 버린다.
        var on: Boolean? = null
        /** 켜거나 끈 뒤 바뀔 상태를 기다리는 동안의 목표와 마감 */
        var goal: Boolean? = null
        var goalUntil = 0L
        /** PC가 꺼지기 시작하는 시각. 모르면 0. going은 PC가 이제 꺼진다고 알려 온 뒤 참 */
        var offAt = 0L
        var going = false
        /** PC에 바로 닿았던 와이파이([Net.here]) */
        @Volatile var near: Long? = null
        /** PC가 이어서 답하지 않은 횟수 */
        var missed = 0
        /** 켜져 있는지 모를 때 그 이유 */
        var state = L("확인하는 중")
        var note = ""
        /** PC에서 연결을 해제했거나 PC를 포맷했다. */
        var broken = false
        /** 켜라고 했는데 켜지지 않았으면 참 */
        var late = false
        /** 마지막으로 누른 일이 안 됐거나 상태를 알 수 없으면 참 */
        var bad = false
        /** 끄라고 했는데 켜져 있으면 참 */
        var stays = false
    }
    /** 첫 화면에 그려 둔 것들. 설정 같은 다른 화면을 볼 때는 null */
    private class Front(val sky: SkyView, val orb: View, val state: TextView, val note: TextView, val again: Button, val askAi: Button, val why: Button, val problem: TextView)
    private var front: Front? = null
    /** PC 고르기 화면의 줄들. PC의 상태가 바뀌면 다시 그린다. */
    private val listed = HashMap<String, () -> Unit>()
    private val lives = HashMap<String, Live>()
    private fun live(id: String) = lives.getOrPut(id) { Live(id) }

    /** 집에 두는 폰의 '밖에서 접속' 칸과, 지금 그려 둔 모습 */
    private var relayPanel: LinearLayout? = null
    private var relayShown: Any? = null
    private var relayWasReady = false
    /** 로그인하기를 눌렀으면, 주소가 준비되는 대로 브라우저를 연다. */
    private var wantLogin = false
    /** 첫 화면이 아니면 보고 있는 화면: settings, pc, pcs(PC 고르기), more(PC 더 연결하기), next(첫 연결 직후), spare(집에 둘 폰 연결하기), ai, connect(AI 연결), expiry(로그인이 끝나지 않게 하기), kept(그 일을 마침), history(사용 이력) */
    private var page = ""
    /** 보고 있는 PC나 AI의 id */
    private var about = ""
    private lateinit var arrow: TextView
    /** "왜 안 될까요?"를 눌러 점검한 PC와 그 결과를 그린 칸 */
    private var whyPanel: LinearLayout? = null
    /** 집마다 연결된 AI. 아직 모르면 null */
    private var ais: List<Pair<AiHome, AiState>>? = null
    /** AI를 연결할 집과, 방금 연결한 AI의 이름 */
    private var aiHome: AiHome? = null
    private var aiDone = ""
    /** 설치 허용 화면에 다녀오는 중 */
    private var wantInstall = false
    /** 새 앱을 받고 있거나 받았다. 화면을 새로 그리면 다시 확인한다. */
    private var offering = false
    private lateinit var root: FrameLayout
    private lateinit var scroll: ScrollView
    private lateinit var pages: LinearLayout
    /** 지금 만드는 화면의 색. 첫 화면은 늘 밤하늘 위라 어두운 화면의 색을 쓴다. */
    private lateinit var skin: Context

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        val s = Store(base)
        Words.use(base, s.language)
        Words.night(base.resources.configuration, s.theme)?.let(::applyOverrideConfiguration)
    }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        store = Store(this)
        page = saved?.getString("page").orEmpty() // 언어나 화면 모드를 바꾸면 화면을 새로 만든다.
        about = saved?.getString("about").orEmpty()
        skin = this
        title = text(26f, R.color.ink, true)
        arrow = text(26f, R.color.ink, true).apply {
            text = "←"; gravity = Gravity.CENTER; minWidth = dp(48); minHeight = dp(48); contentDescription = L("돌아가기")
            background = RippleDrawable(ColorStateList.valueOf(0x33808080), null, null); isClickable = true; isFocusable = true; setOnClickListener { back() }
        }
        state = text(18f, R.color.accent, true)
        note = text(15f, R.color.sub)
        pages = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body = pages
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(32))
            addView(text(13f, R.color.sub).apply { text = NAME + " v" + Net.version(context) })
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(arrow, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = -dp(12) }); addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            }, gap(12)); addView(state, gap(8)); addView(note, gap(4)); addView(body, gap(24))
        }
        scroll = ScrollView(this).apply { isFillViewport = true; addView(page) }
        root = FrameLayout(this).apply { addView(scroll) }
        setContentView(root)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString("page", page); out.putString("about", about) }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent) }

    /** PC의 QR에서 왔으면 역할과 PC가 정해져 있다. 이미 PC를 연결한 폰의 역할은 바꾸지 않는다. */
    private fun readInvitation() {
        intent?.getStringExtra("page")?.let { if (it.isNotEmpty() && store.links.isNotEmpty()) { page = it; aiHome = null; aiDone = "" }; intent.removeExtra("page") }
        intent?.getStringExtra("widget")?.let { pc ->
            intent.removeExtra("widget")
            if (store.link(pc) != null) { page = ""; adding = null; open = pc; told = pc to Widgets.takeWhy(this, store, pc) }
        }
        val u = intent?.data ?: return
        intent.data = null
        val pc = u.getQueryParameter("pc").orEmpty()
        if (store.link(pc) != null) return
        if (store.links.isEmpty()) Role.entries.find { it.id == u.getQueryParameter("role") }?.let { store.role = it }
        adding = pc; begin("find")
        // 다른 앱도 이 주소를 적어 보낼 수 있으므로, 집 안의 주소일 때만 쓴다.
        where = u.getQueryParameter("host")?.takeIf { Regex("[0-9.]{7,15}").matches(it) }?.let { try { java.net.InetAddress.getByName(it) } catch (e: IOException) { null } }?.takeIf { it.isSiteLocalAddress }
    }

    override fun onResume() {
        super.onResume()
        visible = true; shown = true
        lives.values.forEach { if (it.goal == null) it.on = null } // 보지 않는 동안 바뀌었을 수 있다.
        readInvitation()
        RelayService.sync(this)
        UpdateJob.schedule(this)
        show()
        Rounds.start(this)
        if (wantInstall && packageManager.canRequestPackageInstalls()) install()
        wantInstall = false
        lookForAsks()
        if (store.seen != Net.version(this)) {
            if (store.seen.isNotEmpty() || store.links.isNotEmpty()) changes()
            store.seen = Net.version(this)
        }
        // 처리방침이 생기기 전부터 쓰던 사람에게 묻는다. 동의하지 않고 닫으면 다음에 다시 묻는다.
        if (!store.agreed && store.links.isNotEmpty()) privacy(true)
    }

    override fun onStop() { Widgets.paint(this, store); super.onStop() }
    override fun onPause() { visible = false; shown = false; round++; main.removeCallbacksAndMessages(null); super.onPause() }
    override fun onDestroy() { io.shutdownNow(); super.onDestroy() }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onBackPressed() = when {
        adding != null && store.links.isNotEmpty() -> { adding = null; show() }
        store.links.isEmpty() && step.isNotEmpty() -> { adding = null; begin(""); show() }
        page.isNotEmpty() -> back()
        else -> super.onBackPressed()
    }

    /** 한 단계 앞 화면으로 */
    private fun back() {
        when (page) {
            "pc", "ai", "open", "more", "contact" -> page = "settings"
            "connect" -> { page = "settings"; aiDone = "" }
            "history" -> page = "pc"
            "expiry" -> { store.expiryLater = true; page = "" }
            else -> page = ""
        }
        show()
    }

    internal fun go(to: String, id: String = "") { page = to; about = id; show(); scroll.scrollTo(0, 0) }

    internal fun show() {
        round++
        main.removeCallbacksAndMessages(null)
        pages.removeAllViews(); body = pages; skin = this
        val before = front?.sky?.look; clear()
        offering = false; relayPanel = null; relayShown = null
        state.visibility = View.VISIBLE; note.visibility = View.VISIBLE
        val links = store.links
        lives.keys.retainAll(links.map { it.id }.toSet())
        if (page.isEmpty() && links.isNotEmpty() && adding == null && willExpire() && !store.expiryLater) page = "expiry"
        if (page in setOf("pc", "history") && store.link(about) == null) page = "settings"
        whyPanel = null
        arrow.visibility = if (links.isNotEmpty() && adding == null && page in setOf("settings", "pc", "ai", "connect", "open", "more", "contact", "history")) View.VISIBLE else View.GONE
        val shown = links.find { it.id == open } ?: links.find { it.id == store.last } ?: links.firstOrNull()
        when {
            links.isEmpty() || adding != null -> startPage()
            page == "settings" -> settingsPage()
            page == "pc" -> pcPage(store.link(about)!!)
            page == "history" -> HistoryPage(this, store).show(store.link(about)!!)
            page == "pcs" && links.size > 1 -> pcsPage()
            page == "more" -> morePage()
            page == "next" -> nextPage()
            page == "spare" -> sparePage()
            page == "ai" -> aiPage()
            page == "connect" -> connectPage()
            page == "expiry" -> expiryPage()
            page == "kept" -> keptPage()
            page == "open" -> openPage()
            page == "contact" -> contactPage()
            shown != null -> { open = shown.id; told?.let { (pc, why) -> live(pc).note = why }; told = null; home(shown, before); refresh(shown.id, true); findNew(); offerUpdate() }
        }
        bars()
    }

    /** 밤하늘 화면을 걷어 낸다. */
    private fun clear() { root.getChildAt(1)?.let(root::removeView); front = null; listed.clear() }

    /** 첫 화면의 하늘은 시계와 아래쪽 막대 뒤까지 이어진다. */
    @Suppress("DEPRECATION")
    private fun bars() {
        val sky = root.childCount > 1
        scroll.visibility = if (sky) View.GONE else View.VISIBLE
        window.statusBarColor = if (sky) 0 else getColor(R.color.back); window.navigationBarColor = window.statusBarColor
        window.isNavigationBarContrastEnforced = false
        val light = if (!sky && resources.getBoolean(R.bool.light_bars)) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
        window.decorView.systemUiVisibility = light or if (sky) View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION else 0
    }

    /** 네트워크 작업을 뒤에서 하고, 화면이 그대로일 때만 결과를 그린다. */
    internal fun <T> background(work: () -> T, fail: (Exception) -> Unit, pc: Live? = null, done: (T) -> Unit) {
        val mine = round; val turn = pc?.turn
        io.execute {
            val r = try { Result.success(work()) } catch (e: IOException) { Result.failure(e) } catch (e: Refused) { Result.failure(e) }
            main.post { if (visible && mine == round && turn == pc?.turn) r.fold(done) { fail(it as Exception) } }
        }
    }

    // ---- 처음 연결과 PC 추가 ----

    private fun begin(to: String) { step = to; stepAt = System.currentTimeMillis(); found = emptyList(); if (to.isEmpty()) where = null }

    private fun nightSkin(): Context = createConfigurationContext(android.content.res.Configuration(resources.configuration).apply { uiMode = uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv() or android.content.res.Configuration.UI_MODE_NIGHT_YES })

    /** 밤하늘 바탕의 안내 화면. 위에 제목, 가운데에 그림, 아래에 버튼을 둔다. */
    private fun night(head: String, about: String, middle: View?, vararg buttons: View, big: String = "") {
        clear()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(28), dp(56), dp(28), dp(28))
            addView(text(26f, R.color.ink, true).apply { text = whole(head); gravity = Gravity.CENTER; setTextColor(WHITE); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE })
            if (about.isNotEmpty()) addView(text(16f, R.color.ink).apply { text = whole(about); gravity = Gravity.CENTER; setTextColor(SOFT); setLineSpacing(0f, 1.15f) }, gap(12))
            if (big.isNotEmpty()) addView(text(26f, R.color.ink, true).apply { text = big; gravity = Gravity.CENTER; setTextColor(WHITE); setTextIsSelectable(true) }, gap(28))
            addView(FrameLayout(context).apply { if (middle != null) addView(middle, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER)) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = dp(28); bottomMargin = dp(28) })
            buttons.forEachIndexed { i, b -> addView(b, gap(if (i == 0) 0 else 12)) }
        }
        cover(ScrollView(this).apply { isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER; addView(column) }) { v, top, bottom -> v.setPadding(0, top, 0, bottom) }
    }

    /** 시계와 아래쪽 막대 뒤까지 밤하늘로 덮는다. */
    private fun cover(view: View, inset: (View, Int, Int) -> Unit) {
        view.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF0D0F33.toInt(), 0xFF3A3478.toInt()))
        @Suppress("DEPRECATION") view.setOnApplyWindowInsetsListener { v, i -> inset(v, i.systemWindowInsetTop, i.systemWindowInsetBottom); i }
        root.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)); view.requestApplyInsets()
        bars()
    }

    private fun picture(view: View, high: Int, under: String = "") = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(view, LinearLayout.LayoutParams(MATCH_PARENT, dp(high)))
        if (under.isNotEmpty()) addView(text(17f, R.color.ink, true).apply { text = whole(under); gravity = Gravity.CENTER; setTextColor(WHITE) }, gap(18))
    }

    /** 처음에는 아무것도 묻지 않는다. 첫 폰은 늘 들고 다니는 폰이고, PC에 이미 폰이 있을 때만 어떻게 쓸지 묻는다. */
    private fun startPage() {
        skin = nightSkin()
        if (adding == null && step.isEmpty()) { store.role = null; hello(); return }
        if (!store.agreed && store.links.isEmpty()) { hello(); return } // QR로 열었어도 동의부터 받는다.
        when (step) { "install" -> installPage(); "help" -> helpPage(); "found" -> if (found.isEmpty()) findPage() else foundPage(); else -> findPage() }
        look()
    }

    private fun hello() {
        val foot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(28), 0, dp(28), dp(8))
            addView(text(28f, R.color.ink, true).apply { text = L("안녕하세요"); gravity = Gravity.CENTER; setTextColor(WHITE) })
            if (!store.agreed) addView(text(13f, R.color.ink).apply { text = duty(); gravity = Gravity.CENTER; setTextColor(SOFT) }, gap(14))
            addView(button(if (store.agreed) L("시작") else L("동의하고 시작"), true) { store.agreed = true; begin("find"); show() }, gap(if (store.agreed) 24 else 18))
            if (!store.agreed) addView(button(L("개인정보 처리방침")) { privacy(false) }, gap(12))
        }
        val view = HomeView(this, LinearLayout(this).apply { setPadding(0, dp(48), 0, 0) }, View(this), foot)
        view.sky.show(SkyView.Look.NIGHT, false)
        cover(view) { v, top, bottom -> (v as HomeView).run { insetTop = top; insetBottom = bottom; requestLayout() } }
        if (!store.agreed) return
        // 방금 QR 페이지를 열었던 폰이면 PC가 역할을 알려 준다. 그러면 묻지 않고 바로 연결한다.
        background({ Net.lan(this)?.discover(1200) { it.role.isNotEmpty() }?.find { it.role.isNotEmpty() } }, { }) { pc ->
            if (pc != null) { store.role = Role.entries.find { it.id == pc.role }; adding = pc.id; begin("find"); show() }
        }
    }

    /** 이미 연결한 PC가 있을 때는 언제든 그만둘 수 있다. */
    private fun quit() = if (store.links.isEmpty()) emptyArray() else arrayOf<View>(button(L("취소")) { adding = null; show() })

    private fun findPage(wifi: Boolean = true) {
        step = "find"
        night(if (wifi) L("PC를 찾고 있어요") else L("와이파이에 연결해 주세요"), if (wifi) L("잠시만 기다려 주세요.") else L("PC와 같은 와이파이여야 해요."),
            picture(MonitorView(this, false, wifi), 170), button(L("PC에 아직 설치 안 했어요")) { begin("install"); show() }, *quit())
    }

    private fun installPage() {
        val copy = button(L("주소 복사하기"), true) { }
        copy.setOnClickListener {
            getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText(NAME, "https://$SITE"))
            copy.text = L("복사했어요"); copy.postDelayed({ copy.text = L("주소 복사하기") }, 1800)
        }
        night(L("PC에 WakeRidge를\n설치해 주세요"), L("PC 인터넷 창에 이 주소를 적으세요."), picture(MonitorView(this, false), 130, L("설치하면 저절로 찾아요")),
            copy, button(L("설치했는데 연결이 안 돼요")) { begin("help"); show() }, *quit(), big = SITE)
    }

    private fun helpPage() {
        val all = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            listOf(L("PC에서 WakeRidge 열기") to L("PC가 켜져 있어야 해요."), L("같은 와이파이인지 보기") to L("폰을 집 와이파이에 연결해 주세요."),
                L("그래도 안 되면 QR 찍기") to L("PC의 \"+ 폰 추가\"를 누르고\n폰 카메라로 QR을 찍어 주세요.")).forEachIndexed { i, (todo, how) ->
                addView(text(16f, R.color.ink, true).apply { text = "${i + 1}"; gravity = Gravity.CENTER; setTextColor(SkyView.GROUND.toInt()); background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(WHITE) } },
                    LinearLayout.LayoutParams(dp(32), dp(32)).apply { gravity = Gravity.CENTER_HORIZONTAL; if (i > 0) topMargin = dp(32) })
                addView(text(19f, R.color.ink, true).apply { text = whole(todo); gravity = Gravity.CENTER; setTextColor(WHITE) }, gap(12))
                addView(text(16f, R.color.ink).apply { text = whole(how); gravity = Gravity.CENTER; setTextColor(SOFT) }, gap(4))
            }
        }
        night(L("이렇게 해 보세요"), "", all, button(L("다시 찾기"), true) { begin("find"); show() }, *quit())
    }

    private fun discover(ms: Int) = Net.lan(this)?.discover(ms, where)?.filter { store.link(it.id) == null }

    /** 어느 안내 화면에 있든 뒤에서 계속 찾는다. 찾으면 저절로 넘어간다. */
    private fun look() {
        background({ discover(1500) }, { main.postDelayed(::look, 2000) }) { now ->
            val all = now.orEmpty()
            val invited = all.find { it.id == adding }
            val shown = all.find { it.role.isNotEmpty() }?.takeIf { store.links.isEmpty() } // 이 폰으로 방금 QR 페이지를 열었던 PC
            if (invited != null || shown != null) {
                val pc = invited ?: shown!!
                Role.entries.find { it.id == pc.role }?.takeIf { store.links.isEmpty() }?.let { store.role = it }
                return@background connectTo(pc)
            }
            if (all.isNotEmpty()) { if (step != "found" || all.map { it.id to it.name } != found.map { it.id to it.name }) { step = "found"; found = all; foundPage() } }
            else if (step == "find") {
                if (now == null) findPage(false)
                else if (System.currentTimeMillis() - stepAt > 5000) { begin(if (adding.isNullOrEmpty()) "install" else "help"); if (step == "install") installPage() else helpPage() }
            }
            main.postDelayed(::look, 1500)
        }
    }

    private fun foundPage() {
        if (found.size == 1) return night(L("PC를 찾았어요"), L("연결을 누르고\nPC 화면에서 허용을 눌러 주세요."), picture(MonitorView(this, true), 170, found[0].name), button(L("연결"), true) { connectTo(found[0]) }, *quit())
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            for (pc in found) addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(76); setPadding(dp(22), dp(12), dp(16), dp(12)); background = shape(false)
                addView(text(18f, R.color.ink, true).apply { text = pc.name; setTextColor(WHITE) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(12) })
                addView(button(L("연결"), true) { connectTo(pc) }.apply { minWidth = dp(84); minimumWidth = dp(84); contentDescription = pc.name + " " + L("연결") }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            }, gap(if (childCount == 0) 0 else 12))
            addView(text(16f, R.color.ink).apply { text = whole(L("PC 이름은 그 PC의\nWakeRidge 창에 나와 있어요.")); gravity = Gravity.CENTER; setTextColor(SOFT) }, gap(28))
        }
        night(L("PC가 {0}대 있어요", found.size), L("연결할 PC를 골라 주세요."), list, *quit())
    }

    private fun connectTo(pc: Found) {
        round++; main.removeCallbacksAndMessages(null); step = "busy"
        if (store.links.isEmpty() && store.role == null && pc.used) return usePage(pc)
        ask(pc, store.role ?: Role.CARRY)
    }

    private fun usePage(pc: Found) {
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fun role(name: String, about: String, role: Role) = addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(24), dp(20), dp(24)); background = shape(false); isClickable = true; isFocusable = true; setOnClickListener { ask(pc, role) }
                addView(text(20f, R.color.ink, true).apply { text = name; gravity = Gravity.CENTER; setTextColor(WHITE) })
                addView(text(15f, R.color.ink).apply { text = whole(about); gravity = Gravity.CENTER; setTextColor(SOFT) }, gap(6))
            }, gap(if (childCount == 0) 0 else 14))
            role(L("들고 다닐 폰"), L("이 폰으로 PC를 켜고 꺼요"), Role.CARRY)
            role(L("집에 둘 폰"), L("밖에서도 PC를 켤 수 있게 해 줘요"), Role.HOME)
        }
        night(L("이 폰을 어떻게 쓸까요?"), L("{0}에 이미 연결된 폰이 있어요.", pc.name), list)
    }

    private fun ask(pc: Found, role: Role) {
        night(L("PC에서 허용을 눌러 주세요"), L("처음 한 번만 하면 돼요."), picture(MonitorView(this, true), 170, pc.name), button(L("취소")) { giveUp() })
        background({ Net.client(this)?.Pairing(pc, store.phoneId, store.me, role.id, if (role == Role.HOME) store.links.firstOrNull() else null) ?: throw IOException() }, { retry(it, pc, role) }) { numberPage(it, pc, role) }
    }

    private fun giveUp() { adding = null; if (store.links.isEmpty()) { store.role = null; begin("find") }; show() }

    /** 같은 와이파이의 다른 폰을 허용하지 않도록, PC의 창에 보이는 것과 같은 숫자를 보여 준다. */
    private fun numberPage(p: Client.Pairing, pc: Found, role: Role) {
        night(L("PC에서 허용을 눌러 주세요"), L("PC에도 이 숫자가 보여야 해요."), picture(MonitorView(this, true), 170, pc.name), button(L("취소")) { giveUp() }, big = p.number)
        wait(p, pc, role)
    }

    private fun wait(p: Client.Pairing, pc: Found, role: Role) {
        background({ p.result() }, { retry(it, pc, role) }) { link ->
            if (link == null) { main.postDelayed({ wait(p, pc, role) }, 1000); return@background }
            val first = store.links.isEmpty()
            store.role = role; store.add(link)
            adding = null; begin(""); open = link.id; page = ""
            RelayService.sync(this)
            if (role == Role.HOME) return@background show()
            store.fresh += link.id
            background({ Rounds.settle(applicationContext, store, link.id) }, { show() }) {
                Rounds.start(this, true)
                if (first && store.link(link.id)?.relayId.isNullOrEmpty()) page = "next"
                show()
            }
        }
    }

    private fun retry(e: Exception, pc: Found, role: Role) {
        val what = when ((e as? Refused)?.reason) {
            "denied" -> L("PC에서 연결을 거절했어요")
            "busy" -> L("PC가 다른 요청을 처리하고 있어요")
            "old_pc" -> L("PC 프로그램이 옛 버전이에요")
            "expired" -> L("허용할 시간이 지났어요")
            else -> L("PC와 연결이 끊겼어요")
        }
        night(what, if ((e as? Refused)?.reason == "old_pc") L("PC의 WakeRidge를 업데이트한 뒤\n다시 연결해 주세요.") else L("잠시 뒤 다시 시도해 주세요."), picture(MonitorView(this, false), 170, pc.name), button(L("다시 연결"), true) { ask(pc, role) }, button(L("취소")) { giveUp() })
    }

    /** 첫 PC를 연결한 직후. 집에 둘 폰은 나중에 연결해도 된다. */
    private fun nextPage() {
        skin = nightSkin()
        val two = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            for ((sun, name) in listOf(true to L("들고 다닐 폰"), false to L("집에 둘 폰"))) addView(picture(PhoneView(context, sun), 120, name), LinearLayout.LayoutParams(dp(130), WRAP_CONTENT))
        }
        night(L("이제 집에서 켤 수 있어요"), L("밖에서도 켜려면\n안 쓰는 폰 한 대를 집에 두세요."), two, button(L("집에 둘 폰 연결하기"), true) { go("spare") }, button(L("나중에 하기")) { go("") })
    }

    private fun sparePage() {
        title.text = L("집에 둘 폰 연결하기"); state.visibility = View.GONE
        note.text = L("안 쓰는 폰 한 대면 돼요. 충전기에 꽂아 두세요.")
        body.addView(steps(L("PC에서 WakeRidge 열기") to "", L("집에 두는 폰의 '연결하기' 누르기") to L("PC 화면에 QR이 나와요."), L("집에 둘 폰의 카메라로 QR 찍기") to L("그 폰이 집 와이파이에 연결돼 있어야 해요.")))
        body.addView(button(L("확인"), true) { go("") }, gap(20))
    }

    private fun morePage() {
        title.text = L("PC 더 연결하기"); state.visibility = View.GONE; note.visibility = View.GONE
        fun part(name: String, about: String, vararg all: String) {
            body.addView(text(17f, R.color.ink, true).apply { text = name }, gap(if (body.childCount == 0) 0 else 26))
            if (about.isNotEmpty()) body.addView(text(14f, R.color.sub).apply { text = about }, gap(2))
            body.addView(steps(*all.map { it to "" }.toTypedArray()), gap(10))
        }
        part(L("같은 집에 있는 PC"), "", L("그 PC에 WakeRidge 설치"), L("내 폰으로 QR 찍기"))
        part(L("다른 곳에 있는 PC"), L("사무실, 부모님 댁"), L("그 PC에 WakeRidge 설치"), L("내 폰으로 QR 찍기"), L("그곳에 둘 안 쓰는 폰 한 대 연결하기"))
        body.addView(button(L("같은 와이파이에서 PC 찾기")) { page = ""; adding = ""; begin("find"); show() }, gap(24))
    }

    /** 장소별로 모든 PC와 그 상태를 보여 주고, 고르면 바로 그 PC로 바뀐다. */
    private fun pcsPage() {
        skin = nightSkin()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(16), dp(28))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(text(22f, R.color.ink, true).apply { text = L("어떤 PC를 볼까요?"); setTextColor(WHITE) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(4); marginEnd = dp(12) })
                addView(pill(L("닫기")) { go("") })
            })
            for (place in store.places()) {
                addView(text(15f, R.color.ink, true).apply { text = place[0].place.name; setTextColor(SOFT) }, gap(26).apply { marginStart = dp(4) })
                for (l in place) {
                    val face = OrbView(context); val state = text(14f, R.color.ink).apply { setTextColor(SOFT) }
                    addView(LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(72); setPadding(dp(14), dp(10), dp(16), dp(10)); background = shape(false, l.id == open); isSelected = l.id == open
                        isClickable = true; isFocusable = true; setOnClickListener { open = l.id; store.last = l.id; go("") }
                        addView(face, LinearLayout.LayoutParams(dp(46), dp(46)))
                        addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(text(18f, R.color.ink, true).apply { text = l.name; setTextColor(WHITE) }); addView(state, gap(2)) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(16) })
                    }, gap(10))
                    listed[l.id] = { val v = live(l.id); face.on = v.on; state.text = when (v.on) { true -> L("켜져 있어요#목록"); false -> L("꺼져 있어요#목록"); null -> v.state } }
                }
            }
        }
        listed.values.forEach { it() }
        cover(ScrollView(this).apply { isFillViewport = true; addView(column) }) { v, top, bottom -> v.setPadding(0, top, 0, bottom) }
        store.links.forEach { refresh(it.id, true) }
    }

    /** 같은 와이파이에 아직 연결하지 않은 PC가 있으면 바로 연결할 수 있게 보여 준다. */
    private fun findNew() {
        background({ discover(1500) }, { }) { found ->
            found?.forEachIndexed { i, pc -> body.addView(button(L("새 PC 연결: {0}", pc.name), true) { adding = pc.id; begin("find"); show() }, i, gap(0).apply { bottomMargin = dp(12) }) }
        }
    }

    // ---- 앱 업데이트 ----

    /** PC에 새 앱이 있으면 미리 받아 두고, 누르면 설치한다. */
    private fun offerUpdate() {
        if (offering) return
        offering = true
        background({ Updater.fetch(this, store) }, { offering = false }) { version ->
            if (version == null) { offering = false; return@background }
            body.addView(updateButton(version), 0, gap(0).apply { bottomMargin = dp(20) })
        }
    }

    private fun updateButton(version: String) = button(L("v{0} 업데이트", version), true) {
        if (packageManager.canRequestPackageInstalls()) install()
        else confirm(L("처음 한 번만 하면 돼요. 다음 화면에서 이 앱의 설치를 허용해 주세요."), L("계속")) {
            wantInstall = true
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
        }
    }

    /** 설정의 앱 칸. 확인하거나 받는 동안 상태를 바로 보여 준다. */
    private fun appGroup() {
        val group = group(L("앱"))
        val status = text(16f, R.color.ink); val detail = text(14f, R.color.sub); val version = Updater.readyVersion(this); val mine = round
        val check = if (version != null) updateButton(version) else button(L("지금 확인")) { background({ Updater.fetch(applicationContext, store, true) }, { }) { if (it != null) show() } }
        check.minHeight = dp(44); check.minimumHeight = dp(44); check.setPadding(dp(16), 0, dp(16), 0)
        group.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(18), dp(12), dp(14), dp(12))
            addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(status); addView(detail, gap(2)) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(10) })
            addView(check, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        })
        line(group)
        group.addView(Switch(this).apply {
            text = L("자동 업데이트"); textSize = 16f; setTextColor(getColor(R.color.ink)); typeface = resources.getFont(R.font.pretendard); minHeight = dp(56); setPadding(dp(18), 0, dp(14), 0)
            isChecked = store.autoUpdate; setOnCheckedChangeListener { _, on -> store.autoUpdate = on }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        row(group, L("확인 주기"), Updater.periodLabel("${store.updateDays}")) { pick(L("새 버전 확인 주기"), Updater.PERIODS, "${store.updateDays}", Updater::periodLabel) { store.updateDays = it.toInt() } }
        row(group, L("바뀐 점")) { changes() }
        row(group, L("개인정보 처리방침")) { privacy(false) }
        row(group, L("오픈소스 정보")) { go("open") }
        row(group, L("문의하기")) { go("contact") }
        fun tick() {
            if (mine != round) return
            status.text = Updater.status(store, version != null)
            detail.text = listOf("v" + Net.version(this), Updater.checked(store)).filter { it.isNotEmpty() }.joinToString(" · ")
            check.isEnabled = !Updater.busy; check.alpha = if (Updater.busy) .5f else 1f
            main.postDelayed(::tick, 500)
        }
        tick()
    }

    private fun install() { val file = Updater.ready(this) ?: return; io.execute { Updater.install(applicationContext, file) } }

    /** 이번 버전에서 바뀐 점. 글은 빈 줄로 나뉘고, 나뉜 곳의 첫 줄이 작은 제목이다. */
    private fun changes() {
        val parts = assets.open("changes.${Words.now}.txt").bufferedReader().readText().trim().substringBefore("\n\nv").split("\n\n")
        val was = skin
        skin = this
        val words = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(24), dp(24), dp(4))
            addView(text(14f, R.color.sub).apply { text = L("바뀐 점") })
            addView(text(28f, R.color.ink, true).apply { text = parts[0] }, gap(2))
            parts.drop(1).forEachIndexed { i, part ->
                if (i > 0) addView(View(context).apply { setBackgroundColor(getColor(R.color.line)) }, gap(20).apply { height = dp(1) })
                val lines = part.lines()
                addView(text(14f, R.color.accent, true).apply { text = lines[0] }, gap(20))
                lines.drop(1).forEach { addView(text(16f, R.color.ink).apply { text = whole(it); setLineSpacing(0f, 1.15f) }, gap(10)) }
            }
        }
        lateinit var dialog: AlertDialog
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // 글이 길면 글만 넘겨 보고, 버튼은 늘 보인다.
            addView(ScrollView(context).apply { overScrollMode = View.OVER_SCROLL_NEVER; addView(words) }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f))
            addView(button(L("확인"), true) { dialog.dismiss() }, gap(20).apply { marginStart = dp(24); marginEnd = dp(24); bottomMargin = dp(24) })
        }
        skin = was
        dialog = AlertDialog.Builder(this).setView(box).create()
        dialog.window?.setBackgroundDrawable(InsetDrawable(GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(getColor(R.color.card)) }, dp(20)))
        dialog.show()
    }

    private fun duty() = L("보안에 신경 썼지만 완벽하게 보장할 수는 없어요.\n쓰다가 생긴 손해는 법이 허용하는 범위에서 책임지지 않아요.")

    /** 개인정보 처리방침. asking이면 읽고 동의를 받는다. */
    private fun privacy(asking: Boolean) {
        // 문서의 제목 표시를 빼고 읽기 좋은 글로 바꾼다.
        val words = assets.open("privacy.${Words.now}.md").bufferedReader().readText().trim().lines().drop(2)
            .joinToString("\n") { if (it.startsWith("- ")) "• " + it.drop(2) else it.removePrefix("## ") }
        AlertDialog.Builder(this).setTitle(if (asking) L("개인정보 처리방침에 동의해 주세요") else L("개인정보 처리방침")).setMessage(if (asking) duty() + "\n\n" + words else words)
            .setPositiveButton(if (asking) L("동의") else L("확인")) { _, _ -> if (asking) store.agreed = true }.show()
    }

    companion object {
        /** 앱 화면이 보이는 중이면 참. 보고 있을 때는 묻지 않고 설치하지 않는다. */
        @Volatile var shown = false
            private set
        private const val WHITE = -1
        private const val SOFT = 0xD9FFFFFF.toInt()
        /** PC 프로그램을 받는 곳 */
        private const val MAIL = "bongbono.dev@gmail.com"
        private const val SITE = "wakeridge.github.io"
    }

    // ---- 첫 화면 ----

    private fun home(link: Link, before: SkyView.Look?) {
        val v = live(link.id)
        skin = nightSkin()
        // 상태와 알림은 능선 아래에 둔다. 알림은 문제가 있을 때만 나온다.
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val stateView = text(26f, R.color.ink, true).apply { gravity = Gravity.CENTER; setTextColor(WHITE); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        val noteView = text(15f, R.color.ink).apply { gravity = Gravity.CENTER; setTextColor(SOFT) }
        val again = button(L("다시 연결"), true) { reconnect(v.id) }
        val askAi = button(L("안 켜지면 AI에게 물어보기")) {
            copy(Ais.wakeQuestion((store.link(v.id)?.facts.orEmpty() + "\n" + L("상황: {0}에서 폰으로 켜기를 눌렀는데 안 켜짐", label(store.link(v.id)?.mode ?: Mode.SLEEP))).trim()))
        }
        val why = button(L("왜 안 될까요?")) { findOut(v) }
        val problem = text(14f, R.color.ink).apply { gravity = Gravity.CENTER; setTextColor(SOFT); setPadding(dp(16), dp(12), dp(16), dp(12)); background = shape(false) }
        val foot = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(24), 0, dp(24), 0)
                addView(stateView); addView(noteView, gap(6)); addView(again, gap(16)); addView(why, gap(16)); addView(askAi, gap(16)); addView(problem, gap(16)); addView(body, gap(16))
            })
        }
        val orb = View(this).apply { background = RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), null, GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(-1) }); isFocusable = true; setOnClickListener { touch(v) } }
        val view = HomeView(this, bar(link), orb, foot)
        before?.let { view.sky.show(it, false) }
        cover(view) { h, top, bottom -> (h as HomeView).run { insetTop = top; insetBottom = bottom; requestLayout() } }
        front = Front(view.sky, orb, stateView, noteView, again, askAi, why, problem)
        if (store.role == Role.HOME) relaySection()
        paint(v)
    }

    private fun pill(label: CharSequence, click: () -> Unit) = text(16f, R.color.ink, true).apply {
        text = label; gravity = Gravity.CENTER; minHeight = dp(44); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(18), dp(5), dp(18), dp(5)); setTextColor(WHITE)
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(0x33FFFFFF) }, null)
        isClickable = true; isFocusable = true; setOnClickListener { click() }
    }

    /** 맨 위 줄. PC가 여러 대면 이름을 눌러 고른다. */
    private fun bar(link: Link) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(10), dp(8), dp(10))
        val name = if (store.links.size == 1) text(20f, R.color.ink, true).apply { text = link.name; setTextColor(WHITE); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(8), 0, 0, 0) }
            else pill(titleOf(link)) { go("pcs") }.apply { contentDescription = titleOf(link) + ", " + L("다른 PC 보기") }
        addView(FrameLayout(context).apply { addView(name, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER_VERTICAL)) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(12) })
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_gear); setPadding(dp(11), dp(11), dp(11), dp(11)); contentDescription = L("설정"); isFocusable = true
            background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, null); setOnClickListener { go("settings") }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
    }
    /** 장소가 둘 이상이면 어느 곳의 PC인지도 적는다. */
    private fun titleOf(l: Link) = l.name + (if (store.places().size < 2 || l.place.name.isEmpty()) "" else " · " + l.place.name) + "  ▾"

    /** 해나 달을 눌렀을 때. 상태를 모르면 다시 확인한다. */
    private fun touch(v: Live) {
        if (v.goal != null) return
        when (v.on) { true -> turnOff(v); false -> wake(v); null -> { v.turn++; v.state = L("확인하는 중"); v.note = ""; paint(v); refresh(v.id, true) } }
    }

    private fun roleName() = if (store.role == Role.HOME) L("집에 두는 폰") else L("들고 다니는 폰")

    // ---- 설정 ----

    /** 제목이 있는 묶음. 줄은 [row]로 넣는다. */
    internal fun group(title: String): LinearLayout {
        body.addView(text(14f, R.color.sub, true).apply { text = title }, gap(if (body.childCount == 0) 0 else 26).apply { marginStart = dp(4) })
        return LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = shape(false); clipToOutline = true }.also { body.addView(it, gap(8)) }
    }

    internal fun line(group: LinearLayout) { if (group.childCount > 0) group.addView(View(this).apply { setBackgroundColor(getColor(R.color.line)) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply { marginStart = dp(18); marginEnd = dp(18) }) }

    /** 왼쪽에 이름, 오른쪽에 지금 값. 누르면 바꾼다. */
    internal fun row(group: LinearLayout, name: String, value: String = "", small: String = "", color: Int = R.color.ink, click: (() -> Unit)?) {
        line(group)
        group.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(56); setPadding(dp(18), dp(10), dp(16), dp(10))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(16f, color, color != R.color.ink).apply { text = name })
                if (small.isNotEmpty()) addView(text(14f, R.color.sub).apply { text = small }, gap(2))
            }, LinearLayout.LayoutParams(if (value.isEmpty()) 0 else WRAP_CONTENT, WRAP_CONTENT, if (value.isEmpty()) 1f else 0f))
            if (value.isNotEmpty()) addView(text(16f, R.color.sub).apply { text = value; gravity = Gravity.END; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(16) })
            if (click != null) {
                if (color == R.color.ink) addView(text(18f, R.color.sub).apply { text = "›" }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(10) })
                background = RippleDrawable(ColorStateList.valueOf(0x33808080), null, android.graphics.drawable.ColorDrawable(-1)); isClickable = true; isFocusable = true; setOnClickListener { click() }
            }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun settingsPage() {
        title.text = L("설정")
        state.visibility = View.GONE; note.visibility = View.GONE
        val phone = group(L("이 폰"))
        row(phone, L("이름"), store.me.name) { edit(Triple(L("이 폰"), store.me.name) { n -> store.me = store.me.changed(n) }) }
        row(phone, L("역할"), roleName()) {
            val home = store.role != Role.HOME
            confirm(if (home) L("이 폰을 집에 두는 폰으로 바꿀까요? 충전기에 꽂아 두고 쓰는 폰이에요.") else L("이 폰을 들고 다니는 폰으로 바꿀까요? 밖에서도 켜려면 집에 둘 다른 폰이 필요해요."), L("바꾸기")) { change(if (home) Role.HOME else Role.CARRY) }
        }
        if (store.role == Role.HOME && store.relay) {
            val relay = group(L("밖에서 쓰기"))
            row(relay, if (store.paused) L("잠시 멈췄어요") else if (relayReady()) L("밖에서 쓸 준비가 됐어요.") else L("밖에서 접속 준비 중"), click = null)
            if (store.paused) row(relay, L("다시 시작"), color = R.color.accent) { page = ""; pause(false) }
            else row(relay, L("잠시 멈추기"), color = R.color.accent) { confirm(L("잠시 멈출까요? 다시 시작할 때까지 밖에서 켤 수 없어요."), L("멈추기")) { pause(true) } }
        }
        val pcs = group(L("연결된 PC"))
        for (l in store.links) row(pcs, l.name) { go("pc", l.id) }
        row(pcs, L("PC 더 연결하기"), color = R.color.accent) { go("more") }
        val list = group(L("연결된 AI"))
        paintAis(list)
        watchAis { if (page == "settings") paintAis(list) }
        val screen = group(L("화면"))
        row(screen, L("언어"), Words.label(store.language)) { pick(L("언어"), Words.LANGUAGES, store.language, Words::label) { store.language = it } }
        row(screen, L("밝은 화면, 어두운 화면"), Words.themeLabel(store.theme)) { pick(L("화면 모드"), Words.THEMES, store.theme, Words::themeLabel) { store.theme = it } }
        appGroup()
    }

    /** 역할을 바꾼다. 연결된 PC가 모두 알아야 해서 집 와이파이에서 PC가 켜져 있을 때만 된다. */
    private fun change(to: Role) {
        val before = store.role ?: return
        val all = store.links
        Toast.makeText(this, L("바꾸는 중이에요."), Toast.LENGTH_SHORT).show()
        background({
            val done = mutableListOf<Link>()
            try {
                for (l in all) { if (!Net.remote(this, store, l.id).sendDirect("/role/${to.id}")) throw IOException(); done += l }
            } catch (e: Exception) { // 한 대라도 안 되면 모두 그대로 둔다.
                for (l in done) try { Net.remote(this, store, l.id).sendDirect("/role/${before.id}") } catch (x: IOException) { } catch (x: Refused) { }
                throw e
            }
        }, { e ->
            AlertDialog.Builder(this).setMessage(when {
                e is Refused && e.reason == "has_home" -> L("이미 집에 두는 폰이 있어요. PC에서 그 폰의 연결을 먼저 끊어 주세요.")
                e is Refused -> L("PC 프로그램을 먼저 업데이트해 주세요.")
                else -> L("집 와이파이에서, 연결된 PC를 모두 켜 놓고 다시 해 주세요.")
            }).setPositiveButton(L("확인"), null).show()
        }) {
            store.role = to; all.forEach { l -> store.edit(l.id) { it.copy(home = to == Role.HOME, relays = emptyList(), relayId = "", relayName = "", relayProblem = "") } }
            store.relay = false; store.paused = false; store.sent = emptyMap(); ais = null; page = ""
            RelayService.sync(this); Rounds.start(this, true)
            show()
        }
    }

    private fun pcPage(link: Link) {
        title.text = link.name
        state.visibility = View.GONE; note.visibility = View.GONE
        val off = group(L("끄기#동작"))
        row(off, L("끄기 방식"), label(link.mode), if (link.pendingMode != null) L("PC와 연결되면 프로그램에도 적용돼요.") else "") {
            pick(L("끄기 방식"), Mode.entries.map { it.id }, link.mode.id, { label(Mode.of(it)!!) }, ::show) { id -> store.edit(link.id) { it.copy(mode = Mode.of(id)!!, pendingMode = Mode.of(id)) } }
        }
        row(off, L("PC 다시 시작")) { confirm(L("PC를 다시 시작할까요? ({0})", link.name), L("다시 시작")) {
            fun tell(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
            background({ Net.remote(this, store, link.id).also { it.until = System.currentTimeMillis() + SOON }.send("/do/restart") }, { tell(why(it).second) }) { tell(L("10초 뒤 다시 시작해요. PC에서 취소할 수 있어요.")) }
        } }
        val use = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = shape(false); clipToOutline = true }.also { body.addView(it, gap(20)) }
        row(use, L("사용 이력")) { go("history", link.id) }
        if (link.pendingMode != null) background({ update(link.id, true) }, { }) { if (store.link(link.id)?.pendingMode == null) show() }
        val names = group(L("이름"))
        row(names, L("PC"), link.name) { edit(Triple(L("PC"), link.name) { n -> store.edit(link.id) { it.copy(name = n, nameAt = Named(it.name, it.nameAt).changed(n).at) } }) }
        // 장소와 집에 두는 폰의 이름은 같은 집의 PC가 함께 쓴다.
        val same = store.places().first { p -> p.any { it.id == link.id } }
        row(names, L("장소"), link.place.name) { edit(Triple(L("장소"), link.place.name) { n -> val new = same.map { it.place }.maxByOrNull { it.at }!!.changed(n); same.forEach { l -> store.edit(l.id) { it.copy(place = new) } } }) }
        if (link.relayName.isNotEmpty() && store.role != Role.HOME) row(names, L("집에 두는 폰"), link.relayName, low(link).ifEmpty { L(link.relayProblem) }.ifEmpty { L("밖에서 쓸 준비가 됐어요.") }) {
            edit(Triple(L("집에 두는 폰"), link.relayName) { n -> same.filter { it.relayName.isNotEmpty() }.forEach { l -> store.edit(l.id) { it.copy(relayName = n, relayAt = Named(it.relayName, it.relayAt).changed(n).at) } } })
        }
        else if (store.role != Role.HOME) row(names, L("집에 둘 폰 연결하기"), small = L("집에 두는 폰이 없어 집 안에서만 쓸 수 있어요.")) { go("spare") }
        if (link.version.isNotEmpty() && Net.older(link.version, Net.version(this))) row(group(L("PC 프로그램")), "v" + link.version, small = L("PC 프로그램도 v{0}으로 업데이트할 수 있어요. 지금 그대로도 작동해요.", Net.version(this)), click = null)
        val end = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = shape(false); clipToOutline = true }.also { body.addView(it, gap(28)) }
        row(end, L("연결 끊기"), color = R.color.power_off) { confirm(L("{0}: 연결을 끊을까요?", link.name), L("끊기")) { page = "settings"; disconnect(link.id) } }
    }

    /** 앱과 PC 프로그램에 들어 있는 다른 사람의 프로그램들. 누르면 저작권 글을 보여 준다. */
    private fun openPage() {
        title.text = L("오픈소스 정보"); state.visibility = View.GONE
        note.text = L("이 앱과 PC 프로그램이 함께 쓰는 프로그램과 글꼴이에요. 누르면 저작권 글이 나와요.")
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = shape(false); clipToOutline = true }.also { body.addView(it) }
        for ((name, kind, read) in Notices.all(this)) row(list, name, small = kind) {
            AlertDialog.Builder(this).setTitle(name).setMessage(read()).setPositiveButton(L("확인"), null).show()
        }
    }

    private fun contactPage() {
        title.text = L("문의하기"); state.visibility = View.GONE
        note.text = L("안 되는 점이나 바라는 점을 알려 주세요.")
        fun way(name: String, about: String, primary: Boolean, click: () -> Unit) {
            body.addView(button(name, primary, click), gap(if (body.childCount == 0) 0 else 24))
            body.addView(text(14f, R.color.sub).apply { text = whole(about); gravity = Gravity.CENTER }, gap(8))
        }
        way(L("메일 보내기"), MAIL, true, ::mail)
        way(L("GitHub에 글 남기기"), L("누구나 볼 수 있어요. GitHub 계정이 필요해요."), false) { visit("https://github.com/Bongbono/wakeridge/issues") }
        body.addView(text(14f, R.color.sub).apply { text = whole(L("보안 문제는 메일로 알려 주세요.")); gravity = Gravity.CENTER }, gap(32))
    }

    /** 앱과 안드로이드의 버전만 미리 적어 둔다. 보내는 것은 사용자가 메일 앱에서 한다. */
    private fun mail() {
        val body = "\n\n\n$NAME v${Net.version(this)}, Android ${Build.VERSION.RELEASE}"
        try { startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$MAIL?subject=${Uri.encode(L("WakeRidge 문의"))}&body=${Uri.encode(body)}"))) }
        catch (e: android.content.ActivityNotFoundException) {
            getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText(NAME, MAIL))
            Toast.makeText(this, L("메일 앱이 없어서 주소를 복사했어요."), Toast.LENGTH_LONG).show()
        }
    }

    private fun copy(text: String) {
        getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("PC", text))
        Toast.makeText(this, L("복사했어요. AI에게 붙여넣어 주세요."), Toast.LENGTH_LONG).show()
    }

    // ---- 연결된 AI ----

    private fun homes() = Ais.homes(this, store)

    /** 화면이 바뀔 때까지 10초마다 목록을 다시 읽는다. */
    private fun watchAis(then: () -> Unit) {
        background({ homes().map { it to it.state() } }, { if (ais == null) { ais = emptyList(); then() } }) {
            if (ais?.map { a -> a.second } != it.map { a -> a.second }) { ais = it; then() }
            main.postDelayed({ watchAis(then) }, 10_000)
        }
    }

    private fun paintAis(group: LinearLayout) {
        group.removeAllViews()
        val all = ais
        if (all == null && homes().isNotEmpty()) row(group, L("확인하는 중"), click = null)
        for ((_, s) in all.orEmpty()) for (a in s.list) row(group, a.name, small = if (a.old) L("새 주소를 넣어 주세요") else Ais.last(a.did, a.seen)) { go("ai", a.id) }
        row(group, "+ " + L("AI 연결"), color = R.color.accent) { connect() }
    }

    private fun connect() {
        // 집에 두는 폰 하나에만 연결하면 다른 장소의 PC도 다룰 수 있으므로 어디에 연결할지 묻지 않는다.
        aiHome = ais?.firstOrNull { it.second.list.isNotEmpty() }?.first ?: homes().let { all -> all.find { h -> h.links.any { it.id == open } } ?: all.firstOrNull() }
        aiDone = ""; go("connect")
    }

    /** 앱을 열었을 때 허용을 기다리는 AI가 있으면 바로 보여 준다. */
    private fun lookForAsks() {
        if (page == "connect" || store.links.isEmpty() || adding != null) return
        background({ homes().firstOrNull { it.state().asks.isNotEmpty() } }, { }) { if (it != null && page != "connect") { aiHome = it; aiDone = ""; go("connect") } }
    }

    private fun aiPage() {
        val (home, ai) = ais.orEmpty().firstNotNullOfOrNull { (h, s) -> s.list.find { it.id == about }?.let { h to it } } ?: run { page = "settings"; return show() }
        title.text = ai.name
        state.visibility = View.GONE; note.visibility = View.GONE
        if (ai.old) body.addView(card(null).apply {
            addView(text(17f, R.color.ink, true).apply { text = L("새 주소를 넣어 주세요") })
            addView(text(15f, R.color.sub).apply { text = L("집에 두는 폰의 주소가 바뀌어 연결이 끊겼어요. AI에서 다시 연결해 주세요.") }, gap(4))
            addView(button(L("새 주소로 연결하기"), true) { aiHome = home; aiDone = ""; go("connect") }, gap(14))
        })
        val did = group(L("최근에 한 일"))
        if (ai.did.isEmpty()) row(did, Ais.last(ai.did, ai.seen), click = null)
        for (d in ai.did.take(8)) row(did, d.name + "  " + if (d.on) L("켜기") else L("끄기#동작"), Ais.ago(d.at), click = null)
        val can = group(L("이 AI가 할 수 있는 일"))
        row(can, L("상태 보기, 켜기, 절전이나 끄기"), click = null)
        val more = group(L("관리"))
        fun change(work: (AiHome) -> Unit, after: () -> Unit) = background({ work(home); homes().map { it to it.state() } }, { e -> Toast.makeText(this, trouble(e), Toast.LENGTH_LONG).show() }) { ais = it; after() }
        row(more, L("이름"), ai.name) { edit(Triple(L("AI"), ai.name) { n -> change({ it.rename(ai.id, n) }) { show() } }) }
        row(more, L("연결 끊기"), color = R.color.power_off) { confirm(L("{0}: 연결을 끊을까요?", ai.name), L("끊기")) { change({ it.cut(ai.id) }) { go("settings") } } }
    }

    private fun trouble(e: Exception) = if (e is Refused) L("집에 두는 폰과 연결에 문제가 있어요") else e.message?.let { L(it) } ?: L("인터넷 연결을 확인해 주세요.")

    private fun steps(vararg all: Pair<String, String>) = card(null).apply {
        all.forEachIndexed { i, (todo, how) ->
            addView(LinearLayout(context).apply {
                addView(text(15f, R.color.on_accent, true).apply { text = "${i + 1}"; gravity = Gravity.CENTER; background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(getColor(R.color.accent)) } }, LinearLayout.LayoutParams(dp(28), dp(28)))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text(16f, R.color.ink, true).apply { text = todo })
                    if (how.isNotEmpty()) addView(text(14f, R.color.sub).apply { text = how }, gap(2))
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(14); topMargin = dp(2) })
            }, gap(if (i == 0) 0 else 18))
        }
    }

    private fun connectPage() {
        val home = aiHome ?: homes().firstOrNull()?.also { aiHome = it }
        state.visibility = View.GONE; note.text = ""
        fun head(name: String, about: String) { title.text = name; note.text = about; note.visibility = if (about.isEmpty()) View.GONE else View.VISIBLE }
        head(L("AI와 연결하기"), L("AI가 PC를 켜고 끌 수 있게 돼요."))
        if (aiDone.isNotEmpty()) {
            head("✓ " + L("{0}가 연결됐어요", aiDone), L("이렇게 말해 보세요."))
            body.addView(card(null).apply { addView(text(18f, R.color.ink, true).apply { text = "“" + L("내 PC 켜져 있어?") + "”"; gravity = Gravity.CENTER }) })
            body.addView(button(L("확인"), true) { aiDone = ""; go("settings") }, gap(20))
            return
        }
        if (home == null) return head(L("AI와 연결하기"), L("집에 두는 폰을 먼저 연결해 주세요. AI는 그 폰을 거쳐 PC를 켜고 꺼요."))
        val place = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also { body.addView(it) }
        var drawn: Any? = null
        fun paint(s: AiState) {
            asks = s.asks
            // 적던 숫자가 지워지지 않게, 요청이 더 와도 화면을 새로 그리지 않는다.
            val now = listOf(s.url, asks.isEmpty())
            if (now == drawn) return
            drawn = now
            place.removeAllViews()
            if (asks.isNotEmpty()) return askPage(home, place, ::head)
            if (s.url.isEmpty()) return head(L("AI와 연결하기"), L("집에 두는 폰이 아직 준비되지 않았어요. 그 폰의 앱에서 밖에서 쓸 준비를 먼저 마쳐 주세요."))
            head(L("AI와 연결하기"), L("AI가 PC를 켜고 끌 수 있게 돼요."))
            pickAi(place, s.url)
        }
        fun watch(first: Boolean) = background({ if (first) home.open(); home.state() }, { e -> if (drawn == null) head(L("AI와 연결하기"), trouble(e)); again { watchAgain?.invoke() } }) { paint(it); again { watchAgain?.invoke() } }
        watchAgain = { watch(false) }
        watch(true)
    }
    private var ai = "Claude"

    /** AI를 고르면 그 AI에서 할 일만 순서대로 보여 준다. 버튼 이름은 각 회사의 도움말(2026-12)에서 가져왔다. */
    private fun pickAi(place: LinearLayout, url: String) {
        place.removeAllViews()
        note.text = L("어떤 AI를 쓰세요?")
        val names = listOf("Claude", "ChatGPT", "Gemini", "")
        for (pair in names.chunked(2)) place.addView(LinearLayout(this).apply {
            for ((i, n) in pair.withIndex()) addView(button(n.ifEmpty { L("다른 AI") }) { ai = n; pickAi(place, url) }.apply {
                isSelected = n == ai; background = shape(false, isSelected); setTextColor(getColor(if (isSelected) R.color.accent else R.color.ink))
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(8) })
        }, gap(if (pair[0] == names[0]) 0 else 8))
        val last = L("이 앱으로 돌아와 허용 누르기") to L("AI 화면에 보이는 두 자리 숫자를 적어 주세요.")
        val copied = L("주소는 이미 복사돼 있어요.")
        place.addView(when (ai) {
            "Claude" -> steps(L("추가 누르고 커스텀 커넥터 추가 고르기") to L("아래 버튼으로 열리는 페이지에 있어요."), L("주소 붙여넣고 계속, 추가 누르기") to copied + " " + L("연결이 보이면 누르세요."), last)
            "" -> steps(L("AI 설정에서 커넥터나 MCP 찾기") to L("AI마다 이름이 조금 달라요."), L("주소 붙여넣기") to L("아래 버튼으로 복사하세요."), last)
            // 이 둘은 폰에서는 주소를 넣을 수 없고, 컴퓨터의 인터넷 창에서만 된다.
            else -> steps(L("PC에서 WakeRidge 열기") to L("{0}는 PC에서만 추가할 수 있어요.", ai), L("'+ AI 연결'을 누르고 {0} 고르기", ai) to L("나오는 순서대로 하면 돼요."), last)
        }, gap(16))
        val limit = when (ai) { "ChatGPT" -> L("요금제에 따라 켜고 끄기가 안 될 수 있어요."); "Gemini" -> L("지금은 미국에서 영어로만 쓸 수 있어요."); else -> "" }
        if (limit.isNotEmpty()) place.addView(text(14f, R.color.sub).apply { text = limit; gravity = Gravity.CENTER }, gap(14))
        fun take() { getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("PC", url)); Toast.makeText(this, L("주소를 복사했어요."), Toast.LENGTH_SHORT).show() }
        if (ai == "Claude") place.addView(button(L("주소 복사하고 {0} 열기", ai), true) { take(); visit("https://claude.ai/customize/connectors") }, gap(20))
        if (ai.isEmpty()) place.addView(button(L("주소 복사"), true) { take() }, gap(20))
        place.addView(button(L("어려우면 AI에게 물어보기")) { copy(Ais.question(url)) }, gap(12))
    }
    private var watchAgain: (() -> Unit)? = null
    private fun again(run: () -> Unit) { main.postDelayed(run, 2500) }

    private var asks = emptyList<AiAsk>()

    /** 숫자를 직접 적게 한다. 주소를 아는 남이 요청을 겹쳐 보내도, 내 AI 화면의 숫자를 적으면 그 요청만 허용된다. */
    private fun askPage(home: AiHome, place: LinearLayout, head: (String, String) -> Unit) {
        val one = asks.singleOrNull()
        head(if (one != null) L("{0}를 연결할까요?", one.name) else L("AI를 연결할까요?"), L("AI 화면에 보이는 두 자리 숫자를 적어 주세요."))
        val box = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER; filters = arrayOf(InputFilter.LengthFilter(2)); textSize = 44f; gravity = Gravity.CENTER; letterSpacing = .08f
            setTextColor(getColor(R.color.accent)); typeface = resources.getFont(R.font.pretendard); background = null; hint = "00"; setHintTextColor(getColor(R.color.line)); contentDescription = L("AI 화면의 숫자")
        }
        place.addView(card(null).apply {
            addView(box, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            if (one != null) addView(text(14f, R.color.sub).apply { text = L("요청한 곳: {0}", one.host); gravity = Gravity.CENTER }, gap(4))
        })
        fun answer(work: () -> Boolean, after: (Boolean) -> Unit) { place.alpha = .5f; background(work, { e -> Toast.makeText(this, trouble(e), Toast.LENGTH_LONG).show(); show() }, null, after) }
        place.addView(button(L("허용"), true) {
            val ask = asks.find { "${it.number}" == box.text.toString() }
            if (ask == null) { box.setText(""); Toast.makeText(this, L("숫자가 달라요. AI 화면의 숫자를 다시 확인해 주세요."), Toast.LENGTH_LONG).show() }
            else answer({ home.allow(ask.id) }) { ok -> if (ok) { aiDone = ask.name; Rounds.start(this, true) } else Toast.makeText(this, L("허용할 시간이 지났어요"), Toast.LENGTH_LONG).show(); ais = null; show() }
        }, gap(20))
        place.addView(button(L("거절")) { val all = asks; answer({ all.forEach { home.deny(it.id) }; true }) { show() } }, gap(12))
    }

    // ---- Tailscale 로그인이 끝나지 않게 하기 ----

    private fun willExpire() = store.role == Role.HOME && relayReady() && store.expiry > 0
    private fun date(at: Long) = java.time.Instant.ofEpochSecond(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        .format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.LONG).withLocale(if (Words.now == "ko") java.util.Locale.KOREAN else java.util.Locale.ENGLISH))

    private fun expiryPage() {
        title.text = L("마지막으로 하나만 해 주세요")
        state.visibility = View.GONE
        val days = (store.expiry - System.currentTimeMillis() / 1000) / 86400
        note.text = if (days >= 150) L("이대로 두면 6개월 뒤 밖에서 쓸 수 없게 돼요. 한 번만 하면 돼요.") else L("이대로 두면 {0}부터 밖에서 쓸 수 없게 돼요. 한 번만 하면 돼요.", date(store.expiry))
        val device = RelayService.status.second.removePrefix("https://").substringBefore('.')
        body.addView(steps(L("아래 버튼으로 페이지 열기") to "", L("{0} 찾기", device) to L("이 폰의 이름이에요."), L("옆의 ⋯ 누르기") to "", L("Disable key expiry 누르기") to ""))
        body.addView(button(L("페이지 열기"), true) { visit("https://console.tailscale.com/admin/machines") }, gap(20))
        body.addView(button(L("나중에 하기")) { back() }, gap(12))
        fun look() { if (store.expiry == 0L) go("kept") else main.postDelayed(::look, 1000) }
        look()
    }

    private fun keptPage() {
        title.text = "✓ " + L("다 됐어요")
        state.visibility = View.GONE; note.text = whole(L("이제 다시 로그인하지 않아도 돼요. 폰은 충전기에 꽂아 두세요."))
        body.addView(button(L("확인"), true) { go("") })
    }

    private fun pick(title: String, all: List<String>, now: String, label: (String) -> String, after: () -> Unit = ::recreate, set: (String) -> Unit) {
        AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(all.map(label).toTypedArray(), all.indexOf(now)) { d, i ->
                d.dismiss()
                if (all[i] != now) { set(all[i]); after() }
            }.setNegativeButton(L("취소"), null).show()
    }

    private fun label(m: Mode) = when (m) { Mode.SLEEP -> L("절전"); Mode.HIBERNATE -> L("최대 절전"); Mode.SHUTDOWN -> L("끄기") }

    /** [Live]를 첫 화면에 옮긴다. 해와 달은 실제로 확인된 상태만 보여 준다. */
    private fun paint(v: Live) {
        listed[v.id]?.invoke()
        val f = front ?: return
        val link = store.link(v.id) ?: return
        if (open != v.id) return
        if (link.version.isNotEmpty() && Net.older(Net.version(this), link.version)) offerUpdate()
        paintRelay()
        if (page.isEmpty() && willExpire() && !store.expiryLater) { main.post { if (visible) show() }; return }
        val on = v.on; val left = ((v.offAt - System.currentTimeMillis() + 999) / 1000).toInt()
        f.sky.show(when { v.broken -> SkyView.Look.UNKNOWN; v.goal != null -> SkyView.Look.CHANGING; on == true -> SkyView.Look.DAY; on == false -> SkyView.Look.NIGHT; else -> SkyView.Look.UNKNOWN })
        f.state.text = when {
            v.broken -> v.state
            v.goal == true -> L("켜는 중이에요")
            v.goal == false -> if (left > 0) L("{0}초 뒤 꺼져요", left) else L("끄는 중이에요")
            on == true -> L("켜져 있어요")
            on == false -> L("꺼져 있어요")
            else -> v.state
        }
        f.note.text = whole(v.note.ifEmpty { when {
            v.broken || v.goal == true -> ""
            v.goal == false -> if (left > 0) L("PC에서 취소할 수 있어요") else ""
            on == true -> L("해를 누르면 꺼져요")
            on == false -> L("달을 누르면 켜져요")
            else -> ""
        } })
        fun View.show(yes: Boolean) { visibility = if (yes) View.VISIBLE else View.GONE }
        f.note.show(f.note.text.isNotEmpty())
        f.orb.isEnabled = v.goal == null && !v.broken; f.orb.isClickable = f.orb.isEnabled
        f.orb.contentDescription = when (on) { true -> L("끄기#동작"); false -> L("켜기"); null -> L("다시 확인") }
        f.again.show(v.broken)
        val bad = v.goal == null && !v.broken && (v.late || v.bad)
        f.why.show(bad && whyPanel == null)
        if (!bad) whyPanel?.let { (it.parent as? LinearLayout)?.removeView(it); whyPanel = null }
        f.askAi.show(v.goal == null && !bad && link.stuck && on == false)
        // 밖에서 쓸 수 없는 문제는 PC가 켜져 있을 때만 새로 확인된 것이다.
        val problem = if (on == true && store.role != Role.HOME && link.relayName.isNotEmpty() && link.relayProblem.isNotEmpty()) L("지금은 밖에서 쓸 수 없어요") + "\n" + L(link.relayProblem) else low(link)
        f.problem.text = whole(problem)
        f.problem.show(f.problem.text.isNotEmpty())
    }

    /** 집에 두는 폰의 배터리가 적고 충전하고 있지 않으면 그 안내, 아니면 빈 글자 */
    private fun low(link: Link): String {
        val home = store.role == Role.HOME
        val (level, charging) = if (home) Net.battery(this) ?: return "" else if (link.relayName.isEmpty()) return "" else link.battery to link.charging
        return if (level !in 0..20 || charging) "" else if (home) L("이 폰의 배터리가 {0}%예요. 충전기에 꽂아 주세요.", level) else L("집에 두는 폰의 배터리가 {0}%예요. 충전기에 꽂아 주세요.", level)
    }

    /** 안드로이드는 한국어 낱말의 가운데에서도 줄을 바꾼다. 띄어쓰기에서만 바뀌게 글자 사이를 붙인다. */
    internal fun whole(text: String) = text.replace(Regex("(?<=[가-힣'])(?=[가-힣'.,])"), "\u2060")

    /** 꺼지기까지 남은 시간을 1초마다 줄여 보여 준다. */
    private fun count(v: Live) {
        val mine = round; val turn = v.turn
        main.postDelayed({ if (mine == round && turn == v.turn && v.goal == false) { paint(v); if (v.offAt > System.currentTimeMillis()) count(v) } }, 250)
    }

    // ---- 집에 두는 폰 ----

    private fun relaySection() {
        relayWasReady = relayReady()
        relayPanel = (if (relayWasReady) LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } else card(null)).also { body.addView(it) }
        paintRelay()
    }

    private fun relayReady() = store.relay && !store.paused && RelayService.status.first == RelayService.State.READY

    /** 밖에서 접속하는 준비의 지금 단계를 그린다. */
    private fun paintRelay() {
        val panel = relayPanel ?: return
        if (relayReady() != relayWasReady) { relayPanel = null; main.post { if (visible) show() }; return } // 자리를 옮긴다.
        val (state, detail) = RelayService.status
        val step = when { !store.relay -> "choose"; store.paused -> "paused"; else -> state.name }
        if (wantLogin && step == "LOGIN") { wantLogin = false; visit(detail) }
        val since = RelayService.waitingSince
        val slow = since > 0 && System.currentTimeMillis() - since > 300_000
        if (relayShown == listOf(step, detail, slow, store.expiry)) return
        relayShown = listOf(step, detail, slow, store.expiry)
        panel.removeAllViews()
        fun head(text: String) = panel.addView(text(18f, R.color.ink, true).apply { this.text = text })
        fun line(text: String) = panel.addView(text(14f, R.color.sub).apply { this.text = text }, gap(6))
        fun press(text: String, primary: Boolean, click: () -> Unit) = panel.addView(button(text, primary, click), gap(14))
        when (step) {
            "choose" -> {
                head(L("밖에서 접속하려면"))
                press(L("Tailscale 로그인하기"), true) { wantLogin = true; startRelay() }
                line(L("이 폰에서 한 번만 로그인해요."))
                panel.addView(link(L("자세히")) {
                    AlertDialog.Builder(this).setMessage(L("Tailscale은 밖에 있는 폰과 집에 두는 폰을 안전하게 이어 주는 서비스예요.\n\n이 폰에서 한 번만 로그인하면 돼요. 앱을 따로 깔 필요가 없고, 들고 다니는 폰은 할 일이 없어요."))
                        .setPositiveButton(L("닫기"), null).show()
                }, gap(8))
            }
            "paused" -> { head(L("잠시 멈췄어요")); line(L("밖에서 PC를 켤 수 없어요.")); press(L("다시 시작"), true) { pause(false) } }
            "STARTING" -> { head(L("밖에서 접속 준비 중")); line(L("잠시만 기다려 주세요.")); panel.addView(link(L("다시 시도")) { restartRelay() }, gap(8)) }
            "LOGIN" -> if (store.loggedIn) {
                head(L("다시 로그인해 주세요")); line(L("로그인한 지 오래돼서 밖에서 쓰는 연결이 끊겼어요. 집 와이파이에서는 그대로 쓸 수 있어요."))
                press(L("다시 로그인하기"), true) { visit(RelayService.status.second) }
            } else { head(L("Tailscale에 로그인해 주세요")); line(L("한 번만 하면 돼요.")); press(L("로그인하기"), true) { visit(RelayService.status.second) } }
            "ENABLE" -> { head(L("한 번만 허용해 주세요")); line(L("밖에서도 이 폰에 연결할 수 있게 해요.")); press(L("허용하기"), true) { visit(RelayService.status.second) } }
            "ADDRESS", "CHECK" -> {
                head(if (slow) L("예상보다 오래 걸리고 있어요") else L("로그인 완료!"))
                line(if (slow) (if (step == "CHECK") L("거의 다 됐어요. 길면 10분 걸릴 수 있어요.") else L("아직 준비가 끝나지 않았어요. 인터넷 연결을 확인해 주세요.") + (if (detail.isEmpty()) "" else "\n$detail"))
                    else L("밖에서 연결할 준비를 하고 있어요. 5분 정도 걸릴 수 있어요. 끝나면 알려 드릴게요."))
                line("✓  " + L("로그인 확인") + "\n" + (if (step == "CHECK") "✓  " else "…  ") + L("밖에서 쓸 준비") + "\n" + (if (step == "CHECK") "…  " else "○  ") + L("접속 확인"))
                if (slow) press(L("다시 시도"), true) { restartRelay() }
            }
            "READY" -> {
                line(L("집에 두는 폰이에요. 충전기에 꽂아 두세요."))
                (panel.getChildAt(0) as TextView).run { gravity = Gravity.CENTER; setTextColor(SOFT) }
                if (willExpire()) panel.addView(card(null).apply {
                    addView(text(15f, R.color.ink).apply { text = L("{0}이 지나면 밖에서 쓸 수 없게 돼요.", date(store.expiry)) })
                    addView(button(L("끊기지 않게 하기")) { go("expiry") }, gap(12))
                }, gap(14))
            }
            "LOST" -> {
                head(L("밖에서 연결이 끊겼어요")); line(L("다시 연결하고 있어요. 앱을 지우지 마세요. 집 와이파이에서는 그대로 쓸 수 있어요."))
                press(L("왜 안 될까요?"), true) {
                    background({ Net.online(this) to Net.tailscaleTrouble() }, {}) { (online, trouble) ->
                        AlertDialog.Builder(this).setPositiveButton(L("확인"), null).setMessage(whole(if (!online) L("이 폰을 집 와이파이에 연결해 주세요.") else if (trouble == true) Why.outage() else L("인터넷이 되는지 확인해 주세요. 방금 생긴 Tailscale 장애일 수도 있어요."))).show()
                    }
                }
                panel.addView(link(L("다시 시도")) { restartRelay() }, gap(8))
            }
            else -> { head(L("밖에서 접속할 수 없어요")); line(L(detail)); press(L("다시 시도"), true) { restartRelay() } }
        }
    }

    private fun visit(url: String) = startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    @SuppressLint("BatteryLife") // 중계폰은 화면이 꺼져 있어도 요청을 받아야 한다.
    private fun startRelay() {
        store.relay = true; store.paused = false
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        RelayService.sync(this)
        if (!getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName))
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        show()
    }

    /** 로그인은 그대로 두고 연결만 새로 한다. */
    private fun restartRelay() {
        store.paused = true; RelayService.sync(this)
        store.paused = false; RelayService.sync(this)
        show()
    }

    /** Tailscale 로그인은 그대로 두고 멈추거나 다시 시작한다. */
    private fun pause(on: Boolean) {
        store.paused = on
        RelayService.sync(this)
        if (on) for (l in store.links) io.execute {
            try {
                val r = Net.remote(this, store, l.id)
                r.sendDirect("/relay/problem", K("잠시 멈췄어요. 그 폰의 앱에서 '다시 시작'을 눌러 주세요.")); r.sendDirect("/relay/off")
            } catch (e: IOException) { } catch (e: Refused) { }
        }
        show()
    }

    private fun disconnect(id: String) {
        store.remove(id); open = null
        Rounds.start(this, true) // 남은 PC들에도 알린다.
        if (store.links.isEmpty()) reset() else show()
    }

    /** 연결한 PC가 없는 처음 상태로 돌아간다. Tailscale 로그인은 남는다. */
    private fun reset() {
        store.relay = false; store.paused = false; store.role = null
        page = ""; ais = null; open = null; adding = null; begin("")
        RelayService.sync(this)
        show()
    }

    /**
     * PC가 답하지 않으면 꺼진 것으로 봐도 되는 곳에 있으면 참. 회사나 카페의 와이파이에서는 켜져 있는 PC도 답하지 않으므로,
     * 이 와이파이에서 PC에 바로 닿은 적이 있어야 한다. 집에 두는 폰이 없으면 물어볼 곳이 없어 와이파이에 있는 것만 본다.
     */
    private fun atHome(id: String): Boolean {
        val here = Net.here(this) ?: return false
        return store.role == Role.HOME || store.link(id)?.relays.isNullOrEmpty() || live(id).near == here
    }

    /** 상태를 읽고, 폰에서 바꾼 끄기 방식을 PC에 전한다. */
    private fun update(id: String, askRelay: Boolean): Status? {
        val r = Net.remote(this, store, id)
        val s = r.status(askRelay)
        if (s?.on == true && !s.viaRelay) live(id).near = Net.here(this)
        // PC에 닿은 적 없는 와이파이이고 주소도 다르면 집 밖이다. 꺼졌다고 하지 않고, 물어보지 못한 이유를 알린다.
        if (s == null && !atHome(id) && store.link(id)?.let { Net.near(this, it.host) } == false) r.silent?.let { throw it }
        val pending = store.link(id)?.pendingMode
        val mode = if (s != null && s.on && pending != null) { r.send("/mode/${pending.id}"); pending } else s?.mode
        store.edit(id) { l ->
            val done = if (mode == pending) null else l.pendingMode
            if (l.pendingMode != pending) l else l.copy(pendingMode = done, mode = if (done == null && mode != null) mode else l.mode)
        }
        return s
    }

    /** 집 안에서는 4초마다 바로 확인한다. 밖에서는(다른 와이파이도) 필요할 때만 중계폰에 묻는다. */
    private fun refresh(id: String, askRelay: Boolean) {
        val v = live(id)
        background({ update(id, askRelay) }, { e ->
            // 켜지거나 꺼지는 동안에는 연결이 잠깐 안 될 수 있어, 시간이 다 될 때까지는 다시 본다.
            if (e is Refused || v.goal == null || System.currentTimeMillis() > v.goalUntil) { v.on = null; failed(v, e) }
            again(v)
        }, v) { s -> apply(v, s, askRelay); again(v) }
    }

    private fun again(v: Live) {
        val mine = round; val turn = v.turn; val away = !atHome(v.id)
        main.postDelayed({
            // 집 밖에서는 켜거나 끈 결과를 기다릴 때만 중계폰에 다시 묻는다.
            if (mine == round && turn == v.turn && !v.broken) refresh(v.id, v.goal != null && !atHome(v.id))
        }, if (v.goal == null) 4_000 else if (away && v.goal == true) 3_000 else 1_200)
    }

    private fun apply(v: Live, s: Status?, asked: Boolean) {
        // 첫 시험판에서 '그만하기'를 누른 집에 두는 폰을 되돌린다. PC에는 집에 두는 폰으로 남아 있다.
        if (store.role == Role.CARRY && store.link(v.id)?.home == true) { store.role = Role.HOME; show(); return }
        val atHome = atHome(v.id)
        val target = v.goal
        if (s?.on == true) v.missed = 0 else if (s != null || atHome) v.missed++
        if (target == false && s?.on == true && s.left >= 0) { v.offAt = System.currentTimeMillis() + s.left * 1000L; if (s.left == 0) v.going = true; count(v) }
        v.on = when {
            s?.on == true -> true
            // 집 밖의 다른 와이파이면 [update]가 이유를 알린다. 여기까지 왔으면 집 안이고, 집에 두는 폰만 답하지 않은 것이다.
            s == null && !atHome -> if (!asked) v.on else if (Net.here(this) == null) null else false
            // 켜져 있던 PC가 한 번 답하지 않은 것만으로는 꺼졌다고 하지 않는다. 이제 꺼진다고 알려 왔으면 한 번으로 충분하다.
            v.on == true && !v.going && v.missed < 2 -> true
            else -> false
        }
        Widgets.seen(this, store, v.id, v.on)
        if (target != null && v.on == target) { v.goal = null; v.note = ""; if (target) Net.woke(this, store, v.id) }
        if (v.on == true) v.late = false
        if (target != null && v.goal == null || target == null && v.on == true && !v.stays || target == null && s?.on == false && !v.late) v.bad = false
        if (target == false && s?.awake == true) { v.goal = null; v.bad = true; v.stays = true; v.note = L("다른 프로그램이 막아서 PC가 절전에 들어가지 못했어요. PC 화면에서 '해결하기'를 눌러 주세요.") }
        if (target == false && s?.canceled == true) { v.goal = null; v.note = L("PC에서 취소했어요.") }
        if (target != null && v.goal != null && System.currentTimeMillis() > v.goalUntil) {
            v.goal = null
            v.late = target; v.bad = true; v.stays = !target
            v.note = if (target) L("아직 켜지지 않았어요. PC 프로그램의 설정에서 '정상 작동 테스트'를 해 주세요.") else L("PC가 아직 켜져 있어요. 저장하지 않은 작업이 있는지 확인해 주세요.")
        }
        if (v.on == null && store.link(v.id)?.relays.isNullOrEmpty()) v.state = L("집 와이파이에 연결되어 있지 않아요")
        paint(v)
    }

    /** 잘못된 이유를 제목과 할 일로 */
    /** 그 자리에서 하나씩 점검하고, 할 일을 한 줄로 알려 준다. */
    private fun findOut(v: Live) {
        val f = front ?: return
        val panel = card(null); whyPanel = panel; body.addView(panel, 0, gap(0).apply { bottomMargin = dp(16) }); f.why.visibility = View.GONE
        val mine = round
        val wait = text(15f, R.color.sub).apply { text = L("점검하고 있어요") }.also(panel::addView)
        background({
            Why(applicationContext, store, v.id).check { what, good -> main.post { if (mine == round && whyPanel === panel) panel.addView(text(16f, R.color.ink).apply { text = (if (good) "✓  " else "✕  ") + what; contentDescription = what + ", " + if (good) L("괜찮아요") else L("문제가 있어요") }, panel.childCount - 1, gap(if (panel.childCount == 1) 0 else 8)) } }
        }, { wait.text = why(it).second }) { r ->
            panel.removeView(wait)
            panel.addView(text(17f, R.color.ink, true).apply { text = whole(r.todo); setTextColor(WHITE); setLineSpacing(0f, 1.15f); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }, gap(14))
            when (r.help) {
                Why.Help.CABLE -> panel.addView(button(L("방법 보기"), true) { moveCable() }, gap(14))
                Why.Help.ASK_AI -> panel.addView(button(L("AI에게 물어보기"), true) { f.askAi.performClick() }, gap(14))
                Why.Help.AGAIN -> panel.addView(button(L("다시 연결"), true) { reconnect(v.id) }, gap(14))
                Why.Help.NONE -> {}
            }
        }
    }

    internal fun why(e: Exception): Pair<String, String> = when {
        e is RelaySilent -> L("집에 두는 폰이 응답하지 않아요") to L("집에 두는 폰의 전원과 와이파이를 확인해 주세요.")
        e is Refused && e.reason == "pc_unreachable" -> L("연결하지 못했어요") to L("PC가 꺼져 있거나 프로그램이 실행되고 있지 않아요.")
        e is Refused && e.reason == "not_paired" && e.far -> L("집에 두는 폰과 다시 이어야 해요") to L("집 와이파이에서, PC가 켜져 있을 때 이 앱을 한 번 열어 주세요.")
        e is Refused && e.reason == "late" -> L("연결이 늦어요") to L("연결이 늦어서 보내지 않았어요. 다시 눌러 주세요.")
        e is Refused && e.reason == "no_hibernate" -> L("연결하지 못했어요") to L("이 PC는 최대 절전이 꺼져 있어요. PC 프로그램에서 최대 절전을 골라 켜 주세요.")
        e is Refused -> L("연결하지 못했어요") to L("PC가 요청을 거절했어요.")
        else -> L("연결하지 못했어요") to (e.message?.let { L(it) } ?: L("인터넷 연결을 확인해 주세요."))
    }

    /** 해나 달은 누르기 전으로 돌아가고 이유를 보여 준다. */
    private fun failed(v: Live, e: Exception) {
        v.goal = null
        if (e is Refused && e.reason == "not_paired" && !e.far) {
            // PC를 포맷했거나 PC에서 연결을 해제한 경우. 다른 네트워크의 엉뚱한 응답일 수도 있어 저절로 지우지는 않는다.
            v.broken = true
            v.state = L("PC와 다시 연결해야 해요")
            v.note = L("집 와이파이에서 다시 연결하고 PC에서 허용을 눌러 주세요.")
        } else {
            v.bad = true
            val (what, todo) = why(e)
            v.state = what
            v.note = if (v.on != null && e is RelaySilent) what + "\n" + todo else todo
        }
        paint(v)
    }

    private fun act(v: Live, target: Boolean, work: () -> String) {
        v.turn++
        v.note = ""; v.goal = target; v.goalUntil = System.currentTimeMillis() + 90_000; v.offAt = 0; v.going = false; v.missed = 0; v.late = false; v.bad = false; v.stays = false
        paint(v)
        background(work, { failed(v, it); again(v) }, v) { message ->
            v.note = message
            v.goalUntil = System.currentTimeMillis() + 90_000
            paint(v)
            again(v)
        }
    }

    private fun wake(v: Live) {
        act(v, true) {
            val home = Net.remote(this, store, v.id).wake()
            if (!home && store.role != Role.HOME && !store.link(v.id)?.relays.isNullOrEmpty()) L("켜기 요청을 보냈어요. 집에 두는 폰은 응답하지 않았어요.") else ""
        }
        // 켜지지 않을 까닭을 알면 알려 준다. 신호는 그래도 보낸다.
        val link = store.link(v.id) ?: return
        if (link.cable == "none") AlertDialog.Builder(this).setMessage(L("{0}에는 랜선이 꽂혀 있지 않아요.", link.name) + "\n\n" + L("켜기 신호는 보냈지만 켜지지 않을 수 있어요. 그 PC를 공유기와 랜선으로 연결해 주세요.")).setPositiveButton(L("확인"), null).show()
        if (link.cable == "apart") moveCable()
    }

    /** PC가 모뎀에 바로 꽂혀 있어 켜기 신호가 닿지 않을 때 */
    private fun moveCable() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(16), dp(20), dp(8))
            for ((after, name, about) in listOf(Triple(false, L("지금"), L("PC와 집폰이 서로 다른 곳에 있어서 켜기 신호가 PC까지 못 가요.")), Triple(true, L("옮겨 꽂기"), L("PC 선을 공유기 뒤, 모뎀 선이 꽂힌 곳 옆의 빈 구멍에 꽂아요.")))) {
                addView(text(17f, R.color.ink, true).apply { text = name; gravity = Gravity.CENTER }, gap(if (after) 20 else 0))
                addView(text(14f, R.color.sub).apply { text = whole(about); gravity = Gravity.CENTER }, gap(4))
                addView(NetView(context, after), gap(6))
            }
        }
        skin = this
        AlertDialog.Builder(this).setTitle(L("PC 랜선을 옮겨 꽂아 주세요")).setView(ScrollView(this).apply { addView(box) }).setPositiveButton(L("확인"), null).show()
    }

    private fun turnOff(v: Live) {
        val link = store.link(v.id) ?: return
        val go = { act(v, false) {
            // 누른 지 한참 지나서 꺼지지 않게 한다. 보냈는데 답만 받지 못했으면 꺼지는지 지켜본다.
            try { Net.remote(this, store, v.id).also { it.until = System.currentTimeMillis() + SOON }.send("/do/${link.mode.id}") } catch (e: RelaySilent) { if (!e.sent) throw e }
            ""
        } }
        if (link.mode == Mode.SHUTDOWN) confirm(L("PC를 끌까요? ({0})", link.name), L("끄기")) { go() } else go()
    }

    private fun reconnect(id: String) { store.remove(id); open = null; adding = id; begin("find"); show() }

    // ---- 애칭 ----

    private fun edit(item: Triple<String, String, (String) -> Unit>) {
        val box = EditText(this).apply { setText(item.second); setSelection(item.second.length); isSingleLine = true; filters = arrayOf(InputFilter.LengthFilter(40)) }
        val frame = LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(box, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        AlertDialog.Builder(this).setTitle(L("{0} 이름", item.first)).setView(frame).setNegativeButton(L("취소"), null)
            .setPositiveButton(L("저장")) { _, _ ->
                val name = box.text.toString().trim()
                if (name.isNotEmpty() && name != item.second) { item.third(name); show() }
            }.show()
    }

    // ---- 그리기 ----

    internal fun confirm(question: String, yes: String, action: () -> Unit) {
        AlertDialog.Builder(this).setMessage(question).setPositiveButton(yes) { _, _ -> action() }.setNegativeButton(L("취소"), null).show()
    }

    internal fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    internal fun gap(top: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }

    /** 버튼보다 덜 중요한, 작고 연한 버튼 */
    private fun link(label: String, click: () -> Unit) = text(15f, R.color.sub).apply {
        text = label; gravity = Gravity.CENTER; minHeight = dp(48); background = shape(false)
        isClickable = true; isFocusable = true; setOnClickListener { click() }
    }

    /** 맨 아래에 두는 작은 버튼 */
    internal fun small(label: String, color: Int = R.color.accent, click: () -> Unit) = text(16f, color, true).apply {
        text = label; gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(14), 0, dp(14), 0); background = RippleDrawable(ColorStateList.valueOf(0x33808080), null, GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(-1) })
        isClickable = true; isFocusable = true; setOnClickListener { click() }
    }

    internal fun card(click: (() -> Unit)?) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(18), dp(20), dp(18))
        background = shape(false)
        if (click != null) { isClickable = true; isFocusable = true; setOnClickListener { click() } }
    }

    internal fun text(size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        textSize = size; setTextColor(skin.getColor(color)); if (bold) typeface = Typeface.create(resources.getFont(R.font.pretendard), Typeface.BOLD)
    }

    internal fun button(label: String, primary: Boolean = false, click: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 16f; typeface = resources.getFont(R.font.pretendard); minHeight = dp(52); gravity = Gravity.CENTER; stateListAnimator = null
        style(this, primary)
        setOnClickListener { click() }
    }

    internal fun shape(primary: Boolean, chosen: Boolean = false) = RippleDrawable(ColorStateList.valueOf(0x33808080), GradientDrawable().apply {
        // 밤하늘 위에서는 하늘이 비치는 칸과 밝고 둥근 버튼을 쓴다.
        val sky = skin !== this@MainActivity
        cornerRadius = dp(if (!sky) 12 else if (front != null || primary) 26 else 22).toFloat()
        setColor(if (sky) (if (primary) 0xFFFFFAF3.toInt() else if (chosen) 0x47FFFFFF else 0x1FFFFFFF) else getColor(if (primary) R.color.accent else if (chosen) R.color.chosen else R.color.card))
        if (!primary) setStroke(dp(1), if (sky) 0x2EFFFFFF else getColor(if (chosen) R.color.accent else R.color.line))
    }, null)

    private fun style(b: Button, primary: Boolean) {
        b.background = shape(primary)
        b.setTextColor(if (primary && skin !== this) SkyView.GROUND.toInt() else skin.getColor(if (primary) R.color.on_accent else R.color.ink))
    }
}
