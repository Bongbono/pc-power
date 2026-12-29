using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Security.Cryptography;
using System.Text;
using System.Web.Script.Serialization;
using static PcPower.Words;

namespace PcPower
{
    public class PairedPhone
    {
        public string Id { get; set; }
        public string Phone { get; set; }
        /// home(집에 두는 폰) 또는 carry(들고 다니는 폰)
        public string Role { get; set; }
        /// 애칭. NameAt은 바꾼 시각이고, 기기마다 이름이 다르면 나중에 바꾼 쪽이 이긴다.
        public string Name { get; set; }
        public long NameAt { get; set; }
        public string Key { get; set; }
        public string PairedAt { get; set; }
        /// 들고 다니는 폰이 이어 준, 이미 쓰던 집에 두는 폰이면 참
        public bool Shared { get; set; }
    }

    public class Config
    {
        /// 업데이트 목록에서 본 가장 높은 버전. 이보다 낮은 목록은 받지 않는다.
        public string NewestSeen { get; set; } = "";
        public string PcId { get; set; } = Util.RandomHex(8);
        /// 이 PC의 애칭
        public string Name { get; set; } = Environment.MachineName;
        public long NameAt { get; set; }
        /// 이 PC가 있는 곳. 같은 집에 두는 폰을 쓰는 PC끼리 같다.
        public string PlaceId { get; set; } = Util.RandomHex(8);
        public string Place { get; set; } = L("우리 집");
        public long PlaceAt { get; set; }
        /// 집에 둘 폰이 없다고 했으면 참. 집 안에서만 쓴다.
        public bool NoHomePhone { get; set; }
        /// 켜기 시험 중이면 시험한 끄기 방식
        public string WakeTest { get; set; }
        /// 마지막 켜기 시험에서 켜지지 않았으면 참
        public bool WakeFailed { get; set; }
        /// 켜기 시험에 성공한 날
        public string WakeOk { get; set; }
        /// 메인폰과 중계폰이 함께 쓰는 비밀 키. 연결된 휴대폰끼리만 안다.
        public string Room { get; set; } = Util.RandomHex(32);
        /// 끄기 방식: sleep, hibernate, shutdown
        public string Mode { get; set; } = "sleep";
        /// 집에 두고 밖에서 온 요청을 전하는 중계폰과, 그 폰에 닿는 주소들
        public string RelayPhone { get; set; }
        public List<string> RelayAddresses { get; set; } = new List<string>();
        public bool FirewallAsked { get; set; }
        /// 방화벽에서 허용할지 물어본 실행 파일들. 거절했으면 FirewallRefused도 참
        public List<string> FirewallPaths { get; set; } = new List<string>();
        public bool FirewallRefused { get; set; }
        /// 개인정보 처리방침에 동의했으면 참
        public bool Agreed { get; set; }
        /// 처음 안내를 마쳤으면 참. GuideStep은 어디까지 봤는지
        public bool Guided { get; set; }
        public int GuideStep { get; set; }
        /// 시작 메뉴에 만든 바로가기의 이름
        public string Shortcut { get; set; }
        /// 윈도우와 함께 시작할 때 창 없이 트레이에만 있는다.
        public bool StartHidden { get; set; } = true;
        /// 창을 닫아도 계속 실행된다는 알림을 이미 보여 줬으면 참
        public bool TrayTold { get; set; }
        /// 화면 모드: auto(기기 설정 따르기), light, dark
        public string Theme { get; set; } = "auto";
        /// 언어: auto(기기 설정 따르기), ko, en
        public string Language { get; set; } = "auto";
        public bool ForceClose { get; set; }
        /// 새 버전을 스스로 설치한다.
        public bool AutoUpdate { get; set; } = true;
        /// 새 버전을 며칠마다 확인할지와, 마지막으로 확인한 시각
        public int UpdateDays { get; set; } = 7;
        public long UpdateCheckedAt { get; set; }
        /// 바뀐 점을 마지막으로 보여 준 버전
        public string SeenVersion { get; set; }
        public List<PairedPhone> Phones { get; set; } = new List<PairedPhone>();
        /// 집에 두는 폰이 알려 준 연결된 AI들과, AI에 넣을 주소. 주소가 비어 있으면 아직 연결할 수 없다.
        public List<AiInfo> Ais { get; set; } = new List<AiInfo>();
        public string AiUrl { get; set; } = "";
        /// 폰에 아직 전하지 못한 일
        public List<AiOrder> AiOrders { get; set; } = new List<AiOrder>();

        /// 다른 PC가 이 PC를 켜고 끄지 못하게 했으면 참
        public bool Alone { get; set; }
        /// 들고 다니는 폰들이 알려 준 다른 PC들
        public List<Peer> Peers { get; set; } = new List<Peer>();
        public List<Errand> Errands { get; set; } = new List<Errand>();
        public List<Gift> Gifts { get; set; } = new List<Gift>();

        public Peer[] ListPeers() { lock (Gate) return Peers.ToArray(); }
        public Errand[] ListErrands() { lock (Gate) return Errands.ToArray(); }
        /// 이 PC에 요청할 수 있는 다른 PC나 장소
        public Peer Guest(string keyId) => ListPeers().FirstOrDefault(p => Util.SameText(p.KeyId, keyId));
        public void SetPeers(string by, List<Peer> all) 
        {
            lock (Gate) { foreach (var p in all) p.OffAt = Peers.FirstOrDefault(q => q.Id == p.Id && q.Kind == p.Kind)?.OffAt ?? 0; Peers.RemoveAll(p => p.By == by); Peers.AddRange(all); }
            Save();
        }
        /// 저장은 숨기거나 다시 보일 때만 한다.
        public void HidePeer(string id, bool off)
        {
            bool changed = false;
            lock (Gate) foreach (var p in Peers.Where(p => p.Id == id && p.Kind == "pc")) { changed |= (p.OffAt != 0) != off; p.OffAt = off ? Server.NowMs() : 0; }
            if (changed) Save();
        }

        /// 다른 PC들을 장소별로 나눈다. 이 PC가 있는 장소가 맨 앞이다. 집에 두는 폰이 없는 PC는 장소를 이름으로만 안다.
        internal List<KeyValuePair<string, List<PeerView>>> ByPlace(IEnumerable<PeerView> all)
        {
            var mine = HomePhone != null;
            var groups = new List<(string id, string name, List<PeerView> pcs)> { (mine ? PlaceId : "", Place, new List<PeerView>()) };
            foreach (var v in all.OrderBy(v => v.Pc.Relays.Count == 0))
            {
                var p = v.Pc;
                int at = groups.FindIndex(g => p.Relays.Count > 0 && g.id != "" ? g.id == p.PlaceId : g.name == p.Place);
                if (at < 0) { groups.Add((p.Relays.Count > 0 ? p.PlaceId : "", p.Place, new List<PeerView>())); at = groups.Count - 1; }
                groups[at].pcs.Add(v);
            }
            // 이름이 같은 다른 장소는 번호를 붙여 구별한다.
            return groups.Select((g, i) => new KeyValuePair<string, List<PeerView>>(g.name + (groups.Take(i).Count(o => o.name == g.name) is int n && n > 0 ? " " + (n + 1) : ""), g.pcs)).ToList();
        }

        /// 이 폰이 연결된 다른 PC들
        public Peer[] PeersOf(string phone) { lock (Gate) return Peers.Where(p => p.By == phone && p.Kind == "pc" && p.Id != PcId).ToArray(); }

        /// 잃어버린 폰을 이 PC와 다른 모든 PC에서 끊는다. 꺼져 있는 PC는 켜지면 끊는다.
        public void CutEverywhere(PairedPhone p)
        {
            lock (Gate)
            {
                Errands.RemoveAll(e => e.Phone == p.Phone);
                if (p.Role != "home") foreach (var to in PeersOf(p.Id)) Errands.Add(new Errand { To = to, Path = "/cut", Phone = p.Phone, At = Server.NowMs() });
            }
            Remove(p.Id);
        }

        /// 다른 PC가 끊으라고 한 폰을 끊는다. 그 폰이 그 PC에도 연결돼 있었을 때만 한다. 끊었으면 참
        public bool CutFor(string peer, string phone)
        {
            PairedPhone p;
            lock (Gate) p = Phones.FirstOrDefault(x => x.Phone == phone && Peers.Any(q => q.Id == peer && q.By == x.Id));
            if (p == null) return false;
            Remove(p.Id);
            return true;
        }

        /// 다른 PC에서 바꾼 폰을 여기서도 바꾼다. 새 폰의 열쇠는 그 PC가 정해 준다. 예전 폰이 없으면 null
        public PairedPhone SwapFor(string peer, string phone, PairedPhone fresh)
        {
            lock (Gate)
            {
                var old = Phones.FirstOrDefault(x => x.Phone == phone && x.Role != "home" && Peers.Any(q => q.Id == peer && q.By == x.Id));
                if (old == null) return null;
                fresh.Role = old.Role;
                Phones.RemoveAll(x => x == old || x.Phone == fresh.Phone);
                Phones.Add(fresh);
                foreach (var q in Peers.Where(q => q.By == old.Id)) q.By = fresh.Id;
                Room = Util.RandomHex(32);
            }
            Save();
            return fresh;
        }

        /// 들고 다니는 폰을 바꿨다. 다른 PC 목록을 새 폰의 것으로 이어 두고, 그 PC들에서도 바꾸게 한다.
        public void Swapped(PairedPhone old, PairedPhone fresh)
        {
            lock (Gate)
            {
                foreach (var to in Peers.Where(p => p.By == old.Id && p.Kind == "pc" && p.Id != PcId)) Errands.Add(new Errand { To = to, Path = "/swap", Phone = old.Phone, For = fresh.Id, At = Server.NowMs() });
                foreach (var p in Peers.Where(p => p.By == old.Id)) p.By = fresh.Id;
            }
        }

        public void Done(Errand e, Gift gift)
        {
            lock (Gate) { Errands.RemoveAll(x => x.To.Id == e.To.Id && x.Path == e.Path && x.Phone == e.Phone); if (gift != null) Gifts.Add(gift); }
            Save();
        }
        public Gift[] GiftsFor(string phone) { lock (Gate) return Gifts.Where(g => g.For == phone).ToArray(); }
        public void Given(string phone) { lock (Gate) Gifts.RemoveAll(g => g.For == phone); Save(); }

        /// 화면에 보여 줄 AI. 끊기를 누른 것은 폰에 전해지기 전에도 바로 뺀다.
        public AiInfo[] ListAis()
        {
            lock (Gate) return Ais.Where(a => !Cut(a.Id)).Select(a => new AiInfo { Id = a.Id, Old = a.Old, Seen = a.Seen, Did = a.Did, Name = AiOrders.LastOrDefault(o => o.Id == a.Id)?.Name ?? a.Name }).ToArray();
        }
        public bool Cut(string ai) { lock (Gate) return AiOrders.Any(o => o.Id == ai && o.Name == null); }
        public void Order(string ai, string name) { lock (Gate) { AiOrders.RemoveAll(o => o.Id == ai); AiOrders.Add(new AiOrder { Id = ai, Name = name }); } Save(); }

        /// 폰이 알려 준 목록을 받아 적고, 아직 하지 않은 일을 돌려준다. 바뀐 것이 있으면 changed가 참
        public AiOrder[] SetAis(string url, List<AiInfo> all, out bool changed)
        {
            lock (Gate)
            {
                var json = new JavaScriptSerializer();
                var before = AiUrl + json.Serialize(Ais) + AiOrders.Count;
                AiUrl = url; Ais = all;
                AiOrders.RemoveAll(o => { var a = all.FirstOrDefault(x => x.Id == o.Id); return a == null || o.Name != null && a.Name == o.Name; });
                changed = before != AiUrl + json.Serialize(Ais) + AiOrders.Count;
                if (changed) Save();
                return AiOrders.ToArray();
            }
        }

        static readonly object Gate = new object();
        /// 시험할 때 폴더를 따로 정했으면 참. 프로그램도 그 폴더에 있는 것으로 본다.
        public static bool Moved => Environment.GetEnvironmentVariable("PCPOWER_DIR") != null;
        public static string Dir =>
            Environment.GetEnvironmentVariable("PCPOWER_DIR") ??
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "PcPower");
        static string FilePath => Path.Combine(Dir, "config.json");

        /// 잠근 열쇠의 사본. v1.0.0은 잠긴 칸을 모르고 빈 목록으로 덮어쓰므로, 그 뒤에 이 버전을 다시 켜면 여기서 되찾는다.
        static string KeysPath => FilePath + ".keys";
        /// 열쇠를 열지 못해 폰 연결을 잃었으면 참. 창을 열 때 한 번 알린다.
        [ScriptIgnore] public bool Lost;
        /// 윈도우가 열쇠를 잠가 주지 않아 잠그지 않은 채 저장했으면 참
        [ScriptIgnore] public bool Bare;
        /// 그 사실을 사용자에게 알렸으면 참. 다시 잠기면 지운다.
        public bool BareTold { get; set; }

        public static Config Load()
        {
            try
            {
                if (File.Exists(FilePath))
                {
                    var json = new JavaScriptSerializer();
                    var all = json.Deserialize<Dictionary<string, object>>(File.ReadAllText(FilePath));
                    // v1.0.1은 집에 두는 폰의 열쇠를 이 칸에 잠그지 않고 적었다. 있으면 아래에서 다시 저장해 지운다.
                    bool bare = all.Remove("HomePhone");
                    if (bare) Strip(FilePath + ".broken");
                    bool locked = all.TryGetValue("Sealed", out var closed), lost = false;
                    var keys = locked ? Vault.Open(closed as string) : !Vault.Off && Empty(all) && File.Exists(KeysPath) ? Vault.Open(File.ReadAllText(KeysPath)) : null;
                    if (keys != null) foreach (var k in keys) all[k.Key] = k.Value;
                    else if (locked)
                    {
                        Keep();
                        // 다른 PC에서 복사해 온 설정이면 새 PC로 시작한다. 같은 번호의 PC가 둘이면 폰이 헷갈린다.
                        if (!all.TryGetValue("Machine", out var machine) || machine as string != Environment.MachineName) throw new InvalidOperationException("다른 PC의 설정");
                        foreach (var k in new[] { "RelayPhone", "RelayAddresses", "Ais", "AiUrl", "AiOrders" }) all.Remove(k);
                        lost = true;
                    }
                    var c = json.Deserialize<Config>(json.Serialize(all));
                    if (c != null && c.PcId != null && c.Phones != null && c.Room != null && c.RelayAddresses != null && c.Name != null && c.Place != null && c.PlaceId != null && c.Ais != null && c.AiOrders != null && c.Peers != null && c.Errands != null && c.Gifts != null && Power.IsMode(c.Mode))
                    {
                        c.Lost = lost;
                        if (!locked || lost || bare) c.Save(); // v1.0.0까지는 잠그지 않았다.
                        return c;
                    }
                }
            }
            catch (Exception e)
            {
                Util.Log("설정을 읽지 못함: " + e.Message);
                Keep();
            }
            var fresh = new Config();
            fresh.Save();
            return fresh;
        }

        static bool Empty(Dictionary<string, object> all) => !all.TryGetValue("Phones", out var p) || p is System.Collections.ICollection c && c.Count == 0;

        /// 읽지 못한 설정은 덮어쓰지 않고 남겨 둔다.
        static void Keep() { try { File.Copy(FilePath, FilePath + ".broken", true); Strip(FilePath + ".broken"); } catch (IOException) { } }

        /// 남겨 둔 사본에서 잠기지 않은 열쇠를 지운다.
        static void Strip(string path)
        {
            try
            {
                var json = new JavaScriptSerializer();
                if (File.Exists(path) && json.Deserialize<Dictionary<string, object>>(File.ReadAllText(path)) is Dictionary<string, object> all && all.Remove("HomePhone")) Write(path, json.Serialize(all));
            }
            catch (Exception e) when (e is IOException || e is UnauthorizedAccessException || e is ArgumentException || e is InvalidOperationException) { } // 읽을 수 없는 글이면 그대로 둔다.
        }

        /// 마지막으로 잠근 내용과 그것을 잠근 글. 열쇠가 그대로면 다시 잠그지 않는다.
        string opened, closed;

        public void Save()
        {
            lock (Gate)
            {
                Directory.CreateDirectory(Dir);
                var json = new JavaScriptSerializer();
                var text = json.Serialize(this);
                bool changed = false;
                if (!Vault.Off)
                {
                    var all = json.Deserialize<Dictionary<string, object>>(text);
                    var keys = json.Serialize(Vault.Parts.ToDictionary(k => k, k => all[k]));
                    if (closed == null || keys != opened) { closed = Vault.Close(keys); opened = keys; changed = closed != null; }
                    Bare = closed == null;
                    if (!Bare && BareTold) { BareTold = false; all["BareTold"] = false; }
                    if (closed != null)
                    {
                        foreach (var k in Vault.Parts) all.Remove(k);
                        all["Sealed"] = closed; all["Machine"] = Environment.MachineName;
                        text = json.Serialize(all);
                    }
                }
                Write(FilePath, text);
                if (changed) Write(KeysPath, closed);
            }
        }

        static void Write(string path, string text)
        {
            var tmp = path + ".tmp";
            File.WriteAllText(tmp, text);
            if (File.Exists(path)) File.Replace(tmp, path, null);
            else File.Move(tmp, path);
        }

        /// 이 자리의 프로그램을 방화벽에서 허용할지 물어봤으면 참. v0.1.4까지는 설치한 자리만 있어서 자리를 적지 않았다.
        public bool AskedFor(string exe) => FirewallPaths.Contains(exe) || FirewallAsked && FirewallPaths.Count == 0 && exe == Setup.Installed;
        public void Allowed(string exe, bool ok)
        {
            if (!FirewallPaths.Contains(exe)) FirewallPaths.Add(exe);
            FirewallAsked = true;
            FirewallRefused = !ok;
            Save();
        }

        public PairedPhone Find(string id) { lock (Gate) return Phones.FirstOrDefault(p => p.Id == id); }
        public void Add(PairedPhone p)
        {
            lock (Gate)
            {
                // 같은 휴대폰이 다시 연결하면 예전 기록을 바꾼다.
                foreach (var old in Phones.Where(x => x.Phone == p.Phone).ToList())
                {
                    if (RelayPhone == old.Id) RelayPhone = p.Id;
                    if (old.Role == p.Role) foreach (var q in Peers.Where(q => q.By == old.Id)) q.By = p.Id; else Peers.RemoveAll(q => q.By == old.Id);
                    Phones.Remove(old);
                }
                Phones.Add(p);
            }
            Save();
        }

        /// 연결을 해제하면 함께 쓰는 키도 바꿔서, 그 휴대폰이 집 밖에서도 쓸 수 없게 한다.
        public void Remove(string id)
        {
            lock (Gate)
            {
                Phones.RemoveAll(p => p.Id == id);
                Peers.RemoveAll(p => p.By == id); Gifts.RemoveAll(g => g.For == id);
                // AI는 집에 두는 폰을 거쳐서만 이 PC에 닿는다.
                if (Phones.All(p => p.Role != "home")) { Ais.Clear(); AiOrders.Clear(); AiUrl = ""; }
                if (RelayPhone == id) { RelayPhone = null; RelayAddresses.Clear(); }
                Room = Util.RandomHex(32);
            }
            Save();
        }

        /// 밖에서 온 요청을 전하는 폰. 아직 준비가 안 됐으면 집에 두는 폰으로 연결한 폰.
        [ScriptIgnore] public PairedPhone HomePhone { get { lock (Gate) return Phones.FirstOrDefault(p => p.Id == RelayPhone) ?? Phones.FirstOrDefault(p => p.Role == "home"); } }

        /// 첫 시험판 앱이 읽는 값
        public string RelayName { get { lock (Gate) return Phones.FirstOrDefault(p => p.Id == RelayPhone)?.Name ?? ""; } }

        /// what: pc, place, phone. at이 지금 이름보다 새것일 때만 바꾼다.
        public bool Rename(string what, PairedPhone phone, string name, long at)
        {
            name = Util.Clean(name, 40);
            if (name == "") return false;
            // 시계가 앞선 기기 때문에 이름이 굳지 않게 한다.
            at = Math.Min(at, Server.NowMs() + 300000);
            lock (Gate)
            {
                if (what == "pc") { if (at <= NameAt) return false; Name = name; NameAt = at; }
                else if (what == "place") { if (at <= PlaceAt) return false; Place = name; PlaceAt = at; }
                else { if (phone == null || at <= phone.NameAt) return false; phone.Name = name; phone.NameAt = at; }
            }
            Save();
            return true;
        }

        /// 폰에서 자기 역할을 바꿨다. 집에 두는 폰은 한 대만 둔다. 못 바꾸면 거짓
        public bool SetRole(PairedPhone p, string role)
        {
            lock (Gate)
            {
                if (p.Role == role) return true;
                if (role == "home" && Phones.Any(x => x.Role == "home")) return false;
                p.Role = role;
                if (role == "home") { NoHomePhone = false; Peers.RemoveAll(q => q.By == p.Id); }
                else { if (RelayPhone == p.Id) { RelayPhone = null; RelayAddresses.Clear(); } Ais.Clear(); AiOrders.Clear(); AiUrl = ""; }
            }
            Save();
            return true;
        }

        /// 이 PC에서 직접 바꿀 때 쓰는 시각. 예전 이름보다 반드시 나중이다.
        public static long After(long old) => Math.Max(Server.NowMs(), old + 1);

        public PairedPhone[] List() { lock (Gate) return Phones.ToArray(); }
    }

    public static class Util
    {
        public static string RandomHex(int bytes)
        {
            var b = new byte[bytes];
            using (var r = RandomNumberGenerator.Create()) r.GetBytes(b);
            return Hex(b);
        }

        public static string Hex(byte[] b) => string.Concat(b.Select(x => x.ToString("x2")));

        public static byte[] Unhex(string s) =>
            Enumerable.Range(0, s.Length / 2).Select(i => Convert.ToByte(s.Substring(i * 2, 2), 16)).ToArray();

        /// 32바이트 비밀을, 한 번만 쓰는 HMAC 값과 섞어 가린다. 받는 쪽도 같은 방법으로 푼다.
        public static string Mask(string secretHex, string keyHex, string label)
        {
            // 짧은 값을 받으면 맞히기 쉬운 열쇠가 된다.
            if (!IsSecret(secretHex) || !IsSecret(keyHex)) throw new FormatException("secret");
            var pad = Unhex(Hmac(keyHex, label));
            return Hex(Unhex(secretHex).Select((b, i) => (byte)(b ^ pad[i])).ToArray());
        }

        public static bool IsSecret(string s) => s != null && s.Length == 64 && s.All(Uri.IsHexDigit);
        public static string Hash(byte[] b) { using (var h = SHA256.Create()) return Hex(h.ComputeHash(b)); }

        public static string Hmac(string keyHex, string text)
        {
            using (var h = new HMACSHA256(Unhex(keyHex))) return Hex(h.ComputeHash(Encoding.UTF8.GetBytes(text)));
        }

        public static string Clean(string s, int max)
        {
            var t = new string((s ?? "").Where(ch => !char.IsControl(ch)).ToArray()).Trim();
            return t.Length > max ? t.Substring(0, max) : t;
        }

        /// 집 밖으로 보내는 주소는 https만 쓴다. 시험할 때만 이 컴퓨터 안의 http도 쓴다.
        public static bool IsSafe(string address) => address != null && (address.StartsWith("https://", StringComparison.OrdinalIgnoreCase) || Power.DryRun && address.StartsWith("http://127.0.0.1:", StringComparison.Ordinal));

        public static bool SameText(string a, string b)
        {
            if (a == null || b == null || a.Length != b.Length) return false;
            int diff = 0;
            for (int i = 0; i < a.Length; i++) diff |= a[i] ^ b[i];
            return diff == 0;
        }

        public static void Log(string line)
        {
            try
            {
                Directory.CreateDirectory(Config.Dir);
                var f = Path.Combine(Config.Dir, "log.txt");
                if (File.Exists(f) && new FileInfo(f).Length > 500000) File.Delete(f);
                File.AppendAllText(f, DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss ") + line + Environment.NewLine);
            }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
        }
    }
}
