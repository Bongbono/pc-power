package app.pcpower.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64

/**
 * AI가 PC를 켜고 끄게 해 주는 원격 MCP 서버. 연결은 OAuth 2.1(PKCE)로 하고, 폰에서 허용해야 열쇠를 준다.
 * MCP 2026-07-28과, initialize로 시작하는 그 전 버전들을 함께 받는다.
 * text는 (언어, 한국어 글)을 그 언어의 글로 바꾼다.
 */
class AiServer(
    private val book: AiBook,
    private val url: () -> String?,
    private val version: String,
    private val pcs: () -> List<Link>,
    private val remote: (String) -> Remote,
    /** 이 AI가 다룰 수 있는 다른 장소의 PC들. 그곳의 집에 두는 폰을 거친다. */
    private val others: (Ai) -> List<Peer> = { emptyList() },
    /** 이 집의 PC에 켜기 신호를 보낸다. */
    private val wake: (String, By) -> Unit = { pc, _ -> remote(pc).wake() },
    private val text: (String, String) -> String = { _, t -> t },
) {
    /** 맡을 주소가 아니면 null */
    fun serve(m: Message): Reply? {
        val here = url() ?: return null
        val root = here.removeSuffix("/mcp")
        val method = m.first.getOrNull(0) ?: return null
        val target = m.first.getOrNull(1) ?: return null
        val path = target.substringBefore('?')
        if (path !in PATHS) return null
        // 이 주소로 온 요청만 받는다. 웹페이지가 다른 이름으로 이 폰에 닿는 장난을 막는다.
        if (m.header("host")?.removeSuffix(":443") != root.removePrefix("https://")) return Reply(421, "")
        m.header("origin")?.let { if (!it.startsWith("https://") && !LOOPBACK.matches(it)) return Reply(403, "") }
        fun only(vararg ok: String, run: () -> Reply) = if (method in ok) run() else Reply(405, "", headers = mapOf("Allow" to ok.joinToString()))
        return try {
            when (path) {
                "/mcp" -> only("POST") { mcp(m, root) }
                "/.well-known/oauth-protected-resource", "/.well-known/oauth-protected-resource/mcp" -> only("GET") { json(resource(root)) }
                "/.well-known/oauth-authorization-server", "/.well-known/openid-configuration" -> only("GET") { json(issuer(root)) }
                "/register" -> only("POST") { register(m) }
                "/authorize" -> only("GET") { authorize(m, form(target.substringAfter('?', "")), root) }
                "/authorize/wait" -> only("GET") { waiting(form(target.substringAfter('?', ""))["id"].orEmpty(), root) }
                "/token" -> only("POST") { token(m, here) }
                else -> only("POST") { form(m.body)["token"]?.let(book::revoke); json(JSONObject()) }
            }
        } catch (e: JSONException) { fail("invalid_request") } catch (e: IllegalArgumentException) { fail("invalid_request") }
    }

    private fun json(o: JSONObject, code: Int = 200) = Reply(code, o.toString(), "application/json", mapOf("Cache-Control" to "no-store"))
    private fun fail(error: String, code: Int = 400) = json(JSONObject().put("error", error), code)
    private fun form(t: String): Map<String, String> = t.split('&').filter { '=' in it }.associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }

    // ---- 연결(OAuth) ----

    private fun resource(root: String) = JSONObject().put("resource", "$root/mcp").put("authorization_servers", JSONArray(listOf(root)))
        .put("scopes_supported", JSONArray(listOf(SCOPE))).put("bearer_methods_supported", JSONArray(listOf("header"))).put("resource_name", NAME)

    private fun issuer(root: String) = JSONObject().put("issuer", root).put("authorization_endpoint", "$root/authorize").put("token_endpoint", "$root/token")
        .put("registration_endpoint", "$root/register").put("revocation_endpoint", "$root/revoke").put("scopes_supported", JSONArray(listOf(SCOPE)))
        .put("response_types_supported", JSONArray(listOf("code"))).put("response_modes_supported", JSONArray(listOf("query")))
        .put("grant_types_supported", JSONArray(listOf("authorization_code", "refresh_token"))).put("code_challenge_methods_supported", JSONArray(listOf("S256")))
        .put("token_endpoint_auth_methods_supported", JSONArray(listOf("none", "client_secret_post")))
        .put("revocation_endpoint_auth_methods_supported", JSONArray(listOf("none", "client_secret_post")))
        .put("authorization_response_iss_parameter_supported", true)

    /** 돌아갈 주소는 https이거나, 이 요청을 연 컴퓨터 자신이어야 한다. */
    private fun safe(redirect: String) = try {
        val u = URI(redirect)
        u.fragment == null && u.userInfo == null && !u.host.isNullOrEmpty() && (u.scheme == "https" || u.scheme == "http" && u.host in LOCAL)
    } catch (e: URISyntaxException) { false }

    private fun register(m: Message): Reply {
        val o = JSONObject(m.body)
        val redirects = o.optJSONArray("redirect_uris")?.strings().orEmpty()
        if (redirects.isEmpty() || redirects.size > 8 || redirects.any { it.length > 300 || !safe(it) }) return fail("invalid_redirect_uri")
        val c = book.register(AiBook.clean(o.optString("client_name")), redirects)
        val withSecret = o.optString("token_endpoint_auth_method") == "client_secret_post"
        return json(JSONObject().put("client_id", c.id).put("client_id_issued_at", System.currentTimeMillis() / 1000).put("client_name", c.name).put("redirect_uris", JSONArray(redirects))
            .put("grant_types", JSONArray(listOf("authorization_code", "refresh_token"))).put("response_types", JSONArray(listOf("code"))).put("scope", SCOPE)
            .put("token_endpoint_auth_method", if (withSecret) "client_secret_post" else "none")
            .apply { if (withSecret) put("client_secret", book.secretOf(c.id)).put("client_secret_expires_at", 0) }, 201)
    }

    /** 컴퓨터에서 도는 AI는 연결할 때마다 다른 포트를 쓴다. */
    private fun allowed(client: AiBook.Client, redirect: String) = redirect in client.redirects || safe(redirect) && URI(redirect).let { r ->
        r.scheme == "http" && client.redirects.any { URI(it).let { c -> c.scheme == "http" && c.host == r.host && c.path == r.path && c.query == r.query } }
    }

    private fun back(redirect: String, root: String, state: String, vararg more: Pair<String, String>): String {
        val all = more.toList() + ("iss" to root) + (if (state.isEmpty()) emptyList() else listOf("state" to state))
        return redirect + (if ('?' in redirect) "&" else "?") + all.joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8") }
    }

    private fun authorize(m: Message, q: Map<String, String>, root: String): Reply {
        val lang = if (m.header("accept-language").orEmpty().trim().startsWith("ko", true)) "ko" else "en"
        fun t(s: String) = html(text(lang, s))
        val client = q["client_id"]?.let(book::client); val redirect = q["redirect_uri"] ?: client?.redirects?.singleOrNull()
        if (client == null || redirect == null || !allowed(client, redirect)) return page(400, lang, "<h1>${t("연결할 수 없어요")}</h1><p>${t("AI에서 연결을 지우고 처음부터 다시 해 주세요.")}</p>")
        val state = q["state"].orEmpty()
        fun refuse(error: String) = Reply(302, "", headers = mapOf("Location" to back(redirect, root, state, "error" to error), "Cache-Control" to "no-store"))
        if (q["response_type"] != "code") return refuse("unsupported_response_type")
        if (q["code_challenge_method"] != "S256" || q["code_challenge"]?.length != 43) return refuse("invalid_request")
        if (q["resource"]?.removeSuffix("/")?.let { it != "$root/mcp" && it != root } == true) return refuse("invalid_target")
        val p = book.ask(client, redirect, state, q["code_challenge"]!!) ?: return page(429, lang, "<h1>${t("연결할 수 없어요")}</h1><p>${t("잠시 뒤 다시 시도해 주세요.")}</p>")
        val nonce = Crypto.randomHex(16)
        return page(200, lang, "<main id=a><h1>${t("폰에서 허용해 주세요")}</h1><p>${t("폰에서 WakeRidge 앱을 열고, 이 숫자를 적은 뒤 허용을 누르세요.")}</p><b>${p.number}</b>" +
            "<p class=s>${t("앱이 숫자를 묻지 않으면 앱의 설정에서 'AI 연결'을 누르세요.")}</p></main>" +
            "<main id=b hidden><h1>${t("연결하지 못했어요")}</h1><p>${t("AI에서 처음부터 다시 해 주세요.")}</p></main>" +
            "<script nonce=$nonce>(function f(){fetch('/authorize/wait?id=${p.id}').then(r=>r.json()).then(o=>{if(o.go)location.replace(o.go);else if(o.gone){a.hidden=true;b.hidden=false}else setTimeout(f,1500)},()=>setTimeout(f,3000))})()</script>", nonce)
    }

    private fun waiting(id: String, root: String): Reply {
        val p = book.find(id) ?: return json(JSONObject().put("gone", true))
        val go = if (p.denied) back(p.redirect, root, p.state, "error" to "access_denied") else p.code?.let { back(p.redirect, root, p.state, "code" to it) }
        return json(JSONObject().put("go", go))
    }

    private fun html(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace("'", "&#39;")
    private fun page(code: Int, lang: String, body: String, nonce: String = "") = Reply(code, "<!doctype html><html lang=$lang><meta charset=utf-8><meta name=viewport content=\"width=device-width\"><meta name=color-scheme content=\"light dark\"><title>PC</title><style>" +
        ":root{--back:#f7f5fb;--ink:#211b3d;--sub:#6d6787;--accent:#6a4bc4}@media(prefers-color-scheme:dark){:root{--back:#18181b;--ink:#f2f2f4;--sub:#a3a3ab;--accent:#ffb48a}}" +
        "body{font:18px/1.5 Pretendard,sans-serif;margin:0;padding:14vh 24px 24px;text-align:center;word-break:keep-all;color:var(--ink);background:var(--back)}h1{font-size:28px;margin:0 0 12px}p{margin:0 auto;max-width:420px}" +
        "b{display:block;font-size:88px;line-height:1.2;margin:32px 0;color:var(--accent);letter-spacing:4px}.s{font-size:15px;color:var(--sub)}</style><body>$body</body></html>", "text/html; charset=utf-8",
        mapOf("Cache-Control" to "no-store", "Referrer-Policy" to "no-referrer", "X-Content-Type-Options" to "nosniff",
            "Content-Security-Policy" to "default-src 'none'; style-src 'unsafe-inline'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'" + if (nonce.isEmpty()) "" else "; script-src 'nonce-$nonce'"))

    private fun token(m: Message, here: String): Reply {
        val q = form(m.body)
        val client = q["client_id"]?.let(book::client) ?: return fail("invalid_client", 401)
        q["client_secret"]?.let { if (!AiBook.same(it, book.secretOf(client.id))) return fail("invalid_client", 401) }
        if (q["resource"]?.removeSuffix("/")?.let { it != here && it != here.removeSuffix("/mcp") } == true) return fail("invalid_target")
        val got = when (q["grant_type"]) {
            "authorization_code" -> book.exchange(q["code"].orEmpty()) { p ->
                val proof = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(q["code_verifier"].orEmpty().toByteArray()))
                p.client.id == client.id && (q["redirect_uri"] ?: p.redirect) == p.redirect && AiBook.same(proof, p.challenge)
            }
            "refresh_token" -> book.renew(q["refresh_token"].orEmpty(), client.id)
            else -> return fail("unsupported_grant_type")
        } ?: return fail("invalid_grant")
        return json(JSONObject().put("access_token", got.first).put("token_type", "Bearer").put("expires_in", AiBook.HOUR / 1000).put("refresh_token", got.second).put("scope", SCOPE))
    }

    // ---- MCP ----

    private fun mcp(m: Message, root: String): Reply {
        val bearer = m.header("authorization")?.takeIf { it.startsWith("Bearer ", true) }?.drop(7)?.trim()
        val ai = bearer?.let(book::who) ?: return Reply(401, JSONObject().put("error", if (bearer == null) "unauthorized" else "invalid_token").toString(), headers = mapOf("Cache-Control" to "no-store",
            "WWW-Authenticate" to "Bearer " + (if (bearer == null) "" else "error=\"invalid_token\", ") + "resource_metadata=\"$root/.well-known/oauth-protected-resource/mcp\", scope=\"$SCOPE\""))
        val q = try { JSONObject(m.body) } catch (e: JSONException) { return error(null, -32700, "Parse error") }
        val id = q.opt("id"); val method = q.optString("method")
        if (method.isEmpty()) return if (q.has("result") || q.has("error")) Reply(202, "") else error(id, -32600, "Invalid Request")
        if (id == null) return Reply(202, "")
        val params = q.optJSONObject("params") ?: JSONObject()
        val said = params.optJSONObject("_meta")?.optString(META + "protocolVersion").orEmpty(); val header = m.header("mcp-protocol-version").orEmpty()
        val modern = said.isNotEmpty() || header.isNotEmpty() && header !in LEGACY && method != "initialize"
        if (modern) {
            if (said != header) return error(id, -32020, "Header mismatch: MCP-Protocol-Version header value '$header' does not match body value '$said'")
            if (said != LATEST) return error(id, -32022, "Unsupported protocol version", data = JSONObject().put("supported", JSONArray(listOf(LATEST) + LEGACY)).put("requested", said))
            if (m.header("mcp-method") != method) return error(id, -32020, "Header mismatch: Mcp-Method header value does not match body value '$method'")
            if (method == "tools/call" && plain(m.header("mcp-name")) != params.optString("name")) return error(id, -32020, "Header mismatch: Mcp-Name header value does not match body value")
        }
        val r = when {
            method == "initialize" && !modern -> JSONObject().put("protocolVersion", params.optString("protocolVersion").takeIf { it in LEGACY } ?: LEGACY[0])
                .put("capabilities", JSONObject().put("tools", JSONObject())).put("serverInfo", me()).put("instructions", HELP)
            method == "ping" && !modern -> JSONObject()
            method == "server/discover" -> JSONObject().put("supportedVersions", JSONArray(listOf(LATEST) + LEGACY)).put("capabilities", JSONObject().put("tools", JSONObject())).put("instructions", HELP).put("ttlMs", AiBook.HOUR).put("cacheScope", "private")
            method == "tools/list" -> JSONObject().put("tools", tools()).apply { if (modern) put("ttlMs", AiBook.HOUR).put("cacheScope", "private") }
            method == "tools/call" -> {
                val name = params.optString("name")
                if (name !in TOOLS) return error(id, -32602, "Unknown tool: ${name.take(100)}", if (modern) 400 else 200)
                if (book.busy(ai.id)) said("Too many requests. Wait a minute and try again.", true) else call(ai, name, params.optJSONObject("arguments")?.optString("pc").orEmpty())
            }
            else -> return error(id, -32601, "Method not found", if (modern) 404 else 200)
        }
        if (modern) r.put("resultType", "complete").put("_meta", JSONObject().put(META + "serverInfo", me()))
        return json(JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", r))
    }

    private fun plain(h: String?) = if (h != null && h.startsWith("=?base64?") && h.endsWith("?=")) String(Base64.getDecoder().decode(h.drop(9).dropLast(2))) else h
    private fun me() = JSONObject().put("name", "wakeridge").put("title", NAME).put("version", version)
    private fun error(id: Any?, code: Int, message: String, http: Int = 400, data: JSONObject? = null) =
        json(JSONObject().put("jsonrpc", "2.0").put("id", id ?: JSONObject.NULL).put("error", JSONObject().put("code", code).put("message", message).put("data", data)), http)

    private fun tools(): JSONArray {
        fun tool(name: String, title: String, about: String, reads: Boolean, stops: Boolean, takesPc: Boolean) = JSONObject().put("name", name).put("title", title).put("description", about)
            .put("inputSchema", JSONObject().put("type", "object").put("additionalProperties", false).apply {
                if (takesPc) put("properties", JSONObject().put("pc", JSONObject().put("type", "string").put("description", "Name or id of the PC from list_pcs. May be omitted when there is only one PC.")))
            })
            .put("annotations", JSONObject().put("title", title).put("readOnlyHint", reads).put("destructiveHint", stops).put("idempotentHint", true).put("openWorldHint", false))
            .put("_meta", JSONObject().put("securitySchemes", JSONArray(listOf(JSONObject().put("type", "oauth2").put("scopes", JSONArray(listOf(SCOPE)))))))
        return JSONArray(listOf(
            tool("list_pcs", "Check PCs", "Lists the user's PCs with whether each one is on or off right now, and what turning it off will do (sleep, hibernate or shut down).", true, false, false),
            tool("turn_on", "Turn on a PC", "Wakes up a PC that is asleep, hibernating or shut down. It usually takes under a minute. Check the result with list_pcs.", false, false, true),
            tool("turn_off", "Turn off a PC", "Puts a PC to sleep, hibernates it or shuts it down, whichever the user has chosen. Only use it when the user asks. The PC shows a 10 second countdown that someone at the PC can cancel.", false, true, true),
        ))
    }

    private fun said(t: String, failed: Boolean = false) = JSONObject().put("content", JSONArray(listOf(JSONObject().put("type", "text").put("text", t)))).put("isError", failed)

    /** AI가 다루는 PC 한 대. 이 집의 PC는 바로, 다른 장소의 PC는 그곳의 집에 두는 폰을 거쳐 다룬다. */
    private abstract class Target(val id: String, val name: String, val place: String, val mode: Mode) {
        /** 켜져 있으면 끄기 방식, 꺼져 있거나 닿지 않으면 null */
        abstract fun look(): Mode?
        abstract fun wake(by: By)
        abstract fun off(mode: Mode, body: String)
    }

    private fun near(l: Link) = object : Target(l.id, l.name, l.place.name, l.mode) {
        override fun look(): Mode? = try { remote(id).direct()?.let { Mode.of(it.optString("mode")) ?: mode } } catch (e: IOException) { null }
        override fun wake(by: By) { wake(id, by) }
        override fun off(mode: Mode, body: String) { if (!remote(id).sendDirect("/do/${mode.id}", body)) throw IOException() }
    }

    private fun far(p: Peer) = object : Target(p.id, p.name, p.place.name, p.mode) {
        private fun ask(path: String, body: String = "", until: Long = 0) = RelayClient(p.relays, p.key).ask(path, body, until)
        override fun look(): Mode? = ask("/status").let { if (it.optBoolean("on")) Mode.of(it.optString("mode")) ?: mode else null }
        override fun wake(by: By) { ask("/wake", by.body()) }
        override fun off(mode: Mode, body: String) { ask("/do/${mode.id}", body, System.currentTimeMillis() + 15_000) }
    }

    private fun call(ai: Ai, tool: String, wanted: String): JSONObject {
        val here = pcs(); val near = here.filter { ai.covers(it.id) }
        val mine = near.map(::near) + others(ai).filter { p -> here.none { it.id == p.id } }.map(::far)
        if (mine.isEmpty()) return said("No PC is connected.", true)
        fun q(s: String) = JSONObject.quote(s)
        if (tool == "list_pcs") {
            book.saw(ai.id)
            return said(mine.parallelStream().map { pc ->
                val status = try { if (pc.look() != null) "on" else "off" } catch (e: Refused) { "unknown (the home phone must be connected to this PC again)" } catch (e: IOException) { "unknown (the home phone at this place does not respond)" }
                "name: ${q(pc.name)}, place: ${q(pc.place)}, id: ${pc.id}, status: $status, turning off means: ${word(pc.mode)}"
            }.toList().joinToString("\n") + "\n\"off\" means the PC does not respond. It can be asleep, shut down or disconnected.")
        }
        val pc = if (wanted.isEmpty()) mine.singleOrNull() else mine.find { it.id == wanted } ?: mine.filter { it.name.trim().equals(wanted.trim(), true) }.singleOrNull()
        pc ?: return said((if (wanted.isEmpty()) "There are several PCs. Say which one." else "No single PC matches ${q(wanted.take(60))}.") + " PCs: " + mine.joinToString { "${q(it.name)} at ${q(it.place)} (id ${it.id})" }, true)
        val now = try { pc.look() } catch (e: Refused) { return said("This PC does not accept the home phone any more. The user must connect it again in the app.", true) } catch (e: IOException) { return said("The home phone at ${q(pc.place)} does not respond, so ${q(pc.name)} cannot be reached.", true) }
        if (tool == "turn_on") {
            if (now != null) return said("${q(pc.name)} is already on.")
            try { pc.wake(By("ai", ai.name)) } catch (e: IOException) { return said("The home phone could not send the wake signal. It may not be on the home Wi-Fi.", true) } catch (e: Refused) { return said("The home phone could not send the wake signal. It may not be on the home Wi-Fi.", true) }
            book.did(ai.id, pc.id, pc.name, true)
            return said("Sent the wake signal to ${q(pc.name)}. It usually takes under a minute. Check with list_pcs whether it is on.")
        }
        val mode = now ?: return said("${q(pc.name)} is already off, or its program is not running.")
        try { pc.off(mode, JSONObject().put("ai", JSONObject().put("id", ai.id).put("name", ai.name)).toString()) }
        catch (e: IOException) { return said("${q(pc.name)} did not respond.", true) }
        catch (e: Refused) { return said(if (e.reason == "ai_cut") "The user has disconnected this AI on the PC." else if (e.reason == "pc_unreachable") "${q(pc.name)} did not respond." else "The PC refused: ${e.reason}", true) }
        book.did(ai.id, pc.id, pc.name, false)
        return said("${q(pc.name)} will ${word(mode)} in 10 seconds unless someone at the PC cancels.")
    }

    private fun word(m: Mode) = when (m) { Mode.SLEEP -> "sleep"; Mode.HIBERNATE -> "hibernate"; Mode.SHUTDOWN -> "shut down" }

    private companion object {
        const val NAME = "WakeRidge"
        const val SCOPE = "pc"
        const val META = "io.modelcontextprotocol/"
        const val LATEST = "2026-07-28"
        val LEGACY = listOf("2025-11-25", "2025-06-18", "2025-03-26")
        const val HELP = "Turns the user's own PCs on and off and tells whether they are on. Do not turn a PC on or off unless the user asks. It cannot do anything else on the PC."
        val TOOLS = setOf("list_pcs", "turn_on", "turn_off")
        val LOCAL = setOf("localhost", "127.0.0.1", "[::1]")
        val LOOPBACK = Regex("http://(localhost|127\\.0\\.0\\.1|\\[::1])(:\\d+)?")
        val PATHS = setOf("/mcp", "/register", "/authorize", "/authorize/wait", "/token", "/revoke", "/.well-known/oauth-protected-resource", "/.well-known/oauth-protected-resource/mcp",
            "/.well-known/oauth-authorization-server", "/.well-known/openid-configuration")
    }
}
