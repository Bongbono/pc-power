"""가짜 GitHub(이름이 바뀐 저장소)를 띄우고 업데이트 전체 과정을 확인한다. 인자: 지금 EXE, 새 EXE(9.9.9), 켜지지 않는 EXE, 지금 버전"""
import http.server, json, os, shutil, signal, subprocess, sys, tempfile, threading, time, urllib.request
now, new, tool = sys.argv[1:4]
HERE = os.path.dirname(os.path.abspath(__file__))
state = {"dir": None, "private": False}
class Hub(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self):
        me = self.headers["Host"]
        if self.path.startswith("/storage/"): return self.give(open(os.path.join(state["dir"], self.path[9:]), "rb").read())
        if state["private"]: self.send_response(404); self.end_headers(); return
        old, name = self.path.split("/")[1:]
        if old == "old-name": self.send_response(301); self.send_header("Location", f"http://{me}/new-name/{name}"); self.end_headers(); return
        if name.endswith(".exe"): self.send_response(302); self.send_header("Location", "http://localhost:%d/storage/%s" % (PORT, name)); self.end_headers(); return
        self.give(open(os.path.join(state["dir"], name), "rb").read())
    def give(self, b): self.send_response(200); self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)
hub = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Hub); PORT = hub.server_port
threading.Thread(target=hub.serve_forever, daemon=True).start()

def release(exe, version):
    d = tempfile.mkdtemp(); subprocess.run(["bash", HERE + "/../release.sh", exe, APK, version, d], check=True); return d
def running():
    try: return json.load(urllib.request.urlopen(urllib.request.Request("http://127.0.0.1:47110/local/version", method="POST", data=b"", headers={"X-PcPower-Local": "1"}), timeout=2))["version"]
    except (OSError, ValueError): return None
def until(f, seconds):
    end = time.time() + seconds
    while time.time() < end and not f(): time.sleep(.3)
    return f()
NOW = sys.argv[4]; APK = HERE + "/../android/app/build/outputs/apk/release/app-release.apk"
failed = False
def check(name, good, more=""):
    global failed; failed |= not good; print("PASS" if good else "FAIL", name, "" if good else more)

def play(folder, seconds, done, portable=False, seen=""):
    """설정 폴더를 새로 만들고 창을 숨긴 채 실행한다. done이 참이 되거나 시간이 지나면 끝낸다."""
    home = tempfile.mkdtemp(); at = home + ("/usb" if portable else ""); os.makedirs(at, exist_ok=True); exe = at + "/PcPower.exe"; shutil.copy(now, exe)
    if portable: open(at + "/portable.txt", "w").close()
    json.dump({"PcId": "abc", "Agreed": True, "NewestSeen": seen, "Name": "거실", "Room": "00" * 32, "Mode": "hibernate", "PlaceId": "p", "Place": "집", "Phones": [], "RelayAddresses": [], "TrayTold": True, "FirewallAsked": True}, open(home + "/config.json", "w"))
    env = dict(os.environ, PCPOWER_DIR=home, PCPOWER_DRYRUN="1", PCPOWER_UPDATE=f"http://127.0.0.1:1/x/ http://127.0.0.1:{PORT}/old-name/")
    state["dir"] = folder; state["home"] = home
    p = subprocess.Popen(["mono", exe, "--hidden"], env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
    log = lambda: open(home + "/log.txt").read() if os.path.exists(home + "/log.txt") else ""
    until(lambda: done(log()), seconds)
    result = running(), json.load(open(home + "/config.json")), log(), open(exe, "rb").read() == open(folder + "/PcPower.exe", "rb").read()
    os.killpg(p.pid, signal.SIGKILL); until(lambda: running() is None, 5)
    return result

good = release(new, "9.9.9")
v, c, log, files = play(good, 40, lambda l: running() == "9.9.9" and "업데이트함" in l)
check("스스로 새 버전으로 바뀜", v == "9.9.9", (v, log)); check("설정이 남아 있음", (c["Name"], c["Mode"], c["PcId"]) == ("거실", "hibernate", "abc"), c)
v, c, log, same = play(good, 40, lambda l: running() == "9.9.9" and "업데이트함" in l, True)
check("포터블도 있던 자리에서 새 버전으로 바뀜", v == "9.9.9" and same and c["Name"] == "거실", (v, log))
state["private"] = True
v, c, log, files = play(good, 8, lambda l: False)
check("저장소를 볼 수 없으면 그대로", v == NOW, (v, log)); state["private"] = False

bad = release(new, "9.9.9"); t = open(bad + "/update.txt").read(); open(bad + "/update.txt", "w").write(t.replace("9.9.9", "0.9.8"))
v, c, log, files = play(bad, 8, lambda l: False)
check("목록을 고치면 설치하지 않음", v == NOW and "서명이 맞지 않음" in log, (v, log))
bad = release(new, "9.9.9"); b = bytearray(open(bad + "/PcPower.exe", "rb").read()); b[5000] ^= 1; open(bad + "/PcPower.exe", "wb").write(b)
v, c, log, files = play(bad, 8, lambda l: False)
check("파일을 고치면 설치하지 않음", v == NOW and "파일이 목록과 다름" in log, (v, log))
v, c, log, files = play(release(now, "0.1.1"), 8, lambda l: False)
check("예전 버전으로 되돌리는 목록은 무시", v == NOW and "업데이트" not in log, (v, log))
v, c, log, files = play(good, 8, lambda l: False, seen="10.0.0")
check("전에 본 것보다 옛 목록이면 새 버전이어도 받지 않음", v == NOW and "옛 목록" in log and c["NewestSeen"] == "10.0.0", (v, log))
def spoil():  # 받아서 확인까지 마친 파일을 바꿔 넣기 직전에 고친다.
    f = lambda: state["home"] + "/update/PcPower-9.9.9.exe"
    while not os.path.exists(state["home"] + "/update/list.txt"): time.sleep(.002)
    with open(f(), "r+b") as x: x.seek(5000); x.write(b"??")
state["home"] = "/nonexistent"; threading.Thread(target=spoil, daemon=True).start()
v, c, log, files = play(good, 40, lambda l: "업데이트하지 않음" in l and running() == NOW)
check("받아 둔 파일을 누가 바꾸면 실행하지 않음", v == NOW and "업데이트하지 않음" in log and not os.path.exists(state["home"] + "/update/bad.txt"), (v, log))
v, c, log, files = play(release(tool, "9.9.9"), 60, lambda l: "되돌림" in l and running() == NOW)
check("켜지지 않는 새 버전은 되돌림", v == NOW and c["Name"] == "거실", (v, log))
sys.exit(failed)
