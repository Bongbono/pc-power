package app.pcpower.core

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/** 끄기 방식. PC 프로그램과 앱이 같은 값을 쓴다. */
enum class Mode(val id: String) {
    SLEEP("sleep"), HIBERNATE("hibernate"), SHUTDOWN("shutdown");
    companion object { fun of(id: String?) = entries.find { it.id == id } }
}

data class Status(val on: Boolean, val mode: Mode?, val viaRelay: Boolean, /** 방금 보낸 끄기 요청을 PC에서 취소했으면 참 */ val canceled: Boolean = false,
    /** 절전에 들어가라고 했지만 다른 프로그램이 막아 들어가지 못했으면 참 */ val awake: Boolean = false,
    /** 끄기까지 남은 초. 0이면 지금 막 들어가는 중이고, 끄는 중이 아니거나 v0.2까지의 PC면 -1 */ val left: Int = -1)

/**
 * PC 한 대를 다룬다. 같은 버튼이 집 안에서는 PC로 바로, 집 밖에서는 중계폰을 거쳐 가게 한다.
 * isRelay는 이 폰이 중계폰일 때 참. edit은 저장된 연결을 그 자리에서 고친다.
 */
class Remote(
    private val direct: Client?,
    private val lan: Lan?,
    private val isRelay: Boolean,
    private val load: () -> Link?,
    private val edit: ((Link) -> Link) -> Unit,
    private val me: () -> Named? = { null },
    private val renameMe: (Named) -> Unit = {},
    /** 이 폰의 배터리(%)와 충전 중인지. 집에 두는 폰일 때만 쓴다. */
    private val battery: () -> Pair<Int, Boolean>? = { null },
) {
    private fun relay(): RelayClient? = load()?.takeIf { !isRelay && it.relays.isNotEmpty() }?.let { RelayClient(it.relays, it.room) }

    /** 0이 아니면, 집에 두는 폰을 거치는 일은 이 시각까지만 기다린다. 넘으면 하지 않고 Refused("late") */
    var until = 0L

    /** PC에 직접 요청한다. 닿지 않으면 null. 공유기가 PC 주소를 바꿨으면 새 주소를 찾는다. */
    private fun <T> onPc(block: (Client, Link) -> T): T? {
        val client = direct ?: return null
        val pc = load() ?: return null
        try { return block(client, pc) } catch (e: IOException) { } catch (e: JSONException) { }
        val moved = try { lan?.discover(700) { it.id == pc.id }?.find { it.id == pc.id } } catch (e: IOException) { null }
        if (moved == null || moved.host == pc.host) return null
        return try {
            block(client, pc.copy(host = moved.host, port = moved.port)).also { edit { it.copy(host = moved.host, port = moved.port) } }
        } catch (e: IOException) { null } catch (e: JSONException) { null }
    }

    /** 상대가 알려 준 이름 가운데 새것을 받아들이고, 이쪽이 더 새것이면 상대에게 보낼 글을 돌려준다. */
    private fun names(s: JSONObject): JSONObject? {
        val out = JSONObject()
        fun pick(key: String, mine: Named): Named {
            val theirs = s.optJSONObject(key)?.let(Named::of) ?: return mine
            if (mine.at <= theirs.at) return theirs
            out.put(key, mine.toJson())
            return mine
        }
        me()?.let { mine -> pick("me", mine).let { if (it != mine) renameMe(it) } }
        edit { l ->
            listOf("pc", "place", "home").forEach(out::remove)
            val home = s.optJSONObject("home")
            val sameHome = home != null && home.getString("id") == l.relayId
            val pc = pick("pc", Named(l.name, l.nameAt))
            // 다른 폰으로 바뀌었으면 예전 폰의 이름을 물려주지 않는다.
            val relay = if (sameHome) pick("home", Named(l.relayName, l.relayAt)) else home?.let(Named::of) ?: Named("")
            // PC가 다른 장소로 옮겨졌으면 예전 장소의 이름을 그대로 두지 않는다.
            val there = s.optJSONObject("place")
            val placeId = there?.getString("id") ?: l.placeId
            val place = if (there == null || placeId == l.placeId) pick("place", l.place) else Named.of(there)
            l.copy(name = pc.name, nameAt = pc.at, placeId = placeId, place = place,
                relayId = home?.getString("id").orEmpty(), relayName = relay.name, relayAt = relay.at)
        }
        return out.takeIf { it.length() > 0 }
    }

    /** 집 안에서만 알 수 있는 상태. PC가 응답하지 않으면 null. */
    fun direct(): JSONObject? = onPc { c, l ->
        var used = ""
        val s = c.call(l, "GET", "/status", onSigned = { if (!l.signs) edit { it.copy(signs = true) } }, onNonce = { used = it })
        val room = if (s.getString("room") == Crypto.roomId(l.room)) l.room else c.fetchRoom(l)
        edit { it.copy(macs = s.getJSONArray("macs").strings().ifEmpty { it.macs }, room = room,
            relays = s.getJSONArray("relays").strings(), relayProblem = plain(s.getString("relayProblem")), home = s.optString("role") == "home", version = s.optString("app", "0.1.1"),
            facts = s.optString("facts"), stuck = s.optBoolean("stuck"), cable = s.optString("cable"), alone = s.optBoolean("alone"), battery = s.optInt("battery", -1), charging = s.optBoolean("charging", true),
            guests = s.optJSONArray("guests")?.objects()?.map { g -> Guest(g.getString("id"), g.getString("kind"), g.getString("name"), Crypto.unmask(g.getString("key"), l.key, "guest\n$used\n${g.getString("id")}\n${g.getString("by")}")) }.orEmpty(),
            carries = s.optJSONArray("carries")?.strings().orEmpty()) }
        names(s)?.let { c.call(l, "POST", "/names", it.toString()) }
        s
    }

    private fun read(s: JSONObject, on: Boolean, viaRelay: Boolean) =
        Status(on, Mode.of(s.optString("mode")), viaRelay, s.optBoolean("canceled"), s.optBoolean("awake"), s.optInt("left", -1))

    /** 마지막 [status]에서 집에 두는 폰에 묻지 못한 이유. 물었거나 묻지 않았으면 null */
    var silent: Exception? = null
        private set

    /** 닿을 길이 없으면 null. */
    fun status(askRelay: Boolean): Status? {
        silent = null
        direct()?.let { return read(it, true, false) }
        val relay = relay()
        if (!askRelay || relay == null) return null
        return try {
            val s = relay.ask("/status", until = until)
            names(s)?.let { n -> try { relay.ask("/names", n.toString(), until) } catch (e: Refused) { if (e.reason != "late") throw e } }
            if (s.has("battery")) edit { it.copy(battery = s.getInt("battery"), charging = s.optBoolean("charging", true), cable = s.optString("cable"), alone = s.optBoolean("alone")) }
            read(s, s.getBoolean("on"), true)
        } catch (e: IOException) { missed(e) } catch (e: Refused) { if (e.reason == "not_paired") missed(e) else throw e }
    }

    /** 와이파이에 있으면 집 안일 수 있으므로, 부른 쪽이 정하게 이유만 적어 둔다. */
    private fun missed(e: Exception): Status? { if (lan == null) throw e; silent = e; return null }

    /** /do/sleep, /do/hibernate, /do/shutdown, /do/restart, /mode/... */
    fun send(path: String) {
        if (sendDirect(path)) return
        (relay() ?: throw IOException("PC에 닿지 않아요")).ask(path, mine(), until)
    }

    /** 집에 두는 폰을 거칠 때, 사용 이력에 적을 이 폰의 이름 */
    private fun mine() = By("phone", me()?.name.orEmpty()).body()

    /** PC에 글을 전한다. PC에 바로 닿지 않으면 집에 두는 폰이 맡아 두었다가 PC가 켜지면 전한다. */
    fun give(path: String, body: String) { if (!sendDirect(path, body)) (relay() ?: throw IOException("PC에 닿지 않아요")).ask(path, body) }

    /** 폰을 바꾸면서 예전 폰이 쓰던 다른 PC들의 연결을 이어받는다. PC에 직접 닿을 때만 한다. */
    fun gifts(): List<Link> = onPc { c, l ->
        var used = ""
        val all = c.call(l, "GET", "/gifts", onNonce = { used = it }).getJSONArray("list").objects().map { g ->
            fun open(what: String) = Crypto.unmask(g.getString(what), l.key, "gift\n$used\n${g.getString("id")}\n$what")
            val p = Peer.of(g)
            Link("0.0.0.0", PC_PORT, g.getString("device"), open("key"), p.id, p.name, p.macs, open("room"), relays = p.relays, nameAt = p.at, placeId = p.placeId, place = p.place, mode = p.mode, signs = true)
        }
        if (all.isNotEmpty()) c.call(l, "POST", "/gifts/got")
        all
    }.orEmpty()

    /** PC에서 새 앱을 받는다. PC에 닿지 않으면 거짓. */
    fun download(to: java.io.File): Boolean = onPc { c, l -> c.download(l, "/update.apk", to) } != null

    /** PC에만 직접 보낸다. */
    fun sendDirect(path: String, body: String = ""): Boolean = askDirect(path, body) != null
    fun askDirect(path: String, body: String): JSONObject? = onPc { c, l -> c.call(l, "POST", path, body) }

    /**
     * 켜기 신호는 답이 없다. 집 안 신호와 중계폰의 신호를 모두 써서 확실하게 한다.
     * 중계폰이 신호를 보냈다고 답하면 참.
     */
    fun wake(): Boolean {
        val pc = load() ?: throw IOException("연결된 PC가 없어요")
        var sent = false
        var failure: IOException? = null
        if (lan != null) try { lan.wake(pc.macs); sent = true } catch (e: IOException) { failure = e }
        val relay = relay()
        if (relay != null) try { relay.ask("/wake", mine()); return true } catch (e: IOException) { failure = e } catch (e: Refused) { if (!sent) throw e } // 함께 쓰는 열쇠가 바뀐 것을 이 폰만 모를 수 있다. 집 안의 신호로도 켜진다.
        if (sent) return false
        throw failure ?: IOException("집 밖에서 켜려면 집에 두는 폰이 필요해요")
    }

    /** PC가 꺼져 있어 맡아 둔 일을 전한다. */
    fun deliver() {
        for ((name, parcel) in load()?.parcels.orEmpty()) {
            val done = try { sendDirect(parcel.substringBefore('\n'), parcel.substringAfter('\n')) } catch (e: Refused) { e.sure } // 다른 기기가 꾸민 거절이면 계속 맡아 둔다.
            if (done) edit { if (it.parcels[name] == parcel) it.copy(parcels = it.parcels - name) else it }
        }
    }

    /** 지금 전하지 못하면 맡아 두었다가 PC가 켜지면 전한다. */
    fun giveLater(name: String, path: String, body: String) { if (!(try { sendDirect(path, body) } catch (e: Refused) { true })) keep(name, path, body) }

    private fun keep(name: String, path: String, body: String): JSONObject {
        edit { it.copy(parcels = (it.parcels - name + (name to "$path\n$body")).entries.toList().takeLast(20).associate { e -> e.key to e.value }) }
        return JSONObject().put("later", true)
    }

    /** 다른 PC나 다른 장소의 집에 두는 폰이 보낸 요청. 켜기 말고는 PC가 허용할지 정한다. */
    fun serve(guest: Guest, path: String, body: String): JSONObject {
        load() ?: throw Refused("not_paired")
        if (path == "/status" || path == "/wake") return serve(path, "")
        if (!GUEST.matches(path)) throw Refused("not_found")
        val whole = JSONObject().put("key", guest.keyId).put("path", path).put("body", body).toString()
        return askDirect("/guest", whole) ?: if (path == "/cut") keep("cut " + JSONObject(body).getString("phone"), "/guest", whole) else throw IOException("PC에 닿지 않아요")
    }

    /** 중계폰에서 메인폰의 요청을 처리한다. */
    fun serve(path: String, body: String): JSONObject {
        load() ?: throw Refused("not_paired")
        return when {
            path == "/peers" -> askDirect(path, body) ?: keep("peers " + JSONObject(body).getString("by"), path, body)
            path == "/status" -> {
                val s = direct()
                val l = load() ?: throw Refused("not_paired")
                JSONObject().put("on", s != null).put("mode", s?.optString("mode") ?: l.mode.id).put("canceled", s?.optBoolean("canceled") ?: false).put("awake", s?.optBoolean("awake") ?: false).put("left", s?.optInt("left", -1) ?: -1)
                    .put("cable", l.cable).put("alone", l.alone).put("macs", org.json.JSONArray(l.macs)).apply { battery()?.let { (level, charging) -> put("battery", level).put("charging", charging) } }
                    .put("pc", Named(l.name, l.nameAt).toJson()).put("place", l.place.toJson().put("id", l.placeId)).apply {
                        if (l.relayId.isNotEmpty()) put("home", Named(l.relayName, l.relayAt).toJson().put("id", l.relayId))
                    }
            }
            path == "/names" -> { rename(JSONObject(body)); try { direct() } catch (e: Refused) { }; JSONObject() }
            path == "/wake" -> { (lan ?: throw IOException("와이파이에 연결되어 있지 않아요")).wake(load()!!.macs); JSONObject() }
            ALLOWED.matches(path) -> { if (!sendDirect(path, if (path.startsWith("/do/")) By.phone(body).body() else "")) throw IOException("PC에 닿지 않아요"); JSONObject() }
            else -> throw Refused("not_found")
        }
    }

    /** 밖에서 바꾼 이름을 받아 둔다. PC가 꺼져 있으면 켜졌을 때 전한다. */
    private fun rename(o: JSONObject) {
        fun pick(key: String, mine: Named): Named {
            val n = o.optJSONObject(key)?.let(Named::of) ?: return mine
            val name = n.name.trim().take(40)
            return if (name.isEmpty() || n.at <= mine.at) mine else Named(name, minOf(n.at, System.currentTimeMillis() + 300_000))
        }
        me()?.let { mine -> pick("home", mine).let { if (it != mine) renameMe(it) } }
        edit { l ->
            val pc = pick("pc", Named(l.name, l.nameAt)); val home = pick("home", Named(l.relayName, l.relayAt))
            l.copy(name = pc.name, nameAt = pc.at, place = pick("place", l.place), relayName = home.name, relayAt = home.at)
        }
    }

    private companion object { val ALLOWED = Regex("/do/(sleep|hibernate|shutdown|restart)|/mode/(sleep|hibernate|shutdown)"); val GUEST = Regex("/do/(sleep|hibernate|shutdown)|/cut|/swap") }
}

/** v0.3까지의 PC 프로그램이 보내는 글은 말끝이 다르다. 지금 쓰는 말로 바꿔야 번역도 찾을 수 있다. */
internal fun plain(said: String) = said.replace("않습니다", "않아요").replace("습니다", "어요").replace("합니다", "해요").replace("끝납니다", "끝나요")
