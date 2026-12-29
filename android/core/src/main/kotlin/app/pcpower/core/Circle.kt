package app.pcpower.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/**
 * 다른 PC 하나를 켜고 끄는 데 필요한 것. 같은 폰을 들고 다니는 PC끼리 서로를 다룰 수 있게 그 폰이 나눠 준다.
 * [key]는 두 기기만 아는 비밀이라, 한쪽의 연결을 끊으면 그쪽만 못 쓰게 된다.
 */
data class Peer(
    val id: String,
    /** pc, 또는 다른 장소의 집에 두는 폰이면 home */
    val kind: String,
    val name: String,
    val at: Long,
    val placeId: String,
    val place: Named,
    val macs: List<String>,
    val mode: Mode,
    val relays: List<String>,
    val key: String,
    val cable: String = "",
) {
    fun toJson(key: String = this.key): JSONObject = JSONObject().put("id", id).put("kind", kind).put("name", name).put("at", at).put("placeId", placeId).put("place", place.toJson())
        .put("macs", JSONArray(macs)).put("mode", mode.id).put("relays", JSONArray(relays)).put("key", key).put("cable", cable)
    companion object {
        fun of(o: JSONObject) = Peer(o.getString("id"), o.getString("kind"), o.getString("name"), o.getLong("at"), o.getString("placeId"), Named.of(o.getJSONObject("place")),
            o.getJSONArray("macs").strings(), Mode.of(o.optString("mode")) ?: Mode.SLEEP, o.getJSONArray("relays").strings(), o.getString("key").also { if (!Crypto.isSecret(it)) throw JSONException("key") }, o.optString("cable"))
    }
}

/** 들고 다니는 폰이 하는 일: 자기와 연결된 PC들을 서로 알게 하고, 집에 두는 폰의 AI가 다른 장소의 PC도 다루게 한다. */
class Circle(
    private val secret: String,
    private val phoneId: String,
    private val links: () -> List<Link>,
    private val remote: (String) -> Remote,
    /** 상대마다 마지막으로 보낸 내용의 지문. 같은 것을 되풀이해 보내지 않는다. */
    private val sent: () -> Map<String, String>,
    private val remember: (Map<String, String>) -> Unit,
    /** 이 폰에서 허용한 AI들 */
    private val ais: () -> Set<String> = { emptySet() },
) {
    /** 두 기기가 함께 쓸 비밀. 이 폰의 비밀로 만들어서 언제 계산해도 같다. */
    private fun key(a: String, b: String) = Crypto.hex(Crypto.hmac(secret, "peer\n" + listOf(a, b).sorted().joinToString("\n")))
    /** 다시 연결하면 비밀도 바뀌게, 연결할 때마다 새로 받는 이름표를 섞는다. */
    private fun tag(l: Link) = l.id + ":" + l.device
    private fun peer(of: Link, to: String) = Peer(of.id, "pc", of.name, of.nameAt, of.placeId, of.place, of.macs, of.mode, of.relays, key(tag(of), to), of.cable)
    private fun home(l: Link) = "home:" + l.placeId

    /** [to]에 알려 줄 다른 PC들과, [to]를 다룰 수 있는 다른 장소의 집에 두는 폰들 */
    internal fun forPc(to: Link, all: List<Link>): List<Peer> =
        all.filter { it.id != to.id && !it.alone }.map { peer(it, tag(to)) } +
        all.filter { it.placeId != to.placeId && it.relays.isNotEmpty() }.distinctBy { it.placeId }.map { Peer(home(it), "home", it.relayName, 0, it.placeId, it.place, emptyList(), Mode.SLEEP, emptyList(), key(home(it), tag(to))) }

    /** 닿지 않거나 아직 이 일을 모르는 상대는 다음에 다시 한다. */
    fun sync() {
        val all = links()
        val now = HashMap<String, String>()
        fun tell(who: String, text: String, empty: Boolean, send: () -> Unit) {
            val mark = AiBook.hash("2\n$text").take(24) // 앞의 숫자를 바꾸면 모두에게 한 번 다시 알린다. v1.0.1까지의 PC는 연결을 막았던 PC를 지웠다.
            val before = sent()[who]
            if (before == mark || before == null && empty) { before?.let { now[who] = it }; return }
            try { send(); now[who] = mark } catch (e: IOException) { before?.let { now[who] = it } } catch (e: Refused) { before?.let { now[who] = it } }
        }
        for (l in all.filter { knows(it.version) }) {
            val list = forPc(l, all)
            tell("pc " + l.device, JSONArray(list.map { it.toJson() }).toString(), list.isEmpty()) {
                val salt = Crypto.randomHex(12)
                remote(l.id).give("/peers", JSONObject().put("by", l.device).put("salt", salt)
                    .put("list", JSONArray(list.map { it.toJson(Crypto.unmask(it.key, l.key, "peer\n$salt\n${it.id}")) })).toString())
            }
        }
        for (l in all.filter { it.relays.isNotEmpty() }.distinctBy { it.placeId }) {
            val list = all.filter { it.placeId != l.placeId && it.relays.isNotEmpty() }.map { peer(it, home(l)) }
            val mine = ais().sorted()
            val body = JSONObject().put("phone", phoneId).put("by", l.device).put("ais", JSONArray(mine)).put("list", JSONArray(list.map { it.toJson() })).toString()
            tell("home " + l.placeId + l.relayId, body, list.isEmpty()) { RelayClient(l.relays, l.room).ask("/others", body) }
        }
        remember(now)
    }

    /**
     * 집에 두는 폰이 없는 새 PC를, 같은 와이파이에 있는 집에 두는 폰과 이어 준다. 사용자는 그 폰을 만질 필요가 없다.
     * 이어 줬으면 참
     */
    fun adopt(fresh: Link): Boolean {
        for (l in links().filter { it.id != fresh.id && it.relays.isNotEmpty() }.distinctBy { it.placeId }) try {
            val desk = RelayClient(l.relays, l.room)
            val f = desk.ask("/home/find", JSONObject().put("pc", fresh.id).toString())
            if (!f.getBoolean("found")) continue
            val device = Crypto.randomHex(8); val key = Crypto.randomHex(32); val salt = Crypto.randomHex(12)
            val place = Named.of(f.getJSONObject("place")); val placeId = f.getString("placeId")
            desk.ask("/home/take", JSONObject().put("link", fresh.copy(host = f.getString("host"), port = f.getInt("port"), device = device, key = key, home = true, placeId = placeId, place = place).toJson()).toString())
            try {
                if (remote(fresh.id).askDirect("/adopt", JSONObject().put("device", device).put("phone", f.getString("phone")).put("name", f.getString("name")).put("nameAt", f.getLong("at"))
                        .put("placeId", placeId).put("place", place.name).put("placeAt", place.at).put("salt", salt).put("key", Crypto.unmask(key, fresh.key, "adopt\n$salt")).toString()) != null) return true
            } catch (e: Refused) { }
            desk.ask("/home/drop", JSONObject().put("pc", fresh.id).put("device", device).toString())
        } catch (e: IOException) { } catch (e: Refused) { }
        return false
    }

    companion object {
        /** 이 일을 아는 버전(v1.0.0)이면 참 */
        fun knows(version: String): Boolean {
            val v = version.split('.').map { it.toIntOrNull() ?: 0 }
            return v.size >= 2 && (v[0] > 0 || v[1] >= 4)
        }
    }
}

/** 집에 두는 폰이 기억하는 다른 장소의 PC들. 들고 다니는 폰이 알려 주고, 허용한 AI만 쓴다. */
class Others(private val load: () -> String?, private val save: (String) -> Unit) {
    private class Given(val pc: String, val by: String, val phone: String, val list: List<Peer>)
    private fun all() = load()?.let { t -> JSONArray(t).objects().map { Given(it.getString("pc"), it.getString("by"), it.getString("phone"), it.getJSONArray("list").objects().map(Peer::of)) } }.orEmpty()
    private fun write(all: List<Given>) = save(JSONArray(all.map { JSONObject().put("pc", it.pc).put("by", it.by).put("phone", it.phone).put("list", JSONArray(it.list.map { p -> p.toJson() })) }).toString())

    @Synchronized fun put(pc: String, o: JSONObject) {
        val g = Given(pc, o.getString("by"), o.getString("phone"), o.getJSONArray("list").objects().map(Peer::of))
        write(all().filter { it.phone != g.phone } + g)
    }

    /** PC에서 연결을 끊은 폰이 알려 준 것은 버린다. */
    @Synchronized fun tidy(links: List<Link>) {
        val before = all()
        val after = before.filter { g -> links.find { it.id == g.pc }.let { it != null && (it.carries.isEmpty() || g.by in it.carries) } }
        if (after.size != before.size) write(after)
    }

    /** 이 AI가 다룰 수 있는 다른 장소의 PC들. 집에 두는 폰에서 허용한 AI는 누가 허용했는지 모르므로, 알려 준 폰이 하나뿐일 때만 쓴다. */
    @Synchronized fun of(ai: Ai): List<Peer> {
        val g = all()
        val mine = if (ai.by.isNotEmpty()) g.filter { it.phone in ai.by } else if (ai.pcs == null && g.size == 1) g else emptyList()
        return mine.flatMap { it.list }.distinctBy { it.id }
    }
}

/** 집에 두는 폰의 창구. 어느 열쇠로 잠근 요청인지에 따라 할 수 있는 일이 다르다. */
class Desk(
    private val links: () -> List<Link>,
    private val remote: (String) -> Remote,
    private val book: AiBook,
    private val others: Others,
    private val phoneId: () -> String,
    private val me: () -> Named,
    private val find: (String) -> Found?,
    private val add: (Link) -> Unit,
    private val drop: (String) -> Unit,
    private val watch: Watch? = null,
) {
    /** 연결된 폰은 PC의 id, 다른 PC와 다른 장소의 폰은 'PC의 id 열쇠이름' */
    fun rooms(): Map<String, String> = links().flatMap { l -> l.guests.map { "${l.id} ${it.keyId}" to it.key } + (l.id to l.room) }.toMap()

    fun serve(who: String, path: String, body: String): JSONObject {
        val pc = who.substringBefore(' ')
        if (' ' in who) {
            val guest = links().find { it.id == pc }?.guests?.find { it.keyId == who.substringAfter(' ') } ?: throw Refused("not_paired")
            // 다른 장소의 집에 두는 폰은 AI가 시킨 일만 전한다.
            if (path == "/wake" && watch != null) { watch.wake(pc, if (guest.kind == "home") By("ai", By.phone(body).name) else By("pc", guest.name)); return JSONObject() }
            return remote(pc).serve(guest, path, body)
        }
        return when {
            path.startsWith("/ai") -> book.serve(pc, path, body)
            path == "/wake" && watch != null -> { watch.wake(pc, By.phone(body)); JSONObject() }
            path.startsWith("/diary") && watch != null -> watch.serve(pc, path)
            path == "/others" -> JSONObject(body).let { o -> others.put(pc, o); book.belongs(o.getJSONArray("ais").strings().toSet(), o.getString("phone")); JSONObject() }
            path == "/home/find" -> {
                val wanted = JSONObject(body).getString("pc"); val l = links().find { it.id == pc } ?: throw Refused("not_paired")
                val f = if (links().any { it.id == wanted }) null else find(wanted)
                JSONObject().put("found", f != null).put("host", f?.host.orEmpty()).put("port", f?.port ?: 0).put("phone", phoneId()).put("name", me().name).put("at", me().at).put("placeId", l.placeId).put("place", l.place.toJson())
            }
            path == "/home/take" -> (Link.fromJson(JSONObject(body).getString("link")) ?: throw Refused("bad_request")).let { new ->
                if (links().any { it.id == new.id }) throw Refused("busy")
                add(new.copy(guests = emptyList(), parcels = emptyMap())); JSONObject()
            }
            path == "/home/drop" -> JSONObject(body).let { o -> if (links().any { it.id == o.getString("pc") && it.device == o.getString("device") }) drop(o.getString("pc")); JSONObject() }
            else -> remote(pc).serve(path, body)
        }
    }
}
