package app.pcpower

import android.content.Context
import app.pcpower.core.AiBook
import app.pcpower.core.AiState
import app.pcpower.core.Did
import app.pcpower.core.Link
import app.pcpower.core.RelayClient
import app.pcpower.core.Refused
import org.json.JSONObject
import java.io.IOException

/** 이 폰이 집에 두는 폰일 때, 연결된 AI를 화면과 서비스가 함께 쓴다. */
object Ais {
    @Volatile private var book: AiBook? = null
    /** 목록이나 허용할 요청이 바뀌었을 때 [RelayService]가 할 일 */
    @Volatile var changed: () -> Unit = {}

    @Synchronized fun book(context: Context): AiBook = book ?: Store(context).let { store -> AiBook({ store.ai }, { store.ai = it }, ::url, { changed() }) }.also { book = it }
    /** 시험할 때 저장된 값을 다시 읽게 한다. */
    @Synchronized internal fun forget() { book = null }

    /** AI에 넣을 주소. 밖에서 쓸 준비가 안 됐으면 null */
    fun url(): String? = RelayService.status.let { (state, address) -> if (state == RelayService.State.READY || state == RelayService.State.LOST || state == RelayService.State.CHECK) "$address/mcp" else null }

    /** AI를 연결할 수 있는 집들. 집에 두는 폰마다 하나이다. */
    fun homes(context: Context, store: Store): List<AiHome> =
        if (store.role == Role.HOME) listOf(AiHome(context, store, store.links))
        else store.links.filter { it.relays.isNotEmpty() }.groupBy { it.relays }.values.map { AiHome(context, store, it) }

    /** AI가 마지막으로 한 일을 한 줄로 */
    fun last(did: List<Did>, seen: Long): String {
        val d = did.maxByOrNull { it.at }
        return when {
            d != null && d.at >= seen -> if (d.on) L("{0}에 PC를 켰어요", ago(d.at)) else L("{0}에 PC를 껐어요", ago(d.at))
            seen > 0 -> L("{0}에 상태를 봤어요", ago(seen))
            else -> L("아직 쓰지 않았어요")
        }
    }

    fun ago(at: Long): String {
        val m = (System.currentTimeMillis() - at) / 60_000
        return if (m < 1) L("방금 전") else if (m < 60) L("{0}분 전", m) else if (m < 1440) L("{0}시간 전", m / 60) else L("{0}일 전", m / 1440)
    }

    /** 연결 방법을 모를 때 쓰는 AI에 보낼 글 */
    fun question(url: String) = L("내 PC를 켜고 끄는 앱 \"WakeRidge\"을 너와 연결하고 싶어. 나는 이런 설정이 처음이야.\n\n연결할 주소(원격 MCP 서버):\n{0}\n\n이렇게 도와줘.\n1. 먼저 네가 어떤 AI인지 말하고, 직접 만든 MCP 서버를 추가할 수 있는지 네 공식 도움말에서 최신 내용을 확인해 줘. 내 요금제나 기기 때문에 안 될 수 있으면 먼저 알려 줘.\n2. 할 수 있으면 어디를 눌러야 하는지 한 번에 한 단계씩만 알려 줘. 내가 \"했어\"라고 하면 다음 단계로 넘어가 줘. 화면이 설명과 다르면 화면 사진을 보내 달라고 해 줘.\n3. 이름을 적으라고 하면 \"WakeRidge\", 주소를 적으라고 하면 위 주소를 그대로 넣으면 돼. 클라이언트 ID나 비밀번호 같은 칸은 비워 두면 돼.\n4. 연결을 누르면 네 쪽 화면에 숫자가 나와. 내 폰에서 WakeRidge 앱을 열면 연결할지 물어봐. 네 쪽 화면의 숫자를 거기에 적고 \"허용\"을 누르라고 알려 줘.\n5. 연결되면 PC가 켜져 있는지 상태만 확인해 줘. 내가 말하기 전에는 PC를 켜거나 끄지 마.\n\n네가 이 연결을 지원하지 않으면 억지로 다른 방법을 만들지 말고, 지원하지 않는다고 알려 줘. 내 비밀번호나 인증 코드는 묻지 마.", url)

    /** 폰으로 켜지지 않을 때 쓰는 AI에 보낼 글. facts는 PC가 알려 준 메인보드와 점검 결과 */
    fun wakeQuestion(facts: String) = L("폰으로 내 PC를 켜고 싶은데(Wake-on-LAN) 안 켜져. 나는 초보자야.\n\n{0}\n\n이 모델의 공식 설명서를 먼저 확인하고, BIOS에서 바꿀 것을 한 번에 한 단계씩 알려 줘. 화면이 다르면 사진을 보내 달라고 해 줘. 이 문제와 상관없는 설정이나 BIOS 업데이트는 건드리지 않게 해 줘.",
        facts.ifEmpty { L("메인보드: 잘 모르겠어. 확인하는 방법부터 알려 줘.") })
}

/**
 * 한 집의 AI 연결. 집에 두는 폰이면 이 폰 안에서, 들고 다니는 폰이면 집에 두는 폰에 물어서 다룬다.
 * 네트워크를 쓰므로 뒤에서 부른다.
 */
class AiHome(private val context: Context, private val store: Store, val links: List<Link>) {
    private val here = store.role == Role.HOME
    val place: String get() = links.maxByOrNull { it.place.at }?.place?.name.orEmpty()

    private fun ask(l: Link, path: String, id: String = "", name: String = ""): JSONObject = try {
        RelayClient(l.relays, l.room).ask("/ai$path", JSONObject().put("id", id).put("name", name).put("by", store.phoneId).toString())
    } catch (e: Refused) { throw if (e.reason == "not_found" && path.isEmpty()) IOException(K("집에 두는 폰의 앱을 먼저 업데이트해 주세요.")) else e }

    fun state(): AiState {
        if (here) return Ais.book(context).state(null)
        val each = links.map { it to AiState.of(ask(it, "")) }
        val all = each.flatMap { it.second.list }.groupBy { it.id }
        // 이 폰에서 허용한 AI가, 그 뒤에 연결한 PC도 다룰 수 있게 한다.
        for ((l, s) in each) for (id in store.myAis) if (id in all && s.list.none { it.id == id }) ask(l, "/add", id)
        return each[0].second.copy(list = all.values.map { same -> same[0].copy(did = same.flatMap { it.did }.distinct().sortedByDescending { it.at }) })
    }

    fun open() { if (here) Ais.book(context).open() else ask(links[0], "/open") }
    /** 그 사이에 요청이 끝났으면 거짓 */
    fun allow(ask: String): Boolean {
        if (here) return Ais.book(context).allow(ask, null) != null
        val id = try { ask(links[0], "/allow", ask).getString("allowed") } catch (e: Refused) { return false }
        store.myAis += id
        for (l in links.drop(1)) ask(l, "/add", id)
        return true
    }
    /** 폰을 바꾸면서 예전 폰이 허용한 AI들을 이어받는다. */
    fun inherit() { if (!here) store.myAis += state().list.map { it.id } }
    fun deny(ask: String) { if (here) Ais.book(context).deny(ask) else ask(links[0], "/deny", ask) }
    fun rename(id: String, name: String) { if (here) Ais.book(context).rename(id, name) else any("/name", id, name) }
    fun cut(id: String) { if (here) Ais.book(context).cut(id) else any("/cut", id); store.myAis -= id }

    /** 그 AI가 다루는 PC 가운데 하나를 통해 한다. */
    private fun any(path: String, id: String, name: String = "") {
        for ((i, l) in links.withIndex()) try { ask(l, path, id, name); return } catch (e: Refused) { if (i == links.lastIndex) throw e }
    }
}
