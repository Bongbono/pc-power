package app.pcpower.core

import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * 집에 두는 폰까지의 길. 바깥 주소 하나에 Tailscale의 접속 서버가 여럿 있고, 그중 하나만 멈추기도 한다.
 * 한 서버가 [GAP] 안에 이어지지 않으면 다음 서버도 함께 걸어 보고, 가장 먼저 이어진 하나로만 요청을 보낸다.
 * 먼저 건 것도 끊지 않으므로 느린 인터넷에서 더 느려지지 않고, 요청이 두 번 가지 않는다.
 */
internal object Line {
    const val GAP = 2000L

    /** [until]까지 이어지지 않으면 IOException */
    fun open(uri: URI, until: Long, find: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }): Socket {
        val safe = uri.scheme == "https"; val port = if (uri.port > 0) uri.port else if (safe) 443 else 80
        val done = LinkedBlockingQueue<Any>(); val tried = ConcurrentLinkedQueue<Socket>()
        val own = java.util.Collections.synchronizedMap(java.util.IdentityHashMap<Socket, Socket>()) // 이어진 것과 그 안의 소켓
        val lock = Any(); var over = false
        fun left() = until - System.currentTimeMillis()
        fun run(work: () -> Unit) = Thread({ try { work() } catch (e: IOException) { done.add(e) } catch (e: RuntimeException) { done.add(IOException(e)) } }, "line").apply { isDaemon = true }.start()
        fun dial(to: InetAddress) = run {
            val raw = Socket(); tried += raw
            try {
                raw.connect(InetSocketAddress(to, port), left().coerceIn(1, 8000).toInt())
                raw.soTimeout = left().coerceAtLeast(1).toInt()
                val s = if (!safe) raw else (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(raw, uri.host, port, true).also {
                    it as SSLSocket
                    it.sslParameters = it.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" } // 그 주소의 인증서인지 확인한다.
                    it.startHandshake()
                }
                synchronized(lock) { if (!over) { own[s] = raw; done.add(s); return@run } }
                s.close() // 다른 서버가 먼저 이어졌다.
            } catch (e: Throwable) { try { raw.close() } catch (x: IOException) { }; throw e }
        }
        var won: Socket? = null
        try {
            run { done.add(turns(find(uri.host))) } // 주소를 찾는 것도 오래 걸릴 수 있다.
            var rest = emptyList<InetAddress>(); var going = 0; var last: IOException? = null
            while (true) {
                if (left() <= 0) throw last ?: SocketTimeoutException()
                when (val r = done.poll(if (rest.isEmpty()) left() else minOf(GAP, left()), TimeUnit.MILLISECONDS)) {
                    is Socket -> { won = r; return r }
                    is List<*> -> rest = r.filterIsInstance<InetAddress>()
                    is IOException -> { last = r; if (going == 0) throw r; going-- }
                }
                if (rest.isNotEmpty()) { dial(rest.first()); rest = rest.drop(1); going++ } else if (going == 0) throw last ?: IOException()
            }
        } finally {
            synchronized(lock) { over = true; done.forEach { if (it is Socket && it !== won) try { it.close() } catch (e: IOException) { } } }
            val keep = won?.let { own[it] }
            tried.forEach { if (it !== keep) try { it.close() } catch (e: IOException) { } }
        }
    }

    /** IPv4와 IPv6을 번갈아 건다. 한쪽 길이 통째로 막힌 곳이 있다. */
    internal fun turns(all: List<InetAddress>): List<InetAddress> {
        val (a, b) = all.partition { (it is Inet6Address) == (all.firstOrNull() is Inet6Address) }
        return (0 until maxOf(a.size, b.size)).flatMap { listOfNotNull(a.getOrNull(it), b.getOrNull(it)) }
    }

    /** 요청을 보낸다. 돌아온 뒤에는 요청이 닿았을 수 있다. */
    fun write(s: Socket, uri: URI, path: String, body: ByteArray) = s.getOutputStream().run {
        write("POST $path HTTP/1.1\r\nHost: ${uri.host}\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray() + body); flush()
    }

    /** 답의 번호와 내용 */
    fun read(s: Socket, until: Long): Pair<Int, String> {
        val from = s.getInputStream()
        fun soon() { s.soTimeout = (until - System.currentTimeMillis()).also { if (it <= 0) throw SocketTimeoutException() }.toInt() }
        val head = java.io.ByteArrayOutputStream(); var ends = 0
        while (ends < 4) {
            soon(); val c = from.read(); if (c < 0 || head.size() > 16384) throw IOException()
            head.write(c); ends = if (c == (if (ends % 2 == 0) 13 else 10)) ends + 1 else if (c == 13) 1 else 0
        }
        val lines = head.toString("ISO-8859-1").split("\r\n")
        val code = lines[0].split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException()
        val size = lines.firstOrNull { it.startsWith("content-length:", true) }?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
        if (size !in 0..MOST) throw IOException()
        return code to String(all(from, size, ::soon))
    }
    private fun all(from: InputStream, size: Int, soon: () -> Unit): ByteArray {
        val b = ByteArray(size); var n = 0
        while (n < size) { soon(); val k = from.read(b, n, size - n); if (k < 0) throw IOException(); n += k }
        return b
    }
    private const val MOST = 4 shl 20
}
