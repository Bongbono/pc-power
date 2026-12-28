package app.pcpower.core

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.Base64
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

const val RELAY_PORT = 47111
private const val PATH = "/m"

/**
 * 메인폰과 중계폰이 주고받는 글. 연결된 폰끼리만 아는 [room] 키로 잠그므로,
 * 어떤 길(내장 Tailscale, 쓰던 Tailscale)로 오가든 내용을 볼 수도 흉내 낼 수도 없다.
 */
private class Envelope(room: String) {
    private val key = Crypto.hmac(room, "seal")
    fun close(side: String, o: JSONObject): String = Base64.getEncoder().encodeToString(Crypto.seal(key, side, o.toString()))
    fun open(side: String, text: String): JSONObject? {
        val raw = try { Base64.getDecoder().decode(text) } catch (e: IllegalArgumentException) { return null }
        return Crypto.open(key, side, raw)?.let(::JSONObject)
    }
}

/** 중계폰에 닿지 않는다. */
class RelaySilent(cause: Exception?) : IOException("집에 두는 폰이 응답하지 않아요", cause)

/** 메인폰 쪽: 중계폰에 요청하고 답을 받는다. */
class RelayClient(private val addresses: List<String>, room: String) {
    private val envelope = Envelope(room)

    fun ask(path: String, body: String = ""): JSONObject {
        var offset = 0L
        repeat(2) { attempt ->
            val id = Crypto.randomHex(12)
            val request = envelope.close("to-relay", JSONObject().put("id", id).put("t", System.currentTimeMillis() + offset).put("do", path).put("body", body))
            val a = envelope.open("to-phone", post(request)) ?: throw Refused("not_paired", far = true)
            if (a.optString("re") != id) throw IOException("집에 두는 폰과 연결에 문제가 있어요")
            val error = a.optString("error")
            if (error.isEmpty()) return a
            if (error != "clock" || attempt == 1) throw Refused(error, far = true)
            offset = a.getLong("now") - System.currentTimeMillis()
        }
        kotlin.error("도달하지 않음")
    }

    /** 닿는 주소가 나올 때까지 차례로 시도한다. 요청을 받은 주소가 있으면 거기서 끝난다. */
    private fun post(body: String): String {
        var last: Exception? = null
        for (a in addresses) {
            val c = URI(a + PATH).toURL().openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 8000; c.readTimeout = 25_000
                c.requestMethod = "POST"; c.doOutput = true
                c.outputStream.use { it.write(body.toByteArray()) }
                if (c.responseCode == 403) throw Refused("not_paired", far = true)
                if (c.responseCode == 200) return c.inputStream.use { String(it.readBytes()) }
                last = IOException("집에 두는 폰 오류: ${c.responseCode}")
            } catch (e: IOException) { last = e } finally { c.disconnect() }
        }
        throw RelaySilent(last)
    }
}

class Reply(val code: Int, val body: String, val type: String = "application/json", val headers: Map<String, String> = emptyMap()) {
    fun send(out: java.io.OutputStream) {
        val bytes = body.toByteArray()
        val head = StringBuilder("HTTP/1.1 $code ${if (code < 300) "OK" else "Error"}\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n")
        headers.forEach { (k, v) -> head.append("$k: $v\r\n") }
        out.write(head.append("\r\n").toString().toByteArray() + bytes)
        out.flush()
    }
}

/** 요청 하나를 정한 시간 안에 다 읽게 한다. 일부러 아주 천천히 보내서 자리를 차지하지 못한다. */
private class Hurry(private val s: Socket, ms: Int) : java.io.InputStream() {
    private val from = s.getInputStream()
    private val end = System.nanoTime() + ms * 1_000_000L
    private fun <T> soon(read: () -> T): T {
        val left = (end - System.nanoTime()) / 1_000_000
        if (left <= 0) throw java.net.SocketTimeoutException("너무 오래 걸림")
        s.soTimeout = left.toInt() + 1
        return read()
    }
    override fun read() = soon { from.read() }
    override fun read(b: ByteArray, off: Int, len: Int) = soon { from.read(b, off, len) }
}

/** 중계폰 쪽: 잠긴 요청만 받아 [handle]로 처리한다. rooms는 PC마다 다른 키로, 어느 키로 열리는지가 어느 PC에 온 요청인지를 말해 준다. */
class RelayServer(
    private val rooms: () -> Map<String, String>,
    private val port: Int = RELAY_PORT,
    /** AI 연결. 인터넷(내장 Tailscale)을 거쳐 온 요청만 넘긴다. 맡을 주소가 아니면 null */
    private val web: (Message) -> Reply? = { null },
    /** 같은 네트워크의 PC가 새 소식이 있다고 알릴 때. 내용은 없고, 이 폰이 PC에 물어보게만 한다. */
    private val poked: () -> Unit = {},
    private val handle: (pc: String, path: String, body: String) -> JSONObject,
) {
    private val startedAt = System.currentTimeMillis()
    private val used = HashMap<String, Long>()
    private val pool = ThreadPoolExecutor(0, 16, 30, TimeUnit.SECONDS, SynchronousQueue())
    /** 인터넷에서 온 연결이 자리를 다 차지해도 집 안의 요청은 받을 수 있게, 몇 자리는 남겨 둔다. */
    private val outside = Semaphore(12)
    private lateinit var tcp: ServerSocket

    fun start() { tcp = ServerSocket(port); Thread(::accept, "relay").start() }
    fun stop() { tcp.close(); pool.shutdown() }

    private fun accept() {
        while (!tcp.isClosed) {
            val s = try { tcp.accept() } catch (e: IOException) { if (tcp.isClosed) return; Thread.sleep(200); continue }
            val far = s.inetAddress.isLoopbackAddress
            if (far && !outside.tryAcquire()) { s.close(); continue }
            try { pool.execute { try { s.use(::serve) } catch (e: Exception) { } catch (e: StackOverflowError) { } finally { if (far) outside.release() } } }
            catch (e: RejectedExecutionException) { if (far) outside.release(); s.close() }
        }
    }

    private fun serve(s: Socket) {
        if (!isPrivate(s.inetAddress)) return
        val m = Message.read(Hurry(s, 10_000), 65536) ?: return
        val inside = s.inetAddress.isLoopbackAddress
        if (inside) web(m)?.let { return it.send(s.getOutputStream()) }
        // 인터넷에서 온 연결은 이 폰 안에서 온 것으로 보인다. 알림은 같은 네트워크의 PC만 보낸다.
        if (!inside && m.first.getOrNull(0) == "POST" && m.first.getOrNull(1) == "/poke") { reply(s, 200, ""); return poked() }
        if (m.first.getOrNull(0) != "POST" || m.first.getOrNull(1) != PATH) return reply(s, 404, "")
        for ((pc, room) in rooms()) {
            val envelope = Envelope(room)
            val q = envelope.open("to-relay", m.body) ?: continue
            return reply(s, 200, envelope.close("to-phone", answer(pc, q).put("re", q.optString("id")).put("now", System.currentTimeMillis())))
        }
        reply(s, 403, "")
    }

    private fun answer(pc: String, q: JSONObject): JSONObject {
        val id = q.optString("id"); val t = q.optLong("t"); val now = System.currentTimeMillis()
        fun error(name: String) = JSONObject().put("error", name)
        if (id.length < 16) return error("bad_request")
        if (Math.abs(now - t) > 120_000 || t < startedAt) return error("clock")
        synchronized(used) {
            used.values.removeAll { now - it > 240_000 }
            if (used.put(id, now) != null) return error("replayed")
        }
        return try { handle(pc, q.optString("do"), q.optString("body")) } catch (e: Refused) { error(e.reason) } catch (e: IOException) { error("pc_unreachable") } catch (e: org.json.JSONException) { error("bad_request") }
    }

    private fun reply(s: Socket, code: Int, body: String) = Reply(code, body, "text/plain").send(s.getOutputStream())

    companion object {
        /** 이 폰 안(내장 Tailscale)과 집 안, 쓰던 Tailscale(100.64.0.0/10)에서 온 연결만 받는다. */
        fun isPrivate(a: InetAddress): Boolean {
            if (a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress) return true
            val b = a.address
            return b.size == 4 && b[0].toInt() == 100 && (b[1].toInt() and 0xC0) == 64
        }
    }
}
