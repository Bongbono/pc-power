package app.pcpower

import android.content.Context
import android.os.Build
import android.provider.Settings
import app.pcpower.core.Crypto
import app.pcpower.core.Link
import app.pcpower.core.Mode
import app.pcpower.core.Named
import app.pcpower.core.strings
import org.json.JSONArray
import org.json.JSONObject

/** 휴대폰에 저장하는 값들. 백업에는 포함되지 않는다. */
class Store(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("store", Context.MODE_PRIVATE)
    /** 연결 열쇠가 든 값들. 폰의 열쇠 보관소로 잠가 둔다. */
    private val vault = Vault(p)
    private val resolver = context.applicationContext.contentResolver
    private fun put(key: String, value: String?) = p.edit().putString(key, value).apply()

    /** 연결된 PC들. 화면과 중계 서비스가 함께 고치므로 [edit], [add], [remove]로만 바꾼다. */
    val links: List<Link>
        get() = vault.get("links")?.let { t -> JSONArray(t).strings().mapNotNull(Link::fromJson) }
            // 첫 시험판은 PC 한 대만 저장했다.
            ?: listOfNotNull(Link.fromJson(vault.get("link"))?.copy(mode = Mode.of(p.getString("mode", null)) ?: Mode.SLEEP))

    fun link(id: String): Link? = links.find { it.id == id }
    private fun save(all: List<Link>) { vault.put("links", JSONArray(all.map { it.toJson() }).toString()); if (p.contains("link") || p.contains("link#")) vault.put("link", null) }
    fun add(link: Link) = synchronized(LOCK) { save(links.filter { it.id != link.id } + link) }
    fun remove(id: String) = synchronized(LOCK) { save(links.filter { it.id != id }) }
    fun edit(id: String, change: (Link) -> Link) = synchronized(LOCK) {
        val before = links
        val after = before.map { if (it.id == id) change(it) else it }
        if (after != before) save(after)
    }

    /** 같은 장소의 PC들. 집에 두는 폰이 없는 PC끼리는 장소 이름이 같으면 같은 곳으로 본다. */
    fun places(): List<List<Link>> = links.groupBy { l -> if (l.relayId.isEmpty()) l.place.name else l.placeId }.values.toList()

    /** 이 폰의 애칭 */
    var me: Named
        get() = p.getString("me", null)?.let { Named.of(JSONObject(it)) } ?: Named(deviceName())
        set(v) = put("me", v.toJson().toString())
    private fun deviceName() = Settings.Global.getString(resolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL

    /** 사용자가 고른 이 폰의 역할. 아직 안 골랐으면 null */
    var role: Role?
        get() = Role.entries.find { it.id == p.getString("role", null) }
        set(v) = put("role", v?.id)
    /** 밖에서 접속하는 준비를 시작했으면 참. v0.1.9까지는 여기에 연결 방법을 적었고, 쓰던 Tailscale 앱을 골랐던 폰도 이제 로그인으로 이어진다. */
    var relay: Boolean
        get() = p.getString("relay", null) != null
        set(v) = put("relay", if (v) "BUILT_IN" else null)
    /** 집에 두는 폰을 잠시 멈췄으면 참. 로그인은 그대로 둔다. */
    var paused: Boolean
        get() = p.getBoolean("paused", false)
        set(v) = p.edit().putBoolean("paused", v).apply()
    /** 첫 화면에서 마지막으로 고른 PC */
    var last: String?
        get() = p.getString("last", null)
        set(v) = put("last", v)
    /** 언어와 화면 모드. auto면 기기 설정을 따른다. */
    var language: String
        get() = p.getString("language", null) ?: "auto"
        set(v) = put("language", v)
    var theme: String
        get() = p.getString("theme", null) ?: "auto"
        set(v) = put("theme", v)
    /** 바뀐 점을 마지막으로 보여 준 버전 */
    var seen: String
        get() = p.getString("seen", null).orEmpty()
        set(v) = put("seen", v)
    /** 뒤에서 설치를 시도했거나 알림을 보낸 새 버전. 같은 버전으로 되풀이하지 않는다. */
    var offered: String
        get() = p.getString("offered", null).orEmpty()
        set(v) = put("offered", v)
    var autoUpdate: Boolean
        get() = p.getBoolean("autoUpdate", true)
        set(v) = p.edit().putBoolean("autoUpdate", v).apply()
    /** 개인정보 처리방침에 동의했으면 참 */
    var agreed: Boolean
        get() = p.getBoolean("agreed", false)
        set(v) = p.edit().putBoolean("agreed", v).apply()
    /** 새 버전을 며칠마다 확인할지 */
    var updateDays: Int
        get() = p.getInt("updateDays", 7)
        set(v) = p.edit().putInt("updateDays", v).apply()
    /** 업데이트 목록에서 본 가장 높은 버전. 이보다 낮은 목록은 받지 않는다. */
    var newestSeen: String
        get() = p.getString("newestSeen", "")!!
        set(v) = p.edit().putString("newestSeen", v).apply()
    /** 이 폰이 Tailscale에서 쓰는 이름. 인증서 기록에 공개되므로 새로 로그인하는 폰은 앱을 알 수 없는 이름을 쓴다. */
    var nodeName: String?
        get() = p.getString("nodeName", null)
        set(v) = p.edit().putString("nodeName", v).apply()
    /** 업데이트를 마지막으로 확인한 시각 */
    var checkedAt: Long
        get() = p.getLong("checkedAt", 0)
        set(v) = p.edit().putLong("checkedAt", v).apply()
    /** 연결된 AI 목록([app.pcpower.core.AiBook]) */
    var ai: String?
        get() = vault.get("ai")
        set(v) { vault.put("ai", v) }
    /** 이 폰에서 허용한 AI들. 나중에 연결한 PC도 그 AI가 다룰 수 있게 더할 때 쓴다. */
    var myAis: Set<String>
        get() = p.getStringSet("myAis", null)?.toSet().orEmpty()
        set(v) = p.edit().putStringSet("myAis", v).apply()
    /** 밖에서 쓸 준비를 끝까지 마친 적이 있으면 참. 그 뒤의 로그인 요청은 로그인이 끝나서 온 것이다. */
    var loggedIn: Boolean
        get() = p.getBoolean("loggedIn", false)
        set(v) = p.edit().putBoolean("loggedIn", v).apply()
    /** Tailscale 로그인이 끝나는 시각(초). 끝나지 않게 했으면 0, 아직 모르면 -1 */
    var expiry: Long
        get() = p.getLong("expiry", -1)
        set(v) = p.edit().putLong("expiry", v).apply()
    /** 로그인이 끝나지 않게 하는 일을 나중으로 미뤘으면 참 */
    var expiryLater: Boolean
        get() = p.getBoolean("expiryLater", false)
        set(v) = p.edit().putBoolean("expiryLater", v).apply()
    /** 위젯마다 고른 PC. 없앤 위젯은 null을 넣어 지운다. */
    fun widget(id: Int): String? = p.getString("widget$id", null)
    fun widget(id: Int, pc: String?) = p.edit().putString("widget$id", pc).apply()
    /** PC마다 위젯에 적을 마지막 상태 */
    fun widgetSeen(pc: String): Widgets.Seen = Widgets.Seen.of(p.getString("widgetSeen$pc", null))
    fun widgetSeen(pc: String, seen: Widgets.Seen) = put("widgetSeen$pc", seen.toJson())
    /** 연결된 PC들이 서로를 다룰 때 쓰는 비밀을 만드는 씨앗 */
    val peerSecret: String
        get() = synchronized(LOCK) { vault.get("peerSecret") ?: Crypto.randomHex(32).also { vault.put("peerSecret", it) } }
    /** PC와 집에 두는 폰마다 마지막으로 알려 준 내용의 지문([app.pcpower.core.Circle]) */
    var sent: Map<String, String>
        get() = p.getString("sent", null)?.let { t -> JSONObject(t).let { o -> o.keys().asSequence().associateWith(o::getString) } }.orEmpty()
        set(v) = put("sent", JSONObject(v).toString())
    /** 다른 장소의 PC들([app.pcpower.core.Others]). 집에 두는 폰만 쓴다. */
    var others: String?
        get() = vault.get("others")
        set(v) { vault.put("others", v) }
    /** 새로 연결해서, 집에 두는 폰과 이어 주고 예전 폰의 PC들을 이어받는 일이 남은 PC */
    var fresh: Set<String>
        get() = p.getStringSet("fresh", null)?.toSet().orEmpty()
        set(v) = p.edit().putStringSet("fresh", v).apply()
    val relaying: Boolean get() = relay && !paused && links.isNotEmpty()
    val phoneId: String
        get() = p.getString("phoneId", null) ?: Crypto.randomHex(16).also { put("phoneId", it) }

    private companion object { val LOCK = Any() }
}

enum class Role(val id: String) { HOME("home"), CARRY("carry") }
