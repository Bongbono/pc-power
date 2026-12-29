package app.pcpower.core

import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.net.*
import java.security.KeyStore
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.*

/** 접속 서버 하나가 멈췄을 때, 늦은 끄기, 끊긴 것 알아채기 */
class LineTest {
    companion object {
        private lateinit var before: SSLContext; private lateinit var tls: SSLContext
        @BeforeClass @JvmStatic fun cert() {
            val f = File.createTempFile("line", ".p12").apply { delete() }
            ProcessBuilder(System.getProperty("java.home") + "/bin/keytool", "-genkeypair", "-alias", "k", "-keyalg", "EC", "-dname", "CN=localhost", "-ext", "san=dns:localhost", "-validity", "2", "-keystore", f.path, "-storepass", "password", "-storetype", "PKCS12").start().waitFor()
            val ks = KeyStore.getInstance("PKCS12").apply { f.inputStream().use { load(it, "password".toCharArray()) } }; f.delete()
            val k = KeyManagerFactory.getInstance("SunX509").apply { init(ks, "password".toCharArray()) }; val t = TrustManagerFactory.getInstance("PKIX").apply { init(ks) }
            before = SSLContext.getDefault(); tls = SSLContext.getInstance("TLS").apply { init(k.keyManagers, t.trustManagers, null) }; SSLContext.setDefault(tls)
        }
        @AfterClass @JvmStatic fun back() = SSLContext.setDefault(before)
    }
    private val open = ArrayList<ServerSocket>()
    @After fun close() = open.forEach { it.close() }

    /** hang이면 연결은 되지만 인사에 답하지 않는다. 걸려 온 횟수를 돌려준다. */
    private fun gate(ip: String, port: Int, wait: Long = 0, hang: Boolean = false): AtomicInteger {
        val n = AtomicInteger(); val held = ArrayList<Socket>(); val ss = ServerSocket(port, 50, InetAddress.getByName(ip)).also(open::add)
        Thread { try { while (true) { val c = ss.accept(); n.incrementAndGet(); if (hang) held += c else Thread { try {
            Thread.sleep(wait); val s = tls.socketFactory.createSocket(c, null, c.port, true) as SSLSocket; s.useClientMode = false; s.startHandshake()
            Thread { s.inputStream.readBytes() }.start(); s.outputStream.write("HTTP/1.1 404 Error\r\nContent-Length: 2\r\n\r\n$ip".take(43).toByteArray())
        } catch (e: java.io.IOException) { } }.start() } } catch (e: SocketException) { } }.start()
        return n
    }
    private fun ips(vararg a: String) = { _: String -> a.map { InetAddress.getByAddress("localhost", InetAddress.getByName(it).address) } }
    private fun took(work: () -> Unit): Long { val t = System.currentTimeMillis(); work(); return System.currentTimeMillis() - t }
    private val soon get() = System.currentTimeMillis() + 6000

    @Test fun oneStoppedServerIsPassedOver() {
        gate("127.0.3.1", 47961, hang = true); gate("127.0.3.2", 47961)
        val ms = took { Line.open(URI("https://localhost:47961"), soon, ips("127.0.3.1", "127.0.3.2")).use { assertEquals("127.0.3.2", it.inetAddress.hostAddress) } }
        assertTrue("$ms", ms in 1900..3500)
        assertTrue("거절하면 기다리지 않는다", took { Line.open(URI("https://localhost:47961"), soon, ips("127.0.3.9", "127.0.3.2")).close() } < 1000)
    }
    @Test fun usualWayUsesOneServerOnly() {
        gate("127.0.3.1", 47962); val other = gate("127.0.3.2", 47962)
        repeat(5) { assertTrue(took { Line.open(URI("https://localhost:47962"), soon, ips("127.0.3.1", "127.0.3.2")).close() } < 1000) }
        assertEquals(0, other.get())
    }
    @Test fun slowServerIsNotGivenUp() {
        gate("127.0.3.1", 47963, wait = 3000); gate("127.0.3.2", 47963, wait = 3000)
        val ms = took { Line.open(URI("https://localhost:47963"), soon, ips("127.0.3.1", "127.0.3.2")).use { assertEquals("127.0.3.1", it.inetAddress.hostAddress) } }
        assertTrue("$ms", ms < 4000)
    }
    @Test fun allStoppedEndsInTime() {
        gate("127.0.3.1", 47964, hang = true); gate("127.0.3.2", 47964, hang = true)
        val ms = took { try { Line.open(URI("https://localhost:47964"), System.currentTimeMillis() + 3000, ips("127.0.3.1", "127.0.3.2")); fail() } catch (e: java.io.IOException) { } }
        assertTrue("$ms", ms in 2900..3600)
    }
    @Test fun otherNamesCertificateIsRefused() {
        gate("127.0.3.1", 47965)
        try { Line.open(URI("https://example.com:47965"), soon, ips("127.0.3.1")); fail() } catch (e: java.io.IOException) { }
    }
    @Test fun familiesTakeTurns() {
        val a = listOf("::1", "::2", "127.0.0.1", "127.0.0.2").map(InetAddress::getByName)
        assertEquals(listOf(a[0], a[2], a[1], a[3]), Line.turns(a)); assertEquals(emptyList<InetAddress>(), Line.turns(emptyList()))
    }

    /** 끄기 요청이 인터넷에서 늦어지면 실행하지 않는다. */
    @Test fun lateOffIsNotDone() {
        val room = Crypto.randomHex(32); val did = AtomicInteger()
        val relay = RelayServer({ mapOf("a" to room) }, 47966) { _, path, _ -> if (path.startsWith("/do")) did.incrementAndGet(); if (path == "/now") throw Refused("not_found"); JSONObject() }.also { it.start() }
        var wait = 0L; val ss = ServerSocket(47967, 50, InetAddress.getByName("127.0.0.1")).also(open::add)
        Thread { try { while (true) { val c = ss.accept(); Thread { try { val to = Socket("127.0.0.1", 47966); Thread { try { to.getInputStream().copyTo(c.getOutputStream()); c.close() } catch (e: java.io.IOException) { } }.start()
            val b = ByteArray(65536); while (true) { val n = c.getInputStream().read(b); if (n < 0) break; Thread.sleep(wait); to.getOutputStream().write(b, 0, n) } } catch (e: java.io.IOException) { } }.start() } } catch (e: SocketException) { } }.start()
        val phone = RelayClient(listOf("http://127.0.0.1:47967"), room)
        try {
            phone.ask("/do/sleep", "", System.currentTimeMillis() + 2000); assertEquals(1, did.get())
            wait = 1500
            val e = assertThrows(RelaySilent::class.java) { phone.ask("/do/sleep", "", System.currentTimeMillis() + 700) }
            assertTrue("보냈지만 답을 못 받음", e.sent)
            Thread.sleep(1800); assertEquals("늦게 닿은 끄기는 하지 않는다", 1, did.get())
            assertEquals("late", assertThrows(Refused::class.java) { phone.ask("/status", "", System.currentTimeMillis() + 500) }.reason)
            assertEquals("late", assertThrows(Refused::class.java) { phone.ask("/do/sleep", "", System.currentTimeMillis() - 1) }.reason)
            phone.ask("/do/sleep", "", System.currentTimeMillis() + 4000); assertEquals("느려도 시간 안이면 한다", 2, did.get())
        } finally { relay.stop() }
    }

    @Test fun reachesOnlyWhenOurServerAnswers() {
        val relay = RelayServer({ emptyMap() }, 47968) { _, _, _ -> JSONObject() }.also { it.start() }
        try { assertTrue(RelayClient.reaches("http://127.0.0.1:47968")) } finally { relay.stop() }
        assertFalse(RelayClient.reaches("http://127.0.0.1:47968"))
    }

    @Test fun pulseMendsStepByStep() {
        val p = Pulse(); fun s(open: Boolean, online: Boolean = true) = p.seen(open, online)
        assertFalse(s(true).lost); assertFalse("한 번은 우연일 수 있다", s(false).lost)
        s(false).run { assertTrue(lost); assertEquals(Pulse.Mend.NUDGE, mend) }; s(false)
        assertEquals(Pulse.Mend.RESTART, s(false).mend)
        assertEquals("장애 때 되풀이해서 껐다 켜지 않는다", 1, (1..12).count { s(false).mend == Pulse.Mend.RESTART })
        assertFalse(s(true).lost)
        repeat(20) { s(false, false).run { assertTrue(lost); assertEquals(Pulse.Mend.NONE, mend) } }
        assertNotEquals("인터넷이 돌아온 뒤 처음부터 고쳐 본다", Pulse.Mend.NONE, s(false).mend)
    }

    @Test fun troubleOnlyWhenOfficialSaysSo() {
        fun of(funnel: String, other: String = "operational") = """{"components":[{"name":"Funnel","status":"$funnel"},{"name":"Tailscale Support","status":"$other"}]}"""
        assertEquals(true, Pulse.trouble(of("degraded_performance"))); assertEquals(true, Pulse.trouble(of("major_outage")))
        assertEquals(false, Pulse.trouble(of("operational", "major_outage"))); assertEquals(false, Pulse.trouble(of("under_maintenance")))
        assertNull(Pulse.trouble("<html>")); assertNull(Pulse.trouble("{\"components\":[]}")); assertNull(Pulse.trouble("[]"))
    }
}
