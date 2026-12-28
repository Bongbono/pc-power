using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Threading;
using static PcPower.Words;

namespace PcPower
{
    /// 새 버전을 GitHub 저장소에서 찾아 받고, 서명이 맞을 때만 바꿔 넣는다.
    /// 저장소에는 서명한 목록(update.txt)과 PcPower.exe가 있다.
    static class Updater
    {
        /// 마지막 확인 결과 (Words.K)와 그 시각
        static volatile string note = "";
        static long checkedAt;
        /// 받는 중이면 0부터 100까지, 아니면 -1
        static volatile int percent = -1;
        /// 화면에 보여 줄 것이 바뀌었다. 다른 스레드에서 부른다.
        public static event Action Changed;
        /// 받아서 확인까지 마친 새 버전. 없으면 null
        public static volatile string Ready;

        static readonly object gate = new object();
        static bool Testing => Environment.GetEnvironmentVariable("PCPOWER_DIR") != null;
        static string Folder => Path.Combine(Config.Dir, "update");
        static string SavedConfig => Path.Combine(Folder, "config.json");
        static string BadFile => Path.Combine(Folder, "bad.txt");
        static string Downloaded(string version) => Path.Combine(Folder, "PcPower-" + version + ".exe");

        /// 파일을 받는 주소들. 뒤에 파일 이름을 붙인다. update-address.txt에는 "소유자/저장소"를 적는다.
        /// raw 주소는 횟수 한도가 없고, api 주소는 저장소 이름이 바뀌어도 이어진다. 앞 주소가 안 되면 다음 주소로 받는다.
        static string[] Addresses
        {
            get
            {
                var test = Testing ? Environment.GetEnvironmentVariable("PCPOWER_UPDATE") : null;
                if (test != null) return test.Split(' ');
                var repo = Encoding.UTF8.GetString(Program.Resource("update-address.txt")).Trim();
                return repo == "" ? new string[0] : new[] { "https://raw.githubusercontent.com/" + repo + "/main/", "https://api.github.com/repos/" + repo + "/contents/" };
            }
        }
        public static bool Enabled => Addresses.Length > 0;

        // ---- 확인하고 받기 ----

        /// 화면에 보여 줄 지금 상태
        public static string Status()
        {
            if (percent >= 0) return L("새 버전을 받고 있어요. {0}%", percent);
            var at = Interlocked.Read(ref checkedAt);
            if (note == "" || at == 0) return L(note);
            long m = (Server.NowMs() - at) / 60000;
            return L(note) + " · " + (m < 1 ? L("방금 확인") : m < 60 ? L("{0}분 전 확인", m) : m < 1440 ? L("{0}시간 전 확인", m / 60) : L("{0}일 전 확인", m / 1440));
        }

        /// 고를 수 있는 확인 주기(일)
        public static readonly int[] Periods = { 1, 7, 30 };
        public static string PeriodLabel(int days) => days == 1 ? L("하루") : days == 7 ? L("일주일") : L("30일");

        static void Say(string text) { percent = -1; note = text; Changed?.Invoke(); }

        static Config config;
        public static void Start(Config c)
        {
            if (!Enabled) return;
            config = c;
            new Thread(() =>
            {
                Recall();
                Thread.Sleep(Testing ? 1000 : 20000);
                // 이전 버전이 되돌릴 때를 위해 남긴 설정. v1.0.0은 열쇠를 잠그지 않고 적었다. 이만큼 켜져 있었으면 되돌리지 않는다.
                try { File.Delete(SavedConfig); } catch (IOException) { } catch (UnauthorizedAccessException) { }
                // PC가 꺼져 있거나 자는 동안 때가 지났으면, 켜진 뒤 곧 확인한다.
                long again = 0;
                while (true)
                {
                    long now = Server.NowMs(), last = config.UpdateCheckedAt;
                    if (now >= again && (config.Agreed || config.Guided) && (last > now || now - last >= config.UpdateDays * 86400000L) && !Check()) again = now + 3600000;
                    Thread.Sleep(TimeSpan.FromMinutes(1));
                }
            }) { IsBackground = true }.Start();
        }

        static string ListFile => Path.Combine(Folder, "list.txt");
        /// 지난번에 확인한 결과를 이어서 쓴다. 받아 둔 새 버전은 서명을 다시 확인한다.
        static void Recall()
        {
            if (config.UpdateCheckedAt == 0) return;
            Interlocked.Exchange(ref checkedAt, config.UpdateCheckedAt);
            var result = K("최신 버전이에요.");
            try
            {
                if (File.Exists(ListFile))
                {
                    var list = Read(File.ReadAllBytes(ListFile));
                    if (Newer(list) && !Skip(list["version"][0]) && Good(Downloaded(list["version"][0]), list["windows"])) { Ready = list["version"][0]; result = K("새 버전이 준비됐어요."); }
                }
            }
            catch (Exception e) { Util.Log("받아 둔 업데이트를 읽지 못함: " + e.Message); }
            Say(result);
        }
        static bool Newer(Dictionary<string, string[]> list) => Version.Parse(list["version"][0]) > Version.Parse(Program.Version);

        /// 새 버전이 있으면 받아 둔다. 확인하지 못했으면 거짓이고 이유는 Status에 있다.
        public static bool Check(bool asked = false)
        {
            lock (gate)
            {
                try
                {
                    Interlocked.Exchange(ref checkedAt, 0);
                    Say(K("새 버전을 확인하고 있어요."));
                    var result = Find(asked);
                    config.UpdateCheckedAt = Server.NowMs();
                    config.Save();
                    Interlocked.Exchange(ref checkedAt, config.UpdateCheckedAt);
                    Say(result);
                    return true;
                }
                catch (Exception e)
                {
                    Util.Log("업데이트 확인 실패: " + e.Message);
                    Say(e is CryptographicException ? K("업데이트 파일에 문제가 있어 설치하지 않았어요.") : K("업데이트를 확인하지 못했어요. 잠시 뒤 다시 확인해요."));
                }
                return false;
            }
        }

        /// 켜지지 않던 버전이면 "버전", 파일을 바꿔 넣지 못했으면 "버전 시각"을 적어 둔다. 뒤의 것은 하루 뒤나 사용자가 직접 확인할 때 다시 한다.
        static bool Skip(string version, bool asked = false)
        {
            if (!File.Exists(BadFile)) return false;
            var said = File.ReadAllText(BadFile).Split(' ');
            if (said[0] != version || said.Length == 1) return said[0] == version;
            return !asked && long.TryParse(said[1], out var at) && Math.Abs(Server.NowMs() - at) < 86400000;
        }

        static string Find(bool asked)
        {
            var file = Get("update.txt", 1 << 16);
            var list = Read(file);
            var version = list["version"][0];
            // 서명이 맞는 예전 목록을 다시 보여 줘 새 버전을 숨기는 것을 막는다.
            if (config.NewestSeen != "" && Version.Parse(version) < Version.Parse(config.NewestSeen)) throw new WebException("전에 본 것보다 옛 목록: " + version);
            config.NewestSeen = version;
            if (!Newer(list)) { Ready = null; return K("최신 버전이에요."); }
            if (Skip(version, asked)) return File.ReadAllText(BadFile) == version ? K("새 버전을 실행하지 못해 이전 버전으로 되돌렸어요.") : K("이 폴더에 새 버전을 넣지 못했어요. 나중에 다시 해요.");
            var to = Downloaded(version);
            if (!Good(to, list["windows"]))
            {
                Directory.CreateDirectory(Folder);
                foreach (var old in Directory.GetFiles(Folder, "*.exe")) File.Delete(old);
                File.WriteAllBytes(to, Get(list["windows"][0], int.Parse(list["windows"][1])));
                if (!Good(to, list["windows"])) { File.Delete(to); throw new CryptographicException("파일이 목록과 다름"); }
            }
            File.WriteAllBytes(ListFile, file);
            Ready = version;
            return K("새 버전이 준비됐어요.");
        }

        /// 우리 키로 서명한 목록만 읽는다. 서명은 마지막 줄에 있고 그 앞의 모든 글자를 지킨다.
        static Dictionary<string, string[]> Read(byte[] file)
        {
            var text = Encoding.ASCII.GetString(file);
            int end = text.LastIndexOf("signature ", StringComparison.Ordinal);
            if (end < 0) throw new CryptographicException("서명이 없음");
            byte[] signature;
            try { signature = Convert.FromBase64String(text.Substring(end + 10).Trim()); } catch (FormatException) { throw new CryptographicException("서명을 읽을 수 없음"); }
            using (var rsa = new X509Certificate2(Program.Resource("update.cer")).GetRSAPublicKey())
                if (!rsa.VerifyData(file, 0, end, signature, HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1)) throw new CryptographicException("서명이 맞지 않음");
            var lines = text.Substring(0, end).Split(new[] { '\n' }, StringSplitOptions.RemoveEmptyEntries).Select(l => l.Split(' ')).ToDictionary(p => p[0], p => p.Skip(1).ToArray());
            if (!lines.ContainsKey("pcpower-update")) throw new CryptographicException("다른 용도의 서명");
            return lines;
        }

        /// 목록의 한 줄: 이름, 크기, SHA-256
        static bool Good(string path, string[] want)
        {
            if (!File.Exists(path) || new FileInfo(path).Length != long.Parse(want[1])) return false;
            using (var h = SHA256.Create()) using (var f = File.OpenRead(path)) return Util.Hex(h.ComputeHash(f)) == want[2];
        }

        static byte[] Get(string name, int max)
        {
            var all = Addresses;
            for (int i = 0; ; i++)
                try { return GetFrom(all[i] + name, max); } catch (WebException) when (i < all.Length - 1) { }
        }

        static byte[] GetFrom(string url, int max)
        {
            for (int hop = 0; hop < 5; hop++)
            {
                var u = new Uri(url);
                if (u.Scheme != "https" && !Testing) throw new WebException("https 주소가 아님");
                var r = (HttpWebRequest)WebRequest.Create(u);
                r.UserAgent = "PcPower"; r.Accept = "application/vnd.github.raw+json"; r.Timeout = r.ReadWriteTimeout = 30000; r.AllowAutoRedirect = false;
                using (var a = (HttpWebResponse)r.GetResponse())
                {
                    if ((int)a.StatusCode >= 300)
                    {
                        // 저장소 이름이 바뀌었으면 GitHub가 새 주소로 넘긴다.
                        url = new Uri(u, a.Headers["Location"]).ToString();
                        continue;
                    }
                    using (var from = a.GetResponseStream()) using (var to = new MemoryStream())
                    {
                        var part = new byte[65536];
                        for (int n; (n = from.Read(part, 0, part.Length)) > 0;) { 
                            to.Write(part, 0, n);
                            if (to.Length > max) throw new CryptographicException("파일이 너무 큼");
                            int now = a.ContentLength > 1 << 20 ? (int)(to.Length * 100 / a.ContentLength) : -1;
                            if (now != percent) { percent = now; Changed?.Invoke(); }
                        }
                        return to.ToArray();
                    }
                }
            }
            throw new WebException("주소가 계속 바뀜");
        }

        // ---- 바꿔 넣기 ----

        /// 창과 서버를 닫은 뒤에 부른다. 새 버전이 제대로 켜지는지 지켜보고, 아니면 이전 버전과 설정으로 되돌린다.
        public static void Swap(string exe, string version, bool hidden)
        {
            string from = Downloaded(version), old = exe + ".old", config = Path.Combine(Config.Dir, "config.json"), saved = SavedConfig;
            Process next = null;
            bool changed = false, ran = false;
            try
            {
                // 받아 둔 사이에 바뀌었을 수 있으니, 실행할 그 파일을 다시 확인한다. 연 채로 두어 확인한 뒤에는 아무도 바꾸지 못하게 한다.
                var list = Read(File.ReadAllBytes(ListFile));
                if (list["version"][0] != version || !Good(from, list["windows"])) throw new CryptographicException("받아 둔 파일이 바뀜");
                File.Copy(config, saved, true);
                File.Delete(old);
                File.Move(exe, old);
                File.Copy(from, exe);
                using (new FileStream(exe, FileMode.Open, FileAccess.Read, FileShare.Read))
                {
                    if (!Good(exe, list["windows"])) throw new CryptographicException("옮긴 파일이 바뀜");
                    next = Front.Start(exe, "--updated" + (hidden ? " --hidden" : ""));
                    ran = true;
                }
                File.Delete(from);
                for (int i = 0; i < 80 && !next.HasExited; i++)
                {
                    if (Program.Running() == version) { Util.Log("업데이트함: " + version); return; }
                    Wait(500);
                }
                Util.Log("새 버전이 켜지지 않아 되돌림: " + version);
            }
            catch (CryptographicException e) { Util.Log("업데이트하지 않음: " + e.Message); changed = true; }
            catch (Exception e) { Util.Log("업데이트 실패: " + e.Message); }

            try { if (next != null && !next.HasExited) { next.Kill(); next.WaitForExit(5000); } } catch (InvalidOperationException) { }
            if (changed) { try { File.Delete(from); } catch (IOException) { } } // 다음에 확인할 때 다시 받는다.
            if (File.Exists(old))
            {
                for (int i = 0; ; i++)
                {
                    try { File.Delete(exe); File.Move(old, exe); break; }
                    catch (Exception e) when (i < 20 && (e is IOException || e is UnauthorizedAccessException)) { Thread.Sleep(250); }
                }
                File.Copy(saved, config, true);
            }
            // 폴더에 쓸 수 없는 것처럼 바꿔 넣지 못한 것이면 새 버전의 잘못이 아니다. 적어 두지 않으면 켜질 때마다 되풀이한다.
            if (!changed) try { File.WriteAllText(BadFile, ran ? version : version + " " + Server.NowMs()); } catch (Exception e) when (e is IOException || e is UnauthorizedAccessException) { Util.Log("업데이트 실패를 적지 못함: " + e.Message); }
            Process.Start(exe, hidden ? "--hidden" : "");
        }

        /// 기다리는 동안에도 "적용 중" 창이 그려지게 한다.
        static void Wait(int ms) { for (int i = 0; i < ms; i += 50) { System.Windows.Forms.Application.DoEvents(); Thread.Sleep(50); } }

        /// 지난 업데이트가 남긴 파일을 지운다. 이전 버전이 아직 끝나는 중이면 다음에 지운다.
        public static void CleanUp(string exe)
        {
            try { File.Delete(exe + ".old"); File.Delete(Path.Combine(Config.Dir, "update.key")); /* v0.1.2가 쓰던 열쇠 */ } catch (IOException) { } catch (UnauthorizedAccessException) { }
        }
    }
}
