package app.pcpower.core

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.util.Base64

/** 받은 목록이나 파일이 우리가 올린 것이 아니다. */
class Forged(message: String) : IOException(message)

/** 배포 저장소에 올린 최신 앱. 우리 키로 서명한 목록(update.txt)에서 읽는다. */
data class Release(val version: String, val file: String, val size: Long, val sha256: String) {
    fun matches(f: File): Boolean {
        if (f.length() != size) return false
        val h = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { from -> val part = ByteArray(65536); while (true) { val n = from.read(part); if (n < 0) break; h.update(part, 0, n) } }
        return Crypto.hex(h.digest()) == sha256
    }

    companion object {
        /** 서명은 마지막 줄에 있고 그 앞의 모든 글자를 지킨다. 목록에 앱이 없으면 null */
        fun read(list: ByteArray, key: PublicKey): Release? {
            val text = String(list, Charsets.US_ASCII)
            val end = text.lastIndexOf("signature ")
            if (end < 0) throw Forged("서명이 없음")
            val good = try {
                Signature.getInstance("SHA256withRSA").run { initVerify(key); update(list, 0, end); verify(Base64.getDecoder().decode(text.substring(end + 10).trim())) }
            } catch (e: GeneralSecurityException) { false } catch (e: IllegalArgumentException) { false }
            if (!good) throw Forged("서명이 맞지 않음")
            val lines = text.substring(0, end).lines().filter { it.isNotEmpty() }.map { it.split(' ') }.associate { it[0] to it.drop(1) }
            if ("pcpower-update" !in lines) throw Forged("다른 용도의 서명")
            val app = lines["android"] ?: return null
            return Release(lines.getValue("version")[0], app[0], app[1].toLong(), app[2])
        }
    }
}

/** 배포 저장소에서 파일을 받는다. 앞 주소가 안 되면 다음 주소로 받는다. */
class Depot(private val bases: List<String>) {
    fun get(name: String, max: Long, to: () -> OutputStream, progress: (Long) -> Unit = {}) {
        var failure = IOException("주소가 없음")
        for (base in bases) try { return to().use { one(base + name, max, it, progress) } } catch (e: IOException) { if (e is Forged) throw e; failure = e }
        throw failure
    }

    private fun one(url: String, max: Long, to: OutputStream, progress: (Long) -> Unit) {
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        c.setRequestProperty("User-Agent", "PcPower"); c.setRequestProperty("Accept", "application/vnd.github.raw+json")
        try {
            if (c.responseCode != 200) throw IOException("${c.responseCode}")
            c.inputStream.use { from ->
                val part = ByteArray(65536); var all = 0L
                while (true) {
                    val n = from.read(part); if (n < 0) break
                    all += n; if (all > max) throw Forged("파일이 너무 큼")
                    to.write(part, 0, n); progress(all)
                }
            }
        } finally { c.disconnect() }
    }

    companion object {
        /** raw 주소는 횟수 한도가 없고, api 주소는 저장소 이름이 바뀌어도 이어진다. repo는 "소유자/저장소" */
        fun github(repo: String) = Depot(listOf("https://raw.githubusercontent.com/$repo/main/", "https://api.github.com/repos/$repo/contents/"))
    }
}
