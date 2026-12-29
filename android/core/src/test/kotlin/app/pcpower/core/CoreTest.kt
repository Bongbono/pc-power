package app.pcpower.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory

/** PCPOWER_DIR(떠 있는 윈도우 프로그램의 폴더)는 tests/run.sh가 정해 준다. */
class CoreTest {
    private val K = "ab".repeat(32)
    private val dir = File(System.getenv("PCPOWER_DIR")!!)
    private val client = Client(SocketFactory.getDefault(), 1500)
    private val lan = Lan({ listOf(InetAddress.getByName("127.0.0.1")) })
    private fun refusal(block: () -> Unit) = assertThrows(Refused::class.java) { block() }.reason
    private fun ran() = File(dir, "log.txt").readLines().filter { "실행: " in it }.map { it.substringAfter("실행: ") }

    @Test fun magicPacketFormat() {
        assertEquals("ffffffffffff" + "02fc00000001".repeat(16), Crypto.hex(Lan.magicPacket("02:fc:00:00:00:01")!!))
        listOf("", "02:fc:00:00:00", "zz:fc:00:00:00:01", "02fc0000000100", "가나다라마바사아자차카타").forEach { assertNull(it, Lan.magicPacket(it)) }
    }

    @Test fun linkSurvivesSaving() {
        val l = Link("192.168.0.2", 1, "d", "00".repeat(32), "i", "거실 PC", listOf("a", "b"), "ff".repeat(32), "중계", listOf("https://x"), "문제", 5, "p", Named("사무실", 7), "r", 8, Mode.HIBERNATE, Mode.SHUTDOWN, signs = true)
        assertEquals(l, Link.fromJson(l.toJson())); assertNull(Link.fromJson(null))
        // 첫 시험판이 저장한 모양
        val old = Link.fromJson("""{"host":"h","port":1,"device":"d","key":"$K","id":"i","name":"n","macs":[],"room":"$K","relayName":"","relays":[],"relayProblem":""}""")!!
        assertEquals("우리 집", old.place.name); assertNull(old.pendingMode); assertFalse(old.strict); assertTrue(old.copy(version = "1.0.0").strict)
        assertNull("짧은 열쇠는 읽지 않는다", Link.fromJson(l.copy(room = "ff").toJson())); assertEquals(0, Link.fromJson(l.copy(guests = listOf(Guest("g", "pc", "n", "00"))).toJson())!!.guests.size)
    }

    /** 인터넷의 누구나 보낼 수 있는 요청이 집에 두는 폰을 멈추게 하지 못한다. */
    @Test fun hostileRequestsDoNoHarm() {
        val poked = AtomicInteger()
        val s = RelayServer({ mapOf("a" to Crypto.randomHex(32)) }, 47931, web = { throw IllegalStateException() }, poked = { poked.incrementAndGet() }) { _, _, _ -> JSONObject() }; s.start()
        fun send(text: String, wait: Int) = java.net.Socket("127.0.0.1", 47931).use { c -> c.soTimeout = wait; c.getOutputStream().write(text.toByteArray()); c.getInputStream().read() }
        try {
            assertEquals(-1, send("POST /register HTTP/1.1\r\nContent-Length: 60000\r\n\r\n" + "[".repeat(60000), 3000))
            assertEquals(-1, send("POST /poke HTTP/1.1\r\nContent-Length: 0\r\n\r\n", 3000)); assertEquals(0, poked.get())
            // 한 글자씩 천천히 보내도 정한 시간이 지나면 끊는다.
            java.net.Socket("127.0.0.1", 47931).use { c ->
                val began = System.currentTimeMillis(); c.soTimeout = 1
                while (System.currentTimeMillis() - began < 14_000) { try { c.getOutputStream().write('a'.code); if (c.getInputStream().read() < 0) break } catch (e: java.net.SocketTimeoutException) { } catch (e: java.io.IOException) { break }; Thread.sleep(300) }
                assertTrue(System.currentTimeMillis() - began in 9_000..12_500)
            }
        } finally { s.stop() }
        assertTrue(Message.deep("[".repeat(65))); assertFalse(Message.deep("""{"a":"${"[".repeat(500)}\\"[[","b":[{}]}""")); assertFalse(Message.deep("[]".repeat(500)))
    }

    /** 같은 와이파이에서 PC인 척하는 기기. answer가 요청을 보고 (코드, 본문, 서명할 열쇠)를 정한다. */
    private fun <T> fake(answer: (Message) -> Triple<Int, String, String?>, use: (Int) -> T): T = java.net.ServerSocket(0).use { door ->
        Thread { while (true) try { door.accept().use { c ->
            val m = Message.read(c.getInputStream()) ?: return@use; val (code, body, key) = answer(m)
            Reply(code, body, headers = mapOf("X-Now" to "${System.currentTimeMillis() + 86_400_000}") + if (key == null) emptyMap() else mapOf("X-Answer" to Crypto.signAnswer(key, m.header("x-nonce").orEmpty(), code, Crypto.hash(body)))).send(c.getOutputStream())
        } } catch (e: java.io.IOException) { if (door.isClosed) break } }.start()
        use(door.localPort)
    }

    /** 거짓 시각을 믿고 나중에 되풀이할 수 있는 요청에 서명하지 않는다. */
    @Test fun falseClockIsNotBelieved() {
        val times = java.util.Collections.synchronizedList(ArrayList<Long>()); val key = K; var sign: String? = null
        fake({ m -> times += m.header("x-time")!!.toLong(); Triple(401, """{"error":"clock","now":${System.currentTimeMillis() + 86_400_000}}""", sign) }) { port ->
            fun tries(link: Link, how: String?): Int { sign = how; times.clear(); try { client.call(link, "POST", "/do/sleep"); fail() } catch (e: Refused) { } catch (e: java.io.IOException) { }; return times.size }
            val old = Link("127.0.0.1", port, "d", key, "i", "n", emptyList(), K, version = "0.3.0"); val new = old.copy(version = "1.0.0"); val bad = Crypto.randomHex(32)
            assertEquals(1, tries(new, null)); assertEquals(1, tries(new, bad)); assertEquals(1, tries(old, bad)); assertEquals(2, tries(new, key)); assertEquals("예전 PC와도 시계를 맞춘다", 2, tries(old, null))
            assertEquals("한 번 서명한 PC는 버전을 낮춰 말해도 서명해야 한다", 1, tries(old.copy(signs = true), null))
        }
    }

    /** v1.0.1부터의 PC에는 잠가서 보낸다. 잠글 줄 모르는 v1.0.0에만, 그 PC가 서명해서 모른다고 할 때 그대로 보낸다. */
    @Test fun nobodyNearbySeesWhatIsAsked() {
        val seen = java.util.Collections.synchronizedList(ArrayList<String>()); var sign: String? = K; var old = false
        fake({ m -> seen += m.first[1] + " " + m.body
            if (old && m.first[1] == "/sealed") Triple(404, """{"error":"not_found"}""", sign)
            else if (m.first[1] != "/sealed") Triple(200, """{"ok":true}""", sign)
            else { val k = Crypto.hmac(K, "lan"); val n = m.header("x-nonce")!!; val o = JSONObject(Crypto.open(k, "to-pc\n$n", java.util.Base64.getDecoder().decode(m.body))!!); assertEquals("/do/sleep", o.getString("path"))
                Triple(200, java.util.Base64.getEncoder().encodeToString(Crypto.seal(k, "to-phone\n$n", """{"ok":true}""")), sign) } }) { port ->
            val pc = Link("127.0.0.1", port, "d", K, "i", "n", emptyList(), K, version = "1.0.1", signs = true)
            assertTrue(pc.seals); assertTrue(pc.copy(version = "1.2.0").seals); assertFalse(pc.copy(version = "1.0.0").seals); assertFalse(pc.copy(version = "").seals); assertFalse(pc.copy(version = "0.3.0").seals)
            assertTrue(client.call(pc, "POST", "/do/sleep").getBoolean("ok")); assertEquals(1, seen.size); assertFalse("sleep" in seen[0]); seen.clear()
            old = true; assertTrue(client.call(pc, "POST", "/do/sleep").getBoolean("ok")); assertEquals(listOf("/sealed", "/do/sleep"), seen.map { it.substringBefore(' ') }); seen.clear()
            sign = null; assertThrows(java.io.IOException::class.java) { client.call(pc, "POST", "/do/sleep") }; assertEquals("서명이 없으면 잠그지 않은 요청을 보내지 않는다", listOf("/sealed"), seen.map { it.substringBefore(' ') })
        }
    }

    /** 열쇠를 모르는 기기가 PC인 척 답해도 저장한 것이 바뀌지 않는다. */
    @Test fun forgedAnswersChangeNothing() {
        val status = JSONObject().put("macs", org.json.JSONArray()).put("room", "x").put("relays", org.json.JSONArray(listOf("https://evil"))).put("relayProblem", "").put("role", "home").put("app", "0.3.0")
            .put("guests", org.json.JSONArray().put(JSONObject().put("id", "evil").put("kind", "pc").put("name", "PC").put("by", "").put("key", "00")))
        var code = 200; var key: String? = null
        fake({ m -> Triple(code, if (code != 200) """{"error":"not_paired"}""" else when (m.first[1]) { "/status" -> "$status"; "/room" -> """{"room":"00"}"""; else -> "{}" }, key) }) { port ->
            val before = Link("127.0.0.1", port, "d", K, "i", "n", emptyList(), "cd".repeat(32), home = true, signs = true, parcels = mapOf("cut x" to "/guest\n{}")); var link = before
            val r = Remote(client, null, true, { link }, { e -> link = e(link) })
            r.deliver(); assertNull(r.direct()); assertFalse(r.sendDirect("/do/sleep")); assertEquals(before, link)
            val file = File.createTempFile("app", ".apk"); assertFalse(r.download(file)); assertFalse(file.exists())
            code = 401; r.deliver(); assertEquals("not_paired", refusal { r.direct() }); assertEquals(before, link)
            // 서명이 맞아도 짧은 열쇠는 받지 않는다.
            code = 200; key = K; assertNull(r.direct()); assertEquals(before, link)
            r.deliver(); assertEquals("진짜 답이면 전한 것으로 안다", 0, link.parcels.size)
            // 예전 PC는 서명하지 않는다. 그래도 짧은 열쇠는 받지 않고, 서명한 답을 한 번 보면 그 뒤로는 서명을 요구한다.
            key = null; link = before.copy(signs = false, version = "0.3.0"); assertNull(r.direct()); assertEquals("cd".repeat(32), link.room); assertEquals(0, link.guests.size)
            key = K; r.direct(); assertTrue(link.signs)
        }
    }

    /** 사이에 낀 기기가 자물쇠나 열쇠를 바꾸면 숫자가 달라지고, 약속과 다른 결과는 받지 않는다. */
    @Test fun strangersCannotJoinWhilePairing() {
        val key = Crypto.randomHex(32); var id = "pc"; var given = key; var signer = key; var reveal: JSONObject? = null; var commit = ""
        fun result(): String {
            val lock = java.security.KeyFactory.getInstance("RSA").generatePublic(java.security.spec.RSAPublicKeySpec(java.math.BigInteger(reveal!!.getString("lock"), 16), java.math.BigInteger.valueOf(65537)))
            val c = javax.crypto.Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding").apply { init(javax.crypto.Cipher.ENCRYPT_MODE, lock) }
            return JSONObject().put("waiting", false).put("device", "d").put("id", id).put("name", "n").put("macs", org.json.JSONArray()).put("secret", Crypto.hex(c.doFinal(Crypto.unhex(given + K)))).toString()
        }
        java.net.ServerSocket(0).use { door ->
            Thread { while (true) try { door.accept().use { c ->
                val m = Message.read(c.getInputStream())!!
                val body = when { m.first[1] == "/pair" -> { commit = JSONObject(m.body).getString("commit"); JSONObject().put("request", "r1").put("promise", Crypto.hash("$key|d|pc")).toString() }; m.first[0] == "POST" -> { reveal = JSONObject(m.body); "{}" }; else -> result() }
                Reply(200, body, headers = mapOf("X-Answer" to Crypto.signAnswer(signer, "r1", 200, Crypto.hash(body)))).send(c.getOutputStream())
            } } catch (e: java.io.IOException) { if (door.isClosed) break } }.start()
            val p = client.Pairing(Found("127.0.0.1", door.localPort, "pc", "PC"), "phone", Named("폰"), "carry")
            val lock = reveal!!.getString("lock"); val salt = reveal!!.getString("salt")
            assertEquals(commit, Crypto.hash("$lock|$salt")); assertEquals(p.number, Client.number(lock, salt, Crypto.hash("$key|d|pc"))); assertTrue(p.number.matches(Regex("[0-9]{4}")))
            fun refused() = assertThrows(java.io.IOException::class.java) { p.result() }
            given = Crypto.randomHex(32); signer = given; refused(); given = key; refused(); signer = key; id = "other"; refused()
            id = "pc"; assertEquals(key, p.result()!!.key); assertTrue(p.result()!!.strict)
        }
    }

    @Test fun sealedTextNeedsKeyAndSide() {
        val k = ByteArray(32) { 1 }; val s = Crypto.seal(k, "home", "안녕")
        assertEquals("안녕", Crypto.open(k, "home", s))
        assertNull(Crypto.open(k, "away", s)); assertNull(Crypto.open(ByteArray(32), "home", s)); assertNull(Crypto.open(k, "home", ByteArray(3)))
    }

    @Test fun relayRejectsStrangersReplaysAndTampering() {
        val room = Crypto.randomHex(32); val calls = AtomicInteger(); val url = "http://127.0.0.1:47921"
        val relay = RelayServer({ mapOf("a" to Crypto.randomHex(32), "b" to room) }, 47921) { pc, path, _ -> calls.incrementAndGet(); JSONObject().put("path", path).put("pc", pc) }
        relay.start()
        // 지나가는 요청을 그대로 잡아 두는 엿보는 사람
        var stolen = ""
        val tap = java.net.ServerSocket(47922)
        Thread { tap.accept().use { s -> stolen = Message.read(s.getInputStream())!!.body } }.start()
        fun raw(path: String, body: String) = (java.net.URI(url + path).toURL().openConnection() as java.net.HttpURLConnection).run {
            requestMethod = "POST"; doOutput = true; outputStream.use { it.write(body.toByteArray()) }; responseCode
        }
        try {
            assertEquals("/status", RelayClient(listOf(url), room).ask("/status").getString("path"))
            assertEquals("어느 PC의 키인지에 따라 그 PC로 간다", "b", RelayClient(listOf(url), room).ask("/status").getString("pc")); calls.decrementAndGet()
            assertEquals("닿지 않는 주소는 건너뛴다", "/status", RelayClient(listOf("http://127.0.0.1:1", url), room).ask("/status").getString("path"))
            assertEquals(2, calls.get())
            assertEquals("not_paired", refusal { RelayClient(listOf(url), Crypto.randomHex(32)).ask("/do/shutdown") })
            assertThrows(RelaySilent::class.java) { RelayClient(listOf("http://127.0.0.1:47922"), room).ask("/do/shutdown") }
            assertTrue(stolen.length > 50); assertFalse("shutdown" in String(java.util.Base64.getDecoder().decode(stolen), Charsets.ISO_8859_1))
            assertEquals(200, raw("/m", stolen)); assertEquals("처음 전한 요청은 한 번 실행", 3, calls.get())
            repeat(3) { raw("/m", stolen) }
            assertEquals("되풀이는 실행되지 않는다", 3, calls.get())
            assertEquals(403, raw("/m", stolen.replaceRange(30, 31, if (stolen[30] == 'A') "B" else "A")))
            assertEquals(403, raw("/m", "x")); assertEquals(404, raw("/do/shutdown", ""))
            assertEquals(3, calls.get())
        } finally { relay.stop(); tap.close() }
        assertThrows(RelaySilent::class.java) { RelayClient(listOf(url), room).ask("/status") }
    }

    @Test fun relayAllowsOnlyPrivateSources() {
        for (a in listOf("192.168.0.5", "10.1.1.1", "100.100.1.2", "127.0.0.1")) assertTrue(a, RelayServer.isPrivate(InetAddress.getByName(a)))
        for (a in listOf("8.8.8.8", "100.128.0.1", "100.63.0.1")) assertFalse(a, RelayServer.isPrivate(InetAddress.getByName(a)))
    }

    private interface Waiting { fun result(): Link? }
    /** v1.0.0 전의 PC(OLD_PC=1)에는 그때의 앱이 하던 대로 연결해 둔다. 지금 앱은 이미 연결된 옛 PC만 다룬다. */
    private fun pairing(pc: Found, phone: String, me: Named, role: String, home: Link? = null): Waiting {
        if (System.getenv("OLD_PC") != "1") return client.Pairing(pc, phone, me, role, home).let { p -> object : Waiting { override fun result() = p.result() } }
        fun ask(method: String, path: String, body: String): JSONObject = java.net.Socket(pc.host, pc.port).use { s ->
            s.getOutputStream().write("$method $path HTTP/1.1\r\nHost: x\r\nContent-Length: ${body.toByteArray().size}\r\n\r\n$body".toByteArray())
            val m = Message.read(s.getInputStream())!!; JSONObject(m.body).also { if (m.first[1] != "200") throw Refused(it.getString("error")) }
        }
        val keys = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val body = JSONObject().put("phone", phone).put("name", me.name).put("nameAt", me.at).put("role", role).put("lock", (keys.public as java.security.interfaces.RSAPublicKey).modulus.toString(16).padStart(512, '0'))
        if (home != null) body.put("placeId", home.placeId).put("place", home.place.name).put("placeAt", home.place.at)
        val id = ask("POST", "/pair", "$body").getString("request")
        return object : Waiting { override fun result(): Link? {
            val o = ask("GET", "/pair/$id", ""); if (o.getBoolean("waiting")) return null
            val c = javax.crypto.Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding").apply { init(javax.crypto.Cipher.DECRYPT_MODE, keys.private) }
            val secret = Crypto.hex(c.doFinal(Crypto.unhex(o.getString("secret"))))
            return Link(pc.host, pc.port, o.getString("device"), secret.take(64), o.getString("id"), o.getString("name"), o.getJSONArray("macs").strings(), secret.drop(64))
        } }
    }

    /** 화면에서 허용을 눌러 주는 스크립트와 함께, 연결부터 집 밖 사용까지 이어서 본다. */
    @Test fun wholeStory() {
        val pc = lan.discover(1500) { true }.single()
        if (System.getenv("OLD_PC") == "1") assertEquals("숫자를 모르는 PC와는 새로 연결하지 않는다", "old_pc", refusal { client.Pairing(pc, "phone-1", Named("메인 폰"), "carry") })
        // 허용하기 전에는 아무것도 안 된다.
        val request = pairing(pc, "phone-1", Named("메인 폰"), "carry")
        assertEquals("busy", refusal { pairing(pc, "phone-2", Named("다른 폰"), "carry") })
        assertNull(request.result())
        fun click(what: String): Unit = File(dir, "click").writeText(what)
        fun await(req: Waiting): Link { repeat(60) { req.result()?.let { return it }; Thread.sleep(200) }; error("허용되지 않음") }
        click("allow"); var mine = await(request)
        assertEquals("expired", refusal { request.result() })
        if (System.getenv("SEALS") == "1") assertTrue("새 PC와는 처음부터 잠가서 주고받는다", mine.seals)

        var myName = Named("메인 폰")
        val inside = Remote(client, lan, false, { mine }, { e -> mine = e(mine) }, { myName }, { myName = it })
        val s = inside.status(false)!!
        assertEquals(Mode.SLEEP, s.mode); assertTrue(s.on); assertEquals("", mine.relayName)

        // 연결된 폰은 PC에 든 새 앱을 받을 수 있다.
        val apk = File.createTempFile("app", ".apk")
        assertTrue(inside.download(apk)); assertEquals("PK", apk.inputStream().use { String(it.readNBytes(2)) }); assertTrue(apk.length() > 1_000_000)

        // 앱에서 바꾼 설정이 프로그램에 저장된다.
        inside.send("/mode/hibernate")
        assertEquals("hibernate", JSONObject(File(dir, "config.json").readText()).getString("Mode"))
        assertEquals(Mode.HIBERNATE, inside.status(false)!!.mode)

        // 공유기가 PC 주소를 바꾼 경우
        mine = mine.copy(host = "127.0.0.2", port = 1)
        assertNotNull(inside.status(false)); assertEquals("127.0.0.1", mine.host)

        // 집에 두는 폰
        val r2 = pairing(pc, "phone-2", Named("집 폰"), "home"); click("allow-home"); var homeLink = await(r2)
        var homeName = Named("집 폰")
        val homeRemote = Remote(client, lan, true, { homeLink }, { e -> homeLink = e(homeLink) }, { homeName }, { homeName = it })
        assertEquals("bad_request", refusal { homeRemote.sendDirect("/relay/on", "[\"ftp://x\"]") })
        assertTrue(homeRemote.sendDirect("/relay/on", "[\"http://127.0.0.1:47923\"]"))
        inside.status(false)
        assertEquals("집 폰", mine.relayName); assertEquals(listOf("http://127.0.0.1:47923"), mine.relays)
        val home = RelayServer({ mapOf(homeLink.id to homeLink.room) }, 47923) { _, path, body -> homeRemote.serve(path, body) }
        home.start()
        try {
            val outside = Remote(null, null, false, { mine }, { e -> mine = e(mine) }, { myName }, { myName = it })
            val o = outside.status(true)!!
            assertTrue(o.on && o.viaRelay); assertEquals(Mode.HIBERNATE, o.mode)
            assertTrue(outside.wake())
            outside.send("/mode/shutdown"); assertEquals(Mode.SHUTDOWN, inside.status(false)!!.mode)
            assertEquals("not_found", refusal { outside.send("/do/format") })

            // PC에 뜬 카운트다운을 취소하면 실행하지 않고, 폰에도 알린다.
            outside.send("/do/shutdown"); Thread.sleep(500); click("cancel"); Thread.sleep(2500)
            assertTrue(outside.status(true)!!.canceled); assertTrue(inside.status(false)!!.canceled); assertEquals(emptyList<String>(), ran())
            // 그대로 두면 10초 뒤에 실행한다.
            inside.send("/do/hibernate"); Thread.sleep(6000)
            assertEquals(emptyList<String>(), ran()); assertFalse(inside.status(false)!!.canceled)
            // 폰은 남은 시간을 알 수 있고, PC는 이제 꺼진다는 것(0)을 폰이 들은 뒤에 끈다. v0.2.1까지의 PC는 알려 주지 않는다(-1).
            val left = outside.status(true)!!.left
            if (left < 0) { assertTrue("OLD_PC=1이 아닌데 남은 시간이 없음", System.getenv("OLD_PC") == "1"); Thread.sleep(6000); assertEquals(listOf("hibernate"), ran()) } else {
                assertTrue("$left", left in 2..5)
                Thread.sleep(left * 1000L - 700); assertEquals(1, inside.status(false)!!.left)
                var told = false; for (i in 1..40) { if (inside.status(false)!!.left == 0) { told = true; assertEquals(emptyList<String>(), ran()); break }; Thread.sleep(100) }
                assertTrue(told); Thread.sleep(900); assertEquals(listOf("hibernate"), ran()); assertEquals(-1, inside.status(false)!!.left)
            }
            outside.send("/do/shutdown"); Thread.sleep(500); click("now"); Thread.sleep(4500)
            assertEquals(listOf("hibernate", "shutdown"), ran())

            // 어디서 이름을 바꿔도 모두 같아지고, 나중에 바꾼 이름이 남는다.
            fun saved() = JSONObject(File(dir, "config.json").readText())
            fun phones() = saved().getJSONArray("Phones").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("Name") }.toSet() }
            assertEquals("우리 집", mine.place.name); assertEquals(saved().getString("PlaceId"), mine.placeId)
            homeName = homeName.changed("낡은 폰"); homeRemote.direct(); inside.status(false)
            assertEquals("낡은 폰", mine.relayName)
            mine = mine.copy(name = "거실 PC", nameAt = System.currentTimeMillis(), place = mine.place.changed("사무실"), relayName = "서랍 폰", relayAt = mine.relayAt + 1)
            outside.status(true)
            assertEquals("거실 PC", saved().getString("Name")); assertEquals("사무실", saved().getString("Place")); assertEquals("서랍 폰", homeName.name)
            homeRemote.direct(); assertEquals("거실 PC", homeLink.name)
            myName = myName.changed("내 폰"); inside.status(false); assertEquals(setOf("내 폰", "서랍 폰"), phones())
            mine = mine.copy(name = "예전 이름", nameAt = 1); inside.status(false); assertEquals("거실 PC", mine.name)

            // PC가 꺼져 있을 때 밖에서 바꾼 이름은 집에 두는 폰이 맡아 두었다가 전한다.
            homeLink = homeLink.copy(host = "127.0.0.2", port = 1, id = "없는 PC")
            mine = mine.copy(name = "안방 PC", nameAt = System.currentTimeMillis()); outside.status(true)
            assertEquals("거실 PC", saved().getString("Name")); assertEquals("안방 PC", homeLink.name)
            homeLink = homeLink.copy(host = "127.0.0.1", port = PC_PORT, id = mine.id)
            homeRemote.direct(); assertEquals("안방 PC", saved().getString("Name"))

            // PC가 꺼진 것처럼 닿지 않을 때
            homeLink = homeLink.copy(host = "127.0.0.2", port = 1, id = "없는 PC")
            assertFalse(outside.status(true)!!.on)
            assertEquals("pc_unreachable", refusal { outside.send("/do/sleep") })
        } finally { home.stop() }

        // 집에 두는 폰의 문제가 들고 다니는 폰에 보인다.
        homeLink = homeLink.copy(host = "127.0.0.1", port = PC_PORT, id = mine.id)
        assertTrue(homeRemote.sendDirect("/relay/problem", "로그인이 필요합니다")); inside.status(false)
        assertEquals("로그인이 필요해요", mine.relayProblem)
        assertTrue(homeRemote.sendDirect("/relay/problem", "")); inside.status(false); assertEquals("", mine.relayProblem)

        // 집에 두는 폰을 바꾸면 예전 폰은 못 쓰고, 키와 주소가 저절로 새로 맞춰진다.
        val oldRoom = mine.room
        val r3 = pairing(pc, "phone-3", Named("새 집 폰"), "home", mine.copy(placeId = "0123", place = Named("별장", 9))); click("allow-home"); val fresh = await(r3)
        assertEquals("not_paired", refusal { homeRemote.sendDirect("/do/sleep") })
        assertTrue(Remote(client, lan, true, { fresh }, { }).sendDirect("/relay/on", "[\"http://127.0.0.1:47924\"]"))
        inside.status(false)
        assertNotEquals(oldRoom, mine.room); assertEquals(fresh.room, mine.room)
        assertEquals("이미 쓰던 장소로 등록한다", "0123" to "별장", mine.placeId to mine.place.name)
        assertEquals("새 집 폰", mine.relayName); assertEquals(listOf("http://127.0.0.1:47924"), mine.relays)

        // 가려서 받은 함께 쓰는 키가 맞는지
        assertEquals(mine.room, client.fetchRoom(mine))
        if (System.getenv("OLD_PC") != "1") manyPcs(mine, fresh, ::click)
    }

    /** 같은 폰을 들고 다니는 PC끼리 서로 켜고 끄기, 다른 장소의 AI, 폰 끊기와 바꾸기. PC 하나는 진짜이고, 다른 PC(사무실)는 연결 정보만 있다. */
    private fun manyPcs(first: Link, atHome: Link, click: (String) -> Unit) {
        fun saved() = JSONObject(File(dir, "config.json").readText())
        fun peers() = saved().getJSONArray("Peers").objects()
        var mine = first; var homeLink = atHome
        val office = Link("127.0.0.2", 1, "d2", Crypto.randomHex(32), "pc2", "사무실 PC", listOf("02fc00000002"), Crypto.randomHex(32), relayName = "사무실 폰", relays = listOf("http://127.0.0.1:47925"), placeId = "office", place = Named("사무실"), relayId = "r2", version = "1.0.0")
        val inside = Remote(client, lan, false, { mine }, { e -> mine = e(mine) }); inside.status(false)
        val charge = Client(SocketFactory.getDefault(), 1500) { mapOf("X-Battery" to "15 0", "X-Address" to "127.0.0.1") }
        val homeRemote = Remote(charge, lan, true, { homeLink }, { e -> homeLink = e(homeLink) }, battery = { 15 to false })
        homeRemote.direct(); inside.status(false)
        assertEquals("집에 두는 폰의 배터리", 15 to false, mine.battery to mine.charging); assertEquals("시험하는 곳에는 랜선이 없음", "none", mine.cable)
        fun book(ai: String?) = AiBook({ ai }, { }, { "https://x/mcp" })
        // 사무실의 집에 두는 폰은 맡은 일만 적는다.
        val got = java.util.Collections.synchronizedList(ArrayList<String>())
        val far = RelayServer({ mapOf("pc2" to office.room) }, 47925) { _, path, body -> got += "$path $body"; JSONObject() }
        var others: String? = null
        val given = Others({ others }, { others = it })
        val desk = Desk({ listOf(homeLink) }, { homeRemote }, book(null), given, { "phone-3" }, { Named("새 집 폰") }, { null }, { }, { })
        val near = RelayServer({ desk.rooms() }, 47924, handle = desk::serve)
        far.start(); near.start()
        try {
            var sent = emptyMap<String, String>()
            val pcs = { listOf(mine, office) }
            val offline = Remote(null, null, false, { office }, { })
            val circle = Circle("ab".repeat(32), "phone-1", pcs, { if (it == mine.id) inside else offline }, { sent }, { sent = it }, { setOf("ai1") })
            circle.sync()
            assertEquals("진짜 PC가 사무실 PC와 사무실의 폰을 앎", listOf("pc 사무실 PC 사무실", "home 사무실 폰 사무실"), peers().map { it.getString("Kind") + " " + it.getString("Name") + " " + it.getString("Place") })
            assertEquals("꺼진 PC에는 그곳의 폰이 전함", setOf("/peers", "/others"), got.map { it.substringBefore(' ') }.toSet()); got.clear()
            circle.sync(); assertEquals("같은 것은 다시 보내지 않음", 0, got.size)
            assertEquals(listOf("사무실 PC"), given.of(Ai("ai1", "Claude", "u", null, 0, client = "c", by = setOf("phone-1"))).map { it.name })
            assertEquals("다른 폰이 허용한 AI에는 없음", emptyList<Peer>(), given.of(Ai("ai2", "Claude", "u", null, 0, client = "c", by = setOf("phone-9"))))

            // 사무실 PC가 집에 두는 폰을 거쳐 이 PC를 본다.
            homeRemote.direct(); assertEquals(listOf("home", "pc"), homeLink.guests.map { it.kind }.sorted())
            fun keyOf(kind: String) = peers().first { it.getString("Kind") == kind }.getString("Key")
            val fromPc = RelayClient(mine.relays, keyOf("pc")); val fromHome = RelayClient(mine.relays, keyOf("home"))
            assertTrue(fromPc.ask("/status").getBoolean("on")); fromPc.ask("/wake")
            assertEquals("not_found", refusal { fromPc.ask("/do/restart") }); assertEquals("not_found", refusal { fromPc.ask("/ai") })
            val before = ran().size
            fromPc.ask("/do/sleep"); Thread.sleep(500); click("cancel"); Thread.sleep(2500)
            assertTrue(fromPc.ask("/status").getBoolean("canceled")); assertEquals("10초 안에 취소", before, ran().size)
            assertEquals("AI 이름이 없으면 다른 장소의 폰은 끌 수 없음", "peers_off", refusal { fromHome.ask("/do/sleep") })
            fromHome.ask("/do/sleep", """{"ai":{"id":"a","name":"Claude"}}"""); Thread.sleep(500); click("now"); Thread.sleep(4500)
            assertEquals(before + 1, ran().size)
            // 같은 네트워크에서는 바로
            fun direct(path: String, body: String = "", method: String = "POST") = client.call(mine.copy(device = "peer-" + Crypto.roomId(keyOf("pc")), key = keyOf("pc")), method, path, body)
            assertEquals("sleep", JSONObject().put("m", direct("/peer/status", method = "GET").getString("mode")).getString("m").let { if (it in listOf("sleep", "hibernate", "shutdown")) "sleep" else it })
            assertEquals("not_found", refusal { direct("/peer/guest") })

            // 이미 집에 두는 폰이 있으면 역할을 바꾸거나 다른 폰을 이어 줄 수 없다.
            assertEquals("has_home", refusal { inside.sendDirect("/role/home") })
            assertEquals("busy", refusal { inside.askDirect("/adopt", "{}") })

            // 사무실 PC에서 폰을 바꾸면 이 PC에서도 바뀐다.
            val salt = Crypto.randomHex(12); val newKey = Crypto.randomHex(32); val oldRoom = mine.room; val shared = keyOf("pc")
            val swap = direct("/peer/swap", JSONObject().put("phone", "phone-1").put("new", "phone-7").put("name", "새 폰").put("nameAt", 5).put("salt", salt).put("key", Crypto.unmask(newKey, shared, "swap\n$salt\nkey")).toString())
            assertEquals("예전 폰은 끊김", "not_paired", refusal { inside.sendDirect("/names", "{}") })
            mine = mine.copy(device = swap.getString("device"), key = newKey, room = Crypto.unmask(swap.getString("room"), shared, "swap\n$salt\nroom"))
            assertTrue(inside.status(false)!!.on); assertNotEquals(oldRoom, mine.room); assertEquals("다른 PC 목록은 이어짐", 2, peers().size)

            // 사무실 PC에서 그 폰을 끊으면 이 PC에서도 끊긴다. 꺼져 있으면 폰이 맡아 두었다가 전한다.
            homeRemote.direct(); val real = homeLink; homeLink = homeLink.copy(host = "127.0.0.2", port = 1, id = "gone")
            assertTrue(fromPc.ask("/cut", """{"phone":"phone-7"}""").getBoolean("later")); assertTrue(inside.sendDirect("/names", "{}"))
            homeLink = homeLink.copy(host = real.host, port = real.port, id = real.id); homeRemote.deliver()
            assertEquals("not_paired", refusal { inside.sendDirect("/names", "{}") }); assertEquals(0, peers().size); assertEquals(0, homeLink.parcels.size)
            homeRemote.direct(); assertEquals("not_paired", refusal { fromPc.ask("/status") })

            // 남은 집에 두는 폰의 역할을 바꾼다.
            assertTrue(homeRemote.sendDirect("/role/carry")); assertEquals("carry", saved().getJSONArray("Phones").getJSONObject(0).getString("Role"))
            // 집에 두는 폰이 없는 PC에, 같은 집에서 쓰던 폰을 이어 준다.
            val s2 = Crypto.randomHex(12); val k2 = Crypto.randomHex(32)
            homeRemote.askDirect("/adopt", JSONObject().put("device", "0123456789abcdef").put("phone", "phone-8").put("name", "서랍 폰").put("nameAt", 1).put("placeId", "home9").put("place", "우리 집").put("placeAt", 3).put("salt", s2).put("key", Crypto.unmask(k2, homeLink.key, "adopt\n$s2")).toString())
            assertEquals("home", client.call(homeLink.copy(device = "0123456789abcdef", key = k2), "GET", "/status").getString("role")); assertEquals("home9", saved().getString("PlaceId"))
        } finally { far.stop(); near.stop() }
    }
}
