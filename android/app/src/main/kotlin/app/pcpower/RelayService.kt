package app.pcpower

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import app.pcpower.core.AiServer
import app.pcpower.core.Crypto
import app.pcpower.core.Desk
import app.pcpower.core.Others
import app.pcpower.core.Pulse
import app.pcpower.core.RELAY_PORT
import app.pcpower.core.Refused
import app.pcpower.core.RelayClient
import app.pcpower.core.RelayServer
import app.pcpower.core.objects
import app.pcpower.tailnet.Host
import app.pcpower.tailnet.Node
import app.pcpower.tailnet.Tailnet
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** 중계폰에서 계속 돌며, 밖의 메인폰이 보낸 요청을 집 안의 PC로 전한다. */
class RelayService : Service() {
    private lateinit var store: Store
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private lateinit var server: RelayServer
    private val others by lazy { Others({ store.others }, { store.others = it }) }
    private var node: Node? = null
    /** 껐다 켜는 중인 예전 내장 Tailscale */
    private var closing: Thread? = null
    private val pulse = Pulse()
    private var beat: ScheduledFuture<*>? = null
    /** PC마다 마지막으로 알린 문제. PC가 다시 시작하면 잊으므로 가끔 다시 알린다. */
    @Volatile private var ended = false
    /** 로그인이나 허용을 하는 중이었으면 참. 끝났을 때 한 번 알린다. */
    @Volatile private var settingUp = false
    private fun later(work: () -> Unit) { try { worker.execute(work) } catch (e: RejectedExecutionException) { } }
    private val told = HashMap<String, String>()
    private var rounds = 0
    private lateinit var wake: PowerManager.WakeLock
    private lateinit var wifi: WifiManager.WifiLock
    private val onNetwork = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = changed()
        override fun onLost(network: Network) = changed()
        // 이어졌다는 알림은 주소가 붙기 전에 올 수 있다. 그때 한 번만 알리면 밖의 연결이 몇 분 동안 돌아오지 않으므로, 주소가 바뀔 때마다 다시 알린다.
        private var seen = ""
        override fun onLinkPropertiesChanged(network: Network, now: LinkProperties) {
            val key = "$network ${now.interfaceName} ${now.linkAddresses.map { it.toString() }.sorted()}"
            if (key != seen) { seen = key; changed() }
        }
        private fun changed() { later { node?.networkChanged(Net.defaultInterface(this@RelayService)); if (made()) look(15) } }
    }
    private val host = object : Host {
        override fun interfaces() = Net.interfaces()
        override fun event(state: String, detail: String) {
            if (ended) return
            val s = State.entries.first { it.name.equals(state, true) }
            if (s == State.LOGIN || s == State.ENABLE) settingUp = true
            if (s == State.LOGIN && store.loggedIn && status.first != State.LOGIN) tellUser(EXPIRED, L("밖에서 PC를 켤 수 없어요"), L("눌러서 다시 로그인해 주세요."), "")
            // 끊긴 것을 고치느라 껐다 켜는 중이면 처음 준비하는 것처럼 보이지 않게 한다. 주소가 바뀌었으면 처음부터 확인한다.
            val (now, address) = status
            if (now == State.LOST && (s == State.STARTING || s == State.ADDRESS || s == State.CHECK && detail == address)) { if (s == State.CHECK) later { look(5) }; return }
            if (s == State.ADDRESS && waitingSince == 0L) waitingSince = System.currentTimeMillis()
            report(s, detail)
            if (s == State.CHECK) later { probe(detail, 5) } else if (state != "starting") later(::check)
        }
        override fun expiry(at: Long) { if (!ended) store.expiry = at }
    }

    override fun onBind(intent: Intent?) = null

    @Suppress("DEPRECATION")
    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        Words.use(this, store.language)
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("relay", L("집에 두는 폰"), NotificationManager.IMPORTANCE_LOW))
        val n = note(K("연결하는 중"))
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, n)
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pcpower:relay").apply { acquire() }
        wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "pcpower:relay").apply { acquire() }
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(onNetwork)
        val book = Ais.book(this)
        val watch = History.watch(this)
        val ai = AiServer(book, Ais::url, Net.version(this), { store.links }, { Net.remote(this, store, it) }, others::of, watch::wake) { lang, text -> Words.inLanguage(this, lang, text) }
        val desk = Desk({ store.links }, { Net.remote(this, store, it) }, book, others, { store.phoneId }, { store.me },
            find = { id -> Net.lan(this)?.discover(1500) { it.id == id }?.find { it.id == id } }, add = { store.add(it); later(::check) }, drop = store::remove, watch)
        server = RelayServer(desk::rooms, web = ai::serve, poked = ::poked, handle = desk::serve)
        Ais.changed = ::aiChanged
        try { server.start() } catch (e: IOException) { report(State.ERROR, K("집에 두는 폰을 시작하지 못했어요") + ": ${e.message}"); stopSelf(); return }
        report(State.STARTING, "")
        waitingSince = 0
        val before = stopping
        worker.execute {
            // 멈췄다가 바로 다시 시작하면, 예전 연결이 로그인 정보를 다 정리할 때까지 기다린다.
            before?.join(15_000)
            val home = File(filesDir, "tailnet")
            // 이미 로그인한 폰은 주소가 바뀌지 않게 예전 이름을 그대로 쓴다.
            val name = store.nodeName ?: (if (home.list().isNullOrEmpty()) "home-" + Crypto.randomHex(4) else "pc-power-relay").also { store.nodeName = it }
            start = { Tailnet.start(home.apply { mkdirs() }.path, name, "127.0.0.1:$RELAY_PORT", Net.defaultInterface(this), host) }
            node = start()
        }
        worker.scheduleWithFixedDelay(::check, 0, 60, TimeUnit.SECONDS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 언어를 바꿨으면 알림도 바뀐다.
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("relay", L("집에 두는 폰"), NotificationManager.IMPORTANCE_LOW))
        status.let { (s, d) -> report(s, d) }
        later(::check) // PC를 새로 추가했으면 바로 주소를 알린다.
        return START_STICKY
    }

    /**
     * 만든 주소가 밖에서 열리는지 인터넷을 거쳐 직접 열어 본다. 이 폰의 서버까지 닿으면 404를 돌려준다.
     * 새 주소가 인터넷에 퍼지는 데는 몇 분 걸릴 수 있다.
     */
    private fun probe(url: String, wait: Long) {
        if (ended || status != State.CHECK to url) return
        if (!RelayClient.reaches(url)) { check(); try { worker.schedule({ probe(url, minOf(wait * 2, 30)) }, wait, TimeUnit.SECONDS) } catch (e: RejectedExecutionException) { }; return }
        report(State.READY, url)
        waitingSince = 0
        pulse.seen(true, true); look(600)
        store.loggedIn = true
        getSystemService(NotificationManager::class.java).cancel(EXPIRED)
        check()
        // 다시 로그인하면서 주소가 바뀌면 AI에 넣은 주소도 바꿔야 한다.
        if (Ais.book(this).state(null).list.any { it.old }) tellUser(ADDRESS, L("AI에 새 주소를 넣어 주세요"), L("이 폰의 주소가 바뀌어 AI 연결이 끊겼어요. 눌러서 새 주소를 확인하세요."), "connect")
        if (!settingUp) return
        settingUp = false
        val m = getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel("ready", L("준비 완료 알림"), NotificationManager.IMPORTANCE_DEFAULT))
        m.notify(2, note(K("밖에서 쓸 준비가 됐어요."), "ready"))
    }

    private lateinit var start: () -> Node

    /** 밖에서 쓸 준비를 마친 적이 있어, 끊겼는지 볼 때인지 */
    private fun made() = status.first == State.READY || status.first == State.LOST

    private fun look(wait: Long) { beat?.cancel(false); beat = try { worker.schedule(::listen, wait, TimeUnit.SECONDS) } catch (e: RejectedExecutionException) { null } }

    /** 준비를 마친 뒤에도 밖에서 열리는지 가끔 보고, 끊겼으면 다시 잇는다. 끊긴 동안에는 화면과 PC에 사실대로 알린다. */
    private fun listen() {
        if (ended || !made()) return
        val url = status.second
        val open = RelayClient.reaches(url)
        if (ended || !made() || status.second != url) return // 보는 사이에 로그인이 끝났을 수 있다.
        val step = pulse.seen(open, Net.online(this))
        look(step.next)
        val was = status.first
        val now = if (open) State.READY else if (step.lost) State.LOST else was
        if (now != was) { report(now, url); check() }
        when (step.mend) {
            Pulse.Mend.NONE -> {}
            // 장치가 없어졌다가 돌아왔다고 알리면 바깥 연결을 새로 맺는다.
            Pulse.Mend.NUDGE -> { node?.networkChanged(""); Thread.sleep(2000); node?.networkChanged(Net.defaultInterface(this)) }
            Pulse.Mend.RESTART -> restart()
        }
    }

    /** 로그인은 그대로 두고 내장 Tailscale만 껐다 켠다. 예전 것이 다 꺼지기 전에는 새로 켜지 않는다. */
    private fun restart() {
        val old = closing ?: Thread { node?.stop() }.also { closing = it; it.start() }
        old.join(20_000)
        if (old.isAlive || ended) return
        closing = null; node = start()
    }

    /** PC에 이 폰의 주소를 알린다. PC는 연결된 메인폰들에 주소를 전한다. 설정이 지워졌거나 주소가 바뀌어도 여기서 맞춰진다. */
    private fun check() {
        if (++rounds % 5 == 0) told.clear()
        for (pc in store.links) { tell(pc.id); tellAis(pc.id) }
        others.tidy(store.links)
        History.watch(this).diary.tidy(store.links.map { it.id }.toSet())
        try { Updater.quietly(this, store) } catch (e: IOException) { } // 다음 차례에 다시 받는다.
        // 한 PC에서 바꾼 장소 이름을 같은 집의 다른 PC에도 전한다. 다음 차례에 PC로 간다.
        val place = store.links.map { it.place }.maxByOrNull { it.at } ?: return
        for (l in store.links) store.edit(l.id) { if (it.place.at < place.at) it.copy(place = place) else it }
    }

    private fun tell(pc: String) {
        val (state, address) = status
        try {
            val r = Net.remote(this, store, pc)
            val s = r.direct() ?: return // 1분마다 보내는 소식도 겸한다.
            History.watch(this).pull(pc, s.optString("diary"))
            r.deliver()
            val problem = if (state == State.READY) "" else describe(state, address)
            if (problem != told[pc] && r.sendDirect("/relay/problem", problem)) told[pc] = problem
            if ((state == State.READY || state == State.CHECK || state == State.LOST) && store.link(pc)?.relays != listOf(address)) r.sendDirect("/relay/on", JSONArray(listOf(address)).toString())
        } catch (e: Refused) { } catch (e: IOException) { } // 연결이 해제된 PC는 앱 화면에 표시된다.
    }

    // ---- 연결된 AI ----

    /** 연결을 허용하라는 요청이 왔거나 목록이 바뀌었다. */
    private fun aiChanged() {
        val asks = Ais.book(this).state(null).asks
        if (asks.isEmpty()) getSystemService(NotificationManager::class.java).cancel(ASK)
        else if (!MainActivity.shown) asks.last().let { tellUser(ASK, L("{0}를 연결할까요?", it.name), L("눌러서 AI 화면의 숫자를 적어 주세요."), "connect") }
        later { for (pc in store.links) tellAis(pc.id) }
    }

    @Volatile private var pokedAt = 0L
    /** PC에서 AI 연결을 끊거나 이름을 바꿨다. 같은 네트워크의 누구나 부를 수 있어 1초에 한 번만 듣는다. */
    private fun poked() {
        val now = System.currentTimeMillis()
        if (now - pokedAt < 1000) return
        pokedAt = now
        later { for (pc in store.links) { look(pc.id); tellAis(pc.id) } }
    }

    /** PC가 곧 꺼진다고 알렸을 수 있다. 꺼지기 전에 사용 이력을 받아 둔다. */
    private fun look(pc: String) { try { Net.remote(this, store, pc).direct()?.let { History.watch(this).pull(pc, it.optString("diary")) } } catch (e: Refused) { } catch (e: IOException) { } }

    /** PC에 연결된 AI 목록을 알리고, PC에서 누른 일을 받아 온다. 받아 온 일은 여기서 하고, 다음에 알리는 목록으로 PC가 끝난 것을 안다. */
    private fun tellAis(pc: String) {
        val book = Ais.book(this)
        try {
            val r = Net.remote(this, store, pc)
            fun tell() = r.askDirect("/ai", book.state(pc).toJson().toString())
            val todo = tell() ?: return
            if (todo.optBoolean("open")) book.open()
            val orders = todo.optJSONArray("orders")?.objects().orEmpty()
            for (o in orders) if (o.optBoolean("cut")) book.cut(o.getString("id")) else book.rename(o.getString("id"), o.getString("name"))
            if (orders.isNotEmpty()) tell()
        } catch (e: Refused) { } catch (e: IOException) { } catch (e: org.json.JSONException) { } // v0.1까지의 PC는 AI를 모른다.
    }

    private fun tellUser(id: Int, title: String, text: String, page: String) {
        val m = getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel("ask", L("꼭 봐야 하는 알림"), NotificationManager.IMPORTANCE_HIGH))
        m.notify(id, Notification.Builder(this, "ask").setSmallIcon(R.drawable.ic_note).setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(this, id, Intent(this, MainActivity::class.java).putExtra("page", page), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
    }

    private fun report(state: State, detail: String) {
        status = state to detail
        getSystemService(NotificationManager::class.java).notify(1, note(describe(state, detail)))
    }

    private fun describe(state: State, detail: String) = when (state) {
        State.STARTING -> K("연결하는 중")
        State.LOGIN -> K("Tailscale 로그인이 필요해요")
        State.ENABLE -> K("Tailscale에서 허용을 한 번 눌러 주세요")
        State.ADDRESS, State.CHECK -> K("밖에서 연결할 준비를 하고 있어요. 보통 5분 안에 끝나요.")
        State.READY -> K("밖에서 오는 요청을 기다리고 있어요")
        State.LOST -> K("밖에서 연결이 끊겨서 다시 연결하고 있어요")
        State.ERROR -> detail.take(150)
    }

    private fun note(text: String, channel: String = "relay"): Notification = Notification.Builder(this, channel)
        .setSmallIcon(R.drawable.ic_note).setContentTitle(NAME).setContentText(L(text)).setOngoing(channel == "relay").setAutoCancel(channel != "relay")
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .build()

    override fun onDestroy() {
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(onNetwork)
        ended = true
        Ais.changed = {}
        server.stop()
        stopping = Thread { worker.shutdown(); worker.awaitTermination(20, TimeUnit.SECONDS); node?.stop() }.apply { start() }
        wake.release(); wifi.release()
        super.onDestroy()
    }

    /** ADDRESS: 로그인이 끝나 주소와 인증서를 만드는 중. CHECK: 그 주소가 밖에서 열리는지 확인하는 중. LOST: 준비를 마친 뒤에 끊겨서 다시 잇는 중 */
    enum class State { STARTING, LOGIN, ENABLE, ADDRESS, CHECK, READY, LOST, ERROR }

    companion object {
        private const val EXPIRED = 4
        private const val ADDRESS = 5
        private const val ASK = 6

        /** 화면에 보여 줄 지금 상태와 주소 또는 설명 */
        @Volatile var status = State.STARTING to ""
            private set

        /** 로그인이 끝나고 기다리기 시작한 시각. 기다리는 중이 아니면 0 */
        @Volatile var waitingSince = 0L
            private set

        /** 끝나는 중인 예전 서비스 */
        @Volatile private var stopping: Thread? = null

        /** 저장된 설정대로 켜거나 끈다. */
        fun sync(context: Context) {
            val on = Store(context).relaying
            val i = Intent(context, RelayService::class.java)
            if (on) context.startForegroundService(i) else context.stopService(i)
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Store(context).run { relaying }) RelayService.sync(context)
    }
}
