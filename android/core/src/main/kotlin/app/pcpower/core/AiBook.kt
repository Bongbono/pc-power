package app.pcpower.core

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest

/** AI가 PC를 켜거나 끈 일 하나 */
data class Did(val pc: String, val name: String, val on: Boolean, val at: Long) {
    fun toJson(): JSONObject = JSONObject().put("pc", pc).put("name", name).put("on", on).put("at", at)
    companion object { fun of(o: JSONObject) = Did(o.getString("pc"), o.getString("name"), o.getBoolean("on"), o.getLong("at")) }
}

/** 연결된 AI 하나. 열쇠는 되돌릴 수 없게 바꾼 값(SHA-256)만 적어 둔다. */
data class Ai(
    val id: String,
    val name: String,
    /** 이 AI에 넣은 주소. 지금 주소와 다르면 AI에 새 주소를 넣어야 한다. */
    val url: String,
    /** 다룰 수 있는 PC. 집에 두는 폰에서 허용했으면 null이고, 그 폰에 연결된 PC 모두 */
    val pcs: Set<String>?,
    val since: Long,
    /** 마지막으로 상태를 본 시각 */
    val seen: Long = 0,
    val did: List<Did> = emptyList(),
    val client: String = "",
    val access: Map<String, Long> = emptyMap(),
    val refresh: String = "",
    /** 바로 전의 갱신 열쇠. 새 열쇠를 받지 못했거나 처음 열쇠를 계속 쓰는 AI도 끊기지 않게 한다. */
    val before: String = "",
    /** 이 AI를 허용한 들고 다니는 폰들. 그 폰과 연결된 다른 장소의 PC도 다룬다. */
    val by: Set<String> = emptySet(),
) {
    fun covers(pc: String) = pcs == null || pc in pcs

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("url", url).put("pcs", pcs?.let { JSONArray(it.toList()) }).put("since", since)
        .put("seen", seen).put("did", JSONArray(did.map { it.toJson() })).put("client", client)
        .put("access", JSONObject().also { o -> access.forEach { (k, v) -> o.put(k, v) } }).put("refresh", refresh).put("before", before).put("by", JSONArray(by.toList()))

    companion object {
        fun of(o: JSONObject) = Ai(o.getString("id"), o.getString("name"), o.getString("url"), o.optJSONArray("pcs")?.strings()?.toSet(), o.getLong("since"),
            o.getLong("seen"), o.getJSONArray("did").objects().map(Did::of), o.getString("client"),
            o.getJSONObject("access").let { a -> a.keys().asSequence().associateWith { k -> a.getLong(k) } }, o.getString("refresh"), o.getString("before"), o.optJSONArray("by")?.strings()?.toSet().orEmpty())
    }
}

/** 다른 기기에 보여 주는, 열쇠를 뺀 모습. old면 주소가 바뀌어 지금은 쓸 수 없다. */
data class AiView(val id: String, val name: String, val old: Boolean, val seen: Long, val did: List<Did>) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("old", old).put("seen", seen).put("did", JSONArray(did.map { it.toJson() }))
    companion object { fun of(o: JSONObject) = AiView(o.getString("id"), o.getString("name"), o.optBoolean("old"), o.optLong("seen"), o.getJSONArray("did").objects().map(Did::of)) }
}

/** 허용을 기다리는 AI. number는 AI 쪽 화면에도 보이는 숫자, host는 연결이 끝나면 돌아갈 곳 */
data class AiAsk(val id: String, val name: String, val number: Int, val host: String) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("number", number).put("host", host)
    companion object { fun of(o: JSONObject) = AiAsk(o.getString("id"), o.getString("name"), o.getInt("number"), o.getString("host")) }
}

/** 화면에 보여 줄 AI 연결의 지금 모습. url이 비어 있으면 아직 연결할 수 없다. */
data class AiState(val url: String, val list: List<AiView>, val asks: List<AiAsk>) {
    fun toJson(): JSONObject = JSONObject().put("url", url).put("list", JSONArray(list.map { it.toJson() })).put("asks", JSONArray(asks.map { it.toJson() }))
    companion object { fun of(o: JSONObject) = AiState(o.getString("url"), o.getJSONArray("list").objects().map(AiView::of), o.getJSONArray("asks").objects().map(AiAsk::of)) }
}

fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

/** 집에 두는 폰이 기억하는 연결된 AI들과, 허용을 기다리는 요청 */
class AiBook(
    private val load: () -> String?,
    private val save: (String) -> Unit,
    /** 지금 AI에 넣을 주소(https://…/mcp). 밖에서 쓸 준비가 안 됐으면 null */
    private val url: () -> String?,
    /** 목록이나 기다리는 요청이 바뀌면 부른다. */
    private val changed: () -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** 인터넷에서 온 연결 요청. 페이지를 연 브라우저만 [id]를 안다. */
    internal class Pending(val id: String, val number: Int, val client: Client, val redirect: String, val state: String, val challenge: String, val until: Long) {
        var ai: String? = null
        var denied = false
        var code: String? = null
        var used = false
    }

    /** 등록한 AI 프로그램. 저장하지 않고, 우리만 만들 수 있는 이름표(client_id) 안에 모두 담는다. */
    internal class Client(val id: String, val name: String, val redirects: List<String>)

    private var ais: List<Ai>
    private val secret: String
    private val pending = ArrayList<Pending>()
    private val recent = ArrayDeque<Long>()
    private val calls = HashMap<String, ArrayDeque<Long>>()
    /** 폰에서 AI 연결 화면을 연 뒤 30분 동안만 요청을 보여 준다. 주소를 아는 남이 창을 띄워 귀찮게 할 수 없다. */
    private var openUntil = 0L

    init {
        val o = load()?.let(::JSONObject)
        ais = o?.getJSONArray("ais")?.objects()?.map(Ai::of).orEmpty()
        secret = o?.getString("secret") ?: Crypto.randomHex(32)
        if (o == null) write()
    }

    private fun write() = save(JSONObject().put("secret", secret).put("ais", JSONArray(ais.map { it.toJson() })).toString())
    private fun set(all: List<Ai>) { if (all != ais) { ais = all; write() } }
    private fun edit(id: String, change: (Ai) -> Ai) = set(ais.map { if (it.id == id) change(it) else it })

    // ---- 화면과 다른 기기에서 쓰는 것. pc가 null이면 이 폰 자신이다. ----

    @Synchronized fun state(pc: String?): AiState {
        tidy()
        val here = url().orEmpty()
        val list = ais.filter { pc == null || it.covers(pc) }.map { a -> AiView(a.id, a.name, here.isNotEmpty() && a.url != here, a.seen, a.did.filter { pc == null || it.pc == pc }) }
        val asks = if (now() > openUntil) emptyList() else pending.filter { it.ai == null && !it.denied }.map { AiAsk(it.id.take(16), it.client.name, it.number, host(it.redirect)) }
        return AiState(here, list, asks)
    }

    fun open() { synchronized(this) { openUntil = now() + 1_800_000 }; changed() }

    /** 허용하고 그 AI의 id를 돌려준다. 그 사이에 요청이 끝났으면 null */
    fun allow(ask: String, pc: String?, by: Set<String> = emptySet()): String? = synchronized(this) {
        tidy()
        val p = pending.find { it.id.take(16) == ask && !it.denied && it.ai == null } ?: return null
        // 같은 AI가 다시 연결하면 이름과 기록을 이어 쓴다.
        val same = ais.find { it.client == p.client.id }
        val ai = same?.copy(url = url() ?: return null, pcs = if (pc == null || same.pcs == null) null else same.pcs + pc, by = same.by + by)
            ?: Ai(Crypto.randomHex(8), p.client.name, url() ?: return null, pc?.let(::setOf), now(), client = p.client.id, by = by)
        set(ais.filter { it.id != ai.id } + ai)
        p.ai = ai.id; p.code = Crypto.randomHex(32)
        ai.id
    }.also { changed() }

    fun deny(ask: String) { synchronized(this) { pending.find { it.id.take(16) == ask && it.ai == null }?.denied = true }; changed() }
    fun cut(id: String) { synchronized(this) { set(ais.filter { it.id != id }); pending.removeAll { it.ai == id } }; changed() }
    fun rename(id: String, name: String) { val n = clean(name); if (n.isNotEmpty()) { synchronized(this) { edit(id) { it.copy(name = n) } }; changed() } }

    /** 연결된 다른 폰이 보낸 요청. 그 폰이 연결된 [pc]에 대해서만 할 수 있다. */
    fun serve(pc: String, path: String, body: String): JSONObject {
        fun o() = JSONObject(body)
        fun mine(id: String): String { if (synchronized(this) { ais.none { it.id == id && it.covers(pc) } }) throw Refused("not_found"); return id }
        var allowed: String? = null
        when (path) {
            "/ai" -> { }
            "/ai/open" -> open()
            "/ai/allow" -> allowed = allow(o().getString("id"), pc, setOfNotNull(o().optString("by").ifEmpty { null })) ?: throw Refused("expired")
            "/ai/deny" -> deny(o().getString("id"))
            "/ai/name" -> rename(mine(o().getString("id")), o().getString("name"))
            "/ai/cut" -> cut(mine(o().getString("id")))
            // 이 PC에도 연결된 폰이, 이미 허용한 AI에 이 PC를 더한다.
            "/ai/add" -> { synchronized(this) { edit(o().getString("id")) { a -> a.copy(pcs = a.pcs?.plus(pc)) } }; changed() }
            else -> throw Refused("not_found")
        }
        return state(pc).toJson().put("allowed", allowed)
    }

    /** 들고 다니는 폰이, 자기가 허용한 AI들을 알려 준다. */
    @Synchronized internal fun belongs(ids: Set<String>, phone: String) = set(ais.map { if (it.id in ids) it.copy(by = it.by + phone) else it })

    // ---- 인터넷 쪽(AiServer)에서 쓰는 것 ----

    private fun tidy() {
        val t = now()
        pending.removeAll { it.until < t }
        // 허용했지만 AI가 연결을 마치지 않은 것은 지운다.
        set(ais.filter { it.refresh.isNotEmpty() || t - it.since < 600_000 })
    }

    internal fun register(name: String, redirects: List<String>): Client {
        val body = JSONObject().put("n", name.ifEmpty { host(redirects[0]) }).put("r", JSONArray(redirects)).put("x", Crypto.randomHex(8)).toString()
        val text = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(body.toByteArray())
        return client(text + "." + tag("client", text))!!
    }

    private fun tag(kind: String, text: String) = Crypto.hex(Crypto.hmac(secret, "$kind\n$text"))
    internal fun secretOf(client: String) = tag("secret", client)

    internal fun client(id: String): Client? {
        val text = id.substringBefore('.')
        if (!same(id.substringAfter('.', ""), tag("client", text))) return null
        val o = JSONObject(String(java.util.Base64.getUrlDecoder().decode(text)))
        return Client(id, o.getString("n"), o.getJSONArray("r").strings())
    }

    /** 요청이 너무 많으면 null */
    @Synchronized internal fun ask(client: Client, redirect: String, state: String, challenge: String): Pending? {
        tidy()
        val t = now()
        while (recent.isNotEmpty() && t - recent.first() > 60_000) recent.removeFirst()
        val waiting = pending.filter { it.ai == null && !it.denied }
        if (recent.size >= 10 || waiting.size >= 8) return null
        recent.addLast(t)
        val number = generateSequence { 10 + random.nextInt(90) }.first { n -> waiting.none { it.number == n } }
        return Pending(Crypto.randomHex(32), number, client, redirect, state, challenge, t + 600_000).also { pending += it; if (t < openUntil) later() }
    }

    private val random = java.security.SecureRandom()
    private fun later() = Thread(changed).start() // 자물쇠를 쥔 채 화면을 부르지 않는다.
    @Synchronized internal fun find(id: String): Pending? { tidy(); return pending.find { same(it.id, id) } }

    /** 한 번만 쓸 수 있는 코드를 열쇠로 바꾼다. 두 번 쓰면 누군가 훔친 것일 수 있어 연결을 끊는다. */
    @Synchronized internal fun exchange(code: String, check: (Pending) -> Boolean): Pair<String, String>? {
        tidy()
        val p = pending.find { it.code != null && same(it.code!!, code) } ?: return null
        if (p.used) { p.ai?.let { id -> set(ais.filter { it.id != id }); later() }; return null }
        if (!check(p)) return null
        p.used = true
        val ai = ais.find { it.id == p.ai } ?: return null
        val fresh = Crypto.randomHex(32); val access = Crypto.randomHex(32)
        edit(ai.id) { it.copy(access = mapOf(hash(access) to now() + HOUR), refresh = hash(fresh), before = "") }
        later()
        return access to fresh
    }

    @Synchronized internal fun renew(refresh: String, client: String): Pair<String, String>? {
        val h = hash(refresh)
        val ai = ais.find { (it.refresh == h || it.before == h) && it.client == client && it.url == url() } ?: return null
        val fresh = Crypto.randomHex(32); val access = Crypto.randomHex(32)
        edit(ai.id) { a -> a.copy(access = a.access.filterValues { it > now() }.entries.sortedBy { it.value }.takeLast(3).associate { it.key to it.value } + (hash(access) to now() + HOUR), refresh = hash(fresh), before = h) }
        return access to fresh
    }

    internal fun revoke(token: String) {
        val h = hash(token)
        val ai = synchronized(this) { ais.find { it.refresh == h || it.before == h || h in it.access } } ?: return
        cut(ai.id)
    }

    @Synchronized internal fun who(token: String): Ai? {
        val h = hash(token)
        return ais.find { (it.access[h] ?: 0) > now() && it.url == url() }
    }

    /** 1분에 60번까지 */
    @Synchronized internal fun busy(ai: String): Boolean {
        val q = calls.getOrPut(ai) { ArrayDeque() }; val t = now()
        while (q.isNotEmpty() && t - q.first() > 60_000) q.removeFirst()
        if (q.size >= 60) return true
        q.addLast(t); return false
    }

    internal fun saw(ai: String) = synchronized(this) { edit(ai) { it.copy(seen = now()) } }
    internal fun did(ai: String, pc: String, name: String, on: Boolean) { synchronized(this) { edit(ai) { it.copy(did = (listOf(Did(pc, name, on, now())) + it.did).take(20)) } }; changed() }

    internal companion object {
        const val HOUR = 3_600_000L
        fun hash(text: String) = Crypto.hash(text)
        fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
        fun clean(text: String) = text.filter { !it.isISOControl() && Character.getType(it) != Character.FORMAT.toInt() }.trim().take(40)
        fun host(redirect: String): String = URI(redirect).host ?: redirect
    }
}
