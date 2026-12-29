package app.pcpower.core

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/** role은 이 폰이 방금 연 QR 페이지의 역할. 모르면 빈 글자. used는 이미 연결된 폰이 있으면 참 */
data class Found(val host: String, val port: Int, val id: String, val name: String, val role: String = "", val used: Boolean = false)

/** 같은 네트워크에 직접 보내는 신호들. bind는 소켓을 와이파이에 묶어, VPN이나 모바일 데이터로 새지 않게 한다. */
class Lan(private val broadcasts: () -> List<InetAddress>, private val bind: (DatagramSocket) -> Unit = {}) {

    fun wake(macs: List<String>) = socket { s ->
        // PC가 알려 준 값이 잘못돼도 앱이 멈추지 않게, 랜카드 주소가 아닌 것은 건너뛴다.
        val packets = macs.mapNotNull(::magicPacket)
        if (packets.isEmpty() && macs.isNotEmpty()) throw IOException("PC 정보에 문제가 있어요")
        repeat(3) { round ->
            if (round > 0) Thread.sleep(150)
            for (p in packets) for (to in broadcasts()) for (port in intArrayOf(9, 7)) {
                s.send(DatagramPacket(p, p.size, to, port))
            }
        }
    }

    /** at은 PC의 주소를 알 때 그 주소. 모두에게 보내는 신호를 막는 공유기에서도 찾을 수 있다. */
    fun discover(waitMs: Int, at: InetAddress? = null, enough: (Found) -> Boolean = { false }): List<Found> = socket { s ->
        val ask = "PCPOWER?".toByteArray()
        (broadcasts() + listOfNotNull(at)).forEach { s.send(DatagramPacket(ask, ask.size, it, PC_PORT)) }
        val found = LinkedHashMap<String, Found>()
        val end = System.currentTimeMillis() + waitMs
        while (true) {
            val left = end - System.currentTimeMillis()
            if (left <= 0) break
            s.soTimeout = left.toInt()
            val p = DatagramPacket(ByteArray(2048), 2048)
            try { s.receive(p) } catch (e: SocketTimeoutException) { break }
            try {
                val o = JSONObject(String(p.data, 0, p.length))
                val f = Found(p.address.hostAddress!!, o.getInt("port"), o.getString("id"), o.getString("name"), o.optString("role"), o.optBoolean("used"))
                found[f.id] = f
                if (enough(f)) break
            } catch (e: JSONException) { continue }
        }
        found.values.toList()
    }

    private fun <T> socket(block: (DatagramSocket) -> T): T = DatagramSocket().use { it.broadcast = true; bind(it); block(it) }

    companion object {
        private val MAC = Regex("[0-9a-fA-F]{12}")

        /** 랜카드 주소(구분하는 글자는 있어도 없어도 된다)가 아니면 null */
        fun magicPacket(mac: String): ByteArray? {
            val m = Crypto.unhex(mac.filterNot { it in ":-. " }.takeIf(MAC::matches) ?: return null)
            return ByteArray(6) { -1 } + (0 until 16).flatMap { m.toList() }.toByteArray()
        }
    }
}
