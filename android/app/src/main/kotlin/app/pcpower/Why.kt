package app.pcpower

import android.content.Context
import app.pcpower.core.Refused
import app.pcpower.core.RelaySilent
import java.io.IOException

/**
 * "왜 안 될까요?"를 눌렀을 때의 점검. 가까운 곳부터 하나씩 보고, 처음 걸린 곳에서 할 일을 알려 준다.
 * 결과는 어디에도 남기지 않고, 주소나 열쇠는 보여 주지 않는다. PC를 켜거나 끄지도 않는다.
 */
class Why(private val context: Context, private val store: Store, private val pc: String, private val trouble: () -> Boolean? = Net::tailscaleTrouble) {
    companion object { fun outage() = L("밖에서 연결해 주는 Tailscale에 문제가 생겼어요. 기다리면 돌아와요. 앱을 지우지 마세요.") }

    /** 할 일 옆에 둘 버튼 */
    enum class Help { NONE, CABLE, ASK_AI, AGAIN }
    class Result(val todo: String, val help: Help = Help.NONE)

    /** say는 하나를 볼 때마다 부른다. 뒤에서 부른다. */
    fun check(say: (what: String, good: Boolean) -> Unit): Result {
        val link = store.link(pc) ?: return Result(L("PC와 다시 연결해야 해요"))
        val home = store.role == Role.HOME
        val near = Net.here(context) != null
        val internet = near || Net.online(context)
        say(L("이 폰의 인터넷"), internet)
        if (!internet) return Result(L("와이파이나 모바일 데이터를 켜 주세요."))

        val s = try { Net.remote(context, store, pc).run { status(!home) ?: silent?.let { throw it } } } catch (e: Refused) {
            say(if (e.far) L("집에 두는 폰") else L("PC와의 연결"), false)
            return if (e.far) Result(L("집 와이파이에서, PC가 켜져 있을 때 이 앱을 한 번 열어 주세요.")) else Result(L("PC와 다시 연결해야 해요"), Help.AGAIN)
        } catch (e: RelaySilent) {
            say(L("집에 두는 폰"), false)
            val low = link.battery in 0..20 && !link.charging
            if (low) return Result(L("집에 두는 폰의 배터리가 다 됐을 수 있어요. 충전기에 꽂아 주세요."))
            // 공식 상태에 문제가 있다고 나올 때만 Tailscale 탓이라고 한다.
            val trouble = trouble()
            if (trouble != null) say("Tailscale", !trouble)
            return Result(if (trouble == true) outage() else L("집에 두는 폰이 켜져 있고 와이파이에 연결돼 있는지 확인해 주세요.") + if (trouble == false) "\n\n" + L("방금 생긴 Tailscale 장애일 수도 있어요. 그대로 안 되면 조금 뒤에 다시 해 보세요.") else "")
        } catch (e: IOException) { null }
        if (link.relays.isNotEmpty()) say(L("집에 두는 폰"), true)
        else if (home && !near) { say(L("집에 두는 폰"), false); return Result(L("이 폰을 집 와이파이에 연결해 주세요.")) }
        else if (!home && (!near || !Net.near(context, link.host))) { say(L("집 와이파이"), false); return Result(L("집 와이파이에 연결해 주세요. 밖에서도 켜려면 집에 둘 폰이 필요해요.")) }

        if (s?.on == true) {
            say(L("PC와의 연결"), true)
            return Result(if (s.awake) L("다른 프로그램이 절전을 막고 있어요. PC 화면에서 '해결하기'를 눌러 주세요.") else L("PC는 켜져 있고 연결도 괜찮아요. 꺼지지 않으면 PC에 저장하지 않은 작업이 있는지 확인해 주세요."))
        }
        val now = store.link(pc) ?: link
        say(L("PC의 랜선"), now.cable.isEmpty())
        if (now.cable == "none") return Result(L("PC를 공유기와 랜선으로 연결해 주세요."))
        if (now.cable == "apart") return Result(L("PC 랜선을 공유기로 옮겨 꽂아 주세요."), Help.CABLE)
        say(L("PC의 켜기 설정"), !now.stuck)
        if (now.stuck) return Result(L("PC의 시작 설정(BIOS)을 바꿔야 할 수 있어요. AI에게 물어보면 차근차근 알려 줘요."), Help.ASK_AI)
        say(L("PC의 응답"), false)
        return Result(L("PC의 전원 코드와 멀티탭을 확인하고, 전원 단추로 한 번 켜 주세요. 그래도 폰으로 안 켜지면 AI에게 물어보세요."), Help.ASK_AI)
    }
}
