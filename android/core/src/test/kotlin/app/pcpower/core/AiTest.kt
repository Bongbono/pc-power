package app.pcpower.core

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64

/** AI가 하는 순서대로 등록, 허용, 열쇠 받기, 켜기와 끄기를 해 본다. PC 없이 돈다. */
class AiTest {
    private val port = java.net.ServerSocket(0).use { it.localPort } // 시험마다 새 포트
    private var address: String? = "https://phone.example.ts.net/mcp"
    private var saved: String? = null
    private var time = System.currentTimeMillis()
    private val link = Link("127.0.0.2", 1, "d", "00".repeat(32), "pc1", "거실 PC", listOf("02fc00000001"), "11".repeat(32))
    private fun newBook() = AiBook({ saved }, { saved = it }, { address }, now = { time })
    private var book = newBook()
    private var links = listOf(link)
    private val room = Crypto.randomHex(32)
    private lateinit var server: RelayServer
    private fun ai() = AiServer(book, { address }, "0.2.0", { links }, { id -> Remote(null, Lan({ emptyList() }), true, { links.find { it.id == id } }, { }) })

    @Before fun start() { val s = ai(); server = RelayServer({ mapOf("pc1" to room) }, port, s::serve) { pc, path, body -> book.serve(pc, path, body) }.apply { start() } }
    @After fun stop() = server.stop()

    private class Answer(val code: Int, val headers: Map<String, String>, val body: String) { val json by lazy { JSONObject(body) } }
    private fun http(method: String, path: String, body: String = "", vararg headers: Pair<String, String>): Answer = Socket("127.0.0.1", port).use { s ->
        val all = mapOf("Host" to "phone.example.ts.net") + headers
        s.getOutputStream().write(("$method $path HTTP/1.1\r\n" + all.entries.joinToString("") { "${it.key}: ${it.value}\r\n" } + "Content-Length: ${body.toByteArray().size}\r\n\r\n$body").toByteArray())
        val t = String(s.getInputStream().readBytes()); val head = t.substringBefore("\r\n\r\n").split("\r\n")
        Answer(head[0].split(" ")[1].toInt(), head.drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(": ") }, t.substringAfter("\r\n\r\n"))
    }
    private fun enc(vararg p: Pair<String, String>) = p.joinToString("&") { it.first + "=" + URLEncoder.encode(it.second, "UTF-8") }

    private val verifier = "v".repeat(50)
    private val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
    private val callback = "https://claude.ai/api/mcp/auth_callback"
    private fun register(redirect: String = callback, name: String = "Claude") = http("POST", "/register", JSONObject().put("client_name", name).put("redirect_uris", org.json.JSONArray(listOf(redirect))).put("token_endpoint_auth_method", "none").toString()).also { assertEquals(it.body, 201, it.code) }.json.getString("client_id")
    private fun authorize(client: String, redirect: String = callback, vararg more: Pair<String, String>) = http("GET", "/authorize?" + enc("response_type" to "code", "client_id" to client, "redirect_uri" to redirect, "state" to "s&1", "code_challenge" to challenge, "code_challenge_method" to "S256", "resource" to address!!, *more), "", "Accept-Language" to "ko-KR")
    private fun waitId(page: Answer) = Regex("wait\\?id=([0-9a-f]+)").find(page.body)!!.groupValues[1]
    private fun go(id: String) = http("GET", "/authorize/wait?id=$id").json.optString("go")
    private fun query(url: String) = url.substringAfter('?').split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
    private fun token(vararg p: Pair<String, String>) = http("POST", "/token", enc(*p), "Content-Type" to "application/x-www-form-urlencoded")

    /** 끝까지 연결하고 토큰 응답을 돌려준다. */
    private fun connect(client: String = register()): JSONObject {
        book.open()
        val id = waitId(authorize(client)); book.allow(book.state(null).asks.last().id, null)
        val code = query(go(id))["code"]!!
        return token("grant_type" to "authorization_code", "code" to code, "client_id" to client, "redirect_uri" to callback, "code_verifier" to verifier, "resource" to address!!).also { assertEquals(it.body, 200, it.code) }.json
    }
    private fun rpc(access: String, method: String, params: JSONObject = JSONObject(), vararg headers: Pair<String, String>) =
        http("POST", "/mcp", JSONObject().put("jsonrpc", "2.0").put("id", 7).put("method", method).put("params", params).toString(), "Authorization" to "Bearer $access", "Accept" to "application/json, text/event-stream", *headers)
    private fun tool(access: String, name: String, pc: String? = null) = rpc(access, "tools/call", JSONObject().put("name", name).put("arguments", JSONObject().put("pc", pc)), "MCP-Protocol-Version" to "2025-11-25").json.getJSONObject("result")
    private fun text(r: JSONObject) = r.getJSONArray("content").getJSONObject(0).getString("text")

    @Test fun nothingWorksBeforeAllowing() {
        val r = http("POST", "/mcp", """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"turn_off"}}""")
        assertEquals(401, r.code); assertTrue(r.headers["www-authenticate"]!!.contains("resource_metadata=\"https://phone.example.ts.net/.well-known/oauth-protected-resource/mcp\""))
        assertEquals(401, rpc("f".repeat(64), "tools/list").code)
        val meta = http("GET", "/.well-known/oauth-protected-resource/mcp").json
        assertEquals(address, meta.getString("resource")); assertEquals("https://phone.example.ts.net", meta.getJSONArray("authorization_servers").getString(0))
        assertEquals("https://phone.example.ts.net", http("GET", "/.well-known/oauth-authorization-server").json.getString("issuer"))
        // 허용하기 전에는 코드도 열쇠도 없다.
        val client = register(); book.open(); val id = waitId(authorize(client)); assertEquals("", go(id))
        assertEquals("invalid_grant", token("grant_type" to "authorization_code", "code" to "", "client_id" to client, "code_verifier" to verifier).json.getString("error"))
        assertEquals("invalid_grant", token("grant_type" to "refresh_token", "refresh_token" to "", "client_id" to client).json.getString("error"))
    }

    @Test fun numberIsTheSameOnBothScreens() {
        val page = authorize(register()); book.open()
        val ask = book.state(null).asks.single()
        assertTrue("<b>${ask.number}</b>" in page.body); assertTrue(page.body, "폰에서 허용해 주세요" in page.body); assertEquals("Claude" to "claude.ai", ask.name to ask.host)
        val id = waitId(page); book.deny(ask.id); val q = query(go(id))
        assertEquals("access_denied", q["error"]); assertEquals("s&1", q["state"]); assertEquals("https://phone.example.ts.net", q["iss"]); assertNull(book.allow(ask.id, null))
    }

    @Test fun strangersCannotMakeThePhoneAsk() {
        val client = register()
        repeat(3) { authorize(client) }
        assertEquals("AI 연결 화면을 열기 전에는 묻지 않는다", 0, book.state(null).asks.size)
        repeat(20) { authorize(client) }
        assertEquals(429, authorize(client).code)
    }

    @Test fun wrongProofCodeOrAddressIsRefused() {
        val client = register(); book.open()
        val id = waitId(authorize(client)); book.allow(book.state(null).asks.single().id, null); val code = query(go(id))["code"]!!
        fun change(vararg p: Pair<String, String>) = token(*(mapOf("grant_type" to "authorization_code", "code" to code, "client_id" to client, "redirect_uri" to callback, "code_verifier" to verifier) + p).toList().toTypedArray()).json.optString("error")
        assertEquals("invalid_grant", change("code_verifier" to "w".repeat(50))); assertEquals("invalid_grant", change("client_id" to register())); assertEquals("invalid_grant", change("redirect_uri" to "https://evil.example/"))
        assertEquals("invalid_target", change("resource" to "https://other.example/mcp")); assertEquals("invalid_client", change("client_id" to client + "0"))
        assertEquals("", change()); assertEquals(1, book.state(null).list.size)
        assertEquals("코드를 두 번 쓰면 연결을 끊는다", "invalid_grant", change()); assertEquals(0, book.state(null).list.size)
        assertEquals(400, authorize(client, "https://evil.example/").code); assertEquals(400, authorize("x.y").code)
        assertEquals("invalid_redirect_uri", http("POST", "/register", """{"redirect_uris":["http://evil.example/cb"]}""").json.getString("error"))
        assertEquals("invalid_redirect_uri", http("POST", "/register", """{"redirect_uris":["javascript:alert(1)"]}""").json.getString("error"))
        assertEquals("컴퓨터에서 도는 AI는 포트가 바뀌어도 된다", 200, authorize(register("http://localhost:1111/callback"), "http://localhost:2222/callback").code)
        assertEquals("invalid_request", query(http("GET", "/authorize?" + enc("response_type" to "code", "client_id" to client, "redirect_uri" to callback)).headers["location"]!!)["error"])
    }

    @Test fun otherHostsAndNetworksCannotReachIt() {
        assertEquals(421, http("GET", "/.well-known/oauth-protected-resource", "", "Host" to "evil.example").code)
        assertEquals(403, http("POST", "/mcp", "{}", "Origin" to "http://evil.example").code); assertEquals(405, http("GET", "/mcp").code)
        assertEquals(404, http("GET", "/").code)
        address = null; assertEquals(404, http("GET", "/.well-known/oauth-protected-resource").code)
    }

    @Test fun oldAndNewProtocol() {
        val access = connect().getString("access_token")
        val hello = rpc(access, "initialize", JSONObject().put("protocolVersion", "2025-06-18")).json.getJSONObject("result")
        assertEquals("2025-06-18", hello.getString("protocolVersion")); assertFalse(hello.has("resultType"))
        assertEquals("2025-11-25", rpc(access, "initialize", JSONObject().put("protocolVersion", "2099-01-01")).json.getJSONObject("result").getString("protocolVersion"))
        assertEquals(202, http("POST", "/mcp", """{"jsonrpc":"2.0","method":"notifications/initialized"}""", "Authorization" to "Bearer $access").code)
        assertEquals(3, rpc(access, "tools/list").json.getJSONObject("result").getJSONArray("tools").length())

        fun modern(method: String, vararg h: Pair<String, String>, v: String = "2026-07-28", p: JSONObject = JSONObject()) =
            rpc(access, method, p.put("_meta", JSONObject().put("io.modelcontextprotocol/protocolVersion", v)), "MCP-Protocol-Version" to v, "Mcp-Method" to method, *h)
        val d = modern("server/discover").json.getJSONObject("result")
        assertEquals("2026-07-28", d.getJSONArray("supportedVersions").getString(0)); assertEquals("complete", d.getString("resultType")); assertTrue(d.has("ttlMs") && d.has("cacheScope"))
        assertTrue(modern("tools/list").json.getJSONObject("result").has("ttlMs"))
        assertEquals(-32020, modern("tools/list", "Mcp-Method" to "tools/call").json.getJSONObject("error").getInt("code"))
        assertEquals(-32020, modern("tools/call", p = JSONObject().put("name", "list_pcs")).json.getJSONObject("error").getInt("code"))
        assertEquals("complete", modern("tools/call", "Mcp-Name" to "=?base64?bGlzdF9wY3M=?=", p = JSONObject().put("name", "list_pcs")).json.getJSONObject("result").getString("resultType"))
        val old = modern("tools/list", v = "2030-01-01"); assertEquals(400, old.code); assertEquals(-32022, old.json.getJSONObject("error").getInt("code"))
        val none = modern("prompts/list"); assertEquals(404, none.code); assertEquals(-32601, none.json.getJSONObject("error").getInt("code"))
    }

    @Test fun turnsOnAndRemembers() {
        val access = connect().getString("access_token")
        assertTrue(text(tool(access, "list_pcs")), "\"거실 PC\"" in text(tool(access, "list_pcs")) && "status: off" in text(tool(access, "list_pcs")))
        links = listOf(link, link.copy(id = "pc2", name = "작업실 PC"))
        assertTrue(tool(access, "turn_on").getBoolean("isError")); assertTrue(tool(access, "turn_on", "부엌").getBoolean("isError"))
        links = listOf(link)
        assertTrue(text(tool(access, "turn_off")), "already off" in text(tool(access, "turn_off")))
        val v = book.state(null).list.single(); assertEquals("Claude", v.name); assertEquals(time, v.seen); assertEquals(0, v.did.size)
        repeat(60) { tool(access, "list_pcs") }; assertTrue("너무 많은 요청은 막는다", tool(access, "list_pcs").getBoolean("isError"))
    }

    @Test fun keysAreRenewedAndSurviveRestart() {
        val client = register(); val first = connect(client); val r0 = first.getString("refresh_token")
        fun renew(t: String) = token("grant_type" to "refresh_token", "refresh_token" to t, "client_id" to client)
        assertFalse("열쇠를 그대로 적어 두지 않는다", first.getString("access_token") in saved!! || r0 in saved!!)
        val r1 = renew(r0).json.getString("refresh_token")
        assertEquals("새 열쇠를 못 받았어도 끊기지 않는다", 200, renew(r0).code)
        assertEquals("처음 열쇠만 쓰는 AI도 이어진다", 200, renew(r0).code)
        assertEquals("invalid_grant", renew(r1).json.optString("error"))
        val r = renew(r0).json; val again = renew(r.getString("refresh_token")).json; assertEquals("invalid_grant", renew(r0).json.getString("error"))
        book = newBook(); server.stop(); Thread.sleep(300); start()
        assertEquals(200, rpc(again.getString("access_token"), "tools/list").code)
        time += 3_700_000; assertEquals("한 시간이 지나면 새로 받아야 한다", 401, rpc(again.getString("access_token"), "tools/list").code)
        assertEquals(200, renew(again.getString("refresh_token")).code)
    }

    @Test fun disconnectingWorksAtOnce() {
        val client = register(); val t = connect(client); val access = t.getString("access_token")
        assertEquals(200, rpc(access, "tools/list").code)
        book.cut(book.state(null).list.single().id)
        assertEquals(401, rpc(access, "tools/list").code); assertEquals("invalid_grant", token("grant_type" to "refresh_token", "refresh_token" to t.getString("refresh_token"), "client_id" to client).json.getString("error"))
        val u = connect(client); assertEquals(200, http("POST", "/revoke", enc("token" to u.getString("refresh_token"))).code); assertEquals(0, book.state(null).list.size)
    }

    @Test fun connectingAgainKeepsNameAndChangedAddressIsTold() {
        val client = register(); connect(client); val id = book.state(null).list.single().id; book.rename(id, " 내 비서 ")
        connect(client); assertEquals("내 비서", book.state(null).list.single().name)
        address = "https://new.example.ts.net/mcp"; assertTrue(book.state(null).list.single().old)
    }

    /** 들고 다니는 폰은 자기가 연결된 PC에 대해서만 허용하고 볼 수 있다. */
    @Test fun carriedPhoneAllowsOnlyItsPc() {
        val phone = RelayClient(listOf("http://127.0.0.1:$port"), room)
        links = listOf(link, link.copy(id = "pc2", name = "작업실 PC"))
        val client = register(); phone.ask("/ai/open"); val id = waitId(authorize(client))
        val ask = AiState.of(phone.ask("/ai")).asks.single(); val done = phone.ask("/ai/allow", JSONObject().put("id", ask.id).toString()); val ai = done.getString("allowed")
        val access = token("grant_type" to "authorization_code", "code" to query(go(id))["code"]!!, "client_id" to client, "code_verifier" to verifier).json.getString("access_token")
        assertFalse("작업실" in text(tool(access, "list_pcs")))
        assertEquals(listOf(ai), AiState.of(book.serve("pc1", "/ai", "")).list.map { it.id }); assertEquals(0, AiState.of(book.serve("pc2", "/ai", "")).list.size)
        assertThrows(Refused::class.java) { book.serve("pc2", "/ai/cut", JSONObject().put("id", ai).toString()) }
        book.serve("pc2", "/ai/add", JSONObject().put("id", ai).toString()); assertTrue("작업실" in text(tool(access, "list_pcs")))
        phone.ask("/ai/cut", JSONObject().put("id", ai).toString()); assertEquals(401, rpc(access, "tools/list").code)
    }

    @Test fun chunkedBodyIsRead() {
        val body = "{\"redirect_uris\":[\"https://a.example/cb\"]}"
        val r = Socket("127.0.0.1", port).use { s ->
            s.getOutputStream().write("POST /register HTTP/1.1\r\nHost: phone.example.ts.net\r\nTransfer-Encoding: chunked\r\n\r\n5\r\n${body.take(5)}\r\n${(body.length - 5).toString(16)}\r\n${body.drop(5)}\r\n0\r\n\r\n".toByteArray())
            String(s.getInputStream().readBytes())
        }
        assertTrue(r, r.startsWith("HTTP/1.1 201"))
    }

    /** 집에 두는 폰만 새 열쇠를 아는 동안에도 집 안의 신호로 켜고, PC의 거절과 구별한다. */
    @Test fun staleRoomStillWakesAtHome() {
        val relay = RelayServer({ mapOf("pc" to "22".repeat(32)) }, 47951) { _, _, _ -> JSONObject().put("on", false) }; relay.start()
        try {
            val l = Link("127.0.0.1", 9, "d", "00".repeat(32), "pc", "PC", listOf("02fc00000001"), "11".repeat(32), "H", listOf("http://127.0.0.1:47951"))
            val client = Client(javax.net.SocketFactory.getDefault(), 500)
            val home = Remote(client, Lan({ listOf(java.net.InetAddress.getByName("127.0.0.1")) }), false, { l }, { })
            assertNull(home.status(true)); assertTrue((home.silent as Refused).far); assertFalse(home.wake())
            val out = Remote(null, null, false, { l }, { })
            assertTrue(assertThrows(Refused::class.java) { out.status(true) }.far); assertTrue(assertThrows(Refused::class.java) { out.wake() }.far)
        } finally { relay.stop() }
    }

    /** v1.0.2가 저장한 AI는 그대로 이어지고, 모르는 칸이 있어도 읽는다. */
    @Test fun oldBookIsRead() {
        val access = connect().getString("access_token")
        saved = JSONObject(saved!!).apply { getJSONArray("ais").objects().forEach { it.put("plans", true).put("wanted", 5) } }.toString()
        book = newBook(); val s = ai(); server.stop(); server = RelayServer({ mapOf("pc1" to room) }, port, s::serve) { pc, path, body -> book.serve(pc, path, body) }.apply { start() }
        assertTrue("거실 PC" in text(tool(access, "list_pcs")))
    }
}
