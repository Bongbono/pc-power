package app.pcpower.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.SocketFactory

const val PC_PORT = 47110

/** 애칭과 바꾼 시각. 기기마다 다르면 나중에 바꾼 쪽이 이긴다. */
data class Named(val name: String, val at: Long = 0) {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("at", at)
    /** 이 이름보다 반드시 나중이 되는 새 이름 */
    fun changed(to: String) = Named(to, maxOf(System.currentTimeMillis(), at + 1))
    companion object { fun of(o: JSONObject) = Named(o.getString("name"), o.getLong("at")) }
}

/** 연결을 마친 PC. room은 메인폰과 중계폰이 함께 쓰는 비밀 키다. */
data class Link(
    val host: String,
    val port: Int,
    val device: String,
    val key: String,
    val id: String,
    val name: String,
    val macs: List<String>,
    val room: String,
    val relayName: String = "",
    val relays: List<String> = emptyList(),
    /** PC가 마지막으로 알려 준, 밖에서 쓸 수 없는 이유. 문제가 없으면 빈 글자. */
    val relayProblem: String = "",
    val nameAt: Long = 0,
    val placeId: String = "",
    val place: Named = Named("우리 집"),
    val relayId: String = "",
    val relayAt: Long = 0,
    /** 끄기 방식과, PC에 아직 전하지 못한 끄기 방식 */
    val mode: Mode = Mode.SLEEP,
    val pendingMode: Mode? = null,
    /** PC에 집에 두는 폰으로 등록되어 있으면 참 */
    val home: Boolean = false,
    /** PC 프로그램의 버전. 알 수 없으면 빈 글자 */
    val version: String = "",
    /** PC가 알려 준 메인보드와 점검 결과. 켜지지 않을 때 AI에게 물어볼 글에 넣는다. PC가 꺼져 있을 때 필요하므로 미리 적어 둔다. */
    val facts: String = "",
    /** PC에서 켜기에 걸리는 문제를 찾았으면 참 */
    val stuck: Boolean = false,
    /** 켜기에 걸리는 것. none은 랜선이 없음, apart는 PC와 집에 두는 폰의 네트워크가 다름, 빈 글자는 괜찮거나 모름 */
    val cable: String = "",
    /** 집에 두는 폰의 배터리(%)와 충전 중인지. 모르면 -1 */
    val battery: Int = -1,
    val charging: Boolean = true,
    /** 다른 PC가 켜고 끄지 못하게 해 두었으면 참 */
    val alone: Boolean = false,
    /** 집에 두는 폰이 쓰는 것: 이 PC를 켜고 끌 수 있는 다른 PC와 장소, 이 PC에 연결된 들고 다니는 폰, PC가 켜지면 전할 일 */
    val guests: List<Guest> = emptyList(),
    val carries: List<String> = emptyList(),
    val parcels: Map<String, String> = emptyMap(),
    /** PC가 답에 서명하는 것을 본 적이 있으면 참. 다시 거짓이 되지 않는다. */
    val signs: Boolean = false,
) {
    /** 서명 없는 답은 믿지 않아야 하면 참. v1.0.0부터의 PC는 답에 서명한다. */
    val strict get() = signs || (version.substringBefore('.').toIntOrNull() ?: 0) >= 1

    /** 바로 주고받는 글을 잠글 줄 아는 PC면 참. v1.0.1부터. 서명을 확인한 답에서 안 버전일 때만 믿는다. */
    val seals get() = strict && version.split('.').map { it.toIntOrNull() ?: 0 }.let { v -> v.size == 3 && (v[0] > 1 || v[0] == 1 && (v[1] > 0 || v[2] > 0)) }

    fun toJson(): String = JSONObject()
        .put("host", host).put("port", port).put("device", device).put("key", key)
        .put("id", id).put("name", name).put("macs", JSONArray(macs)).put("room", room)
        .put("relayName", relayName).put("relays", JSONArray(relays)).put("relayProblem", relayProblem)
        .put("nameAt", nameAt).put("placeId", placeId).put("place", place.toJson()).put("relayId", relayId).put("relayAt", relayAt)
        .put("mode", mode.id).put("pendingMode", pendingMode?.id).put("home", home).put("version", version).put("facts", facts).put("stuck", stuck)
        .put("cable", cable).put("battery", battery).put("charging", charging).put("alone", alone)
        .put("guests", JSONArray(guests.map { it.toJson() })).put("carries", JSONArray(carries)).put("parcels", JSONObject().also { o -> parcels.forEach { (k, v) -> o.put(k, v) } }).put("signs", signs).toString()

    companion object {
        /** 열쇠가 온전하지 않은 연결은 읽지 않는다. */
        fun fromJson(text: String?): Link? = text?.let(::JSONObject)?.takeIf { Crypto.isSecret(it.getString("key")) && Crypto.isSecret(it.getString("room")) }?.let { o ->
            Link(o.getString("host"), o.getInt("port"), o.getString("device"), o.getString("key"),
                o.getString("id"), o.getString("name"), o.getJSONArray("macs").strings(), o.getString("room"),
                o.getString("relayName"), o.getJSONArray("relays").strings(), o.getString("relayProblem"),
                // 아래는 첫 시험판에 없던 값이다.
                o.optLong("nameAt"), o.optString("placeId"), o.optJSONObject("place")?.let(Named::of) ?: Named("우리 집"),
                o.optString("relayId"), o.optLong("relayAt"), Mode.of(o.optString("mode")) ?: Mode.SLEEP, Mode.of(o.optString("pendingMode")), o.optBoolean("home"), o.optString("version"), o.optString("facts"), o.optBoolean("stuck"),
                // 아래는 v1.0.0부터 있는 값이다.
                o.optString("cable"), o.optInt("battery", -1), o.optBoolean("charging", true), o.optBoolean("alone"),
                o.optJSONArray("guests")?.objects()?.map(Guest::of)?.filter { Crypto.isSecret(it.key) }.orEmpty(), o.optJSONArray("carries")?.strings().orEmpty(),
                o.optJSONObject("parcels")?.let { p -> p.keys().asSequence().associateWith { k -> p.getString(k) } }.orEmpty(), o.optBoolean("signs"))
        }
    }
}

fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }

/** 이 PC를 켜고 끌 수 있는 다른 PC나, 다른 장소의 집에 두는 폰(kind가 home) */
data class Guest(val id: String, val kind: String, val name: String, val key: String) {
    val keyId get() = Crypto.roomId(key)
    fun toJson(): JSONObject = JSONObject().put("id", id).put("kind", kind).put("name", name).put("key", key)
    companion object { fun of(o: JSONObject) = Guest(o.getString("id"), o.getString("kind"), o.getString("name"), o.getString("key")) }
}

/** 상대가 요청을 거절했을 때. reason은 상대가 보낸 오류 이름이다. sure가 거짓이면 서명이 없어, 다른 기기가 꾸민 답일 수 있다. far가 참이면 PC가 아니라 집에 두는 폰을 거쳐 온 답이다. */
class Refused(val reason: String, val sure: Boolean = true, val far: Boolean = false) : Exception(reason)

object Crypto {
    private val random = SecureRandom()
    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    fun randomHex(bytes: Int) = hex(ByteArray(bytes).also(random::nextBytes))
    fun hmac(key: String, text: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(unhex(key), "HmacSHA256"))
        return mac.doFinal(text.toByteArray())
    }
    fun sign(key: String, method: String, path: String, time: String, nonce: String, body: String) =
        hex(hmac(key, "$method\n$path\n$time\n$nonce\n$body"))
    fun hash(b: ByteArray) = hex(java.security.MessageDigest.getInstance("SHA-256").digest(b))
    fun hash(text: String) = hash(text.toByteArray())
    private val SECRET = Regex("[0-9a-fA-F]{64}")
    fun isSecret(s: String) = SECRET.matches(s)
    /** PC가 자기 답에 붙이는 서명. 요청의 nonce가 들어 있어 다른 요청의 답으로 쓸 수 없다. */
    fun signAnswer(key: String, nonce: String, status: Int, bodyHash: String) = hex(hmac(key, "answer\n$nonce\n$status\n$bodyHash"))
    fun same(a: String, b: String) = java.security.MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
    fun roomId(room: String) = hex(hmac(room, "id")).take(16)
    /** HMAC 값과 섞어 가린 32바이트 비밀을 푼다. 가리는 것도 같은 방법이다. 짧은 값을 받으면 맞히기 쉬운 열쇠가 되므로 거절한다. */
    fun unmask(masked: String, key: String, label: String): String {
        if (!isSecret(masked) || !isSecret(key)) throw java.io.IOException("연결에 문제가 있어요")
        val pad = hmac(key, label)
        return hex(unhex(masked).mapIndexed { i, b -> (b.toInt() xor pad[i].toInt()).toByte() }.toByteArray())
    }
    fun seal(key: ByteArray, label: String, text: String): ByteArray {
        val iv = ByteArray(12).also(random::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        c.updateAAD(label.toByteArray())
        return iv + c.doFinal(text.toByteArray())
    }
    /** 우리 키로 잠근 글이 아니면 null. */
    fun open(key: ByteArray, label: String, sealed: ByteArray): String? = try {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, sealed, 0, 12))
        c.updateAAD(label.toByteArray())
        String(c.doFinal(sealed, 12, sealed.size - 12))
    } catch (e: GeneralSecurityException) { null } catch (e: IllegalArgumentException) { null }
}

/** 요청과 응답에 같이 쓰는 최소한의 HTTP 읽기. */
class Message(val first: List<String>, private val headers: Map<String, String>, val body: String) {
    fun header(name: String) = headers[name.lowercase()]

    companion object {
        fun read(input: InputStream, maxBody: Int = 65536): Message? {
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) {
                val b = input.read()
                if (b < 0 || head.length > 16384) return null
                head.append(b.toChar())
            }
            val lines = head.split("\r\n")
            val headers = lines.drop(1).filter { ':' in it }
                .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
            if (headers["transfer-encoding"]?.lowercase() == "chunked") return chunks(input, maxBody)?.takeUnless(::deep)?.let { Message(lines[0].split(" "), headers, it) }
            val length = (headers["content-length"] ?: "0").toIntOrNull() ?: return null
            if (length !in 0..maxBody) return null
            return exactly(input, length)?.let(::String)?.takeUnless(::deep)?.let { Message(lines[0].split(" "), headers, it) }
        }

        /** 안드로이드의 JSON 읽기는 겹이 아주 많은 글에서 앱을 멈추게 한다. 우리 글은 열 겹을 넘지 않는다. */
        internal fun deep(text: String): Boolean {
            var level = 0; var quoted = false; var i = 0
            while (i < text.length) {
                when (text[i]) {
                    '\\' -> if (quoted) i++
                    '"' -> quoted = !quoted
                    '[', '{' -> if (!quoted && ++level > 64) return true
                    ']', '}' -> if (!quoted) level--
                }
                i++
            }
            return false
        }

        private fun exactly(input: InputStream, length: Int): ByteArray? {
            val body = ByteArray(length)
            var got = 0
            while (got < length) {
                val n = input.read(body, got, length - got)
                if (n < 0) return null
                got += n
            }
            return body
        }

        /** 길이를 미리 알려 주지 않고 나눠 보내는 본문 */
        private fun chunks(input: InputStream, maxBody: Int): String? {
            fun line(): String? {
                val t = StringBuilder()
                while (true) { val b = input.read(); if (b < 0 || t.length > 200) return null; if (b == 10) return t.trim().toString(); t.append(b.toChar()) }
            }
            val all = java.io.ByteArrayOutputStream()
            while (true) {
                val size = line()?.substringBefore(';')?.trim()?.toIntOrNull(16) ?: return null
                if (size < 0 || size > maxBody - all.size()) return null
                if (size == 0) { while (!line().isNullOrEmpty()) { }; return String(all.toByteArray()) }
                all.write(exactly(input, size) ?: return null)
                line() ?: return null
            }
        }
    }
}

class Client(private val sockets: SocketFactory, private val timeoutMs: Int, private val version: String = "",
    /** 요청마다 함께 알릴 것. 이 폰의 와이파이 주소와 배터리 */
    private val about: () -> Map<String, String> = { emptyMap() }) {
    private fun send(host: String, port: Int, method: String, path: String, headers: Map<String, String>, body: String): Pair<Message, Int> {
        val socket = sockets.createSocket()
        socket.use { s ->
            s.connect(InetSocketAddress(host, port), timeoutMs)
            s.soTimeout = 6000
            val bytes = body.toByteArray()
            val head = StringBuilder("$method $path HTTP/1.1\r\nHost: $host\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n")
            headers.forEach { (k, v) -> head.append("$k: $v\r\n") }
            s.getOutputStream().apply { write(head.append("\r\n").toString().toByteArray() + bytes); flush() }
            val m = Message.read(s.getInputStream(), 131072) ?: throw java.io.IOException("연결에 문제가 있어요")
            return m to (m.first.getOrNull(1)?.toIntOrNull() ?: 0)
        }
    }

    /**
     * 연결 요청 하나. 폰과 PC에 같은 숫자([number])가 보일 때만 사용자가 허용한다. home은 집에 두는 폰이 이미 연결한 다른 PC로, 같은 장소로 등록한다.
     *
     * 사이에 낀 기기가 숫자를 맞출 수 없게 순서를 지킨다. 폰이 자물쇠와 무작위 값의 지문을 먼저 보내고(약속), PC가 줄 열쇠의 지문을 받은 뒤에야 그 값을 밝힌다.
     * 숫자는 셋을 모두 섞어 만들므로, 누가 자물쇠나 열쇠를 바꾸면 두 화면의 숫자가 달라진다.
     */
    inner class Pairing(private val pc: Found, phoneId: String, me: Named, role: String, home: Link? = null) {
        private val lock = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        private val request: String
        /** PC가 줄 열쇠의 지문 */
        private val promise: String
        val number: String

        init {
            val modulus = (lock.public as RSAPublicKey).modulus.toString(16).padStart(512, '0'); val salt = Crypto.randomHex(32)
            val o = post("/pair", JSONObject().put("phone", phoneId).put("name", me.name).put("nameAt", me.at).put("role", role).put("commit", Crypto.hash("$modulus|$salt")).apply {
                if (home != null) put("placeId", home.placeId).put("place", home.place.name).put("placeAt", home.place.at)
            })
            request = o.optString("request"); promise = o.optString("promise")
            // v1.0.0 전의 PC는 이 순서를 모른다. 숫자 없이 연결하면 다른 기기가 끼어들 수 있어 그만둔다.
            if (!Crypto.isSecret(promise)) throw Refused("old_pc")
            number = number(modulus, salt, promise)
            post("/pair/$request", JSONObject().put("lock", modulus).put("salt", salt))
        }

        private fun post(path: String, o: JSONObject) = ok(send(pc.host, pc.port, "POST", path, emptyMap(), o.toString()))

        /** PC에서 아직 답하지 않았으면 null. 거절하거나 시간이 지나면 [Refused]. */
        fun result(): Link? {
            val r = send(pc.host, pc.port, "GET", "/pair/$request", emptyMap(), ""); val o = ok(r)
            try {
                if (o.getBoolean("waiting")) return null
                val c = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding")
                c.init(Cipher.DECRYPT_MODE, lock.private)
                val secret = Crypto.hex(c.doFinal(Crypto.unhex(o.getString("secret")))); val device = o.getString("device")
                // 숫자를 만들 때 약속한 그 열쇠이고, 고른 그 PC여야 한다. 나머지는 그 열쇠로 한 서명이 지킨다.
                if (secret.length != 128 || o.getString("id") != pc.id || !Crypto.same(Crypto.hash("${secret.take(64)}|$device|${pc.id}"), promise)
                    || !Crypto.same(r.first.header("x-answer").orEmpty(), Crypto.signAnswer(secret.take(64), request, 200, Crypto.hash(r.first.body)))) throw java.io.IOException("연결에 문제가 있어요")
                return Link(pc.host, pc.port, device, secret.take(64), pc.id, o.getString("name"), o.getJSONArray("macs").strings(), secret.drop(64), version = o.optString("app"), signs = true)
            } catch (e: GeneralSecurityException) { throw java.io.IOException("연결에 문제가 있어요") } catch (e: JSONException) { throw java.io.IOException("연결에 문제가 있어요") } catch (e: NumberFormatException) { throw java.io.IOException("연결에 문제가 있어요") }
        }
    }

    private fun ok(r: Pair<Message, Int>): JSONObject {
        val o = json(r.first.body)
        if (r.second != 200) throw Refused(if (o.optString("error") == "bad_request") "old_pc" else o.optString("error"))
        return o
    }

    private fun json(text: String) = try { JSONObject(text) } catch (e: JSONException) { throw java.io.IOException("연결에 문제가 있어요") }

    /** 중계폰과 함께 쓰는 새 키를 받는다. 키는 가려진 채로 온다. */
    fun fetchRoom(link: Link): String {
        var used = ""
        val masked = call(link, "GET", "/room", onNonce = { used = it }).getString("room")
        return Crypto.unmask(masked, link.key, "room\n$used")
    }

    /** 서명한 요청으로 파일을 받는다. 파일이 진짜인지는 안드로이드가 앱 서명으로 한 번 더 확인한다. */
    fun download(link: Link, path: String, to: java.io.File) = sockets.createSocket().use { s ->
        s.connect(InetSocketAddress(link.host, link.port), timeoutMs)
        s.soTimeout = 10_000
        val time = (System.currentTimeMillis()).toString(); val nonce = Crypto.randomHex(12)
        s.getOutputStream().apply {
            write(("GET $path HTTP/1.1\r\nHost: ${link.host}\r\nContent-Length: 0\r\nConnection: close\r\nX-Device: ${link.device}\r\nX-Time: $time\r\nX-Nonce: $nonce\r\n" +
                "X-Version: $version\r\nX-Sign: ${Crypto.sign(link.key, "GET", path, time, nonce, "")}\r\n\r\n").toByteArray())
            flush()
        }
        val from = s.getInputStream().buffered()
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) { val b = from.read(); if (b < 0 || head.length > 8000) throw java.io.IOException("연결에 문제가 있어요"); head.append(b.toChar()) }
        fun header(name: String) = Regex("(?i)\r\n$name: ([0-9a-f]+)").find(head)?.groupValues?.get(1)
        val size = header("content-length")?.toLongOrNull()
        if (!head.startsWith("HTTP/1.1 200") || size == null || size > MAX_FILE) throw java.io.IOException("연결에 문제가 있어요")
        val sum = java.security.MessageDigest.getInstance("SHA-256"); var got = 0L
        to.outputStream().use { out ->
            val part = ByteArray(65536)
            while (got < size) { val n = from.read(part, 0, minOf(part.size.toLong(), size - got).toInt()); if (n < 0) break; out.write(part, 0, n); sum.update(part, 0, n); got += n }
        }
        val good = header("x-answer")?.let { Crypto.same(it, Crypto.signAnswer(link.key, nonce, 200, Crypto.hex(sum.digest()))) } ?: !link.strict
        if (got != size || !good) { to.delete(); throw java.io.IOException("연결에 문제가 있어요") }
    }

    /**
     * 서명한 요청. 두 기기의 시계가 다르면 상대의 시계에 맞춰 한 번 더 보낸다.
     * PC의 답에도 서명이 있어야 믿는다. 없으면 같은 네트워크의 다른 기기가 PC인 척할 수 있다. 서명한 답을 받으면 onSigned를 부른다.
     * v1.0.1부터의 PC에는 요청과 답을 잠가서 보낸다. 같은 와이파이에서 엿보는 기기는 무엇을 했는지 알 수 없다.
     */
    fun call(link: Link, method: String, path: String, body: String = "", onSigned: () -> Unit = {}, onNonce: (String) -> Unit = {}): JSONObject {
        var offset = 0L; var lock = if (link.seals) Crypto.hmac(link.key, "lan") else null; var attempt = 0
        while (true) {
            val time = (System.currentTimeMillis() + offset).toString(); val key = lock
            val nonce = Crypto.randomHex(12).also(onNonce)
            val more = mapOf("X-Version" to version) + about()
            val how = if (key == null) method else "POST"; val where = if (key == null) path else SEALED
            val text = if (key == null) body else java.util.Base64.getEncoder().encodeToString(Crypto.seal(key, "to-pc\n$nonce",
                JSONObject().put("method", method).put("path", path).put("body", body).put("about", JSONObject(more)).toString()))
            val (m, status) = send(link.host, link.port, how, where, mapOf(
                "X-Device" to link.device, "X-Time" to time, "X-Nonce" to nonce,
                "X-Sign" to Crypto.sign(link.key, how, where, time, nonce, text)) + if (key == null) more else emptyMap(), text)
            // 요청을 풀어 보기 전에 거절한 답은 잠겨 있지 않다. 어느 쪽이든 서명은 아래에서 확인한다.
            val open = key == null || m.body.startsWith("{")
            val o = json(if (open) m.body else unseal(key!!, nonce, m.body)); val error = o.optString("error")
            val signed = m.header("x-answer")?.let { Crypto.same(it, Crypto.signAnswer(link.key, nonce, status, Crypto.hash(m.body))) }
            // 연결을 끊은 PC는 우리 열쇠를 모르므로 서명 없이 거절한다. 그 말은 화면에 알리기만 하고, 저장한 것을 바꾸는 데 쓰지 않는다.
            if (signed == false || signed == null && link.strict) throw if (status == 401 && error != "clock") Refused(error, sure = false) else java.io.IOException("연결에 문제가 있어요")
            if (signed == true) onSigned()
            // 그 사이 PC가 잠글 줄 모르는 v1.0.0으로 돌아갔다. 서명한 답이라 다른 기기가 꾸밀 수 없다.
            if (key != null && open && status == 404 && signed == true) { lock = null; continue }
            if (status == 200) return o
            val now = if (signed == true) o.optLong("now") else m.header("x-now")?.toLongOrNull() ?: 0
            if (error != "clock" || now == 0L || attempt++ == 1) throw Refused(error, sure = signed == true)
            offset = now - System.currentTimeMillis()
        }
    }

    private fun unseal(key: ByteArray, nonce: String, body: String): String {
        val raw = try { java.util.Base64.getDecoder().decode(body) } catch (e: IllegalArgumentException) { null }
        return raw?.let { Crypto.open(key, "to-phone\n$nonce", it) }?.takeUnless(Message::deep) ?: throw java.io.IOException("연결에 문제가 있어요")
    }

    companion object {
        private const val SEALED = "/sealed"
        private const val MAX_FILE = 200_000_000L
        /** 두 화면에 보이는 네 자리 숫자 */
        internal fun number(lock: String, salt: String, promise: String) = "%04d".format(java.util.Locale.ROOT, Crypto.hash("$lock|$salt|$promise").take(8).toLong(16) % 10000)
    }
}
