package app.pcpower

import app.pcpower.core.Depot
import app.pcpower.core.Link
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.cert.CertificateFactory
import kotlin.concurrent.thread

/** release.sh가 만든 폴더(환경 변수 RELEASE)를 배포 저장소로 삼아 폰 혼자 업데이트를 받는지 본다. tests/phone-update.sh로 실행한다. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ko")
class UpdaterTest {
    private val from = System.getenv("RELEASE")?.let(::File)
    private val app = RuntimeEnvironment.getApplication()
    private val store = Store(app)
    private val sent = mutableListOf<String>()
    private var change: (String, ByteArray) -> ByteArray = { _, b -> b }
    private val hub = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))

    @Before fun open() {
        assumeTrue(from != null)
        thread(isDaemon = true) {
            while (!hub.isClosed) try {
                hub.accept().use { c ->
                    val r = c.getInputStream().bufferedReader(); val name = r.readLine().split(' ')[1].trimStart('/')
                    while (r.readLine().isNotEmpty()) { }
                    sent += name
                    val b = change(name, File(from, name).readBytes())
                    c.getOutputStream().run { write("HTTP/1.1 200 OK\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(b); flush() }
                }
            } catch (e: java.io.IOException) { }
        }
        Words.use(app, "ko"); store.autoUpdate = true; store.checkedAt = 0; store.newestSeen = ""
        Updater.depot = { Depot(listOf("http://127.0.0.1:${hub.localPort}/")) }
        Updater.signedBy = { File("../../windows/update.cer").inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it).publicKey } }
        Updater::class.java.getDeclaredField("next").run { isAccessible = true; setLong(null, 0) }
        Updater::class.java.getDeclaredField("note").run { isAccessible = true; set(null, "") }
        Updater.javaClass.getDeclaredMethod("file", android.content.Context::class.java).run { isAccessible = true; (invoke(Updater, app) as File).delete() }
    }

    @After fun close() = hub.close()

    private fun wifi(on: Boolean) = org.robolectric.Shadows.shadowOf(app.getSystemService(android.net.ConnectivityManager::class.java)).setActiveNetworkInfo(
        org.robolectric.shadows.ShadowNetworkInfo.newInstance(android.net.NetworkInfo.DetailedState.CONNECTED,
            if (on) android.net.ConnectivityManager.TYPE_WIFI else android.net.ConnectivityManager.TYPE_MOBILE, 0, true, android.net.NetworkInfo.State.CONNECTED))

    @Test fun buttonGetsItOnAnyNetwork() {
        wifi(false)
        assertNull("데이터에서는 스스로 받지 않는다", Updater.fetch(app, store)); assertTrue(sent.isEmpty())
        assertEquals("9.9.9", Updater.fetch(app, store, true)); assertEquals(listOf("update.txt", "PcPower.apk"), sent)
        assertEquals("새 버전이 준비됐어요.", Updater.status(store, true)); assertNotNull(Updater.ready(app))
        Updater.fetch(app, store, true); assertEquals("다시 받지 않는다", listOf("update.txt", "PcPower.apk", "update.txt"), sent)
    }

    @Test fun getsItAloneOnWifiAndNotTooOften() {
        wifi(true)
        assertEquals("9.9.9", Updater.fetch(app, store)); repeat(5) { Updater.fetch(app, store) }
        assertEquals(listOf("update.txt", "PcPower.apk"), sent)
    }

    /** 정한 날이 지났을 때만 다시 확인한다. 시계를 되돌렸으면 바로 확인한다. */
    @Test fun looksAgainWhenDue() {
        wifi(true); val day = 86_400_000L
        for ((days, ago, looks) in listOf(Triple(7, 6 * day, false), Triple(7, 8 * day, true), Triple(1, 2 * day, true), Triple(30, 29 * day, false), Triple(30, 31 * day, true), Triple(30, -day, true))) {
            sent.clear(); store.updateDays = days; store.checkedAt = System.currentTimeMillis() - ago
            Updater.fetch(app, store); assertEquals("$days $ago", looks, sent.isNotEmpty())
        }
        store.updateDays = 7
    }

    /** 서명이 맞아도, 전에 본 것보다 옛 목록이면 받지 않는다. */
    @Test fun olderListIsRefused() { wifi(true); store.newestSeen = "10.0.0"; assertNull(Updater.fetch(app, store, true)); assertEquals(listOf("update.txt"), sent); assertEquals("10.0.0", store.newestSeen) }

    @Test fun switchOffStopsIt() { wifi(true); store.autoUpdate = false; assertNull(Updater.fetch(app, store)); assertTrue(sent.isEmpty()) }

    @Test fun changedFilesAreRefused() {
        change = { n, b -> if (n == "PcPower.apk") b.also { it[b.size / 2] = (it[b.size / 2] + 1).toByte() } else b }
        assertNull(Updater.fetch(app, store, true)); assertNull(Updater.ready(app)); assertTrue(Updater.status(store, false).startsWith("업데이트 파일에 문제가"))
        change = { n, b -> if (n == "update.txt") String(b).replace("9.9.9", "9.9.8").toByteArray() else b }
        assertNull(Updater.fetch(app, store, true)); assertNull(Updater.ready(app))
    }

    @Test fun offlineIsTold() {
        hub.close(); assertNull(Updater.fetch(app, store, true))
        assertTrue(Updater.status(store, false).startsWith("업데이트를 확인하지 못했어요"))
    }
}
