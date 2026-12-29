package app.pcpower.core

import org.json.JSONException
import org.json.JSONObject

/** 집에 두는 폰이 밖에서 열리는지 가끔 확인한 결과를 보고, 다시 이으려면 무엇을 하고 언제 다시 볼지 정한다. */
class Pulse {
    /** NUDGE: 네트워크가 바뀌었다고 알려 연결을 새로 맺게 한다. RESTART: 내장 Tailscale을 껐다 켠다. */
    enum class Mend { NONE, NUDGE, RESTART }
    class Step(val lost: Boolean, val mend: Mend, /** 다음에 볼 때까지의 초 */ val next: Long)
    private var missed = 0

    /** open은 밖에서 열렸는지, online은 이 폰이 인터넷에 이어져 있는지 */
    fun seen(open: Boolean, online: Boolean): Step {
        if (open) { missed = 0; return Step(false, Mend.NONE, 600) }
        // 공유기가 꺼져 있으면 고칠 것이 없다. 돌아오면 바로 다시 본다.
        if (!online) { missed = maxOf(missed, 2).coerceAtMost(3); return Step(true, Mend.NONE, 60) }
        missed++
        return when {
            missed == 1 -> Step(false, Mend.NONE, 20) // 한 번은 우연일 수 있다.
            missed == 2 -> Step(true, Mend.NUDGE, 40)
            missed == 3 -> Step(true, Mend.NUDGE, 90)
            // Tailscale의 장애일 때 계속 껐다 켜지 않게, 한 번 한 뒤에는 한 시간쯤에 한 번만 한다.
            missed == 4 || (missed - 4) % 12 == 0 -> Step(true, Mend.RESTART, 120)
            else -> Step(true, Mend.NONE, 300)
        }
    }

    companion object {
        /** Tailscale의 공식 상태에서, 밖에서 연결하는 데 쓰는 부분에 문제가 있으면 참. 읽을 수 없으면 null */
        fun trouble(text: String): Boolean? = try {
            val used = JSONObject(text).getJSONArray("components").objects().filter { c -> USED.any { c.getString("name").startsWith(it, true) } }
            if (used.isEmpty()) null else used.any { it.getString("status").endsWith("_outage") || it.getString("status") == "degraded_performance" }
        } catch (e: JSONException) { null }
        private val USED = listOf("Funnel", "DERP", "Coordination")
    }
}
