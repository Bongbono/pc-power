using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using System.Web.Script.Serialization;
using static PcPower.Words;

namespace PcPower
{
    /// 휴대폰의 요청을 받는 작은 HTTP 서버와, 같은 네트워크에서 PC를 찾게 해 주는 UDP 응답기.
    public class Server
    {
        public const int Port = 47110;
        const long WindowMs = 120000;
        const string DiscoverAsk = "PCPOWER?";

        readonly Config config;
        readonly Dictionary<string, string> apart = new Dictionary<string, string>();
        readonly long startedAt = NowMs();
        readonly Dictionary<string, long> usedNonces = new Dictionary<string, long>();
        readonly object pairGate = new object();
        readonly SemaphoreSlim slots = new SemaphoreSlim(16);
        /// 창을 띄워 답을 기다리는 요청 하나. 거절한 것도 폰이 들을 때까지 남겨 둔다.
        PairRequest asking;
        /// 아직 숫자가 없는 요청들과, 허용했지만 폰이 아직 열쇠를 받아 가지 않은 요청들. 다른 기기가 새로 요청해도 밀려나지 않게 따로 둔다.
        readonly List<PairRequest> early = new List<PairRequest>(), granted = new List<PairRequest>();
        /// 연결을 요청한 주소마다 얼마나 자주 물었고, 허용되지 않은 창이 몇 번 이어졌는지
        class Knock { public readonly Queue<DateTime> Asked = new Queue<DateTime>(); public int Refused; public DateTime Last, QuietUntil; }
        readonly Dictionary<string, Knock> knocks = new Dictionary<string, Knock>();
        /// 주소를 바꿔 가며 귀찮게 하는 기기를 막으려고, 허용되지 않은 창을 주소와 상관없이 센 것
        readonly Knock everyone = new Knock();
        /// 한 주소에서 1분 동안 받는 연결 요청
        const int KnocksPerMinute = 8;
        TcpListener tcp;
        UdpClient udp;

        public event Action ShowRequested;
        public event Action QuitRequested;
        /// 창이 요청을 받을 준비가 됐는지. 켜지는 중에 온 열기와 종료 요청을 버리지 않고 기다리게 한다.
        public readonly ManualResetEvent WindowReady = new ManualResetEvent(false);
        public event Action<PairedPhone> Paired;
        public event Action<PairRequest> PairAsked;
        public event Action SettingsChanged;
        /// 숫자를 보여 주지 못하는 옛 앱이 연결하려고 했다.
        public event Action OldAppAsked;
        public event Action<string, By> ActionRequested;
        /// 이 PC의 사용 이력
        public readonly Diary Diary = new Diary();
        /// 다른 PC에 전할 일이 생겼다.
        public event Action ErrandAdded;

        /// 휴대폰 연결 안내(QR)가 화면에 보일 때만 앱을 내려받을 수 있다.
        public bool Inviting
        {
            get => inviting;
            // 사용자가 지금 연결하려는 것이니, 그 전에 거절한 일 때문에 막히지 않게 한다.
            set { if (value && !inviting) lock (pairGate) { knocks.Clear(); Forgive(everyone); } inviting = value; }
        }
        volatile bool inviting;

        public Server(Config c) { config = c; Diary.Changed += Poke; }

        public static long NowMs() => (long)(DateTime.UtcNow - new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc)).TotalMilliseconds;

        public void Start()
        {
            var door = new TcpListener(IPAddress.Any, Port);
            door.Start();
            tcp = door;
            new Thread(AcceptLoop) { IsBackground = true }.Start();
            try
            {
                udp = new UdpClient(new IPEndPoint(IPAddress.Any, Port));
                new Thread(DiscoverLoop) { IsBackground = true }.Start();
            }
            catch (SocketException e) { Util.Log("자동 찾기를 켜지 못함: " + e.Message); }
        }

        public void Stop() { tcp?.Stop(); udp?.Close(); }
        public bool Started => tcp != null;

        /// 요청을 보낸 상대. 요청의 서명이 맞았으면 Key와 Nonce가 있고, 답에도 서명한다.
        /// 서명이 없으면 같은 네트워크의 다른 기기가 이 PC인 척 답할 수 있다. 요청이 잠겨서 왔으면 Lock이 있고, 답도 그 열쇠로 잠근다.
        class Caller { public NetworkStream To; public string Key, Nonce; public byte[] Lock; }
        internal static string AnswerText(string nonce, int code, byte[] body) => "answer\n" + nonce + "\n" + code + "\n" + Util.Hash(body);

        /// 휴대폰이 보낸 연결 요청. PC 화면에서 허용해야 열쇠를 준다.
        /// 폰과 PC에 같은 숫자가 보이게 하는 순서는 앱의 Client.Pairing에 적어 두었다.
        public class PairRequest
        {
            public string Id = Util.RandomHex(16), Name, Phone, Role;
            public long NameAt;
            /// 집에 두는 폰이 다른 PC와 이미 쓰는 장소. 없으면 빈 글자.
            public string PlaceId, Place;
            public long PlaceAt;
            /// 폰이 먼저 보낸, 자물쇠와 무작위 값의 지문
            public string Commit;
            public RSAParameters Lock;
            /// 두 화면에 보이는 숫자. 폰이 자물쇠를 밝히기 전에는 null이고, 창도 띄우지 않는다.
            public string Number;
            /// 허용하면 줄 이름표와 열쇠. 그 지문(Promise)을 미리 알려 숫자에 섞는다.
            public readonly string Device = Util.RandomHex(8), Key = Util.RandomHex(32);
            public string Promise;
            public DateTime Until = DateTime.UtcNow.AddSeconds(15);
            public bool Denied;
            public PairedPhone Allowed;
            /// 요청한 기기의 주소
            public string From = "";
        }

        static void Forgive(Knock k) { k.Refused = 0; k.QuietUntil = default; }

        /// 허용하지 않은 창이 이어질수록 오래 쉰다. 30초부터 두 배씩, 길어야 10분
        static void Quiet(Knock k, int free)
        {
            k.Last = DateTime.UtcNow;
            if (++k.Refused > free) k.QuietUntil = k.Last.AddSeconds(Math.Min(600, 30 * Math.Pow(2, Math.Min(10, k.Refused - free - 1))));
        }

        /// 이 주소의 기록. 오래된 것은 지운다.
        Knock KnockOf(string from)
        {
            var now = DateTime.UtcNow;
            if (knocks.TryGetValue(from, out var k)) return k;
            foreach (var old in knocks.Where(x => (now - x.Value.Last).TotalMinutes > 15).Select(x => x.Key).ToList()) knocks.Remove(old);
            if (knocks.Count >= 512) knocks.Remove(knocks.OrderBy(x => x.Value.Last).First().Key);
            return knocks[from] = new Knock { Last = now };
        }

        /// 시간이 지난 요청을 치운다. 창을 띄웠는데 아무도 답하지 않았으면 거절한 것과 같이 센다.
        void SweepPairs()
        {
            var now = DateTime.UtcNow;
            early.RemoveAll(r => now > r.Until); granted.RemoveAll(r => now > r.Until);
            if (asking == null || now <= asking.Until) return;
            if (!asking.Denied) Refused(asking);
            asking = null;
        }
        void Refused(PairRequest r) { Quiet(KnockOf(r.From), 0); if ((DateTime.UtcNow - everyone.Last).TotalMinutes > 10) Forgive(everyone); Quiet(everyone, 4); }

        /// replace가 있으면 새 폰을 연결하면서 그 폰의 연결을 끊는다. name과 place는 허용 창에서 정한 애칭과 장소 이름이다.
        public void Answer(PairRequest r, bool allow, PairedPhone[] replace, string name, string place)
        {
            lock (pairGate)
            {
                SweepPairs();
                if (r != asking || r.Denied) return;
                if (!allow)
                {
                    r.Denied = true;
                    Refused(r); // 거절한 창이 바로 또 뜨지 않게 한다.
                    return;
                }
                knocks.Remove(r.From); Forgive(everyone);
                asking = null; granted.Add(r);
                name = Util.Clean(name, 40);
                bool renamed = name != "" && name != r.Name;
                r.Allowed = new PairedPhone { Id = r.Device, Key = r.Key, Name = renamed ? name : r.Name, NameAt = renamed ? Config.After(r.NameAt) : r.NameAt, Phone = r.Phone, Role = r.Role, PairedAt = DateTime.Now.ToString("yyyy-MM-dd HH:mm") };
                r.Until = DateTime.UtcNow.AddMinutes(2);
                // 들고 다니는 폰을 바꾸면, 그 폰으로 보이던 다른 PC들도 새 폰으로 이어진다.
                foreach (var old in replace) { if (old.Role != "home" && r.Role != "home") config.Swapped(old, r.Allowed); config.Remove(old.Id); }
                if (r.Role == "home")
                {
                    if (r.PlaceId != "") { config.PlaceId = r.PlaceId; config.Place = r.Place; config.PlaceAt = r.PlaceAt; }
                    if (Util.Clean(place, 40) != config.Place) config.Rename("place", null, place, Config.After(config.PlaceAt));
                    config.NoHomePhone = false;
                }
                config.Add(r.Allowed);
            }
            Util.Log("휴대폰 연결: " + r.Allowed.Name);
            if (config.ListErrands().Length > 0) ErrandAdded?.Invoke();
            Paired?.Invoke(r.Allowed);
        }

        readonly ConcurrentDictionary<string, long> lastSeen = new ConcurrentDictionary<string, long>();
        /// 집에 두는 폰이 스스로 알린 문제. 없으면 빈 글자.
        volatile string relayProblem = "";

        /// 폰에서 보낸 끄기 요청을 PC에서 취소한 시각. 폰 화면에 알려 준다.
        long canceledAt;
        public void Canceled(bool yes) => Interlocked.Exchange(ref canceledAt, yes ? NowMs() : 0);

        /// 끄기로 한 시각. 폰이 남은 시간을 보여 주고, 0이라고 들은 뒤에는 답이 한 번 없어도 꺼진 것으로 안다.
        long leavesAt;
        volatile bool now;
        volatile string leaver;
        /// 끄라고 한 폰이 이제 꺼진다는 것을 들었으면 참
        public volatile bool Told;
        /// 몇 초 뒤에 끄는지. 0이면 지금, 음수면 그만둠
        public void Leaving(int seconds)
        {
            Told = false; now = seconds == 0;
            Interlocked.Exchange(ref leavesAt, seconds < 0 ? 0 : NowMs() + seconds * 1000);
        }
        int Left()
        {
            long at = Interlocked.Read(ref leavesAt);
            if (at == 0 || NowMs() - at > 60000) return -1; // 끝내 꺼지지 않았다.
            return now ? 0 : (int)Math.Max(1, (at - NowMs() + 999) / 1000);
        }

        readonly ConcurrentDictionary<string, string> appVersion = new ConcurrentDictionary<string, string>();
        /// 폰의 앱이 이 프로그램에 들어 있는 앱보다 오래됐는지. 버전을 알려 주지 않으면 시험판이다.
        public bool AppIsOld(PairedPhone p) => appVersion.TryGetValue(p.Id, out var v) &&
            (!Version.TryParse(v, out var app) || app < Version.Parse(Program.Version));

        // ---- 연결된 AI ----

        readonly ConcurrentDictionary<string, IPAddress> lastAddress = new ConcurrentDictionary<string, IPAddress>();
        /// AI 연결 창을 열었다. 폰이 받아 가서 연결 요청을 보여 줄 준비를 한다.
        volatile bool openAi;
        public void OpenAi() { openAi = true; Poke(); }
        /// 켜진 뒤로 집에 두는 폰이 AI 목록을 알려 준 적이 있으면 참. v0.1까지의 폰은 알려 주지 않는다.
        public volatile bool KnowsAi;

        /// 집에 두는 폰에 새 소식이 있다고 알린다. 닿지 않아도 폰이 1분마다 물어보므로 괜찮다.
        public void Poke()
        {
            var home = config.HomePhone;
            if (home == null || !lastAddress.TryGetValue(home.Id, out var at)) return;
            ThreadPool.QueueUserWorkItem(_ =>
            {
                try
                {
                    using (var c = new TcpClient())
                    {
                        if (!c.ConnectAsync(at, 47111).Wait(3000)) return;
                        var b = Encoding.ASCII.GetBytes("POST /poke HTTP/1.1\r\nHost: phone\r\nContent-Length: 0\r\n\r\n");
                        c.ReceiveTimeout = 3000;
                        c.GetStream().Write(b, 0, b.Length);
                        c.GetStream().ReadByte();
                    }
                }
                catch (Exception e) when (e is AggregateException || e is IOException || e is SocketException) { }
            });
        }

        /// 폰이 보낸 목록: {"url":..,"list":[{"id":..,"name":..,"old":..,"seen":..,"did":[{"on":..,"at":..}]}]}
        object SetAis(string body)
        {
            Dictionary<string, object> all;
            var list = new List<AiInfo>();
            string url;
            try
            {
                all = new JavaScriptSerializer().Deserialize<Dictionary<string, object>>(body);
                url = Util.Clean((string)all["url"], 300);
                foreach (Dictionary<string, object> a in (System.Collections.IEnumerable)all["list"])
                {
                    var one = new AiInfo { Id = Util.Clean((string)a["id"], 64), Name = Util.Clean((string)a["name"], 40), Old = (bool)a["old"], Seen = Convert.ToInt64(a["seen"]) };
                    foreach (Dictionary<string, object> d in (System.Collections.IEnumerable)a["did"]) one.Did.Add(new AiDid { On = (bool)d["on"], At = Convert.ToInt64(d["at"]) });
                    list.Add(one);
                }
                if (list.Count > 50 || url != "" && !url.StartsWith("https://")) return null;
            }
            catch (Exception e) when (!(e is IOException)) { return null; }
            bool first = !KnowsAi, open = openAi;
            KnowsAi = true; openAi = false;
            var orders = config.SetAis(url, list, out bool changed);
            if (changed || first) SettingsChanged?.Invoke();
            return new { ok = true, open, orders = orders.Select(o => new { id = o.Id, name = o.Name ?? "", cut = o.Name == null }).ToArray() };
        }

        /// 켜지지 않을 때 쓸 이 PC의 점검 결과. 창이 살펴볼 때마다 새로 적는다.
        public volatile string Facts = "";
        public volatile bool Stuck;
        /// 절전에 들어가지 못한 시각
        long awakeAt;
        public void StayedAwake(bool yes) => Interlocked.Exchange(ref awakeAt, yes ? NowMs() : 0);

        public long? SecondsSince(PairedPhone p) => lastSeen.TryGetValue(p.Id, out var t) ? (NowMs() - t) / 1000 : (long?)null;

        /// 켜진 지 얼마 안 돼 집에 두는 폰의 첫 소식을 기다리는 중이면 참
        public bool Waiting => config.HomePhone is PairedPhone p && (relayProblem == "" || config.RelayPhone != null) && SecondsSince(p) == null && NowMs() - startedAt < 150000;

        /// v0.1.5까지의 폰이 보내는 어려운 말을 지금 쓰는 말로 바꾼다.
        static string Plain(string said) =>
            said == "Tailscale에서 공개 주소를 허용해야 합니다" ? K("Tailscale에서 허용을 한 번 눌러 주세요")
            : said == "밖에서 접속할 주소를 준비하고 있습니다. 보통 5분 안에 끝납니다." ? K("밖에서 연결할 준비를 하고 있어요. 보통 5분 안에 끝나요.")
            : said == "중계 서버를 시작하지 못했습니다" ? K("집에 두는 폰을 시작하지 못했어요")
            : said == "Tailscale 앱을 켜 주세요." ? K("Tailscale 앱을 켜 주세요.") // v0.1.9까지
            // v0.3까지의 폰은 말끝이 다르다.
            : said.Replace("않습니다", "않아요").Replace("습니다", "어요").Replace("합니다", "해요").Replace("끝납니다", "끝나요");

        /// 밖에서 쓸 수 있는지. 문제가 있으면 원인과 해결 방법을 말해 준다.
        public string RelayProblem()
        {
            var p = config.HomePhone;
            if (p == null) return K("집에 두는 폰을 연결해 주세요.");
            // 폰에서 멈췄으면 소식이 없는 것이 당연하므로 그 이유를 먼저 보여 준다.
            if (relayProblem != "" && config.RelayPhone == null) return relayProblem;
            var ago = SecondsSince(p);
            // 집에 두는 폰은 1분마다 소식을 보낸다.
            if (ago == null && NowMs() - startedAt < 150000) return K("집에 두는 폰의 소식을 기다리고 있어요.");
            if (ago == null || ago > 150) return K("집에 두는 폰이 응답하지 않아요. 폰의 전원과 와이파이를 확인해 주세요.");
            if (relayProblem != "") return relayProblem;
            return config.RelayAddresses.Count > 0 ? "" : K("집에 두는 폰의 앱에서 Tailscale에 로그인해 주세요.");
        }

        class Visit { public string Role; public long At; }
        /// QR 페이지를 연 폰의 주소와 그 QR의 역할. 설치한 앱을 바로 열어도 역할을 다시 묻지 않게 30분 동안 기억한다.
        readonly ConcurrentDictionary<string, Visit> visitors = new ConcurrentDictionary<string, Visit>();
        string RoleOf(IPAddress a) => visitors.TryGetValue(a.ToString(), out var v) && NowMs() - v.At < 1800000 ? v.Role : "";

        void DiscoverLoop()
        {
            while (true)
            {
                try
                {
                    var from = new IPEndPoint(IPAddress.Any, 0);
                    var data = udp.Receive(ref from);
                    if (!IsHome(from.Address) || Encoding.UTF8.GetString(data) != DiscoverAsk) continue;
                    var reply = Encoding.UTF8.GetBytes(Json(new { app = "pcpower", id = config.PcId, name = config.Name, port = Port, role = RoleOf(from.Address), used = config.Phones.Count > 0 }));
                    udp.Send(reply, reply.Length, from);
                }
                catch (SocketException) { Thread.Sleep(200); }
                catch (ObjectDisposedException) { return; }
            }
        }

        void AcceptLoop()
        {
            while (true)
            {
                TcpClient c;
                try { c = tcp.AcceptTcpClient(); }
                catch (SocketException) { Thread.Sleep(200); continue; }
                catch (InvalidOperationException) { return; } // 서버를 멈췄다.
                if (!slots.Wait(0)) { c.Close(); continue; }
                ThreadPool.QueueUserWorkItem(_ =>
                {
                    try { using (c) Handle(c); }
                    catch (IOException) { }
                    catch (SocketException) { }
                    catch (Exception e) { Util.Log("요청 처리 오류: " + e.Message); }
                    finally { slots.Release(); }
                });
            }
        }

        /// 집 내부망(사설 주소)과 Tailscale(100.64.0.0/10)만 허용한다.
        public static bool IsHome(IPAddress a)
        {
            if (IPAddress.IsLoopback(a)) return true;
            var b = a.GetAddressBytes();
            if (b.Length != 4) return false;
            return b[0] == 10 || (b[0] == 172 && b[1] >= 16 && b[1] < 32) || (b[0] == 192 && b[1] == 168)
                || (b[0] == 169 && b[1] == 254) || (b[0] == 100 && b[1] >= 64 && b[1] < 128);
        }

        void Handle(TcpClient c)
        {
            var remote = ((IPEndPoint)c.Client.RemoteEndPoint).Address;
            if (!IsHome(remote)) return;
            c.ReceiveTimeout = c.SendTimeout = 5000;
            var s = new Caller { To = c.GetStream() };
            var req = Request.Read(s.To);
            if (req == null) { Reply(s, 400, new { error = "bad_request" }); return; }

            // 앱과 이 프로그램은 Origin을 보내지 않는다. 있으면 다른 웹페이지가 브라우저를 시켜 보낸 것이다.
            if (req.Header("origin") != null) { Reply(s, 403, new { error = "not_found" }); return; }

            if (req.Method == "POST" && req.Path == "/local/show" && IsLocal(remote, req)) { Reply(s, 200, new { ok = true }); WindowReady.WaitOne(20000); ShowRequested?.Invoke(); return; }
            if (req.Method == "POST" && req.Path == "/local/quit" && IsLocal(remote, req)) { Reply(s, 200, new { ok = true }); WindowReady.WaitOne(20000); QuitRequested?.Invoke(); return; }
            if (req.Method == "POST" && req.Path == "/local/version" && IsLocal(remote, req)) { Reply(s, 200, new { version = Program.Version, file = Setup.Me }); return; }
            if (req.Method == "POST" && req.Path == "/pair") { AskPair(s, req, remote.ToString()); return; }
            if (req.Method == "POST" && req.Path.StartsWith("/pair/")) { Reveal(s, req.Path.Substring(6), req); return; }
            if (req.Method == "GET" && req.Path.StartsWith("/pair/")) { PairResult(c, s, req.Path.Substring(6)); return; }

            if (req.Method == "GET" && (req.Path == "/" || req.Path.StartsWith("/app?") || req.Path == "/app.apk"))
            {
                var lang = Words.ForBrowser(req.Header("accept-language"));
                if (!Inviting) { Send(s, 403, "text/html; charset=utf-8", Encoding.UTF8.GetBytes(Page(lang, K("PC에서 휴대폰 연결 화면을 다시 열어 주세요."), ""))); return; }
                var role = req.Path == "/app?home" ? "home" : req.Path == "/" || req.Path == "/app.apk" ? null : "carry";
                if (role != null) visitors[remote.ToString()] = new Visit { Role = role, At = NowMs() };
                if (req.Path == "/app.apk") Send(s, 200, "application/vnd.android.package-archive", Program.Resource("app.apk"), "Content-Disposition: attachment; filename=\"WakeRidge-v" + Program.Version + ".apk\"\r\n");
                else Send(s, 200, "text/html; charset=utf-8", Encoding.UTF8.GetBytes(Invitation(lang, role)));
                return;
            }

            if ((req.Header("x-device") ?? "").StartsWith("peer-"))
            {
                var peer = config.Guest(req.Header("x-device").Substring(5));
                string no = null;
                if (peer == null || !Signed(s, req, peer.Key, out no)) { Refuse(s, no ?? "not_paired"); return; }
                if (!Unlock(s, req)) { Reply(s, 400, new { error = "bad_request" }); return; }
                if (req.Path == "/peer/status" && req.Method == "GET") PeerStatus(c, s, peer);
                else if (req.Method == "POST" && req.Path.StartsWith("/peer/")) FromPeer(c, s, peer, req.Path.Substring(5), req.Body);
                else Reply(s, 404, new { error = "not_found" });
                return;
            }
            var phone = Verify(s, req, out var why);
            if (phone == null) { Refuse(s, why); return; }
            if (!Unlock(s, req)) { Reply(s, 400, new { error = "bad_request" }); return; }

            lastSeen[phone.Id] = NowMs();
            lastAddress[phone.Id] = remote;
            appVersion[phone.Id] = Util.Clean(req.Header("x-version"), 20);
            if (phone.Role == "home") Hear(req.Header("x-battery"));
            Compare(phone, remote, req.Header("x-address"));

            if (req.Method == "GET" && req.Path == "/status")
            {
                var home = config.HomePhone;
                int left = Left();
                var nonce = req.Header("x-nonce");
                Reply(s, 200, new
                {
                    cable = Cable, alone = config.Alone, battery = home == null ? -1 : Battery, charging = Charging, noHome = config.NoHomePhone, gifts = config.GiftsFor(phone.Id).Length,
                    // 다른 PC와 다른 장소의 요청은 집에 두는 폰이 받아 전한다. 비밀은 그 폰만 풀 수 있게 가린다.
                    guests = phone.Role != "home" ? null : config.ListPeers().Where(p => !config.Alone || p.Kind == "home").Select(p => new { id = p.Id, kind = p.Kind, name = p.Name, by = p.By, key = Util.Mask(p.Key, phone.Key, "guest\n" + nonce + "\n" + p.Id + "\n" + p.By) }).ToArray(),
                    carries = phone.Role != "home" ? null : config.List().Where(p => p.Role != "home").Select(p => p.Id).ToArray(),
                    left,
                    pc = Named(config.PcId, config.Name, config.NameAt), role = phone.Role, place = Named(config.PlaceId, config.Place, config.PlaceAt), me = Named(phone.Id, phone.Name, phone.NameAt),
                    home = home == null ? null : Named(home.Id, home.Name, home.NameAt), canceled = NowMs() - Interlocked.Read(ref canceledAt) < 120000,
                    awake = NowMs() - Interlocked.Read(ref awakeAt) < 120000, facts = Facts, stuck = Stuck,
                    diary = Diary.Mark,
                    ok = true, name = config.Name, id = config.PcId, macs = Macs(c), mode = config.Mode,
                    version = Program.Version, app = Program.Version, hibernate = Power.CanHibernate, relayName = config.RelayName, relays = config.RelayAddresses.ToArray(), relayProblem = RelayProblem(), room = Util.Hmac(config.Room, "id").Substring(0, 16)
                });
                if (left == 0 && phone.Id == leaver) Told = true;
                return;
            }
            if (req.Method == "POST" && req.Path == "/names")
            {
                if (!SetNames(req.Body, phone)) { Reply(s, 400, new { error = "bad_request" }); return; }
                Reply(s, 200, new { ok = true });
                SettingsChanged?.Invoke();
                return;
            }
            // 연결된 폰이 새 앱을 받아 간다. 앱에는 이 프로그램과 같은 버전이 매겨져 있다.
            if (req.Method == "GET" && req.Path == "/update.apk") { Send(s, 200, "application/vnd.android.package-archive", Program.Resource("app.apk")); return; }
            if (req.Method == "GET" && req.Path == "/room")
            {
                Reply(s, 200, new { ok = true, room = Util.Mask(config.Room, phone.Key, "room\n" + req.Header("x-nonce")) });
                return;
            }
            if (req.Method == "POST" && req.Path.StartsWith("/mode/") && Power.IsMode(req.Path.Substring(6)))
            {
                config.Mode = req.Path.Substring(6);
                config.Save();
                Reply(s, 200, new { ok = true, mode = config.Mode });
                SettingsChanged?.Invoke();
                return;
            }
            if (req.Method == "POST" && (req.Path == "/relay/on" || req.Path == "/relay/off"))
            {
                if (!SetRelay(req.Path == "/relay/on", phone, req.Body)) { Reply(s, 400, new { error = "bad_request" }); return; }
                Reply(s, 200, new { ok = true });
                SettingsChanged?.Invoke();
                return;
            }
            if (req.Method == "POST" && req.Path == "/relay/problem")
            {
                if (phone.Role == "home") relayProblem = Plain(req.Body.Length > 200 ? req.Body.Substring(0, 200) : req.Body);
                Reply(s, 200, new { ok = true });
                SettingsChanged?.Invoke();
                return;
            }
            if (req.Method == "POST" && req.Path == "/peers") { var ok = SetPeers(phone, req.Body); Reply(s, ok ? 200 : 400, ok ? (object)new { ok } : new { error = "bad_request" }); if (ok) SettingsChanged?.Invoke(); return; }
            if (req.Method == "POST" && req.Path == "/guest" && phone.Role == "home") { FromHome(c, s, req.Body); return; }
            if (req.Method == "POST" && req.Path == "/adopt" && phone.Role != "home")
            {
                var fresh = Adopt(phone, req.Body);
                Reply(s, fresh == null ? 409 : 200, fresh == null ? (object)new { error = "busy" } : new { ok = true });
                if (fresh != null) { Util.Log("집에 두는 폰을 이어받음: " + fresh.Name); Paired?.Invoke(fresh); }
                return;
            }
            if (req.Method == "POST" && (req.Path == "/role/home" || req.Path == "/role/carry"))
            {
                bool ok = config.SetRole(phone, req.Path.Substring(6));
                if (ok) { relayProblem = ""; Battery = -1; }
                Reply(s, ok ? 200 : 409, ok ? (object)new { ok } : new { error = "has_home" });
                if (ok) SettingsChanged?.Invoke();
                return;
            }
            if (req.Method == "GET" && req.Path == "/gifts")
            {
                var n = req.Header("x-nonce");
                Reply(s, 200, new { ok = true, list = config.GiftsFor(phone.Id).Select(g => new
                {
                    id = g.Pc.Id, kind = "pc", name = g.Pc.Name, at = 0, placeId = g.Pc.PlaceId, place = new { name = g.Pc.Place, at = 0 }, macs = g.Pc.Macs, mode = g.Pc.Mode, relays = g.Pc.Relays, device = g.Device,
                    key = Util.Mask(g.Key, phone.Key, "gift\n" + n + "\n" + g.Pc.Id + "\nkey"), room = Util.Mask(g.Room, phone.Key, "gift\n" + n + "\n" + g.Pc.Id + "\nroom")
                }).ToArray() });
                return;
            }
            if (req.Method == "POST" && req.Path == "/gifts/got") { config.Given(phone.Id); Reply(s, 200, new { ok = true }); return; }
            if (req.Method == "POST" && req.Path == "/ai" && phone.Role == "home")
            {
                var answer = SetAis(req.Body);
                Reply(s, answer == null ? 400 : 200, answer ?? new { error = "bad_request" });
                return;
            }
            var action = req.Path.StartsWith("/do/") ? req.Path.Substring(4) : null;
            if (req.Method == "POST" && Power.IsAction(action))
            {
                // 집에 두는 폰을 거쳐 AI가 보낸 것이면 그 AI의 이름을 보여 준다. PC에서 끊은 AI는 폰이 아직 몰라도 막는다.
                AskedBy(req.Body, out var ai, out var who);
                if (ai != null && config.Cut(ai)) { Reply(s, 403, new { error = "ai_cut" }); return; }
                Do(c, s, action, phone.Id, ai == null ? Asker(phone, req.Body) : new By { Kind = "ai", Name = who });
                return;
            }
            if (req.Method == "POST" && req.Path == "/diary")
            {
                Reply(s, 200, new { ok = true, mark = Diary.Mark, list = Diary.List().Select(e => new { at = e.At, what = e.What, kind = e.Kind, name = e.Name, why = e.Why }).ToArray() });
                return;
            }
            if (req.Method == "POST" && req.Path == "/diary/clear") { Diary.Clear(); Reply(s, 200, new { ok = true }); return; }
            if (req.Method == "POST" && req.Path == "/woke") { Reply(s, 200, new { ok = true }); Diary.Woke(Asker(phone, req.Body)); return; }
            Reply(s, 404, new { error = "not_found" });
        }

        /// 요청한 쪽. 집에 두는 폰은 다른 폰과 AI가 시킨 일을 전하므로 그쪽이 말한 대로 적는다.
        static By Asker(PairedPhone phone, string body)
        {
            var me = new By { Kind = "phone", Name = phone.Name };
            if (phone.Role != "home" || !(Read(body).TryGetValue("by", out var x) && x is Dictionary<string, object> by)) return me;
            var kind = by.TryGetValue("kind", out var k) ? k as string : null;
            return kind == "local" || !By.Kinds.Contains(kind) ? me : new By { Kind = kind, Name = Util.Clean(by.TryGetValue("name", out var n) ? n as string : null, 40) };
        }

        void Do(TcpClient c, Caller s, string action, string from, By who)
        {
            if (action == "hibernate" && !Power.CanHibernate) { Reply(s, 409, new { error = "no_hibernate" }); return; }
            Reply(s, 200, new { ok = true, action });
            c.Close();
            if (Left() < 0) leaver = from;
            ActionRequested?.Invoke(action, who);
        }

        // ---- 집에 두는 폰의 배터리와 네트워크 ----

        /// 배터리(%). 모르면 -1
        public volatile int Battery = -1;
        public volatile bool Charging = true;
        /// 곧 꺼질 수 있으면 참
        public bool LowBattery => config.HomePhone is PairedPhone p && Battery >= 0 && Battery <= 20 && !Charging && SecondsSince(p) < 600;

        /// 집에 두는 폰이 요청마다 "15 0"처럼 알려 준다. 뒤의 0은 충전하지 않는다는 뜻이다. v0.3까지의 폰은 알려 주지 않는다.
        void Hear(string said)
        {
            var parts = (said ?? "").Split(' ');
            if (parts.Length != 2 || !int.TryParse(parts[0], out var level) || level < 0 || level > 100) return;
            bool before = LowBattery;
            Battery = level; Charging = parts[1] != "0";
            if (before != LowBattery) SettingsChanged?.Invoke();
        }

        /// 폰이 말한 자기 와이파이 주소와 여기에 보이는 주소가 다르면, 둘 사이에 공유기가 하나 더 있다. 켜기 신호는 그 공유기를 넘지 못한다.
        void Compare(PairedPhone p, IPAddress seen, string said)
        {
            if (!IPAddress.TryParse(said ?? "", out var own) || IPAddress.IsLoopback(seen) && !Power.DryRun) return;
            lock (apart) { if (own.Equals(seen)) apart.Remove(p.Id); else apart[p.Id] = said; }
        }
        /// 이 PC에 랜선이 없으면 참. 창이 살펴볼 때마다 새로 적는다.
        public volatile bool NoCable;
        /// 이 PC가 모뎀에 바로 꽂혀 있어 폰과 네트워크가 다르면 참. 집에 두는 폰이 있으면 그 폰을 보고 정한다.
        public bool Apart
        {
            get
            {
                var home = config.HomePhone; var all = config.List();
                lock (apart) return home != null ? apart.ContainsKey(home.Id) : all.Any(p => apart.ContainsKey(p.Id));
            }
        }
        string Cable => Apart ? "apart" : NoCable ? "none" : "";

        // ---- 다른 PC ----

        void PeerStatus(TcpClient c, Caller s, Peer p)
        {
            if (config.Alone && p.Kind != "home") { Reply(s, 403, new { error = "peers_off" }); return; }
            int left = Left();
            Reply(s, 200, new { ok = true, left, name = config.Name, mode = config.Mode, cable = Cable, macs = Macs(c), canceled = NowMs() - Interlocked.Read(ref canceledAt) < 120000, awake = NowMs() - Interlocked.Read(ref awakeAt) < 120000 });
            if (left == 0 && p.Id == leaver) Told = true;
        }

        /// 다른 PC가 바로 보냈거나 집에 두는 폰을 거쳐 온 요청
        void FromPeer(TcpClient c, Caller s, Peer p, string path, string body)
        {
            var o = Read(body);
            string Text(string k, int max) => Util.Clean(o.TryGetValue(k, out var v) ? v as string : null, max);
            var action = path.StartsWith("/do/") ? path.Substring(4) : null;
            // 폰을 끊거나 바꾸는 일은, 켜고 끄지 못하게 해 두었어도 한다.
            if (path == "/cut" && p.Kind == "pc")
            {
                bool cut = config.CutFor(p.Id, Text("phone", 64));
                Reply(s, 200, new { ok = true });
                if (cut) { Util.Log("다른 PC에서 폰을 끊음: " + p.Name); SettingsChanged?.Invoke(); }
                return;
            }
            if (path == "/swap" && p.Kind == "pc")
            {
                string masked = Text("key", 64), salt = Text("salt", 64);
                if (masked.Length != 64 || !masked.All(Uri.IsHexDigit) || Text("new", 64) == "" || Text("name", 40) == "") { Reply(s, 400, new { error = "bad_request" }); return; }
                var fresh = config.SwapFor(p.Id, Text("phone", 64), new PairedPhone { Id = Util.RandomHex(8), Key = Util.Mask(masked, p.Key, "swap\n" + salt + "\nkey"), Phone = Text("new", 64), Name = Text("name", 40),
                    NameAt = o.TryGetValue("nameAt", out var at) && (at is int || at is long) ? Convert.ToInt64(at) : 0, PairedAt = DateTime.Now.ToString("yyyy-MM-dd HH:mm") });
                if (fresh == null) { Reply(s, 404, new { error = "not_found" }); return; }
                Reply(s, 200, new { ok = true, device = fresh.Id, room = Util.Mask(config.Room, p.Key, "swap\n" + salt + "\nroom") });
                SettingsChanged?.Invoke();
                return;
            }
            if (path == "/woke" && p.Kind == "pc") { Reply(s, 200, new { ok = true }); if (!config.Alone) Diary.Woke(new By { Kind = "pc", Name = p.Name }); return; }
            if (!Power.IsMode(action)) { Reply(s, 404, new { error = "not_found" }); return; }
            AskedBy(body, out var ai, out var who);
            if (p.Kind == "home" ? ai == null : config.Alone) { Reply(s, 403, new { error = "peers_off" }); return; }
            if (p.Kind == "home" && config.Cut(ai)) { Reply(s, 403, new { error = "ai_cut" }); return; }
            Do(c, s, action, p.Id, p.Kind == "home" ? new By { Kind = "ai", Name = who } : new By { Kind = "pc", Name = p.Name });
        }

        void FromHome(TcpClient c, Caller s, string body)
        {
            var o = Read(body);
            var p = config.Guest(o.TryGetValue("key", out var k) ? k as string : null);
            if (p == null) { Reply(s, 403, new { error = "not_paired" }); return; }
            FromPeer(c, s, p, o.TryGetValue("path", out var path) ? path as string ?? "" : "", o.TryGetValue("body", out var b) ? b as string ?? "" : "");
        }

        static Dictionary<string, object> Read(string body)
        {
            try { return new JavaScriptSerializer().Deserialize<Dictionary<string, object>>(body) ?? new Dictionary<string, object>(); }
            catch (Exception e) when (e is ArgumentException || e is InvalidOperationException) { return new Dictionary<string, object>(); }
        }

        /// 들고 다니는 폰이 알려 준 다른 PC들. 그 폰이 밖에 있으면 집에 두는 폰이 대신 전한다.
        bool SetPeers(PairedPhone from, string body)
        {
            try
            {
                var o = new JavaScriptSerializer().Deserialize<Dictionary<string, object>>(body);
                var by = from.Role == "home" ? config.Find((string)o["by"]) : from;
                if (by == null || by.Role == "home") return false;
                var salt = (string)o["salt"];
                var all = new List<Peer>();
                foreach (Dictionary<string, object> p in (System.Collections.IEnumerable)o["list"])
                {
                    List<string> Many(string k) => ((System.Collections.IEnumerable)p[k]).Cast<string>().Select(x => Util.Clean(x, 200)).Take(8).ToList();
                    string id = Util.Clean((string)p["id"], 64), key = (string)p["key"];
                    if (id == "" || key.Length != 64 || !key.All(Uri.IsHexDigit)) return false;
                    all.Add(new Peer
                    {
                        By = by.Id, Id = id, Kind = (string)p["kind"] == "home" ? "home" : "pc", Name = Util.Clean((string)p["name"], 40), PlaceId = Util.Clean((string)p["placeId"], 64), Place = Util.Clean((string)((Dictionary<string, object>)p["place"])["name"], 40),
                        Macs = Many("macs"), Mode = Power.IsMode((string)p["mode"]) ? (string)p["mode"] : "sleep", Relays = Many("relays").Where(Util.IsSafe).ToList(), Cable = Util.Clean((string)p["cable"], 10),
                        Key = Util.Mask(key, by.Key, "peer\n" + salt + "\n" + id)
                    });
                }
                if (all.Count > 50) return false;
                config.SetPeers(by.Id, all);
                return true;
            }
            catch (Exception e) when (!(e is IOException)) { return false; }
        }

        /// 이미 연결된 들고 다니는 폰이, 같은 집에서 쓰던 집에 두는 폰을 이 PC에도 이어 준다.
        PairedPhone Adopt(PairedPhone by, string body)
        {
            var o = Read(body);
            string Text(string k, int max) => Util.Clean(o.TryGetValue(k, out var v) ? v as string : null, max);
            long Time(string k) => o.TryGetValue(k, out var v) && (v is int || v is long) ? Convert.ToInt64(v) : 0;
            string key = Text("key", 64), device = Text("device", 32);
            if (config.NoHomePhone || config.HomePhone != null || key.Length != 64 || !key.All(Uri.IsHexDigit) || device.Length != 16 || Text("phone", 64) == "" || Text("place", 40) == "") return null;
            var p = new PairedPhone { Id = device, Key = Util.Mask(key, by.Key, "adopt\n" + Text("salt", 64)), Phone = Text("phone", 64), Name = Text("name", 40), NameAt = Time("nameAt"), Role = "home", Shared = true, PairedAt = DateTime.Now.ToString("yyyy-MM-dd HH:mm") };
            config.PlaceId = Text("placeId", 64); config.Place = Text("place", 40); config.PlaceAt = Time("placeAt");
            config.Add(p);
            return p;
        }

        static void AskedBy(string body, out string ai, out string name)
        {
            ai = name = null;
            if (body == "") return;
            try
            {
                var o = (Dictionary<string, object>)new JavaScriptSerializer().Deserialize<Dictionary<string, object>>(body)["ai"];
                name = Util.Clean((string)o["name"], 40); ai = (string)o["id"];
            }
            catch (Exception e) when (e is ArgumentException || e is InvalidOperationException || e is KeyNotFoundException || e is InvalidCastException || e is NullReferenceException) { }
        }

        static object Named(string id, string name, long at) => new { id, name, at };

        /// 폰에서 바꾼 이름들: {"pc":{"name":..,"at":..},"place":..,"me":..,"home":..}
        bool SetNames(string body, PairedPhone from)
        {
            try
            {
                var all = new JavaScriptSerializer().Deserialize<Dictionary<string, Dictionary<string, object>>>(body);
                foreach (var one in all)
                {
                    var name = (string)one.Value["name"];
                    var at = Convert.ToInt64(one.Value["at"]);
                    if (one.Key == "pc" || one.Key == "place") config.Rename(one.Key, null, name, at);
                    else if (one.Key == "me") config.Rename("phone", from, name, at);
                    else if (one.Key == "home") config.Rename("phone", config.HomePhone, name, at);
                }
                return true;
            }
            catch (Exception e) when (!(e is IOException)) { return false; }
        }

        /// 중계폰과 그 주소를 기억해 두었다가, 연결된 다른 휴대폰에 알려 준다.
        bool SetRelay(bool on, PairedPhone phone, string body)
        {
            if (!on)
            {
                if (config.RelayPhone == phone.Id) { config.RelayPhone = null; config.RelayAddresses = new List<string>(); config.Save(); }
                return true;
            }
            string[] list;
            try { list = new JavaScriptSerializer().Deserialize<string[]>(body); }
            catch (Exception) { return false; }
            if (list == null || list.Length > 4 || list.Any(a => a == null || a.Length > 200 || !a.StartsWith("http"))) return false;
            config.RelayPhone = phone.Id;
            // v0.1.9까지의 폰은 http 주소도 보냈다. 그 주소는 쓰지 않지만, 집 안에서는 그대로 쓸 수 있게 거절하지 않는다.
            config.RelayAddresses = list.Where(Util.IsSafe).ToList();
            config.Save();
            return true;
        }

        // 웹페이지는 이 머리글을 마음대로 붙일 수 없어서, 브라우저를 통한 장난을 막아 준다. 다른 이름으로 이 PC에 닿게 하는 장난은 Host로 막는다.
        static bool IsLocal(IPAddress a, Request r) => IPAddress.IsLoopback(a) && r.Header("x-pcpower-local") == "1" && r.Header("host") == "127.0.0.1:" + Port;

        void AskPair(Caller s, Request req, string from)
        {
            Dictionary<string, object> body;
            try { body = new JavaScriptSerializer().Deserialize<Dictionary<string, object>>(req.Body); }
            catch (Exception) { body = null; }
            string Text(string k, int max)
            {
                object v = null;
                body?.TryGetValue(k, out v);
                return Util.Clean(v as string, max);
            }
            long Time(string k)
            {
                object v = null;
                body?.TryGetValue(k, out v);
                return v is int || v is long ? Math.Max(0, Math.Min(Convert.ToInt64(v), NowMs() + 300000)) : 0;
            }
            var r = new PairRequest { Name = Text("name", 40), Phone = Text("phone", 64), Role = Text("role", 8) == "home" ? "home" : "carry", NameAt = Time("nameAt"),
                PlaceId = Text("placeId", 32), Place = Text("place", 40), PlaceAt = Time("placeAt") };
            if (r.Place == "") r.PlaceId = "";
            r.From = from;
            r.Commit = Text("commit", 64);
            if (r.Name.Length == 0 || r.Phone.Length == 0) { Reply(s, 400, new { error = "bad_request" }); return; }
            // v1.0.0 전의 앱은 숫자를 보여 주지 못한다. 새 앱을 받으라고 알린다.
            if (!Util.IsSecret(r.Commit)) { Reply(s, 409, new { error = "old_app" }); if (Inviting) OldAppAsked?.Invoke(); return; }
            r.Promise = Util.Hash(Encoding.ASCII.GetBytes(r.Key + "|" + r.Device + "|" + config.PcId));
            lock (pairGate)
            {
                SweepPairs();
                var now = DateTime.UtcNow;
                var k = KnockOf(from);
                while (k.Asked.Count > 0 && (now - k.Asked.Peek()).TotalSeconds > 60) k.Asked.Dequeue();
                if (Showing || now < k.QuietUntil || now < everyone.QuietUntil || k.Asked.Count >= KnocksPerMinute) { Reply(s, 409, new { error = "busy" }); return; }
                k.Asked.Enqueue(now); k.Last = now;
                // 숫자까지 가지 않는 요청으로 자리를 채우지 못하게, 주소마다 하나씩만 둔다.
                early.RemoveAll(x => x.From == from);
                if (early.Count >= 32) early.RemoveAt(0);
                early.Add(r);
            }
            Reply(s, 200, new { ok = true, request = r.Id, promise = r.Promise });
        }

        /// 답을 기다리는 창이 떠 있으면 참
        bool Showing => asking != null && !asking.Denied;

        /// 폰이 자물쇠를 밝혔다. 먼저 보낸 지문과 맞으면 숫자를 만들어 창을 띄운다.
        void Reveal(Caller s, string id, Request req)
        {
            var body = Read(req.Body);
            string modulus = body.TryGetValue("lock", out var x) ? x as string ?? "" : "", salt = body.TryGetValue("salt", out var y) ? y as string ?? "" : "";
            PairRequest r;
            lock (pairGate)
            {
                SweepPairs();
                r = early.Find(x => Util.SameText(x.Id, id));
                if (r == null) { Reply(s, 404, new { error = "expired" }); return; }
                if (modulus.Length != 512 || !modulus.All(Uri.IsHexDigit) || !Util.IsSecret(salt) || !Util.SameText(r.Commit, Util.Hash(Encoding.ASCII.GetBytes(modulus + "|" + salt)))) { early.Remove(r); Reply(s, 400, new { error = "bad_request" }); return; }
                early.Remove(r);
                // 그 사이에 다른 기기의 창이 먼저 떴다. 창은 한 번에 하나만 띄운다.
                if (Showing) { Reply(s, 409, new { error = "busy" }); return; }
                r.Lock = new RSAParameters { Modulus = Util.Unhex(modulus), Exponent = new byte[] { 1, 0, 1 } };
                r.Number = (Convert.ToUInt32(Util.Hash(Encoding.ASCII.GetBytes(modulus + "|" + salt + "|" + r.Promise)).Substring(0, 8), 16) % 10000).ToString("D4");
                r.Until = DateTime.UtcNow.AddMinutes(2);
                asking = r;
            }
            Reply(s, 200, new { ok = true });
            PairAsked?.Invoke(r);
        }

        void PairResult(TcpClient c, Caller s, string id)
        {
            PairRequest r;
            lock (pairGate)
            {
                SweepPairs();
                r = granted.Concat(early).Concat(asking == null ? new PairRequest[0] : new[] { asking }).FirstOrDefault(x => Util.SameText(x.Id, id));
                if (r == null) { Reply(s, 404, new { error = "expired" }); return; }
                if (r.Denied) { asking = null; Reply(s, 403, new { error = "denied" }); return; }
                if (r.Allowed == null) { Reply(s, 200, new { ok = true, waiting = true }); return; }
                granted.Remove(r);
            }
            // 열쇠는 요청한 휴대폰만 풀 수 있게 잠가서 보낸다. 같은 와이파이에서 엿들어도 알 수 없다.
            string secret;
            using (var rsa = new RSACryptoServiceProvider())
            {
                rsa.ImportParameters(r.Lock);
                secret = Util.Hex(rsa.Encrypt(Util.Unhex(r.Allowed.Key + config.Room), true));
            }
            s.Key = r.Key; s.Nonce = r.Id;
            Reply(s, 200, new { ok = true, waiting = false, device = r.Allowed.Id, secret, id = config.PcId, name = config.Name, macs = Macs(c), app = Program.Version });
        }

        PairedPhone Verify(Caller s, Request r, out string why)
        {
            why = "not_paired";
            var phone = config.Find(r.Header("x-device") ?? "");
            return phone != null && Signed(s, r, phone.Key, out why) ? phone : null;
        }

        /// 시계가 다르면 폰이 맞출 수 있게 우리 시각도 알린다.
        static void Refuse(Caller s, string why) => Reply(s, 401, new { error = why, now = NowMs() });

        bool Signed(Caller s, Request r, string key, out string why)
        {
            var time = r.Header("x-time") ?? "";
            var nonce = r.Header("x-nonce") ?? "";
            why = "bad_signature";
            if (!long.TryParse(time, out var t) || nonce.Length < 16 || nonce.Length > 64) return false;
            var expected = Util.Hmac(key, r.Method + "\n" + r.Path + "\n" + time + "\n" + nonce + "\n" + r.Body);
            if (!Util.SameText(expected, r.Header("x-sign"))) return false;
            s.Key = key; s.Nonce = nonce;
            var now = NowMs();
            why = "clock";
            // 프로그램이 켜지기 전에 만들어진 요청은 되풀이된 것일 수 있어 거절한다.
            if (Math.Abs(now - t) > WindowMs || t < startedAt) return false;
            lock (usedNonces)
            {
                foreach (var old in usedNonces.Where(x => now - x.Value > WindowMs * 2).Select(x => x.Key).ToList()) usedNonces.Remove(old);
                why = "replayed";
                if (usedNonces.ContainsKey(nonce)) return false;
                usedNonces[nonce] = now;
            }
            why = null;
            return true;
        }

        /// 폰이나 다른 PC와 바로 주고받는 글을 잠글 때 쓰는 열쇠와, 잠근 요청이 오는 주소
        internal const string SealedPath = "/sealed";
        internal static byte[] LanKey(string key) => Util.Unhex(Util.Hmac(key, "lan"));

        /// 잠겨서 온 요청이면 풀어서 그 안의 요청으로 바꾼다. 같은 네트워크에서 엿보는 기기는 무엇을 했는지 알 수 없다.
        /// 겉은 서명한 보통 요청이라, 이것을 모르는 v1.0.0은 서명한 "not_found"로 답하고 상대는 잠그지 않고 다시 보낸다.
        static bool Unlock(Caller s, Request r)
        {
            if (r.Method != "POST" || r.Path != SealedPath) return true;
            try
            {
                var key = LanKey(s.Key);
                var text = PeerTalk.Gcm.Open(key, "to-pc\n" + s.Nonce, Convert.FromBase64String(r.Body));
                if (text == null) return false;
                var o = Read(text);
                string path = o["path"] as string;
                if (path == null || path == SealedPath || path == "/update.apk") return false; // 앱 파일은 커서 서명만 한다.
                r.Method = (string)o["method"]; r.Path = path; r.Body = (string)o["body"];
                foreach (var h in (Dictionary<string, object>)o["about"]) if (h.Value is string v) r.Tell(h.Key, v);
                s.Lock = key;
                return r.Method != null && r.Body != null;
            }
            catch (Exception e) when (e is FormatException || e is KeyNotFoundException || e is InvalidCastException) { return false; }
        }

        /// 켜기 신호를 보낼 랜카드 주소. 지금 요청이 들어온 랜카드를 맨 앞에 둔다.
        static string[] Macs(TcpClient c)
        {
            var local = ((IPEndPoint)c.Client.LocalEndPoint).Address;
            return Adapters()
                .OrderByDescending(n => n.GetIPProperties().UnicastAddresses.Any(u => u.Address.Equals(local)))
                .Select(n => Util.Hex(n.GetPhysicalAddress().GetAddressBytes())).Distinct().ToArray();
        }

        static IEnumerable<NetworkInterface> Adapters() =>
            NetworkInterface.GetAllNetworkInterfaces().Where(n =>
                n.OperationalStatus == OperationalStatus.Up &&
                n.NetworkInterfaceType != NetworkInterfaceType.Loopback &&
                n.GetPhysicalAddress().GetAddressBytes().Length == 6 &&
                n.GetIPProperties().GatewayAddresses.Any(g => g.Address.AddressFamily == AddressFamily.InterNetwork && !g.Address.Equals(IPAddress.Any)));

        public static string[] Addresses() =>
            Adapters().SelectMany(n => n.GetIPProperties().UnicastAddresses)
                .Where(u => u.Address.AddressFamily == AddressFamily.InterNetwork).Select(u => u.Address.ToString()).ToArray();

        /// 이 PC가 연결된 네트워크들의 방송 주소
        public static IEnumerable<IPAddress> Subnets() => Adapters().SelectMany(n => n.GetIPProperties().UnicastAddresses).Where(u => u.Address.AddressFamily == AddressFamily.InterNetwork).Select(u =>
        {
            byte[] a = u.Address.GetAddressBytes(), m = u.IPv4Mask.GetAddressBytes();
            return new IPAddress(a.Select((x, i) => (byte)(x | ~m[i])).ToArray());
        });

        static string Json(object o) => new JavaScriptSerializer().Serialize(o);

        static void Reply(Caller s, int code, object body) => Send(s, code, "application/json; charset=utf-8", Encoding.UTF8.GetBytes(Json(body)));

        static void Send(Caller s, int code, string type, byte[] body, string more = "")
        {
            if (s.Lock != null) { type = "text/plain"; body = Encoding.ASCII.GetBytes(Convert.ToBase64String(PeerTalk.Gcm.Seal(s.Lock, "to-phone\n" + s.Nonce, Encoding.UTF8.GetString(body)))); }
            var h = Encoding.ASCII.GetBytes("HTTP/1.1 " + code + (code == 200 ? " OK" : " Error") + "\r\nContent-Type: " + type +
                "\r\nX-Now: " + NowMs() + "\r\n" + more + (s.Key == null ? "" : "X-Answer: " + Util.Hmac(s.Key, AnswerText(s.Nonce, code, body)) + "\r\n") + "Content-Length: " + body.Length + "\r\nConnection: close\r\n\r\n");
            s.To.Write(h, 0, h.Length);
            // 큰 파일은 나눠 보내서, 느린 와이파이에서도 시간 제한에 걸리지 않게 한다.
            for (int i = 0; i < body.Length; i += 65536) s.To.Write(body, i, Math.Min(65536, body.Length - i));
            s.To.Flush();
        }

        /// role이 null이면 주소를 직접 입력해서 온 것이다. 역할은 앱에서 고른다.
        string Invitation(string lang, string role)
        {
            string T(string text) => WebUtility.HtmlEncode(Words.In(lang, text));
            // 누를 수 있는 것만 버튼으로 보이게 하고, 할 일은 글로만 적는다.
            string Step(string todo, string how) => "<li><b>" + T(todo) + "</b><p>" + how + "</p></li>";
            var app = "href=\"intent://start?" + (role == null ? "" : "role=" + role + "&") + "pc=" + config.PcId + (Addresses().FirstOrDefault() is string at ? "&host=" + at : "") + "#Intent;scheme=pcpower;package=app.pcpower;end\">";
            // 설치하는 동안 브라우저가 페이지를 다시 읽어도 하던 화면이 남게 주소에 #got을 적어 둔다.
            return Page(lang, null,
                "<main><h1>" + T(role == null ? K("이 폰을 PC와 연결할게요") : role == "home" ? K("이 폰을 집에 두는 폰으로 연결할게요") : K("이 폰을 들고 다니는 폰으로 연결할게요")) + "</h1><p>" + T(K("먼저 앱을 설치해 주세요.")) + "</p>" +
                "<nav><a class=b href=/app.apk onclick=\"document.body.className='got';history.replaceState(0,'','#got');scrollTo(0,0)\">" + T(K("앱 받기")) + "</a><a " + app + T(K("이미 설치했어요")) + "</a></nav></main>" +
                "<main class=n><h1>" + T(K("앱을 받고 있어요")) + "</h1><p>" + T(K("다 받으면 이렇게 해 주세요.")) + "</p><ol>" +
                Step(K("알림에서 받은 파일 누르기"), "WakeRidge-v" + Program.Version + ".apk<br>" + T(K("안 보이면 화면 맨 위를 아래로 쓸어내리세요. 브라우저 아래쪽에 '열기'가 나오면 그것을 눌러도 돼요."))) +
                Step(K("설치 허용 켜기"), T(K("처음 한 번만 물어봐요. 설정에서 켠 뒤 뒤로 가세요. 안 물어보면 넘어가세요."))) +
                Step(K("설치하고 열기"), T(K("설치가 끝나면 그 자리에서 열기를 누르세요."))) +
                Step(K("PC 화면에서 허용 누르기"), T(K("이제 연결이 끝나요."))) +
                "</ol><nav class=two><a href=/app.apk>" + T(K("다시 받기")) + "</a><a " + app + T(K("설치했어요")) + "</a></nav></main>" +
                "<script>if(location.hash=='#got')document.body.className='got'</script>");
        }

        static string Page(string lang, string title, string body) =>
            "<!doctype html><html lang=" + lang + "><meta charset=utf-8><meta name=viewport content=\"width=device-width\"><meta name=color-scheme content=\"light dark\"><title>WakeRidge</title><style>" +
            ":root{--back:#f7f5fb;--ink:#211b3d;--sub:#6d6787;--line:#ddd8ea;--paper:#fff;--accent:#6a4bc4;--on:#fff}" +
            "@media(prefers-color-scheme:dark){:root{--back:#18181b;--ink:#f2f2f4;--sub:#a3a3ab;--line:#34343a;--paper:#232327;--accent:#ffb48a;--on:#2b1a12}}" +
            "*{box-sizing:border-box}body{font:17px/1.5 Pretendard,sans-serif;margin:0;word-break:keep-all;overflow-wrap:anywhere;color:var(--ink);background:var(--back)}" +
            "main{display:flex;flex-direction:column;min-height:100vh;min-height:100svh;max-width:480px;margin:auto;padding:48px 24px 28px}.n,.got main{display:none}.got .n{display:flex}" +
            "h1{font-size:28px;line-height:1.35;margin:0 0 10px}p{margin:0;color:var(--sub)}nav{display:grid;gap:12px;margin-top:auto;padding-top:28px}.two{grid-template-columns:1fr 1fr}" +
            "a{display:block;padding:13px 8px;text-align:center;text-decoration:none;border-radius:12px;border:1px solid var(--line);background:var(--paper);color:var(--ink);font-size:16px}.b{padding:18px;border:0;background:var(--accent);color:var(--on);font-size:20px;font-weight:bold}" +
            "ol{list-style:none;counter-reset:n;margin:30px 0 0;padding:0}li{counter-increment:n;position:relative;padding:0 0 24px 46px}li:last-child{padding-bottom:0}" +
            "li:before{content:counter(n);position:absolute;left:0;top:-1px;width:30px;height:30px;line-height:30px;text-align:center;border-radius:50%;background:var(--accent);color:var(--on);font-size:15px;font-weight:bold}" +
            "li:not(:last-child):after{content:'';position:absolute;left:14px;top:35px;bottom:7px;width:2px;background:var(--line)}li b{font-size:18px}li p{margin-top:2px;font-size:15px}" +
            "</style><body>" + (title == null ? "" : "<main><h1>" + WebUtility.HtmlEncode(Words.In(lang, title)) + "</h1></main>") + body + "</body></html>";

        class Request
        {
            public string Method, Path, Body = "";
            readonly Dictionary<string, string> headers = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            public void Tell(string n, string v) => headers[n] = v;
            public string Header(string n) => headers.TryGetValue(n, out var v) ? v : null;

            public static Request Read(NetworkStream s)
            {
                var deadline = DateTime.UtcNow.AddSeconds(10);
                var head = new MemoryStream();
                int state = 0;
                while (state < 4)
                {
                    int b = s.ReadByte();
                    if (b < 0 || head.Length > 8192 || DateTime.UtcNow > deadline) return null;
                    head.WriteByte((byte)b);
                    state = b == (state % 2 == 0 ? '\r' : '\n') ? state + 1 : (b == '\r' ? 1 : 0);
                }
                var lines = Encoding.UTF8.GetString(head.ToArray()).Split(new[] { "\r\n" }, StringSplitOptions.None);
                var first = lines[0].Split(' ');
                if (first.Length < 2) return null;
                var r = new Request { Method = first[0], Path = first[1] };
                foreach (var l in lines.Skip(1))
                {
                    int i = l.IndexOf(':');
                    if (i > 0) r.headers[l.Substring(0, i).Trim()] = l.Substring(i + 1).Trim();
                }
                int len = 0;
                var cl = r.Header("content-length");
                if (cl != null && (!int.TryParse(cl, out len) || len < 0 || len > 131072)) return null;
                var body = new byte[len];
                for (int got = 0; got < len;)
                {
                    int n = s.Read(body, got, len - got);
                    if (n <= 0 || DateTime.UtcNow > deadline) return null;
                    got += n;
                }
                r.Body = Encoding.UTF8.GetString(body);
                return r;
            }
        }
    }
}
