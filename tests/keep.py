"""옛 EXE로 연결해 둔 것이 새 EXE에서 그대로 이어지는지 본다. 인자: 옛EXE 새EXE. DISPLAY에 Xvfb가 떠 있어야 한다."""
import json, os, shutil, subprocess, sys, tempfile, time
old, new = sys.argv[1:3]; folder = tempfile.mkdtemp(); os.environ.update(PCPOWER_DIR=folder, PCPOWER_DRYRUN="1", LANG="ko_KR.UTF-8")
exe = os.path.join(folder, "PcPower.exe"); conf = os.path.join(folder, "config.json")
json.dump({"Guided": True, "Agreed": True, "FirewallAsked": True, "TrayTold": True}, open(conf, "w"))
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "test_server.py"), encoding="utf-8").read(); sys.argv = ["x", folder]
exec(src[:src.index("def key_was_promised")])
def run(e):
    shutil.copy(e, exe); p = subprocess.Popen(["mono", exe], stderr=subprocess.DEVNULL)
    for _ in range(80):
        try: call("GET", "/status"); break
        except OSError: time.sleep(.25)
    time.sleep(2); return p
def click(x, y): time.sleep(1); os.system(f"xdotool mousemove {x} {y} click 1"); time.sleep(2)
def got(req):
    r = call("GET", "/pair/" + req)[1]; return r["device"], PRIV.decrypt(bytes.fromhex(r["secret"]), padding.OAEP(padding.MGF1(hashes.SHA1()), hashes.SHA1(), None))[:32].hex()
def post(who, path, o): b = json.dumps(o); return call("POST", path, sign(*who, "POST", path, b=b), b.encode())
p = run(old)
q = ask("t1")[1]["request"]; click(314, 461); a = got(q)
q = ask("t2", "home")[1]["request"]; click(314, 492); h = got(q)
ais = {"url": "https://a.example/mcp", "list": [{"id": "a1", "name": "Claude", "old": False, "seen": 1, "did": []}], "asks": []}
check("옛 버전에서 준비", (post(h, "/ai", ais)[0], post(h, "/relay/on", ["https://a.example"])[0], call("POST", "/mode/hibernate", sign(*a, "POST", "/mode/hibernate"))[0]), (200, 200, 200))
was = json.load(open(conf)); before = call("GET", "/status", sign(*a, "GET", "/status"))[1]; p.kill(); p.wait()
p = run(new); now = call("GET", "/status", sign(*a, "GET", "/status"))
check("새 버전으로 바뀜", (before.get("app"), now[1].get("app")), (os.environ.get("WAS", "1.0.2"), "1.1.0"))
check("연결과 끄기 방식이 그대로", (now[0], now[1]["mode"], now[1]["pc"], call("GET", "/status", sign(*h, "GET", "/status"))[0]), (200, before["mode"], before["pc"], 200))
c = json.load(open(conf)); check("집에 두는 폰의 주소와 AI가 그대로", (c["RelayAddresses"], [x["Name"] for x in c["Ais"]]), (["https://a.example"], ["Claude"]))
check("열쇠는 잠겨 있음", a[1] in open(conf).read() or h[1] in open(conf).read(), False)
check("끄기", call("POST", "/do/sleep", sign(*a, "POST", "/do/sleep"))[0], 200); time.sleep(13)
check("AI로 끄기", post(h, "/do/sleep", {"ai": {"id": "a1", "name": "Claude"}})[0], 200); time.sleep(13)
check("옛 폰이 시킨 일도 이력에 이름이 적힘", [(e["what"], e["kind"], e["name"]) for e in call("POST", "/diary", sign(*a, "POST", "/diary"), b"")[1]["list"] if e["what"] == "sleep"], [("sleep", "phone", "테스트폰"), ("sleep", "ai", "Claude")])
p.kill(); sys.exit(0 if ok else 1)
