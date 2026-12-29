package app.pcpower

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import app.pcpower.core.By
import app.pcpower.core.Refused
import app.pcpower.core.Client
import app.pcpower.core.Lan
import app.pcpower.core.Remote
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException
import org.json.JSONArray
import org.json.JSONObject

/** 끄기를 누른 뒤 이만큼 안에 전하지 못하면 그만둔다. */
const val SOON = 10_000L

object Net {
    @Suppress("DEPRECATION") // VPN이 켜져 있어도 와이파이를 찾으려면 모든 네트워크를 봐야 한다.
    private fun wifi(context: Context): Pair<ConnectivityManager, Network>? {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val n = cm.allNetworks.firstOrNull {
            val c = cm.getNetworkCapabilities(it) ?: return@firstOrNull false
            !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        } ?: return null
        return cm to n
    }

    /** 이 폰의 와이파이 주소. 모르면 빈 글자 */
    private fun address(cm: ConnectivityManager, n: Network) = cm.getLinkProperties(n)?.linkAddresses.orEmpty().firstOrNull { it.address is Inet4Address }?.address?.hostAddress.orEmpty()

    /** 지금 연결된 와이파이. 다른 와이파이로 바뀌면 값도 바뀐다. 없으면 null */
    fun here(context: Context): Long? = wifi(context)?.second?.networkHandle

    /** PC의 마지막 주소가 이 와이파이의 주소 범위에 들지 않으면 거짓. 알 수 없으면 참 */
    fun near(context: Context, host: String): Boolean {
        val (cm, n) = wifi(context) ?: return false
        val mine = cm.getLinkProperties(n)?.linkAddresses.orEmpty().filter { it.address is Inet4Address }
        val pc = host.split('.').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 4 } ?: return true
        return mine.isEmpty() || mine.any { a -> same(a.address.address, pc, a.prefixLength) }
    }
    internal fun same(a: ByteArray, b: List<Int>, bits: Int) = (0 until bits).all { i -> (a[i / 8].toInt() xor b[i / 8]) shr (7 - i % 8) and 1 == 0 }

    /** 배터리(%)와 충전 중인지. 알 수 없으면 null */
    fun battery(context: Context): Pair<Int, Boolean>? {
        val i = context.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val full = i.getIntExtra(BatteryManager.EXTRA_SCALE, 0)
        return if (level < 0 || full <= 0) null else level * 100 / full to (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
    }

    fun lan(context: Context): Lan? {
        val (cm, n) = wifi(context) ?: return null
        return Lan({ broadcasts(cm, n) }, { n.bindSocket(it) })
    }

    private fun broadcasts(cm: ConnectivityManager, n: Network): List<InetAddress> {
        val all = InetAddress.getByAddress(ByteArray(4) { -1 })
        val subnets = cm.getLinkProperties(n)?.linkAddresses.orEmpty().filter { it.address is Inet4Address && it.prefixLength in 8..30 }.map {
            val host = (1 shl (32 - it.prefixLength)) - 1
            val b = it.address.address
            InetAddress.getByAddress(ByteArray(4) { i -> (b[i].toInt() or (host shr (24 - i * 8))).toByte() })
        }
        return subnets + all
    }

    /** 이 폰이 인터넷에 이어져 있으면 참 */
    fun online(context: Context): Boolean = context.getSystemService(ConnectivityManager::class.java).let { cm -> cm.getNetworkCapabilities(cm.activeNetwork ?: return false)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true }

    /** Tailscale의 공식 상태에 문제가 있다고 나오면 참. 알 수 없으면 null. "왜 안 될까요?"를 눌렀을 때만 묻는다. */
    fun tailscaleTrouble(): Boolean? = try {
        (java.net.URL("https://status.tailscale.com/api/v2/summary.json").openConnection() as java.net.HttpURLConnection).run {
            connectTimeout = 5000; readTimeout = 5000; setRequestProperty("User-Agent", "WakeRidge")
            try { if (responseCode == 200) app.pcpower.core.Pulse.trouble(inputStream.use { String(it.readBytes()) }) else null } finally { disconnect() }
        }
    } catch (e: java.io.IOException) { null }

    /** 데이터 요금이 들지 않는 인터넷에 연결돼 있으면 참 */
    fun unmetered(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        return cm.activeNetwork != null && !cm.isActiveNetworkMetered
    }

    fun version(context: Context): String = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    /** a가 b보다 오래된 버전이면 참 */
    fun older(a: String, b: String): Boolean {
        fun parts(v: String) = v.split('.').map { it.toIntOrNull() ?: 0 }
        return parts(a).zip(parts(b)).firstOrNull { (x, y) -> x != y }?.let { (x, y) -> x < y } ?: false
    }

    fun older(context: Context, store: Store) = store.links.filter { it.version.isNotEmpty() && older(version(context), it.version) }

    /** 집에 두는 폰은 요청마다 배터리와 와이파이 주소도 알린다. PC가 배터리 안내와, 서로 다른 네트워크에 있는지 보는 데 쓴다. */
    fun client(context: Context, home: Boolean = false): Client? = wifi(context)?.let { (cm, n) ->
        Client(n.socketFactory, 1500, version(context)) {
            if (!home) emptyMap() else buildMap {
                battery(context)?.let { (level, charging) -> put("X-Battery", "$level ${if (charging) 1 else 0}") }
                address(cm, n).let { if (it.isNotEmpty()) put("X-Address", it) }
            }
        }
    }

    fun remote(context: Context, store: Store, pc: String): Remote {
        val home = store.role == Role.HOME
        return Remote(client(context, home), lan(context), home, { store.link(pc) }, { store.edit(pc, it) }, { store.me }, { store.me = it }) { battery(context) }
    }

    fun defaultInterface(context: Context): String {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        return cm.activeNetwork?.let(cm::getLinkProperties)?.interfaceName.orEmpty()
    }

    /** 내장 Tailscale에 알려 줄 네트워크 장치 목록 */
    fun interfaces(): String = JSONArray(NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().mapNotNull {
        try {
            JSONObject().put("name", it.name).put("index", it.index).put("mtu", it.mtu).put("up", it.isUp).put("loop", it.isLoopback)
                .put("multi", it.supportsMulticast())
                .put("addrs", JSONArray(it.interfaceAddresses.map { a -> "${a.address.hostAddress!!.substringBefore('%')}/${a.networkPrefixLength}" }))
        } catch (e: SocketException) { null } // 목록을 읽는 사이에 사라진 장치
    }).toString()

    /** 이 폰이 PC를 켰다고 PC의 사용 이력에 알린다. 집에 두는 폰을 거쳐 켰으면 그 폰도 알린다. v1.0.2까지의 PC는 모르는 일이라 거절한다. */
    fun woke(context: Context, store: Store, pc: String) {
        val app = context.applicationContext
        kotlin.concurrent.thread { try { remote(app, store, pc).sendDirect("/woke", By("phone", store.me.name).body()) } catch (e: Refused) { } catch (e: java.io.IOException) { } }
    }
}
