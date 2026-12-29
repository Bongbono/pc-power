using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using System.Web.Script.Serialization;
using static PcPower.Words;

namespace PcPower
{
    /// 이 PC와 같은 폰을 들고 다니는 사람의 다른 PC. 또는 AI가 이 PC를 다룰 수 있게 해 주는 다른 장소의 집에 두는 폰(Kind가 home)
    /// 들고 다니는 폰이 알려 준다. Key는 두 기기만 아는 비밀이다.
    public class Peer
    {
        /// 알려 준 폰(PairedPhone.Id)
        public string By { get; set; }
        public string Id { get; set; }
        public string Kind { get; set; }
        public string Name { get; set; }
        public string PlaceId { get; set; }
        public string Place { get; set; }
        public List<string> Macs { get; set; } = new List<string>();
        public string Mode { get; set; }
        /// 그 PC의 집에 두는 폰에 닿는 주소들
        public List<string> Relays { get; set; } = new List<string>();
        public string Key { get; set; }
        /// none이면 랜선이 없고, apart면 그곳의 집에 두는 폰과 네트워크가 다르다.
        public string Cable { get; set; }
        /// 그 PC가 다른 PC의 연결을 막아 두었으면, 그것을 안 시각. 목록에서 숨기고, 다시 받아 주면 0으로 돌린다.
        public long OffAt { get; set; }
        [ScriptIgnore] public string KeyId => Util.Hmac(Key, "id").Substring(0, 16);
    }

    /// 다른 PC에 전할 일. 그 PC가 꺼져 있으면 켜질 때까지 맡아 둔다.
    public class Errand
    {
        public Peer To { get; set; }
        /// /cut(잃어버린 폰 끊기) 또는 /swap(폰 바꾸기)
        public string Path { get; set; }
        /// 끊거나 바꿀 폰의 번호(PairedPhone.Phone)
        public string Phone { get; set; }
        /// 바꿀 때, 새 폰의 이 PC에서의 이름표
        public string For { get; set; }
        public long At { get; set; }
    }

    /// 폰을 바꿀 때 새 폰에 넘겨줄 다른 PC의 연결
    public class Gift
    {
        public string For { get; set; }
        public string Device { get; set; }
        public string Key { get; set; }
        public string Room { get; set; }
        public Peer Pc { get; set; }
    }

    /// 다른 PC와 이야기한다. 같은 네트워크에 있으면 바로, 아니면 그곳의 집에 두는 폰을 거친다.
    static class PeerTalk
    {
        /// 상대가 요청을 거절했을 때. Message는 상대가 보낸 오류 이름
        public class Refused : Exception { public Refused(string why) : base(why) { } }
        /// 닿지 않는다.
        public class Silent : IOException { public Silent(string why) : base(why) { } }

        // ---- 같은 네트워크에서 찾기 ----

        /// 같은 네트워크에서 켜져 있는 PC들의 주소
        public static Dictionary<string, IPEndPoint> Discover(int waitMs, ICollection<string> wanted)
        {
            var found = new Dictionary<string, IPEndPoint>();
            using (var u = new UdpClient(new IPEndPoint(IPAddress.Any, 0)) { EnableBroadcast = true })
            {
                var ask = Encoding.ASCII.GetBytes("PCPOWER?");
                foreach (var to in Broadcasts()) try { u.Send(ask, ask.Length, new IPEndPoint(to, Server.Port)); } catch (SocketException) { }
                var end = DateTime.UtcNow.AddMilliseconds(waitMs);
                while (true)
                {
                    int left = (int)(end - DateTime.UtcNow).TotalMilliseconds;
                    if (left <= 0 || wanted.All(found.ContainsKey)) break;
                    u.Client.ReceiveTimeout = left;
                    try
                    {
                        var from = new IPEndPoint(IPAddress.Any, 0);
                        var o = Json(Encoding.UTF8.GetString(u.Receive(ref from)));
                        found[(string)o["id"]] = new IPEndPoint(from.Address, Convert.ToInt32(o["port"]));
                    }
                    catch (SocketException) { break; }
                    catch (Exception e) when (e is KeyNotFoundException || e is InvalidCastException || e is FormatException) { }
                }
            }
            return found;
        }

        static IEnumerable<IPAddress> Broadcasts() => Server.Subnets().Concat(new[] { IPAddress.Broadcast }).Concat(Power.DryRun ? new[] { IPAddress.Loopback } : new IPAddress[0]).Distinct();

        /// 켜기 신호를 이 PC가 연결된 네트워크에 보낸다.
        public static void Wake(IEnumerable<string> macs)
        {
            using (var u = new UdpClient(new IPEndPoint(IPAddress.Any, 0)) { EnableBroadcast = true })
                for (int round = 0; round < 3; round++)
                {
                    if (round > 0) Thread.Sleep(150);
                    foreach (var mac in macs.Where(m => m.Length == 12 && m.All(Uri.IsHexDigit)))
                    {
                        var p = Enumerable.Repeat((byte)255, 6).Concat(Enumerable.Repeat(Util.Unhex(mac), 16).SelectMany(x => x)).ToArray();
                        foreach (var to in Broadcasts()) foreach (var port in new[] { 9, 7 }) try { u.Send(p, p.Length, new IPEndPoint(to, port)); } catch (SocketException) { }
                    }
                }
        }

        // ---- 바로 묻기 ----

        /// 잠근 요청을 모르는 v1.0.0의 PC들과, 그것을 알게 된 시각. 업데이트했을 수 있으니 10분마다 다시 잠가서 물어본다.
        static readonly System.Collections.Concurrent.ConcurrentDictionary<string, long> plain = new System.Collections.Concurrent.ConcurrentDictionary<string, long>();

        /// 폰이 PC에 물을 때와 같은 방법으로 잠그고 서명한다. 닿지 않으면 Silent
        public static Dictionary<string, object> Direct(IPEndPoint at, Peer p, string method, string path, string body = "")
        {
            long offset = 0;
            bool clear = plain.TryGetValue(p.Id, out var since) && Server.NowMs() - since < 600000;
            for (int go = 0; ; go++)
            {
                string time = (Server.NowMs() + offset).ToString(), nonce = Util.RandomHex(12), answer, proof; int code;
                string how = clear ? method : "POST", where = clear ? path : Server.SealedPath;
                var key = clear ? null : Server.LanKey(p.Key);
                var text = clear ? body : Convert.ToBase64String(Gcm.Seal(key, "to-pc\n" + nonce, new JavaScriptSerializer().Serialize(new { method, path, body, about = new Dictionary<string, string>() })));
                try
                {
                    var r = (HttpWebRequest)WebRequest.Create("http://" + at + where);
                    r.Method = how; r.Proxy = null; r.Timeout = 2500; r.ReadWriteTimeout = 6000; r.KeepAlive = false;
                    r.Headers["X-Device"] = "peer-" + p.KeyId; r.Headers["X-Time"] = time; r.Headers["X-Nonce"] = nonce; r.Headers["X-Version"] = Program.Version;
                    r.Headers["X-Sign"] = Util.Hmac(p.Key, how + "\n" + where + "\n" + time + "\n" + nonce + "\n" + text);
                    if (how == "POST") Body(r, text);
                    using (var a = Answer(r)) { code = (int)a.StatusCode; proof = a.Headers["X-Answer"]; answer = Read(a); }
                }
                catch (WebException e) { throw new Silent(e.Message); }
                // 서명이 없으면 그 PC가 보낸 답이 아닐 수 있다.
                if (!Util.SameText(proof, Util.Hmac(p.Key, Server.AnswerText(nonce, code, Encoding.UTF8.GetBytes(answer))))) throw new Silent("서명이 없는 답");
                if (!clear && !answer.StartsWith("{", StringComparison.Ordinal))
                {
                    try { answer = Gcm.Open(key, "to-phone\n" + nonce, Convert.FromBase64String(answer)); } catch (FormatException) { answer = null; }
                    if (answer == null) throw new Silent("답을 읽을 수 없음");
                }
                else if (!clear && code == 404) { plain[p.Id] = Server.NowMs(); clear = true; go--; continue; }
                var o = Json(answer);
                if (code == 200) return o;
                var why = o.TryGetValue("error", out var w) ? w as string ?? "" : "";
                if (why != "clock" || go > 0) throw new Refused(why);
                offset = Convert.ToInt64(o["now"]) - Server.NowMs();
            }
        }

        static void Body(HttpWebRequest r, string body)
        {
            var b = Encoding.UTF8.GetBytes(body);
            r.ContentLength = b.Length;
            using (var s = r.GetRequestStream()) s.Write(b, 0, b.Length);
        }
        static HttpWebResponse Answer(HttpWebRequest r)
        {
            try { return (HttpWebResponse)r.GetResponse(); }
            catch (WebException e) when (e.Response is HttpWebResponse a) { return a; }
        }
        static string Read(HttpWebResponse a) { using (var t = new StreamReader(a.GetResponseStream(), Encoding.UTF8)) return t.ReadToEnd(); }
        static Dictionary<string, object> Json(string text)
        {
            try { return new JavaScriptSerializer().Deserialize<Dictionary<string, object>>(text) ?? new Dictionary<string, object>(); }
            catch (Exception e) when (e is ArgumentException || e is InvalidOperationException) { return new Dictionary<string, object>(); }
        }

        // ---- 집에 두는 폰을 거쳐 묻기 ----

        /// 집에 두는 폰의 시계가 이 PC보다 얼마나 빠른지
        static readonly System.Collections.Concurrent.ConcurrentDictionary<string, long> clocks = new System.Collections.Concurrent.ConcurrentDictionary<string, long>();

        /// 폰의 앱(Relay.kt)과 같은 방법으로 잠근다. 인터넷을 거쳐도 내용을 볼 수 없다.
        /// within을 주면 그 시간(ms)이 지난 뒤에 닿은 요청은 집에 두는 폰이 하지 않는다. 한참 뒤에 갑자기 꺼지지 않게 한다.
        public static Dictionary<string, object> Relay(Peer p, string path, string body = "", int within = 0)
        {
            long till = Server.NowMs() + within;
            // 그 폰의 시계를 아직 모르면 먼저 묻는다.
            if (within > 0 && !clocks.ContainsKey(p.KeyId)) try { Relay(p, "/now"); } catch (Refused e) when (e.Message == "not_found") { }
            if (within > 0 && Server.NowMs() > till) throw new Silent("너무 늦음");
            var key = Util.Unhex(Util.Hmac(p.Key, "seal"));
            long offset = 0;
            for (int go = 0; ; go++)
            {
                var id = Util.RandomHex(12);
                var ask = new Dictionary<string, object> { ["id"] = id, ["t"] = Server.NowMs() + offset, ["do"] = path, ["body"] = body };
                if (within > 0 && clocks.TryGetValue(p.KeyId, out var fast)) ask["till"] = till + fast;
                var sealed_ = Convert.ToBase64String(Gcm.Seal(key, "to-relay", new JavaScriptSerializer().Serialize(ask)));
                byte[] raw;
                try { raw = Convert.FromBase64String(Post(p.Relays, sealed_)); } catch (FormatException) { throw new Silent("답을 읽을 수 없음"); }
                var text = Gcm.Open(key, "to-phone", raw);
                var o = text == null ? null : Json(text);
                if (o == null || !o.TryGetValue("re", out var re) || re as string != id) throw new Silent("답을 읽을 수 없음");
                if (o.TryGetValue("now", out var now)) clocks[p.KeyId] = Convert.ToInt64(now) - Server.NowMs();
                var why = o.TryGetValue("error", out var w) ? w as string ?? "" : "";
                if (why == "") return o;
                if (why != "clock" || go > 0) throw new Refused(why);
                offset = Convert.ToInt64(o["now"]) - Server.NowMs();
            }
        }

        static string Post(IEnumerable<string> addresses, string body)
        {
            var last = "주소가 없음";
            foreach (var a in addresses)
                try
                {
                    var r = (HttpWebRequest)WebRequest.Create(a + "/m");
                    r.Method = "POST"; r.Timeout = 12000; r.ReadWriteTimeout = 25000; r.ContentType = "text/plain"; r.KeepAlive = false;
                    if (a.StartsWith("http://127.")) r.Proxy = null;
                    Body(r, body);
                    using (var x = Answer(r))
                    {
                        if (x.StatusCode == HttpStatusCode.OK) return Read(x);
                        if (x.StatusCode == HttpStatusCode.Forbidden) throw new Refused("not_paired");
                        last = ((int)x.StatusCode).ToString();
                    }
                }
                catch (WebException e) { last = e.Message; }
                catch (IOException e) { last = e.Message; }
            throw new Silent(last);
        }

        /// AES-256-GCM. .NET Framework에는 없어서, 윈도우의 AES로 만든다.
        internal static class Gcm
        {
            static readonly RandomNumberGenerator random = RandomNumberGenerator.Create();

            public static byte[] Seal(byte[] key, string label, string text)
            {
                var iv = new byte[12]; random.GetBytes(iv);
                using (var c = new Box(key, iv))
                {
                    var data = c.Mix(Encoding.UTF8.GetBytes(text));
                    return iv.Concat(data).Concat(c.Tag(Encoding.UTF8.GetBytes(label), data)).ToArray();
                }
            }

            /// 우리 키로 잠근 글이 아니면 null
            public static string Open(byte[] key, string label, byte[] raw)
            {
                if (raw.Length < 28) return null;
                using (var c = new Box(key, raw.Take(12).ToArray()))
                {
                    var data = raw.Skip(12).Take(raw.Length - 28).ToArray();
                    var tag = c.Tag(Encoding.UTF8.GetBytes(label), data);
                    int diff = 0;
                    for (int i = 0; i < 16; i++) diff |= tag[i] ^ raw[raw.Length - 16 + i];
                    return diff == 0 ? Encoding.UTF8.GetString(c.Mix(data)) : null;
                }
            }

            class Box : IDisposable
            {
                readonly Aes aes = Aes.Create();
                readonly ICryptoTransform one;
                readonly byte[] iv;
                public Box(byte[] key, byte[] iv) { aes.Mode = CipherMode.ECB; aes.Padding = PaddingMode.None; aes.Key = key; one = aes.CreateEncryptor(); this.iv = iv; }
                public void Dispose() { one.Dispose(); aes.Dispose(); }

                byte[] Block(uint n)
                {
                    var b = new byte[16]; Array.Copy(iv, b, 12); Put(b, 12, n);
                    return one.TransformFinalBlock(b, 0, 16);
                }
                static void Put(byte[] b, int at, uint v) { for (int i = 0; i < 4; i++) b[at + i] = (byte)(v >> (24 - 8 * i)); }

                public byte[] Mix(byte[] data)
                {
                    var to = new byte[data.Length];
                    for (int i = 0; i < data.Length; i += 16)
                    {
                        var pad = Block((uint)(i / 16 + 2));
                        for (int j = i; j < Math.Min(i + 16, data.Length); j++) to[j] = (byte)(data[j] ^ pad[j - i]);
                    }
                    return to;
                }

                public byte[] Tag(byte[] label, byte[] data)
                {
                    var h = one.TransformFinalBlock(new byte[16], 0, 16);
                    ulong h1 = Big(h, 0), h2 = Big(h, 8), y1 = 0, y2 = 0;
                    void Add(byte[] b)
                    {
                        for (int i = 0; i < b.Length; i += 16)
                        {
                            var x = new byte[16]; Array.Copy(b, i, x, 0, Math.Min(16, b.Length - i));
                            y1 ^= Big(x, 0); y2 ^= Big(x, 8);
                            Multiply(ref y1, ref y2, h1, h2);
                        }
                    }
                    Add(label); Add(data);
                    y1 ^= (ulong)label.Length * 8; y2 ^= (ulong)data.Length * 8;
                    Multiply(ref y1, ref y2, h1, h2);
                    var tag = Block(1);
                    for (int i = 0; i < 8; i++) { tag[i] ^= (byte)(y1 >> (56 - 8 * i)); tag[8 + i] ^= (byte)(y2 >> (56 - 8 * i)); }
                    return tag;
                }

                static ulong Big(byte[] b, int at) { ulong v = 0; for (int i = 0; i < 8; i++) v = v << 8 | b[at + i]; return v; }
                static void Multiply(ref ulong x1, ref ulong x2, ulong v1, ulong v2)
                {
                    ulong z1 = 0, z2 = 0;
                    for (int i = 0; i < 128; i++)
                    {
                        if (((i < 64 ? x1 >> (63 - i) : x2 >> (127 - i)) & 1) == 1) { z1 ^= v1; z2 ^= v2; }
                        bool low = (v2 & 1) == 1;
                        v2 = v2 >> 1 | v1 << 63; v1 >>= 1;
                        if (low) v1 ^= 0xE100000000000000UL;
                    }
                    x1 = z1; x2 = z2;
                }
            }
        }
    }

    /// 화면에 보여 줄 다른 PC 하나의 지금 모습
    class PeerView
    {
        public Peer Pc;
        /// 켜져 있으면 참, 꺼져 있으면 거짓, 모르면 null
        public bool? On;
        /// 켜거나 끄라고 한 뒤 기다리는 중이면 그 목표와 마감
        public bool? Goal;
        public long Until;
        /// 남은 초. 모르면 -1
        public int Left = -1;
        /// 이어서 답하지 않은 횟수
        public int Missed;
        /// 마지막 일의 결과나 켜지지 않은 이유
        public string Note = "";
    }

    /// 다른 PC들의 상태를 보고, 켜고 끄고, 맡아 둔 일을 전한다.
    class PeerBook
    {
        readonly Config config;
        readonly Dictionary<string, PeerView> views = new Dictionary<string, PeerView>();
        Dictionary<string, IPEndPoint> near = new Dictionary<string, IPEndPoint>();
        /// 상태가 바뀌었다. 화면 스레드가 아니다.
        public event Action Changed;
        int busy;
        long farAt;

        public PeerBook(Config c) { config = c; }

        /// 켜고 끌 수 있는 PC들. 연결을 막아 둔 PC는 뺀다.
        public PeerView[] List() => All().Where(v => v.Pc.OffAt == 0).ToArray();

        /// 같은 PC를 여러 폰이 알려 줬으면 하나로 본다.
        PeerView[] All()
        {
            var all = config.ListPeers().Where(p => p.Kind == "pc" && p.Id != config.PcId).GroupBy(p => p.Id).Select(g => g.Last()).ToArray();
            lock (views)
            {
                foreach (var gone in views.Keys.Where(k => all.All(p => p.Id != k)).ToList()) views.Remove(gone);
                return all.Select(p => { if (!views.TryGetValue(p.Id, out var v)) views[p.Id] = v = new PeerView(); v.Pc = p; return v; }).ToArray();
            }
        }

        /// 창이 열려 있는 동안 몇 초마다 부른다. 뒤에서 돌고, 앞의 것이 끝나지 않았으면 그냥 넘어간다.
        public void Look(bool now = false)
        {
            var all = All();
            if (all.Length == 0 || Interlocked.Exchange(ref busy, 1) == 1) return;
            ThreadPool.QueueUserWorkItem(_ =>
            {
                try
                {
                    Find(all.Select(v => v.Pc.Id).ToArray());
                    // 인터넷을 거치는 것은 30초마다만 묻는다. 기다리는 일이 있으면 바로 묻는다.
                    bool far = now || Server.NowMs() - farAt > 30000;
                    if (far) farAt = Server.NowMs();
                    System.Threading.Tasks.Parallel.ForEach(all, v => One(v, far || v.Goal != null || v.On == null));
                }
                catch (Exception e) { Util.Log("다른 PC를 살펴보지 못함: " + e.Message); }
                finally { busy = 0; }
                Changed?.Invoke();
            });
        }

        void Find(string[] ids)
        {
            try { near = PeerTalk.Discover(900, ids); } catch (SocketException e) { near = new Dictionary<string, IPEndPoint>(); Util.Log("다른 PC를 찾지 못함: " + e.Message); }
        }

        void One(PeerView v, bool far)
        {
            Dictionary<string, object> s = null;
            bool? on = null; bool asked = false;
            try
            {
                if (near.TryGetValue(v.Pc.Id, out var at)) { s = PeerTalk.Direct(at, v.Pc, "GET", "/peer/status"); on = true; asked = true; }
            }
            catch (PeerTalk.Silent) { }
            catch (PeerTalk.Refused e) { asked = true; Gone(v, e.Message); return; }
            if (!asked && v.Pc.Relays.Count > 0)
            {
                if (!far) return;
                try { s = PeerTalk.Relay(v.Pc, "/status"); on = (bool)s["on"]; asked = true; }
                catch (PeerTalk.Silent) { }
                catch (PeerTalk.Refused e) { if (e.Message != "not_paired") Util.Log("다른 PC의 상태를 묻지 못함: " + e.Message); }
            }
            // 다시 받아 준다. 집에 두는 폰은 막은 것을 1분쯤 늦게 알 수 있어, 그 폰을 거친 답은 조금 지난 뒤부터 믿는다.
            if (s != null && v.Pc.OffAt != 0 && (v.Pc.Relays.Count == 0 || near.ContainsKey(v.Pc.Id) || Server.NowMs() - v.Pc.OffAt > 150000)) config.HidePeer(v.Pc.Id, false);
            // 집에 두는 폰이 없는 PC는 같은 네트워크에서 보이지 않으면 꺼진 것으로 본다.
            if (!asked && (v.Pc.Relays.Count == 0 || v.Pc.PlaceId == config.PlaceId)) { on = false; asked = true; }
            lock (views)
            {
                v.Left = -1;
                if (s != null)
                {
                    if (s.TryGetValue("mode", out var mode) && Power.IsMode(mode as string)) v.Pc.Mode = (string)mode;
                    if (s.TryGetValue("cable", out var cable)) v.Pc.Cable = cable as string;
                    if (s.TryGetValue("left", out var left)) v.Left = Convert.ToInt32(left);
                }
                // 켜져 있던 PC가 한 번 답하지 않은 것만으로는 꺼졌다고 하지 않는다.
                if (on == true) v.Missed = 0; else if (on == false && v.On == true && ++v.Missed < 2) on = true;
                v.On = on;
                if (v.Goal == null) return;
                bool Told(string k) => s != null && s.TryGetValue(k, out var x) && x is bool b && b;
                if (on == v.Goal)
                {
                    // 그 PC의 사용 이력에 이 PC가 켰다고 적게 한다.
                    if (on == true && near.TryGetValue(v.Pc.Id, out var up)) ThreadPool.QueueUserWorkItem(_ => { try { PeerTalk.Direct(up, v.Pc, "POST", "/peer/woke"); } catch (PeerTalk.Silent) { } catch (PeerTalk.Refused) { } });
                    v.Goal = null; v.Note = "";
                }
                else if (v.Goal == false && Told("canceled")) { v.Goal = null; v.Note = "canceled"; }
                else if (v.Goal == false && Told("awake")) { v.Goal = null; v.Note = "awake"; }
                else if (Server.NowMs() > v.Until) { v.Note = v.Goal == true ? "late" : "stays"; v.Goal = null; }
            }
        }

        /// 켜거나 끄지 못한 까닭. 없으면 빈 글자
        public string Say(string note) => note == "late" ? L("안 켜졌어요") : note == "stays" ? L("안 꺼졌어요") : note == "canceled" ? L("그 PC에서 취소했어요") : note == "awake" ? L("다른 프로그램이 절전을 막고 있어요") : note == "silent" || note == "refused" ? L("연결하지 못했어요") : "";

        /// 상대가 이 PC를 지금은 받아 주지 않는다. 지우면 다시 받아 줄 때 돌아오지 못하므로 숨기기만 한다.
        void Gone(PeerView v, string why)
        {
            if (why == "peers_off") { if (v.Pc.OffAt == 0) Util.Log("다른 PC가 연결을 막음: " + v.Pc.Name + " " + why); config.HidePeer(v.Pc.Id, true); }
        }

        public void Turn(PeerView v, bool on)
        {
            lock (views) { if (v.Goal != null) return; v.Goal = on; v.Until = Server.NowMs() + 90000; v.Note = ""; v.Missed = 0; v.Left = -1; }
            ThreadPool.QueueUserWorkItem(_ =>
            {
                string bad = null;
                try { if (on) WakeUp(v.Pc); else TurnOff(v.Pc); }
                catch (PeerTalk.Refused e) { bad = e.Message == "peers_off" || e.Message == "not_paired" ? "refused" : "silent"; Util.Log("다른 PC가 거절함: " + e.Message); if (bad == "refused") Gone(v, e.Message); }
                catch (PeerTalk.Silent e) { bad = "silent"; Util.Log("다른 PC에 닿지 않음: " + e.Message); }
                if (bad != null) lock (views) { v.Goal = null; v.Note = bad; }
                Changed?.Invoke();
                Look(true);
            });
        }

        /// 신호는 답이 없으므로, 이 PC와 그곳의 집에 두는 폰이 모두 보낸다.
        static void WakeUp(Peer p)
        {
            bool sent = false;
            try { PeerTalk.Wake(p.Macs); sent = p.Macs.Count > 0; } catch (SocketException) { }
            if (p.Relays.Count == 0) { if (!sent) throw new PeerTalk.Silent("신호를 보내지 못함"); return; }
            try { PeerTalk.Relay(p, "/wake"); } catch (Exception e) when (sent && (e is PeerTalk.Silent || e is PeerTalk.Refused)) { Util.Log("집에 두는 폰을 거친 켜기 실패: " + e.Message); }
        }

        void TurnOff(Peer p)
        {
            var mode = Power.IsMode(p.Mode) ? p.Mode : "sleep";
            if (near.TryGetValue(p.Id, out var at)) try { PeerTalk.Direct(at, p, "POST", "/peer/do/" + mode); return; } catch (PeerTalk.Silent) { }
            PeerTalk.Relay(p, "/do/" + mode, "", 15000);
        }

        // ---- 맡아 둔 일 ----

        Timer errands;
        int running;
        /// 잃어버린 폰을 끊는 일은 꺼져 있던 PC가 켜질 때까지 되풀이한다.
        public void Start() { errands = errands ?? new Timer(_ => Deliver(), null, 5000, 60000); }
        public void DeliverNow() => ThreadPool.QueueUserWorkItem(_ => Deliver());

        void Deliver()
        {
            var all = config.ListErrands();
            if (all.Length == 0 || Interlocked.Exchange(ref running, 1) == 1) return;
            try
            {
                Dictionary<string, IPEndPoint> at;
                try { at = PeerTalk.Discover(900, all.Select(e => e.To.Id).ToArray()); } catch (SocketException) { at = new Dictionary<string, IPEndPoint>(); }
                foreach (var e in all)
                {
                    // 한 달이 지나도 닿지 않으면 그만둔다.
                    if (Server.NowMs() - e.At > 30L * 86400000) { config.Done(e, null); continue; }
                    try { config.Done(e, Send(e, at.TryGetValue(e.To.Id, out var to) ? to : null)); }
                    catch (PeerTalk.Refused x) { Util.Log("다른 PC가 거절함: " + e.Path + " " + x.Message); if (x.Message != "pc_unreachable") config.Done(e, null); }
                    catch (PeerTalk.Silent) { }
                }
            }
            catch (Exception e) { Util.Log("다른 PC에 전하지 못함: " + e.Message); }
            finally { running = 0; }
            Changed?.Invoke();
        }

        /// 폰을 바꾸는 일이면 새 폰에 넘겨줄 연결을 돌려준다.
        Gift Send(Errand e, IPEndPoint at)
        {
            var body = new Dictionary<string, object> { ["phone"] = e.Phone };
            var fresh = e.Path == "/swap" ? config.Find(e.For) : null;
            string key = Util.RandomHex(32), salt = Util.RandomHex(12);
            if (e.Path == "/swap")
            {
                if (fresh == null) return null; // 그 사이에 새 폰도 끊었다.
                body["new"] = fresh.Phone; body["name"] = fresh.Name; body["nameAt"] = fresh.NameAt; body["salt"] = salt;
                body["key"] = Util.Mask(key, e.To.Key, "swap\n" + salt + "\nkey");
            }
            var text = new JavaScriptSerializer().Serialize(body);
            var o = at != null ? PeerTalk.Direct(at, e.To, "POST", "/peer" + e.Path, text) : e.To.Relays.Count > 0 ? PeerTalk.Relay(e.To, e.Path, text) : throw new PeerTalk.Silent("같은 네트워크에 없음");
            if (fresh == null) return null;
            return new Gift { For = fresh.Id, Device = (string)o["device"], Key = key, Room = Util.Mask((string)o["room"], e.To.Key, "swap\n" + salt + "\nroom"), Pc = e.To };
        }
    }
}
