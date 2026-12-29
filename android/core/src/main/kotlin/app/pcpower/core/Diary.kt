package app.pcpower.core

import org.json.JSONArray
import org.json.JSONObject

/** 누가 켜거나 껐는지. kind는 phone, pc(다른 PC), ai, local(PC에서 직접) */
data class By(val kind: String, val name: String = "") {
    fun toJson(): JSONObject = JSONObject().put("kind", kind).put("name", name)
    /** PC나 집에 두는 폰에 보내는 글 */
    fun body() = JSONObject().put("by", toJson()).toString()
    companion object {
        private val KINDS = setOf("phone", "pc", "ai", "local")
        fun of(o: JSONObject) = By(o.optString("kind").takeIf { it in KINDS } ?: "local", AiBook.clean(o.optString("name")))
        /** 폰이 보낸 글에서 읽는다. 폰은 폰이라고만 말할 수 있다. v1.0.2까지의 폰은 알려 주지 않는다. */
        fun phone(body: String) = By("phone", try { JSONObject(body).optJSONObject("by")?.let(::of)?.name } catch (e: org.json.JSONException) { null }.orEmpty())
    }
}

/** 사용 이력의 한 줄. what은 on, sleep, hibernate, shutdown, restart이고, why는 되지 않은 이유(됐으면 빈 글자) */
data class Event(val at: Long, val what: String, val by: By, val why: String = "") {
    fun toJson(): JSONObject = by.toJson().put("at", at).put("what", what).put("why", why)
    companion object { fun of(o: JSONObject) = Event(o.getLong("at"), o.getString("what"), By.of(o), o.optString("why").take(20)) }
}

/**
 * 집에 두는 폰이 적어 두는 사용 이력. 된 일은 PC가 적고, 여기에는 PC가 모르는 일(켜지지 않음)만 적는다.
 * PC가 꺼져 있어도 볼 수 있게 PC의 이력을 베껴 둔다. 30일이 지나면 지운다.
 */
class Diary(private val load: () -> String?, private val save: (String) -> Unit, private val now: () -> Long = System::currentTimeMillis) {
    /** mark는 PC의 이력이 바뀌었는지 보는 표시 */
    private data class Book(val mark: String = "", val copied: List<Event> = emptyList(), val own: List<Event> = emptyList()) {
        fun toJson(): JSONObject = JSONObject().put("mark", mark).put("copied", list(copied)).put("own", list(own))
        private fun list(all: List<Event>) = JSONArray(all.map { it.toJson() })
    }
    private val books = LinkedHashMap<String, Book>()

    init { load()?.let(::JSONObject)?.let { o -> for (pc in o.keys()) o.getJSONObject(pc).let { b -> books[pc] = Book(b.getString("mark"), read(b.getJSONArray("copied")), read(b.getJSONArray("own"))) } } }

    private fun set(pc: String, b: Book) {
        val old = now() - DAYS
        books[pc] = b.copy(copied = b.copied.filter { it.at > old }.takeLast(MOST), own = b.own.filter { it.at > old }.takeLast(MOST))
        save(JSONObject().also { o -> books.forEach { (k, v) -> o.put(k, v.toJson()) } }.toString())
    }

    @Synchronized fun mark(pc: String) = books[pc]?.mark.orEmpty()
    @Synchronized fun copy(pc: String, mark: String, all: List<Event>) = set(pc, (books[pc] ?: Book()).copy(mark = mark, copied = all))
    @Synchronized fun add(pc: String, e: Event) = set(pc, (books[pc] ?: Book()).let { it.copy(own = it.own + e) })
    @Synchronized fun of(pc: String): List<Event> = (books[pc] ?: Book()).let { it.copied + it.own }.filter { it.at > now() - DAYS }.sortedByDescending { it.at }
    @Synchronized fun clear(pc: String) = set(pc, Book())
    /** 연결을 끊은 PC의 이력은 남기지 않는다. */
    @Synchronized fun tidy(pcs: Set<String>) { if (books.keys.retainAll(pcs)) books.keys.firstOrNull()?.let { set(it, books[it]!!) } ?: save("{}") }

    companion object {
        const val DAYS = 30 * 86_400_000L
        const val MOST = 300
        fun read(all: JSONArray): List<Event> = all.objects().take(MOST * 2).map(Event::of)
        fun write(all: List<Event>) = JSONArray(all.map { it.toJson() })
    }
}

/** 집에 두는 폰이 켜기 신호를 보내고, 정말 켜졌는지 지켜보고, PC의 이력을 받아 온다. */
class Watch(private val link: (String) -> Link?, private val remote: (String) -> Remote, val diary: Diary, private val rest: (Long) -> Unit = Thread::sleep) {
    private val busy = HashSet<String>()

    /** 켜기 신호를 보내고 바로 돌아온다. 결과는 뒤에서 지켜보고 적는다. */
    fun wake(pc: String, by: By) {
        try { remote(pc).wake() } catch (e: java.io.IOException) { diary.add(pc, Event(System.currentTimeMillis(), "on", by, "wifi")); throw e }
        Thread({ if (synchronized(busy) { busy.add(pc) }) try { follow(pc, by) } finally { synchronized(busy) { busy -= pc } } }, "watch").start()
    }

    /** 켜질 때까지 기다린다. 켜졌으면 빈 글자, 아니면 그 이유. 20초마다 신호를 다시 보낸다. */
    fun follow(pc: String, by: By): String {
        val began = System.currentTimeMillis()
        var turn = 0
        while (System.currentTimeMillis() - began < 150_000) {
            val on = try { remote(pc).direct() != null } catch (e: Refused) { return failed(pc, by, "refused") }
            if (on) { try { remote(pc).sendDirect("/woke", by.body()) } catch (e: Refused) { }; return "" } // v1.0.2까지의 PC는 모르는 일이라 거절한다.
            rest(4000)
            if (++turn % 4 == 0) try { remote(pc).wake() } catch (e: java.io.IOException) { }
        }
        return failed(pc, by, link(pc)?.cable.orEmpty().ifEmpty { "asleep" })
    }

    private fun failed(pc: String, by: By, why: String) = why.also { diary.add(pc, Event(System.currentTimeMillis(), "on", by, why)) }

    /** PC의 이력이 바뀌었으면 받아 둔다. mark는 PC의 상태에 적힌 표시. 이력을 모르는 PC면 빈 글자 */
    fun pull(pc: String, mark: String) {
        if (mark.isEmpty() || mark == diary.mark(pc)) return
        try { remote(pc).askDirect("/diary", "")?.let { diary.copy(pc, it.getString("mark"), Diary.read(it.getJSONArray("list"))) } } catch (e: Refused) { } catch (e: org.json.JSONException) { }
    }

    fun serve(pc: String, path: String): JSONObject {
        when (path) {
            "/diary" -> try { remote(pc).direct()?.let { pull(pc, it.optString("diary")) } } catch (e: Refused) { } // 닿지 않으면 베껴 둔 것을 보여 준다.
            "/diary/clear" -> { remote(pc).giveLater("diary", "/diary/clear", ""); diary.clear(pc) }
            else -> throw Refused("not_found")
        }
        return JSONObject().put("list", Diary.write(diary.of(pc))).put("version", link(pc)?.version.orEmpty())
    }
}
