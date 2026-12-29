"""실행 중인 PcPower(PCPOWER_DRYRUN=1)에 잘못된 요청을 보내 확인한다. 인자: 설정 폴더"""
import hashlib, hmac, json, os, sys, time, urllib.request, urllib.error
from cryptography.hazmat.primitives.asymmetric import rsa, padding
from cryptography.hazmat.primitives import hashes
PRIV = rsa.generate_private_key(65537, 2048); PUB = PRIV.public_key().public_numbers().n
B = "http://127.0.0.1:47110"; folder = sys.argv[1]
def call(m, p, h=None, body=None):
    r = urllib.request.Request(B + p, method=m, headers=h or {}, data=body)
    try:
        with urllib.request.urlopen(r, timeout=5) as x: return x.status, json.load(x)
    except urllib.error.HTTPError as e: return e.code, json.load(e)
def sign(dev, key, m, p, t=None, b=""):
    t, n = str(t or int(time.time() * 1000)), os.urandom(12).hex()
    s = hmac.new(bytes.fromhex(key), f"{m}\n{p}\n{t}\n{n}\n{b}".encode(), hashlib.sha256).hexdigest()
    return {"X-Device": dev, "X-Time": t, "X-Nonce": n, "X-Sign": s}
ok = True
def check(name, got, want):
    global ok; good = got == want; ok &= good
    print("PASS" if good else f"FAIL got={got} want={want}", name)
sha = lambda t: hashlib.sha256(t if isinstance(t, bytes) else t.encode()).hexdigest()
LOCK = f"{PUB:0512x}"; SALT = "5a" * 32
def post_pair(path, o): return call("POST", path, body=json.dumps(o).encode())
def ask(phone, role="carry"):
    """폰처럼 지문을 먼저 보내고, 답을 받은 뒤 자물쇠를 밝힌다."""
    r = post_pair("/pair", {"phone": phone, "name": "테스트폰", "commit": sha(LOCK + "|" + SALT), "role": role})
    if r[0] == 200: post_pair("/pair/" + r[1]["request"], {"lock": LOCK, "salt": SALT})
    return r
def pair(phone, role="carry"):
    first = ask(phone, role)[1]; req = first["request"]
    open(os.path.join(folder, "click"), "w").write("allow-home" if role == "home" else "allow"); time.sleep(3)
    r = call("GET", "/pair/" + req)[1]
    return r, r["device"], PRIV.decrypt(bytes.fromhex(r["secret"]), padding.OAEP(padding.MGF1(hashes.SHA1()), hashes.SHA1(), None))[:32].hex()
def key_was_promised():
    first = ask("t0")[1]; open(os.path.join(folder, "click"), "w").write("allow"); time.sleep(3)
    with urllib.request.urlopen(B + "/pair/" + first["request"], timeout=5) as x: raw_, proof = x.read(), x.headers["X-Answer"]
    o = json.loads(raw_); key = PRIV.decrypt(bytes.fromhex(o["secret"]), padding.OAEP(padding.MGF1(hashes.SHA1()), hashes.SHA1(), None))[:32].hex()
    return first["promise"] == sha(f"{key}|{o['device']}|{o['id']}"), proof == hmac.new(bytes.fromhex(key), f"answer\n{first['request']}\n200\n{sha(raw_)}".encode(), hashlib.sha256).hexdigest()
if sys.argv[2:] == ["awake"]:  # 다른 프로그램이 절전을 막고 있으면 끈 척하지 않는다.
    r, d, k = pair("t1")
    st = lambda: call("GET", "/status", sign(d, k, "GET", "/status"))[1]
    check("처음에는 문제가 없음", st()["awake"], False)
    check("절전 요청", call("POST", "/do/sleep", sign(d, k, "POST", "/do/sleep"))[0], 200)
    time.sleep(14)  # 10초를 센 뒤, 폰이 듣기를 2.5초까지 기다렸다가 끈다.
    check("절전에 들어가지 못하면 폰에 알림", st()["awake"], True)
    sys.exit(0 if ok else 1)
if sys.argv[2:] == ["peers"]:  # 다른 장소의 PC를 이 PC의 창에서 켜고 끈다. 그곳의 집에 두는 폰은 흉내 낸다.
    import base64, http.server, threading
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    mac = lambda key, t: hmac.new(bytes.fromhex(key), t.encode(), hashlib.sha256).digest()
    secret = os.urandom(32).hex(); lock = AESGCM(mac(secret, "seal")); asked = []; pc = {"on": False, "mode": "sleep", "left": -1, "cable": ""}
    class Desk(http.server.BaseHTTPRequestHandler):
        def do_POST(self):
            raw = base64.b64decode(self.rfile.read(int(self.headers["Content-Length"]))); o = json.loads(lock.decrypt(raw[:12], raw[12:], b"to-relay"))
            if o["do"] not in ("/status", "/now"): asked.append(o["do"])
            if o["do"] == "/wake": pc["on"] = True
            if o["do"] == "/do/sleep": pc["on"] = False
            iv = os.urandom(12); out = base64.b64encode(iv + lock.encrypt(iv, json.dumps(dict(pc, re=o["id"], now=int(time.time() * 1000))).encode(), b"to-phone"))
            self.send_response(200); self.send_header("Content-Length", str(len(out))); self.end_headers(); self.wfile.write(out)
        def log_message(self, *a): pass
    desk = http.server.ThreadingHTTPServer(("127.0.0.1", 47999), Desk); threading.Thread(target=desk.serve_forever, daemon=True).start()
    r, d, k = pair("t1")
    def give(peers):
        salt = os.urandom(12).hex()
        b = json.dumps({"by": d, "salt": salt, "list": [dict(p, key=bytes(x ^ y for x, y in zip(bytes.fromhex(p["key"]), mac(k, f"peer\n{salt}\n{p['id']}"))).hex()) for p in peers]})
        return call("POST", "/peers", sign(d, k, "POST", "/peers", b=b), b.encode())[0]
    office = {"id": "o1", "kind": "pc", "name": "회사 PC", "at": 1, "placeId": "office", "place": {"name": "사무실", "at": 1}, "macs": [], "mode": "sleep", "relays": ["http://127.0.0.1:47999"], "key": secret, "cable": ""}
    check("같은 폰을 들고 다니는 다른 PC를 받음", give([office]), 200)
    shot = lambda n: os.system(f"import -window root {os.environ.get('OUT', '/tmp')}/win_peer{n}.png")
    press = lambda: os.system("xdotool mousemove 676 300 click 1")
    def wait(done, s=20):
        for _ in range(s * 4):
            if done(): return True
            time.sleep(.25)
        return False
    time.sleep(8); shot(1); press()
    check("창에서 켜기를 누르면 그곳의 폰이 켬", wait(lambda: asked == ["/wake"]), True)
    time.sleep(9); shot(2); press()
    check("켜진 PC는 창에서 끄기로 끔", wait(lambda: asked == ["/wake", "/do/sleep"]), True)
    time.sleep(9); shot(3)
    check("내 폰이 목록에서 뺀 PC는 사라짐", (give([]), [p for p in json.load(open(os.path.join(folder, "config.json")))["Peers"]]), (200, []))
    sys.exit(0 if ok else 1)
if sys.argv[2:] == ["guard"]:  # 같은 와이파이의 다른 기기가 연결을 방해하거나 깨진 글을 보낸다. 주소가 다른 기기는 127.0.0.x로 흉내 낸다.
    import http.client, socket
    def as_(who, m, p, body=b"", h=None):
        c = http.client.HTTPConnection("127.0.0.1", 47110, timeout=5, source_address=("127.0.0." + str(who), 0)); c.request(m, p, body, h or {}); r = c.getresponse(); t = r.read()
        try: return r.status, json.loads(t)
        except ValueError: return r.status, {}
    def knock(who, phone, role="carry", name="테스트폰"):
        r = as_(who, "POST", "/pair", json.dumps({"phone": phone, "name": name, "commit": sha(LOCK + "|" + SALT), "role": role}).encode())
        return (as_(who, "POST", "/pair/" + r[1]["request"], json.dumps({"lock": LOCK, "salt": SALT}).encode())[0], r[1]["request"]) if r[0] == 200 else r
    def click(what): open(os.path.join(folder, "click"), "w").write(what); time.sleep(3)
    def take(who, req):
        r = as_(who, "GET", "/pair/" + req)[1]
        return (r["device"], PRIV.decrypt(bytes.fromhex(r["secret"]), padding.OAEP(padding.MGF1(hashes.SHA1()), hashes.SHA1(), None))[:32].hex()) if "secret" in r else r
    mine = knock(2, "내폰")[1]; click("allow")
    bad = knock(9, "남의폰")  # 허용한 직후, 폰이 열쇠를 받아 가기 전
    got = take(2, mine); check("허용 직후 다른 기기가 요청해도 연결됨", type(got), tuple)
    check("다른 기기는 허용하기 전에 열쇠를 못 받음", take(9, bad[1]).get("waiting"), True)
    check("내 요청 이름표를 안다고 해도 두 번은 못 받음", take(9, mine).get("error"), "expired")
    click("deny"); check("거절한 기기는 바로 다시 묻지 못함", (take(9, bad[1]).get("error"), knock(9, "남의폰")[1].get("error")), ("denied", "busy"))
    codes = [as_(10, "POST", "/pair", json.dumps({"phone": "z", "name": "z", "commit": "00" * 32}).encode())[0] for _ in range(40)]
    check("쏟아지는 연결 요청은 1분에 여덟 번만 받음", (codes.count(200), codes.count(409)), (8, 32))
    home = knock(3, "집폰", "home"); click("allow-home"); home = take(3, home[1]); check("그 사이에도 다른 폰은 연결됨", type(home), tuple)
    for i in range(20, 90): as_(i, "POST", "/pair", json.dumps({"phone": "z", "name": "z", "commit": "00" * 32}).encode())
    check("여러 주소에서 쏟아져도 연결됨", knock(4, "셋째폰")[0], 200); click("deny")
    def send(who, path, body, m="POST"): return call(m, path, sign(*who, m, path, b=body.decode("latin-1")), body)
    junk = [b"", b"{", b"[]", b"null", b"3", b'"x"', b'{"by":3}', b'{"by":{"kind":[],"name":{}}}', b'{"list":3}', b'{"list":[null]}', b'{"name":{"at":"x"}}', b'{"id":1e999}', b"[" * 5000, b'{"a":' * 3000, b"x" * 60000]
    seen = set()
    for w in (got, home):
        for p in ("/names", "/ai", "/relay/on", "/peers", "/woke", "/diary", "/guest", "/mode/x", "/do/", "/sealed", "/gifts/got"):
            for b in junk:
                try: seen.add(send(w, p, b)[0])
                except ValueError: seen.add(200)
                except OSError: pass
    for b in junk:
        for p in ("/pair", "/pair/x", "/pair/" + "a" * 5000, "/sealed"):
            try: as_(30, "POST", p, b)
            except (OSError, http.client.HTTPException): pass
    for b in (b"\0" * 5000, b"GET", b"POST /do/sleep HTTP/1.1\r\nContent-Length: -5\r\n\r\n", b"POST / HTTP/1.1\r\nContent-Length: 99999999999\r\n\r\nx", b"A: b\r\n" * 3000):
        with socket.create_connection(("127.0.0.1", 47110), 5) as c:
            try: c.sendall(b); c.shutdown(1); c.settimeout(5); c.recv(100)
            except OSError: pass
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as u: [u.sendto(b, ("127.0.0.1", 47110)) for b in (b"", b"PCPOWER?" * 100, os.urandom(1400))]
    check("깨진 글을 보내도 오류를 내지 않음", {x for x in seen if x >= 500}, set())
    st = call("GET", "/status", sign(*got, "GET", "/status")); check("깨진 글을 받은 뒤에도 그대로 쓸 수 있음", (st[0], st[1]["mode"]), (200, "sleep"))
    check("집에 두는 폰의 http 주소는 쓰지 않음", (send(home, "/relay/on", b'["http://192.168.0.9:1","https://a.example"]')[0], json.load(open(os.path.join(folder, "config.json")))["RelayAddresses"]), (200, ["https://a.example"]))
    # 사용 이력
    check("연결하지 않은 기기는 이력을 못 봄", (call("POST", "/diary", body=b"")[0], call("POST", "/diary/clear", body=b"")[0], call("POST", "/woke", body=b"")[0]), (401, 401, 401))
    def diary(): return [(e["what"], e["kind"], e["name"], e["why"]) for e in send(got, "/diary", b"")[1]["list"]]
    send(got, "/diary/clear", b""); check("이력 지우기", diary(), [])
    lie = lambda kind, name: json.dumps({"by": {"kind": kind, "name": name}}).encode()
    send(got, "/woke", lie("ai", "Claude")); check("들고 다니는 폰은 자기 이름으로만 적힘", diary(), [("on", "phone", "테스트폰", "")])
    send(home, "/do/sleep", lie("ai", "Claude")); time.sleep(13); check("집에 두는 폰이 전한 AI의 일", diary()[-2:], [("sleep", "ai", "Claude", ""), ("on", "local", "", "")])  # 시험에서는 잠들지 않고 바로 깬 것으로 본다.
    send(home, "/woke", lie("phone", "엄마 폰")); check("집에 두는 폰을 거쳐 켬", diary()[-1], ("on", "phone", "엄마 폰", ""))
    send(got, "/do/shutdown", b""); click("cancel"); check("PC에서 취소", diary()[-1], ("shutdown", "phone", "테스트폰", "canceled"))
    log = open(os.path.join(folder, "log.txt"), encoding="utf-8").read()
    check("전원 명령은 한 번만", [l.split("실행: ")[1] for l in log.splitlines() if "실행: " in l], ["sleep"]); check("프로그램 오류 없음", "Exception" in log or "예상하지 못한" in log, False)
    sys.exit(0 if ok else 1)
raw = lambda p: urllib.request.urlopen(B + p, timeout=20).read()
check("안내 화면이 열려 있으면 앱을 받을 수 있음", raw("/app.apk")[:2], b"PK")
check("QR 페이지에 역할이 담김", b"role=home" in raw("/app?home") and b"role=carry" in raw("/app?carry"), True)
check("주소만 입력해도 앱을 받을 수 있고 역할은 앱에서 고름", b"/app.apk" in raw("/") and b"role=" not in raw("/"), True)
def found():
    import socket
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as u: u.settimeout(5); u.sendto(b"PCPOWER?", ("127.0.0.1", 47110)); return json.loads(u.recv(2048))["role"]
check("찾을 때 방금 연 QR 페이지의 역할을 알려 줌", (raw("/app?home") and found(), raw("/") and found(), raw("/app?carry") and found()), ("home", "home", "carry"))
check("서명 없는 요청 거절", call("POST", "/do/sleep")[1]["error"], "not_paired")
check("이름 없는 연결 요청 거절", call("POST", "/pair", body=b"{}")[0], 400)
check("숫자를 모르는 옛 앱의 연결 요청은 창을 띄우지 않음", post_pair("/pair", {"phone": "o", "name": "옛 폰", "lock": LOCK, "role": "carry"})[1]["error"], "old_app")
first = post_pair("/pair", {"phone": "x", "name": "남의 폰", "commit": "00" * 32, "role": "carry"})[1]
check("약속과 다른 자물쇠 거절", (post_pair("/pair/" + first["request"], {"lock": LOCK, "salt": SALT})[1]["error"], call("GET", "/pair/" + first["request"])[1]["error"]), ("bad_request", "expired"))
time.sleep(1); os.system("xdotool mousemove 400 100 click 1"); time.sleep(1)  # 옛 앱이라는 안내를 닫는다.
os.system("xdotool key Escape"); time.sleep(1)
req = ask("t1")[1]["request"]
open(os.path.join(folder, "click"), "w").write("deny"); time.sleep(3)
check("거절하면 열쇠를 안 줌", call("GET", "/pair/" + req)[1]["error"], "denied")
check("거절 직후 다시 묻지 않음", ask("t1")[1]["error"], "busy")
time.sleep(30)
check("미리 약속한 열쇠를 주고 결과에 서명함", key_was_promised(), (True, True))
r, d, k = pair("t1")
check("응답에 열쇠가 그대로 드러나지 않음", "key" in r or "room" in r, False)
check("상태", call("GET", "/status", sign(d, k, "GET", "/status"))[1]["mode"], "sleep")
h = sign(d, k, "POST", "/do/sleep")
check("절전", call("POST", "/do/sleep", h)[0], 200)
st = call("GET", "/status", sign(d, k, "GET", "/status"))[1]
check("이름이 상태에 담김", (st["me"]["name"], st["place"]["name"], st["home"]), ("테스트폰", "우리 집", None))
def names(o): b = json.dumps(o); return call("POST", "/names", sign(d, k, "POST", "/names", b=b), b.encode())[0]
check("이름 바꾸기", (names({"pc": {"name": " 거실\n PC ", "at": 5}}), call("GET", "/status", sign(d, k, "GET", "/status"))[1]["pc"]["name"]), (200, "거실 PC"))
check("예전 이름은 무시", (names({"pc": {"name": "옛날", "at": 4}, "place": {"name": "", "at": 9}}), json.load(open(os.path.join(folder, "config.json")))["Name"], json.load(open(os.path.join(folder, "config.json")))["Place"]), (200, "거실 PC", "우리 집"))
check("엉뚱한 이름 글 거절", names([1]), 400)
check("연결된 폰은 새 앱을 받을 수 있음", urllib.request.urlopen(urllib.request.Request(B + "/update.apk", headers=sign(d, k, "GET", "/update.apk")), timeout=20).read()[:2], b"PK")
check("연결하지 않은 폰은 새 앱을 받을 수 없음", call("GET", "/update.apk")[0], 401)
check("서명 없는 이름 바꾸기 거절", call("POST", "/names", body=b"{}")[0], 401)
check("같은 요청 되풀이 거절", call("POST", "/do/sleep", h)[1]["error"], "replayed")
check("서명을 다른 명령에 쓰면 거절", call("POST", "/do/shutdown", sign(d, k, "POST", "/do/sleep"))[1]["error"], "bad_signature")
check("시계가 틀리면 거절", call("GET", "/status", sign(d, k, "GET", "/status", t=int(time.time()*1000) - 600000))[1]["error"], "clock")
check("다른 키 거절", call("GET", "/status", sign(d, "00" * 32, "GET", "/status"))[1]["error"], "bad_signature")
check("내용을 바꾼 요청 거절", call("POST", "/relay/on", sign(d, k, "POST", "/relay/on", b='["https://a"]'), b'["https://evil"]')[1]["error"], "bad_signature")
check("없는 명령", call("POST", "/do/format", sign(d, k, "POST", "/do/format"))[0], 404)
check("웹페이지의 종료 요청 거절", call("POST", "/local/quit")[0], 401)
check("다른 이름으로 닿은 웹페이지의 종료 요청 거절", call("POST", "/local/quit", {"X-PcPower-Local": "1", "Host": "evil.example:47110"})[0], 401)
check("웹페이지가 보낸 연결 요청 거절", call("POST", "/pair", {"Origin": "https://evil.example"}, b"{}")[0], 403)
def answer(headers):
    q = urllib.request.Request("http://127.0.0.1:47110/status", headers=headers)
    try: x = urllib.request.urlopen(q)
    except urllib.error.HTTPError as e: x = e
    body = x.read(); return x.headers["X-Answer"] == hmac.new(bytes.fromhex(k), f"answer\n{q.get_header('X-nonce')}\n{x.status}\n{sha(body)}".encode(), hashlib.sha256).hexdigest(), json.loads(body).get("error"), x.headers["X-Answer"] is None
check("답과 시계 오류에 서명함", (answer(sign(d, k, "GET", "/status")), answer(sign(d, k, "GET", "/status", t=int(time.time()*1000) - 600000))[:2]), ((True, None, False), (True, "clock")))
check("서명이 틀린 요청의 답에는 서명하지 않음", answer(sign(d, "00" * 32, "GET", "/status"))[1:], ("bad_signature", True))
# 연결된 AI: 집에 두는 폰만 알려 줄 수 있고, AI의 이름을 보여 준다.
H = pair("t2", "home")[1:]
def post(who, path, o): b = json.dumps(o); return call("POST", path, sign(*who, "POST", path, b=b), b.encode())
def ai(i, name): return {"id": i, "name": name, "old": False, "seen": 1, "did": [{"pc": "x", "name": "x", "on": True, "at": 2}]}
listed = {"url": "https://a.example/mcp", "list": [ai("a1", "Claude"), ai("a2", "ChatGPT")], "asks": []}
check("들고 다니는 폰은 AI 목록을 바꿀 수 없음", post((d, k), "/ai", listed)[0], 404)
check("AI 목록을 받음", (post(H, "/ai", listed)[1], [a["Name"] for a in json.load(open(os.path.join(folder, "config.json")))["Ais"]]), ({"ok": True, "open": False, "orders": []}, ["Claude", "ChatGPT"]))
check("엉뚱한 AI 목록 거절", (post(H, "/ai", {"url": 3})[0], post(H, "/ai", {"url": "javascript:x", "list": []})[0], post(H, "/ai", [1])[0]), (400, 400, 400))
check("켜져 있는 동안의 상태에 점검 결과가 담김", {"facts", "stuck", "awake"} <= set(call("GET", "/status", sign(*H, "GET", "/status"))[1]), True)
time.sleep(12)  # 앞의 절전 안내가 끝나기를 기다린다.
check("AI가 끄기", post(H, "/do/sleep", {"ai": {"id": "a1", "name": "Claude"}})[0], 200)
time.sleep(2); os.system(f"import -window root {os.environ.get('OUT', '/tmp')}/win_ai.png")
time.sleep(13)
# PC에서 연결을 끊으면(관리, 연결 끊기, 확인) 폰이 아직 몰라도 바로 막고, 폰에는 끊으라고 알린다.
os.system("xdotool mousemove 746 300 mousedown 1 mousemove 746 400 mousemove 746 560 mouseup 1; sleep 1")  # AI 목록은 아래에 있다.
for x, y in ((676, 400), (300, 434), (363, 376)): os.system(f"xdotool mousemove {x} {y} click 1; sleep 1.5; import -window root {os.environ.get('OUT', '/tmp')}/win_cut{x}.png")
check("PC에서 끊은 AI는 바로 막음", post(H, "/do/sleep", {"ai": {"id": "a1", "name": "Claude"}})[1].get("error"), "ai_cut")
check("폰에 끊으라고 알림", post(H, "/ai", listed)[1]["orders"], [{"id": "a1", "name": "", "cut": True}])
listed["list"] = listed["list"][1:]
check("폰이 끊으면 할 일이 없어짐", post(H, "/ai", listed)[1]["orders"], [])
log = open(os.path.join(folder, "log.txt"), encoding="utf-8").read()
check("실행은 요청한 만큼만", [l.split("실행: ")[1] for l in log.splitlines() if "실행: " in l], ["sleep", "sleep"])
sys.exit(0 if ok else 1)
