package app.pcpower.core

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class ReleaseTest {
    private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val app = ByteArray(300_000) { (it % 251).toByte() }
    private val sha = Crypto.hex(java.security.MessageDigest.getInstance("SHA-256").digest(app))

    private fun list(body: String): ByteArray {
        val s = Signature.getInstance("SHA256withRSA").run { initSign(keys.private); update(body.toByteArray()); sign() }
        return (body + "signature " + Base64.getEncoder().encodeToString(s) + "\n").toByteArray()
    }
    private val good = "pcpower-update 1\nversion 0.2.0\nwindows PcPower.exe 5 aa\nandroid PcPower.apk ${app.size} $sha\n"
    private fun forged(work: () -> Unit) = try { work(); false } catch (e: Forged) { true }

    @Test fun onlyOurListIsRead() {
        assertEquals(Release("0.2.0", "PcPower.apk", app.size.toLong(), sha), Release.read(list(good), keys.public))
        assertTrue("고친 목록", forged { Release.read(String(list(good)).replace("0.2.0", "0.3.0").toByteArray(), keys.public) })
        assertTrue("서명 없음", forged { Release.read(good.toByteArray(), keys.public) })
        assertTrue("깨진 서명", forged { Release.read((good + "signature ###").toByteArray(), keys.public) })
        assertTrue("다른 키", forged { Release.read(list(good), KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().public) })
        assertTrue("다른 용도", forged { Release.read(list(good.replace("pcpower-update", "something")), keys.public) })
        assertNull("앱이 없던 예전 목록", Release.read(list(good.lines().filter { !it.startsWith("android") }.joinToString("\n")), keys.public))
    }

    @Test fun fileMustMatch() {
        val f = File.createTempFile("app", null); val r = Release.read(list(good), keys.public)!!
        f.writeBytes(app); assertTrue(r.matches(f))
        f.writeBytes(app.copyOf().also { it[9] = 1 }); assertFalse(r.matches(f))
        f.writeBytes(app.copyOf(100)); assertFalse(r.matches(f))
    }

    @Test fun secondAddressIsUsedWhenFirstFails() {
        val hub = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        hub.createContext("/b/PcPower.apk") { it.sendResponseHeaders(200, app.size.toLong()); it.responseBody.use { o -> o.write(app) } }
        hub.start()
        try {
            val at = "http://127.0.0.1:${hub.address.port}"
            val out = ByteArrayOutputStream(); var seen = 0L
            Depot(listOf("$at/a/", "$at/b/")).get("PcPower.apk", 1_000_000, { out.reset(); out }) { seen = it }
            assertArrayEquals(app, out.toByteArray()); assertEquals(app.size.toLong(), seen)
            assertTrue("너무 큰 파일", forged { Depot(listOf("$at/b/")).get("PcPower.apk", 1000, { ByteArrayOutputStream() }) })
        } finally { hub.stop(0) }
    }
}
